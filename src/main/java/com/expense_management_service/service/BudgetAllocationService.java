package com.expense_management_service.service;

import com.expense_management_service.dto.request.BudgetAllocationRequest;
import com.expense_management_service.dto.response.BudgetAllocationResponse;

import java.util.List;
import java.util.UUID;

/** Divides cost center budgets into company cards, liquid cash and a reserve, and tracks each share. */
public interface BudgetAllocationService {

    /** Every budget (optionally one fiscal year) with its split and usage. */
    List<BudgetAllocationResponse> list(String fiscalYear);

    BudgetAllocationResponse.DefaultSplit defaults();

    /** Saves a budget's split; the three percentages must add up to 100. */
    BudgetAllocationResponse update(UUID budgetId, BudgetAllocationRequest request);

    /**
     * Hands the budget's cards share out as credit limits of the cost center's active cards. The limits of all its
     * active cards together may not exceed the cards share.
     */
    BudgetAllocationResponse allocateCardLimits(UUID budgetId, com.expense_management_service.dto.request.CardLimitAllocationRequest request);
}
