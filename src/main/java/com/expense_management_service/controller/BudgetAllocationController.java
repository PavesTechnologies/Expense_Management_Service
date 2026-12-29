package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.BudgetAllocationRequest;
import com.expense_management_service.dto.response.BudgetAllocationResponse;
import com.expense_management_service.service.BudgetAllocationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Cost center budget split into liquid cash (cash advances + direct expenses) and reserve - for the Finance and Admin
 * dashboards. Company cards have their own budget: see {@link CardBudgetController}.
 */
@RestController
@RequestMapping("/xms/admin/budget-allocations")
@RequiredArgsConstructor
public class BudgetAllocationController {

    private final BudgetAllocationService allocationService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<BudgetAllocationResponse>> list(@RequestParam(required = false) String fiscalYear) {
        return ApiResponse.success(allocationService.list(fiscalYear));
    }

    @GetMapping("/defaults")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<BudgetAllocationResponse.DefaultSplit> defaults() {
        return ApiResponse.success(allocationService.defaults());
    }

    @PutMapping("/{budgetId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<BudgetAllocationResponse> update(@PathVariable UUID budgetId, @Valid @RequestBody BudgetAllocationRequest request) {
        return ApiResponse.success("Budget split saved", allocationService.update(budgetId, request));
    }
}
