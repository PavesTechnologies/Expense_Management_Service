package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CorporateCardAssignRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.request.CorporateCardRequestDecision;
import com.expense_management_service.dto.request.CorporateCardSpendLimitRequest;
import com.expense_management_service.dto.request.CorporateCardStatusRequest;
import com.expense_management_service.dto.request.CorporateCardTripLinkRequest;
import com.expense_management_service.dto.request.CorporateCardUnassignRequest;
import com.expense_management_service.dto.response.CorporateCardAssignmentResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.dto.response.CorporateCardPendingRequest;
import com.expense_management_service.dto.response.CorporateCardPlannedTripResponse;
import com.expense_management_service.service.CorporateCardService;
import com.expense_management_service.service.CorporateCardTripRequestService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Corporate card master and assignment. Admin and Finance manage cards. Finance Executive may add, edit, issue, return,
 * hotlist and reactivate them, but not cancel or delete them.
 * Employees never call this controller: they use {@code EmployeeCorporateCardController}.
 */
@RestController
@RequestMapping("/xms/admin/corporate-cards")
@RequiredArgsConstructor
public class CorporateCardController {

    private final CorporateCardService corporateCardService;
    private final CorporateCardTripRequestService tripRequestService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardResponse> create(@Valid @RequestBody CorporateCardRequest request) {
        return ApiResponse.success("Corporate card added", corporateCardService.create(request));
    }

    @PutMapping("/{cardId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardResponse> update(@PathVariable UUID cardId, @Valid @RequestBody CorporateCardRequest request) {
        return ApiResponse.success("Corporate card updated", corporateCardService.update(cardId, request));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardResponse>> getAll() {
        return ApiResponse.success(corporateCardService.getAll());
    }

    @GetMapping("/{cardId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardResponse> getById(@PathVariable UUID cardId) {
        return ApiResponse.success(corporateCardService.getById(cardId));
    }

    @DeleteMapping("/{cardId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public void delete(@PathVariable UUID cardId) {
        corporateCardService.delete(cardId);
    }

    /**
     * Hotlist (BLOCKED) or reactivate (ACTIVE): Finance Executive too, so a lost card can be blocked at once.
     * Cancelling (CLOSED) is final and stays with Admin and Finance.
     */
    @PutMapping("/{cardId}/status")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE') or (hasRole('FINANCE_EXECUTIVE')"
            + " and #request.status() != T(com.expense_management_service.enums.CorporateCardStatus).CLOSED)")
    public ApiResponse<CorporateCardResponse> changeStatus(@PathVariable UUID cardId,
                                                           @Valid @RequestBody CorporateCardStatusRequest request) {
        return ApiResponse.success("Card status changed", corporateCardService.changeStatus(cardId, request));
    }

    @PostMapping("/{cardId}/assign")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardAssignmentResponse> assign(@PathVariable UUID cardId,
                                                               @Valid @RequestBody CorporateCardAssignRequest request) {
        return ApiResponse.success("Card assigned", corporateCardService.assign(cardId, request));
    }

    @PostMapping("/{cardId}/unassign")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardAssignmentResponse> unassign(@PathVariable UUID cardId,
                                                                 @Valid @RequestBody(required = false) CorporateCardUnassignRequest request) {
        return ApiResponse.success("Card unassigned", corporateCardService.unassign(cardId, request));
    }

    /** Link the card's current holder to one of their trips, change it, or remove it (empty body / both ids null). */
    @PutMapping("/{cardId}/trip")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardResponse> linkTrip(@PathVariable UUID cardId,
                                                       @RequestBody(required = false) CorporateCardTripLinkRequest request) {
        boolean unlink = request == null || (request.tripReportId() == null && request.tripCashAdvanceId() == null);
        CorporateCardResponse card = unlink
                ? corporateCardService.linkTrip(cardId, null, null, request == null ? null : request.expectedReturnDate())
                : corporateCardService.linkTrip(cardId, request.tripReportId(), request.tripCashAdvanceId(), request.expectedReturnDate());
        return ApiResponse.success(unlink ? "Trip link removed" : "Card linked to the trip", card);
    }

    /** Change the spending limit of the card's current holding (null removes it); the holder is told why. */
    @PutMapping("/{cardId}/spend-limit")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardResponse> changeSpendLimit(@PathVariable UUID cardId,
                                                               @Valid @RequestBody CorporateCardSpendLimitRequest request) {
        return ApiResponse.success("Spending limit updated", corporateCardService.changeSpendLimit(cardId, request));
    }

    /** The employee's open trips (expense reports and cash advances) a card can be given for. */
    @GetMapping("/trip-options")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardTripResponse>> tripOptions(@RequestParam String employeeId) {
        return ApiResponse.success(corporateCardService.tripOptions(employeeId));
    }

    /** Employees' card requests still waiting for a card (no card assigned since, trip not ended or closed). */
    @GetMapping("/requests")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardPendingRequest>> pendingRequests() {
        return ApiResponse.success(tripRequestService.pendingRequests());
    }

    /** Every card request that reached Finance in the last 60 days: waiting, declined or given a card (with the card). */
    @GetMapping("/requests/history")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardPendingRequest>> requestHistory() {
        return ApiResponse.success(tripRequestService.financeRequestHistory());
    }

    /** Card requests still with the employees' reporting managers (read only for Finance: what is coming). */
    @GetMapping("/requests/awaiting-manager")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardPendingRequest>> awaitingManagerRequests() {
        return ApiResponse.success(tripRequestService.awaitingManagerRequests());
    }

    /** Decline a request the manager approved; the reason (required) is shown to the employee. */
    @PostMapping("/requests/{requestId}/decline")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardPendingRequest> declineRequest(@PathVariable UUID requestId,
                                                                   @Valid @RequestBody CorporateCardRequestDecision decision) {
        return ApiResponse.success("Card request declined", tripRequestService.financeDecline(requestId, decision.note()));
    }

    /** An employee's upcoming-trip card request, opened from Finance's notification. */
    @GetMapping("/requests/{requestId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardPlannedTripResponse> cardRequest(@PathVariable UUID requestId) {
        return ApiResponse.success(tripRequestService.plannedRequest(requestId));
    }

    @GetMapping("/{cardId}/assignments")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardAssignmentResponse>> history(@PathVariable UUID cardId) {
        return ApiResponse.success(corporateCardService.history(cardId));
    }

    @GetMapping("/assignments/{assignmentId}/transactions")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<com.expense_management_service.dto.response.CorporateCardTransactionsResponse> transactions(
            @PathVariable UUID assignmentId) {
        return ApiResponse.success(corporateCardService.transactions(assignmentId));
    }
}
