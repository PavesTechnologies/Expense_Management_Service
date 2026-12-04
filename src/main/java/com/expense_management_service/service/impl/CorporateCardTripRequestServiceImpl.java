package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CorporateCardPlannedTripRequest;
import com.expense_management_service.dto.request.CorporateCardTripRequest;
import com.expense_management_service.dto.response.CorporateCardPendingRequest;
import com.expense_management_service.dto.response.CorporateCardPlannedTripResponse;
import com.expense_management_service.dto.response.CorporateCardTripRequestStatus;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.AuditSource;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.NotificationCategory;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.security.CurrentUserService;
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

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
 *   <li>Not when the employee already holds an active card that can be charged on this trip.</li>
 *   <li>At most one request per trip (or per same dates) every 24 hours; a later one acts as a reminder.</li>
 *   <li>Each request is one audit log row (entity {@value #ENTITY}) and is sent to the Finance Executive and Admin
 *       inboxes with a link that opens Corporate Cards with the request filled in.</li>
 * </ol>
 * Nothing new is stored: there is no request table, so no schema change.
 */
@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class CorporateCardTripRequestServiceImpl implements CorporateCardTripRequestService {

    static final String ENTITY = "CorporateCardRequest";
    static final String ACTION = "CORPORATE_CARD_REQUESTED";
    static final String ACTION_PLANNED = "CORPORATE_CARD_REQUESTED_PLANNED";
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

    /** The business clock. Tests replace it. */
    @Autowired
    private Clock clock = Clock.systemDefaultZone();

    /** The trip being asked about, already checked to belong to the caller. */
    private record Trip(CorporateCardTripResponse view, ExpenseReport report, boolean closed, String ownerId) {
    }

    /** What an upcoming-trip request stores in the audit row's {@code newValue}. */
    record PlannedDetails(String employeeId, LocalDate startDate, LocalDate endDate, String purpose) {
    }

    // ------------------------------------------------------------------ request for a report / advance

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardTripResponse> myRequestableAdvances() {
        String me = callerEmployeeId();
        LocalDate today = LocalDate.now(clock);
        return cashAdvanceRepository.findByEmployeeId(me).stream()
                .filter(a -> !CorporateCardServiceImpl.isClosedAdvance(a))
                .map(CorporateCardServiceImpl::toTrip)
                .filter(t -> t.endDate() == null || !t.endDate().isBefore(today))
                .sorted(Comparator.comparing(CorporateCardTripResponse::startDate, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardTripRequestStatus status(String tripType, UUID tripId) {
        return statusOf(loadOwnTrip(tripType, tripId));
    }

    @Override
    public CorporateCardTripRequestStatus request(CorporateCardTripRequest request) {
        Trip trip = loadOwnTrip(request.tripType(), request.tripId());
        CorporateCardTripRequestStatus status = statusOf(trip);
        if (!status.canRequest()) {
            throw new BusinessRuleViolationException(status.reason());
        }

        String note = trimToNull(request.note());
        String employeeName = employeeName(trip.ownerId());
        String label = CorporateCardServiceImpl.tripLabel(trip.view());
        LocalDateTime now = LocalDateTime.now(clock);

        auditLogRepository.save(AuditLog.builder()
                .entityName(ENTITY)
                .entityId(trip.view().id())
                .action(ACTION)
                .newValue(employeeName + " (" + trip.ownerId() + ") asked for a company card for trip " + label)
                .reason(note)
                .performedBy(currentUserService.getActorId())
                .performedAt(now)
                .source(AuditSource.EMPLOYEE)
                .build());

        boolean reminder = status.lastRequestedAt() != null;
        String dates = dateRange(trip.view().startDate(), trip.view().endDate());
        notifyFinance(NotificationDraft.builder()
                .category(NotificationCategory.ACTION_REQUIRED)
                .eventType(ACTION)
                .title((reminder ? "Reminder: company card requested for " : "Company card requested for ") + label)
                .message(employeeName + " asked for a company card for trip " + label
                        + (dates != null ? " (" + dates + ")" : "") + "."
                        + (note != null ? " Note: " + note : "")
                        + " Choose an available card and assign it for this trip.")
                .actorName(employeeName)
                .statusLabel("Card requested")
                .actionLabel("Assign a card")
                .link("/expense-management/corporate-cards?cardRequestFor=" + trip.ownerId()
                        + "&tripType=" + trip.view().type() + "&tripId=" + trip.view().id())
                .build());

        log.info("Employee {} requested a corporate card for {} {}", trip.ownerId(), trip.view().type(), trip.view().id());
        return new CorporateCardTripRequestStatus(trip.view(), false, waitMessage(now), now, null);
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

        CorporateCardAssignment held = currentActiveCards(me).stream()
                .filter(a -> !a.hasTrip())
                .findFirst()
                .orElse(null);
        if (held != null) {
            throw new BusinessRuleViolationException("You already hold " + held.getCard().displayLabel()
                    + ", which you can use on this trip. Choose it under How did you pay? → Company card.");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        CorporateCardPlannedTripResponse recent = myPlanned(me, now.minus(REMINDER_AFTER)).stream()
                .filter(r -> start.equals(r.startDate()) && end.equals(r.endDate()))
                .findFirst()
                .orElse(null);
        if (recent != null) {
            throw new BusinessRuleViolationException(waitMessage(recent.requestedAt()));
        }

        String purpose = request.purpose().trim();
        String note = trimToNull(request.note());
        String employeeName = employeeName(me);
        UUID requestId = UUID.randomUUID();
        auditLogRepository.save(AuditLog.builder()
                .entityName(ENTITY)
                .entityId(requestId)
                .action(ACTION_PLANNED)
                .newValue(toJson(new PlannedDetails(me, start, end, purpose)))
                .reason(note)
                .performedBy(currentUserService.getActorId())
                .performedAt(now)
                .source(AuditSource.EMPLOYEE)
                .build());

        String dates = dateRange(start, end);
        notifyFinance(NotificationDraft.builder()
                .category(NotificationCategory.ACTION_REQUIRED)
                .eventType(ACTION_PLANNED)
                .title("Company card requested for an upcoming trip")
                .message(employeeName + " asked for a company card for " + purpose + " (" + dates + ")."
                        + (note != null ? " Note: " + note : "")
                        + " Assign a card for these dates; their expense report after the trip can then use it.")
                .actorName(employeeName)
                .statusLabel("Card requested")
                .actionLabel("Assign a card")
                .link("/expense-management/corporate-cards?cardRequestId=" + requestId)
                .build());

        log.info("Employee {} requested a corporate card for an upcoming trip {} to {}", me, start, end);
        return new CorporateCardPlannedTripResponse(requestId, me, employeeName, start, end, purpose, note, now, null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPlannedTripResponse> myPlannedRequests() {
        String me = callerEmployeeId();
        LocalDateTime since = LocalDateTime.now(clock).minusDays(LIST_DAYS);
        List<CorporateCardPlannedTripResponse> all = new java.util.ArrayList<>(myPlanned(me, since));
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
        List<CorporateCardPlannedTripResponse> out = new java.util.ArrayList<>();
        for (AuditLog row : latest.values()) {
            UUID id = row.getEntityId();
            CorporateCardTripResponse view = cashAdvanceRepository.findById(id)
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
                    .filter(a -> id.equals(a.getTripCashAdvanceId()) || id.equals(a.getTripReportId())
                            || (!a.hasTrip() && overlaps(a, view.startDate(), view.endDate())))
                    .map(a -> a.getCard().displayLabel())
                    .findFirst()
                    .orElse(null);
            out.add(new CorporateCardPlannedTripResponse(id, me, name, view.startDate(), view.endDate(),
                    CorporateCardServiceImpl.tripLabel(view), row.getReason(), at, card));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public CorporateCardPlannedTripResponse plannedRequest(UUID requestId) {
        return auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, requestId).stream()
                .filter(a -> ACTION_PLANNED.equals(a.getAction()))
                .findFirst()
                .map(this::toPlanned)
                .filter(Objects::nonNull)
                .orElseThrow(() -> new ResourceNotFoundException("Card request not found with id: " + requestId));
    }

    // ------------------------------------------------------------------ Finance: what is waiting

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardPendingRequest> pendingRequests() {
        LocalDate today = LocalDate.now(clock);
        List<AuditLog> rows = auditLogRepository.search(ENTITY, null, null, null, null,
                LocalDateTime.now(clock).minusDays(LIST_DAYS), null, null, PageRequest.of(0, 500)).getContent();
        // Rows come newest first: the first row per trip is its latest request; older ones are the same trip.
        Map<UUID, CorporateCardPendingRequest> latest = new LinkedHashMap<>();
        for (AuditLog row : rows) {
            if (row.getEntityId() == null || latest.containsKey(row.getEntityId())) {
                continue;
            }
            CorporateCardPendingRequest pending = ACTION_PLANNED.equals(row.getAction()) ? pendingPlanned(row, today)
                    : ACTION.equals(row.getAction()) ? pendingTrip(row, today)
                    : null;
            latest.put(row.getEntityId(), pending); // null marks the trip as seen and not waiting
        }
        return latest.values().stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(CorporateCardPendingRequest::requestedAt,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    private CorporateCardPendingRequest pendingPlanned(AuditLog row, LocalDate today) {
        CorporateCardPlannedTripResponse r = toPlanned(row);
        if (r == null || r.assignedCard() != null || r.endDate() == null || r.endDate().isBefore(today)) {
            return null;
        }
        return new CorporateCardPendingRequest(CorporateCardPendingRequest.UPCOMING_TRIP, r.requestId(), null,
                r.employeeId(), r.employeeName(), r.purpose(), r.startDate(), r.endDate(), r.note(), r.requestedAt());
    }

    private CorporateCardPendingRequest pendingTrip(AuditLog row, LocalDate today) {
        UUID id = row.getEntityId();
        CorporateCardTripResponse view;
        String owner;
        boolean closed;
        CashAdvance advance = cashAdvanceRepository.findById(id).orElse(null);
        if (advance != null) {
            view = CorporateCardServiceImpl.toTrip(advance);
            owner = advance.getEmployeeId();
            closed = CorporateCardServiceImpl.isClosedAdvance(advance);
        } else {
            ExpenseReport report = expenseReportRepository.findById(id).orElse(null);
            if (report == null) {
                return null; // deleted since
            }
            view = CorporateCardServiceImpl.toTrip(report);
            owner = report.getEmployeeId();
            closed = report.getReportStatus() != null
                    && CorporateCardServiceImpl.CLOSED_TRIP_REPORTS.contains(report.getReportStatus());
        }
        if (closed || owner == null || (view.endDate() != null && view.endDate().isBefore(today))) {
            return null;
        }
        LocalDateTime requestedAt = row.getPerformedAt();
        boolean served = assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(owner).stream()
                .filter(a -> a.getAssignedAt() == null || requestedAt == null || !a.getAssignedAt().isBefore(requestedAt))
                .anyMatch(a -> id.equals(a.getTripCashAdvanceId()) || id.equals(a.getTripReportId())
                        || (!a.hasTrip() && overlaps(a, view.startDate(), view.endDate())));
        if (served) {
            return null;
        }
        return new CorporateCardPendingRequest(view.type(), id, id, owner, employeeName(owner),
                CorporateCardServiceImpl.tripLabel(view), view.startDate(), view.endDate(), row.getReason(), requestedAt);
    }

    /** True when the assignment period overlaps the trip dates (unknown dates count as overlapping). */
    private static boolean overlaps(CorporateCardAssignment a, LocalDate start, LocalDate end) {
        boolean startsInTime = end == null || !a.getAssignedFrom().isAfter(end);
        boolean lastsLongEnough = start == null || a.getAssignedTo() == null || !a.getAssignedTo().isBefore(start);
        return startsInTime && lastsLongEnough;
    }

    // ------------------------------------------------------------------ helpers

    private void notifyFinance(NotificationDraft draft) {
        notificationService.notifyRole(NotificationService.ROLE_FINANCE, draft);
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
        LocalDateTime last = auditLogRepository
                .findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(ENTITY, trip.view().id()).stream()
                .filter(a -> ACTION.equals(a.getAction()))
                .map(AuditLog::getPerformedAt)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);

        if (trip.closed()) {
            return new CorporateCardTripRequestStatus(trip.view(), false, "This trip is "
                    + humanStatus(trip.view().status()) + ". A card can only be requested for an open trip.", last, null);
        }
        LocalDate end = trip.view().endDate();
        if (end != null && end.isBefore(LocalDate.now(clock))) {
            return new CorporateCardTripRequestStatus(trip.view(), false, "This trip ended on " + DAY.format(end)
                    + ". A company card is requested before the trip.", last, null);
        }

        CorporateCardAssignment held = currentActiveCards(trip.ownerId()).stream()
                .filter(a -> usableOn(a, trip))
                .findFirst()
                .orElse(null);
        if (held != null) {
            String card = held.getCard().displayLabel();
            return new CorporateCardTripRequestStatus(trip.view(), false, "You already hold " + card
                    + ", which can be used on this trip. Choose it under How did you pay? → Company card.", last, card);
        }

        if (last != null && last.plus(REMINDER_AFTER).isAfter(LocalDateTime.now(clock))) {
            return new CorporateCardTripRequestStatus(trip.view(), false, waitMessage(last), last, null);
        }
        return new CorporateCardTripRequestStatus(trip.view(), true, null, last, null);
    }

    private List<CorporateCardAssignment> currentActiveCards(String employeeId) {
        return assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(employeeId).stream()
                .filter(CorporateCardAssignment::isCurrent)
                .filter(a -> a.getCard() != null && a.getCard().getStatus() == CorporateCardStatus.ACTIVE)
                .toList();
    }

    /** True when a card held under {@code a} can be charged on this trip (same rule as expense lines). */
    private static boolean usableOn(CorporateCardAssignment a, Trip trip) {
        if (!a.hasTrip()) {
            return true;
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
                .map(this::toPlanned)
                .filter(Objects::nonNull)
                .filter(r -> employeeId.equals(r.employeeId()))
                .toList();
    }

    /** Reads an upcoming-trip audit row; null when it cannot be read. */
    private CorporateCardPlannedTripResponse toPlanned(AuditLog row) {
        PlannedDetails d;
        try {
            d = JSON.readValue(row.getNewValue(), PlannedDetails.class);
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            log.warn("Unreadable card request {}", row.getEntityId());
            return null;
        }
        return new CorporateCardPlannedTripResponse(row.getEntityId(), d.employeeId(), employeeName(d.employeeId()),
                d.startDate(), d.endDate(), d.purpose(), row.getReason(), row.getPerformedAt(),
                assignedSince(d, row.getPerformedAt()));
    }

    /**
     * The card assigned to the employee after the request, without a trip link, for a period that overlaps the trip;
     * null if none. A card linked to another trip does not count: it cannot be charged on this one.
     */
    private String assignedSince(PlannedDetails d, LocalDateTime requestedAt) {
        return assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(d.employeeId()).stream()
                .filter(a -> a.getAssignedAt() == null || requestedAt == null || !a.getAssignedAt().isBefore(requestedAt))
                .filter(a -> !a.hasTrip())
                .filter(a -> overlaps(a, d.startDate(), d.endDate()))
                .map(a -> a.getCard().displayLabel())
                .findFirst()
                .orElse(null);
    }

    private static String toJson(PlannedDetails details) {
        try {
            return JSON.writeValueAsString(details);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not record the card request", ex);
        }
    }

    private static String waitMessage(LocalDateTime requestedAt) {
        return "You asked Finance for a card on " + WHEN.format(requestedAt) + ". You can send a reminder after "
                + WHEN.format(requestedAt.plus(REMINDER_AFTER)) + ".";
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
}
