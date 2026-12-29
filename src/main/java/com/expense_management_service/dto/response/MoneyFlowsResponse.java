package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * The company's three money flows over [from, to], each tracked on its own (base currency):
 * <ol>
 *   <li>Cost center budget, spent only by cash advances and direct expenses (supplementary claims are part of direct
 *       expenses, shown as their own component).</li>
 *   <li>Cash advances: requested, approved, paid out, then used, deducted from salary, refunded, carried forward or
 *       still outstanding.</li>
 *   <li>Corporate cards: an entirely separate flow, from the card budget to the cards requested, the limits approved,
 *       the spend on the cards, overspend and its recovery.</li>
 * </ol>
 */
public record MoneyFlowsResponse(
        String baseCurrencyCode,
        String fiscalYear,
        LocalDate from,
        LocalDate to,
        CostCenterBudget costCenterBudget,
        EmployeeMoneyReportResponse.Advances advances,
        EmployeeMoneyReportResponse.Expenses directExpenses,
        Supplementary supplementary,
        Cards cards
) {

    /** The fiscal year's cost center budget: used by cash advances and direct expenses only, never by card spend. */
    public record CostCenterBudget(int costCenterCount, BigDecimal budget, BigDecimal used, BigDecimal reserved,
                                   BigDecimal available) {
    }

    /**
     * Supplementary claims (late extra expenses on an earlier report) submitted in the range.
     * claimed = inApproval + rejected + approved; approved = setOffAgainstAdvance + paid + due.
     */
    public record Supplementary(long count, BigDecimal claimed, BigDecimal inApproval, BigDecimal rejected,
                                BigDecimal approved, BigDecimal setOffAgainstAdvance, BigDecimal paid, BigDecimal due) {
    }

    /**
     * Corporate cards, separate from the cost center budget and from cash advances.
     *
     * @param budget              card budgets set for the fiscal year (all cost centers)
     * @param budgetedCostCenters cost centers with a card budget
     * @param requests            card requests made in the range
     * @param requested           amount employees asked for on those requests
     * @param approvedLimit       spending limits Finance approved on them (the cards' limits)
     * @param waiting             requests still waiting for the manager or Finance (now)
     * @param cardsOut            cards with employees now
     * @param limitsOpen          spending limits on the cards out now
     * @param spent               charged on company cards in the range
     * @param overspend           spend above the approved limit, on the requests made in the range
     * @param recovered           overspend recovered in the range (salary deduction, repayment or approved)
     * @param overspendOpen       overspend still to recover (now)
     * @param settlementPending   requests whose cards are back with overspend still open (now)
     */
    public record Cards(BigDecimal budget, int budgetedCostCenters, long requests, BigDecimal requested,
                        BigDecimal approvedLimit, long waiting, long cardsOut, BigDecimal limitsOpen, BigDecimal spent,
                        BigDecimal overspend, BigDecimal recovered, BigDecimal overspendOpen, long settlementPending) {
    }
}
