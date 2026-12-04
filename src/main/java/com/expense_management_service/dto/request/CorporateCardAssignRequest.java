package com.expense_management_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Hand a corporate card to an employee from {@code assignedFrom} (inclusive), e.g. the trip start date.
 * Optionally name the trip it is for: the employee's expense report or cash advance (at most one). With a trip, the
 * card can only be charged on that trip's report. {@code expectedReturnDate} defaults to the trip end date.
 */
public record CorporateCardAssignRequest(
        /** EOS employeeId of the employee receiving the card. */
        @NotBlank @Size(max = 255) String employeeId,
        @NotNull LocalDate assignedFrom,
        @Size(max = 500) String notes,
        UUID tripReportId,
        UUID tripCashAdvanceId,
        LocalDate expectedReturnDate
) {
    /** The original three-field form: no trip and no return date. */
    public CorporateCardAssignRequest(String employeeId, LocalDate assignedFrom, String notes) {
        this(employeeId, assignedFrom, notes, null, null, null);
    }
}
