package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.dto.request.CorporateCardPlannedTripRequest;
import com.expense_management_service.dto.request.CorporateCardTripRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.CorporateCardRequestStage;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.NotificationDraft;
import com.expense_management_service.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CorporateCardTripRequestServiceImplTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 3, 10, 0);
    private static final String EMP = "5100014";

    @Mock private ExpenseReportRepository expenseReportRepository;
    @Mock private CashAdvanceRepository cashAdvanceRepository;
    @Mock private CorporateCardAssignmentRepository assignmentRepository;
    @Mock private EmployeeCacheRepository employeeCacheRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private CurrentUserService currentUserService;
    @Mock private NotificationService notificationService;
    @Mock private com.expense_management_service.repository.CurrencyRepository currencyRepository;

    private CorporateCardTripRequestServiceImpl service;
    private ExpenseReport report;

    @BeforeEach
    void setUp() {
        service = new CorporateCardTripRequestServiceImpl(expenseReportRepository, cashAdvanceRepository, assignmentRepository,
                employeeCacheRepository, auditLogRepository, currentUserService, notificationService, currencyRepository);
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(NOW.atZone(IST).toInstant(), IST));
        com.expense_management_service.entity.Currency inr = new com.expense_management_service.entity.Currency();
        inr.setCurrencyCode("INR");
        when(currencyRepository.findByCurrencyCodeIgnoreCase("INR")).thenReturn(Optional.of(inr));
        // A saved card advance gets its id, as the database would give it.
        when(cashAdvanceRepository.save(any(com.expense_management_service.entity.CashAdvance.class))).thenAnswer(inv -> {
            com.expense_management_service.entity.CashAdvance a = inv.getArgument(0);
            if (a.getAdvanceId() == null) a.setAdvanceId(UUID.randomUUID());
            return a;
        });

        report = new ExpenseReport();
        report.setReportId(UUID.randomUUID());
        report.setReportNumber("ER-101");
        report.setTitle("Client visit Pune");
        report.setEmployeeId(EMP);
        report.setReportStatus(ReportStatus.DRAFT);
        report.setTripStartDate(LocalDate.of(2026, 12, 5));
        report.setTripEndDate(LocalDate.of(2026, 12, 9));

        when(currentUserService.getEmployeeId()).thenReturn(EMP);
        when(currentUserService.getActorId()).thenReturn(EMP);
        when(expenseReportRepository.findById(report.getReportId())).thenReturn(Optional.of(report));
        when(employeeCacheRepository.findByEmployeeId(EMP)).thenReturn(Optional.of(
                EmployeeCache.builder().employeeId(EMP).firstName("Ravi").lastName("Kumar").employmentStatus("Active").build()));
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of());
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), any())).thenReturn(List.of());
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(Page.empty());
    }

    private CorporateCardPlannedTripRequest planned(LocalDate start, LocalDate end) {
        return new CorporateCardPlannedTripRequest(start, end, " Client visit, Pune ", "Hotel needs a card");
    }

    // ---------------------------------------------------------------- upcoming trip (no report / advance yet)

    @Test
    void planned_isOneCardAdvance_withItsCardRequest() throws Exception {
        // Read back what was saved, as the database would.
        var stored = new java.util.concurrent.atomic.AtomicReference<com.expense_management_service.entity.CashAdvance>();
        when(cashAdvanceRepository.save(any(com.expense_management_service.entity.CashAdvance.class))).thenAnswer(inv -> {
            com.expense_management_service.entity.CashAdvance a = inv.getArgument(0);
            if (a.getAdvanceId() == null) a.setAdvanceId(UUID.randomUUID());
            stored.set(a);
            return a;
        });
        when(cashAdvanceRepository.findById(any())).thenAnswer(inv ->
                stored.get() != null && stored.get().getAdvanceId().equals(inv.getArgument(0))
                        ? Optional.of(stored.get()) : Optional.empty());

        var result = service.requestPlanned(planned(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12)));

        // One record: a cash advance of type Corporate Card, with no cash on it.
        ArgumentCaptor<com.expense_management_service.entity.CashAdvance> saved =
                ArgumentCaptor.forClass(com.expense_management_service.entity.CashAdvance.class);
        verify(cashAdvanceRepository).save(saved.capture());
        var advance = saved.getValue();
        assertThat(advance.getRequestType()).isEqualTo(CorporateCardServiceImpl.CARD_ADVANCE_TYPE);
        assertThat(advance.getStatus()).isEqualTo(CorporateCardServiceImpl.CARD_REQUESTED);
        assertThat(advance.getOutstandingBalance()).isEqualByComparingTo("0");
        assertThat(advance.getDisbursedAt()).isNull();
        assertThat(advance.getEmployeeId()).isEqualTo(EMP);
        assertThat(advance.getTitle()).isEqualTo("Client visit, Pune");
        assertThat(advance.getExpectedTripStartDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(advance.getExpectedTripEndDate()).isEqualTo(LocalDate.of(2026, 12, 12));

        // The card request is made on that advance, so Finance issues the card linked to it.
        assertThat(result.requestId()).isEqualTo(advance.getAdvanceId());
        assertThat(result.tripType()).isEqualTo(com.expense_management_service.dto.response.CorporateCardTripResponse.CASH_ADVANCE);
        assertThat(result.purpose()).contains("Client visit, Pune");
        assertThat(result.assignedCard()).isNull();
        // Advance created, the request row, then (no reporting manager on record) the automatic approval.
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository, times(3)).save(audit.capture());
        AuditLog requestRow = audit.getAllValues().get(1);
        assertThat(requestRow.getAction()).isEqualTo(CorporateCardTripRequestServiceImpl.ACTION);
        assertThat(requestRow.getEntityId()).isEqualTo(advance.getAdvanceId());
        assertThat(audit.getAllValues().get(2).getAction()).isEqualTo(CorporateCardTripRequestServiceImpl.ACTION_MANAGER_APPROVED);
        assertThat(result.stage()).isEqualTo(CorporateCardRequestStage.PENDING_FINANCE);

        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_FINANCE), draft.capture());
        assertThat(draft.getValue().link()).contains("tripType=CASH_ADVANCE", "tripId=" + advance.getAdvanceId());
    }

    @Test
    void planned_refusedOnceTripHasEnded() {
        assertThatThrownBy(() -> service.requestPlanned(planned(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 25))))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("already ended");
        verify(notificationService, never()).notifyRole(any(), any());
    }

    @Test
    void planned_refusedWhenEndBeforeStart() {
        assertThatThrownBy(() -> service.requestPlanned(planned(LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 10))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void planned_allowedEvenWhenAlreadyHoldingCardWithoutTrip() {
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(null, null)));
        var result = service.requestPlanned(planned(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12)));
        assertThat(result.requestId()).isNotNull();
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_FINANCE), any());
    }

    @Test
    void planned_sameDatesStillOpenRefused() {
        var earlier = com.expense_management_service.entity.CashAdvance.builder()
                .advanceId(UUID.randomUUID()).advanceNumber("ADV-2026-2027-AAAA0001").employeeId(EMP)
                .requestType(CorporateCardServiceImpl.CARD_ADVANCE_TYPE).status(CorporateCardServiceImpl.CARD_REQUESTED)
                .expectedTripStartDate(LocalDate.of(2026, 12, 10)).expectedTripEndDate(LocalDate.of(2026, 12, 12)).build();
        when(cashAdvanceRepository.findByEmployeeId(EMP)).thenReturn(List.of(earlier));
        assertThatThrownBy(() -> service.requestPlanned(planned(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12))))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("already asked", "ADV-2026-2027-AAAA0001");
    }

    @Test
    void planned_sameDatesAllowedAgainAfterRejection() {
        var rejected = com.expense_management_service.entity.CashAdvance.builder()
                .advanceId(UUID.randomUUID()).employeeId(EMP)
                .requestType(CorporateCardServiceImpl.CARD_ADVANCE_TYPE).status("REJECTED")
                .expectedTripStartDate(LocalDate.of(2026, 12, 10)).expectedTripEndDate(LocalDate.of(2026, 12, 12)).build();
        when(cashAdvanceRepository.findByEmployeeId(EMP)).thenReturn(List.of(rejected));
        assertThat(service.requestPlanned(planned(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12))).requestId())
                .isNotEqualTo(rejected.getAdvanceId());
    }

    @Test
    void plannedRequest_showsCardAssignedAfterIt() {
        UUID id = UUID.randomUUID();
        AuditLog row = AuditLog.builder().entityId(id).action(CorporateCardTripRequestServiceImpl.ACTION_PLANNED)
                .newValue("{\"employeeId\":\"" + EMP + "\",\"startDate\":\"2026-12-10\",\"endDate\":\"2026-12-12\",\"purpose\":\"Pune\"}")
                .reason("note").performedAt(NOW.minusHours(5)).build();
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(CorporateCardTripRequestServiceImpl.ENTITY, id))
                .thenReturn(List.of(row));
        CorporateCardAssignment assigned = held(null, null);
        assigned.setAssignedFrom(LocalDate.of(2026, 12, 10));
        assigned.setAssignedAt(NOW.minusHours(1));
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(assigned));

        var result = service.plannedRequest(id);
        assertThat(result.employeeName()).isEqualTo("Ravi Kumar");
        assertThat(result.note()).isEqualTo("note");
        assertThat(result.assignedCard()).contains("4321");
    }

    /** The reporting manager's approval of {@code request}, a minute after it. */
    private static AuditLog approved(AuditLog request) {
        return AuditLog.builder().entityId(request.getEntityId()).action(CorporateCardTripRequestServiceImpl.ACTION_MANAGER_APPROVED)
                .performedAt(request.getPerformedAt().plusMinutes(1)).build();
    }

    private static AuditLog plannedRow(String start, String end, LocalDateTime at) {
        return AuditLog.builder().entityId(UUID.randomUUID()).action(CorporateCardTripRequestServiceImpl.ACTION_PLANNED)
                .newValue("{\"employeeId\":\"" + EMP + "\",\"startDate\":\"" + start + "\",\"endDate\":\"" + end + "\",\"purpose\":\"Pune\"}")
                .performedAt(at).build();
    }

    @Test
    void pending_listsWaitingRequests_skipsEndedAndServed() {
        AuditLog waiting = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(2));
        AuditLog ended = plannedRow("2026-11-20", "2026-11-22", NOW.minusDays(20));
        AuditLog advanceRequest = AuditLog.builder().entityId(UUID.randomUUID()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .reason("for hotel").performedAt(NOW.minusHours(1)).build();
        CashAdvance advance = new CashAdvance();
        advance.setAdvanceId(advanceRequest.getEntityId());
        advance.setAdvanceNumber("CA-12");
        advance.setEmployeeId(EMP);
        advance.setStatus("APPROVED");
        advance.setExpectedTripEndDate(LocalDate.of(2026, 12, 20));
        when(cashAdvanceRepository.findById(advance.getAdvanceId())).thenReturn(Optional.of(advance));
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(approved(advanceRequest), advanceRequest, approved(waiting), waiting, ended)));

        var pending = service.pendingRequests();
        assertThat(pending).extracting(r -> r.kind()).containsExactly("UPCOMING_TRIP", "CASH_ADVANCE");
        assertThat(pending.get(1).title()).startsWith("CA-12");
        assertThat(pending.get(1).note()).isEqualTo("for hotel");

        // Finance assigns a card for the advance after the request: it drops off the list.
        CorporateCardAssignment linked = held(null, advance.getAdvanceId());
        linked.setAssignedAt(NOW);
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(linked));
        assertThat(service.pendingRequests()).extracting(r -> r.kind()).containsExactly("UPCOMING_TRIP");
    }

    @Test
    void requestableAdvances_onlyOwnOpenNotEnded() {
        CashAdvance open = new CashAdvance();
        open.setAdvanceId(UUID.randomUUID());
        open.setAdvanceNumber("CA-12");
        open.setEmployeeId(EMP);
        open.setStatus("APPROVED");
        open.setExpectedTripEndDate(LocalDate.of(2026, 12, 20));
        CashAdvance ended = new CashAdvance();
        ended.setAdvanceId(UUID.randomUUID());
        ended.setStatus("DISBURSED");
        ended.setExpectedTripEndDate(LocalDate.of(2026, 11, 30));
        CashAdvance settled = new CashAdvance();
        settled.setAdvanceId(UUID.randomUUID());
        settled.setStatus("SETTLED");
        settled.setExpectedTripEndDate(LocalDate.of(2026, 12, 20));
        when(cashAdvanceRepository.findByEmployeeId(EMP)).thenReturn(List.of(open, ended, settled));

        assertThat(service.myRequestableAdvances()).extracting(t -> t.reference()).containsExactly("CA-12");
    }

    @Test
    void myRequests_includeCashAdvanceRequests() {
        CashAdvance advance = new CashAdvance();
        advance.setAdvanceId(UUID.randomUUID());
        advance.setAdvanceNumber("CA-12");
        advance.setEmployeeId(EMP);
        advance.setStatus("APPROVED");
        when(cashAdvanceRepository.findById(advance.getAdvanceId())).thenReturn(Optional.of(advance));
        AuditLog row = AuditLog.builder().entityId(advance.getAdvanceId()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .performedAt(NOW.minusHours(1)).build();
        when(auditLogRepository.search(any(), any(), eq(CorporateCardTripRequestServiceImpl.ACTION), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(row)));

        var mine = service.myPlannedRequests();
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).purpose()).startsWith("CA-12");
        assertThat(mine.get(0).assignedCard()).isNull();
    }

    @Test
    void tripRequest_refusedAfterTripEnded() {
        report.setTripEndDate(LocalDate.of(2026, 12, 1));
        var status = service.status("EXPENSE_REPORT", report.getReportId());
        assertThat(status.canRequest()).isFalse();
        assertThat(status.reason()).contains("ended on 01 Dec 2026");
    }

    private CorporateCardTripRequest req() {
        return new CorporateCardTripRequest("EXPENSE_REPORT", report.getReportId(), " hotel is prepaid ");
    }

    private CorporateCardAssignment held(UUID tripReportId, UUID tripAdvanceId) {
        CorporateCard card = CorporateCard.builder().cardId(UUID.randomUUID()).nickname("Travel Pool 1").lastFour("4321")
                .network("VISA").issuingBank("HDFC Bank").cardType(CorporateCardType.SHARED_POOL)
                .status(CorporateCardStatus.ACTIVE).build();
        return CorporateCardAssignment.builder().assignmentId(UUID.randomUUID()).card(card).employeeId(EMP)
                .assignedFrom(LocalDate.of(2026, 12, 1)).tripReportId(tripReportId).tripCashAdvanceId(tripAdvanceId).build();
    }

    @Test
    void request_withoutManager_auditsAndNotifiesFinanceAndAdmin() {
        var result = service.request(req());

        assertThat(result.canRequest()).isFalse();
        assertThat(result.lastRequestedAt()).isEqualTo(NOW);
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository, times(2)).save(audit.capture());
        AuditLog requestRow = audit.getAllValues().get(0);
        assertThat(requestRow.getEntityId()).isEqualTo(report.getReportId());
        assertThat(requestRow.getAction()).isEqualTo(CorporateCardTripRequestServiceImpl.ACTION);
        assertThat(requestRow.getReason()).isEqualTo("hotel is prepaid");

        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_FINANCE), draft.capture());
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_ADMIN), any());
        assertThat(draft.getValue().message()).contains("Ravi Kumar", "ER-101", "hotel is prepaid");
        assertThat(draft.getValue().link()).contains("cardRequestFor=" + EMP, "tripType=EXPENSE_REPORT",
                "tripId=" + report.getReportId());
    }

    @Test
    void request_refusedForSomeoneElsesTrip() {
        report.setEmployeeId("9999999");
        assertThatThrownBy(() -> service.request(req())).isInstanceOf(AccessDeniedException.class);
        verify(notificationService, never()).notifyRole(any(), any());
    }

    @Test
    void request_refusedForClosedTrip() {
        report.setReportStatus(ReportStatus.REIMBURSED);
        assertThatThrownBy(() -> service.request(req()))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("open trip");
    }

    @Test
    void request_refusedWhenAlreadyHoldingCardForThisTrip() {
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(report.getReportId(), null)));
        var status = service.status("EXPENSE_REPORT", report.getReportId());
        assertThat(status.canRequest()).isFalse();
        assertThat(status.heldCardLabel()).contains("4321");
        assertThatThrownBy(() -> service.request(req())).isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void request_allowedWhenHeldCardIsForAnotherTrip() {
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(UUID.randomUUID(), null)));
        assertThat(service.status("EXPENSE_REPORT", report.getReportId()).canRequest()).isTrue();
    }

    @Test
    void request_allowedWhenUnlinkedCardIsDueBackBeforeThisTripEnds() {
        // Finance gave the card for an earlier trip (no trip link), due back 3 Dec; this trip runs 5-9 Dec.
        CorporateCardAssignment earlierTrip = held(null, null);
        earlierTrip.setExpectedReturnDate(LocalDate.of(2026, 12, 3));
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(earlierTrip));

        var status = service.status("EXPENSE_REPORT", report.getReportId());
        assertThat(status.canRequest()).isTrue();
        assertThat(status.heldCardLabel()).isNull();
    }

    @Test
    void request_allowedWhenUnlinkedCardIsKeptThroughThisTrip_andNamesIt() {
        CorporateCardAssignment general = held(null, null);
        general.setExpectedReturnDate(LocalDate.of(2026, 12, 9));
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(general));

        var status = service.status("EXPENSE_REPORT", report.getReportId());
        assertThat(status.canRequest()).isTrue();
        assertThat(status.heldCardLabel()).isNull();
        assertThat(status.otherCardLabel()).contains("4321");

        var sent = service.request(req());
        assertThat(sent.otherCardLabel()).contains("4321");
    }

    @Test
    void planned_allowedWhenUnlinkedCardIsDueBackBeforeTheNewTrip() {
        CorporateCardAssignment earlierTrip = held(null, null);
        earlierTrip.setExpectedReturnDate(LocalDate.of(2026, 12, 8));
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(earlierTrip));

        var result = service.requestPlanned(planned(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12)));
        assertThat(result.assignedCard()).isNull();
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_FINANCE), any());
    }

    @Test
    void pending_staysWaitingWhenCardAssignedAfterIsForAnEarlierTrip() {
        AuditLog advanceRequest = AuditLog.builder().entityId(UUID.randomUUID()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .performedAt(NOW.minusHours(1)).build();
        CashAdvance advance = new CashAdvance();
        advance.setAdvanceId(advanceRequest.getEntityId());
        advance.setAdvanceNumber("CA-12");
        advance.setEmployeeId(EMP);
        advance.setStatus("APPROVED");
        advance.setExpectedTripStartDate(LocalDate.of(2026, 12, 15));
        advance.setExpectedTripEndDate(LocalDate.of(2026, 12, 20));
        when(cashAdvanceRepository.findById(advance.getAdvanceId())).thenReturn(Optional.of(advance));
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(approved(advanceRequest), advanceRequest)));
        CorporateCardAssignment otherTrip = held(null, null);
        otherTrip.setAssignedAt(NOW);
        otherTrip.setExpectedReturnDate(LocalDate.of(2026, 12, 9));
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(otherTrip));

        assertThat(service.pendingRequests()).extracting(r -> r.kind()).containsExactly("CASH_ADVANCE");
    }

    @Test
    void heldCardForTheReportsCashAdvanceCounts() {
        CashAdvance advance = new CashAdvance();
        advance.setAdvanceId(UUID.randomUUID());
        report.setCashAdvance(advance);
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(null, advance.getAdvanceId())));
        assertThat(service.status("EXPENSE_REPORT", report.getReportId()).canRequest()).isFalse();
    }

    @Test
    void secondRequestWithin24HoursIsRefused_laterIsAReminder() {
        AuditLog earlier = AuditLog.builder().action(CorporateCardTripRequestServiceImpl.ACTION).performedAt(NOW.minusHours(3)).build();
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(report.getReportId())))
                .thenReturn(List.of(earlier));
        assertThatThrownBy(() -> service.request(req()))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("reminder");

        earlier.setPerformedAt(NOW.minusHours(25));
        service.request(req());
        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_FINANCE), draft.capture());
        assertThat(draft.getValue().title()).startsWith("Reminder");
    }

    // ---------------------------------------------------------------- reporting manager first, then Finance

    private static final String MGR = "5100001";

    /** Ravi reports to Meena (MGR); the caller is Ravi unless switched with {@link #actAs}. */
    private void withManager() {
        when(employeeCacheRepository.findByEmployeeId(EMP)).thenReturn(Optional.of(EmployeeCache.builder().employeeId(EMP)
                .firstName("Ravi").lastName("Kumar").employmentStatus("Active").managerEmployeeId(MGR).build()));
        when(employeeCacheRepository.findByEmployeeId(MGR)).thenReturn(Optional.of(EmployeeCache.builder().employeeId(MGR)
                .firstName("Meena").lastName("Rao").employmentStatus("Active").build()));
    }

    private void actAs(String employeeId) {
        when(currentUserService.getEmployeeId()).thenReturn(employeeId);
        when(currentUserService.getActorId()).thenReturn(employeeId);
    }

    @Test
    void request_withManager_goesToManagerNotFinance() {
        withManager();
        var result = service.request(req());

        assertThat(result.stage()).isEqualTo(CorporateCardRequestStage.PENDING_MANAGER);
        assertThat(result.reason()).contains("reporting manager");
        verify(auditLogRepository, times(1)).save(any());
        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyEmployee(eq(MGR), draft.capture());
        assertThat(draft.getValue().message()).contains("Ravi Kumar", "ER-101", "hotel is prepaid");
        assertThat(draft.getValue().link()).isEqualTo(CorporateCardTripRequestServiceImpl.MANAGER_LINK);
        verify(notificationService, never()).notifyRole(any(), any());
    }

    @Test
    void planned_withManager_goesToManagerNotFinance() {
        withManager();
        var result = service.requestPlanned(planned(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12)));

        assertThat(result.stage()).isEqualTo(CorporateCardRequestStage.PENDING_MANAGER);
        verify(notificationService).notifyEmployee(eq(MGR), any());
        verify(notificationService, never()).notifyRole(any(), any());
    }

    @Test
    void cardAdvanceRequest_reachesManager_evenWhenAnotherUnlinkedCardCoversItsDates() {
        withManager();
        // The card request (a card-type advance, 18-19 Dec) ...
        var advance = com.expense_management_service.entity.CashAdvance.builder()
                .advanceId(UUID.randomUUID()).advanceNumber("ADV-2026-2027-51C9F596").employeeId(EMP).title("card req check")
                .requestType(CorporateCardServiceImpl.CARD_ADVANCE_TYPE).status(CorporateCardServiceImpl.CARD_REQUESTED)
                .expectedTripStartDate(LocalDate.of(2026, 12, 18)).expectedTripEndDate(LocalDate.of(2026, 12, 19)).build();
        when(cashAdvanceRepository.findById(advance.getAdvanceId())).thenReturn(Optional.of(advance));
        AuditLog row = AuditLog.builder().entityId(advance.getAdvanceId()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .newValue("Ravi Kumar (" + EMP + ") asked for a company card").performedAt(NOW.minusHours(1)).build();
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(row)));
        // ... while the employee holds a card issued later for another request, unlinked, covering 18-21 Dec.
        CorporateCardAssignment other = held(null, null);
        other.setAssignedFrom(LocalDate.of(2026, 12, 18));
        other.setExpectedReturnDate(LocalDate.of(2026, 12, 21));
        other.setAssignedAt(NOW);
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(other));

        actAs(MGR);
        assertThat(service.managerPendingRequests()).extracting(r -> r.requestId()).containsExactly(advance.getAdvanceId());

        // Served only by the card Finance issues on it (linked to the advance).
        other.setTripCashAdvanceId(advance.getAdvanceId());
        assertThat(service.managerPendingRequests()).isEmpty();
    }

    @Test
    void pending_financeSeesOnlyManagerApproved_managerSeesOnlyUndecided() {
        withManager();
        AuditLog undecided = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(3));
        AuditLog approvedOne = plannedRow("2026-12-14", "2026-12-15", NOW.minusHours(2));
        AuditLog rejectedOne = plannedRow("2026-12-16", "2026-12-17", NOW.minusHours(1));
        AuditLog rejection = AuditLog.builder().entityId(rejectedOne.getEntityId())
                .action(CorporateCardTripRequestServiceImpl.ACTION_MANAGER_REJECTED).reason("No travel planned")
                .performedAt(NOW.minusMinutes(30)).build();
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(rejection, rejectedOne, approved(approvedOne), approvedOne, undecided)));

        assertThat(service.pendingRequests()).extracting(r -> r.requestId()).containsExactly(approvedOne.getEntityId());

        actAs(MGR);
        assertThat(service.managerPendingRequests()).extracting(r -> r.requestId()).containsExactly(undecided.getEntityId());

        actAs("5100099"); // not Ravi's manager
        assertThat(service.managerPendingRequests()).isEmpty();
    }

    @Test
    void decide_approve_sendsToFinanceAndTellsEmployee() {
        withManager();
        AuditLog request = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(3));
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(request.getEntityId())))
                .thenReturn(List.of(request));
        actAs(MGR);

        service.decide(request.getEntityId(), true, null);

        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo(CorporateCardTripRequestServiceImpl.ACTION_MANAGER_APPROVED);
        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_FINANCE), draft.capture());
        verify(notificationService).notifyRole(eq("FINANCE"), any());
        assertThat(draft.getValue().link()).endsWith("cardRequestId=" + request.getEntityId());
        assertThat(draft.getValue().message()).contains("Approved by Meena Rao");
        verify(notificationService).notifyEmployee(eq(EMP), any());
    }

    @Test
    void decide_reject_needsReason_andDoesNotReachFinance() {
        withManager();
        AuditLog request = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(3));
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(request.getEntityId())))
                .thenReturn(List.of(request));
        actAs(MGR);

        assertThatThrownBy(() -> service.decide(request.getEntityId(), false, "  "))
                .isInstanceOf(IllegalArgumentException.class);
        service.decide(request.getEntityId(), false, "Trip not confirmed");

        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyEmployee(eq(EMP), draft.capture());
        assertThat(draft.getValue().message()).contains("Trip not confirmed");
        verify(notificationService, never()).notifyRole(any(), any());
    }

    @Test
    void decide_refusedForSomeoneWhoIsNotTheManager_andWhenAlreadyDecided() {
        withManager();
        AuditLog request = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(3));
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(request.getEntityId())))
                .thenReturn(List.of(request));
        actAs("5100099");
        assertThatThrownBy(() -> service.decide(request.getEntityId(), true, null)).isInstanceOf(AccessDeniedException.class);

        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(request.getEntityId())))
                .thenReturn(List.of(approved(request), request));
        actAs(MGR);
        assertThatThrownBy(() -> service.decide(request.getEntityId(), true, null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("already approved");
    }

    @Test
    void rejectedTripRequest_canBeSentAgainAtOnce_toTheManager() {
        withManager();
        AuditLog earlier = AuditLog.builder().entityId(report.getReportId()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .performedAt(NOW.minusHours(3)).build();
        AuditLog rejection = AuditLog.builder().entityId(report.getReportId())
                .action(CorporateCardTripRequestServiceImpl.ACTION_MANAGER_REJECTED).reason("Use the pool car")
                .performedAt(NOW.minusHours(2)).build();
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(report.getReportId())))
                .thenReturn(List.of(rejection, earlier));

        var status = service.status("EXPENSE_REPORT", report.getReportId());
        assertThat(status.canRequest()).isTrue();
        assertThat(status.stage()).isEqualTo(CorporateCardRequestStage.MANAGER_REJECTED);
        assertThat(status.stageNote()).isEqualTo("Use the pool car");

        var result = service.request(req());
        assertThat(result.stage()).isEqualTo(CorporateCardRequestStage.PENDING_MANAGER);
        verify(notificationService).notifyEmployee(eq(MGR), any());
        verify(notificationService, never()).notifyRole(any(), any());
    }

    @Test
    void financeDecline_needsReason_tellsEmployee_andDropsOffFinanceList() {
        withManager();
        AuditLog request = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(3));
        AuditLog approval = approved(request);
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(request.getEntityId())))
                .thenReturn(List.of(approval, request));
        actAs("FIN01");

        assertThatThrownBy(() -> service.financeDecline(request.getEntityId(), " "))
                .isInstanceOf(IllegalArgumentException.class);
        service.financeDecline(request.getEntityId(), "No pooled card free those dates");

        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        AuditLog decline = audit.getValue();
        assertThat(decline.getAction()).isEqualTo(CorporateCardTripRequestServiceImpl.ACTION_FINANCE_DECLINED);
        assertThat(decline.getReason()).isEqualTo("No pooled card free those dates");
        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyEmployee(eq(EMP), draft.capture());
        assertThat(draft.getValue().message()).contains("No pooled card free those dates");

        // Once declined: off Finance's list, the stage says so, and Finance cannot decline it twice.
        decline.setEntityId(request.getEntityId());
        decline.setPerformedAt(NOW.minusMinutes(5));
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(decline, approval, request)));
        assertThat(service.pendingRequests()).isEmpty();
        assertThat(CorporateCardTripRequestServiceImpl.approvalOf(List.of(decline, approval, request)).stage())
                .isEqualTo(CorporateCardRequestStage.FINANCE_DECLINED);
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(request.getEntityId())))
                .thenReturn(List.of(decline, approval, request));
        assertThatThrownBy(() -> service.financeDecline(request.getEntityId(), "again"))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void financeDecline_refusedWhileStillWithTheManager() {
        withManager();
        AuditLog request = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(3));
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(request.getEntityId())))
                .thenReturn(List.of(request));
        assertThatThrownBy(() -> service.financeDecline(request.getEntityId(), "No card"))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("reporting manager");
    }

    @Test
    void askingAgainAfterFinanceDeclined_goesBackToTheManager() {
        AuditLog request = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(5));
        AuditLog approval = approved(request);
        AuditLog decline = AuditLog.builder().entityId(request.getEntityId())
                .action(CorporateCardTripRequestServiceImpl.ACTION_FINANCE_DECLINED).reason("No card")
                .performedAt(NOW.minusHours(4)).build();
        AuditLog again = AuditLog.builder().entityId(request.getEntityId())
                .action(CorporateCardTripRequestServiceImpl.ACTION_PLANNED).performedAt(NOW.minusHours(1)).build();
        assertThat(CorporateCardTripRequestServiceImpl.approvalOf(List.of(again, decline, approval, request)).stage())
                .isEqualTo(CorporateCardRequestStage.PENDING_MANAGER);
    }

    @Test
    void awaitingManager_listsOnlyUndecidedRequests() {
        withManager();
        AuditLog undecided = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(3));
        AuditLog approvedOne = plannedRow("2026-12-14", "2026-12-15", NOW.minusHours(2));
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(approved(approvedOne), approvedOne, undecided)));
        assertThat(service.awaitingManagerRequests()).extracting(r -> r.requestId()).containsExactly(undecided.getEntityId());
    }

    @Test
    void reminderAfterManagerApproved_goesToFinance() {
        withManager();
        AuditLog earlier = AuditLog.builder().entityId(report.getReportId()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .performedAt(NOW.minusHours(30)).build();
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(report.getReportId())))
                .thenReturn(List.of(approved(earlier), earlier));

        service.request(req());
        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyRole(eq(NotificationService.ROLE_FINANCE), draft.capture());
        assertThat(draft.getValue().title()).startsWith("Reminder");
        verify(notificationService, never()).notifyEmployee(eq(MGR), any());
    }

    // ---------------------------------------------------------------- amount needed on the card

    @Test
    void request_withAmount_recordsItAndTellsTheManager() {
        withManager();
        service.request(new CorporateCardTripRequest("EXPENSE_REPORT", report.getReportId(), null, new java.math.BigDecimal("40000")));

        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        AuditLog row = audit.getValue();
        assertThat(row.getNewValue()).contains("Amount needed on card: INR 40000");
        assertThat(CorporateCardTripRequestServiceImpl.amountOf(row)).isEqualByComparingTo("40000");

        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyEmployee(eq(MGR), draft.capture());
        assertThat(draft.getValue().message()).contains("INR 40,000.00 needed on the card");
    }

    @Test
    void reminderWithoutAmount_keepsTheEarlierAmount() {
        AuditLog earlier = AuditLog.builder().action(CorporateCardTripRequestServiceImpl.ACTION).performedAt(NOW.minusHours(25))
                .newValue("Ravi Kumar (5100014) asked for a company card for trip ER-101. Amount needed on card: INR 25000.50")
                .build();
        when(auditLogRepository.findTop200ByEntityNameAndEntityIdOrderByPerformedAtDesc(any(), eq(report.getReportId())))
                .thenReturn(List.of(earlier));

        service.request(new CorporateCardTripRequest("EXPENSE_REPORT", report.getReportId(), null));

        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository, times(2)).save(audit.capture());
        assertThat(CorporateCardTripRequestServiceImpl.amountOf(audit.getAllValues().get(0))).isEqualByComparingTo("25000.50");
    }

    @Test
    void amountOf_isNullForOlderRowsWithoutAnAmount() {
        AuditLog old = AuditLog.builder().action(CorporateCardTripRequestServiceImpl.ACTION)
                .newValue("Ravi Kumar (5100014) asked for a company card for trip ER-101").build();
        assertThat(CorporateCardTripRequestServiceImpl.amountOf(old)).isNull();
        AuditLog oldPlanned = AuditLog.builder().action(CorporateCardTripRequestServiceImpl.ACTION_PLANNED)
                .newValue("{\"employeeId\":\"5100014\",\"startDate\":\"2026-12-10\",\"endDate\":\"2026-12-12\",\"purpose\":\"Pune\"}")
                .build();
        assertThat(CorporateCardTripRequestServiceImpl.amountOf(oldPlanned)).isNull();
    }

    @Test
    void planned_withAmount_isReadBackForFinance() {
        var result = service.requestPlanned(new CorporateCardPlannedTripRequest(LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 12), "Client visit, Pune", null, new java.math.BigDecimal("30000")));
        assertThat(result.amountNeeded()).isEqualByComparingTo("30000");

        // The card advance carries the amount, and the request row carries it for Finance's spending limit.
        ArgumentCaptor<com.expense_management_service.entity.CashAdvance> saved =
                ArgumentCaptor.forClass(com.expense_management_service.entity.CashAdvance.class);
        verify(cashAdvanceRepository).save(saved.capture());
        assertThat(saved.getValue().getAmount()).isEqualByComparingTo("30000");
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository, times(3)).save(audit.capture());
        assertThat(CorporateCardTripRequestServiceImpl.amountOf(audit.getAllValues().get(1))).isEqualByComparingTo("30000");
    }

    // ---------------------------------------------------------------- cost center for Finance's card shortlist

    private static CostCenter costCenter(String code, String status) {
        CostCenter cc = new CostCenter();
        cc.setCostCenterId(UUID.randomUUID());
        cc.setCostCenterCode(code);
        cc.setStatus(status);
        return cc;
    }

    @Test
    void pending_carriesTheCostCenterOfTheAdvanceOrReport() {
        CostCenter eng = costCenter("ENG", "ACTIVE");
        CostCenter hr = costCenter("HR", "ACTIVE");
        AuditLog advanceRequest = AuditLog.builder().entityId(UUID.randomUUID()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .performedAt(NOW.minusHours(2)).build();
        CashAdvance advance = new CashAdvance();
        advance.setAdvanceId(advanceRequest.getEntityId());
        advance.setAdvanceNumber("CA-12");
        advance.setEmployeeId(EMP);
        advance.setStatus("APPROVED");
        advance.setExpectedTripEndDate(LocalDate.of(2026, 12, 20));
        advance.setCostCenter(eng);
        when(cashAdvanceRepository.findById(advance.getAdvanceId())).thenReturn(Optional.of(advance));
        report.setCostCenter(hr);
        report.setTripEndDate(LocalDate.of(2026, 12, 20));
        AuditLog reportRequest = AuditLog.builder().entityId(report.getReportId()).action(CorporateCardTripRequestServiceImpl.ACTION)
                .performedAt(NOW.minusHours(1)).build();
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(approved(reportRequest), reportRequest, approved(advanceRequest), advanceRequest)));

        var pending = service.pendingRequests();
        assertThat(pending).extracting(r -> r.kind() + ":" + r.costCenterCode())
                .containsExactlyInAnyOrder("CASH_ADVANCE:ENG", "EXPENSE_REPORT:HR");
        assertThat(pending).filteredOn(r -> "CASH_ADVANCE".equals(r.kind())).first()
                .extracting(r -> r.costCenterId()).isEqualTo(eng.getCostCenterId());
        assertThat(service.financeRequestHistory()).extracting(r -> r.costCenterCode()).containsExactlyInAnyOrder("ENG", "HR");
    }

    @Test
    void pending_upcomingTripUsesTheRequestersHomeCostCenter_activeOnly() {
        CostCenterRepository costCenters = org.mockito.Mockito.mock(CostCenterRepository.class);
        ReflectionTestUtils.setField(service, "costCenterRepository", costCenters);
        UUID dept = UUID.randomUUID();
        when(employeeCacheRepository.findByEmployeeId(EMP)).thenReturn(Optional.of(EmployeeCache.builder().employeeId(EMP)
                .firstName("Ravi").lastName("Kumar").employmentStatus("Active").departmentUuid(dept.toString()).build()));
        when(costCenters.findByDepartmentUuidOrderByCostCenterCodeAsc(dept))
                .thenReturn(List.of(costCenter("AAA", "INACTIVE"), costCenter("ENG", "ACTIVE")));
        AuditLog waiting = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(2));
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(approved(waiting), waiting)));

        assertThat(service.pendingRequests()).extracting(r -> r.costCenterCode()).containsExactly("ENG");
    }

    @Test
    void pending_leavesTheCostCenterEmptyWhenItCannotBeWorkedOut() {
        AuditLog waiting = plannedRow("2026-12-10", "2026-12-12", NOW.minusHours(2)); // no repository, no department
        when(auditLogRepository.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(approved(waiting), waiting)));

        assertThat(service.pendingRequests()).singleElement()
                .satisfies(r -> assertThat(r.costCenterId()).isNull());
    }
}
