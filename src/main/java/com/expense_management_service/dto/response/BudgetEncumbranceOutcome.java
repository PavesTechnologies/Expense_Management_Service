package com.expense_management_service.dto.response;

import java.util.List;

/**
 * Result of one {@code BudgetEncumbranceService.validateAndEncumber} call - the created encumbrances, any non-blocking
 * warnings, and the cost centers whose budget the report's company card spend went over (only when that was allowed).
 */
public record BudgetEncumbranceOutcome(
        List<BudgetEncumbranceResponse> encumbrances,
        List<BudgetWarning> warnings,
        List<CardOverBudget> cardOverBudget
) {
    public BudgetEncumbranceOutcome(List<BudgetEncumbranceResponse> encumbrances, List<BudgetWarning> warnings) {
        this(encumbrances, warnings, List.of());
    }
}
