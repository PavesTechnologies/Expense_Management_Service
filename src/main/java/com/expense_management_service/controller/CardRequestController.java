package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CardRecoveryRequest;
import com.expense_management_service.dto.response.CardFlowSummaryResponse;
import com.expense_management_service.dto.response.CardRequestResponse;
import com.expense_management_service.enums.CardRequestStatus;
import com.expense_management_service.service.impl.CardRequestService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Company card requests as their own flow (never cash advances): the employee's requests, Finance's list, overspend
 * recovery and the card flow summary. Making, approving, declining and assigning a request stay on the existing
 * corporate card endpoints.
 */
@RestController
@RequiredArgsConstructor
public class CardRequestController {

    private final CardRequestService cardRequestService;

    @GetMapping("/xms/employee/card-requests")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CardRequestResponse>> mine() {
        return ApiResponse.success(cardRequestService.mine());
    }

    @GetMapping("/xms/employee/card-requests/{requestId}")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CardRequestResponse> get(@PathVariable UUID requestId) {
        return ApiResponse.success(cardRequestService.get(requestId));
    }

    @PostMapping("/xms/employee/card-requests/{requestId}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CardRequestResponse> cancel(@PathVariable UUID requestId, @RequestBody(required = false) Map<String, String> body) {
        return ApiResponse.success("Card request withdrawn", cardRequestService.cancel(requestId, body != null ? body.get("reason") : null));
    }

    @GetMapping("/xms/finance/card-requests")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CardRequestResponse>> list(@RequestParam(required = false) Set<CardRequestStatus> status) {
        return ApiResponse.success(cardRequestService.list(status));
    }

    @PostMapping("/xms/finance/card-requests/{requestId}/recoveries")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CardRequestResponse> recordRecovery(@PathVariable UUID requestId, @Valid @RequestBody CardRecoveryRequest request) {
        return ApiResponse.success("Overspend recovery recorded", cardRequestService.recordRecovery(requestId, request));
    }

    @GetMapping("/xms/finance/card-requests/summary")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CardFlowSummaryResponse> summary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(cardRequestService.summary(from, to));
    }
}
