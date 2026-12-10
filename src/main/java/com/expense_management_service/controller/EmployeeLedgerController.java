package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.response.EmployeeLedgerResponse;
import com.expense_management_service.service.EmployeeLedgerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@Tag(name = "Employee Ledger", description = "The signed-in employee's money in and out: advances, reimbursements, repayments")
@RestController
@RequestMapping("/xms/employee/ledger")
@RequiredArgsConstructor
public class EmployeeLedgerController {

    private final EmployeeLedgerService employeeLedgerService;

    @Operation(summary = "The caller's ledger, oldest first, with opening, running and closing balance")
    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<EmployeeLedgerResponse> myLedger(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(employeeLedgerService.myLedger(from, to));
    }
}
