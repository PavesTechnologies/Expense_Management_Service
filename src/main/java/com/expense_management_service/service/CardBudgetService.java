package com.expense_management_service.service;

import com.expense_management_service.dto.request.CardBudgetRequest;
import com.expense_management_service.dto.response.CardBudgetResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Corporate card budgets: one per cost center and fiscal year, separate from the cost center budget (which covers only
 * cash advances and direct expenses). Tracking only: nothing is ever blocked for going over a card budget.
 */
public interface CardBudgetService {

    /**
     * Every card budget of the fiscal year (default: the current one) with its usage, plus one NO_BUDGET row for each
     * cost center that has card activity (open limits or spend) in that year but no card budget.
     */
    List<CardBudgetResponse> list(String fiscalYear);

    CardBudgetResponse get(UUID budgetId);

    CardBudgetResponse create(CardBudgetRequest request);

    CardBudgetResponse update(UUID budgetId, CardBudgetRequest request);

    void delete(UUID budgetId);

    /**
     * A warning for the person assigning a card, or null when the new limit fits. Call it BEFORE the new assignment is
     * saved (once saved, its limit is already counted as committed). Never throws for over-budget.
     *
     * @param costCenterId the cost center whose card budget the card uses (card request's, else the card's); null gives
     *                     a "not tracked" warning
     * @param onDate       the assignment's start date: picks the fiscal year (today when null)
     * @param newLimit     the spending limit being given (null or 0 = no limit: only the no-budget / already-over checks)
     */
    String assignmentWarning(UUID costCenterId, LocalDate onDate, BigDecimal newLimit);
}
