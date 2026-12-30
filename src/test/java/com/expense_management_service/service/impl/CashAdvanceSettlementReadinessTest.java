package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.dto.response.CashAdvanceUtilizationResponse;
import com.expense_management_service.dto.response.CashAdvanceUtilizationResponse.LinkedReport;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CashAdvanceSettlementReadinessTest {

    private final CashAdvanceSettlementReadiness readiness =
            new CashAdvanceSettlementReadiness(mock(CashAdvanceUtilizationCalculator.class));

    /** INR 4,000 paid; {@code inApproval} claimed on report EXP-2 (pending approval); {@code approved} set against it. */
    private static CashAdvanceUtilizationResponse utilization(String approved, String inApproval, String settleable) {
        return new CashAdvanceUtilizationResponse(UUID.randomUUID(), "INR", new BigDecimal("4000"),
                new BigDecimal(inApproval), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal(approved), BigDecimal.ZERO, 0, new BigDecimal("4000"), true, "IN_PROGRESS",
                "REPAYMENT_DUE", false, BigDecimal.ZERO,
                List.of(new LinkedReport(UUID.randomUUID(), "EXP-1", "APPROVED", BigDecimal.TEN, BigDecimal.ZERO),
                        new LinkedReport(UUID.randomUUID(), "EXP-2", "PENDING_APPROVAL", new BigDecimal(inApproval), BigDecimal.ZERO)),
                List.of(), new BigDecimal(inApproval), new BigDecimal(settleable));
    }

    @Test
    void allowsUpToTheBalanceTheExpensesInApprovalDoNotCover() {
        var u = utilization("0", "3450", "550");

        assertThatCode(() -> readiness.assertWithinSettleable(u, new BigDecimal("550"), "carried forward"))
                .doesNotThrowAnyException();
    }

    @Test
    void refusesMoreThanThat_andNamesTheHeldAmountAndReport() {
        var u = utilization("0", "3450", "550");

        assertThatThrownBy(() -> readiness.assertWithinSettleable(u, new BigDecimal("4000"), "carried forward"))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Only INR 550.00 can be carried forward now")
                .hasMessageContaining("INR 3450.00 of the balance is held for expenses still in approval on EXP-2 (Pending approval)")
                .hasMessageNotContaining("EXP-1");
    }

    @Test
    void anExpenseInApprovalCountsAsALinkedExpense() {
        assertThatCode(() -> readiness.assertHasLinkedExpense(utilization("0", "3450", "550"), "settling it"))
                .doesNotThrowAnyException();
        assertThatCode(() -> readiness.assertHasLinkedExpense(utilization("500", "0", "3500"), "settling it"))
                .doesNotThrowAnyException();
    }

    @Test
    void aCardTripWithApprovedCardSpend_countsAsLinked() {
        // INR 2,500 spent on a INR 2,000 card, report approved: no cash adjustment exists, but the card spend is linked.
        var card = new CashAdvanceUtilizationResponse.CardSettlement(new BigDecimal("2000"), new BigDecimal("2500"),
                new BigDecimal("500"), BigDecimal.ZERO, BigDecimal.ZERO, true, true, List.of());
        var u = new CashAdvanceUtilizationResponse(UUID.randomUUID(), "INR", new BigDecimal("2000"),
                new BigDecimal("2500"), new BigDecimal("2500"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, 0, new BigDecimal("500"), true, "IN_PROGRESS",
                "REPAYMENT_DUE", false, BigDecimal.ZERO,
                List.of(new LinkedReport(UUID.randomUUID(), "EXP-1", "APPROVED", new BigDecimal("2500"), BigDecimal.ZERO)),
                List.of(), BigDecimal.ZERO, new BigDecimal("500"), card);

        assertThatCode(() -> readiness.assertHasLinkedExpense(u, "settling it")).doesNotThrowAnyException();
    }

    @Test
    void noExpenseAtAll_isRefused() {
        assertThatThrownBy(() -> readiness.assertHasLinkedExpense(utilization("0", "0", "4000"), "settling it"))
                .hasMessageContaining("Link at least one expense to this advance before settling it");
    }

    // ------------------------------------------------------------------ card must be back before settling

    private CashAdvanceSettlementReadiness withCards(List<CorporateCardAssignment> open, List<ExpenseReport> reports) {
        CorporateCardAssignmentRepository assignments = mock(CorporateCardAssignmentRepository.class);
        ExpenseReportRepository reportRepo = mock(ExpenseReportRepository.class);
        when(assignments.findByAssignedToIsNull()).thenReturn(open);
        when(reportRepo.findByCashAdvance_AdvanceIdOrderByCreatedAtAsc(any())).thenReturn(reports);
        CashAdvanceSettlementReadiness r = new CashAdvanceSettlementReadiness(mock(CashAdvanceUtilizationCalculator.class));
        ReflectionTestUtils.setField(r, "assignmentRepository", assignments);
        ReflectionTestUtils.setField(r, "expenseReportRepository", reportRepo);
        return r;
    }

    @Test
    void cardStillOutForTheAdvance_blocksSettling() {
        UUID advanceId = UUID.randomUUID();
        var r = withCards(List.of(CorporateCardAssignment.builder().tripCashAdvanceId(advanceId).build()), List.of());

        assertThatThrownBy(() -> r.assertCardReturned(CashAdvance.builder().advanceId(advanceId).build(), "settling this advance"))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("has not been returned to Finance yet")
                .hasMessageContaining("before settling this advance");
    }

    @Test
    void cardStillOutForOneOfTheAdvanceReports_blocksSettling() {
        UUID advanceId = UUID.randomUUID();
        UUID reportId = UUID.randomUUID();
        var r = withCards(List.of(CorporateCardAssignment.builder().tripReportId(reportId).build()),
                List.of(ExpenseReport.builder().reportId(reportId).build()));

        assertThatThrownBy(() -> r.assertCardReturned(CashAdvance.builder().advanceId(advanceId).build(), "settling this advance"))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void cardOutForAnotherTrip_doesNotBlock() {
        var r = withCards(List.of(CorporateCardAssignment.builder().tripCashAdvanceId(UUID.randomUUID()).build()), List.of());

        assertThatCode(() -> r.assertCardReturned(CashAdvance.builder().advanceId(UUID.randomUUID()).build(), "settling this advance"))
                .doesNotThrowAnyException();
    }
}
