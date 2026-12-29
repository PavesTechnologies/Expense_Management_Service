package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/** Take a corporate card back. {@code returnDate} is the holder's last day with the card (inclusive); null = today. */
public record CorporateCardUnassignRequest(
        LocalDate returnDate,
        @Size(max = 500) String reason
) {
}
