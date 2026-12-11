package com.expense_management_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * An employee asks Finance for a company card for one of their own trips.
 *
 * @param tripType {@code EXPENSE_REPORT} or {@code CASH_ADVANCE}
 * @param tripId   the report id or advance id
 * @param note     optional message for Finance, e.g. "Need it from the 5th, hotel is prepaid"
 */
public record CorporateCardTripRequest(
        @NotBlank @Pattern(regexp = "EXPENSE_REPORT|CASH_ADVANCE", message = "must be EXPENSE_REPORT or CASH_ADVANCE")
        String tripType,
        @NotNull UUID tripId,
        @Size(max = 500) String note
) {
}
