package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CorporateCardPlannedTripRequest;
import com.expense_management_service.dto.request.CorporateCardTripRequest;
import com.expense_management_service.dto.response.CorporateCardPendingRequest;
import com.expense_management_service.dto.response.CorporateCardPlannedTripResponse;
import com.expense_management_service.dto.response.CorporateCardRequestDetails;
import com.expense_management_service.dto.response.CorporateCardTripRequestStatus;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.AuditSource;
import com.expense_management_service.enums.CorporateCardRequestStage;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.NotificationCategory;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.security.RoleConstants;
import com.expense_management_service.service.CorporateCardTripRequestService;
import com.expense_management_service.service.NotificationDraft;
import com.expense_management_service.service.NotificationService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Company card requests, always made <b>before</b> the trip (the expense report is normally raised after it).
 * <p>
 * Rules:
 * <ol>
 *   <li>Trip request (from a cash advance, or an expense report drafted before the trip): only the owner can ask,
 *       only for an open trip, and only until the trip's end date.</li>
 *   <li>Upcoming-trip request (no report or advance yet): dates and purpose only; the trip must not have ended and
 *       cannot start more than a year ahead. Finance assigns the card for those dates without a trip link, so the
 *       expense report raised after the trip can use it.</li>
 *   <li>Not when Finance already gave the employee a card for this very trip (linked to it, or to the report's cash
 *       advance). A general card they hold (no trip link) does not stop a request: they may ask for another card for
 *       the trip; the status names the card they hold so the page can say so.</li>
 *   <li>At most one request per trip (or per same dates) every 24 hours; a later one acts as a reminder.</li>
 *   <li>Each request is one audit log row (entity {@value #ENTITY}) and goes to the employee's reporting manager
 *       first. The manager's approval or rejection is another audit row on the same id. Only an approved request
 *       reaches the Finance Executive, Finance and Admin inboxes (with a link that opens Corporate Cards with the
 *       request filled in) and Finance's pending list. With no reporting manager on record, the request is approved
 *       automatically and goes straight to Finance.</li>
 *   <li>A rejected request can be sent again at once; it goes back to the manager. Once the manager has approved a
 *       trip, later reminders for it go to Finance.</li>
 * </ol>
 * Nothing new is stored: there is no request table, so no schema change. The optional amount the employee needs on the
 * card travels with the request (in the upcoming-trip JSON, or as a fixed phrase in the trip request row) so the
 * manager sees it and Finance's spending limit is pre-filled with it.
 */
@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class CorporateCardTripRequestServiceImpl implements CorporateCardTripRequestService {

    static final String ENTITY = "CorporateCardRequest";
    static final String ACTION = "CORPORATE_CARD_REQUESTED";
    static final String ACTION_PLANNED = "CORPORATE_CARD_REQUESTED_PLANNED";
    static final String ACTION_MANAGER_APPROVED = "CORPORATE_CARD_MANAGER_APPROVED";
    static final String ACTION_MANAGER_REJECTED = "CORPORATE_CARD_MANAGER_REJECTED";
    /** Finance declined a request the manager had approved (an audit row like the others; no schema change). */
    static final String ACTION_FINANCE_DECLINED = "CORPORATE_CARD_FINANCE_DECLINED";
    /** Who the automatic approval is recorded as when the employee has no reporting manager. */
    static final String SYSTEM_ACTOR = "SYSTEM";
    /** Where the reporting manager decides (the Approvals page lists card requests above its table). */
    static final String MANAGER_LINK = "/expense-management/approvals?cardRequests=1";
    static final Duration REMINDER_AFTER = Duration.ofHours(24);
    private static final int MAX_DAYS_AHEAD = 365;
    private static final int LIST_DAYS = 60;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy");
    /** Local Jackson 2 mapper (the context bean is Jackson 3), as in OllamaLlmClient. */
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS); // "2026-12-10", readable in the audit trail

    private final ExpenseReportRepository expenseReportRepository;
    private final CashAdvanceRepository cashAdvanceRepository;
    private final CorporateCardAssignmentRepository assignmentRepository;
    private final EmployeeCacheRepository employeeCacheRepository;
    private final AuditLogRepository auditLogRepository;
    private final CurrentUserService currentUserService;
    private final NotificationService notificationService;
    private final com.expense_management_service.repository.CurrencyRepository currencyRepository;

    /** The business clock. Tests replace it. */
    @Autowired
    private Clock clock = Clock.systemDefaultZone();

    /** Cost centers, for the requester's home cost center on upcoming-trip requests. Optional so tests built by hand work. */
    @Autowired(required = false)
    private CostCenterRepository costCenterRepository;

    /** Company card requests: the card flow's own record (never a cash advance). Optional so tests built by hand work. */
    @Autowired(required = false)
    private com.expense_management_service.repository.CardRequestRepository cardRequestRepository;

    @Autowired(required = false)
    private CardRequestService cardRequestService;

    /** Asking for a card from a cash advance or an expense report is no longer possible: cards are their own flow. */
    static final String STANDALONE_ONLY = "Company cards are now requested on their own: open Corporate Cards and choose "
            + "Request a card. A card is no longer asked for from a cash advance or an expense report.";

    /** The trip being asked about, already checked to belong to the caller. */
    private record Trip(CorporateCardTripResponse view, ExpenseReport report, boolean closed, String ownerId) {
    }

    /** A cash advance or report a request was made for, whoever owns it. */
    private record TripRef(CorporateCardTripResponse view, String ownerId, boolean closed, LocalDate neededByDate,
                           LocalDate settlementDueDate, boolean cardAdvance, CostCenter costCenter) {
        TripRef(CorporateCardTripResponse view, String ownerId, boolean closed) {
            this(view, ownerId, closed, null, null, false, null);
        }

        /** A report: it carries the cost center the spend is billed to. */
        TripRef(CorporateCardTripResponse view, String ownerId, boolean closed, CostCenter costCenter) {
            this(view, ownerId, closed, null, null, false, costCenter);
        }

        /** A cash advance: no cost center of its own. */
        TripRef(CorporateCardTripResponse view, String ownerId, boolean closed, LocalDate neededByDate,
                LocalDate settlementDueDate, boolean cardAdvance) {
            this(view, ownerId, closed, neededByDate, settlementDueDate, cardAdvance, null);
        }
    }

    /**
     * True when this holding is the card given for the request on {@code tripId}. A card linked to the trip always is.
     * An unlinked card kept through the trip's dates also is, except for a card request stored as a card advance: that
     * one is served only by the card Finance issued on it (linked to it), never by a card the employee got for another
     * request or holds anyway.
     */
    private static boolean serves(CorporateCardAssignment a, UUID tripId, CorporateCardTripResponse view, boolean cardAdvance) {
        if (tripId.equals(a.getTripCashAdvanceId()) || tripId.equals(a.getTripReportId()) || tripId.equals(a.getCardRequestId())) {
            return true;
        }
        return !cardAdvance && !a.hasTrip() && !a.hasCardRequest() && covers(a, view.startDate(), view.endDate());
    }

    /**
     * What an upcoming-trip request stores in the audit row's {@code newValue}. {@code amountNeeded},
     * {@code neededByDate} and {@code settlementDueDate} are null on older rows.
     */
    record PlannedDetails(String employeeId, LocalDate startDate, LocalDate endDate, String purpose, BigDecimal amountNeeded,
                          LocalDate neededByDate, LocalDate settlementDueDate) {
        PlannedDetails(String employeeId, LocalDate startDate, LocalDate endDate, String purpose, BigDecimal amountNeeded) {
            this(employeeId, startDate, endDate, purpose, amountNeeded, null, null);
        }
    }

    /** The expenses of a card trip are due at most this many days after the trip ends (as for a cash advance). */
    static final int SETTLEMENT_WINDOW_DAYS = 30;

    /** How a trip request row records the amount: "Amount needed on card: INR 40000.00" (read back by {@link #amountOf}). */
    static final String AMOUNT_PHRASE = "Amount needed on card: ";
    private static final java.util.regex.Pattern AMOUNT_PATTERN =
            java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(AMOUNT_PHRASE) + "[A-Z]{3} ([0-9]+(?:\\.[0-9]+)?)");

    /** Organization base currency: the amount needed (and the spending limit) is in this currency. */
    @org.springframework.beans.factory.annotation.Value("${exchange.rate.base-currency:INR}")
    private String baseCurrencyCode = "INR";

    /** Where a request stands with the reporting manager, and the manager's note on their decision. */
    record Approval(CorporateCardRequestStage stage, String note, LocalDateTime decidedAt) {
        static final Approval PENDING = new Approval(CorporateCardRequestStage.PENDING_MANAGER, null, null);
    }

    // ------------------------------------------------------------------ request for a report / advance

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardTripResponse> myRequestableAdvances() {
        if (cardRequestRepository != null) {
            return List.of(); // cards are no longer requested from a cash advance
        }
        String me = callerEmployeeId();
        LocalDate today = LocalDate.now(clock);
        return cashAdvanceRepository.findByEmployeeId(me).stream()
                .filter(a -> !CorporateCardServiceImpl.isClosedAdvance(a))
                .filter(a -> !CorporateCardServiceImpl.isCardAdvance(a)) // already a card request in itself
                .map(CorporateCardServiceImpl::toTrip)
                .filter(t -> t.endDate() == null || !t.endDate().isBefore(today))
                .sorted(Comparator.comparing(CorporateCardTripResponse::startDate, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardTripRequestStatus status(String tripType, UUID tripId) {
        Trip trip = loadOwnTrip(tripType, tripId);
        CorporateCardTripRequestStatus s = statusOf(trip);
        if (s.canRequest() && cardRequestRepository != null) {
            s = new CorporateCardTripRequestStatus(s.trip(), false, STANDALONE_ONLY, s.lastRequestedAt(), s.heldCardLabel(),
                    s.stage(), s.stageNote(), s.otherCardLabel());
        }
        return s.withProgress(progressOf(trip));
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardTripRequestStatus advanceCardHistory(UUID advanceId) {
        CashAdvance advance = cashAdvanceRepository.findById(advanceId)
                .orElseThrow(() -> new ResourceNotFoundException("CashAdvance not found with id: " + advanceId));
        Trip trip = new Trip(CorporateCardServiceImpl.toTrip(advance), null, CorporateCardServiceImpl.isClosedAdvance(advance),
                advance.getEmployeeId());
        CorporateCardTripRequestStatus.Progress progress = progressOf(trip);
        if (progress == null) {
            return null; // no card asked for or given on this advance
        }
        List<AuditLog> rows = auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, advanceId);
        LocalDateTime last = rows.stream()
                .filter(a -> ACTION.equals(a.getAction()))
                .map(AuditLog::getPerformedAt)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        Approval approval = last != null ? approvalOf(rows) : null;
        // Read-only view: nothing can be requested from here.
        return new CorporateCardTripRequestStatus(trip.view(), false, null, last,
                progress.returnedOn() == null ? progress.cardLabel() : null,
                approval != null ? approval.stage() : null, approval != null ? approval.note() : null, null)
                .withProgress(progress);
    }

    @Override
    public CorporateCardTripRequestStatus request(CorporateCardTripRequest request) {
        if (cardRequestRepository != null) {
            throw new BusinessRuleViolationException(STANDALONE_ONLY);
        }
        Trip trip = loadOwnTrip(request.tripType(), request.tripId());
        CorporateCardTripRequestStatus status = statusOf(trip);
        if (!status.canRequest()) {
            throw new BusinessRuleViolationException(status.reason());
        }

        String note = trimToNull(request.note());
        String employeeName = employeeName(trip.ownerId());
        String label = CorporateCardServiceImpl.tripLabel(trip.view());
        LocalDateTime now = LocalDateTime.now(clock);
        // A reminder without an amount keeps the amount asked for earlier on this trip.
        BigDecimal amount = request.amountNeeded() != null ? request.amountNeeded()
                : latestAmount(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, trip.view().id()));

        AuditLog row = AuditLog.builder()
                .entityName(ENTITY)
                .entityId(trip.view().id())
                .action(ACTION)
                .newValue(employeeName + " (" + trip.ownerId() + ") asked for a company card for trip " + label
                        + (amount != null ? ". " + AMOUNT_PHRASE + baseCurrencyCode + " " + amount.toPlainString() : ""))
                .reason(note)
                .performedBy(currentUserService.getActorId())
                .performedAt(now)
                .source(AuditSource.EMPLOYEE)
                .build();
        auditLogRepository.save(row);

        boolean reminder = status.lastRequestedAt() != null;
        Approval approval;
        if (status.stage() == CorporateCardRequestStage.PENDING_FINANCE) {
            // The manager already approved this trip: the reminder goes to Finance.
            notifyFinance(financeDraft(row, true));
            approval = new Approval(CorporateCardRequestStage.PENDING_FINANCE, status.stageNote(), null);
        } else {
            String dates = dateRange(trip.view().startDate(), trip.view().endDate());
            approval = sendToManager(row, trip.ownerId(), employeeName,
                    "trip " + label + (dates != null ? " (" + dates + ")" : "") + amountText(amount), note,
                    reminder && status.stage() == CorporateCardRequestStage.PENDING_MANAGER);
        }

        log.info("Employee {} requested a corporate card for {} {}", trip.ownerId(), trip.view().type(), trip.view().id());
        return new CorporateCardTripRequestStatus(trip.view(), false, waitMessage(now, approval), now, null,
                approval.stage(), approval.note(), status.otherCardLabel()).withProgress(progressOf(trip));
    }

    // ------------------------------------------------------------------ request for an upcoming trip

    @Override
    public CorporateCardPlannedTripResponse requestPlanned(CorporateCardPlannedTripRequest request) {
        String me = callerEmployeeId();
        LocalDate today = LocalDate.now(clock);
        LocalDate start = request.startDate();
        LocalDate end = request.endDate();
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("The trip end date cannot be before its start date.");
        }
        if (end.isBefore(today)) {
            throw new BusinessRuleViolationException("This trip has already ended. A company card is requested before the "
                    + "trip; for expenses you already paid, choose how you really paid on your expense report.");
        }
        if (start.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            throw new IllegalArgumentException("The trip starts more than a year from now. Request the card closer to the trip.");
        }
        LocalDate neededBy = request.neededByDate();
        if (neededBy != null && neededBy.isBefore(today)) {
            throw new IllegalArgumentException("The needed by date cannot be in the past.");
        }
        if (neededBy != null && neededBy.isAfter(start)) {
            throw new IllegalArgumentException("The card must reach you by the trip start, so the needed by date cannot be "
                    + "after the trip start date.");
        }
        LocalDate settlementDue = request.settlementDueDate();
        if (settlementDue != null && !settlementDue.isAfter(end)) {
            throw new IllegalArgumentException("The settlement expected date must be after the trip ends.");
        }
        if (settlementDue != null && settlementDue.isAfter(end.plusDays(SETTLEMENT_WINDOW_DAYS))) {
            throw new IllegalArgumentException("The settlement expected date must be within " + SETTLEMENT_WINDOW_DAYS
                    + " days of the trip end.");
        }

        // A card the employee already holds does not stop the request: they may need another one for this trip.

        // The same trip asked for again while that request is still open: refuse instead of making a second request.
        com.expense_management_service.entity.CardRequest open = cardRequestRepository.findByEmployeeIdOrderByCreatedAtDesc(me).stream()
                .filter(r -> r.getStatus() == com.expense_management_service.enums.CardRequestStatus.REQUESTED
                        || r.getStatus() == com.expense_management_service.enums.CardRequestStatus.CARD_ASSIGNED)
                .filter(r -> start.equals(r.getTripStartDate()) && end.equals(r.getTripEndDate()))
                .findFirst()
                .orElse(null);
        if (open != null) {
            throw new BusinessRuleViolationException("You already asked for a company card for " + dateRange(start, end)
                    + " (" + open.getRequestNumber() + "). Follow it on Corporate Cards; you can ask again only if it is rejected.");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        String purpose = request.purpose().trim();
        String note = trimToNull(request.note());
        String employeeName = employeeName(me);
        BigDecimal amount = request.amountNeeded();
        currencyRepository.findByCurrencyCodeIgnoreCase(baseCurrencyCode).orElseThrow(() ->
                new BusinessRuleViolationException("The company currency " + baseCurrencyCode + " is not set up."));

        // The card flow's own record: never a cash advance (no cash, no advance budget, no advance settlement).
        com.expense_management_service.entity.CardRequest cardRequest = cardRequestRepository.save(
                com.expense_management_service.entity.CardRequest.builder()
                        .requestNumber(cardRequestService.nextNumber())
                        .employeeId(me)
                        .managerId(managerOf(me))
                        .purpose(purpose)
                        .note(note)
                        .tripStartDate(start)
                        .tripEndDate(end)
                        .neededByDate(neededBy)
                        .settlementDueDate(settlementDue)
                        .amountRequested(amount)
                        .currencyCode(baseCurrencyCode)
                        .costCenter(homeCostCenter(me))
                        .status(com.expense_management_service.enums.CardRequestStatus.REQUESTED)
                        .createdAt(now)
                        .build());
        auditLogRepository.save(AuditLog.builder()
                .entityName(CardRequestService.ENTITY)
                .entityId(cardRequest.getRequestId())
                .action("CARD_REQUEST_CREATED")
                .newValue(cardRequest.getRequestNumber())
                .performedBy(currentUserService.getActorId())
                .performedAt(now)
                .source(AuditSource.EMPLOYEE)
                .build());

        // Manager first, then Finance assigns a card linked to the request.
        CorporateCardTripResponse view = toTrip(cardRequest);
        String label = CorporateCardServiceImpl.tripLabel(view);
        AuditLog row = AuditLog.builder()
                .entityName(ENTITY)
                .entityId(cardRequest.getRequestId())
                .action(ACTION)
                .newValue(employeeName + " (" + me + ") asked for a company card for trip " + label
                        + (amount != null ? ". " + AMOUNT_PHRASE + baseCurrencyCode + " " + amount.toPlainString() : ""))
                .reason(note)
                .performedBy(currentUserService.getActorId())
                .performedAt(now)
                .source(AuditSource.EMPLOYEE)
                .build();
        auditLogRepository.save(row);

        Approval approval = sendToManager(row, me, employeeName,
                "trip " + label + " (" + dateRange(start, end) + ")" + amountText(amount)
                        + datesText(neededBy, settlementDue), note, false);

        log.info("Employee {} requested a corporate card ({}) for {} to {}", me, cardRequest.getRequestNumber(), start, end);
        return new CorporateCardPlannedTripResponse(cardRequest.getRequestId(), me, employeeName, start, end, label, note, now,
                null, approval.stage(), approval.note(), amount, CorporateCardTripResponse.CARD_REQUEST, neededBy, settlementDue);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPlannedTripResponse> myPlannedRequests() {
        String me = callerEmployeeId();
        LocalDateTime since = LocalDateTime.now(clock).minusDays(LIST_DAYS);
        List<CorporateCardPlannedTripResponse> all = new ArrayList<>(myPlanned(me, since));
        all.addAll(myTripRequests(me, since));
        all.sort(Comparator.comparing(CorporateCardPlannedTripResponse::requestedAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return all;
    }

    /**
     * The caller's requests made for a cash advance or report (latest per trip), shaped like upcoming-trip requests:
     * {@code requestId} is the trip id, {@code purpose} the trip label.
     */
    private List<CorporateCardPlannedTripResponse> myTripRequests(String me, LocalDateTime since) {
        Map<UUID, AuditLog> latest = new LinkedHashMap<>();
        auditLogRepository.search(ENTITY, null, ACTION, currentUserService.getActorId(), null, since, null, null,
                        PageRequest.of(0, 50)).getContent().stream()
                .filter(row -> ACTION.equals(row.getAction()) && row.getEntityId() != null)
                .forEach(row -> latest.putIfAbsent(row.getEntityId(), row));
        String name = employeeName(me);
        List<CorporateCardAssignment> assignments = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(me);
        List<CorporateCardPlannedTripResponse> out = new ArrayList<>();
        for (AuditLog row : latest.values()) {
            UUID id = row.getEntityId();
            com.expense_management_service.entity.CardRequest cr = cardRequest(id);
            boolean cardAdvance = cr != null
                    || cashAdvanceRepository.findById(id).filter(CorporateCardServiceImpl::isCardAdvance).isPresent();
            CorporateCardTripResponse view = cr != null ? (me.equals(cr.getEmployeeId()) ? toTrip(cr) : null) : cashAdvanceRepository.findById(id)
                    .filter(a -> me.equals(a.getEmployeeId()))
                    .map(CorporateCardServiceImpl::toTrip)
                    .orElseGet(() -> expenseReportRepository.findById(id)
                            .filter(r -> me.equals(r.getEmployeeId()))
                            .map(CorporateCardServiceImpl::toTrip)
                            .orElse(null));
            if (view == null) {
                continue; // deleted since
            }
            LocalDateTime at = row.getPerformedAt();
            String card = assignments.stream()
                    .filter(a -> a.getAssignedAt() == null || at == null || !a.getAssignedAt().isBefore(at))
                    .filter(a -> serves(a, id, view, cardAdvance))
                    .map(a -> a.getCard().displayLabel())
                    .findFirst()
                    .orElse(null);
            Approval approval = approvalOf(id);
            out.add(new CorporateCardPlannedTripResponse(id, me, name, view.startDate(), view.endDate(),
                    CorporateCardServiceImpl.tripLabel(view), row.getReason(), at, card, approval.stage(), approval.note(),
                    amountOf(row), view.type()));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardPlannedTripResponse plannedRequest(UUID requestId) {
        List<AuditLog> rows = auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, requestId);
        return rows.stream()
                .filter(a -> ACTION_PLANNED.equals(a.getAction()))
                .findFirst()
                .map(row -> toPlanned(row, approvalOf(rows)))
                .orElseThrow(() -> new ResourceNotFoundException("Card request not found with id: " + requestId));
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardRequestDetails details(UUID requestId) {
        List<AuditLog> rows = auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, requestId);
        AuditLog latest = latestRequest(rows);
        LocalDate today = LocalDate.now(clock);

        String kind;
        UUID tripId;
        String ownerId;
        String title;
        LocalDate start;
        LocalDate end;
        LocalDate neededBy = null;
        LocalDate settlementDue = null;
        CorporateCardAssignment given;

        if (latest != null && ACTION_PLANNED.equals(latest.getAction())) {
            PlannedDetails d = readPlanned(latest);
            if (d == null) {
                throw new ResourceNotFoundException("Card request not found with id: " + requestId);
            }
            kind = CorporateCardPendingRequest.UPCOMING_TRIP;
            tripId = null;
            ownerId = d.employeeId();
            title = d.purpose();
            start = d.startDate();
            end = d.endDate();
            neededBy = d.neededByDate();
            settlementDue = d.settlementDueDate();
            given = servedPlanned(d, latest.getPerformedAt());
        } else {
            Trip trip = anyTrip(requestId);
            if (trip == null) {
                throw new ResourceNotFoundException("Card request not found with id: " + requestId);
            }
            CorporateCardTripResponse view = trip.view();
            kind = view.type();
            tripId = view.id();
            ownerId = trip.ownerId();
            title = CorporateCardServiceImpl.tripLabel(view);
            start = view.startDate();
            end = view.endDate();
            com.expense_management_service.entity.CardRequest cr = cardRequest(requestId);
            if (cr != null) {
                neededBy = cr.getNeededByDate();
                settlementDue = cr.getSettlementDueDate();
            } else if (trip.report() == null) {
                CashAdvance advance = cashAdvanceRepository.findById(requestId).orElse(null);
                if (advance != null) {
                    neededBy = advance.getNeededByDate();
                    settlementDue = advance.getSettlementDueDate();
                }
            }
            given = givenFor(trip);
            if (latest == null && given == null) {
                throw new ResourceNotFoundException("No company card was asked for or given for this trip.");
            }
        }

        String me = currentUserService.getEmployeeId();
        boolean isManager = me != null && !me.isBlank() && me.equals(managerOf(ownerId));
        if (!isManager && !sameEmployee(me, ownerId) && !isFinanceOrAdmin()) {
            throw new AccessDeniedException("Only the employee, their reporting manager and Finance can open this card request.");
        }

        Approval approval = latest != null ? approvalOf(rows) : null;
        boolean waiting = latest != null && pendingOf(latest, today) != null;
        boolean canDecide = waiting && isManager && approval.stage() == CorporateCardRequestStage.PENDING_MANAGER;

        return new CorporateCardRequestDetails(kind, requestId, tripId, ownerId, employeeName(ownerId), title, start, end,
                latest != null ? latest.getReason() : null,
                latest != null ? latest.getPerformedAt() : null,
                latest != null ? latestAmount(rows) : null,
                neededBy, settlementDue,
                approval != null ? approval.stage() : null,
                approval != null ? approval.note() : null,
                approval != null ? approval.decidedAt() : null,
                waiting, canDecide,
                progressOf(rows, given),
                given != null ? given.getAssignmentId() : null,
                null);
    }

    /** The cash advance or expense report with this id, whoever owns it; null when neither exists. */
    private Trip anyTrip(UUID id) {
        com.expense_management_service.entity.CardRequest cr = cardRequest(id);
        if (cr != null) {
            return new Trip(toTrip(cr), null, cr.getStatus().isFinal(), cr.getEmployeeId());
        }
        CashAdvance advance = cashAdvanceRepository.findById(id).orElse(null);
        if (advance != null) {
            return new Trip(CorporateCardServiceImpl.toTrip(advance), null, CorporateCardServiceImpl.isClosedAdvance(advance),
                    advance.getEmployeeId());
        }
        ExpenseReport report = expenseReportRepository.findById(id).orElse(null);
        if (report == null) {
            return null;
        }
        return new Trip(CorporateCardServiceImpl.toTrip(report), report, report.getReportStatus() != null
                && CorporateCardServiceImpl.CLOSED_TRIP_REPORTS.contains(report.getReportStatus()), report.getEmployeeId());
    }

    /** The unlinked card assigned after an upcoming-trip request for the trip's dates (as {@link #assignedSince}); null if none. */
    private CorporateCardAssignment servedPlanned(PlannedDetails d, LocalDateTime requestedAt) {
        return assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(d.employeeId()).stream()
                .filter(a -> a.getCard() != null)
                .filter(a -> a.getAssignedAt() == null || requestedAt == null || !a.getAssignedAt().isBefore(requestedAt))
                .filter(a -> !a.hasTrip())
                .filter(a -> covers(a, d.startDate(), d.endDate()))
                .findFirst()
                .orElse(null);
    }

    private static boolean sameEmployee(String me, String employeeId) {
        return me != null && !me.isBlank() && me.equals(employeeId);
    }

    private static boolean isFinanceOrAdmin() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return false;
        }
        return auth.getAuthorities().stream().map(org.springframework.security.core.GrantedAuthority::getAuthority)
                .anyMatch(a -> RoleConstants.ROLE_FINANCE.equals(a) || RoleConstants.ROLE_FINANCE_EXECUTIVE.equals(a)
                        || RoleConstants.ROLE_ADMIN.equals(a));
    }

    // ------------------------------------------------------------------ reporting manager

    /**
     * Sends a just-recorded request to the employee's reporting manager. With no manager on record (or the employee
     * being their own manager), the request is approved automatically and goes straight to Finance.
     */
    private Approval sendToManager(AuditLog requestRow, String employeeId, String employeeName, String what,
                                   String note, boolean reminder) {
        String managerId = managerOf(employeeId);
        if (managerId == null || managerId.equals(employeeId)) {
            String why = "No reporting manager on record, so the request went straight to Finance.";
            auditLogRepository.save(AuditLog.builder()
                    .entityName(ENTITY)
                    .entityId(requestRow.getEntityId())
                    .action(ACTION_MANAGER_APPROVED)
                    .newValue(why)
                    .performedBy(SYSTEM_ACTOR)
                    .performedAt(requestRow.getPerformedAt())
                    .source(AuditSource.SYSTEM)
                    .build());
            notifyFinance(financeDraft(requestRow, reminder));
            return new Approval(CorporateCardRequestStage.PENDING_FINANCE, why, requestRow.getPerformedAt());
        }
        notificationService.notifyEmployee(managerId, NotificationDraft.builder()
                .category(NotificationCategory.ACTION_REQUIRED)
                .eventType(requestRow.getAction())
                .title((reminder ? "Reminder: " : "") + employeeName + " asked for a company card")
                .message(employeeName + " asked for a company card for " + what + "."
                        + (note != null ? " Note: " + note : "")
                        + " Approve it to send it to Finance, who will assign a card, or reject it with a reason.")
                .actorName(employeeName)
                .statusLabel("Waiting for your approval")
                .actionLabel("Review request")
                .link(MANAGER_LINK)
                .build());
        return Approval.PENDING;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPendingRequest> managerPendingRequests() {
        String me = callerEmployeeId();
        LocalDate today = LocalDate.now(clock);
        return recentByRequest().values().stream()
                .filter(rows -> approvalOf(rows).stage() == CorporateCardRequestStage.PENDING_MANAGER)
                .map(rows -> pendingOf(latestRequest(rows), today))
                .filter(Objects::nonNull)
                .filter(p -> me.equals(managerOf(p.employeeId())))
                .sorted(Comparator.comparing(CorporateCardPendingRequest::requestedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    @Override
    public CorporateCardPendingRequest decide(UUID requestId, boolean approve, String note) {
        String me = callerEmployeeId();
        List<AuditLog> rows = auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, requestId);
        AuditLog requestRow = latestRequest(rows);
        if (requestRow == null) {
            throw new ResourceNotFoundException("Card request not found with id: " + requestId);
        }
        CorporateCardPendingRequest pending = pendingOf(requestRow, LocalDate.now(clock));
        if (pending == null) {
            throw new BusinessRuleViolationException("This request is no longer waiting: the trip has ended or closed, "
                    + "or a card was already assigned for it.");
        }
        if (!me.equals(managerOf(pending.employeeId()))) {
            throw new AccessDeniedException("Only " + pending.employeeName() + "'s reporting manager can decide this request.");
        }
        Approval approval = approvalOf(rows);
        if (approval.stage() != CorporateCardRequestStage.PENDING_MANAGER) {
            throw new BusinessRuleViolationException(approval.stage() == CorporateCardRequestStage.PENDING_FINANCE
                    ? "This request is already approved and with Finance."
                    : "This request was already rejected.");
        }
        String reason = trimToNull(note);
        if (!approve && reason == null) {
            throw new IllegalArgumentException("Give a reason for rejecting the request; the employee will see it.");
        }

        String managerName = employeeName(me);
        auditLogRepository.save(AuditLog.builder()
                .entityName(ENTITY)
                .entityId(requestId)
                .action(approve ? ACTION_MANAGER_APPROVED : ACTION_MANAGER_REJECTED)
                .newValue((approve ? "Approved" : "Rejected") + " by reporting manager " + managerName + " (" + me + ")")
                .reason(reason)
                .performedBy(currentUserService.getActorId())
                .performedAt(LocalDateTime.now(clock))
                .source(AuditSource.EMPLOYEE)
                .build());

        String dates = dateRange(pending.startDate(), pending.endDate());
        String what = pending.title() + (dates != null ? " (" + dates + ")" : "");
        if (approve) {
            NotificationDraft toFinance = financeDraft(requestRow, false);
            notifyFinance(toFinance.toBuilder()
                    .message(toFinance.message() + " Approved by " + managerName + (reason != null ? ": " + reason : "") + ".")
                    .build());
            notificationService.notifyEmployee(pending.employeeId(), NotificationDraft.builder()
                    .category(NotificationCategory.PENDING)
                    .eventType(ACTION_MANAGER_APPROVED)
                    .title("Company card request approved by your manager")
                    .message(managerName + " approved your company card request for " + what
                            + ". Finance will choose a card and assign it to you."
                            + (reason != null ? " Note: " + reason : ""))
                    .actorName(managerName)
                    .statusLabel("Waiting for Finance")
                    .link("/expense-management/corporate-cards")
                    .build());
        } else {
            rejectCardAdvance(requestId, "Rejected by your reporting manager " + managerName + ": " + reason);
            notificationService.notifyEmployee(pending.employeeId(), NotificationDraft.builder()
                    .category(NotificationCategory.FAILED)
                    .eventType(ACTION_MANAGER_REJECTED)
                    .title("Company card request rejected by your manager")
                    .message(managerName + " rejected your company card request for " + what + ". Reason: " + reason)
                    .actorName(managerName)
                    .statusLabel("Rejected")
                    .link("/expense-management/corporate-cards")
                    .build());
        }
        log.info("Manager {} {} the corporate card request {}", me, approve ? "approved" : "rejected", requestId);
        return pending;
    }

    // ------------------------------------------------------------------ Finance: what is waiting

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPendingRequest> pendingRequests() {
        LocalDate today = LocalDate.now(clock);
        // Finance sees a request only once the reporting manager has approved it.
        return recentByRequest().values().stream()
                .filter(rows -> approvalOf(rows).stage() == CorporateCardRequestStage.PENDING_FINANCE)
                .map(rows -> pendingOf(latestRequest(rows), today))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(CorporateCardPendingRequest::requestedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPendingRequest> awaitingManagerRequests() {
        LocalDate today = LocalDate.now(clock);
        return recentByRequest().values().stream()
                .filter(rows -> approvalOf(rows).stage() == CorporateCardRequestStage.PENDING_MANAGER)
                .map(rows -> pendingOf(latestRequest(rows), today))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(CorporateCardPendingRequest::requestedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    @Override
    public CorporateCardPendingRequest financeDecline(UUID requestId, String note) {
        List<AuditLog> rows = auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, requestId);
        AuditLog requestRow = latestRequest(rows);
        if (requestRow == null) {
            throw new ResourceNotFoundException("Card request not found with id: " + requestId);
        }
        CorporateCardPendingRequest pending = pendingOf(requestRow, LocalDate.now(clock));
        if (pending == null) {
            throw new BusinessRuleViolationException("This request is no longer waiting: the trip has ended or closed, "
                    + "or a card was already assigned for it.");
        }
        Approval approval = approvalOf(rows);
        if (approval.stage() != CorporateCardRequestStage.PENDING_FINANCE) {
            throw new BusinessRuleViolationException(approval.stage() == CorporateCardRequestStage.PENDING_MANAGER
                    ? "This request is still with the reporting manager."
                    : "This request was already rejected or declined.");
        }
        String reason = trimToNull(note);
        if (reason == null) {
            throw new IllegalArgumentException("Give a reason for declining the request; the employee will see it.");
        }

        String actorId = currentUserService.getActorId();
        String me = currentUserService.getEmployeeId();
        String financeName = me != null && !me.isBlank() ? employeeName(me) : "Finance";
        auditLogRepository.save(AuditLog.builder()
                .entityName(ENTITY)
                .entityId(requestId)
                .action(ACTION_FINANCE_DECLINED)
                .newValue("Declined by Finance: " + financeName + (me != null ? " (" + me + ")" : ""))
                .reason(reason)
                .performedBy(actorId)
                .performedAt(LocalDateTime.now(clock))
                .source(AuditSource.EMPLOYEE)
                .build());

        rejectCardAdvance(requestId, "Declined by Finance (" + financeName + "): " + reason);

        String dates = dateRange(pending.startDate(), pending.endDate());
        String what = pending.title() + (dates != null ? " (" + dates + ")" : "");
        notificationService.notifyEmployee(pending.employeeId(), NotificationDraft.builder()
                .category(NotificationCategory.FAILED)
                .eventType(ACTION_FINANCE_DECLINED)
                .title("Company card request declined by Finance")
                .message(financeName + " declined your company card request for " + what + ". Reason: " + reason
                        + " You can ask again if needed.")
                .actorName(financeName)
                .statusLabel("Declined")
                .link("/expense-management/corporate-cards")
                .build());
        log.info("Finance {} declined the corporate card request {}", actorId, requestId);
        return pending;
    }

    // ------------------------------------------------------------------ history (waiting or not)

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPendingRequest> financeRequestHistory() {
        // Finance only ever sees requests the manager approved: not those still with, or rejected by, the manager.
        return history(r -> r.stage() != CorporateCardRequestStage.PENDING_MANAGER
                && r.stage() != CorporateCardRequestStage.MANAGER_REJECTED);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPendingRequest> managerRequestHistory() {
        String me = callerEmployeeId();
        return history(r -> me.equals(managerOf(r.employeeId())));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, CorporateCardTripResponse> plannedTripsOf(java.util.Collection<CorporateCardAssignment> holdings) {
        List<CorporateCardAssignment> unlinked = holdings == null ? List.of() : holdings.stream()
                .filter(a -> a != null && a.getAssignmentId() != null && a.getEmployeeId() != null && !a.hasTrip())
                .toList();
        if (unlinked.isEmpty()) {
            return Map.of();
        }
        // Upcoming-trip requests the manager approved (manager-rejected or Finance-declined ones were never served).
        record Planned(UUID requestId, PlannedDetails details, LocalDateTime requestedAt) {
        }
        List<Planned> planned = new ArrayList<>();
        recentByRequest().values().forEach(rows -> {
            AuditLog row = latestRequest(rows);
            if (row == null || !ACTION_PLANNED.equals(row.getAction())) {
                return;
            }
            CorporateCardRequestStage stage = approvalOf(rows).stage();
            if (stage != CorporateCardRequestStage.PENDING_FINANCE && stage != CorporateCardRequestStage.CARD_ASSIGNED) {
                return;
            }
            PlannedDetails d = readPlanned(row);
            if (d != null && d.employeeId() != null) {
                planned.add(new Planned(row.getEntityId(), d, row.getPerformedAt()));
            }
        });
        if (planned.isEmpty()) {
            return Map.of();
        }
        // Newest request first: a card moved to a later trip shows that trip, not the one it was first issued for.
        planned.sort(Comparator.comparing(Planned::requestedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        Map<UUID, CorporateCardTripResponse> out = new LinkedHashMap<>();
        for (CorporateCardAssignment a : unlinked) {
            planned.stream()
                    .filter(p -> a.getEmployeeId().equals(p.details().employeeId()))
                    // Same rule as servedPlanned: issued after the request, and kept through the trip's dates.
                    .filter(p -> a.getAssignedAt() == null || p.requestedAt() == null || !a.getAssignedAt().isBefore(p.requestedAt()))
                    .filter(p -> covers(a, p.details().startDate(), p.details().endDate()))
                    .findFirst()
                    .ifPresent(p -> out.put(a.getAssignmentId(), new CorporateCardTripResponse(
                            CorporateCardPendingRequest.UPCOMING_TRIP, p.requestId(), null, p.details().purpose(),
                            p.details().startDate(), p.details().endDate(), null, false)));
        }
        return out;
    }

    private List<CorporateCardPendingRequest> history(java.util.function.Predicate<CorporateCardPendingRequest> keep) {
        return recentByRequest().values().stream()
                .map(this::historyOf)
                .filter(Objects::nonNull)
                .filter(keep)
                .sorted(Comparator.comparing(CorporateCardPendingRequest::requestedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    /**
     * A request as a history row, whether it is still waiting or not: its stage ({@code CARD_ASSIGNED} once a card was
     * given for it) and the card. Null when its trip was deleted or the row cannot be read.
     */
    private CorporateCardPendingRequest historyOf(List<AuditLog> rows) {
        AuditLog row = latestRequest(rows);
        if (row == null) {
            return null;
        }
        Approval approval = approvalOf(rows);
        if (ACTION_PLANNED.equals(row.getAction())) {
            PlannedDetails d = readPlanned(row);
            if (d == null || d.employeeId() == null) {
                return null;
            }
            CorporateCardAssignment given = servedPlanned(d, row.getPerformedAt());
            return new CorporateCardPendingRequest(CorporateCardPendingRequest.UPCOMING_TRIP, row.getEntityId(), null,
                    d.employeeId(), employeeName(d.employeeId()), d.purpose(), d.startDate(), d.endDate(), row.getReason(),
                    row.getPerformedAt(), d.amountNeeded(), d.neededByDate(), d.settlementDueDate(),
                    given != null ? CorporateCardRequestStage.CARD_ASSIGNED : approval.stage(),
                    given != null ? given.getCard().displayLabel() : null)
                    .withCostCenter(homeCostCenter(d.employeeId()));
        }
        UUID id = row.getEntityId();
        TripRef trip = tripRef(id);
        if (trip == null || trip.ownerId() == null) {
            return null; // deleted since
        }
        CorporateCardTripResponse view = trip.view();
        // Counted from the first request on the trip: a card given before a later reminder still served it.
        LocalDateTime firstAsked = rows.stream()
                .filter(r -> isRequest(r.getAction()))
                .map(AuditLog::getPerformedAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(row.getPerformedAt());
        CorporateCardAssignment given = servedTrip(id, trip.ownerId(), view, firstAsked, trip.cardAdvance());
        return new CorporateCardPendingRequest(view.type(), id, id, trip.ownerId(), employeeName(trip.ownerId()),
                CorporateCardServiceImpl.tripLabel(view), view.startDate(), view.endDate(), row.getReason(),
                row.getPerformedAt(), latestAmount(rows), trip.neededByDate(), trip.settlementDueDate(),
                given != null ? CorporateCardRequestStage.CARD_ASSIGNED : approval.stage(),
                given != null ? given.getCard().displayLabel() : null)
                .withCostCenter(trip.costCenter());
    }

    /**
     * The card given for a trip request: one linked to the trip (the one still held first), else an unlinked card
     * assigned since the request and kept through the trip's dates; null if none.
     */
    private CorporateCardAssignment servedTrip(UUID tripId, String owner, CorporateCardTripResponse view,
                                               LocalDateTime requestedAt, boolean cardAdvance) {
        List<CorporateCardAssignment> all = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(owner).stream()
                .filter(a -> a.getCard() != null)
                .toList();
        return all.stream()
                .filter(a -> tripId.equals(a.getTripCashAdvanceId()) || tripId.equals(a.getTripReportId())
                        || tripId.equals(a.getCardRequestId()))
                .min(Comparator.comparing((CorporateCardAssignment a) -> !a.isCurrent()))
                .orElseGet(() -> cardAdvance ? null : all.stream()
                        .filter(a -> !a.hasTrip())
                        .filter(a -> a.getAssignedAt() == null || requestedAt == null || !a.getAssignedAt().isBefore(requestedAt))
                        .filter(a -> covers(a, view.startDate(), view.endDate()))
                        .findFirst()
                        .orElse(null));
    }

    /** The last 60 days of request and decision rows, grouped per request id (trip or upcoming-trip request), newest first. */
    private Map<UUID, List<AuditLog>> recentByRequest() {
        Map<UUID, List<AuditLog>> byId = new LinkedHashMap<>();
        auditLogRepository.search(ENTITY, null, null, null, null,
                        LocalDateTime.now(clock).minusDays(LIST_DAYS), null, null, PageRequest.of(0, 500)).getContent()
                .stream()
                .filter(row -> row.getEntityId() != null)
                .forEach(row -> byId.computeIfAbsent(row.getEntityId(), k -> new ArrayList<>()).add(row));
        return byId;
    }

    /** The request as a still-open pending row, whoever must act on it; null when it is no longer waiting. */
    private CorporateCardPendingRequest pendingOf(AuditLog requestRow, LocalDate today) {
        if (requestRow == null) {
            return null;
        }
        return ACTION_PLANNED.equals(requestRow.getAction()) ? pendingPlanned(requestRow, today) : pendingTrip(requestRow, today);
    }

    private CorporateCardPendingRequest pendingPlanned(AuditLog row, LocalDate today) {
        CorporateCardPlannedTripResponse r = toPlanned(row, Approval.PENDING); // the stage is not part of the pending row
        if (r == null || r.assignedCard() != null || r.endDate() == null || r.endDate().isBefore(today)) {
            return null;
        }
        return new CorporateCardPendingRequest(CorporateCardPendingRequest.UPCOMING_TRIP, r.requestId(), null,
                r.employeeId(), r.employeeName(), r.purpose(), r.startDate(), r.endDate(), r.note(), r.requestedAt(),
                r.amountNeeded(), r.neededByDate(), r.settlementDueDate())
                .withCostCenter(homeCostCenter(r.employeeId()));
    }

    private CorporateCardPendingRequest pendingTrip(AuditLog row, LocalDate today) {
        UUID id = row.getEntityId();
        TripRef trip = tripRef(id);
        if (trip == null) {
            return null; // deleted since
        }
        CorporateCardTripResponse view = trip.view();
        String owner = trip.ownerId();
        if (trip.closed() || owner == null || (view.endDate() != null && view.endDate().isBefore(today))) {
            return null;
        }
        LocalDateTime requestedAt = row.getPerformedAt();
        boolean served = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(owner).stream()
                .filter(a -> a.getAssignedAt() == null || requestedAt == null || !a.getAssignedAt().isBefore(requestedAt))
                .anyMatch(a -> serves(a, id, view, trip.cardAdvance()));
        if (served) {
            return null;
        }
        return new CorporateCardPendingRequest(view.type(), id, id, owner, employeeName(owner),
                CorporateCardServiceImpl.tripLabel(view), view.startDate(), view.endDate(), row.getReason(), requestedAt,
                amountOf(row), trip.neededByDate(), trip.settlementDueDate());
    }

    /**
     * True when a holding is meant to cover the trip: the card was handed over by the trip's end and is kept until the
     * trip ends. "Kept until" is the return date once handed back, otherwise the expected return date Finance set (a
     * card given for an earlier trip is due back at that trip's end, so it does not cover a later trip). A holding with
     * neither date is open-ended and covers any trip; unknown trip dates do not rule a card out.
     */
    private static boolean covers(CorporateCardAssignment a, LocalDate start, LocalDate end) {
        boolean handedOverInTime = end == null || !a.getAssignedFrom().isAfter(end);
        LocalDate keptUntil = a.getAssignedTo() != null ? a.getAssignedTo() : a.getExpectedReturnDate();
        LocalDate lastTripDay = end != null ? end : start;
        boolean keptLongEnough = keptUntil == null || lastTripDay == null || !keptUntil.isBefore(lastTripDay);
        return handedOverInTime && keptLongEnough;
    }

    // ------------------------------------------------------------------ approval stage

    private static boolean isRequest(String action) {
        return ACTION.equals(action) || ACTION_PLANNED.equals(action);
    }

    private static boolean isDecision(String action) {
        return ACTION_MANAGER_APPROVED.equals(action) || ACTION_MANAGER_REJECTED.equals(action);
    }

    /** The newest request row among {@code rows} (newest first); null if none. */
    private static AuditLog latestRequest(List<AuditLog> rows) {
        return rows.stream().filter(r -> isRequest(r.getAction())).findFirst().orElse(null);
    }

    /**
     * Where a request stands, from its audit rows (any order). No decision yet: with the manager. Approved: with
     * Finance (also for later reminders on the same trip). Rejected: rejected, unless the employee asked again after.
     */
    static Approval approvalOf(List<AuditLog> rows) {
        LocalDateTime lastAsked = rows.stream()
                .filter(r -> isRequest(r.getAction()))
                .map(AuditLog::getPerformedAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);
        // The latest decision of the manager or of Finance (a Finance decline comes after the manager's approval).
        AuditLog decision = rows.stream()
                .filter(r -> isDecision(r.getAction()) || ACTION_FINANCE_DECLINED.equals(r.getAction()))
                .max(Comparator.comparing(AuditLog::getPerformedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(null);
        if (decision == null) {
            return Approval.PENDING;
        }
        if (ACTION_MANAGER_APPROVED.equals(decision.getAction())) {
            return new Approval(CorporateCardRequestStage.PENDING_FINANCE, decision.getReason(), decision.getPerformedAt());
        }
        // Rejected by the manager or declined by Finance: asking again sends it back to the manager.
        boolean askedAgain = lastAsked != null && decision.getPerformedAt() != null && lastAsked.isAfter(decision.getPerformedAt());
        CorporateCardRequestStage stage = ACTION_FINANCE_DECLINED.equals(decision.getAction())
                ? CorporateCardRequestStage.FINANCE_DECLINED : CorporateCardRequestStage.MANAGER_REJECTED;
        return askedAgain ? Approval.PENDING : new Approval(stage, decision.getReason(), decision.getPerformedAt());
    }

    /** Rejected by the manager or declined by Finance: the employee may ask again at once. */
    private static boolean isRejected(CorporateCardRequestStage stage) {
        return stage == CorporateCardRequestStage.MANAGER_REJECTED || stage == CorporateCardRequestStage.FINANCE_DECLINED;
    }

    private Approval approvalOf(UUID requestId) {
        return approvalOf(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, requestId));
    }

    /** The employee's reporting manager (their employee id) from the employee cache; null if none on record. */
    private String managerOf(String employeeId) {
        if (employeeId == null) {
            return null;
        }
        return employeeCacheRepository.findByEmployeeId(employeeId)
                .map(EmployeeCache::getManagerEmployeeId)
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .orElse(null);
    }

    // ------------------------------------------------------------------ helpers

    /** The Finance notification for a request the manager approved (or one that needs no approval). */
    private NotificationDraft financeDraft(AuditLog requestRow, boolean reminder) {
        String note = requestRow.getReason();
        if (ACTION_PLANNED.equals(requestRow.getAction())) {
            PlannedDetails d = readPlanned(requestRow);
            String employeeName = d != null ? employeeName(d.employeeId()) : "An employee";
            String what = d != null ? d.purpose() + " (" + dateRange(d.startDate(), d.endDate()) + ")" + amountText(d.amountNeeded())
                    + datesText(d.neededByDate(), d.settlementDueDate())
                    : "an upcoming trip";
            return NotificationDraft.builder()
                    .category(NotificationCategory.ACTION_REQUIRED)
                    .eventType(ACTION_PLANNED)
                    .title((reminder ? "Reminder: c" : "C") + "ompany card requested for an upcoming trip")
                    .message(employeeName + " asked for a company card for " + what + "."
                            + (note != null ? " Note: " + note : "")
                            + " Assign a card for these dates; their expense report after the trip can then use it.")
                    .actorName(employeeName)
                    .statusLabel("Card requested")
                    .actionLabel("Assign a card")
                    .link("/expense-management/corporate-cards?cardRequestId=" + requestRow.getEntityId())
                    .build();
        }
        TripRef trip = tripRef(requestRow.getEntityId());
        CorporateCardTripResponse view = trip != null ? trip.view() : null;
        String owner = trip != null ? trip.ownerId() : null;
        String employeeName = owner != null ? employeeName(owner) : "An employee";
        String label = view != null ? CorporateCardServiceImpl.tripLabel(view) : "a trip";
        String dates = view != null ? dateRange(view.startDate(), view.endDate()) : null;
        return NotificationDraft.builder()
                .category(NotificationCategory.ACTION_REQUIRED)
                .eventType(ACTION)
                .title((reminder ? "Reminder: company card requested for " : "Company card requested for ") + label)
                .message(employeeName + " asked for a company card for trip " + label
                        + (dates != null ? " (" + dates + ")" : "") + amountText(amountOf(requestRow)) + "."
                        + (note != null ? " Note: " + note : "")
                        + " Choose an available card and assign it for this trip; the spending limit is filled in with the amount asked for.")
                .actorName(employeeName)
                .statusLabel("Card requested")
                .actionLabel("Assign a card")
                .link(view == null ? "/expense-management/corporate-cards"
                        : "/expense-management/corporate-cards?cardRequestFor=" + owner
                        + "&tripType=" + view.type() + "&tripId=" + view.id())
                .build();
    }

    /**
     * A card request that is a card-type cash advance ends with it: the advance is marked rejected with the reason, so
     * My Advances shows it and no card can be issued on it. Other advances and reports are left alone.
     */
    private void rejectCardAdvance(UUID id, String reason) {
        if (cardRequestService != null) {
            cardRequestService.reject(id, reason);
        }
        cashAdvanceRepository.findById(id)
                .filter(CorporateCardServiceImpl::isCardAdvance)
                .filter(a -> CorporateCardServiceImpl.CARD_REQUESTED.equalsIgnoreCase(a.getStatus()))
                .ifPresent(a -> {
                    a.setStatus("REJECTED");
                    a.setRejectionReason(reason);
                    cashAdvanceRepository.save(a);
                });
    }

    /** The cash advance or report with this id, whoever owns it; null when it was deleted. */
    private TripRef tripRef(UUID id) {
        com.expense_management_service.entity.CardRequest cr = cardRequest(id);
        if (cr != null) {
            // Served only by a card assigned for it (linked by cardRequestId), never by a card held anyway.
            return new TripRef(toTrip(cr), cr.getEmployeeId(), cr.getStatus().isFinal(), cr.getNeededByDate(),
                    cr.getSettlementDueDate(), true, cr.getCostCenter());
        }
        CashAdvance advance = cashAdvanceRepository.findById(id).orElse(null);
        if (advance != null) {
            // A card request stored as a card advance carries its needed-by and settlement dates, as the form had them.
            boolean card = CorporateCardServiceImpl.isCardAdvance(advance);
            return new TripRef(CorporateCardServiceImpl.toTrip(advance), advance.getEmployeeId(),
                    CorporateCardServiceImpl.isClosedAdvance(advance),
                    card ? advance.getNeededByDate() : null, card ? advance.getSettlementDueDate() : null, card);
        }
        ExpenseReport report = expenseReportRepository.findById(id).orElse(null);
        if (report == null) {
            return null;
        }
        return new TripRef(CorporateCardServiceImpl.toTrip(report), report.getEmployeeId(),
                report.getReportStatus() != null && CorporateCardServiceImpl.CLOSED_TRIP_REPORTS.contains(report.getReportStatus()),
                report.getCostCenter());
    }

    /**
     * The employee's home cost center: the first active cost center (by code) of their department, the same rule the
     * card's default cost center uses. Null when the department or its cost center is not known.
     */
    private CostCenter homeCostCenter(String employeeId) {
        if (costCenterRepository == null || employeeId == null) {
            return null;
        }
        String department = employeeCacheRepository.findByEmployeeId(employeeId).map(EmployeeCache::getDepartmentUuid).orElse(null);
        if (department == null || department.isBlank()) {
            return null;
        }
        UUID departmentUuid;
        try {
            departmentUuid = UUID.fromString(department.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
        return costCenterRepository.findByDepartmentUuidOrderByCostCenterCodeAsc(departmentUuid).stream()
                .filter(cc -> "ACTIVE".equalsIgnoreCase(cc.getStatus()))
                .findFirst()
                .orElse(null);
    }

    /** Finance Executive, Finance (manager) and Admin inboxes. */
    private void notifyFinance(NotificationDraft draft) {
        notificationService.notifyRole(NotificationService.ROLE_FINANCE, draft);
        notificationService.notifyRole(RoleConstants.FINANCE, draft);
        notificationService.notifyRole(NotificationService.ROLE_ADMIN, draft);
    }

    private String callerEmployeeId() {
        String me = currentUserService.getEmployeeId();
        if (me == null || me.isBlank()) {
            throw new AccessDeniedException("Your login has no employee ID, so a card cannot be requested.");
        }
        return me;
    }

    private Trip loadOwnTrip(String tripType, UUID tripId) {
        String me = callerEmployeeId();
        if (CorporateCardTripResponse.EXPENSE_REPORT.equals(tripType)) {
            ExpenseReport report = expenseReportRepository.findById(tripId)
                    .orElseThrow(() -> new ResourceNotFoundException("ExpenseReport not found with id: " + tripId));
            assertOwner(report.getEmployeeId(), me);
            boolean closed = report.getReportStatus() != null
                    && CorporateCardServiceImpl.CLOSED_TRIP_REPORTS.contains(report.getReportStatus());
            return new Trip(CorporateCardServiceImpl.toTrip(report), report, closed, me);
        }
        if (CorporateCardTripResponse.CASH_ADVANCE.equals(tripType)) {
            CashAdvance advance = cashAdvanceRepository.findById(tripId)
                    .orElseThrow(() -> new ResourceNotFoundException("CashAdvance not found with id: " + tripId));
            assertOwner(advance.getEmployeeId(), me);
            return new Trip(CorporateCardServiceImpl.toTrip(advance), null, CorporateCardServiceImpl.isClosedAdvance(advance), me);
        }
        throw new IllegalArgumentException("Trip type must be EXPENSE_REPORT or CASH_ADVANCE.");
    }

    private static void assertOwner(String ownerId, String me) {
        if (!Objects.equals(ownerId, me)) {
            throw new AccessDeniedException("You can only request a company card for your own trip.");
        }
    }

    private CorporateCardTripRequestStatus statusOf(Trip trip) {
        List<AuditLog> rows = auditLogRepository
                .findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, trip.view().id());
        LocalDateTime last = rows.stream()
                .filter(a -> ACTION.equals(a.getAction()))
                .map(AuditLog::getPerformedAt)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        Approval approval = last != null ? approvalOf(rows) : null;
        CorporateCardRequestStage stage = approval != null ? approval.stage() : null;
        String stageNote = approval != null ? approval.note() : null;

        if (trip.closed()) {
            return new CorporateCardTripRequestStatus(trip.view(), false, "This trip is "
                    + humanStatus(trip.view().status()) + ". A card can only be requested for an open trip.", last, null,
                    stage, stageNote, null);
        }
        LocalDate end = trip.view().endDate();
        if (end != null && end.isBefore(LocalDate.now(clock))) {
            return new CorporateCardTripRequestStatus(trip.view(), false, "This trip ended on " + DAY.format(end)
                    + ". A company card is requested before the trip.", last, null, stage, stageNote, null);
        }

        List<CorporateCardAssignment> active = currentActiveCards(trip.ownerId());
        // A card Finance already gave for this very trip: nothing more to ask for.
        CorporateCardAssignment forThisTrip = active.stream()
                .filter(a -> a.hasTrip() && usableOn(a, trip))
                .findFirst()
                .orElse(null);
        if (forThisTrip != null) {
            String card = forThisTrip.getCard().displayLabel();
            return new CorporateCardTripRequestStatus(trip.view(), false, "Finance already gave you " + card
                    + " for this trip. Choose it under How did you pay? → Company card.", last, card,
                    stage, stageNote, null);
        }
        // A general card kept through the trip can be used on it, but the employee may still ask for another one.
        String otherCard = active.stream()
                .filter(a -> !a.hasTrip() && usableOn(a, trip))
                .map(a -> a.getCard().displayLabel())
                .findFirst()
                .orElse(null);

        // A rejected request can be sent again at once. Otherwise one request (or reminder) per 24 hours, counted from
        // the later of the last request and the manager's approval.
        if (last != null && !isRejected(stage)) {
            LocalDateTime since = approval.decidedAt() != null && approval.decidedAt().isAfter(last) ? approval.decidedAt() : last;
            if (since.plus(REMINDER_AFTER).isAfter(LocalDateTime.now(clock))) {
                return new CorporateCardTripRequestStatus(trip.view(), false, waitMessage(since, approval), last, null,
                        stage, stageNote, otherCard);
            }
        }
        return new CorporateCardTripRequestStatus(trip.view(), true, null, last, null, stage, stageNote, otherCard);
    }

    /**
     * The card request's journey on this trip for the trip page: what was asked (and how much), the manager's decision,
     * and the card Finance assigned with its limit and dates. Read from the request audit rows and the trip-linked
     * assignment, so it also covers a card given without a request. Null when neither exists.
     */
    private CorporateCardTripRequestStatus.Progress progressOf(Trip trip) {
        List<AuditLog> rows = auditLogRepository
                .findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, trip.view().id());
        return progressOf(rows, givenFor(trip));
    }

    /** Latest card linked to this trip: the one still held first, else the most recently assigned; null if none. */
    private CorporateCardAssignment givenFor(Trip trip) {
        return assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(trip.ownerId()).stream()
                .filter(a -> a.getCard() != null && (a.hasTrip() || a.hasCardRequest()) && usableOn(a, trip))
                .min(Comparator.comparing((CorporateCardAssignment a) -> !a.isCurrent())
                        .thenComparing(CorporateCardAssignment::getAssignedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .orElse(null);
    }

    /** The request's journey from its audit rows (newest first) and the card it was served with; null when neither exists. */
    private CorporateCardTripRequestStatus.Progress progressOf(List<AuditLog> rows, CorporateCardAssignment given) {
        List<AuditLog> requests = rows.stream().filter(r -> isRequest(r.getAction())).toList(); // newest first
        AuditLog latest = requests.isEmpty() ? null : requests.get(0);
        AuditLog first = requests.isEmpty() ? null : requests.get(requests.size() - 1);
        AuditLog decision = rows.stream()
                .filter(r -> isDecision(r.getAction()))
                .max(Comparator.comparing(AuditLog::getPerformedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(null);
        if (latest == null && given == null) {
            return null;
        }
        return new CorporateCardTripRequestStatus.Progress(
                first != null ? first.getPerformedAt() : null,
                latestAmount(rows),
                latest != null ? latest.getReason() : null,
                decision != null && decision.getPerformedBy() != null ? employeeName(decision.getPerformedBy()) : null,
                decision != null ? decision.getPerformedAt() : null,
                given != null ? given.getCard().displayLabel() : null,
                given != null && given.getAssignedBy() != null ? employeeName(given.getAssignedBy()) : null,
                given != null ? given.getAssignedAt() : null,
                given != null ? given.getAssignedFrom() : null,
                given != null ? given.getExpectedReturnDate() : null,
                given != null ? given.getAssignedTo() : null,
                given != null && given.getAssignedTo() != null && given.getUnassignedBy() != null
                        ? employeeName(given.getUnassignedBy()) : null,
                given != null && given.getAssignedTo() != null ? trimToNull(given.getUnassignReason()) : null,
                given != null ? given.getSpendLimit() : null,
                baseCurrencyCode);
    }

    private List<CorporateCardAssignment> currentActiveCards(String employeeId) {
        return assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(employeeId).stream()
                .filter(CorporateCardAssignment::isCurrent)
                .filter(a -> a.getCard() != null && a.getCard().getStatus() == CorporateCardStatus.ACTIVE)
                .toList();
    }

    /**
     * True when a card held under {@code a} is already meant for this trip, so another card should not be asked for:
     * a card linked to this trip (or to the report's cash advance), or an unlinked card kept through the trip's dates.
     */
    private static boolean usableOn(CorporateCardAssignment a, Trip trip) {
        if (CorporateCardTripResponse.CARD_REQUEST.equals(trip.view().type())) {
            return trip.view().id().equals(a.getCardRequestId());
        }
        if (a.hasCardRequest() && !a.hasTrip()) {
            return covers(a, trip.view().startDate(), trip.view().endDate());
        }
        if (!a.hasTrip()) {
            return covers(a, trip.view().startDate(), trip.view().endDate());
        }
        UUID id = trip.view().id();
        if (CorporateCardTripResponse.EXPENSE_REPORT.equals(trip.view().type())) {
            if (id.equals(a.getTripReportId())) {
                return true;
            }
            CashAdvance advance = trip.report() != null ? trip.report().getCashAdvance() : null;
            return advance != null && advance.getAdvanceId().equals(a.getTripCashAdvanceId());
        }
        return id.equals(a.getTripCashAdvanceId());
    }

    /** The employee's upcoming-trip requests made since {@code since}, newest first. */
    private List<CorporateCardPlannedTripResponse> myPlanned(String employeeId, LocalDateTime since) {
        return auditLogRepository.search(ENTITY, null, ACTION_PLANNED, currentUserService.getActorId(), null, since, null,
                        null, PageRequest.of(0, 50)).getContent().stream()
                .map(row -> toPlanned(row, approvalOf(row.getEntityId())))
                .filter(Objects::nonNull)
                .filter(r -> employeeId.equals(r.employeeId()))
                .toList();
    }

    /** Reads an upcoming-trip audit row; null when it cannot be read. */
    private CorporateCardPlannedTripResponse toPlanned(AuditLog row, Approval approval) {
        PlannedDetails d = readPlanned(row);
        if (d == null) {
            return null;
        }
        return new CorporateCardPlannedTripResponse(row.getEntityId(), d.employeeId(), employeeName(d.employeeId()),
                d.startDate(), d.endDate(), d.purpose(), row.getReason(), row.getPerformedAt(),
                assignedSince(d, row.getPerformedAt()), approval.stage(), approval.note(), d.amountNeeded(), null,
                d.neededByDate(), d.settlementDueDate());
    }

    private static PlannedDetails readPlanned(AuditLog row) {
        try {
            return JSON.readValue(row.getNewValue(), PlannedDetails.class);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            log.warn("Unreadable card request {}", row.getEntityId());
            return null;
        }
    }

    /**
     * The card assigned to the employee after the request, without a trip link, for a period that overlaps the trip;
     * null if none. A card linked to another trip does not count: it cannot be charged on this one.
     */
    private String assignedSince(PlannedDetails d, LocalDateTime requestedAt) {
        return assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(d.employeeId()).stream()
                .filter(a -> a.getAssignedAt() == null || requestedAt == null || !a.getAssignedAt().isBefore(requestedAt))
                .filter(a -> !a.hasTrip())
                .filter(a -> covers(a, d.startDate(), d.endDate()))
                .map(a -> a.getCard().displayLabel())
                .findFirst()
                .orElse(null);
    }

    private static String waitMessage(LocalDateTime since, Approval approval) {
        String after = " You can send a reminder after " + WHEN.format(since.plus(REMINDER_AFTER)) + ".";
        if (approval != null && approval.stage() == CorporateCardRequestStage.PENDING_FINANCE) {
            return "Your card request is approved and with Finance, who will assign a card." + after;
        }
        return "You asked your reporting manager for a card on " + WHEN.format(since)
                + ". Once they approve it, it goes to Finance." + after;
    }

    /** The amount needed on the card recorded on a request row; null when none was given (or the row is unreadable). */
    static BigDecimal amountOf(AuditLog row) {
        if (row == null) {
            return null;
        }
        if (ACTION_PLANNED.equals(row.getAction())) {
            PlannedDetails d = readPlanned(row);
            return d != null ? d.amountNeeded() : null;
        }
        if (row.getNewValue() == null) {
            return null;
        }
        java.util.regex.Matcher m = AMOUNT_PATTERN.matcher(row.getNewValue());
        return m.find() ? new BigDecimal(m.group(1)) : null;
    }

    /** The newest amount asked for among a request's rows (newest first); null when none. */
    private static BigDecimal latestAmount(List<AuditLog> rows) {
        return rows.stream()
                .filter(r -> isRequest(r.getAction()))
                .map(CorporateCardTripRequestServiceImpl::amountOf)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /** ", INR 40,000.00 needed on the card" for messages; empty when no amount. */
    private String amountText(BigDecimal amount) {
        return amount == null ? "" : ", " + baseCurrencyCode + " " + String.format("%,.2f", amount) + " needed on the card";
    }

    /** ", card needed by 10 Dec 2026, expenses by 20 Dec 2026" for the dates given; empty when neither is. */
    private static String datesText(LocalDate neededBy, LocalDate settlementDue) {
        return (neededBy != null ? ", card needed by " + DAY.format(neededBy) : "")
                + (settlementDue != null ? ", expenses by " + DAY.format(settlementDue) : "");
    }

    private static String dateRange(LocalDate start, LocalDate end) {
        if (start == null && end == null) {
            return null;
        }
        return (start != null ? DAY.format(start) : "?") + " to " + (end != null ? DAY.format(end) : "?");
    }

    private static String humanStatus(String status) {
        return status == null ? "closed" : status.replace('_', ' ').toLowerCase();
    }

    private String employeeName(String employeeId) {
        return employeeCacheRepository.findByEmployeeId(employeeId).map(CorporateCardServiceImpl::fullName).orElse(employeeId);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    // ------------------------------------------------------------------ company card requests (own record)

    /** The company card request with this id; null when the id is not one (or the repository is not wired). */
    private com.expense_management_service.entity.CardRequest cardRequest(UUID id) {
        return cardRequestRepository == null || id == null ? null : cardRequestRepository.findById(id).orElse(null);
    }

    /** A company card request as a trip: type {@code CARD_REQUEST}, its CCR number and the trip dates. */
    static CorporateCardTripResponse toTrip(com.expense_management_service.entity.CardRequest r) {
        return new CorporateCardTripResponse(CorporateCardTripResponse.CARD_REQUEST, r.getRequestId(), r.getRequestNumber(),
                r.getPurpose(), r.getTripStartDate(), r.getTripEndDate(), r.getStatus().name(), false);
    }
}
