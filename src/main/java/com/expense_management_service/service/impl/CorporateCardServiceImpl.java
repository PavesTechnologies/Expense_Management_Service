package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CorporateCardAssignRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.request.CorporateCardSpendLimitRequest;
import com.expense_management_service.dto.request.CorporateCardStatusRequest;
import com.expense_management_service.dto.request.CorporateCardUnassignRequest;
import com.expense_management_service.dto.response.CardCostCenterResponse;
import com.expense_management_service.dto.response.CorporateCardAssignmentResponse;
import com.expense_management_service.dto.response.CorporateCardLimitResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.CorporateCardTransactionsResponse;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.dto.response.CorporateCardRecoveryResponse;
import com.expense_management_service.dto.response.CorporateCardUsageResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CashAdvanceRepayment;
import com.expense_management_service.entity.SalaryDeductionRequest;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardProfile;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.Currency;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.AuditSource;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.enums.EmployeePaymentMethod;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.mapper.CorporateCardMapper;
import com.expense_management_service.repository.ApprovalAssignmentRepository;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.security.CurrentUser;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.security.RoleConstants;
import com.expense_management_service.enums.NotificationCategory;
import com.expense_management_service.service.CorporateCardService;
import com.expense_management_service.service.DelegationService;
import com.expense_management_service.service.NotificationDraft;
import com.expense_management_service.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Corporate card master, assignment history and the card rules for expense lines.
 * <p>
 * Rules enforced here:
 * <ol>
 *   <li>Only the last 4 digits are stored; a card's nickname is unique and the same physical card (bank + network +
 *       last 4) cannot be registered twice while it is not closed.</li>
 *   <li>The liability GL account must exist and be ACTIVE.</li>
 *   <li>A card has at most one holder at a time. Assigning a held card is refused until it is unassigned.</li>
 *   <li>Assignment periods never overlap: a new holder starts on or after the previous holder's return date.</li>
 *   <li>Only an ACTIVE card can be assigned, and only to an Active employee.</li>
 *   <li>A card cannot be returned earlier than the last expense the holder already recorded on it, nor in the future.</li>
 *   <li>A card that was ever assigned or used is closed, never deleted. A held card must be unassigned before it is
 *       closed. CLOSED is final.</li>
 *   <li>An assignment may name the trip it is for: one of the employee's open expense reports or cash advances, never
 *       both. The card may then only be charged on that trip's report (the report itself, or a report raised against
 *       that advance). The expected return date defaults to the trip end; a card held past it is shown as overdue.</li>
 *   <li>Expense lines: see {@link #resolveCardForLine}.</li>
 *   <li>Every add, edit, status change, assign, unassign and delete is written to the audit log with who and when.</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class CorporateCardServiceImpl implements CorporateCardService {

    static final String ENTITY = "CorporateCard";
    private static final String EMPLOYMENT_ACTIVE = "Active";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy");
    /** Reports that are finished or dead: a card is never given for them. */
    static final Set<ReportStatus> CLOSED_TRIP_REPORTS =
            EnumSet.of(ReportStatus.REJECTED, ReportStatus.CANCELLED, ReportStatus.CLOSED, ReportStatus.REIMBURSED);
    /** Cash advance statuses that end a trip. */
    private static final Set<String> CLOSED_TRIP_ADVANCES = Set.of("REJECTED", "CANCELLED", "SETTLED", "CLOSED");
    /**
     * A company card request is a cash advance of this type: one record, no cash. It is never paid out, never owes a
     * balance and never goes through the cash approval; the card Finance issues is linked to it.
     */
    public static final String CARD_ADVANCE_TYPE = "CORPORATE_CARD";
    /** Card advance waiting for the reporting manager or Finance. */
    public static final String CARD_REQUESTED = "CARD_REQUESTED";
    /** Card advance whose card Finance issued; closed ({@code CLOSED}) when the card is returned. */
    public static final String CARD_ISSUED = "CARD_ISSUED";
    /** Upper bound for "still held" periods in date-range queries (MySQL DATE max). */
    private static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);

    private final CorporateCardRepository cardRepository;
    private final CorporateCardAssignmentRepository assignmentRepository;
    private final CurrencyRepository currencyRepository;
    private final EmployeeCacheRepository employeeCacheRepository;
    private final ExpenseLineItemRepository expenseLineItemRepository;
    private final ExpenseReportRepository expenseReportRepository;
    private final CashAdvanceRepository cashAdvanceRepository;
    private final AuditLogRepository auditLogRepository;
    private final CurrentUserService currentUserService;
    private final CorporateCardMapper mapper;
    private final NotificationService notificationService;

    /** Organization base currency: card spend is summed from line base amounts, which are in this currency. */
    @org.springframework.beans.factory.annotation.Value("${exchange.rate.base-currency:INR}")
    private String baseCurrencyCode = "INR";

    /** Where card notifications send the employee / Finance. */
    static final String CARDS_LINK = "/expense-management/corporate-cards";
    static final String EVENT_ASSIGNED = "CORPORATE_CARD_ASSIGNED";
    static final String EVENT_RETURNED = "CORPORATE_CARD_RETURNED";
    /** Employee says they handed the card back; stored as an audit row on the assignment (no schema change). */
    static final String EVENT_HANDBACK = "CORPORATE_CARD_HANDBACK_REPORTED";
    static final String EVENT_RETURN_DUE = "CORPORATE_CARD_RETURN_DUE";
    static final String EVENT_OVERDUE = "CORPORATE_CARD_OVERDUE";
    static final String ASSIGNMENT_ENTITY = "CorporateCardAssignment";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm");

    /** The business clock (business time zone). Tests replace it. */
    @Autowired
    private Clock clock = Clock.systemDefaultZone();

    /** Company card requests (the card flow's own record). Optional so tests that build this service by hand keep working. */
    @Autowired(required = false)
    private com.expense_management_service.repository.CardRequestRepository cardRequestRepository;

    @Autowired(required = false)
    private CardRequestService cardRequestService;

    /** The separate card budget: assigning a card only warns when its limit would strain it (never blocks). */
    @Autowired(required = false)
    private com.expense_management_service.service.CardBudgetService cardBudgetService;

    /** Cards are their own flow: a card is never linked to a cash advance any more. */
    static final String NO_ADVANCE_LINK = "Company cards are no longer linked to cash advances. Assign the card against the "
            + "employee's company card request (or without a trip).";

    /**
     * Who may see a report's card limits besides its owner, Admin/Finance and the reporting manager: anyone assigned
     * to approve it (or acting for that approver). Optional so tests that build this service by hand keep working.
     */
    @Autowired(required = false)
    private ApprovalAssignmentRepository approvalAssignmentRepository;

    @Autowired(required = false)
    private DelegationService delegationService;

    /** Cost centers for a card's default cost center. Optional so tests that build this service by hand keep working. */
    @Autowired(required = false)
    private CostCenterRepository costCenterRepository;

    /** Card configurations (Masters). Optional so tests that build this service by hand keep working. */
    @Autowired(required = false)
    private com.expense_management_service.repository.CorporateCardProfileRepository profileRepository;

    /** Bank master: a card entered by hand must name an active bank. Optional so hand-built tests keep working. */
    @Autowired(required = false)
    private com.expense_management_service.service.CardIssuingBankService bankService;

    /** Network master: a card entered by hand must name an active network. Optional for hand-built tests. */
    @Autowired(required = false)
    private com.expense_management_service.service.CardNetworkService networkService;

    /**
     * Upcoming-trip card requests, to show which one an unlinked holding was issued for. Lazy: that service only uses
     * this one's static helpers, but keeps the wiring one way. Optional so tests that build this service by hand keep working.
     */
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.expense_management_service.service.CorporateCardTripRequestService tripRequestService;

    /** Works out what a card request owes back once its card is returned (spend above the limit). */
    @Autowired(required = false)
    private CashAdvanceBalanceCalculator balanceCalculator;

    /** A card request's recoveries (salary deduction, bypass, repayment), shown on the card report. Optional for hand-built tests. */
    @Autowired(required = false)
    private com.expense_management_service.repository.CashAdvanceRepaymentRepository repaymentRepository;

    /** Salary deductions still with Payroll, shown on the card report. Optional for hand-built tests. */
    @Autowired(required = false)
    private com.expense_management_service.repository.SalaryDeductionRequestRepository salaryDeductionRequestRepository;

    private static final String COST_CENTER_ACTIVE = "ACTIVE";

    static final String EVENT_LIMIT_CHANGED = "CORPORATE_CARD_LIMIT_CHANGED";

    // ------------------------------------------------------------------ master

    @Override
    public CorporateCardResponse create(CorporateCardRequest rawRequest) {
        CorporateCardProfile profile = findProfile(rawRequest.cardProfileId(), null);
        CorporateCardRequest request = withMasters(withProfile(rawRequest, profile), profile, null, null);
        assertNicknameFree(request.nickname(), null);
        assertNotAlreadyRegistered(request, null);

        CorporateCard card = new CorporateCard();
        mapper.applyRequest(card, request);
        card.setProfile(profile);
        card.setCurrency(findCurrency(request.currencyId()));
        card.setCostCenter(findCardCostCenter(request, null));
        card.setStatus(CorporateCardStatus.ACTIVE);
        card.setCreatedBy(currentUserService.getActorId());
        // Fill the legacy NOT NULL gl_account_id column (see CorporateCard#legacyGlAccountId).
        List<UUID> glAccountIds = cardRepository.findActiveGlAccountIdsForLegacyColumn();
        if (glAccountIds != null && !glAccountIds.isEmpty()) {
            card.setLegacyGlAccountId(glAccountIds.get(0));
        }

        CorporateCard saved = cardRepository.save(card);
        audit(saved.getCardId(), "CORPORATE_CARD_CREATED", null, saved.displayLabel(), null);
        log.info("Created corporate card {} ({})", saved.getCardId(), saved.getNickname());
        return toResponse(saved);
    }

    @Override
    public CorporateCardResponse update(UUID cardId, CorporateCardRequest rawRequest) {
        CorporateCard card = findCard(cardId);
        CorporateCardProfile profile = findProfile(rawRequest.cardProfileId(),
                card.getProfile() != null ? card.getProfile().getProfileId() : null);
        CorporateCardRequest request = withMasters(withProfile(rawRequest, profile), profile, card.getIssuingBank(), card.getNetwork());
        if (card.getStatus() == CorporateCardStatus.CLOSED) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is closed and can no longer be edited.");
        }
        assertNicknameFree(request.nickname(), cardId);
        assertNotAlreadyRegistered(request, cardId);
        if (request.cardType() != null && request.cardType() != card.getCardType()) {
            assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(cardId).ifPresent(holder -> {
                throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is held by "
                        + employeeName(holder.getEmployeeId()) + ". Its type can only be changed while it is with Finance.");
            });
        }

        String before = describe(card);
        UUID previousCostCenterId = card.getCostCenter() != null ? card.getCostCenter().getCostCenterId() : null;
        mapper.applyRequest(card, request);
        card.setProfile(profile);
        card.setCurrency(findCurrency(request.currencyId()));
        card.setCostCenter(findCardCostCenter(request, previousCostCenterId));

        CorporateCard saved = cardRepository.save(card);
        audit(cardId, "CORPORATE_CARD_UPDATED", before, describe(saved), null);
        return toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardResponse getById(UUID cardId) {
        return toResponse(findCard(cardId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardResponse> getAll() {
        Map<UUID, CorporateCardAssignment> holders = assignmentRepository.findByAssignedToIsNull().stream()
                .collect(Collectors.toMap(a -> a.getCard().getCardId(), Function.identity(), (a, b) -> a));
        Map<String, String> names = employeeNames(holders.values().stream().map(CorporateCardAssignment::getEmployeeId).toList());
        Map<UUID, CorporateCardTripResponse> trips = tripsOf(holders.values());
        Map<UUID, LocalDateTime> handBacks = handBacksOf(holders.values());
        LocalDate today = LocalDate.now(clock);
        Map<UUID, Object[]> lifetime = spendByCard();
        Map<UUID, CorporateCardTripResponse> planned = plannedTripsOf(holders.values());
        return cardRepository.findAllByOrderByNicknameAsc().stream()
                .map(card -> {
                    CorporateCardAssignment holder = holders.get(card.getCardId());
                    CorporateCardResponse.Spend spend = spendOf(lifetime.get(card.getCardId()), holder);
                    if (holder == null) {
                        return mapper.toResponse(card, null, null, null, today, null, spend);
                    }
                    CorporateCardResponse response = mapper.toResponse(card, holder, names.get(holder.getEmployeeId()),
                            trips.get(holder.getAssignmentId()), today, handBacks.get(holder.getAssignmentId()), spend);
                    CorporateCardTripResponse plannedTrip = planned.get(holder.getAssignmentId());
                    return plannedTrip == null || response.currentHolder() == null ? response
                            : response.withHolder(response.currentHolder().withPlannedTrip(plannedTrip));
                })
                .toList();
    }

    /** The upcoming-trip request each unlinked holding serves; empty when unknown. Never fails the card list. */
    private Map<UUID, CorporateCardTripResponse> plannedTripsOf(Collection<CorporateCardAssignment> holdings) {
        if (tripRequestService == null || holdings.isEmpty()) {
            return Map.of();
        }
        try {
            Map<UUID, CorporateCardTripResponse> planned = tripRequestService.plannedTripsOf(holdings);
            return planned == null ? Map.of() : planned;
        } catch (RuntimeException ex) {
            log.warn("Could not match held cards to upcoming-trip requests: {}", ex.getMessage());
            return Map.of();
        }
    }

    /** Lifetime spend per card: cardId -> [cardId, lineCount, amount]. Empty when nothing was charged. */
    private Map<UUID, Object[]> spendByCard() {
        List<Object[]> rows = expenseLineItemRepository.summarizeSpendByCard();
        if (rows == null) {
            return Map.of();
        }
        return rows.stream().collect(Collectors.toMap(r -> (UUID) r[0], Function.identity(), (a, b) -> a));
    }

    /** The card's lifetime spend, plus what the current holder charged during this holding (from usageOf). */
    private CorporateCardResponse.Spend spendOf(Object[] lifetime, CorporateCardAssignment holder) {
        long lines = lifetime == null || lifetime[1] == null ? 0L : ((Number) lifetime[1]).longValue();
        BigDecimal total = lifetime == null || lifetime[2] == null ? BigDecimal.ZERO : (BigDecimal) lifetime[2];
        BigDecimal holderTotal = BigDecimal.ZERO;
        long holderLines = 0L;
        if (holder != null && lines > 0) {
            for (CorporateCardUsageResponse u : usageOf(holder)) {
                holderTotal = holderTotal.add(u.amount() == null ? BigDecimal.ZERO : u.amount());
                holderLines += u.lineCount();
            }
        }
        return new CorporateCardResponse.Spend(total, lines, holderTotal, holderLines, baseCurrencyCode);
    }

    @Override
    public void delete(UUID cardId) {
        CorporateCard card = findCard(cardId);
        if (assignmentRepository.existsByCard_CardId(cardId) || expenseLineItemRepository.existsByCorporateCard_CardId(cardId)) {
            throw new ResourceInUseException("Card " + card.displayLabel()
                    + " has already been assigned or used on expenses, so its history must be kept. Close the card instead of deleting it.");
        }
        audit(cardId, "CORPORATE_CARD_DELETED", card.displayLabel(), null, null);
        cardRepository.delete(card);
        log.info("Deleted unused corporate card {}", cardId);
    }

    @Override
    public CorporateCardResponse changeStatus(UUID cardId, CorporateCardStatusRequest request) {
        CorporateCard card = findCard(cardId);
        CorporateCardStatus from = card.getStatus();
        CorporateCardStatus to = request.status();
        if (from == to) {
            throw new IllegalArgumentException("Card " + card.displayLabel() + " is already " + to + ".");
        }
        if (from == CorporateCardStatus.CLOSED) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is closed. A closed card cannot be reopened; add a new card instead.");
        }
        if (to == CorporateCardStatus.CLOSED) {
            assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(cardId).ifPresent(holder -> {
                throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is still held by "
                        + employeeName(holder.getEmployeeId()) + ". Unassign it before closing it.");
            });
        }
        card.setStatus(to);
        card.setStatusReason(request.reason().trim());
        CorporateCard saved = cardRepository.save(card);
        audit(cardId, "CORPORATE_CARD_STATUS_CHANGED", from.name(), to.name(), request.reason().trim());
        return toResponse(saved);
    }

    // ------------------------------------------------------------------ assignment

    @Override
    public CorporateCardAssignmentResponse assign(UUID cardId, CorporateCardAssignRequest request) {
        CorporateCard card = findCard(cardId);
        if (card.getStatus() != CorporateCardStatus.ACTIVE) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is " + card.getStatus()
                    + ". Only an active card can be assigned.");
        }
        assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(cardId).ifPresent(holder -> {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is already held by "
                    + employeeName(holder.getEmployeeId()) + " since " + DAY.format(holder.getAssignedFrom())
                    + ". Unassign it first.");
        });

        String employeeId = request.employeeId().trim();
        EmployeeCache employee = employeeCacheRepository.findByEmployeeId(employeeId)
                .orElseThrow(() -> new IllegalArgumentException("Employee " + employeeId + " was not found."));
        if (!EMPLOYMENT_ACTIVE.equalsIgnoreCase(employee.getEmploymentStatus())) {
            throw new BusinessRuleViolationException(fullName(employee) + " is not an active employee and cannot be given a card.");
        }

        LocalDate from = request.assignedFrom();
        // A named card stays with its holder: it is never tied to a trip and is never due back.
        boolean named = card.getCardType() == CorporateCardType.INDIVIDUAL;
        // ...and it is mapped to one employee only: an employee holds at most one named card at a time.
        if (named) {
            assignmentRepository.findByEmployeeIdInAndAssignedToIsNull(List.of(employeeId)).stream()
                    .filter(a -> a.getCard() != null && a.getCard().getCardType() == CorporateCardType.INDIVIDUAL)
                    .filter(a -> !cardId.equals(a.getCard().getCardId()))
                    .findFirst()
                    .ifPresent(held -> {
                        throw new BusinessRuleViolationException(fullName(employee) + " already holds the named card "
                                + held.getCard().displayLabel() + ". An employee can hold only one named card."
                                + " Return that card first (with the reason) to issue this one.");
                    });
        }
        if (request.tripCashAdvanceId() != null && cardRequestRepository != null) {
            throw new BusinessRuleViolationException(NO_ADVANCE_LINK);
        }
        com.expense_management_service.entity.CardRequest cardRequest = loadAssignableCardRequest(request.cardRequestId(), employeeId);
        UUID tripReportId = named ? null : request.tripReportId();
        UUID tripCashAdvanceId = named ? null : request.tripCashAdvanceId();
        CorporateCardTripResponse trip = cardRequest != null ? CorporateCardTripRequestServiceImpl.toTrip(cardRequest)
                : resolveTrip(tripReportId, tripCashAdvanceId, employeeId, fullName(employee));
        LocalDate expectedReturn = named ? null : request.expectedReturnDate() != null ? request.expectedReturnDate()
                : cardRequest != null ? cardRequest.getTripEndDate() : null;
        if (expectedReturn != null && expectedReturn.isBefore(from)) {
            throw new IllegalArgumentException("The expected return date cannot be before the card is handed over ("
                    + DAY.format(from) + ").");
        }
        assertReturnWithinWindow(expectedReturn, trip);
        assertReturnNotAfterSettlement(expectedReturn, tripReportId, tripCashAdvanceId);

        LocalDate lastReturn = assignmentRepository.findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(cardId).stream()
                .map(CorporateCardAssignment::getAssignedTo)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        if (lastReturn != null && from.isBefore(lastReturn)) {
            throw new BusinessRuleViolationException("The card was with its previous holder until " + DAY.format(lastReturn)
                    + ". The new assignment must start on or after that date.");
        }
        if (!named && expectedReturn == null) {
            throw new IllegalArgumentException("Card " + card.displayLabel() + " is a pooled card, so it must have a return due date"
                    + " (usually the trip end). Enter the date it is due back to Finance.");
        }

        // Checked before saving, so the new limit is not already counted as committed.
        String budgetWarning = cardBudgetWarning(cardRequest, card, employeeId, from, request.spendLimit());

        CorporateCardAssignment saved = assignmentRepository.save(CorporateCardAssignment.builder()
                .card(card)
                .employeeId(employeeId)
                .assignedFrom(from)
                .assignedBy(currentUserService.getActorId())
                .assignedAt(LocalDateTime.now(clock))
                .notes(trimToNull(request.notes()))
                .tripReportId(tripReportId)
                .tripCashAdvanceId(tripCashAdvanceId)
                .cardRequestId(cardRequest != null ? cardRequest.getRequestId() : null)
                .expectedReturnDate(expectedReturn)
                .spendLimit(request.spendLimit())
                .build());
        markCardIssued(tripCashAdvanceId);
        if (cardRequest != null && cardRequestService != null) {
            cardRequestService.cardAssigned(cardRequest, saved);
        }
        audit(cardId, "CORPORATE_CARD_ASSIGNED", null,
                fullName(employee) + " (" + employeeId + ") from " + from
                        + (trip != null ? " for trip " + tripLabel(trip) : "")
                        + (expectedReturn != null ? ", due back " + expectedReturn : "")
                        + (request.spendLimit() != null ? ", spending limit " + money(request.spendLimit()) : ""),
                trimToNull(request.notes()));
        log.info("Assigned corporate card {} to employee {} from {} (trip {})", cardId, employeeId, from,
                trip == null ? "-" : trip.id());

        // Tell the employee their card is ready; Finance's open Corporate Cards pages refresh on the team push.
        String forWhat = trip != null ? " for trip " + tripLabel(trip) : "";
        NotificationDraft assigned = NotificationDraft.builder()
                .category(NotificationCategory.COMPLETED)
                .eventType(EVENT_ASSIGNED)
                .title("Company card assigned: " + card.displayLabel())
                .message("Finance assigned " + card.displayLabel() + " to you from " + DAY.format(from) + forWhat
                        + (expectedReturn != null ? ". Return it to Finance by " + DAY.format(expectedReturn) : "")
                        + (request.spendLimit() != null ? ". Spending limit for this trip: " + money(request.spendLimit())
                        + "; spend above it is flagged for your manager and Finance" : "")
                        + ". When you add a card expense, choose How did you pay? → Company card → this card.")
                .actorName(fullName(employee))
                .statusLabel("Card assigned")
                .actionLabel("View my cards")
                .link(CARDS_LINK)
                .build();
        notificationService.notifyEmployee(employeeId, assigned);
        notificationService.notifyRole(NotificationService.ROLE_FINANCE, assigned.toBuilder()
                .category(NotificationCategory.INFO)
                .title("Card " + card.displayLabel() + " assigned to " + fullName(employee))
                .message(card.displayLabel() + " was assigned to " + fullName(employee) + " from " + DAY.format(from)
                        + forWhat + (request.spendLimit() != null ? " with a spending limit of " + money(request.spendLimit()) : "")
                        + ". Any card request for this trip is now handled.")
                .actionLabel("Open Corporate Cards")
                .build());
        return mapper.toAssignmentResponse(saved, fullName(employee), trip, LocalDate.now(clock), List.of())
                .withBudgetWarning(budgetWarning);
    }

    /**
     * How a new card limit sits against the card budget of the cost center the card is charged to: the card request's
     * cost center, else the card's own, else the holder's home one. Null when there is nothing to say or no limit.
     */
    private String cardBudgetWarning(com.expense_management_service.entity.CardRequest cardRequest, CorporateCard card,
                                     String employeeId, LocalDate from, java.math.BigDecimal limit) {
        if (cardBudgetService == null || limit == null) {
            return null;
        }
        CostCenter cc = cardRequest != null && cardRequest.getCostCenter() != null ? cardRequest.getCostCenter()
                : isActiveCostCenter(card.getCostCenter()) ? card.getCostCenter()
                : homeCostCenter(employeeId, null);
        return cardBudgetService.assignmentWarning(cc != null ? cc.getCostCenterId() : null, from, limit);
    }

    @Override
    public CorporateCardAssignmentResponse unassign(UUID cardId, CorporateCardUnassignRequest request) {
        CorporateCard card = findCard(cardId);
        CorporateCardAssignment holder = assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(cardId)
                .orElseThrow(() -> new BusinessRuleViolationException("Card " + card.displayLabel() + " is not assigned to anyone."));

        LocalDate today = LocalDate.now(clock);
        LocalDate returnDate = request == null || request.returnDate() == null ? today : request.returnDate();
        if (returnDate.isAfter(today)) {
            throw new IllegalArgumentException("The return date cannot be in the future. Unassign the card on the day it is handed back.");
        }
        if (returnDate.isBefore(holder.getAssignedFrom())) {
            throw new IllegalArgumentException("The return date cannot be before the card was assigned ("
                    + DAY.format(holder.getAssignedFrom()) + ").");
        }
        LocalDate lastUse = expenseLineItemRepository.findLatestCardExpenseDate(cardId, holder.getEmployeeId(), holder.getAssignedFrom());
        if (lastUse != null && returnDate.isBefore(lastUse)) {
            throw new BusinessRuleViolationException(employeeName(holder.getEmployeeId()) + " has an expense on this card dated "
                    + DAY.format(lastUse) + ". The return date must be on or after it.");
        }

        String reason = request == null ? null : trimToNull(request.reason());
        // A named card stays with its holder until they leave or change role, so taking it back needs a reason.
        if (card.getCardType() == CorporateCardType.INDIVIDUAL && reason == null) {
            throw new IllegalArgumentException("Card " + card.displayLabel() + " is a named card, mapped to "
                    + employeeName(holder.getEmployeeId()) + ". Give the reason it is taken back, e.g. the employee is"
                    + " leaving, their role changed, or the card is being reassigned.");
        }
        holder.setAssignedTo(returnDate);
        holder.setUnassignedBy(currentUserService.getActorId());
        holder.setUnassignedAt(LocalDateTime.now(clock));
        holder.setUnassignReason(reason);
        CorporateCardAssignment saved = assignmentRepository.save(holder);
        markCardReturned(holder.getTripCashAdvanceId());
        if (cardRequestService != null && holder.getCardRequestId() != null) {
            cardRequestService.cardReturned(holder.getCardRequestId());
        }
        String name = employeeName(holder.getEmployeeId());
        audit(cardId, "CORPORATE_CARD_UNASSIGNED", name + " (" + holder.getEmployeeId() + ")", "returned " + returnDate, reason);
        log.info("Unassigned corporate card {} from employee {} (returned {})", cardId, holder.getEmployeeId(), returnDate);
        notificationService.notifyEmployee(holder.getEmployeeId(), NotificationDraft.builder()
                .category(NotificationCategory.INFO)
                .eventType(EVENT_RETURNED)
                .title("Company card returned: " + card.displayLabel())
                .message("Finance recorded " + card.displayLabel() + " as returned on " + DAY.format(returnDate)
                        + ". It can no longer be chosen for new expenses after that date."
                        + (reason != null ? " Note: " + reason : ""))
                .actorName(name)
                .statusLabel("Card returned")
                .actionLabel("View my cards")
                .link(CARDS_LINK)
                .build());
        return mapper.toAssignmentResponse(saved, name, tripsOf(List.of(saved)).get(saved.getAssignmentId()),
                today, usageOf(saved));
    }

    /**
     * Links the card's current holding to one of the holder's open trips, changes it, or removes it (both ids null),
     * without handing the card back. Refused when the holder already charged the card on a report that would no longer
     * be allowed. Linking a trip needs the date the card is due back (a new trip means a new return date, so the old
     * one is never silently carried over); removing the link keeps the current return date unless a new one is given.
     */
    @Override
    public CorporateCardResponse linkTrip(UUID cardId, UUID tripReportId, UUID tripCashAdvanceId, LocalDate expectedReturnDate) {
        CorporateCard card = findCard(cardId);
        CorporateCardAssignment holder = assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(cardId)
                .orElseThrow(() -> new BusinessRuleViolationException("Card " + card.displayLabel()
                        + " is not with anyone. Assign it and choose the trip there."));
        if (card.getCardType() == CorporateCardType.INDIVIDUAL) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel()
                    + " is a named card. Named cards stay with their holder and are not linked to trips.");
        }
        if (tripCashAdvanceId != null && cardRequestRepository != null) {
            throw new BusinessRuleViolationException(NO_ADVANCE_LINK);
        }
        String name = employeeName(holder.getEmployeeId());
        CorporateCardTripResponse trip = resolveTrip(tripReportId, tripCashAdvanceId, holder.getEmployeeId(), name);

        if (trip != null) {
            List<CorporateCardUsageResponse> usage = usageOf(holder);
            Map<UUID, ExpenseReport> reports = expenseReportRepository
                    .findAllById(usage.stream().map(CorporateCardUsageResponse::reportId).toList()).stream()
                    .collect(Collectors.toMap(ExpenseReport::getReportId, Function.identity(), (x, y) -> x));
            CorporateCardAssignment proposed = CorporateCardAssignment.builder()
                    .tripReportId(tripReportId).tripCashAdvanceId(tripCashAdvanceId).build();
            List<String> outside = usage.stream()
                    .filter(u -> reports.get(u.reportId()) != null && !tripMatches(proposed, reports.get(u.reportId())))
                    .map(u -> u.reportNumber() != null ? u.reportNumber() : String.valueOf(u.reportId()))
                    .toList();
            if (!outside.isEmpty()) {
                throw new BusinessRuleViolationException(name + " has already charged this card on " + String.join(", ", outside)
                        + ", which is not part of trip " + tripLabel(trip) + ". Link a trip that includes that report, or leave the card without a trip.");
            }
        }

        String before = tripsOf(List.of(holder)).get(holder.getAssignmentId()) == null ? "no trip"
                : tripLabel(tripsOf(List.of(holder)).get(holder.getAssignmentId()));
        if (trip != null && expectedReturnDate == null) {
            throw new IllegalArgumentException("Choose when " + card.displayLabel() + " is due back to Finance for trip "
                    + tripLabel(trip) + ".");
        }
        if (expectedReturnDate != null && expectedReturnDate.isBefore(holder.getAssignedFrom())) {
            throw new IllegalArgumentException("The card return date (" + DAY.format(expectedReturnDate)
                    + ") can't be before the day it was issued (" + DAY.format(holder.getAssignedFrom()) + ").");
        }
        LocalDate previousReturn = holder.getExpectedReturnDate();
        LocalDate expectedReturn = expectedReturnDate != null ? expectedReturnDate : previousReturn;
        if (expectedReturnDate != null || trip != null) {
            assertReturnWithinWindow(expectedReturn, trip);
        }
        assertReturnNotAfterSettlement(expectedReturn, tripReportId, tripCashAdvanceId);
        holder.setTripReportId(tripReportId);
        holder.setTripCashAdvanceId(tripCashAdvanceId);
        holder.setExpectedReturnDate(expectedReturn);
        assignmentRepository.save(holder);
        markCardIssued(tripCashAdvanceId);
        audit(cardId, trip != null ? "CORPORATE_CARD_TRIP_LINKED" : "CORPORATE_CARD_TRIP_UNLINKED",
                before + dueSuffix(previousReturn), (trip != null ? tripLabel(trip) : "no trip") + dueSuffix(expectedReturn),
                name + " (" + holder.getEmployeeId() + ")");
        log.info("Corporate card {} held by {}: trip set to {}", cardId, holder.getEmployeeId(), trip == null ? "-" : trip.id());
        return toResponse(card);
    }

    /**
     * Changes the spending limit of the card's current holding, e.g. the trip got longer. Null removes the limit.
     * The holder is told the new limit, what is left and why. Recorded in the card's audit trail.
     */
    @Override
    public CorporateCardResponse changeSpendLimit(UUID cardId, CorporateCardSpendLimitRequest request) {
        CorporateCard card = findCard(cardId);
        CorporateCardAssignment holder = assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(cardId)
                .orElseThrow(() -> new BusinessRuleViolationException("Card " + card.displayLabel()
                        + " is not with anyone. Set the spending limit when you assign it."));
        BigDecimal before = holder.getSpendLimit();
        BigDecimal after = request.spendLimit();
        if (before == null ? after == null : after != null && before.compareTo(after) == 0) {
            throw new IllegalArgumentException("The spending limit is already " + (after == null ? "not set" : money(after)) + ".");
        }
        String reason = request.reason().trim();
        holder.setSpendLimit(after);
        assignmentRepository.save(holder);

        String name = employeeName(holder.getEmployeeId());
        audit(cardId, "CORPORATE_CARD_LIMIT_CHANGED", before == null ? "no limit" : money(before),
                after == null ? "no limit" : money(after), reason);
        log.info("Corporate card {} held by {}: spending limit {} -> {}", cardId, holder.getEmployeeId(), before, after);

        BigDecimal spent = spentDuring(holder);
        String now = after == null ? "There is no spending limit on it any more."
                : "The spending limit is now " + money(after) + " (" + money(spent) + " used, "
                + money(after.subtract(spent).max(BigDecimal.ZERO)) + " left).";
        notificationService.notifyEmployee(holder.getEmployeeId(), NotificationDraft.builder()
                .category(NotificationCategory.INFO)
                .eventType(EVENT_LIMIT_CHANGED)
                .title("Spending limit changed: " + card.displayLabel())
                .message("Finance changed the spending limit on " + card.displayLabel() + ". " + now + " Reason: " + reason)
                .actorName(name)
                .statusLabel("Limit changed")
                .actionLabel("View my cards")
                .link(CARDS_LINK)
                .build());
        return toResponse(card);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardAssignmentResponse> history(UUID cardId) {
        findCard(cardId);
        List<CorporateCardAssignment> rows = assignmentRepository.findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(cardId);
        Map<String, String> names = employeeNames(rows.stream().map(CorporateCardAssignment::getEmployeeId).toList());
        Map<UUID, CorporateCardTripResponse> trips = tripsOf(rows);
        // An issue with no linked report/advance shows the upcoming-trip request it was given for, as the card list does.
        Map<UUID, CorporateCardTripResponse> planned = plannedTripsOf(rows);
        LocalDate today = LocalDate.now(clock);
        Map<UUID, List<CorporateCardUsageResponse>> usages = new HashMap<>();
        Map<UUID, BigDecimal> spent = new HashMap<>();
        for (CorporateCardAssignment a : rows) {
            List<CorporateCardUsageResponse> usage = usageOf(a);
            usages.put(a.getAssignmentId(), usage);
            spent.put(a.getAssignmentId(), usage.stream()
                    .map(u -> u.amount() == null ? BigDecimal.ZERO : u.amount())
                    .reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        Map<UUID, CorporateCardRecoveryResponse> recoveries = recoveriesOf(rows, spent);
        return rows.stream()
                .map(a -> {
                    CorporateCardTripResponse trip = trips.get(a.getAssignmentId());
                    return mapper.toAssignmentResponse(a, names.get(a.getEmployeeId()),
                            trip != null ? trip : planned.get(a.getAssignmentId()), today,
                            usages.get(a.getAssignmentId()), recoveries.get(a.getAssignmentId()));
                })
                .toList();
    }

    /**
     * For each issue given for a company card request: the spend above its limit and how much of it was recovered by
     * salary deduction, waived (Finance's bypass) or repaid, from the request's repayment records, plus what is with
     * Payroll now. A request given several cards shares its recoveries between them in proportion to each one's excess.
     */
    private Map<UUID, CorporateCardRecoveryResponse> recoveriesOf(List<CorporateCardAssignment> rows,
                                                                  Map<UUID, BigDecimal> knownSpent) {
        Map<UUID, CorporateCardRecoveryResponse> out = new HashMap<>();
        if (repaymentRepository == null) {
            return out;
        }
        List<UUID> advanceIds = rows.stream().map(CorporateCardAssignment::getTripCashAdvanceId)
                .filter(Objects::nonNull).distinct().toList();
        if (advanceIds.isEmpty()) {
            return out;
        }
        Set<UUID> cardRequests = cashAdvanceRepository.findAllById(advanceIds).stream()
                .filter(CorporateCardServiceImpl::isCardAdvance)
                .map(CashAdvance::getAdvanceId)
                .collect(Collectors.toSet());
        if (cardRequests.isEmpty()) {
            return out;
        }
        // Every card given for those requests (other cards too), so the recoveries are shared fairly.
        Map<UUID, List<CorporateCardAssignment>> byRequest = assignmentRepository.findByTripCashAdvanceIdIn(cardRequests).stream()
                .collect(Collectors.groupingBy(CorporateCardAssignment::getTripCashAdvanceId));
        Map<UUID, List<CashAdvanceRepayment>> repayments = repaymentRepository.findByCashAdvance_AdvanceIdIn(cardRequests).stream()
                .collect(Collectors.groupingBy(r -> r.getCashAdvance().getAdvanceId()));
        Set<UUID> wanted = rows.stream().map(CorporateCardAssignment::getAssignmentId).collect(Collectors.toSet());

        for (UUID requestId : cardRequests) {
            List<CorporateCardAssignment> given = byRequest.getOrDefault(requestId, List.of());
            Map<UUID, BigDecimal> overBy = new HashMap<>();
            for (CorporateCardAssignment a : given) {
                BigDecimal s = knownSpent.containsKey(a.getAssignmentId()) ? knownSpent.get(a.getAssignmentId()) : spentDuring(a);
                overBy.put(a.getAssignmentId(), a.getSpendLimit() == null ? BigDecimal.ZERO
                        : s.subtract(a.getSpendLimit()).max(BigDecimal.ZERO));
            }
            BigDecimal totalOver = overBy.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal salary = BigDecimal.ZERO;
            BigDecimal waived = BigDecimal.ZERO;
            BigDecimal repaid = BigDecimal.ZERO;
            for (CashAdvanceRepayment r : repayments.getOrDefault(requestId, List.of())) {
                BigDecimal amt = r.getAmount() == null ? BigDecimal.ZERO : r.getAmount();
                if (CashAdvancePayrollPosting.PAYMENT_MODE.equalsIgnoreCase(r.getPaymentMethod())) {
                    salary = salary.add(amt);
                } else if (CashAdvanceUtilizationCalculator.BYPASS_METHOD.equalsIgnoreCase(r.getPaymentMethod())) {
                    waived = waived.add(amt);
                } else {
                    repaid = repaid.add(amt);
                }
            }
            BigDecimal withPayroll = salaryDeductionRequestRepository == null ? BigDecimal.ZERO
                    : salaryDeductionRequestRepository.findByAdvance_AdvanceIdOrderByRequestedAtDesc(requestId).stream()
                    .filter(SalaryDeductionRequest::isOpen)
                    .map(q -> q.getRequestedAmount() == null ? BigDecimal.ZERO : q.getRequestedAmount())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            for (CorporateCardAssignment a : given) {
                if (!wanted.contains(a.getAssignmentId())) {
                    continue;
                }
                BigDecimal over = overBy.get(a.getAssignmentId());
                // This issue's share of the request's recoveries; all of it when it is the only card over its limit.
                BigDecimal share = totalOver.signum() == 0 ? (given.size() == 1 ? BigDecimal.ONE : BigDecimal.ZERO)
                        : over.divide(totalOver, 10, RoundingMode.HALF_UP);
                BigDecimal s = round2(salary.multiply(share));
                BigDecimal w = round2(waived.multiply(share));
                BigDecimal r = round2(repaid.multiply(share));
                BigDecimal p = round2(withPayroll.multiply(share));
                BigDecimal owed = over.subtract(s).subtract(w).subtract(r).max(BigDecimal.ZERO);
                out.put(a.getAssignmentId(), new CorporateCardRecoveryResponse(round2(over), s, w, r, p, round2(owed)));
            }
        }
        return out;
    }

    private static BigDecimal round2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardTransactionsResponse transactions(UUID assignmentId) {
        CorporateCardAssignment a = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Card issue not found: " + assignmentId));
        String name = employeeNames(List.of(a.getEmployeeId())).get(a.getEmployeeId());
        CorporateCardTripResponse trip = tripsOf(List.of(a)).get(a.getAssignmentId());

        List<ExpenseLineItem> items = expenseLineItemRepository.findCardLines(a.getCard().getCardId(), a.getEmployeeId(),
                a.getAssignedFrom(), a.getAssignedTo() != null ? a.getAssignedTo() : OPEN_END);
        List<CorporateCardTransactionsResponse.Line> lines = items.stream()
                .map(l -> new CorporateCardTransactionsResponse.Line(
                        l.getLineItemId(),
                        l.getExpenseDate(),
                        l.getMerchantName(),
                        l.getCategory() != null ? l.getCategory().getCategoryName() : null,
                        l.getDescription(),
                        l.getAmount(),
                        l.getCurrency() != null ? l.getCurrency().getCurrencyCode() : null,
                        l.getBaseAmount(),
                        l.getLineStatus(),
                        l.getReport().getReportId(),
                        l.getReport().getReportNumber(),
                        firstNonBlank(l.getReport().getTitle(), l.getReport().getBusinessPurpose()),
                        l.getReport().getReportStatus() != null ? l.getReport().getReportStatus().name() : null))
                .toList();
        BigDecimal used = items.stream()
                .map(l -> l.getBaseAmount() != null ? l.getBaseAmount() : l.getAmount())
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // What the trip asked for: the cash advance's approved amount (else the amount requested), or the report's total.
        String requestedLabel = null;
        BigDecimal requested = null;
        String currencyCode = items.stream()
                .map(l -> l.getReport().getCurrency())
                .filter(java.util.Objects::nonNull)
                .map(Currency::getCurrencyCode)
                .findFirst().orElse(null);
        if (a.getTripCashAdvanceId() != null) {
            CashAdvance advance = cashAdvanceRepository.findById(a.getTripCashAdvanceId()).orElse(null);
            if (advance != null) {
                requestedLabel = isCardAdvance(advance) ? "Amount needed on card" : "Cash advance requested";
                requested = advance.getApprovedAmount() != null ? advance.getApprovedAmount() : advance.getAmount();
                if (currencyCode == null && advance.getCurrency() != null) {
                    currencyCode = advance.getCurrency().getCurrencyCode();
                }
            }
        } else if (a.getTripReportId() != null) {
            ExpenseReport report = expenseReportRepository.findById(a.getTripReportId()).orElse(null);
            if (report != null) {
                requestedLabel = "Expense report total";
                requested = report.getTotalAmount();
                if (currencyCode == null && report.getCurrency() != null) {
                    currencyCode = report.getCurrency().getCurrencyCode();
                }
            }
        }

        return new CorporateCardTransactionsResponse(a.getAssignmentId(), a.getEmployeeId(), name, a.getAssignedFrom(),
                a.getAssignedTo(), trip, requestedLabel, requested, used, currencyCode, lines);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardTripResponse> tripOptions(String employeeId) {
        if (employeeId == null || employeeId.isBlank()) {
            return List.of();
        }
        String id = employeeId.trim();
        LocalDate today = LocalDate.now(clock);
        List<CorporateCardTripResponse> trips = new ArrayList<>();
        // Only upcoming or ongoing trips: a trip whose end date has passed is done, even if its status is still open.
        expenseReportRepository.findByEmployeeIdAndReportStatusNotIn(id, CLOSED_TRIP_REPORTS).stream()
                .map(CorporateCardServiceImpl::toTrip)
                .filter(t -> t.endDate() == null || !t.endDate().isBefore(today))
                .forEach(trips::add);
        // Cash advances are not offered: cards are their own flow and are never linked to an advance.
        trips.sort(Comparator.comparing(CorporateCardTripResponse::startDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(CorporateCardTripResponse::reference, Comparator.nullsLast(Comparator.naturalOrder())));
        return trips;
    }

    // ------------------------------------------------------------------ employee / manager

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeCorporateCardResponse> myCards(UUID reportId, LocalDate onDate) {
        CurrentUser caller = currentUserService.getCurrentUser();
        String owner = caller.employeeId();
        ExpenseReport report = null;
        if (reportId != null) {
            report = expenseReportRepository.findById(reportId)
                    .orElseThrow(() -> new ResourceNotFoundException("ExpenseReport not found with id: " + reportId));
            boolean privileged = hasRole(caller, RoleConstants.ADMIN) || hasRole(caller, RoleConstants.FINANCE);
            if (!privileged && !Objects.equals(report.getEmployeeId(), caller.employeeId())) {
                throw new AccessDeniedException("You can only see the cards of your own expense report");
            }
            owner = report.getEmployeeId();
        }
        if (owner == null) {
            return List.of();
        }
        ExpenseReport forReport = report;
        List<CorporateCardAssignment> rows = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(owner);
        Map<UUID, CorporateCardTripResponse> trips = tripsOf(rows);
        Map<UUID, LocalDateTime> handBacks = handBacksOf(rows.stream().filter(CorporateCardAssignment::isCurrent).toList());
        return rows.stream()
                .map(a -> {
                    CorporateCardTripResponse trip = trips.get(a.getAssignmentId());
                    String reason = unavailableReason(a, onDate, forReport, trip);
                    BigDecimal spent = a.isCurrent() || a.getSpendLimit() != null ? spentDuring(a) : null;
                    // Only for the owner's own list (not when a report asks which card it may use).
                    List<String> blockers = a.isCurrent() && forReport == null ? returnBlockers(a) : null;
                    boolean selectable = onDate != null && reason == null;
                    // Only for a card that can be chosen: it is what the expense line's cost center is prefilled with.
                    DefaultCostCenter costCenter = selectable ? defaultCostCenter(a.getCard(), a, a.getEmployeeId(), forReport) : null;
                    return mapper.toEmployeeResponse(a, selectable, trip, reason,
                            handBacks.get(a.getAssignmentId()), spent, baseCurrencyCode, blockers,
                            costCenter == null ? null : CorporateCardMapper.costCenter(costCenter.costCenter(), costCenter.source()));
                })
                .sorted(Comparator.comparing(EmployeeCorporateCardResponse::selectable).reversed()
                        .thenComparing(Comparator.comparing(EmployeeCorporateCardResponse::current).reversed()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardResponse> teamCards() {
        String managerId = currentUserService.getEmployeeId();
        if (managerId == null) {
            return List.of();
        }
        List<String> team = employeeCacheRepository.findByManagerEmployeeId(managerId).stream()
                .map(EmployeeCache::getEmployeeId).toList();
        if (team.isEmpty()) {
            return List.of();
        }
        Map<String, String> names = employeeNames(team);
        List<CorporateCardAssignment> held = assignmentRepository.findByEmployeeIdInAndAssignedToIsNull(team);
        Map<UUID, CorporateCardTripResponse> trips = tripsOf(held);
        LocalDate today = LocalDate.now(clock);
        return held.stream()
                .map(a -> mapper.toResponse(a.getCard(), a, names.get(a.getEmployeeId()), trips.get(a.getAssignmentId()), today))
                .sorted(Comparator.comparing(r -> r.currentHolder().employeeName() == null ? "" : r.currentHolder().employeeName()))
                .toList();
    }

    // ------------------------------------------------------------------ spending limits

    /**
     * Card holdings an expense report charges or was given for, with how much of each one's spending limit is used.
     * "Spent" counts the employee's charges on the card during the whole holding, on any report, so a trip split over
     * two reports is still held to one limit. Over the limit never blocks anything; it is shown to reviewers.
     */
    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardLimitResponse> limitsForReport(UUID reportId) {
        ExpenseReport report = expenseReportRepository.findById(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("ExpenseReport not found with id: " + reportId));
        assertCanSeeReportCards(report);
        return limitsOf(report);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isOverCardLimit(UUID reportId) {
        return expenseReportRepository.findById(reportId)
                .map(r -> limitsOf(r).stream().anyMatch(CorporateCardLimitResponse::overLimit))
                .orElse(false);
    }

    private List<CorporateCardLimitResponse> limitsOf(ExpenseReport report) {
        UUID reportId = report.getReportId();
        String owner = report.getEmployeeId();
        if (owner == null) {
            return List.of();
        }
        List<ExpenseLineItem> cardLines = expenseLineItemRepository.findByReport_ReportId(reportId).stream()
                .filter(l -> l.getCorporateCard() != null && l.getExpenseDate() != null)
                .toList();
        List<CorporateCardAssignment> holdings = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(owner).stream()
                .filter(a -> (a.hasTrip() && tripMatches(a, report))
                        || cardLines.stream().anyMatch(l -> l.getCorporateCard().getCardId().equals(a.getCard().getCardId())
                        && a.covers(l.getExpenseDate())))
                .toList();
        Map<UUID, CorporateCardTripResponse> trips = tripsOf(holdings);
        String reason = overLimitReason(reportId);
        return holdings.stream()
                .map(a -> toLimit(a, trips.get(a.getAssignmentId()), reason))
                .sorted(Comparator.comparing(CorporateCardLimitResponse::assignedFrom, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /** The employee's latest reason for going over the limit on this report, given when submitting it; null if none. */
    private String overLimitReason(UUID reportId) {
        return auditLogRepository.findByEntityNameAndActionAndEntityIdInOrderByPerformedAtDesc("ExpenseReport",
                        OVER_LIMIT_REASON_ACTION, List.of(reportId)).stream()
                .map(AuditLog::getNewValue)
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    private CorporateCardLimitResponse toLimit(CorporateCardAssignment a, CorporateCardTripResponse trip, String reason) {
        BigDecimal limit = a.getSpendLimit();
        BigDecimal spent = spentDuring(a);
        BigDecimal remaining = limit == null ? null : limit.subtract(spent).max(BigDecimal.ZERO);
        BigDecimal overBy = limit == null ? null : spent.subtract(limit).max(BigDecimal.ZERO);
        return new CorporateCardLimitResponse(a.getAssignmentId(), a.getCard().getCardId(), a.getCard().displayLabel(),
                a.getEmployeeId(), a.getAssignedFrom(), a.getAssignedTo(), trip, limit, spent, remaining, overBy,
                overBy != null && overBy.signum() > 0, baseCurrencyCode, reason);
    }

    /** Charged on the card by its holder during this holding (base currency); zero when nothing. */
    private BigDecimal spentDuring(CorporateCardAssignment a) {
        BigDecimal sum = expenseLineItemRepository.sumCardSpend(a.getCard().getCardId(), a.getEmployeeId(),
                a.getAssignedFrom(), a.getAssignedTo() != null ? a.getAssignedTo() : OPEN_END);
        return sum == null ? BigDecimal.ZERO : sum;
    }

    /** Owner, Admin/Finance, the owner's reporting manager, or anyone assigned to approve the report (or acting for them). */
    private void assertCanSeeReportCards(ExpenseReport report) {
        CurrentUser caller = currentUserService.getCurrentUser();
        String me = caller.employeeId();
        if (Objects.equals(report.getEmployeeId(), me)
                || hasRole(caller, RoleConstants.ADMIN) || hasRole(caller, RoleConstants.FINANCE)
                || hasRole(caller, RoleConstants.FINANCE_EXECUTIVE)) {
            return;
        }
        if (me != null) {
            boolean manager = employeeCacheRepository.findByEmployeeId(report.getEmployeeId())
                    .map(EmployeeCache::getManagerEmployeeId)
                    .map(String::trim)
                    .filter(me::equals)
                    .isPresent();
            if (manager) {
                return;
            }
            if (approvalAssignmentRepository != null && approvalAssignmentRepository
                    .findByLevelInstance_Report_ReportId(report.getReportId()).stream()
                    .anyMatch(x -> me.equals(x.getApproverId())
                            || (delegationService != null && delegationService.canAct(me, x.getApproverId())))) {
                return;
            }
        }
        throw new AccessDeniedException("You may not see the company cards of this report.");
    }

    /** "INR 40,000.00": an amount in the organization base currency. */
    private String money(BigDecimal amount) {
        return baseCurrencyCode + " " + String.format("%,.2f", amount);
    }

    // ------------------------------------------------------------------ expense lines

    /**
     * Card rules for an expense line:
     * <ol>
     *   <li>Not COMPANY_CARD: the line carries no card.</li>
     *   <li>COMPANY_CARD and no card chosen: picked automatically when the owner held exactly one usable card on the
     *       expense date; refused when they held none (company card is then not a valid payment method) or several.</li>
     *   <li>The chosen card must have been assigned to the owner on the expense date.</li>
     *   <li>A BLOCKED or CLOSED card cannot be newly chosen; a line saved with it before may keep it.</li>
     *   <li>A card given for a trip can only be charged on that trip's report (when the report is known); a line saved
     *       with it before may keep it.</li>
     * </ol>
     */
    @Override
    public CorporateCard resolveCardForLine(String ownerEmployeeId, EmployeePaymentMethod method, UUID requestedCardId,
                                            LocalDate expenseDate, UUID previousCardId) {
        return resolveCardForLine(null, ownerEmployeeId, method, requestedCardId, expenseDate, previousCardId);
    }

    @Override
    public CorporateCard resolveCardForLine(ExpenseReport report, String ownerEmployeeId, EmployeePaymentMethod method,
                                            UUID requestedCardId, LocalDate expenseDate, UUID previousCardId) {
        if (method != EmployeePaymentMethod.COMPANY_CARD) {
            return null;
        }
        if (expenseDate == null) {
            throw new IllegalArgumentException("Enter the expense date before choosing the company card.");
        }
        List<CorporateCardAssignment> heldThatDay = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(ownerEmployeeId)
                .stream().filter(a -> a.covers(expenseDate)).toList();

        if (requestedCardId == null) {
            List<CorporateCard> usable = heldThatDay.stream()
                    .filter(a -> tripMatches(a, report) || a.getCard().getCardId().equals(previousCardId))
                    .map(CorporateCardAssignment::getCard)
                    .filter(c -> c.getStatus() == CorporateCardStatus.ACTIVE || c.getCardId().equals(previousCardId))
                    .distinct().toList();
            if (usable.isEmpty() && heldThatDay.stream().anyMatch(a -> !tripMatches(a, report))) {
                CorporateCardAssignment other = heldThatDay.stream().filter(a -> !tripMatches(a, report)).findFirst().orElseThrow();
                throw new BusinessRuleViolationException(otherTripMessage(other, ownerEmployeeId));
            }
            if (usable.isEmpty()) {
                throw new BusinessRuleViolationException("No company card was assigned on " + DAY.format(expenseDate)
                        + ". Choose how the expense was really paid, or ask Finance to assign the card from that date.");
            }
            if (usable.size() > 1) {
                throw new BusinessRuleViolationException("More than one company card was assigned on "
                        + DAY.format(expenseDate) + ". Choose which card was used.");
            }
            return usable.get(0);
        }

        CorporateCard card = findCard(requestedCardId);
        if (heldThatDay.stream().noneMatch(a -> a.getCard().getCardId().equals(requestedCardId))) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " was not assigned to "
                    + employeeName(ownerEmployeeId) + " on " + DAY.format(expenseDate)
                    + ". Choose a card that was held on the expense date.");
        }
        boolean keepsSameCard = requestedCardId.equals(previousCardId);
        if (!keepsSameCard) {
            List<CorporateCardAssignment> forCard = heldThatDay.stream()
                    .filter(a -> a.getCard().getCardId().equals(requestedCardId)).toList();
            if (forCard.stream().noneMatch(a -> tripMatches(a, report))) {
                throw new BusinessRuleViolationException(otherTripMessage(forCard.get(0), ownerEmployeeId));
            }
        }
        if (card.getStatus() != CorporateCardStatus.ACTIVE && !keepsSameCard) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is " + card.getStatus()
                    + " and cannot be chosen on an expense.");
        }
        return card;
    }

    // ------------------------------------------------------------------ cost center

    @Override
    @Transactional(readOnly = true)
    public CostCenter defaultCostCenterForLine(CorporateCard card, ExpenseReport report, String ownerEmployeeId,
                                               LocalDate expenseDate) {
        if (card == null) {
            return null;
        }
        CorporateCardAssignment holding = ownerEmployeeId == null || expenseDate == null ? null
                : assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(ownerEmployeeId).stream()
                .filter(a -> a.getCard() != null && card.getCardId().equals(a.getCard().getCardId()) && a.covers(expenseDate))
                .findFirst().orElse(null);
        DefaultCostCenter result = defaultCostCenter(card, holding, ownerEmployeeId, report);
        return result == null ? null : result.costCenter();
    }

    /** A cost center and where it came from (a {@link CardCostCenterResponse} source). */
    private record DefaultCostCenter(CostCenter costCenter, String source) {
    }

    /**
     * What spend on {@code card} defaults to (null when nothing can be worked out):
     * <ul>
     *   <li>Any card with its own (active) cost center: that one (for a named card, the department it belongs to).</li>
     *   <li>Named card without one: the holder's home cost center, i.e. an active cost center of their department.</li>
     *   <li>Pooled card without one: the cost center of the trip it is checked out for ({@code holding}'s trip report
     *       or cash advance), else the cost center of {@code report}, the trip's expense report.</li>
     * </ul>
     */
    private DefaultCostCenter defaultCostCenter(CorporateCard card, CorporateCardAssignment holding, String holderId,
                                                ExpenseReport report) {
        if (isActiveCostCenter(card.getCostCenter())) {
            return new DefaultCostCenter(card.getCostCenter(), CardCostCenterResponse.CARD);
        }
        if (card.getCardType() == CorporateCardType.INDIVIDUAL) {
            CostCenter home = homeCostCenter(holderId, report);
            return home == null ? null : new DefaultCostCenter(home, CardCostCenterResponse.HOME);
        }
        CostCenter trip = tripCostCenter(holding, report);
        return trip == null ? null : new DefaultCostCenter(trip, CardCostCenterResponse.TRIP);
    }

    /**
     * The employee's home cost center: an active cost center of their department. When the department has several,
     * the report's own cost center if it is one of them, else the first by code.
     */
    private CostCenter homeCostCenter(String employeeId, ExpenseReport report) {
        if (costCenterRepository == null || employeeId == null) {
            return null;
        }
        String department = employeeCacheRepository.findByEmployeeId(employeeId)
                .map(EmployeeCache::getDepartmentUuid).orElse(null);
        if (department == null || department.isBlank()) {
            return null;
        }
        UUID departmentUuid;
        try {
            departmentUuid = UUID.fromString(department.trim());
        } catch (IllegalArgumentException e) {
            log.warn("EmployeeCache.departmentUuid '{}' of {} is not a valid UUID", department, employeeId);
            return null;
        }
        List<CostCenter> home = costCenterRepository.findByDepartmentUuidOrderByCostCenterCodeAsc(departmentUuid).stream()
                .filter(CorporateCardServiceImpl::isActiveCostCenter).toList();
        CostCenter reportCostCenter = report != null ? report.getCostCenter() : null;
        if (reportCostCenter != null && home.stream().anyMatch(cc -> cc.getCostCenterId().equals(reportCostCenter.getCostCenterId()))) {
            return reportCostCenter;
        }
        return home.isEmpty() ? null : home.get(0);
    }

    /** The cost center of the trip a pooled card is checked out for, else of {@code report}; null when neither has one. */
    private CostCenter tripCostCenter(CorporateCardAssignment holding, ExpenseReport report) {
        if (holding != null && holding.getTripReportId() != null) {
            ExpenseReport trip = report != null && holding.getTripReportId().equals(report.getReportId()) ? report
                    : expenseReportRepository.findById(holding.getTripReportId()).orElse(null);
            if (trip != null && isActiveCostCenter(trip.getCostCenter())) {
                return trip.getCostCenter();
            }
        } else if (holding != null && holding.getTripCashAdvanceId() != null) {
            CostCenter advance = cashAdvanceRepository.findById(holding.getTripCashAdvanceId())
                    .map(CashAdvance::getCostCenter).orElse(null);
            if (isActiveCostCenter(advance)) {
                return advance;
            }
        }
        return report != null && isActiveCostCenter(report.getCostCenter()) ? report.getCostCenter() : null;
    }

    /** A pooled card's dedicated cost center from the form: must be active unless it is the one the card already had. */
    /**
     * The card configuration a card is onboarded from. It must be active, unless the card already uses it (a
     * deactivated configuration stops new cards, not edits to existing ones).
     */
    private CorporateCardProfile findProfile(UUID profileId, UUID previousProfileId) {
        if (profileId == null) {
            return null;
        }
        if (profileRepository == null) {
            throw new BusinessRuleViolationException("Card configurations are not available.");
        }
        CorporateCardProfile profile = profileRepository.findById(profileId)
                .orElseThrow(() -> new ResourceNotFoundException("Card configuration not found with id: " + profileId));
        if (!profile.isActive() && !profileId.equals(previousProfileId)) {
            throw new BusinessRuleViolationException("Card configuration \"" + profile.getName()
                    + "\" is inactive. Activate it in Masters, or pick another one.");
        }
        return profile;
    }

    /**
     * The request as the card will be saved: a configuration's type, network, bank and currency win; its cost center
     * and default limit fill those fields only when the form left them empty. Without a configuration, type, network
     * and bank are required.
     */
    /**
     * A card entered by hand (no configuration) must name an active bank and network from their masters, as the
     * masters spell them; a card keeps the bank and network it already had. A configuration's bank and network were
     * checked when the configuration was saved.
     */
    private CorporateCardRequest withMasters(CorporateCardRequest r, CorporateCardProfile profile, String previousBank,
                                             String previousNetwork) {
        if (profile != null) {
            return r;
        }
        String bank = bankService != null ? bankService.requireActiveBank(r.issuingBank(), previousBank) : r.issuingBank();
        String network = networkService != null ? networkService.requireActiveNetwork(r.network(), previousNetwork)
                : r.network() == null ? null : r.network().trim().toUpperCase();
        return new CorporateCardRequest(r.nickname(), r.lastFour(), network, bank, r.cardType(), r.currencyId(),
                r.creditLimit(), r.notes(), r.costCenterId(), r.cardProfileId());
    }

    static CorporateCardRequest withProfile(CorporateCardRequest r, CorporateCardProfile p) {
        if (p == null) {
            if (r.cardType() == null || r.network() == null || r.network().isBlank() || r.issuingBank() == null || r.issuingBank().isBlank()) {
                throw new BusinessRuleViolationException("Card type, network and issuing bank are required"
                        + " when the card is not onboarded from a card configuration.");
            }
            return r;
        }
        UUID currencyId = p.getCurrency() != null ? p.getCurrency().getCurrencyId() : r.currencyId();
        UUID costCenterId = r.costCenterId() != null ? r.costCenterId()
                : p.getCostCenter() != null ? p.getCostCenter().getCostCenterId() : null;
        BigDecimal limit = r.creditLimit() != null ? r.creditLimit() : p.getDefaultCreditLimit();
        return new CorporateCardRequest(r.nickname(), r.lastFour(), p.getNetwork(), p.getIssuingBank(), p.getCardType(),
                currencyId, limit, r.notes(), costCenterId, p.getProfileId());
    }

    private CostCenter findCardCostCenter(CorporateCardRequest request, UUID previousCostCenterId) {
        if (request.costCenterId() == null) {
            return null;
        }
        if (costCenterRepository == null) {
            throw new IllegalStateException("Cost centers are not available");
        }
        CostCenter cc = costCenterRepository.findById(request.costCenterId())
                .orElseThrow(() -> new ResourceNotFoundException("Cost center not found with id: " + request.costCenterId()));
        if (!isActiveCostCenter(cc) && !cc.getCostCenterId().equals(previousCostCenterId)) {
            throw new BusinessRuleViolationException("Cost center " + cc.getCostCenterCode() + " is not Active and cannot be chosen.");
        }
        return cc;
    }

    private static boolean isActiveCostCenter(CostCenter cc) {
        return cc != null && COST_CENTER_ACTIVE.equalsIgnoreCase(cc.getStatus());
    }

    // ------------------------------------------------------------------ helpers

    private CorporateCardResponse toResponse(CorporateCard card) {
        CorporateCardAssignment holder = card.getCardId() == null ? null
                : assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId()).orElse(null);
        if (holder == null) {
            return mapper.toResponse(card, null, null);
        }
        return mapper.toResponse(card, holder, employeeName(holder.getEmployeeId()),
                tripsOf(List.of(holder)).get(holder.getAssignmentId()), LocalDate.now(clock));
    }

    // ------------------------------------------------------------------ trips

    /**
     * The card return date and the advance's settlement date track different things (card back to Finance at the trip
     * end; expenses settled later), but the card must never be due back after the advance is due to be settled.
     * The settlement date comes from the advance, or from the advance a trip report is linked to; no date, no check.
     */
    /** ", due 21 Dec 2026" for the audit trail, or nothing when there is no return date. */
    private static String dueSuffix(LocalDate due) {
        return due == null ? "" : ", due " + DAY.format(due);
    }

    /** A pooled card is returned between the trip end and this many days after it. */
    static final int RETURN_WINDOW_DAYS = 30;

    /**
     * The card return date must fall between the trip's end and {@link #RETURN_WINDOW_DAYS} days after it. No trip, or
     * a trip without an end date, no check.
     */
    private static void assertReturnWithinWindow(LocalDate expectedReturn, CorporateCardTripResponse trip) {
        if (expectedReturn == null || trip == null || trip.endDate() == null) {
            return;
        }
        LocalDate end = trip.endDate();
        if (expectedReturn.isBefore(end)) {
            throw new IllegalArgumentException("The card return date (" + DAY.format(expectedReturn) + ") can't be before"
                    + " the trip ends (" + DAY.format(end) + ").");
        }
        if (expectedReturn.isAfter(end.plusDays(RETURN_WINDOW_DAYS))) {
            throw new IllegalArgumentException("The card must be returned within " + RETURN_WINDOW_DAYS + " days after the"
                    + " trip ends (" + DAY.format(end) + "), so by " + DAY.format(end.plusDays(RETURN_WINDOW_DAYS)) + " at the latest.");
        }
    }

    private void assertReturnNotAfterSettlement(LocalDate expectedReturn, UUID tripReportId, UUID tripCashAdvanceId) {
        if (expectedReturn == null) {
            return;
        }
        CashAdvance advance = null;
        if (tripCashAdvanceId != null) {
            advance = cashAdvanceRepository.findById(tripCashAdvanceId).orElse(null);
        } else if (tripReportId != null) {
            advance = expenseReportRepository.findById(tripReportId).map(ExpenseReport::getCashAdvance).orElse(null);
        }
        LocalDate settleBy = advance == null ? null : advance.getSettlementDueDate();
        if (settleBy != null && expectedReturn.isAfter(settleBy)) {
            throw new IllegalArgumentException("The card return date (" + DAY.format(expectedReturn) + ") cannot be after"
                    + " the advance's settlement date (" + DAY.format(settleBy) + "). The card comes back first, usually"
                    + " at the trip end; the expenses are settled after that.");
        }
    }

    /** Checks a trip for an assignment: at most one of the two, the employee's own, and still open. Null when neither. */
    private CorporateCardTripResponse resolveTrip(UUID tripReportId, UUID tripCashAdvanceId, String employeeId, String employeeName) {
        if (tripReportId != null && tripCashAdvanceId != null) {
            throw new IllegalArgumentException("Choose either the expense report or the cash advance as the trip, not both.");
        }
        if (tripReportId != null) {
            ExpenseReport report = expenseReportRepository.findById(tripReportId)
                    .orElseThrow(() -> new ResourceNotFoundException("ExpenseReport not found with id: " + tripReportId));
            if (!Objects.equals(report.getEmployeeId(), employeeId)) {
                throw new BusinessRuleViolationException("Report " + report.getReportNumber() + " does not belong to "
                        + employeeName + ". Choose one of their own trips.");
            }
            if (report.getReportStatus() != null && CLOSED_TRIP_REPORTS.contains(report.getReportStatus())) {
                throw new BusinessRuleViolationException("Report " + report.getReportNumber() + " is "
                        + report.getReportStatus() + ". A card can only be given for an open trip.");
            }
            return toTrip(report);
        }
        if (tripCashAdvanceId != null) {
            CashAdvance advance = cashAdvanceRepository.findById(tripCashAdvanceId)
                    .orElseThrow(() -> new ResourceNotFoundException("CashAdvance not found with id: " + tripCashAdvanceId));
            if (!Objects.equals(advance.getEmployeeId(), employeeId)) {
                throw new BusinessRuleViolationException("Cash advance " + advance.getAdvanceNumber() + " does not belong to "
                        + employeeName + ". Choose one of their own trips.");
            }
            if (isClosedAdvance(advance)) {
                throw new BusinessRuleViolationException("Cash advance " + advance.getAdvanceNumber() + " is "
                        + advance.getStatus() + ". A card can only be given for an open trip.");
            }
            return toTrip(advance);
        }
        return null;
    }

    /** The trip of each assignment that names one, keyed by assignment id. A deleted report or advance shows as removed. */
    private Map<UUID, CorporateCardTripResponse> tripsOf(Collection<CorporateCardAssignment> assignments) {
        Set<UUID> reportIds = new HashSet<>();
        Set<UUID> advanceIds = new HashSet<>();
        for (CorporateCardAssignment a : assignments) {
            if (a.getTripReportId() != null) {
                reportIds.add(a.getTripReportId());
            } else if (a.getTripCashAdvanceId() != null) {
                advanceIds.add(a.getTripCashAdvanceId());
            }
        }
        if (reportIds.isEmpty() && advanceIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ExpenseReport> reports = reportIds.isEmpty() ? Map.of()
                : expenseReportRepository.findAllById(reportIds).stream()
                .collect(Collectors.toMap(ExpenseReport::getReportId, Function.identity(), (a, b) -> a));
        Map<UUID, CashAdvance> advances = advanceIds.isEmpty() ? Map.of()
                : cashAdvanceRepository.findAllById(advanceIds).stream()
                .collect(Collectors.toMap(CashAdvance::getAdvanceId, Function.identity(), (a, b) -> a));
        Map<UUID, CorporateCardTripResponse> out = new LinkedHashMap<>();
        for (CorporateCardAssignment a : assignments) {
            if (a.getTripReportId() != null) {
                ExpenseReport r = reports.get(a.getTripReportId());
                out.put(a.getAssignmentId(), r != null ? toTrip(r)
                        : removedTrip(CorporateCardTripResponse.EXPENSE_REPORT, a.getTripReportId()));
            } else if (a.getTripCashAdvanceId() != null) {
                CashAdvance c = advances.get(a.getTripCashAdvanceId());
                out.put(a.getAssignmentId(), c != null ? toTrip(c)
                        : removedTrip(CorporateCardTripResponse.CASH_ADVANCE, a.getTripCashAdvanceId()));
            }
        }
        return out;
    }

    static CorporateCardTripResponse toTrip(ExpenseReport r) {
        return new CorporateCardTripResponse(CorporateCardTripResponse.EXPENSE_REPORT, r.getReportId(), r.getReportNumber(),
                firstNonBlank(r.getTitle(), r.getBusinessPurpose()), r.getTripStartDate(), r.getTripEndDate(),
                r.getReportStatus() != null ? r.getReportStatus().name() : null, false);
    }

    static CorporateCardTripResponse toTrip(CashAdvance a) {
        return new CorporateCardTripResponse(CorporateCardTripResponse.CASH_ADVANCE, a.getAdvanceId(), a.getAdvanceNumber(),
                firstNonBlank(a.getTitle(), a.getPurpose()), a.getExpectedTripStartDate(), a.getExpectedTripEndDate(),
                a.getStatus(), false);
    }

    private static CorporateCardTripResponse removedTrip(String type, UUID id) {
        return new CorporateCardTripResponse(type, id, null, null, null, null, null, true);
    }

    static boolean isClosedAdvance(CashAdvance a) {
        return a.getStatus() != null && CLOSED_TRIP_ADVANCES.contains(a.getStatus().trim().toUpperCase());
    }

    /** True for a company card request stored as a cash advance (no cash on it). */
    public static boolean isCardAdvance(CashAdvance a) {
        return a != null && CARD_ADVANCE_TYPE.equalsIgnoreCase(a.getRequestType());
    }

    /**
     * True when the report settles cash paid to the employee: it is linked to an advance that is not a company card
     * request. A report on a card request is linked only so the trip's card can be charged on it; no cash was paid, so
     * for money, budget and deadlines it is treated like a report without an advance.
     */
    public static boolean hasCashAdvance(ExpenseReport report) {
        return report != null && report.getCashAdvance() != null && !isCardAdvance(report.getCashAdvance());
    }

    /** A card was issued (or linked) for this card advance: it moves from requested to issued. Other advances: no-op. */
    private void markCardIssued(UUID advanceId) {
        if (advanceId == null) {
            return;
        }
        cashAdvanceRepository.findById(advanceId)
                .filter(CorporateCardServiceImpl::isCardAdvance)
                .filter(a -> CARD_REQUESTED.equalsIgnoreCase(a.getStatus()))
                .ifPresent(a -> {
                    a.setStatus(CARD_ISSUED);
                    cashAdvanceRepository.save(a);
                });
    }

    /** The card of this card advance came back: the request is done. Other advances: no-op. */
    private void markCardReturned(UUID advanceId) {
        if (advanceId == null) {
            return;
        }
        cashAdvanceRepository.findById(advanceId)
                .filter(CorporateCardServiceImpl::isCardAdvance)
                .filter(a -> CARD_ISSUED.equalsIgnoreCase(a.getStatus()) || CARD_REQUESTED.equalsIgnoreCase(a.getStatus()))
                .ifPresent(a -> {
                    boolean stillHeld = assignmentRepository.findByTripCashAdvanceIdOrderByAssignedFromDescAssignedAtDesc(advanceId)
                            .stream().anyMatch(x -> x.getAssignedTo() == null);
                    if (stillHeld) {
                        return; // another card given for the same trip is still out: settling waits for it
                    }
                    // Settled like a cash advance: spend above the card limit is owed back, so the request waits for
                    // settlement (salary deduction, or Finance's bypass). Within the limit, it is done.
                    BigDecimal owed = balanceCalculator != null ? balanceCalculator.outstanding(a) : BigDecimal.ZERO;
                    String status = owed.signum() > 0 ? CashAdvanceBalanceRules.STATUS_SETTLEMENT_PENDING : "CLOSED";
                    a.setOutstandingBalance(owed);
                    a.setStatus(status);
                    CashAdvanceBalanceRules.stampSettlement(a, status, currentUserService.getActorId());
                    cashAdvanceRepository.save(a);
                });
    }

    /** True when the card may be charged on {@code report}: no trip named, report unknown, or the report is that trip. */
    private static boolean tripMatches(CorporateCardAssignment a, ExpenseReport report) {
        if (!a.hasTrip() || report == null) {
            return true;
        }
        if (a.getTripReportId() != null) {
            return a.getTripReportId().equals(report.getReportId());
        }
        return report.getCashAdvance() != null && a.getTripCashAdvanceId().equals(report.getCashAdvance().getAdvanceId());
    }

    /** Why the card cannot be chosen on an expense of {@code onDate} on {@code report}; null when it can or nothing was asked. */
    private static String unavailableReason(CorporateCardAssignment a, LocalDate onDate, ExpenseReport report,
                                            CorporateCardTripResponse trip) {
        if (onDate == null) {
            return null;
        }
        if (!a.covers(onDate)) {
            return "Not held on " + DAY.format(onDate) + ".";
        }
        if (a.getCard().getStatus() != CorporateCardStatus.ACTIVE) {
            return "The card is " + a.getCard().getStatus() + ".";
        }
        if (!tripMatches(a, report)) {
            return "Given for trip " + (trip != null ? tripLabel(trip) : "another trip") + ". Use it on that trip's report.";
        }
        return null;
    }

    private String otherTripMessage(CorporateCardAssignment a, String ownerEmployeeId) {
        CorporateCardTripResponse trip = tripsOf(List.of(a)).get(a.getAssignmentId());
        return "Card " + a.getCard().displayLabel() + " was given to " + employeeName(ownerEmployeeId) + " for trip "
                + (trip != null ? tripLabel(trip) : "another trip")
                + ". It can only be charged on that trip's expense report. Add this expense to that report, or choose how it was really paid.";
    }

    static String tripLabel(CorporateCardTripResponse trip) {
        if (trip.removed()) {
            return "(removed)";
        }
        String ref = trip.reference() != null ? trip.reference() : String.valueOf(trip.id());
        return trip.title() != null ? ref + " (" + trip.title() + ")" : ref;
    }

    /**
     * Report statuses whose card lines no longer hold back the card's return: fully approved or later, or abandoned /
     * finally rejected (no claim is left on them).
     */
    private static final Set<ReportStatus> RETURN_SETTLED_STATUSES = EnumSet.of(ReportStatus.APPROVED,
            ReportStatus.CLOSED, ReportStatus.REIMBURSED, ReportStatus.REJECTED, ReportStatus.CANCELLED);

    /**
     * Why the holder cannot hand the card back yet: one entry per report with expenses on this card (during this
     * holding) that are not yet approved by the Manager and Finance, saying what is left to do. Empty when none.
     */
    private List<String> returnBlockers(CorporateCardAssignment a) {
        List<ExpenseLineItem> open = expenseLineItemRepository.findUnapprovedCardLines(a.getCard().getCardId(),
                a.getEmployeeId(), a.getAssignedFrom(), a.getAssignedTo() != null ? a.getAssignedTo() : OPEN_END,
                RETURN_SETTLED_STATUSES);
        if (open == null || open.isEmpty()) {
            return List.of();
        }
        Map<UUID, ExpenseReport> reports = new LinkedHashMap<>();
        Map<UUID, Long> counts = new LinkedHashMap<>();
        for (ExpenseLineItem line : open) {
            ExpenseReport r = line.getReport();
            reports.putIfAbsent(r.getReportId(), r);
            counts.merge(r.getReportId(), 1L, Long::sum);
        }
        return reports.values().stream()
                .map(r -> {
                    String name = firstNonBlank(r.getReportNumber(), firstNonBlank(r.getTitle(), "an expense report"));
                    long n = counts.get(r.getReportId());
                    String lines = n + " expense" + (n == 1 ? "" : "s");
                    return name + ": " + lines + " " + returnStep(r.getReportStatus(), n == 1);
                })
                .toList();
    }

    private static String returnStep(ReportStatus status, boolean one) {
        if (status == null) {
            return "not yet approved";
        }
        return switch (status) {
            case DRAFT -> "in a draft, submit the report";
            case AWAITING_CORRECTION, QUERY_RAISED -> "to correct and resubmit";
            case POLICY_REJECTED -> "blocked by policy, fix and resubmit";
            case PENDING_FINANCE_VERIFICATION -> "waiting for Finance";
            case PENDING_APPROVAL, SUBMITTED -> (one ? "is" : "are") + " waiting for approval";
            default -> "not yet approved";
        };
    }

    /** Per report, where the card was charged while this assignment was open. */
    private List<CorporateCardUsageResponse> usageOf(CorporateCardAssignment a) {
        List<Object[]> rows = expenseLineItemRepository.summarizeCardUsage(a.getCard().getCardId(), a.getEmployeeId(),
                a.getAssignedFrom(), a.getAssignedTo() != null ? a.getAssignedTo() : OPEN_END);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Set<UUID> ids = rows.stream().map(r -> (UUID) r[0]).collect(Collectors.toSet());
        Map<UUID, ExpenseReport> reports = expenseReportRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(ExpenseReport::getReportId, Function.identity(), (x, y) -> x));
        return rows.stream()
                .map(r -> {
                    ExpenseReport report = reports.get((UUID) r[0]);
                    return new CorporateCardUsageResponse(
                            (UUID) r[0],
                            report != null ? report.getReportNumber() : null,
                            report != null ? firstNonBlank(report.getTitle(), report.getBusinessPurpose()) : null,
                            report != null && report.getReportStatus() != null ? report.getReportStatus().name() : null,
                            r[1] == null ? 0L : ((Number) r[1]).longValue(),
                            r[2] == null ? BigDecimal.ZERO : (BigDecimal) r[2],
                            report != null && report.getCurrency() != null ? report.getCurrency().getCurrencyCode() : null,
                            (LocalDate) r[3],
                            (LocalDate) r[4]);
                })
                .sorted(Comparator.comparing(CorporateCardUsageResponse::firstExpenseDate,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        return b != null && !b.isBlank() ? b.trim() : null;
    }

    private CorporateCard findCard(UUID cardId) {
        return cardRepository.findById(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Corporate card not found with id: " + cardId));
    }


    private Currency findCurrency(UUID currencyId) {
        if (currencyId == null) {
            return null;
        }
        return currencyRepository.findById(currencyId)
                .orElseThrow(() -> new ResourceNotFoundException("Currency not found with id: " + currencyId));
    }

    private void assertNicknameFree(String nickname, UUID currentCardId) {
        cardRepository.findByNicknameIgnoreCase(nickname.trim()).ifPresent(existing -> {
            if (!existing.getCardId().equals(currentCardId)) {
                throw new DuplicateResourceException("A card named \"" + nickname.trim() + "\" already exists. Use a different nickname.");
            }
        });
    }

    private void assertNotAlreadyRegistered(CorporateCardRequest request, UUID currentCardId) {
        boolean clash = cardRepository.findByIssuingBankIgnoreCaseAndNetworkAndLastFourAndStatusNot(
                        request.issuingBank().trim(), request.network(), request.lastFour().trim(), CorporateCardStatus.CLOSED)
                .stream().anyMatch(c -> !c.getCardId().equals(currentCardId));
        if (clash) {
            throw new DuplicateResourceException("A " + request.issuingBank().trim() + " " + request.network()
                    + " card ending " + request.lastFour().trim() + " is already registered.");
        }
    }

    private String describe(CorporateCard card) {
        return card.displayLabel() + ", type " + card.getCardType()
                        + ", limit " + (card.getCreditLimit() != null ? card.getCreditLimit().toPlainString() : "-")
                        + ", cost center " + (card.getCostCenter() != null ? card.getCostCenter().getCostCenterCode() : "-");
    }

    // ------------------------------------------------------------------ return tracking

    @Override
    public EmployeeCorporateCardResponse reportHandedBack(UUID assignmentId, String note) {
        String me = currentUserService.getEmployeeId();
        CorporateCardAssignment holding = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Card assignment not found with id: " + assignmentId));
        if (me == null || !me.equals(holding.getEmployeeId())) {
            throw new AccessDeniedException("You can only report the return of a card assigned to you.");
        }
        CorporateCard card = holding.getCard();
        if (!holding.isCurrent()) {
            throw new BusinessRuleViolationException("Finance already recorded " + card.displayLabel() + " as returned on "
                    + DAY.format(holding.getAssignedTo()) + ".");
        }
        List<String> blockers = returnBlockers(holding);
        if (!blockers.isEmpty()) {
            throw new BusinessRuleViolationException("You can return " + card.displayLabel()
                    + " once every expense paid with it is added and approved by your manager and Finance. Still open: "
                    + String.join("; ", blockers) + ".");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime last = handBacksOf(List.of(holding)).get(assignmentId);
        if (last != null && last.plusHours(24).isAfter(now)) {
            throw new BusinessRuleViolationException("You told Finance on " + WHEN.format(last)
                    + ". They will confirm once they check the card. You can send a reminder after "
                    + WHEN.format(last.plusHours(24)) + ".");
        }

        String cleanNote = trimToNull(note);
        String name = employeeName(me);
        auditLogRepository.save(AuditLog.builder()
                .entityName(ASSIGNMENT_ENTITY)
                .entityId(assignmentId)
                .action(EVENT_HANDBACK)
                .newValue(name + " (" + me + ") says " + card.displayLabel() + " was handed back to Finance")
                .reason(cleanNote)
                .performedBy(currentUserService.getActorId())
                .performedAt(now)
                .source(AuditSource.EMPLOYEE)
                .build());
        notificationService.notifyRole(NotificationService.ROLE_FINANCE, NotificationDraft.builder()
                .category(NotificationCategory.ACTION_REQUIRED)
                .eventType(EVENT_HANDBACK)
                .title((last != null ? "Reminder: " : "") + name + " handed back " + card.displayLabel())
                .message(name + " says they handed back " + card.displayLabel() + "."
                        + (cleanNote != null ? " Note: " + cleanNote : "")
                        + " Check you have the card, then click Unassign on it to record the return.")
                .actorName(name)
                .statusLabel("Return to confirm")
                .actionLabel("Confirm return")
                .link(CARDS_LINK + "?filter=ASSIGNED")
                .build());
        log.info("Employee {} reported handing back corporate card {} (assignment {})", me, card.getCardId(), assignmentId);
        return mapper.toEmployeeResponse(holding, false, tripsOf(List.of(holding)).get(assignmentId), null, now);
    }

    @Override
    public int sendReturnReminders() {
        LocalDate today = LocalDate.now(clock);
        List<CorporateCardAssignment> held = assignmentRepository.findByAssignedToIsNull().stream()
                .filter(a -> a.getExpectedReturnDate() != null && a.getCard() != null)
                .filter(a -> a.getCard().getCardType() != CorporateCardType.INDIVIDUAL) // named cards are never due back
                .toList();
        if (held.isEmpty()) {
            return 0;
        }
        Map<String, String> names = employeeNames(held.stream().map(CorporateCardAssignment::getEmployeeId).toList());
        Map<UUID, LocalDateTime> handBacks = handBacksOf(held);
        int sent = 0;
        List<String> overdueLines = new ArrayList<>();

        for (CorporateCardAssignment a : held) {
            LocalDate due = a.getExpectedReturnDate();
            String label = a.getCard().displayLabel();
            String name = names.getOrDefault(a.getEmployeeId(), a.getEmployeeId());
            boolean saidReturned = handBacks.containsKey(a.getAssignmentId());

            if (due.equals(today.plusDays(1)) || due.equals(today)) {
                boolean tomorrow = due.isAfter(today);
                notificationService.notifyEmployee(a.getEmployeeId(), NotificationDraft.builder()
                        .category(NotificationCategory.ACTION_REQUIRED)
                        .eventType(EVENT_RETURN_DUE)
                        .title("Return " + label + (tomorrow ? " by tomorrow" : " today"))
                        .message("Please hand " + label + " back to Finance by " + DAY.format(due)
                                + ". Once you have, click \"I've handed it back\" on Corporate Cards so Finance can confirm.")
                        .statusLabel(tomorrow ? "Due tomorrow" : "Due today")
                        .actionLabel("View my cards")
                        .link(CARDS_LINK)
                        .build());
                sent++;
            } else if (CorporateCardMapper.isOverdue(a, today)) {
                long days = java.time.temporal.ChronoUnit.DAYS.between(due, today);
                overdueLines.add(name + " - " + label + ", due " + DAY.format(due) + " (" + days + " day" + (days == 1 ? "" : "s")
                        + " late" + (saidReturned ? "; employee says it was handed back" : "") + ")");
                if (!saidReturned) { // they already did their part; Finance has to confirm
                    notificationService.notifyEmployee(a.getEmployeeId(), NotificationDraft.builder()
                            .category(NotificationCategory.ACTION_REQUIRED)
                            .eventType(EVENT_OVERDUE)
                            .title("Overdue: return " + label)
                            .message(label + " was due back to Finance on " + DAY.format(due) + " (" + days + " day"
                                    + (days == 1 ? "" : "s") + " ago). Please return it, or ask Finance to extend the date."
                                    + " If you already returned it, click \"I've handed it back\" on Corporate Cards.")
                            .statusLabel("Overdue")
                            .actionLabel("View my cards")
                            .link(CARDS_LINK)
                            .build());
                    sent++;
                }
            }
        }

        if (!overdueLines.isEmpty()) {
            notificationService.notifyRole(NotificationService.ROLE_FINANCE, NotificationDraft.builder()
                    .category(NotificationCategory.ACTION_REQUIRED)
                    .eventType(EVENT_OVERDUE)
                    .title(overdueLines.size() + " company card" + (overdueLines.size() == 1 ? " is" : "s are") + " overdue")
                    .message("Not yet returned: " + String.join("; ", overdueLines)
                            + ". Collect them, or unassign the ones you already have.")
                    .statusLabel("Overdue")
                    .actionLabel("View overdue cards")
                    .link(CARDS_LINK + "?filter=OVERDUE")
                    .build());
            sent++;
        }
        log.info("Corporate card return reminders: {} notification(s), {} overdue card(s)", sent, overdueLines.size());
        return sent;
    }

    /** When each holding's holder last said they handed the card back (only holdings that have such a report). */
    private Map<UUID, LocalDateTime> handBacksOf(Collection<CorporateCardAssignment> holdings) {
        List<UUID> ids = holdings.stream().map(CorporateCardAssignment::getAssignmentId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, LocalDateTime> out = new LinkedHashMap<>();
        auditLogRepository.findByEntityNameAndActionAndEntityIdInOrderByPerformedAtDesc(ASSIGNMENT_ENTITY, EVENT_HANDBACK, ids)
                .stream()
                .filter(row -> row.getPerformedAt() != null)
                .forEach(row -> out.putIfAbsent(row.getEntityId(), row.getPerformedAt()));
        return out;
    }

    private void audit(UUID cardId, String action, String oldValue, String newValue, String reason) {
        CurrentUser caller = currentUserService.getCurrentUser();
        auditLogRepository.save(AuditLog.builder()
                .entityName(ENTITY)
                .entityId(cardId)
                .action(action)
                .oldValue(oldValue)
                .newValue(newValue)
                .reason(reason)
                .performedBy(currentUserService.getActorId())
                .performedAt(LocalDateTime.now(clock))
                .source(hasRole(caller, RoleConstants.ADMIN) ? AuditSource.ADMIN : AuditSource.FINANCE)
                .build());
    }

    private Map<String, String> employeeNames(Collection<String> employeeIds) {
        Set<String> ids = new HashSet<>(employeeIds);
        ids.remove(null);
        if (ids.isEmpty()) {
            return Map.of();
        }
        return employeeCacheRepository.findByEmployeeIdIn(ids).stream()
                .collect(Collectors.toMap(EmployeeCache::getEmployeeId, CorporateCardServiceImpl::fullName, (a, b) -> a));
    }

    private String employeeName(String employeeId) {
        return employeeCacheRepository.findByEmployeeId(employeeId).map(CorporateCardServiceImpl::fullName).orElse(employeeId);
    }

    static String fullName(EmployeeCache e) {
        String name = ((e.getFirstName() == null ? "" : e.getFirstName()) + " "
                + (e.getLastName() == null ? "" : e.getLastName())).trim();
        return name.isEmpty() ? e.getEmployeeId() : name;
    }

    private static boolean hasRole(CurrentUser caller, String role) {
        return caller.roles() != null && caller.roles().stream().anyMatch(r -> r.equalsIgnoreCase(role));
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * The card request a card is being assigned for: it must be this employee's, still open, and approved by their
     * reporting manager (waiting for Finance). Null when no request was named.
     */
    private com.expense_management_service.entity.CardRequest loadAssignableCardRequest(UUID requestId, String employeeId) {
        if (requestId == null || cardRequestRepository == null) {
            return null;
        }
        com.expense_management_service.entity.CardRequest r = cardRequestRepository.findById(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Card request not found with id: " + requestId));
        if (!employeeId.equals(r.getEmployeeId())) {
            throw new BusinessRuleViolationException(r.getRequestNumber() + " belongs to another employee.");
        }
        if (r.getStatus() == com.expense_management_service.enums.CardRequestStatus.CARD_ASSIGNED) {
            return r; // a second card for the same trip
        }
        if (r.getStatus() != com.expense_management_service.enums.CardRequestStatus.REQUESTED) {
            throw new BusinessRuleViolationException(r.getRequestNumber() + " is " + r.getStatus().name().toLowerCase()
                    .replace('_', ' ') + "; a card cannot be assigned for it.");
        }
        var stage = CorporateCardTripRequestServiceImpl.approvalOf(auditLogRepository
                .findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(CorporateCardTripRequestServiceImpl.ENTITY, requestId)).stage();
        if (stage != com.expense_management_service.enums.CorporateCardRequestStage.PENDING_FINANCE) {
            throw new BusinessRuleViolationException(r.getRequestNumber() + " is still waiting for the reporting manager's approval.");
        }
        return r;
    }
}
