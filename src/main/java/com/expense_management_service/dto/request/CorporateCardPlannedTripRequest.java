package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * An employee asks Finance for a company card for an upcoming trip that has no expense report or cash advance yet
 * (the expense report is normally raised after the trip).
 *
 * @param startDate    first day of the trip
 * @param endDate      last day of the trip
 * @param purpose      where and why, e.g. "Client visit, Pune"
 * @param note         optional message for Finance
 * @param amountNeeded optional: how much the employee expects to spend on the card (base currency). Finance's
 *                     spending limit is pre-filled with it.
 * @param neededByDate      optional: the date the physical card must reach the employee (on or before the trip start)
 * @param settlementDueDate optional: the date by which the employee submits the trip's expenses (after the trip ends)
 */
public record CorporateCardPlannedTripRequest(
        @NotNull LocalDate startDate,
        @NotNull LocalDate endDate,
        @NotBlank @Size(max = 200) String purpose,
        @Size(max = 500) String note,
        @Positive(message = "The amount needed on the card must be more than zero.")
        @Digits(integer = 15, fraction = 2, message = "Enter the amount with at most 2 decimals.")
        BigDecimal amountNeeded,
        LocalDate neededByDate,
        LocalDate settlementDueDate
) {
    /** The form without the needed-by and settlement dates. */
    public CorporateCardPlannedTripRequest(LocalDate startDate, LocalDate endDate, String purpose, String note,
                                           BigDecimal amountNeeded) {
        this(startDate, endDate, purpose, note, amountNeeded, null, null);
    }

    /** The original form without an amount. */
    public CorporateCardPlannedTripRequest(LocalDate startDate, LocalDate endDate, String purpose, String note) {
        this(startDate, endDate, purpose, note, null, null, null);
    }
}
