package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.dto.request.CardBudgetRequest;
import com.expense_management_service.dto.response.CardBudgetResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CardBudget;
import com.expense_management_service.entity.CardRequest;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CardBudgetRepository;
import com.expense_management_service.repository.CardRequestRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.security.CurrentUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CardBudgetServiceImplTest {

    private static final String FY = "2026-2027";

    @Mock private CardBudgetRepository cardBudgetRepository;
    @Mock private CostCenterRepository costCenterRepository;
    @Mock private CorporateCardAssignmentRepository assignmentRepository;
    @Mock private CardRequestRepository cardRequestRepository;
    @Mock private ExpenseLineItemRepository lineItemRepository;
    @Mock private EmployeeCacheRepository employeeCacheRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private CurrentUserService currentUserService;

    private CardBudgetServiceImpl service;
    private CostCenter eng;
    private CostCenter mkt;
    private CardBudget engBudget;

    @BeforeEach
    void setUp() {
        service = new CardBudgetServiceImpl(cardBudgetRepository, costCenterRepository, assignmentRepository,
                cardRequestRepository, lineItemRepository, employeeCacheRepository, auditLogRepository, currentUserService);
        eng = CostCenter.builder().costCenterId(UUID.randomUUID()).costCenterCode("ENG").costCenterName("Engineering").build();
        mkt = CostCenter.builder().costCenterId(UUID.randomUUID()).costCenterCode("MKT").costCenterName("Marketing").build();
        engBudget = CardBudget.builder().budgetId(UUID.randomUUID()).costCenter(eng).fiscalYear(FY)
                .amount(new BigDecimal("100000")).warningPercent(new BigDecimal("90")).build();

        // Card A belongs to ENG itself; card B has no cost center but is out on an ENG card request; card C is out on a
        // MKT card request (MKT has no card budget).
        CorporateCard cardA = card(eng);
        CorporateCard cardB = card(null);
        CorporateCard cardC = card(null);
        CardRequest engRequest = CardRequest.builder().requestId(UUID.randomUUID()).costCenter(eng).build();
        CardRequest mktRequest = CardRequest.builder().requestId(UUID.randomUUID()).costCenter(mkt).build();
        CorporateCardAssignment a1 = assignment(cardA, "E1", LocalDate.of(2026, 5, 1), "30000", null);
        CorporateCardAssignment a2 = assignment(cardB, "E2", LocalDate.of(2026, 6, 1), "20000", engRequest.getRequestId());
        CorporateCardAssignment a3 = assignment(cardC, "E3", LocalDate.of(2026, 7, 1), "5000", mktRequest.getRequestId());
        CorporateCardAssignment old = assignment(cardA, "E9", LocalDate.of(2025, 4, 1), "99999", null); // returned
        old.setAssignedTo(LocalDate.of(2025, 4, 30));
        when(assignmentRepository.findAll()).thenReturn(List.of(a1, a2, a3, old));
        when(cardRequestRepository.findAllById(any())).thenReturn(List.of(engRequest, mktRequest));
        when(lineItemRepository.findCardLinesForBudget(eq(FY), anyCollection())).thenReturn(List.of(
                line(cardA, "E1", LocalDate.of(2026, 5, 10), "10000"),   // ENG (card's own): 10,000 of a1's 30,000
                line(cardB, "E2", LocalDate.of(2026, 6, 5), "25000")));  // ENG (card request): over a2's 20,000
        when(cardBudgetRepository.findByFiscalYearWithCostCenter(FY)).thenReturn(List.of(engBudget));
        when(cardBudgetRepository.findByCostCenter_CostCenterIdAndFiscalYearIgnoreCase(eng.getCostCenterId(), FY))
                .thenReturn(Optional.of(engBudget));
        when(cardBudgetRepository.findByCostCenter_CostCenterIdAndFiscalYearIgnoreCase(mkt.getCostCenterId(), FY))
                .thenReturn(Optional.empty());
        when(costCenterRepository.findById(eng.getCostCenterId())).thenReturn(Optional.of(eng));
        when(costCenterRepository.findById(mkt.getCostCenterId())).thenReturn(Optional.of(mkt));
        when(currentUserService.getActorId()).thenReturn("9000001");
        when(cardBudgetRepository.save(any())).thenAnswer(inv -> {
            CardBudget b = inv.getArgument(0);
            if (b.getBudgetId() == null) {
                b.setBudgetId(UUID.randomUUID());
            }
            return b;
        });
    }

    private static CorporateCard card(CostCenter cc) {
        return CorporateCard.builder().cardId(UUID.randomUUID()).nickname("c").lastFour("1234").costCenter(cc).build();
    }

    private static CorporateCardAssignment assignment(CorporateCard card, String emp, LocalDate from, String limit, UUID requestId) {
        return CorporateCardAssignment.builder().assignmentId(UUID.randomUUID()).card(card).employeeId(emp)
                .assignedFrom(from).spendLimit(new BigDecimal(limit)).cardRequestId(requestId).build();
    }

    private static ExpenseLineItem line(CorporateCard card, String emp, LocalDate date, String amount) {
        ExpenseReport report = ExpenseReport.builder().reportId(UUID.randomUUID()).employeeId(emp).fiscalYear(FY).build();
        return ExpenseLineItem.builder().lineItemId(UUID.randomUUID()).report(report).corporateCard(card)
                .expenseDate(date).baseAmount(new BigDecimal(amount)).build();
    }

    // ------------------------------------------------------------------ list

    @Test
    void list_figuresPerCostCenter_andNoBudgetRowForCardActivityWithoutABudget() {
        List<CardBudgetResponse> rows = service.list(FY);

        assertThat(rows).extracting(CardBudgetResponse::costCenterCode).containsExactly("ENG", "MKT");
        CardBudgetResponse engRow = rows.get(0);
        assertThat(engRow.amount()).isEqualByComparingTo("100000");
        assertThat(engRow.committed()).isEqualByComparingTo("50000");        // 30,000 + 20,000 open limits
        assertThat(engRow.committedUnspent()).isEqualByComparingTo("20000"); // 30,000-10,000 + max(0, 20,000-25,000)
        assertThat(engRow.spent()).isEqualByComparingTo("35000");
        assertThat(engRow.available()).isEqualByComparingTo("45000");
        assertThat(engRow.usedPercent()).isEqualByComparingTo("55.0");
        assertThat(engRow.status()).isEqualTo(CardBudgetResponse.OK);
        assertThat(engRow.activeCards()).isEqualTo(2);

        CardBudgetResponse mktRow = rows.get(1);
        assertThat(mktRow.status()).isEqualTo(CardBudgetResponse.NO_BUDGET);
        assertThat(mktRow.budgetId()).isNull();
        assertThat(mktRow.committed()).isEqualByComparingTo("5000");
        assertThat(mktRow.available()).isNull();
    }

    @Test
    void list_warnsFromTheWarningPercent_andIsOverAboveTheAmount() {
        engBudget.setAmount(new BigDecimal("60000")); // 55,000 used = 91.7%
        assertThat(service.list(FY).get(0).status()).isEqualTo(CardBudgetResponse.WARN);

        engBudget.setAmount(new BigDecimal("50000")); // 55,000 used
        CardBudgetResponse over = service.list(FY).get(0);
        assertThat(over.status()).isEqualTo(CardBudgetResponse.OVER);
        assertThat(over.available()).isEqualByComparingTo("-5000");
    }

    // ------------------------------------------------------------------ assignment warning

    @Test
    void assignmentWarning_nullWhenTheLimitFits() {
        assertThat(service.assignmentWarning(eng.getCostCenterId(), LocalDate.of(2026, 8, 1), new BigDecimal("10000"))).isNull();
    }

    @Test
    void assignmentWarning_atOrAboveTheWarningPercent() {
        String warning = service.assignmentWarning(eng.getCostCenterId(), LocalDate.of(2026, 8, 1), new BigDecimal("40000"));
        assertThat(warning).contains("95%").contains("ENG").contains(FY);
    }

    @Test
    void assignmentWarning_overTheRemainingBudget_neverThrows() {
        String warning = service.assignmentWarning(eng.getCostCenterId(), LocalDate.of(2026, 8, 1), new BigDecimal("50000"));
        assertThat(warning).contains("goes over").contains("5,000.00").contains("45,000.00");
    }

    @Test
    void assignmentWarning_noCardBudget() {
        String warning = service.assignmentWarning(mkt.getCostCenterId(), LocalDate.of(2026, 8, 1), new BigDecimal("1000"));
        assertThat(warning).contains("MKT").contains("no card budget").contains(FY);
    }

    @Test
    void assignmentWarning_picksTheFiscalYearOfTheDate() {
        // March 2027 is still 2026-2027; April 2027 is 2027-2028, which has no budget.
        assertThat(service.assignmentWarning(eng.getCostCenterId(), LocalDate.of(2027, 3, 31), new BigDecimal("1000"))).isNull();
        assertThat(service.assignmentWarning(eng.getCostCenterId(), LocalDate.of(2027, 4, 1), new BigDecimal("1000")))
                .contains("2027-2028");
    }

    @Test
    void assignmentWarning_withoutCostCenter() {
        assertThat(service.assignmentWarning(null, LocalDate.of(2026, 8, 1), BigDecimal.TEN)).contains("not tracked");
    }

    // ------------------------------------------------------------------ write

    @Test
    void create_savesAndAudits() {
        when(cardBudgetRepository.findByCostCenter_CostCenterIdAndFiscalYearIgnoreCase(mkt.getCostCenterId(), FY))
                .thenReturn(Optional.empty());

        CardBudgetResponse r = service.create(new CardBudgetRequest(mkt.getCostCenterId(), FY, new BigDecimal("8000"), null, " "));

        assertThat(r.amount()).isEqualByComparingTo("8000");
        assertThat(r.warningPercent()).isEqualByComparingTo("90");
        assertThat(r.committed()).isEqualByComparingTo("5000");
        assertThat(r.status()).isEqualTo(CardBudgetResponse.OK); // 5,000 of 8,000 = 62.5%
        assertThat(r.notes()).isNull();
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo("CARD_BUDGET_CREATED");
        assertThat(audit.getValue().getEntityName()).isEqualTo("CardBudget");
    }

    @Test
    void create_refusesASecondBudgetForTheSameCostCenterAndYear() {
        assertThatThrownBy(() -> service.create(new CardBudgetRequest(eng.getCostCenterId(), FY, BigDecimal.ONE, null, null)))
                .isInstanceOf(DuplicateResourceException.class);
        verify(cardBudgetRepository, never()).save(any());
    }

    @Test
    void create_refusesAFiscalYearInTheWrongFormat() {
        assertThatThrownBy(() -> service.create(new CardBudgetRequest(mkt.getCostCenterId(), "FY2026", BigDecimal.ONE, null, null)))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("2026-2027");
        assertThatThrownBy(() -> service.create(new CardBudgetRequest(mkt.getCostCenterId(), "2026-2028", BigDecimal.ONE, null, null)))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void update_changesTheAmountAndAudits() {
        when(cardBudgetRepository.findById(engBudget.getBudgetId())).thenReturn(Optional.of(engBudget));

        CardBudgetResponse r = service.update(engBudget.getBudgetId(),
                new CardBudgetRequest(eng.getCostCenterId(), FY, new BigDecimal("200000"), new BigDecimal("80"), "Q3 travel"));

        assertThat(r.amount()).isEqualByComparingTo("200000");
        assertThat(r.warningPercent()).isEqualByComparingTo("80");
        assertThat(r.notes()).isEqualTo("Q3 travel");
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo("CARD_BUDGET_UPDATED");
        assertThat(audit.getValue().getOldValue()).contains("100,000.00");
    }

    @Test
    void delete_removesAndAudits() {
        when(cardBudgetRepository.findById(engBudget.getBudgetId())).thenReturn(Optional.of(engBudget));

        service.delete(engBudget.getBudgetId());

        verify(cardBudgetRepository).delete(engBudget);
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo("CARD_BUDGET_DELETED");
    }

    @Test
    void list_defaultsToTheCurrentFiscalYear() {
        String current = ExpenseReportServiceImpl.fiscalYearFor(LocalDate.now());
        when(cardBudgetRepository.findByFiscalYearWithCostCenter(anyString())).thenReturn(List.of());
        service.list(null);
        verify(cardBudgetRepository).findByFiscalYearWithCostCenter(current);
    }
}
