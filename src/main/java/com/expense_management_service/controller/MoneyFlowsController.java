package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.response.MoneyFlowsResponse;
import com.expense_management_service.service.impl.MoneyFlowsService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** Finance dashboard: cost center budget, cash advances, direct expenses (+ supplementary) and corporate cards. */
@RestController
@RequiredArgsConstructor
public class MoneyFlowsController {

    private final MoneyFlowsService moneyFlowsService;

    @GetMapping("/xms/finance/money-flows")
    @PreAuthorize("hasAnyRole('FINANCE','FINANCE_EXECUTIVE','ADMIN','SUPER_ADMIN')")
    public ApiResponse<MoneyFlowsResponse> flows(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(moneyFlowsService.flows(from, to));
    }
}
