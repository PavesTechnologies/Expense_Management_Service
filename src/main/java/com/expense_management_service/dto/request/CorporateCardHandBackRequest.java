package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Size;

/** Employee: "I have handed this card back to Finance". The note is optional (e.g. "Left it with Ramesh at the desk"). */
public record CorporateCardHandBackRequest(
        @Size(max = 500, message = "Note can be at most 500 characters")
        String note
) {
}
