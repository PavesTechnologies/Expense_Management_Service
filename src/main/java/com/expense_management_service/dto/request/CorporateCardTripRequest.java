package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * An employee asks Finance for a company card for one of their own trips.
 *
 * @param tripType {@code EXPENSE_REPORT} or {@code CASH_ADVANCE}
 * @param tripId   the report id or advance id
 * @param note     optional message for Finance, e.g. "Need it from the 5th, hotel is prepaid"
 * @param amountNeeded optional: how much the employee expects to spend on the card (base currency). Finance's
 *                     spending limit is pre-filled with it.
 */
public record CorporateCardTripRequest(
        @NotBlank @Pattern(regexp = "EXPENSE_REPORT|CASH_ADVANCE", message = "must be EXPENSE_REPORT or CASH_ADVANCE")
        String tripType,
        @NotNull UUID tripId,
        @Size(max = 500) String note,
        @Positive(message = "The amount needed on the card must be more than zero.")
        @Digits(integer = 15, fraction = 2, message = "Enter the amount with at most 2 decimals.")
        BigDecimal amountNeeded
) {
    /** The original form without an amount. */
    public CorporateCardTripRequest(String tripType, UUID tripId, String note) {
        this(tripType, tripId, note, null);
    }
}
