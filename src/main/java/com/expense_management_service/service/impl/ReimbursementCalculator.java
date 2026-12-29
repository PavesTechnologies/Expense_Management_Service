package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvanceAdjustment;
import com.expense_management_service.entity.ExpenseLineItem;

import java.math.BigDecimal;
import java.util.Collection;

/**
 * BR-TAX-013: the employee is reimbursed the gross amount they paid, less cash advance
 * adjustments, never below zero. Recoverable tax is the company's claim on the tax authority
 * and never reduces reimbursement. All amounts are base currency.
 */
final class ReimbursementCalculator {

    private ReimbursementCalculator() {
    }

    /**
     * Amounts under this (base currency) are written off, not paid: an AP payment for less than a rupee costs more
     * than the money itself. The write-off is applied when a report is approved and when its advance offsets change.
     */
    static final BigDecimal WRITE_OFF_BELOW = new BigDecimal("1.00");

    /** The amount AP is asked to pay: zero when the owed amount is under the write-off threshold. */
    static BigDecimal payable(BigDecimal reimbursable) {
        if (reimbursable == null || reimbursable.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return reimbursable.compareTo(WRITE_OFF_BELOW) < 0 ? BigDecimal.ZERO : reimbursable;
    }

    /**
     * The gross a report's reimbursement and advance offset start from: what the employee paid. Company-card lines were
     * paid by the company and belong to the corporate card flow, so they are never reimbursed and never set against a
     * cash advance, whether or not the report is linked to one. A null employee-paid sum (no repository result) falls
     * back to the total.
     */
    static BigDecimal grossForReport(BigDecimal total, BigDecimal totalWithoutCompanyCard) {
        if (totalWithoutCompanyCard == null) {
            return total != null ? total : BigDecimal.ZERO;
        }
        return totalWithoutCompanyCard;
    }

    /** The employee-paid gross of a report (every line except company-card lines), base currency. */
    static BigDecimal employeePaidGross(com.expense_management_service.repository.ExpenseReportRepository repository,
                                        com.expense_management_service.entity.ExpenseReport report) {
        BigDecimal withoutCard = repository == null || report.getReportId() == null ? null
                : repository.sumReimbursableBaseAmount(report.getReportId(),
                        com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD);
        return grossForReport(report.getTotalAmount(), withoutCard);
    }

    static BigDecimal reimbursable(BigDecimal gross, Collection<CashAdvanceAdjustment> adjustments) {
        BigDecimal total = gross != null ? gross : BigDecimal.ZERO;
        BigDecimal adjusted = adjustments == null ? BigDecimal.ZERO : adjustments.stream()
                .filter(CashAdvanceAdjustment::isActive)
                .map(CashAdvanceAdjustment::getAdjustedAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return total.subtract(adjusted).max(BigDecimal.ZERO);
    }

    /**
     * Why the amount AP pays differs from the total claimed, part by part (base currency). The parts add up exactly:
     * {@code claimed − companyCard − advanceOffset − writtenOff − other = toPay}. {@code other} is whatever is left
     * (normally 0), so a difference is never hidden.
     */
    record PaymentBreakdown(BigDecimal claimed, BigDecimal companyCard, int companyCardLines, BigDecimal advanceOffset,
                            BigDecimal writtenOff, BigDecimal other, BigDecimal toPay) {
    }

    /**
     * Company-card lines are always set apart (also on a report linked to a cash advance): they were paid by the
     * company and never count against the advance or the reimbursement.
     */
    static PaymentBreakdown breakdown(BigDecimal claimed, Collection<ExpenseLineItem> lines,
                                      Collection<CashAdvanceAdjustment> adjustments, BigDecimal toPay) {
        BigDecimal gross = claimed != null ? claimed : BigDecimal.ZERO;
        java.util.List<ExpenseLineItem> card = lines == null ? java.util.List.of() : lines.stream()
                .filter(l -> l.getEmployeePaymentMethod() == com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD)
                .toList();
        BigDecimal companyCard = sum(card, ExpenseLineItem::getBaseAmount);
        BigDecimal advance = adjustments == null ? BigDecimal.ZERO : adjustments.stream()
                .filter(CashAdvanceAdjustment::isActive)
                .filter(CashAdvanceAdjustment::countsForReport)
                .map(CashAdvanceAdjustment::getAdjustedAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // The advance can never take more than what is left after the company-card lines.
        BigDecimal afterCard = gross.subtract(companyCard).max(BigDecimal.ZERO);
        advance = advance.min(afterCard);
        BigDecimal pay = toPay != null ? toPay : BigDecimal.ZERO;
        BigDecimal beforeWriteOff = afterCard.subtract(advance).max(BigDecimal.ZERO);
        BigDecimal writtenOff = pay.signum() == 0 && beforeWriteOff.signum() > 0 && beforeWriteOff.compareTo(WRITE_OFF_BELOW) < 0
                ? beforeWriteOff : BigDecimal.ZERO;
        BigDecimal other = beforeWriteOff.subtract(writtenOff).subtract(pay);
        return new PaymentBreakdown(gross, companyCard, card.size(), advance, writtenOff, other, pay);
    }

    /** Sum of a nullable line amount over lines (e.g. base tax). */
    static BigDecimal sum(Collection<ExpenseLineItem> lines, java.util.function.Function<ExpenseLineItem, BigDecimal> amount) {
        return lines == null ? BigDecimal.ZERO : lines.stream()
                .map(amount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
