package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CardIssuingBankRequest;
import com.expense_management_service.dto.response.CardIssuingBankResponse;
import com.expense_management_service.service.CardIssuingBankService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Bank master for corporate cards. Finance Executive reads it to onboard cards. */
@RestController
@RequestMapping("/xms/admin/card-banks")
@RequiredArgsConstructor
public class CardIssuingBankController {

    private final CardIssuingBankService bankService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CardIssuingBankResponse>> list(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResponse.success(bankService.list(activeOnly));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CardIssuingBankResponse> create(@Valid @RequestBody CardIssuingBankRequest request) {
        return ApiResponse.success("Bank added", bankService.create(request));
    }

    @PutMapping("/{bankId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CardIssuingBankResponse> update(@PathVariable UUID bankId, @Valid @RequestBody CardIssuingBankRequest request) {
        return ApiResponse.success("Bank updated", bankService.update(bankId, request));
    }

    @PatchMapping("/{bankId}/active")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CardIssuingBankResponse> setActive(@PathVariable UUID bankId, @RequestParam boolean value) {
        return ApiResponse.success(value ? "Bank activated" : "Bank deactivated", bankService.setActive(bankId, value));
    }

    @DeleteMapping("/{bankId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<Void> delete(@PathVariable UUID bankId) {
        bankService.delete(bankId);
        return ApiResponse.success("Bank deleted", null);
    }
}
