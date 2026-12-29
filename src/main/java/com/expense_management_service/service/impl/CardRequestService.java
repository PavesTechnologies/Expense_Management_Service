package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CardRecoveryRequest;
import com.expense_management_service.dto.response.CardFlowSummaryResponse;
import com.expense_management_service.dto.response.CardRequestResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CardRecovery;
import com.expense_management_service.entity.CardRequest;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.enums.AuditSource;
import com.expense_management_service.enums.CardRecoveryMethod;
import com.expense_management_service.enums.CardRequestStatus;
import com.expense_management_service.enums.CorporateCardRequestStage;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CardRecoveryRepository;
import com.expense_management_service.repository.CardRequestRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.security.RoleConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The corporate card flow's own request record and money: numbering, the approved limit, card spend, overspend and
 * its recovery. Kept apart from cash advances on purpose: no cash is paid, nothing here touches cash advance balances,
 * carry-forward, cash-advance budget or the cash-advance salary deduction path.
 *
 * <pre>
 *   approved limit = the spending limit Finance set when assigning the card(s) (sum over the cards given)
 *   spent          = charged on those cards by the employee while holding them
 *   overspend      = max(0, spent - approved limit)   (no limit set: no overspend)
 *   outstanding    = overspend - recovered            (salary deduction, repayment, or approved by Finance)
 * </pre>
 * Settlement is recomputed whenever a card comes back, a recovery is recorded, or Finance lists the requests, so card
 * lines added or approved after the return still reopen a closed request.
 */
