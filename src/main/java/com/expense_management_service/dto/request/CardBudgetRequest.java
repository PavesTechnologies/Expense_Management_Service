package com.expense_management_service.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Create or update a cost center's corporate card budget for one fiscal year.
 *
 * @param fiscalYear     "YYYY-YYYY" (April-March), the same label cost center budgets use
 * @param warningPercent optional, 1-100; defaults to 90
 */
public record CardBudgetRequest(
        @NotNull UUID costCenterId,
        @NotBlank @Size(max = 255) String fiscalYear,
        @NotNull @PositiveOrZero BigDecimal amount,
        @DecimalMin("1") @DecimalMax("100") BigDecimal warningPercent,
        @Size(max = 500) String notes
) {
}
