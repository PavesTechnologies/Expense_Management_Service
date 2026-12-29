package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Finance changes the spending limit of the card's current assignment, e.g. the trip got longer.
 *
 * @param spendLimit the new limit in base currency; null removes the limit
 * @param reason     why it changed; the employee sees it
 */
public record CorporateCardSpendLimitRequest(
        @PositiveOrZero(message = "The spending limit cannot be negative.")
        @Digits(integer = 15, fraction = 2, message = "Enter the spending limit as an amount with at most 2 decimals.")
        BigDecimal spendLimit,
        @NotBlank(message = "Give a reason for changing the limit; the employee will see it.")
        @Size(max = 500) String reason
) {
}
