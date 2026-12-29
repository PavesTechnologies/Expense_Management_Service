package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse;
import com.expense_management_service.dto.response.OverviewDepartmentListResponse;
import com.expense_management_service.service.FinanceOverviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The expense slice of the Finance Management "Financial Overview" dashboard
 * (frontend route {@code /finance/dashboard}), filtered by the period and department chosen there.
 * XMS data only - the AP and AR figures on that page come from their own services.
 * <p>
 * Distinct from {@link DashboardController}, which serves the XMS module's own role dashboards over
 * fixed windows and takes no filters.
 */
@RestController
@RequestMapping("/xms/finance/overview")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('FINANCE','FINANCE_EXECUTIVE','ADMIN')")
public class FinanceOverviewController {

    /** A year of claims is plenty for one dashboard call; wider ranges belong in reporting. */
    private static final long MAX_RANGE_DAYS = 366;

    private final FinanceOverviewService financeOverviewService;

    /**
     * Expense metrics for the selected period, with the equal-length previous period for comparison.
     *
     * @param departmentId Employee Onboarding department UUID; omit for all departments
     */
    @GetMapping("/expenses")
    public ApiResponse<FinanceOverviewExpensesResponse> expenses(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID departmentId) {
        validateRange(from, to);
        return ApiResponse.success(financeOverviewService.expenses(from, to, departmentId));
    }

    /**
     * Departments the claims in the selected period roll up to, for the filter dropdown.
     *
     * @param includeEmpty list every Employee Onboarding department, including those with no claims
     */
    @GetMapping("/departments")
    public ApiResponse<OverviewDepartmentListResponse> departments(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "false") boolean includeEmpty) {
        validateRange(from, to);
        return ApiResponse.success(financeOverviewService.departments(from, to, includeEmpty));
    }

    private void validateRange(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new BusinessRuleViolationException("'to' must not be before 'from'");
        }
        if (from.plusDays(MAX_RANGE_DAYS).isBefore(to)) {
            throw new BusinessRuleViolationException("Date range must not exceed " + MAX_RANGE_DAYS + " days");
        }
    }
}
