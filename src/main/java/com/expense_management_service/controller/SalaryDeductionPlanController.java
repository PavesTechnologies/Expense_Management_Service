package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.SalaryDeductionCancelRequest;
import com.expense_management_service.dto.request.SalaryDeductionPlanRequest;
import com.expense_management_service.dto.response.SalaryDeductionPlanResponse;
import com.expense_management_service.service.impl.SalaryDeductionPlanService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Installment recovery through salary. Finance sets up the months once; each month's request is raised automatically
 * when its payroll month comes, and Finance records Payroll's result per request as for a single deduction.
 */
@RestController
@RequiredArgsConstructor
public class SalaryDeductionPlanController {

    private final SalaryDeductionPlanService planService;

    @GetMapping("/xms/finance/salary-deductions/plan-settings")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<Map<String, Object>> settings() {
        return ApiResponse.success(Map.of("maxInstallments", planService.maxInstallments()));
    }

    @GetMapping("/xms/finance/salary-deductions/cash-advances/{advanceId}/plan")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<SalaryDeductionPlanResponse> latest(@PathVariable UUID advanceId) {
        return ApiResponse.success(planService.latestForAdvance(advanceId).orElse(null));
    }

    @PostMapping("/xms/finance/salary-deductions/cash-advances/{advanceId}/plan")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SalaryDeductionPlanResponse> create(@PathVariable UUID advanceId,
                                                           @RequestBody SalaryDeductionPlanRequest request) {
        List<SalaryDeductionPlanService.MonthInput> months = request.months() == null ? List.of()
                : request.months().stream().map(m -> new SalaryDeductionPlanService.MonthInput(m.payrollMonth(), m.amount())).toList();
        return ApiResponse.success("Installment plan created", planService.create(advanceId, months));
    }

    @PostMapping("/xms/finance/salary-deductions/plans/{planId}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<SalaryDeductionPlanResponse> cancel(@PathVariable UUID planId,
                                                           @RequestBody SalaryDeductionCancelRequest request) {
        return ApiResponse.success("Installment plan cancelled", planService.cancel(planId, request.reason()));
    }

    /** The employee's read-only view of the schedule on their own advance. */
    @GetMapping("/xms/employee/cash-advances/{advanceId}/deduction-plan")
    public ApiResponse<SalaryDeductionPlanResponse> mine(@PathVariable UUID advanceId) {
        return ApiResponse.success(planService.latestForMyAdvance(advanceId).orElse(null));
    }
}
