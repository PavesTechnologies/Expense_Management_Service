package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One cost center's corporate card budget for a fiscal year and what the cards have used of it. All amounts are in the
 * organization base currency, 2 decimals.
 *
 * @param budgetId         null when the cost center has card activity but no card budget ({@code status = NO_BUDGET})
 * @param amount           the card budget (null when NO_BUDGET)
 * @param warningPercent   WARN from this usage percentage (null when NO_BUDGET)
 * @param committed        spending limits of the cards out right now (current assignments) attributed to the cost
 *                         center and given in this fiscal year
 * @param committedUnspent per current assignment, its limit less what was already charged on it (never negative), summed
 * @param spent            company card spend attributed to the cost center on this fiscal year's submitted reports
 * @param available        {@code amount - spent - committedUnspent}; may be negative when over (null when NO_BUDGET)
 * @param usedPercent      {@code (spent + committedUnspent) / amount * 100}, 1 decimal (null when amount is 0 or NO_BUDGET)
 * @param status           OK, WARN, OVER or NO_BUDGET
 * @param activeCards      number of current assignments counted in {@code committed}
 */
public record CardBudgetResponse(
        UUID budgetId,
        UUID costCenterId,
        String costCenterCode,
        String costCenterName,
        String fiscalYear,
        BigDecimal amount,
        BigDecimal warningPercent,
        BigDecimal committed,
        BigDecimal committedUnspent,
        BigDecimal spent,
        BigDecimal available,
        BigDecimal usedPercent,
        String status,
        int activeCards,
        String notes,
        String createdBy,
        LocalDateTime createdAt,
        String updatedBy,
        LocalDateTime updatedAt
) {
    public static final String OK = "OK";
    public static final String WARN = "WARN";
    public static final String OVER = "OVER";
    public static final String NO_BUDGET = "NO_BUDGET";
}
