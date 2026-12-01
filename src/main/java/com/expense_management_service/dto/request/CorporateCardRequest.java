package com.expense_management_service.dto.request;

import com.expense_management_service.enums.CardNetwork;
import com.expense_management_service.enums.CorporateCardType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Add or edit a corporate card. Only the last four digits are accepted: there is deliberately no field for the full
 * number, CVV or expiry. Status is changed through its own endpoint so a block or close always carries a reason.
 */
public record CorporateCardRequest(
        @NotBlank @Size(max = 100) String nickname,
        @NotBlank @Pattern(regexp = "\\d{4}", message = "must be exactly the last 4 digits of the card") String lastFour,
        @NotNull CardNetwork network,
        @NotBlank @Size(max = 100) String issuingBank,
        @NotNull CorporateCardType cardType,
        /** The corporate card liability GL account. */
        @NotNull UUID glAccountId,
        UUID currencyId,
        @DecimalMin(value = "0.00", inclusive = false, message = "must be greater than 0") BigDecimal creditLimit,
        @Size(max = 500) String notes
) {
}
