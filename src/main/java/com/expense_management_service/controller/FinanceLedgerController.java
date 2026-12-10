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

@Tag(name = "Finance Ledger", description = "Money paid to and returned by every employee, with who recorded each payment")
@RestController
@RequestMapping("/xms/finance/ledger")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
public class FinanceLedgerController {

    private final EmployeeLedgerService employeeLedgerService;

    @Operation(summary = "Ledger of all employees (or one, with employeeId), oldest first, with opening, running and closing balance")
    @GetMapping
    public ApiResponse<EmployeeLedgerResponse> teamLedger(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String employeeId) {
        return ApiResponse.success(employeeLedgerService.teamLedger(from, to, employeeId));
    }
}
