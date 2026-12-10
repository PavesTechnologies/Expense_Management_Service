package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CarryForwardDecisionRequest;
import com.expense_management_service.dto.request.CashAdvanceCarryForwardRequest;
import com.expense_management_service.dto.response.CashAdvanceCarryForwardResponse;
import com.expense_management_service.service.impl.CashAdvanceCarryForwardService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import com.expense_management_service.dto.request.CarryForwardReadyRequest;
import com.expense_management_service.dto.response.CarryForwardReadyResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Carry-forward of a cash advance's unspent balance to another advance. Proposal is open to the employee and Finance;
 * approval and rejection are open to the source advance's manager and Finance; reversal is Finance only. The server
 * refuses approval by the requester and approval by anyone other than the source's manager or Finance.
 * The feature is on by default; the server setting {@code expense.carry-forward.enabled=false} turns it off.
 */
@RestController
@RequestMapping("/xms/cash-advance-carry-forwards")
@RequiredArgsConstructor
public class CashAdvanceCarryForwardController {

    private final CashAdvanceCarryForwardService carryForwardService;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE','GENERAL')")
    public ApiResponse<CashAdvanceCarryForwardResponse> propose(@Valid @RequestBody CashAdvanceCarryForwardRequest request) {
        return ApiResponse.success("Carry-forward proposed", carryForwardService.propose(request));
    }

    @PostMapping("/ready")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE','GENERAL')")
    public ApiResponse<CarryForwardReadyResponse> markReady(@Valid @RequestBody CarryForwardReadyRequest request) {
        return ApiResponse.success("Carry-forward is ready",
                carryForwardService.markReady(request.advanceId(), request.amount(), request.reason()));
    }

    @GetMapping("/ready/{advanceId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE','GENERAL')")
    public ApiResponse<CarryForwardReadyResponse> ready(@PathVariable UUID advanceId) {
        return ApiResponse.success(carryForwardService.readyFor(advanceId));
    }

    @DeleteMapping("/ready/{advanceId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE','GENERAL')")
    public ApiResponse<CarryForwardReadyResponse> cancelReady(@PathVariable UUID advanceId,
                                                              @RequestParam(required = false) String reason) {
        return ApiResponse.success("Ready carry-forward cancelled", carryForwardService.cancelReady(advanceId, reason));
    }

    @PostMapping(value = "/{carryForwardId}/compensation", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('FINANCE_EXECUTIVE')")
    public ApiResponse<CashAdvanceCarryForwardResponse> proposeCompensation(@PathVariable UUID carryForwardId,
                                                                            @Valid @RequestBody CarryForwardDecisionRequest request) {
        return ApiResponse.success("Compensation proposed", carryForwardService.proposeCompensation(carryForwardId, request.reason()));
    }

    /** A second Finance executive approves a compensation. The proposer cannot approve their own. */
    @PostMapping(value = "/compensations/{compensationId}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('FINANCE_EXECUTIVE')")
    public ApiResponse<CashAdvanceCarryForwardResponse> approveCompensation(@PathVariable UUID compensationId,
                                                                            @Valid @RequestBody CarryForwardDecisionRequest request) {
        return ApiResponse.success("Compensation approved", carryForwardService.approveCompensation(compensationId, request.reason()));
    }

    @GetMapping("/{carryForwardId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CashAdvanceCarryForwardResponse> get(@PathVariable UUID carryForwardId) {
        return ApiResponse.success(carryForwardService.get(carryForwardId));
    }

    @PostMapping(value = "/{carryForwardId}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE','MANAGER')")
    public ApiResponse<CashAdvanceCarryForwardResponse> approve(@PathVariable UUID carryForwardId,
                                                                @Valid @RequestBody CarryForwardDecisionRequest request) {
        return ApiResponse.success("Carry-forward approved and applied", carryForwardService.approve(carryForwardId, request));
    }

    @PostMapping(value = "/{carryForwardId}/reject", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE','MANAGER')")
    public ApiResponse<CashAdvanceCarryForwardResponse> reject(@PathVariable UUID carryForwardId,
                                                               @Valid @RequestBody CarryForwardDecisionRequest request) {
        return ApiResponse.success("Carry-forward rejected", carryForwardService.reject(carryForwardId, request));
    }

    @PostMapping(value = "/{carryForwardId}/reverse", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CashAdvanceCarryForwardResponse> reverse(@PathVariable UUID carryForwardId,
                                                                @Valid @RequestBody CarryForwardDecisionRequest request) {
        return ApiResponse.success("Carry-forward reversed", carryForwardService.reverse(carryForwardId, request));
    }
}
