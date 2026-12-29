package com.expense_management_service.service;

import com.expense_management_service.dto.request.CorporateCardProfileRequest;
import com.expense_management_service.dto.response.CorporateCardProfileResponse;

import java.util.List;
import java.util.UUID;

/** Card configurations (Masters): the kinds of corporate card the company holds. */
public interface CorporateCardProfileService {

    /** Every configuration, or only the active ones (for the onboard-card form). Sorted by name. */
    List<CorporateCardProfileResponse> list(boolean activeOnly);

    CorporateCardProfileResponse create(CorporateCardProfileRequest request);

    CorporateCardProfileResponse update(UUID profileId, CorporateCardProfileRequest request);

    /** Activate or deactivate. An inactive configuration stays on its cards but cannot be picked for new ones. */
    CorporateCardProfileResponse setActive(UUID profileId, boolean active);

    /** Delete a configuration no card uses; one in use can only be deactivated. */
    void delete(UUID profileId);
}
