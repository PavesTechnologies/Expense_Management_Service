package com.expense_management_service.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/** A cost center budget's split in percent: cards, liquid cash and reserve must add up to exactly 100. */
public record BudgetAllocationRequest(
        @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal cardsPercent,
        @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal liquidCashPercent,
        @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal reservePercent
) {
}
