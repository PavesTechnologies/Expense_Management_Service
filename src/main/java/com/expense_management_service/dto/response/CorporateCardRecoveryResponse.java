package com.expense_management_service.dto.response;

import java.math.BigDecimal;

/**
 * What happened to the spend above a card issue's spending limit (base currency). Only for an issue given for a company
 * card request, since that is what salary deduction and Finance's bypass settle against.
 *
 * <pre>
 *   overBy    = max(0, spent - spendLimit)
 *   stillOwed = max(0, overBy - salaryDeducted - waived - repaid)
 * </pre>
 *
 * When one request was given several cards, its recoveries are shared between them in proportion to each one's overBy.
 *
 * @param salaryDeducted recovered through payroll (amount Payroll actually deducted)
 * @param waived         bypassed by Finance: the company bears it
 * @param repaid         paid back by the employee another way (cash, bank transfer, UPI)
 * @param sentToPayroll  asked of Payroll and not yet recorded as deducted
 * @param stillOwed      not recovered yet
 */
public record CorporateCardRecoveryResponse(
        BigDecimal overBy,
        BigDecimal salaryDeducted,
        BigDecimal waived,
        BigDecimal repaid,
        BigDecimal sentToPayroll,
        BigDecimal stillOwed
) {
}
