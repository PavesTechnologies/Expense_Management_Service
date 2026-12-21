package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CardNetworkRequest;
import com.expense_management_service.dto.response.CardNetworkResponse;
import com.expense_management_service.service.CardNetworkService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Card network master. Finance Executive reads it to onboard cards. */
@RestController
@RequestMapping("/xms/admin/card-networks")
@RequiredArgsConstructor
public class CardNetworkController {

    private final CardNetworkService networkService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CardNetworkResponse>> list(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResponse.success(networkService.list(activeOnly));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CardNetworkResponse> create(@Valid @RequestBody CardNetworkRequest request) {
        return ApiResponse.success("Network added", networkService.create(request));
    }

    @PutMapping("/{networkId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CardNetworkResponse> update(@PathVariable UUID networkId, @Valid @RequestBody CardNetworkRequest request) {
        return ApiResponse.success("Network updated", networkService.update(networkId, request));
    }

    @PatchMapping("/{networkId}/active")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CardNetworkResponse> setActive(@PathVariable UUID networkId, @RequestParam boolean value) {
        return ApiResponse.success(value ? "Network activated" : "Network deactivated", networkService.setActive(networkId, value));
    }

    @DeleteMapping("/{networkId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<Void> delete(@PathVariable UUID networkId) {
        networkService.delete(networkId);
        return ApiResponse.success("Network deleted", null);
    }
}
