package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Size;

/**
 * The reporting manager's note on a company card request: optional when approving, required (the reason) when
 * rejecting.
 */
public record CorporateCardRequestDecision(
        @Size(max = 500, message = "The note can be at most 500 characters.")
        String note
) {
}
