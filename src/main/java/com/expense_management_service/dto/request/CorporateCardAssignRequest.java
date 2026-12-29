package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Hand a corporate card to an employee from {@code assignedFrom} (inclusive), e.g. the trip start date.
 * Optionally name the trip it is for: the employee's expense report or cash advance (at most one). With a trip, the
 * card can only be charged on that trip's report. {@code expectedReturnDate} defaults to the trip end date.
 * {@code spendLimit} is the most that may be charged on the card during this assignment (base currency); the Finance
 * screen pre-fills it from the amount the employee asked for. Null means no limit.
 */
public record CorporateCardAssignRequest(
        /** EOS employeeId of the employee receiving the card. */
        @NotBlank @Size(max = 255) String employeeId,
        @NotNull LocalDate assignedFrom,
        @Size(max = 500) String notes,
        UUID tripReportId,
        UUID tripCashAdvanceId,
        LocalDate expectedReturnDate,
        @PositiveOrZero(message = "The spending limit cannot be negative.")
        @Digits(integer = 15, fraction = 2, message = "Enter the spending limit as an amount with at most 2 decimals.")
        BigDecimal spendLimit,
        /** The company card request this card is assigned for (card flow); replaces linking a card to a cash advance. */
        UUID cardRequestId
) {
    /** The seven-field form without a card request. */
    public CorporateCardAssignRequest(String employeeId, LocalDate assignedFrom, String notes, UUID tripReportId,
                                      UUID tripCashAdvanceId, LocalDate expectedReturnDate, BigDecimal spendLimit) {
        this(employeeId, assignedFrom, notes, tripReportId, tripCashAdvanceId, expectedReturnDate, spendLimit, null);
    }

    /** The original three-field form: no trip, no return date and no limit. */
    public CorporateCardAssignRequest(String employeeId, LocalDate assignedFrom, String notes) {
        this(employeeId, assignedFrom, notes, null, null, null, null, null);
    }

    /** The six-field form without a spending limit. */
    public CorporateCardAssignRequest(String employeeId, LocalDate assignedFrom, String notes, UUID tripReportId,
                                      UUID tripCashAdvanceId, LocalDate expectedReturnDate) {
        this(employeeId, assignedFrom, notes, tripReportId, tripCashAdvanceId, expectedReturnDate, null, null);
    }
}
