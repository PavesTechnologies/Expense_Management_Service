package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CorporateCardPlannedTripRequest;
import com.expense_management_service.dto.request.CorporateCardTripRequest;
import com.expense_management_service.dto.response.CorporateCardPlannedTripResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.CorporateCardTripRequestStatus;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.service.CorporateCardService;
import com.expense_management_service.service.CorporateCardTripRequestService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    private final CorporateCardTripRequestService tripRequestService;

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

    /** Ask Finance for a company card for one of the caller's own open trips. Finance is notified; nothing is assigned. */
    @PostMapping("/xms/employee/corporate-cards/requests")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardTripRequestStatus> requestCard(@Valid @RequestBody CorporateCardTripRequest request) {
        return ApiResponse.success("Finance has been asked for a company card", tripRequestService.request(request));
    }

    /** Ask Finance for a card for an upcoming trip that has no expense report or cash advance yet. */
    @PostMapping("/xms/employee/corporate-cards/requests/planned")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CorporateCardPlannedTripResponse> requestCardForUpcomingTrip(
            @Valid @RequestBody CorporateCardPlannedTripRequest request) {
        return ApiResponse.success("Finance has been asked for a company card", tripRequestService.requestPlanned(request));
    }

    /** The caller's upcoming-trip card requests from the last 60 days, each saying whether a card was assigned. */
    @GetMapping("/xms/employee/corporate-cards/requests/planned")
    @PreAuthorize("hasAnyRole('ADMIN','GENERAL','MANAGER','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardPlannedTripResponse>> myUpcomingTripRequests() {
        return ApiResponse.success(tripRequestService.myPlannedRequests());
    }

    @GetMapping("/xms/manager/corporate-cards")
    @PreAuthorize("hasRole('MANAGER')")
    public ApiResponse<List<CorporateCardResponse>> teamCards() {
        return ApiResponse.success(corporateCardService.teamCards());
    }
}
