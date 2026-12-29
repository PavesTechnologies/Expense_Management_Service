package com.expense_management_service.service;

import com.expense_management_service.dto.request.BudgetAllocationRequest;
import com.expense_management_service.dto.response.BudgetAllocationResponse;

import java.util.List;
import java.util.UUID;

/**
 * Divides cost center budgets into liquid cash and a reserve, and tracks each share. Company cards are not funded from
 * the cost center budget: they have their own card budget ({@link CardBudgetService}).
 */
public interface BudgetAllocationService {

    /** Every budget (optionally one fiscal year) with its split and usage. */
    List<BudgetAllocationResponse> list(String fiscalYear);

    BudgetAllocationResponse.DefaultSplit defaults();

    /** Saves a budget's split; the three percentages must add up to 100. */
    BudgetAllocationResponse update(UUID budgetId, BudgetAllocationRequest request);
}
