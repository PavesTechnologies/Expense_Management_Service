package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.dto.request.CorporateCardAssignRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.request.CorporateCardStatusRequest;
import com.expense_management_service.dto.request.CorporateCardUnassignRequest;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.entity.GlAccount;
import com.expense_management_service.enums.CardNetwork;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.CorporateCardType;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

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
    @Mock private GlAccountRepository glAccountRepository;
    @Mock private CurrencyRepository currencyRepository;
    @Mock private EmployeeCacheRepository employeeCacheRepository;
    @Mock private ExpenseLineItemRepository expenseLineItemRepository;
    @Mock private ExpenseReportRepository expenseReportRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private CurrentUserService currentUserService;

    private CorporateCardServiceImpl service;
    private CorporateCard card;
    private GlAccount gl;

    @BeforeEach
    void setUp() {
        service = new CorporateCardServiceImpl(cardRepository, assignmentRepository, glAccountRepository, currencyRepository,
                employeeCacheRepository, expenseLineItemRepository, expenseReportRepository, auditLogRepository,
                currentUserService, new CorporateCardMapper());
        ReflectionTestUtils.setField(service, "clock",
                Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant(), ZoneId.of("Asia/Kolkata")));

        gl = GlAccount.builder().glAccountId(UUID.randomUUID()).glAccountCode("GL-2100").glAccountName("Card liability").status("ACTIVE").build();
        card = CorporateCard.builder().cardId(UUID.randomUUID()).nickname("Travel Pool 1").lastFour("4321")
                .network(CardNetwork.VISA).issuingBank("HDFC Bank").cardType(CorporateCardType.SHARED_POOL)
                .glAccount(gl).status(CorporateCardStatus.ACTIVE).build();

        when(currentUserService.getCurrentUser()).thenReturn(new CurrentUser(UUID.randomUUID(), 1L, "9000001",
                "fin@example.com", "Finance User", List.of("FINANCE"), List.of()));
        when(currentUserService.getActorId()).thenReturn("9000001");
        when(cardRepository.findById(card.getCardId())).thenReturn(Optional.of(card));
        when(cardRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(assignmentRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(glAccountRepository.findById(gl.getGlAccountId())).thenReturn(Optional.of(gl));
        when(employeeCacheRepository.findByEmployeeId(EMP)).thenReturn(Optional.of(
                EmployeeCache.builder().employeeId(EMP).firstName("Ravi").lastName("Kumar").employmentStatus("Active").build()));
    }

    private CorporateCardRequest request(String nickname) {
        return new CorporateCardRequest(nickname, "4321", CardNetwork.VISA, "HDFC Bank", CorporateCardType.SHARED_POOL,
                gl.getGlAccountId(), null, null, null);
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
    void create_refusesInactiveGlAccount() {
        gl.setStatus("INACTIVE");
        assertThatThrownBy(() -> service.create(request("New card")))
                .isInstanceOf(IllegalArgumentException.class);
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
}
