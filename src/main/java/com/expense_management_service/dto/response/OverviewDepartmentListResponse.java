package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Departments that expense claims in {@code [from, to]} roll up to, for the Financial Overview
 * department filter. Department master data is owned by Employee Onboarding - XMS stores only
 * {@code CostCenter.departmentUuid} / {@code EmployeeCache.departmentUuid} and resolves names
 * through {@code DepartmentClient}, so the frontend filters by UUID, never by name.
 *
 * @param totalClaimCount the "All departments" row: unfiltered counts for the same window
 * @param departments     ordered by amount, highest first; the Unassigned bucket always last
 */
public record OverviewDepartmentListResponse(
        LocalDate from,
        LocalDate to,
        String baseCurrencyCode,
        long totalClaimCount,
        BigDecimal totalAmount,
        List<OverviewDepartment> departments
) {

    /**
     * @param departmentUuid     null for the "Unassigned" bucket - claims whose cost center carries no
     *                           department and whose employee has none cached
     * @param activeInOnboarding false when Employee Onboarding no longer returns this department but
     *                           claims still reference it; shown anyway so the figures reconcile
     */
    public record OverviewDepartment(
            UUID departmentUuid,
            String departmentName,
            boolean activeInOnboarding,
            long claimCount,
            BigDecimal totalAmount
    ) {
    }
}
