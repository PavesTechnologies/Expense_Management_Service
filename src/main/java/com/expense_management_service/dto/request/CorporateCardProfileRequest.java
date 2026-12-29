package com.expense_management_service.dto.request;

import com.expense_management_service.enums.CorporateCardType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/** Add or edit a card configuration (Masters). Currency and cost center come from their own masters. */
public record CorporateCardProfileRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull CorporateCardType cardType,
        @NotBlank @Size(max = 20) String network,
        @NotBlank @Size(max = 100) String issuingBank,
        UUID currencyId,
        /** Pooled cards only; ignored for a named card. */
        UUID costCenterId,
        @DecimalMin(value = "0.00", inclusive = false, message = "must be greater than 0") BigDecimal defaultCreditLimit,
        @Size(max = 500) String notes
) {
}
