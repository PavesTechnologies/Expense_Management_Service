package com.expense_management_service.dto.request;

import com.expense_management_service.enums.CardRecoveryMethod;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Finance records how card overspend was settled. {@code note} is required for {@code OVERSPEND_APPROVED}.
 * {@code effectiveDate} defaults to today.
 */
public record CardRecoveryRequest(
        @NotNull CardRecoveryMethod method,
        @NotNull @Positive(message = "The amount must be more than zero.")
        @Digits(integer = 15, fraction = 2, message = "Enter the amount with at most 2 decimals.") BigDecimal amount,
        LocalDate effectiveDate,
        @Size(max = 120) String reference,
        @Size(max = 1000) String note
) {
}
