package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CorporateCardAssignRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.request.CorporateCardStatusRequest;
import com.expense_management_service.dto.request.CorporateCardUnassignRequest;
import com.expense_management_service.dto.response.CorporateCardAssignmentResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.Currency;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.GlAccount;
import com.expense_management_service.enums.AuditSource;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.EmployeePaymentMethod;
import com.expense_management_service.mapper.CorporateCardMapper;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.repository.GlAccountRepository;
import com.expense_management_service.security.CurrentUser;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.security.RoleConstants;
import com.expense_management_service.service.CorporateCardService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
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
    private static final String GL_ACTIVE = "ACTIVE";
    private static final String EMPLOYMENT_ACTIVE = "Active";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy");

    private final CorporateCardRepository cardRepository;
    private final CorporateCardAssignmentRepository assignmentRepository;
    private final GlAccountRepository glAccountRepository;
    private final CurrencyRepository currencyRepository;
    private final EmployeeCacheRepository employeeCacheRepository;
    private final ExpenseLineItemRepository expenseLineItemRepository;
    private final ExpenseReportRepository expenseReportRepository;
    private final AuditLogRepository auditLogRepository;
    private final CurrentUserService currentUserService;
    private final CorporateCardMapper mapper;

    /** The business clock (business time zone). Tests replace it. */
    @Autowired
    private Clock clock = Clock.systemDefaultZone();

    // ------------------------------------------------------------------ master

    @Override
    public CorporateCardResponse create(CorporateCardRequest request) {
        assertNicknameFree(request.nickname(), null);
        assertNotAlreadyRegistered(request, null);

        CorporateCard card = new CorporateCard();
        mapper.applyRequest(card, request);
        card.setGlAccount(findActiveGlAccount(request.glAccountId()));
        card.setCurrency(findCurrency(request.currencyId()));
        card.setStatus(CorporateCardStatus.ACTIVE);
        card.setCreatedBy(currentUserService.getActorId());

        CorporateCard saved = cardRepository.save(card);
        audit(saved.getCardId(), "CORPORATE_CARD_CREATED", null, saved.displayLabel(), null);
        log.info("Created corporate card {} ({})", saved.getCardId(), saved.getNickname());
        return toResponse(saved);
    }

    @Override
    public CorporateCardResponse update(UUID cardId, CorporateCardRequest request) {
        CorporateCard card = findCard(cardId);
        if (card.getStatus() == CorporateCardStatus.CLOSED) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is closed and can no longer be edited.");
        }
        assertNicknameFree(request.nickname(), cardId);
        assertNotAlreadyRegistered(request, cardId);

        String before = describe(card);
        mapper.applyRequest(card, request);
        card.setGlAccount(findActiveGlAccount(request.glAccountId()));
        card.setCurrency(findCurrency(request.currencyId()));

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
        return cardRepository.findAllByOrderByNicknameAsc().stream()
                .map(card -> {
                    CorporateCardAssignment holder = holders.get(card.getCardId());
                    return mapper.toResponse(card, holder, holder == null ? null : names.get(holder.getEmployeeId()));
                })
                .toList();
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
        LocalDate lastReturn = assignmentRepository.findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(cardId).stream()
                .map(CorporateCardAssignment::getAssignedTo)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        if (lastReturn != null && from.isBefore(lastReturn)) {
            throw new BusinessRuleViolationException("The card was with its previous holder until " + DAY.format(lastReturn)
                    + ". The new assignment must start on or after that date.");
        }

        CorporateCardAssignment saved = assignmentRepository.save(CorporateCardAssignment.builder()
                .card(card)
                .employeeId(employeeId)
                .assignedFrom(from)
                .assignedBy(currentUserService.getActorId())
                .assignedAt(LocalDateTime.now(clock))
                .notes(trimToNull(request.notes()))
                .build());
        audit(cardId, "CORPORATE_CARD_ASSIGNED", null,
                fullName(employee) + " (" + employeeId + ") from " + from, trimToNull(request.notes()));
        log.info("Assigned corporate card {} to employee {} from {}", cardId, employeeId, from);
        return mapper.toAssignmentResponse(saved, fullName(employee));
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
        holder.setAssignedTo(returnDate);
        holder.setUnassignedBy(currentUserService.getActorId());
        holder.setUnassignedAt(LocalDateTime.now(clock));
        holder.setUnassignReason(reason);
        CorporateCardAssignment saved = assignmentRepository.save(holder);
        String name = employeeName(holder.getEmployeeId());
        audit(cardId, "CORPORATE_CARD_UNASSIGNED", name + " (" + holder.getEmployeeId() + ")", "returned " + returnDate, reason);
        log.info("Unassigned corporate card {} from employee {} (returned {})", cardId, holder.getEmployeeId(), returnDate);
        return mapper.toAssignmentResponse(saved, name);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardAssignmentResponse> history(UUID cardId) {
        findCard(cardId);
        List<CorporateCardAssignment> rows = assignmentRepository.findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(cardId);
        Map<String, String> names = employeeNames(rows.stream().map(CorporateCardAssignment::getEmployeeId).toList());
        return rows.stream().map(a -> mapper.toAssignmentResponse(a, names.get(a.getEmployeeId()))).toList();
    }

    // ------------------------------------------------------------------ employee / manager

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeCorporateCardResponse> myCards(UUID reportId, LocalDate onDate) {
        CurrentUser caller = currentUserService.getCurrentUser();
        String owner = caller.employeeId();
        if (reportId != null) {
            ExpenseReport report = expenseReportRepository.findById(reportId)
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
        return assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(owner).stream()
                .map(a -> mapper.toEmployeeResponse(a, onDate != null && a.covers(onDate)
                        && a.getCard().getStatus() == CorporateCardStatus.ACTIVE))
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
        return assignmentRepository.findByEmployeeIdInAndAssignedToIsNull(team).stream()
                .map(a -> mapper.toResponse(a.getCard(), a, names.get(a.getEmployeeId())))
                .sorted(Comparator.comparing(r -> r.currentHolder().employeeName() == null ? "" : r.currentHolder().employeeName()))
                .toList();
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
     * </ol>
     */
    @Override
    public CorporateCard resolveCardForLine(String ownerEmployeeId, EmployeePaymentMethod method, UUID requestedCardId,
                                            LocalDate expenseDate, UUID previousCardId) {
        if (method != EmployeePaymentMethod.COMPANY_CARD) {
            return null;
        }
        if (expenseDate == null) {
            throw new IllegalArgumentException("Enter the expense date before choosing the company card.");
        }
        List<CorporateCardAssignment> heldThatDay = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(ownerEmployeeId)
                .stream().filter(a -> a.covers(expenseDate)).toList();

        if (requestedCardId == null) {
            List<CorporateCard> usable = heldThatDay.stream().map(CorporateCardAssignment::getCard)
                    .filter(c -> c.getStatus() == CorporateCardStatus.ACTIVE || c.getCardId().equals(previousCardId))
                    .distinct().toList();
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
        if (card.getStatus() != CorporateCardStatus.ACTIVE && !keepsSameCard) {
            throw new BusinessRuleViolationException("Card " + card.displayLabel() + " is " + card.getStatus()
                    + " and cannot be chosen on an expense.");
        }
        return card;
    }

    // ------------------------------------------------------------------ helpers

    private CorporateCardResponse toResponse(CorporateCard card) {
        CorporateCardAssignment holder = card.getCardId() == null ? null
                : assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId()).orElse(null);
        return mapper.toResponse(card, holder, holder == null ? null : employeeName(holder.getEmployeeId()));
    }

    private CorporateCard findCard(UUID cardId) {
        return cardRepository.findById(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Corporate card not found with id: " + cardId));
    }

    private GlAccount findActiveGlAccount(UUID glAccountId) {
        GlAccount gl = glAccountRepository.findById(glAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("GL account not found with id: " + glAccountId));
        if (gl.getStatus() != null && !GL_ACTIVE.equalsIgnoreCase(gl.getStatus())) {
            throw new IllegalArgumentException("GL account " + gl.getGlAccountCode() + " is not active.");
        }
        return gl;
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
                + ", GL " + (card.getGlAccount() != null ? card.getGlAccount().getGlAccountCode() : "-")
                + ", limit " + (card.getCreditLimit() != null ? card.getCreditLimit().toPlainString() : "-");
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
}
