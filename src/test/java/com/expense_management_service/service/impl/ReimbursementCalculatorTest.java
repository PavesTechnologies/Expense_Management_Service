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

    /** 2,840 of meals on the company card against a 1,500 advance: all of it counts, 1,500 offset, 1,340 to the employee. */
    @Test
    void companyCardLinesCountAgainstALinkedAdvance() {
        BigDecimal gross = ReimbursementCalculator.grossForReport(true, new BigDecimal("2840"), BigDecimal.ZERO);
        CashAdvanceAdjustment offset = CashAdvanceAdjustment.builder().adjustedAmount(new BigDecimal("1500")).build();

        assertThat(gross).isEqualByComparingTo("2840");
        assertThat(ReimbursementCalculator.reimbursable(gross, List.of(offset))).isEqualByComparingTo("1340");
    }

    @Test
    void companyCardLinesAreLeftOutWithoutAnAdvance() {
        assertThat(ReimbursementCalculator.grossForReport(false, new BigDecimal("2840"), BigDecimal.ZERO))
                .isEqualByComparingTo("0");
    }
}
