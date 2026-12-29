package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CorporateCardProfileRequest;
import com.expense_management_service.dto.response.CorporateCardProfileResponse;
import com.expense_management_service.service.CorporateCardProfileService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Card configurations (Masters). Admin and Finance manage them; Finance Executive reads them too, because they onboard
 * cards from them.
 */
@RestController
@RequestMapping("/xms/admin/corporate-card-profiles")
@RequiredArgsConstructor
public class CorporateCardProfileController {

    private final CorporateCardProfileService profileService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CorporateCardProfileResponse>> list(@RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResponse.success(profileService.list(activeOnly));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CorporateCardProfileResponse> create(@Valid @RequestBody CorporateCardProfileRequest request) {
        return ApiResponse.success("Card configuration added", profileService.create(request));
    }

    @PutMapping("/{profileId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CorporateCardProfileResponse> update(@PathVariable UUID profileId,
                                                            @Valid @RequestBody CorporateCardProfileRequest request) {
        return ApiResponse.success("Card configuration updated", profileService.update(profileId, request));
    }

    @PatchMapping("/{profileId}/active")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<CorporateCardProfileResponse> setActive(@PathVariable UUID profileId, @RequestParam boolean value) {
        return ApiResponse.success(value ? "Card configuration activated" : "Card configuration deactivated",
                profileService.setActive(profileId, value));
    }

    @DeleteMapping("/{profileId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE')")
    public ApiResponse<Void> delete(@PathVariable UUID profileId) {
        profileService.delete(profileId);
        return ApiResponse.success("Card configuration deleted", null);
    }
}
