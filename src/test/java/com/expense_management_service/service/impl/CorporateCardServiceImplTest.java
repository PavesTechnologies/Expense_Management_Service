package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.dto.request.CorporateCardAssignRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.request.CorporateCardStatusRequest;
import com.expense_management_service.dto.request.CorporateCardUnassignRequest;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.enums.CardNetwork;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.enums.EmployeePaymentMethod;
import com.expense_management_service.mapper.CorporateCardMapper;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.security.CurrentUser;
import com.expense_management_service.security.CurrentUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CorporateCardServiceImplTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);
    private static final String EMP = "5100014";

    @Mock private CorporateCardRepository cardRepository;
    @Mock private CorporateCardAssignmentRepository assignmentRepository;
    @Mock private CurrencyRepository currencyRepository;
    @Mock private EmployeeCacheRepository employeeCacheRepository;
    @Mock private ExpenseLineItemRepository expenseLineItemRepository;
    @Mock private ExpenseReportRepository expenseReportRepository;
    @Mock private CashAdvanceRepository cashAdvanceRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private CurrentUserService currentUserService;
    @Mock private com.expense_management_service.service.NotificationService notificationService;

    private CorporateCardServiceImpl service;
    private CorporateCard card;

    @BeforeEach
    void setUp() {
        service = new CorporateCardServiceImpl(cardRepository, assignmentRepository, currencyRepository,
                employeeCacheRepository, expenseLineItemRepository, expenseReportRepository, cashAdvanceRepository, auditLogRepository,
                currentUserService, new CorporateCardMapper(), notificationService);
        ReflectionTestUtils.setField(service, "clock",
                Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant(), ZoneId.of("Asia/Kolkata")));

        card = CorporateCard.builder().cardId(UUID.randomUUID()).nickname("Travel Pool 1").lastFour("4321")
                .network(CardNetwork.VISA).issuingBank("HDFC Bank").cardType(CorporateCardType.SHARED_POOL)
                .status(CorporateCardStatus.ACTIVE).build();

        when(currentUserService.getCurrentUser()).thenReturn(new CurrentUser(UUID.randomUUID(), 1L, "9000001",
                "fin@example.com", "Finance User", List.of("FINANCE"), List.of()));
        when(currentUserService.getActorId()).thenReturn("9000001");
        when(cardRepository.findById(card.getCardId())).thenReturn(Optional.of(card));
        when(cardRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(assignmentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(employeeCacheRepository.findByEmployeeId(EMP)).thenReturn(Optional.of(
                EmployeeCache.builder().employeeId(EMP).firstName("Ravi").lastName("Kumar").employmentStatus("Active").build()));
    }

    private CorporateCardRequest request(String nickname) {
        return new CorporateCardRequest(nickname, "4321", CardNetwork.VISA, "HDFC Bank", CorporateCardType.SHARED_POOL,
                null, null, null);
    }

    private CorporateCardAssignment held(LocalDate from, LocalDate to) {
        return CorporateCardAssignment.builder().assignmentId(UUID.randomUUID()).card(card).employeeId(EMP)
                .assignedFrom(from).assignedTo(to).assignedBy("x").build();
    }

    // ---------------------------------------------------------------- master

    @Test
    void create_refusesDuplicateNickname() {
        when(cardRepository.findByNicknameIgnoreCase("Travel Pool 1")).thenReturn(Optional.of(card));
        assertThatThrownBy(() -> service.create(request("Travel Pool 1")))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    void create_refusesSamePhysicalCardTwice() {
        when(cardRepository.findByIssuingBankIgnoreCaseAndNetworkAndLastFourAndStatusNot("HDFC Bank", CardNetwork.VISA, "4321",
                CorporateCardStatus.CLOSED)).thenReturn(List.of(card));
        assertThatThrownBy(() -> service.create(request("Another name")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("ending 4321");
    }

    @Test
    void create_savesActiveCardAndAudits() {
        var response = service.create(request("New card"));
        assertThat(response.status()).isEqualTo("ACTIVE");
        assertThat(response.maskedNumber()).endsWith("4321");
        verify(auditLogRepository).save(any());
    }

    @Test
    void delete_refusesCardWithHistory() {
        when(assignmentRepository.existsByCard_CardId(card.getCardId())).thenReturn(true);
        assertThatThrownBy(() -> service.delete(card.getCardId()))
                .isInstanceOf(ResourceInUseException.class)
                .hasMessageContaining("Close the card");
        verify(cardRepository, never()).delete(any());
    }

    @Test
    void close_refusedWhileCardIsHeld() {
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId()))
                .thenReturn(Optional.of(held(TODAY.minusDays(3), null)));
        assertThatThrownBy(() -> service.changeStatus(card.getCardId(), new CorporateCardStatusRequest(CorporateCardStatus.CLOSED, "done")))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Unassign it before closing");
    }

    @Test
    void closedCard_cannotBeReopened() {
        card.setStatus(CorporateCardStatus.CLOSED);
        assertThatThrownBy(() -> service.changeStatus(card.getCardId(), new CorporateCardStatusRequest(CorporateCardStatus.ACTIVE, "oops")))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    // ---------------------------------------------------------------- assignment

    @Test
    void assign_refusedWhenCardAlreadyHeld() {
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId()))
                .thenReturn(Optional.of(held(TODAY.minusDays(3), null)));
        assertThatThrownBy(() -> service.assign(card.getCardId(), new CorporateCardAssignRequest(EMP, TODAY, null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("already held by Ravi Kumar");
    }

    @Test
    void assign_refusedForBlockedCard() {
        card.setStatus(CorporateCardStatus.BLOCKED);
        assertThatThrownBy(() -> service.assign(card.getCardId(), new CorporateCardAssignRequest(EMP, TODAY, null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Only an active card");
    }

    @Test
    void assign_refusedForInactiveEmployee() {
        when(employeeCacheRepository.findByEmployeeId("777")).thenReturn(Optional.of(
                EmployeeCache.builder().employeeId("777").firstName("Old").lastName("Timer").employmentStatus("Exited").build()));
        assertThatThrownBy(() -> service.assign(card.getCardId(), new CorporateCardAssignRequest("777", TODAY, null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("not an active employee");
    }

    @Test
    void assign_refusedWhenOverlappingPreviousHolder() {
        when(assignmentRepository.findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(card.getCardId()))
                .thenReturn(List.of(held(TODAY.minusDays(20), TODAY.minusDays(2))));
        assertThatThrownBy(() -> service.assign(card.getCardId(), new CorporateCardAssignRequest(EMP, TODAY.minusDays(5), null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("on or after");
    }

    @Test
    void assign_allowsHandoverOnReturnDay() {
        when(assignmentRepository.findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(card.getCardId()))
                .thenReturn(List.of(held(TODAY.minusDays(20), TODAY.minusDays(2))));
        var response = service.assign(card.getCardId(), new CorporateCardAssignRequest(EMP, TODAY.minusDays(2), "Trip to Pune"));
        assertThat(response.current()).isTrue();
        assertThat(response.employeeName()).isEqualTo("Ravi Kumar");
    }

    @Test
    void unassign_refusedBeforeLastRecordedExpense() {
        CorporateCardAssignment holder = held(TODAY.minusDays(10), null);
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId())).thenReturn(Optional.of(holder));
        when(expenseLineItemRepository.findLatestCardExpenseDate(card.getCardId(), EMP, holder.getAssignedFrom()))
                .thenReturn(TODAY.minusDays(1));
        assertThatThrownBy(() -> service.unassign(card.getCardId(), new CorporateCardUnassignRequest(TODAY.minusDays(3), null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("must be on or after");
    }

    @Test
    void unassign_refusesFutureReturnDate() {
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId()))
                .thenReturn(Optional.of(held(TODAY.minusDays(10), null)));
        assertThatThrownBy(() -> service.unassign(card.getCardId(), new CorporateCardUnassignRequest(TODAY.plusDays(1), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unassign_defaultsToTodayAndClosesThePeriod() {
        CorporateCardAssignment holder = held(TODAY.minusDays(10), null);
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId())).thenReturn(Optional.of(holder));
        var response = service.unassign(card.getCardId(), null);
        assertThat(response.assignedTo()).isEqualTo(TODAY);
        assertThat(response.current()).isFalse();
        assertThat(holder.getUnassignedBy()).isEqualTo("9000001");
    }

    // ---------------------------------------------------------------- expense lines

    @Test
    void line_nonCompanyCard_carriesNoCard() {
        assertThat(service.resolveCardForLine(EMP, EmployeePaymentMethod.CASH, card.getCardId(), TODAY, null)).isNull();
    }

    @Test
    void line_companyCard_autoPicksTheOnlyCardHeld() {
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(TODAY.minusDays(5), null)));
        assertThat(service.resolveCardForLine(EMP, EmployeePaymentMethod.COMPANY_CARD, null, TODAY, null)).isSameAs(card);
    }

    @Test
    void line_companyCard_refusedWhenNoCardHeldThatDay() {
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(TODAY.minusDays(5), null)));
        assertThatThrownBy(() -> service.resolveCardForLine(EMP, EmployeePaymentMethod.COMPANY_CARD, null, TODAY.minusDays(6), null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("No company card was assigned");
    }

    @Test
    void line_companyCard_refusedWhenSeveralCardsHeldAndNoneChosen() {
        CorporateCard other = CorporateCard.builder().cardId(UUID.randomUUID()).nickname("Mine").lastFour("1111")
                .network(CardNetwork.RUPAY).issuingBank("SBI").cardType(CorporateCardType.INDIVIDUAL).status(CorporateCardStatus.ACTIVE).build();
        CorporateCardAssignment second = held(TODAY.minusDays(30), null);
        second.setCard(other);
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(TODAY.minusDays(5), null), second));
        assertThatThrownBy(() -> service.resolveCardForLine(EMP, EmployeePaymentMethod.COMPANY_CARD, null, TODAY, null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Choose which card");
    }

    @Test
    void line_companyCard_refusedWhenCardNotHeldOnExpenseDate() {
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP))
                .thenReturn(List.of(held(TODAY.minusDays(20), TODAY.minusDays(10))));
        assertThatThrownBy(() -> service.resolveCardForLine(EMP, EmployeePaymentMethod.COMPANY_CARD, card.getCardId(), TODAY, null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("was not assigned to Ravi Kumar");
    }

    @Test
    void line_blockedCard_cannotBeNewlyChosenButExistingLineKeepsIt() {
        card.setStatus(CorporateCardStatus.BLOCKED);
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(held(TODAY.minusDays(5), null)));

        assertThatThrownBy(() -> service.resolveCardForLine(EMP, EmployeePaymentMethod.COMPANY_CARD, card.getCardId(), TODAY, null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("BLOCKED");
        assertThat(service.resolveCardForLine(EMP, EmployeePaymentMethod.COMPANY_CARD, card.getCardId(), TODAY, card.getCardId()))
                .isSameAs(card);
    }

    @Test
    void myCards_marksOnlyCardsHeldOnTheDateAsSelectable() {
        when(currentUserService.getCurrentUser()).thenReturn(new CurrentUser(UUID.randomUUID(), 1L, EMP,
                "ravi@example.com", "Ravi", List.of("GENERAL"), List.of()));
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP))
                .thenReturn(List.of(held(TODAY.minusDays(5), null)));

        assertThat(service.myCards(null, TODAY)).singleElement().satisfies(c -> assertThat(c.selectable()).isTrue());
        assertThat(service.myCards(null, TODAY.minusDays(6))).singleElement().satisfies(c -> assertThat(c.selectable()).isFalse());
        verify(expenseReportRepository, never()).findById(eq(UUID.randomUUID()));
    }

    @Test
    void auditRecordsWhoAssigned() {
        service.assign(card.getCardId(), new CorporateCardAssignRequest(EMP, TODAY, null));
        ArgumentCaptor<com.expense_management_service.entity.AuditLog> captor =
                ArgumentCaptor.forClass(com.expense_management_service.entity.AuditLog.class);
        verify(auditLogRepository).save(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo("CORPORATE_CARD_ASSIGNED");
        assertThat(captor.getValue().getPerformedBy()).isEqualTo("9000001");
    }

    // ---------------------------------------------------------------- trips

    private com.expense_management_service.entity.ExpenseReport report(String number, String owner) {
        var r = com.expense_management_service.entity.ExpenseReport.builder().reportId(UUID.randomUUID()).reportNumber(number)
                .employeeId(owner).title("Client visit Pune").reportStatus(com.expense_management_service.enums.ReportStatus.DRAFT)
                .tripStartDate(TODAY).tripEndDate(TODAY.plusDays(4)).build();
        when(expenseReportRepository.findById(r.getReportId())).thenReturn(Optional.of(r));
        when(expenseReportRepository.findAllById(any())).thenReturn(List.of(r));
        return r;
    }

    @Test
    void assign_withTrip_defaultsReturnDateToTripEnd() {
        var trip = report("ER-101", EMP);
        var res = service.assign(card.getCardId(), new CorporateCardAssignRequest(EMP, TODAY, null, trip.getReportId(), null, null));
        assertThat(res.trip().reference()).isEqualTo("ER-101");
        assertThat(res.expectedReturnDate()).isEqualTo(TODAY.plusDays(4));
    }

    @Test
    void assign_refusesTripOfAnotherEmployee() {
        var trip = report("ER-102", "OTHER");
        assertThatThrownBy(() -> service.assign(card.getCardId(),
                new CorporateCardAssignRequest(EMP, TODAY, null, trip.getReportId(), null, null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("does not belong to Ravi Kumar");
    }

    @Test
    void assign_refusesBothTripKinds() {
        assertThatThrownBy(() -> service.assign(card.getCardId(),
                new CorporateCardAssignRequest(EMP, TODAY, null, UUID.randomUUID(), UUID.randomUUID(), null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not both");
    }

    @Test
    void assign_refusesReturnDateBeforeHandover() {
        assertThatThrownBy(() -> service.assign(card.getCardId(),
                new CorporateCardAssignRequest(EMP, TODAY, null, null, null, TODAY.minusDays(1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected return date");
    }

    @Test
    void line_cardGivenForTrip_onlyOnThatTripsReport() {
        var trip = report("ER-103", EMP);
        var other = com.expense_management_service.entity.ExpenseReport.builder().reportId(UUID.randomUUID())
                .reportNumber("ER-999").employeeId(EMP).build();
        var a = held(TODAY.minusDays(1), null);
        a.setTripReportId(trip.getReportId());
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(a));

        assertThat(service.resolveCardForLine(trip, EMP, EmployeePaymentMethod.COMPANY_CARD, card.getCardId(), TODAY, null))
                .isSameAs(card);
        assertThatThrownBy(() -> service.resolveCardForLine(other, EMP, EmployeePaymentMethod.COMPANY_CARD, card.getCardId(), TODAY, null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("ER-103");
        assertThatThrownBy(() -> service.resolveCardForLine(other, EMP, EmployeePaymentMethod.COMPANY_CARD, null, TODAY, null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("only be charged on that trip");
        // A line already saved with the card keeps it.
        assertThat(service.resolveCardForLine(other, EMP, EmployeePaymentMethod.COMPANY_CARD, card.getCardId(), TODAY, card.getCardId()))
                .isSameAs(card);
    }

    @Test
    void line_cardGivenForAdvance_allowedOnReportRaisedAgainstIt() {
        var advance = com.expense_management_service.entity.CashAdvance.builder().advanceId(UUID.randomUUID())
                .advanceNumber("CA-7").employeeId(EMP).status("DISBURSED").build();
        var linked = com.expense_management_service.entity.ExpenseReport.builder().reportId(UUID.randomUUID())
                .employeeId(EMP).cashAdvance(advance).build();
        var a = held(TODAY.minusDays(1), null);
        a.setTripCashAdvanceId(advance.getAdvanceId());
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(a));

        assertThat(service.resolveCardForLine(linked, EMP, EmployeePaymentMethod.COMPANY_CARD, null, TODAY, null)).isSameAs(card);
    }

    @Test
    void myCards_explainsWhyACardForAnotherTripCannotBeChosen() {
        var trip = report("ER-104", EMP);
        var other = com.expense_management_service.entity.ExpenseReport.builder().reportId(UUID.randomUUID())
                .reportNumber("ER-998").employeeId(EMP).build();
        when(expenseReportRepository.findById(other.getReportId())).thenReturn(Optional.of(other));
        when(currentUserService.getCurrentUser()).thenReturn(new CurrentUser(UUID.randomUUID(), 1L, EMP,
                "ravi@example.com", "Ravi", List.of("GENERAL"), List.of()));
        var a = held(TODAY.minusDays(1), null);
        a.setTripReportId(trip.getReportId());
        when(assignmentRepository.findByEmployeeIdOrderByAssignedFromDesc(EMP)).thenReturn(List.of(a));

        assertThat(service.myCards(other.getReportId(), TODAY)).singleElement().satisfies(c -> {
            assertThat(c.selectable()).isFalse();
            assertThat(c.unavailableReason()).contains("ER-104");
            assertThat(c.trip().reference()).isEqualTo("ER-104");
        });
    }

    @Test
    void history_showsTripOverdueAndWhereTheCardWasUsed() {
        var trip = report("ER-105", EMP);
        var a = held(TODAY.minusDays(10), null);
        a.setTripReportId(trip.getReportId());
        a.setExpectedReturnDate(TODAY.minusDays(2));
        when(assignmentRepository.findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(card.getCardId())).thenReturn(List.of(a));
        when(expenseLineItemRepository.summarizeCardUsage(eq(card.getCardId()), eq(EMP), eq(TODAY.minusDays(10)), any()))
                .thenReturn(List.<Object[]>of(new Object[]{trip.getReportId(), 3L, new BigDecimal("4500.00"), TODAY.minusDays(9), TODAY.minusDays(3)}));

        assertThat(service.history(card.getCardId())).singleElement().satisfies(h -> {
            assertThat(h.trip().reference()).isEqualTo("ER-105");
            assertThat(h.overdue()).isTrue();
            assertThat(h.usage()).singleElement().satisfies(u -> {
                assertThat(u.reportNumber()).isEqualTo("ER-105");
                assertThat(u.lineCount()).isEqualTo(3L);
                assertThat(u.amount()).isEqualByComparingTo("4500");
            });
        });
    }

    @Test
    void transactions_listsEveryCardLineWithRequestedAndUsedAmounts() {
        CashAdvance advance = openAdvance();
        advance.setAmount(new BigDecimal("10000"));
        advance.setApprovedAmount(new BigDecimal("8000"));
        var a = held(TODAY.minusDays(10), TODAY.minusDays(1));
        a.setAssignmentId(UUID.randomUUID());
        a.setTripCashAdvanceId(advance.getAdvanceId());
        when(assignmentRepository.findById(a.getAssignmentId())).thenReturn(Optional.of(a));

        ExpenseReport trip = report("ER-200", EMP);
        var hotel = new com.expense_management_service.entity.ExpenseLineItem();
        hotel.setLineItemId(UUID.randomUUID());
        hotel.setReport(trip);
        hotel.setExpenseDate(TODAY.minusDays(8));
        hotel.setMerchantName("Taj");
        hotel.setAmount(new BigDecimal("4200"));
        hotel.setBaseAmount(new BigDecimal("4200"));
        var cab = new com.expense_management_service.entity.ExpenseLineItem();
        cab.setLineItemId(UUID.randomUUID());
        cab.setReport(trip);
        cab.setExpenseDate(TODAY.minusDays(7));
        cab.setMerchantName("Uber");
        cab.setAmount(new BigDecimal("650.50")); // no base amount computed: the line amount counts
        when(expenseLineItemRepository.findCardLines(card.getCardId(), EMP, TODAY.minusDays(10), TODAY.minusDays(1)))
                .thenReturn(List.of(hotel, cab));

        var result = service.transactions(a.getAssignmentId());

        assertThat(result.requestedLabel()).isEqualTo("Cash advance requested");
        assertThat(result.requestedAmount()).isEqualByComparingTo("8000");
        assertThat(result.usedAmount()).isEqualByComparingTo("4850.50");
        assertThat(result.lines()).extracting(l -> l.merchantName()).containsExactly("Taj", "Uber");
        assertThat(result.lines().get(0).reportNumber()).isEqualTo("ER-200");
    }

    @Test
    void transactions_unknownIssueIsNotFound() {
        UUID missing = UUID.randomUUID();
        when(assignmentRepository.findById(missing)).thenReturn(Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.transactions(missing))
                .isInstanceOf(com.expense_management_service.common.exception.ResourceNotFoundException.class);
    }

    // ---------------------------------------------------------------- link a held card to a trip

    private CashAdvance openAdvance() {
        CashAdvance advance = new CashAdvance();
        advance.setAdvanceId(UUID.randomUUID());
        advance.setAdvanceNumber("CA-12");
        advance.setEmployeeId(EMP);
        advance.setStatus("APPROVED");
        advance.setExpectedTripStartDate(LocalDate.of(2026, 12, 10));
        advance.setExpectedTripEndDate(LocalDate.of(2026, 12, 14));
        when(cashAdvanceRepository.findById(advance.getAdvanceId())).thenReturn(Optional.of(advance));
        return advance;
    }

    @Test
    void linkTrip_setsAdvanceAndDueDateWithoutReturningCard() {
        CorporateCardAssignment current = held(LocalDate.of(2026, 12, 8), null);
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId())).thenReturn(Optional.of(current));
        CashAdvance advance = openAdvance();

        service.linkTrip(card.getCardId(), null, advance.getAdvanceId());

        assertThat(current.getTripCashAdvanceId()).isEqualTo(advance.getAdvanceId());
        assertThat(current.getExpectedReturnDate()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(current.isCurrent()).isTrue();
        verify(auditLogRepository).save(any());
    }

    @Test
    void linkTrip_refusedWhenCardAlreadyChargedOnAnotherReport() {
        CorporateCardAssignment current = held(LocalDate.of(2026, 12, 8), null);
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId())).thenReturn(Optional.of(current));
        CashAdvance advance = openAdvance();
        ExpenseReport other = new ExpenseReport();
        other.setReportId(UUID.randomUUID());
        other.setReportNumber("ER-77");
        when(expenseLineItemRepository.summarizeCardUsage(eq(card.getCardId()), eq(EMP), any(), any()))
                .thenReturn(List.<Object[]>of(new Object[]{other.getReportId(), 1L, new BigDecimal("900"),
                        LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 9)}));
        when(expenseReportRepository.findAllById(any())).thenReturn(List.of(other));

        assertThatThrownBy(() -> service.linkTrip(card.getCardId(), null, advance.getAdvanceId()))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("ER-77");
        assertThat(current.getTripCashAdvanceId()).isNull();
    }

    @Test
    void linkTrip_refusedWhenCardNotHeld() {
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.linkTrip(card.getCardId(), null, UUID.randomUUID()))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void linkTrip_withNoTripRemovesTheLink() {
        CorporateCardAssignment current = held(LocalDate.of(2026, 12, 8), null);
        current.setTripCashAdvanceId(UUID.randomUUID());
        when(assignmentRepository.findFirstByCard_CardIdAndAssignedToIsNull(card.getCardId())).thenReturn(Optional.of(current));

        service.linkTrip(card.getCardId(), null, null);

        assertThat(current.hasTrip()).isFalse();
    }

    // ---------------------------------------------------------------- return tracking

    private CorporateCardAssignment dueOn(LocalDate due) {
        CorporateCardAssignment a = held(TODAY.minusDays(5), null);
        a.setExpectedReturnDate(due);
        return a;
    }

    @Test
    void reportHandedBack_auditsAndNotifiesFinanceWithoutReturningTheCard() {
        CorporateCardAssignment a = dueOn(TODAY);
        when(currentUserService.getEmployeeId()).thenReturn(EMP);
        when(assignmentRepository.findById(a.getAssignmentId())).thenReturn(Optional.of(a));

        var response = service.reportHandedBack(a.getAssignmentId(), "Left it at the Finance desk");

        assertThat(response.handBackReportedAt()).isNotNull();
        assertThat(a.isCurrent()).isTrue();
        ArgumentCaptor<com.expense_management_service.service.NotificationDraft> draft =
                ArgumentCaptor.forClass(com.expense_management_service.service.NotificationDraft.class);
        verify(notificationService).notifyRole(eq("FINANCE_EXECUTIVE"), draft.capture());
        assertThat(draft.getValue().eventType()).isEqualTo("CORPORATE_CARD_HANDBACK_REPORTED");
        assertThat(draft.getValue().message()).contains("Left it at the Finance desk");
    }

    @Test
    void reportHandedBack_refusedForSomeoneElsesCard() {
        CorporateCardAssignment a = dueOn(TODAY);
        when(currentUserService.getEmployeeId()).thenReturn("9999999");
        when(assignmentRepository.findById(a.getAssignmentId())).thenReturn(Optional.of(a));

        assertThatThrownBy(() -> service.reportHandedBack(a.getAssignmentId(), null))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void reportHandedBack_refusedTwiceWithinADay() {
        CorporateCardAssignment a = dueOn(TODAY);
        when(currentUserService.getEmployeeId()).thenReturn(EMP);
        when(assignmentRepository.findById(a.getAssignmentId())).thenReturn(Optional.of(a));
        when(auditLogRepository.findByEntityNameAndActionAndEntityIdInOrderByPerformedAtDesc(any(), any(), any()))
                .thenReturn(List.of(com.expense_management_service.entity.AuditLog.builder()
                        .entityId(a.getAssignmentId()).performedAt(TODAY.atStartOfDay().minusHours(2)).build()));

        assertThatThrownBy(() -> service.reportHandedBack(a.getAssignmentId(), null))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("reminder");
    }

    @Test
    void returnReminders_remindDueTomorrowAndOverdue_andSummariseOverdueForFinance() {
        CorporateCardAssignment dueTomorrow = dueOn(TODAY.plusDays(1));
        CorporateCardAssignment overdue = dueOn(TODAY.minusDays(3));
        CorporateCardAssignment later = dueOn(TODAY.plusDays(10));
        when(assignmentRepository.findByAssignedToIsNull()).thenReturn(List.of(dueTomorrow, overdue, later));

        int sent = service.sendReturnReminders();

        assertThat(sent).isEqualTo(3); // tomorrow + overdue to the employee, one summary to Finance
        verify(notificationService, org.mockito.Mockito.times(2)).notifyEmployee(eq(EMP), any());
        ArgumentCaptor<com.expense_management_service.service.NotificationDraft> draft =
                ArgumentCaptor.forClass(com.expense_management_service.service.NotificationDraft.class);
        verify(notificationService).notifyRole(eq("FINANCE_EXECUTIVE"), draft.capture());
        assertThat(draft.getValue().title()).isEqualTo("1 company card is overdue");
        assertThat(draft.getValue().message()).contains("3 days late");
    }

    @Test
    void returnReminders_skipEmployeeWhoAlreadySaidTheyReturnedIt() {
        CorporateCardAssignment overdue = dueOn(TODAY.minusDays(1));
        when(assignmentRepository.findByAssignedToIsNull()).thenReturn(List.of(overdue));
        when(auditLogRepository.findByEntityNameAndActionAndEntityIdInOrderByPerformedAtDesc(any(), any(), any()))
                .thenReturn(List.of(com.expense_management_service.entity.AuditLog.builder()
                        .entityId(overdue.getAssignmentId()).performedAt(TODAY.atStartOfDay()).build()));

        service.sendReturnReminders();

        verify(notificationService, never()).notifyEmployee(any(), any());
        ArgumentCaptor<com.expense_management_service.service.NotificationDraft> draft =
                ArgumentCaptor.forClass(com.expense_management_service.service.NotificationDraft.class);
        verify(notificationService).notifyRole(eq("FINANCE_EXECUTIVE"), draft.capture());
        assertThat(draft.getValue().message()).contains("employee says it was handed back");
    }
}
