package com.expense_management_service.service;

import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse;
import com.expense_management_service.dto.response.OverviewDepartmentListResponse;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The expense (XMS) slice of the Finance Management "Financial Overview" dashboard: period- and
 * department-filtered aggregates, as opposed to {@link DashboardService}'s fixed, role-shaped
 * windows. Read-only. Covers XMS data only - AP and AR figures on that page come from their own
 * services.
 */
public interface FinanceOverviewService {

    /**
     * Expense metrics for {@code [from, to]} plus the equal-length window immediately before it.
     *
     * @param departmentUuid restrict to one department, or null for all
     */
    FinanceOverviewExpensesResponse expenses(LocalDate from, LocalDate to, UUID departmentUuid);

    /**
     * Departments the claims in {@code [from, to]} roll up to, for the filter dropdown.
     *
     * @param includeEmpty also list Employee Onboarding departments with no claims in the window
     */
    OverviewDepartmentListResponse departments(LocalDate from, LocalDate to, boolean includeEmpty);
}
