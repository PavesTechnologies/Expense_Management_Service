package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.service.CorporateCardService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Read-only card views for employees (their own cards) and managers (cards their team holds). */
@RestController
@RequiredArgsConstructor
public class EmployeeCorporateCardController {

    private final CorporateCardService corporateCardService;

    /**
     * The caller's cards (or, with {@code reportId}, the report owner's). With {@code date}, each card says whether it
     * can be chosen on an expense of that date.
     */
    @GetMapping("/xms/employee/corporate-cards")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<EmployeeCorporateCardResponse>> myCards(
            @RequestParam(required = false) UUID reportId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResponse.success(corporateCardService.myCards(reportId, date));
    }

    @GetMapping("/xms/manager/corporate-cards")
    @PreAuthorize("hasRole('MANAGER')")
    public ApiResponse<List<CorporateCardResponse>> teamCards() {
        return ApiResponse.success(corporateCardService.teamCards());
    }
}