@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class CardRequestService {

    static final String ENTITY = "CardRequest";
    private static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);
    private static final Set<CardRequestStatus> SETTLING = EnumSet.of(CardRequestStatus.CARD_ASSIGNED,
            CardRequestStatus.SETTLEMENT_PENDING, CardRequestStatus.CLOSED);

    private final CardRequestRepository requestRepository;
    private final CardRecoveryRepository recoveryRepository;
    private final CorporateCardAssignmentRepository assignmentRepository;
    private final ExpenseLineItemRepository expenseLineItemRepository;
    private final EmployeeCacheRepository employeeCacheRepository;
    private final AuditLogRepository auditLogRepository;
    private final CurrentUserService currentUserService;

    @Autowired
    private Clock clock = Clock.systemDefaultZone();

    // ------------------------------------------------------------------ numbering

    /** Next readable number for the year, e.g. CCR-2026-0007. */
    public String nextNumber() {
        String prefix = "CCR-" + LocalDate.now(clock).getYear() + "-";
        long next = requestRepository.countByNumberPrefix(prefix) + 1;
        return prefix + String.format("%04d", next);
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public List<CardRequestResponse> mine() {
        String me = callerEmployeeId();
        return requestRepository.findByEmployeeIdOrderByCreatedAtDesc(me).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public CardRequestResponse get(UUID requestId) {
        CardRequest r = find(requestId);
        assertCanView(r);
        return toResponse(r);
    }

    /** Finance: every request, optionally only some statuses; settlement is refreshed first. */
    public List<CardRequestResponse> list(Set<CardRequestStatus> statuses) {
        List<CardRequest> all = statuses == null || statuses.isEmpty()
                ? requestRepository.findAll() : requestRepository.findByStatusIn(statuses);
        all.stream().filter(r -> SETTLING.contains(r.getStatus())).forEach(this::settle);
        return all.stream()
                .sorted(Comparator.comparing(CardRequest::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::toResponse)
                .toList();
    }

    // ------------------------------------------------------------------ employee actions

    /** The employee withdraws a request no card was assigned for yet. */
    public CardRequestResponse cancel(UUID requestId, String reason) {
        CardRequest r = find(requestId);
        if (!Objects.equals(r.getEmployeeId(), callerEmployeeId())) {
            throw new AccessDeniedException("Only the employee who asked for the card can withdraw the request.");
        }
        if (r.getStatus() != CardRequestStatus.REQUESTED) {
            throw new BusinessRuleViolationException("Only a request still waiting for approval or a card can be withdrawn.");
        }
        r.setStatus(CardRequestStatus.CANCELLED);
        r.setStatusReason(trimToNull(reason) != null ? reason.trim() : "Withdrawn by the employee");
        r.setClosedAt(LocalDateTime.now(clock));
        touch(r);
        audit(r, "CARD_REQUEST_CANCELLED", r.getStatusReason(), AuditSource.EMPLOYEE);
        return toResponse(requestRepository.save(r));
    }

    // ------------------------------------------------------------------ lifecycle hooks (card approval / assignment / return)

    /** Manager rejected or Finance declined the request. */
    public void reject(UUID requestId, String reason) {
        requestRepository.findById(requestId).filter(r -> r.getStatus() == CardRequestStatus.REQUESTED).ifPresent(r -> {
            r.setStatus(CardRequestStatus.REJECTED);
            r.setStatusReason(reason);
            r.setClosedAt(LocalDateTime.now(clock));
            touch(r);
            requestRepository.save(r);
        });
    }

    /** Finance assigned a card for the request: the request now carries the approved limit. */
    public void cardAssigned(CardRequest r, CorporateCardAssignment assignment) {
        BigDecimal limit = assignment.getSpendLimit();
        if (limit != null) {
            r.setApprovedLimit(nz(r.getApprovedLimit()).add(limit));
        }
        r.setStatus(CardRequestStatus.CARD_ASSIGNED);
        r.setStatusReason(null);
        r.setClosedAt(null);
        touch(r);
        requestRepository.save(r);
        audit(r, "CARD_REQUEST_CARD_ASSIGNED", assignment.getCard() != null ? assignment.getCard().displayLabel() : null,
                AuditSource.FINANCE);
    }

    /** A card given for the request came back: settle the request once every card is back. */
    public void cardReturned(UUID requestId) {
        if (requestId != null) {
            requestRepository.findById(requestId).ifPresent(this::settle);
        }
    }

    /**
     * Recomputes the request's money and status from its cards and recoveries. Any card still out: CARD_ASSIGNED.
     * All back: SETTLEMENT_PENDING while overspend is outstanding, else CLOSED (reopened if later spend adds overspend).
     */
    public CardRequest settle(CardRequest r) {
        List<CorporateCardAssignment> cards = assignmentRepository.findByCardRequestIdOrderByAssignedFromDescAssignedAtDesc(r.getRequestId());
        if (cards.isEmpty() || !SETTLING.contains(r.getStatus())) {
            return r;
        }
        BigDecimal spent = cards.stream().map(this::spentDuring).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal limit = approvedLimit(r, cards);
        BigDecimal overspend = limit == null ? BigDecimal.ZERO : spent.subtract(limit).max(BigDecimal.ZERO);
        BigDecimal recovered = recoveryRepository.findByRequest_RequestIdOrderByRecordedAtAsc(r.getRequestId()).stream()
                .map(CardRecovery::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean allBack = cards.stream().allMatch(a -> a.getAssignedTo() != null);

        CardRequestStatus before = r.getStatus();
        r.setSpentAmount(spent);
        r.setOverspendAmount(overspend);
        r.setRecoveredAmount(recovered);
        CardRequestStatus after = !allBack ? CardRequestStatus.CARD_ASSIGNED
                : overspend.subtract(recovered).signum() > 0 ? CardRequestStatus.SETTLEMENT_PENDING : CardRequestStatus.CLOSED;
        r.setStatus(after);
        r.setClosedAt(after == CardRequestStatus.CLOSED ? (r.getClosedAt() != null ? r.getClosedAt() : LocalDateTime.now(clock)) : null);
        touch(r);
        CardRequest saved = requestRepository.save(r);
        if (before != after) {
            audit(saved, "CARD_REQUEST_" + after.name(), "Spent " + spent.toPlainString()
                    + (limit != null ? " of limit " + limit.toPlainString() : " (no limit)")
                    + ", overspend " + overspend.toPlainString() + ", recovered " + recovered.toPlainString(), AuditSource.SYSTEM);
        }
        return saved;
    }

    // ------------------------------------------------------------------ Finance: overspend recovery

    public CardRequestResponse recordRecovery(UUID requestId, CardRecoveryRequest request) {
        CardRequest r = settle(find(requestId));
        if (r.getStatus() != CardRequestStatus.SETTLEMENT_PENDING) {
            throw new BusinessRuleViolationException(r.getStatus() == CardRequestStatus.CARD_ASSIGNED
                    ? "The card is still with the employee. Record the return first; overspend is settled after it."
                    : "Nothing is owed on " + r.getRequestNumber() + ".");
        }
        BigDecimal outstanding = r.outstandingOverspend();
        if (request.amount().compareTo(outstanding) > 0) {
            throw new IllegalArgumentException("Only " + outstanding.toPlainString() + " is still to recover on "
                    + r.getRequestNumber() + ".");
        }
        String note = trimToNull(request.note());
        if (request.method() == CardRecoveryMethod.OVERSPEND_APPROVED && note == null) {
            throw new IllegalArgumentException("Give a reason for approving the overspend; it is kept in the audit trail.");
        }
        LocalDate effective = request.effectiveDate() != null ? request.effectiveDate() : LocalDate.now(clock);
        if (effective.isAfter(LocalDate.now(clock).plusDays(62))) {
            throw new IllegalArgumentException("The date is too far ahead.");
        }
        CardRecovery saved = recoveryRepository.save(CardRecovery.builder()
                .request(r)
                .method(request.method())
                .amount(request.amount())
                .effectiveDate(effective)
                .reference(trimToNull(request.reference()))
                .note(note)
                .recordedBy(currentUserService.getActorId())
                .recordedAt(LocalDateTime.now(clock))
                .build());
        audit(r, "CARD_OVERSPEND_" + request.method().name(), request.amount().toPlainString()
                + (saved.getReference() != null ? " ref " + saved.getReference() : ""), AuditSource.FINANCE);
        log.info("Recorded {} {} on card request {}", request.method(), request.amount(), r.getRequestNumber());
        return toResponse(settle(r));
    }

    // ------------------------------------------------------------------ dashboard

    /** The card flow in [from, to]: requests waiting, cards out, spend, overspend and recoveries, by month. */
    @Transactional(readOnly = true)
    public CardFlowSummaryResponse summary(LocalDate from, LocalDate to) {
        LocalDate start = from != null ? from : LocalDate.now(clock).withDayOfYear(1);
        LocalDate end = to != null ? to : LocalDate.now(clock);
        List<CardRequest> all = requestRepository.findAll();
        long waiting = all.stream().filter(r -> r.getStatus() == CardRequestStatus.REQUESTED).count();
        long pending = all.stream().filter(r -> r.getStatus() == CardRequestStatus.SETTLEMENT_PENDING).count();
        BigDecimal overspendOpen = all.stream().map(CardRequest::outstandingOverspend).reduce(BigDecimal.ZERO, BigDecimal::add);

        List<CorporateCardAssignment> out = assignmentRepository.findAll().stream().filter(a -> a.getAssignedTo() == null).toList();
        BigDecimal limitOut = out.stream().map(CorporateCardAssignment::getSpendLimit).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Map<String, BigDecimal[]> months = new TreeMap<>();
        for (YearMonth m = YearMonth.from(start); !m.isAfter(YearMonth.from(end)); m = m.plusMonths(1)) {
            months.put(m.toString(), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        }
        BigDecimal spent = BigDecimal.ZERO;
        for (Object[] row : expenseLineItemRepository.sumCardSpendByMonth(start, end)) {
            String month = String.format("%04d-%02d", ((Number) row[0]).intValue(), ((Number) row[1]).intValue());
            BigDecimal amount = row[2] instanceof BigDecimal b ? b : BigDecimal.ZERO;
            spent = spent.add(amount);
            months.computeIfPresent(month, (k, v) -> new BigDecimal[]{v[0].add(amount), v[1]});
        }
        BigDecimal recovered = BigDecimal.ZERO;
        for (CardRecovery rec : recoveryRepository.findAll()) {
            if (rec.getEffectiveDate() == null || rec.getEffectiveDate().isBefore(start) || rec.getEffectiveDate().isAfter(end)) {
                continue;
            }
            recovered = recovered.add(rec.getAmount());
            BigDecimal amount = rec.getAmount();
            months.computeIfPresent(YearMonth.from(rec.getEffectiveDate()).toString(), (k, v) -> new BigDecimal[]{v[0], v[1].add(amount)});
        }
        List<CardFlowSummaryResponse.Month> monthly = months.entrySet().stream()
                .map(e -> new CardFlowSummaryResponse.Month(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .toList();
        return new CardFlowSummaryResponse(waiting, out.size(), limitOut, spent, overspendOpen, recovered, pending, monthly);
    }

    // ------------------------------------------------------------------ mapping

    public CardRequestResponse toResponse(CardRequest r) {
        List<CorporateCardAssignment> cards = r.getRequestId() == null ? List.of()
                : assignmentRepository.findByCardRequestIdOrderByAssignedFromDescAssignedAtDesc(r.getRequestId());
        List<CardRequestResponse.Card> cardViews = new ArrayList<>();
        BigDecimal spent = BigDecimal.ZERO;
        for (CorporateCardAssignment a : cards) {
            BigDecimal s = spentDuring(a);
            spent = spent.add(s);
            cardViews.add(new CardRequestResponse.Card(a.getAssignmentId(), a.getCard() != null ? a.getCard().getCardId() : null,
                    a.getCard() != null ? a.getCard().displayLabel() : null, a.getAssignedFrom(), a.getAssignedTo(),
                    a.getExpectedReturnDate(), a.getSpendLimit(), s));
        }
        BigDecimal limit = approvedLimit(r, cards);
        BigDecimal overspend = limit == null ? BigDecimal.ZERO : spent.subtract(limit).max(BigDecimal.ZERO);
        List<CardRecovery> recoveries = r.getRequestId() == null ? List.of()
                : recoveryRepository.findByRequest_RequestIdOrderByRecordedAtAsc(r.getRequestId());
        BigDecimal recovered = recoveries.stream().map(CardRecovery::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        CostCenter cc = r.getCostCenter();
        return new CardRequestResponse(r.getRequestId(), r.getRequestNumber(), r.getEmployeeId(), employeeName(r.getEmployeeId()),
                r.getPurpose(), r.getNote(), r.getTripStartDate(), r.getTripEndDate(), r.getNeededByDate(),
                r.getSettlementDueDate(), r.getCurrencyCode(),
                cc != null ? cc.getCostCenterId() : null, cc != null ? cc.getCostCenterCode() : null,
                cc != null ? cc.getCostCenterName() : null,
                r.getStatus(), r.getStatus() == CardRequestStatus.REQUESTED ? stageOf(r) : null, r.getStatusReason(),
                r.getAmountRequested(), limit, spent, overspend, recovered, overspend.subtract(recovered).max(BigDecimal.ZERO),
                cards.stream().anyMatch(a -> a.getAssignedTo() == null),
                cardViews,
                recoveries.stream().map(x -> new CardRequestResponse.Recovery(x.getRecoveryId(), x.getMethod(), x.getAmount(),
                        x.getEffectiveDate(), x.getReference(), x.getNote(), x.getRecordedBy(), x.getRecordedAt())).toList(),
                r.getCreatedAt(), r.getClosedAt(), r.getLegacyAdvanceId());
    }

    // ------------------------------------------------------------------ helpers

    /** Limits Finance set on the cards given (all must have one), else the request's approved limit; null = no limit. */
    private static BigDecimal approvedLimit(CardRequest r, List<CorporateCardAssignment> cards) {
        if (!cards.isEmpty() && cards.stream().allMatch(a -> a.getSpendLimit() != null)) {
            return cards.stream().map(CorporateCardAssignment::getSpendLimit).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return r.getApprovedLimit();
    }

    private BigDecimal spentDuring(CorporateCardAssignment a) {
        if (a.getCard() == null) {
            return BigDecimal.ZERO;
        }
        return nz(expenseLineItemRepository.sumCardSpend(a.getCard().getCardId(), a.getEmployeeId(), a.getAssignedFrom(),
                a.getAssignedTo() != null ? a.getAssignedTo() : OPEN_END));
    }

    private CorporateCardRequestStage stageOf(CardRequest r) {
        List<AuditLog> rows = auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(
                CorporateCardTripRequestServiceImpl.ENTITY, r.getRequestId());
        return CorporateCardTripRequestServiceImpl.approvalOf(rows).stage();
    }

    CardRequest find(UUID id) {
        return requestRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Card request not found with id: " + id));
    }

    private void assertCanView(CardRequest r) {
        String me = currentUserService.getEmployeeId();
        if (me != null && (me.equals(r.getEmployeeId()) || me.equals(managerOf(r.getEmployeeId())))) {
            return;
        }
        if (!isFinanceOrAdmin()) {
            throw new AccessDeniedException("Only the employee, their reporting manager and Finance can open this card request.");
        }
    }

    static boolean isFinanceOrAdmin() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return false;
        }
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch(a -> RoleConstants.ROLE_FINANCE.equals(a) || RoleConstants.ROLE_FINANCE_EXECUTIVE.equals(a)
                        || RoleConstants.ROLE_ADMIN.equals(a));
    }

    private String managerOf(String employeeId) {
        return employeeCacheRepository.findByEmployeeId(employeeId).map(EmployeeCache::getManagerEmployeeId)
                .map(String::trim).filter(s -> !s.isEmpty()).orElse(null);
    }

    private String employeeName(String employeeId) {
        return employeeCacheRepository.findByEmployeeId(employeeId)
                .map(e -> String.join(" ", Objects.toString(e.getFirstName(), ""), Objects.toString(e.getLastName(), "")).trim())
                .filter(s -> !s.isEmpty())
                .orElse(employeeId);
    }

    private String callerEmployeeId() {
        String me = currentUserService.getEmployeeId();
        if (me == null || me.isBlank()) {
            throw new AccessDeniedException("Your employee id is not known.");
        }
        return me;
    }

    private void audit(CardRequest r, String action, String value, AuditSource source) {
        auditLogRepository.save(AuditLog.builder()
                .entityName(ENTITY)
                .entityId(r.getRequestId())
                .action(action)
                .newValue(r.getRequestNumber() + (value != null ? ": " + value : ""))
                .performedBy(currentUserService.getActorId())
                .performedAt(LocalDateTime.now(clock))
                .source(source)
                .build());
    }

    private void touch(CardRequest r) {
        r.setUpdatedAt(LocalDateTime.now(clock));
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Ids of a collection of requests. */
    static List<UUID> ids(List<CardRequest> requests) {
        return requests.stream().map(CardRequest::getRequestId).collect(Collectors.toList());
    }
}
