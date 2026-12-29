package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvanceAdjustment;
import com.expense_management_service.entity.ExpenseLineItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReimbursementCalculatorTest {

    private static CashAdvanceAdjustment adj(String amount) {
        return CashAdvanceAdjustment.builder().adjustedAmount(new BigDecimal(amount)).build();
    }

    @Test
    void reimbursable_isGrossLessCashAdvanceAdjustments() {
        assertThat(ReimbursementCalculator.reimbursable(new BigDecimal("11800"), List.of(adj("5000"), adj("1000"))))
                .isEqualByComparingTo("5800");
    }

    @Test
    void reimbursable_isGross_withoutAdvances_andRecoverableTaxNeverReducesIt() {
        assertThat(ReimbursementCalculator.reimbursable(new BigDecimal("11800"), List.of())).isEqualByComparingTo("11800");
        assertThat(ReimbursementCalculator.reimbursable(new BigDecimal("11800"), null)).isEqualByComparingTo("11800");
    }

    private static ExpenseLineItem line(String amount, com.expense_management_service.enums.EmployeePaymentMethod paidBy) {
        return ExpenseLineItem.builder().baseAmount(new BigDecimal(amount)).employeePaymentMethod(paidBy).build();
    }

    @Test
    void breakdown_takesCompanyCardLinesOut_andThePartsAddUpToWhatApPays() {
        var lines = List.of(
                line("8000", com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD),
                line("2250", com.expense_management_service.enums.EmployeePaymentMethod.CASH),
                line("500", com.expense_management_service.enums.EmployeePaymentMethod.UPI));

        var b = ReimbursementCalculator.breakdown(new BigDecimal("10750"), lines, List.of(), new BigDecimal("2750"));

        assertThat(b.companyCard()).isEqualByComparingTo("8000");
        assertThat(b.companyCardLines()).isEqualTo(1);
        assertThat(b.advanceOffset()).isEqualByComparingTo("0");
        assertThat(b.writtenOff()).isEqualByComparingTo("0");
        assertThat(b.other()).isEqualByComparingTo("0");
        assertThat(b.claimed().subtract(b.companyCard()).subtract(b.advanceOffset()).subtract(b.writtenOff()).subtract(b.other()))
                .isEqualByComparingTo(b.toPay());
    }

    @Test
    void breakdown_showsTheCashAdvanceUsed_andIgnoresSupplementaryOffsetsAndReversedOnes() {
        CashAdvanceAdjustment used = adj("2000");
        CashAdvanceAdjustment supplementary = CashAdvanceAdjustment.builder().adjustedAmount(new BigDecimal("300"))
                .paymentMethod(CashAdvanceAdjustment.SUPPLEMENTARY_CLAIM).build();
        CashAdvanceAdjustment reversed = CashAdvanceAdjustment.builder().adjustedAmount(new BigDecimal("999")).reversed(true).build();

        var b = ReimbursementCalculator.breakdown(new BigDecimal("2089.50"),
                List.of(line("2089.50", com.expense_management_service.enums.EmployeePaymentMethod.CASH)),
                List.of(used, supplementary, reversed), new BigDecimal("89.50"));

        assertThat(b.advanceOffset()).isEqualByComparingTo("2000");
        assertThat(b.other()).isEqualByComparingTo("0");
    }

    @Test
    void breakdown_namesASmallWriteOff_whenNothingIsPaid() {
        var b = ReimbursementCalculator.breakdown(new BigDecimal("1000.40"),
                List.of(line("1000.40", com.expense_management_service.enums.EmployeePaymentMethod.CASH)), List.of(adj("1000")), BigDecimal.ZERO);

        assertThat(b.writtenOff()).isEqualByComparingTo("0.40");
        assertThat(b.other()).isEqualByComparingTo("0");
    }

    @Test
    void reimbursable_neverGoesNegative() {
        assertThat(ReimbursementCalculator.reimbursable(new BigDecimal("3000"), List.of(adj("5000")))).isEqualByComparingTo("0");
    }

    @Test
    void costBasis_isGrossLessRecoverableTax() {
        ExpenseLineItem line = ExpenseLineItem.builder().baseAmount(new BigDecimal("11800")).baseRecoverableTaxAmount(new BigDecimal("900")).build();
        assertThat(BillingPayloadFactory.costBasis(line)).isEqualByComparingTo("10900");
        assertThat(BillingPayloadFactory.costBasis(ExpenseLineItem.builder().baseAmount(new BigDecimal("500")).build()))
                .isEqualByComparingTo("500");
    }

    /**
     * 2,840 of meals on the company card and 1,000 cash on a report linked to a 1,500 advance: the card lines are the
     * corporate card flow's, so only the 1,000 employee-paid counts against the advance and nothing is reimbursed.
     */
    @Test
    void companyCardLinesNeverCountAgainstALinkedAdvance() {
        BigDecimal gross = ReimbursementCalculator.grossForReport(new BigDecimal("3840"), new BigDecimal("1000"));
        CashAdvanceAdjustment offset = CashAdvanceAdjustment.builder().adjustedAmount(new BigDecimal("1000")).build();

        assertThat(gross).isEqualByComparingTo("1000");
        assertThat(ReimbursementCalculator.reimbursable(gross, List.of(offset))).isEqualByComparingTo("0");
    }

    @Test
    void companyCardLinesAreLeftOutWithoutAnAdvance() {
        assertThat(ReimbursementCalculator.grossForReport(new BigDecimal("2840"), BigDecimal.ZERO))
                .isEqualByComparingTo("0");
        // No repository result: falls back to the total.
        assertThat(ReimbursementCalculator.grossForReport(new BigDecimal("2840"), null)).isEqualByComparingTo("2840");
    }

    /** On a linked report the breakdown still sets the card lines apart and caps the advance at the employee-paid part. */
    @Test
    void breakdown_onALinkedReport_setsCardLinesApart_andTheAdvanceTakesOnlyEmployeePaidLines() {
        var lines = List.of(
                line("2840", com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD),
                line("1000", com.expense_management_service.enums.EmployeePaymentMethod.CASH));

        var b = ReimbursementCalculator.breakdown(new BigDecimal("3840"), lines, List.of(adj("1500")), BigDecimal.ZERO);

        assertThat(b.companyCard()).isEqualByComparingTo("2840");
        assertThat(b.companyCardLines()).isEqualTo(1);
        assertThat(b.advanceOffset()).isEqualByComparingTo("1000");
        assertThat(b.other()).isEqualByComparingTo("0");
    }

    @Test
    void employeePaidGross_readsTheNonCardSumFromTheRepository() {
        var repo = org.mockito.Mockito.mock(com.expense_management_service.repository.ExpenseReportRepository.class);
        var report = com.expense_management_service.entity.ExpenseReport.builder()
                .reportId(java.util.UUID.randomUUID()).totalAmount(new BigDecimal("3840")).build();
        org.mockito.Mockito.when(repo.sumReimbursableBaseAmount(report.getReportId(),
                com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD)).thenReturn(new BigDecimal("1000"));

        assertThat(ReimbursementCalculator.employeePaidGross(repo, report)).isEqualByComparingTo("1000");
    }
}
