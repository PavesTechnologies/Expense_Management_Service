package com.expense_management_service.dto.request;

import com.expense_management_service.enums.CorporateCardStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Block, reactivate or close a card. The reason is required and kept in the audit log. */
public record CorporateCardStatusRequest(
        @NotNull CorporateCardStatus status,
        @NotBlank @Size(max = 500) String reason
) {
}
