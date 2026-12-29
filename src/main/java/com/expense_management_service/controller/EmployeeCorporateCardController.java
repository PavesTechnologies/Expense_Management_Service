package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CorporateCardHandBackRequest;
import com.expense_management_service.dto.request.CorporateCardPlannedTripRequest;
import com.expense_management_service.dto.request.CorporateCardRequestDecision;
import com.expense_management_service.dto.request.CorporateCardTripRequest;
import com.expense_management_service.dto.response.CorporateCardPendingRequest;
import com.expense_management_service.dto.response.CorporateCardPlannedTripResponse;
import com.expense_management_service.dto.response.CorporateCardRequestDetails;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.CorporateCardTripRequestStatus;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.dto.response.CorporateCardLimitResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.service.CashAdvanceService;
import com.expense_management_service.service.CorporateCardService;
import com.expense_management_service.service.CorporateCardTripRequestService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Card views and requests for employees (their own cards) and managers (cards their team holds, card requests to approve). */
@RestController
@RequiredArgsConstructor
public class EmployeeCorporateCardController {

    private final CorporateCardService corporateCardService;
    private final CorporateCardTripRequestService tripRequestService;
    private final CashAdvanceService cashAdvanceService;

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

    /**
     * How much of each company card's spending limit an expense report has used. For the report owner, Admin/Finance,
     * the owner's reporting manager and the report's approvers. Over the limit is shown, never blocked.
     */
    @GetMapping("/xms/employee/corporate-cards/limits")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardLimitResponse>> limitsForReport(@RequestParam UUID reportId) {
        return ApiResponse.success(corporateCardService.limitsForReport(reportId));
    }

    /** The caller's own open cash advances (trip not ended) a card can be requested for. */
    @GetMapping("/xms/employee/corporate-cards/requests/advances")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardTripResponse>> requestableAdvances() {
        return ApiResponse.success(tripRequestService.myRequestableAdvances());
    }

    /** Whether the caller can ask Finance for a card for their trip ({@code EXPENSE_REPORT} or {@code CASH_ADVANCE}). */
    @GetMapping("/xms/employee/corporate-cards/requests")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardTripRequestStatus> requestStatus(@RequestParam String tripType, @RequestParam UUID tripId) {
        return ApiResponse.success(tripRequestService.status(tripType, tripId));
    }

    /**
     * The company card on a cash advance: request, manager decision, which card Finance assigned (limit, dates) and its
     * return. For whoever may open the advance (owner, its approvers, Finance, Admin): the advance is loaded first, which
     * refuses anyone else. Empty ({@code data: null}) when no card was asked for or given.
     */
    @GetMapping("/xms/employee/corporate-cards/advances/{advanceId}/history")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','FINANCE','FINANCE_EXECUTIVE','MANAGER') or (hasRole('REPORTING_MANAGER') and @cashAdvanceReviewAccess.isAssignedApprover(#advanceId))")
    public ApiResponse<CorporateCardTripRequestStatus> advanceCardHistory(@PathVariable UUID advanceId) {
        cashAdvanceService.getById(advanceId); // access check: same rule as opening the advance
        return ApiResponse.success(tripRequestService.advanceCardHistory(advanceId));
    }

    /** Ask Finance for a company card for one of the caller's own open trips. Finance is notified; nothing is assigned. */
    @PostMapping("/xms/employee/corporate-cards/requests")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardTripRequestStatus> requestCard(@Valid @RequestBody CorporateCardTripRequest request) {
        return ApiResponse.success("Company card request sent", tripRequestService.request(request));
    }

    /** Ask Finance for a card for an upcoming trip that has no expense report or cash advance yet. */
    @PostMapping("/xms/employee/corporate-cards/requests/planned")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardPlannedTripResponse> requestCardForUpcomingTrip(
            @Valid @RequestBody CorporateCardPlannedTripRequest request) {
        return ApiResponse.success("Company card request sent", tripRequestService.requestPlanned(request));
    }

    /** The caller's upcoming-trip card requests from the last 60 days, each saying whether a card was assigned. */
    @GetMapping("/xms/employee/corporate-cards/requests/planned")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardPlannedTripResponse>> myUpcomingTripRequests() {
        return ApiResponse.success(tripRequestService.myPlannedRequests());
    }

    /**
     * The caller tells Finance they handed back a card they hold. The card stays assigned until Finance confirms by
     * unassigning it; Finance is notified.
     */
    @PostMapping("/xms/employee/corporate-cards/{assignmentId}/handed-back")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<EmployeeCorporateCardResponse> reportHandedBack(
            @PathVariable UUID assignmentId,
            @Valid @RequestBody(required = false) CorporateCardHandBackRequest request) {
        return ApiResponse.success("Finance has been told you handed the card back",
                corporateCardService.reportHandedBack(assignmentId, request == null ? null : request.note()));
    }

    @GetMapping("/xms/manager/corporate-cards")
    @PreAuthorize("hasRole('MANAGER')")
    public ApiResponse<List<CorporateCardResponse>> teamCards() {
        return ApiResponse.success(corporateCardService.teamCards());
    }

    /**
     * Card requests from the caller's direct reports waiting for the caller's approval as their reporting manager.
     * Open to every role: who the reporting manager is comes from the employee data, not the login's roles, so the
     * service decides; for anyone else the list is empty.
     */
    @GetMapping("/xms/manager/corporate-cards/requests")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardPendingRequest>> requestsAwaitingMe() {
        return ApiResponse.success(tripRequestService.managerPendingRequests());
    }

    /**
     * Every card request from the caller's direct reports in the last 60 days, whatever its stage (including those
     * Finance has given a card). Empty for anyone who is nobody's reporting manager.
     */
    @GetMapping("/xms/manager/corporate-cards/requests/history")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardPendingRequest>> teamRequestHistory() {
        return ApiResponse.success(tripRequestService.managerRequestHistory());
    }

    /**
     * One card request on its own page (like a cash advance): the request, where it stands, the card Finance assigned
     * and every expense charged on that card. For the employee, their reporting manager, Finance and Admin (the service
     * checks who may see it).
     */
    @GetMapping("/xms/employee/corporate-cards/requests/{requestId}/details")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardRequestDetails> requestDetails(@PathVariable UUID requestId) {
        CorporateCardRequestDetails details = tripRequestService.details(requestId);
        return ApiResponse.success(details.assignmentId() == null
                ? details
                : details.withTransactions(corporateCardService.transactions(details.assignmentId())));
    }

    /** The reporting manager approves a card request; it then goes to Finance, who assign a card. */
    @PostMapping("/xms/manager/corporate-cards/requests/{requestId}/approve")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardPendingRequest> approveRequest(
            @PathVariable UUID requestId,
            @Valid @RequestBody(required = false) CorporateCardRequestDecision decision) {
        return ApiResponse.success("Approved and sent to Finance",
                tripRequestService.decide(requestId, true, decision == null ? null : decision.note()));
    }

    /** The reporting manager rejects a card request; the reason is required and the employee sees it. */
    @PostMapping("/xms/manager/corporate-cards/requests/{requestId}/reject")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardPendingRequest> rejectRequest(
            @PathVariable UUID requestId,
            @Valid @RequestBody CorporateCardRequestDecision decision) {
        return ApiResponse.success("Card request rejected", tripRequestService.decide(requestId, false, decision.note()));
    }
}
