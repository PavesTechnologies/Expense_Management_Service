package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The expense slice of the Financial Overview dashboard, for one period and (optionally) one
 * department. {@code previous} holds the same metrics for the immediately preceding window of equal
 * length, so the frontend can render the "% vs previous period" comparison without a second call.
 * <p>
 * All amounts are in {@code baseCurrencyCode}, summed from line items' {@code baseAmount}: report
 * totals are in each report's own currency and cannot be added together.
 *
 * @param departmentUuid the filter that was applied, or null for all departments
 * @param monthly        one point per month for the dashboard's trend chart: at least six months,
 *                       always ending with {@code to}'s month, longer when the selected range is
 * @param budgets        cost-center budgets rolled up per department - always every department,
 *                       ignoring the department filter, so the budget card can list them all
 * @param attention      open claims that need someone to act, oldest first
 */
public record FinanceOverviewExpensesResponse(
        LocalDate from,
        LocalDate to,
        LocalDate previousFrom,
        LocalDate previousTo,
        UUID departmentUuid,
        String departmentName,
        String baseCurrencyCode,
        ExpenseMetrics current,
        ExpenseMetrics previous,
        List<MonthPoint> monthly,
        List<CategorySlice> categories,
        List<DepartmentBudget> budgets,
        List<AttentionItem> attention
) {

    /**
     * Claims are counted by submission date inside the window; drafts and cancelled reports are
     * excluded entirely (they are not spend).
     *
     * @param total                  approved + pending spend - what the dashboard shows as "Total expenses"
     * @param reimbursedCash         cash actually paid out inside the window, by payment-completion date
     *                               (not by submission date, unlike every other figure here)
     * @param pendingAmount          claims still awaiting a decision now, whenever they were submitted
     * @param violations             claims in the window carrying at least one policy violation
     */
    public record ExpenseMetrics(
            BigDecimal total,
            long claimCount,
            BigDecimal approved,
            long approvedCount,
            BigDecimal pending,
            long pendingClaimCount,
            BigDecimal rejected,
            long rejectedCount,
            BigDecimal reimbursed,
            long reimbursedCount,
            BigDecimal awaitingReimbursement,
            long awaitingCount,
            BigDecimal reimbursedCash,
            BigDecimal pendingAmount,
            long pendingCount,
            long violations
    ) {
    }

    /**
     * One month of the trend chart.
     *
     * @param period         "YYYY-MM"
     * @param label          short month name, e.g. "Nov"
     * @param reimbursedCash cash paid out that month, by payment-completion date
     */
    public record MonthPoint(String period, String label, BigDecimal approved, BigDecimal pending,
                             BigDecimal reimbursedCash) {
    }

    /** @param lineCount number of line items, not reports - one report can span several categories. */
    public record CategorySlice(UUID categoryId, String categoryName, long lineCount, BigDecimal amount) {
    }

    public record DepartmentBudget(
            UUID departmentUuid,
            String departmentName,
            String fiscalYear,
            BigDecimal budgetAmount,
            BigDecimal usedAmount
    ) {
    }

    /** @param kind what the claim is waiting on: "Manager approval", "Finance verification" or "Reimbursement". */
    public record AttentionItem(
            UUID reportId,
            String reportNumber,
            String title,
            String employeeId,
            String status,
            String kind,
            BigDecimal amount,
            LocalDateTime waitingSince,
            long ageDays
    ) {
    }
}
