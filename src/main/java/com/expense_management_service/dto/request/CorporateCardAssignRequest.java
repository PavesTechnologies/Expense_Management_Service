package com.expense_management_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/** Hand a corporate card to an employee from {@code assignedFrom} (inclusive), e.g. the trip start date. */
public record CorporateCardAssignRequest(
        /** EOS employeeId of the employee receiving the card. */
        @NotBlank @Size(max = 255) String employeeId,
        @NotNull LocalDate assignedFrom,
        @Size(max = 500) String notes
) {
}
