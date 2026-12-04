package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CorporateCardAssignRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.request.CorporateCardStatusRequest;
import com.expense_management_service.dto.request.CorporateCardUnassignRequest;
import com.expense_management_service.dto.response.CorporateCardAssignmentResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.service.CorporateCardService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Corporate card master and assignment. Admin and Finance manage cards; Finance Executive may view them.
 * Employees never call this controller: they use {@code EmployeeCorporateCardController}.
 */
@RestController
@RequestMapping("/xms/admin/corporate-cards")
@RequiredArgsConstructor
public class CorporateCardController {

    private final CorporateCardService corporateCardService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CorporateCardResponse> create(@Valid @RequestBody CorporateCardRequest request) {
        return ApiResponse.success("Corporate card added", corporateCardService.create(request));
    }

    @PutMapping("/{cardId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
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

    @PutMapping("/{cardId}/status")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CorporateCardResponse> changeStatus(@PathVariable UUID cardId,
                                                           @Valid @RequestBody CorporateCardStatusRequest request) {
        return ApiResponse.success("Card status changed", corporateCardService.changeStatus(cardId, request));
    }

    @PostMapping("/{cardId}/assign")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CorporateCardAssignmentResponse> assign(@PathVariable UUID cardId,
                                                               @Valid @RequestBody CorporateCardAssignRequest request) {
        return ApiResponse.success("Card assigned", corporateCardService.assign(cardId, request));
    }

    @PostMapping("/{cardId}/unassign")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CorporateCardAssignmentResponse> unassign(@PathVariable UUID cardId,
                                                                 @Valid @RequestBody(required = false) CorporateCardUnassignRequest request) {
        return ApiResponse.success("Card unassigned", corporateCardService.unassign(cardId, request));
    }

    @GetMapping("/{cardId}/assignments")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardAssignmentResponse>> history(@PathVariable UUID cardId) {
        return ApiResponse.success(corporateCardService.history(cardId));
    }
}
