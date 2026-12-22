package com.expense_management_service.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** New credit limits for some of a cost center's active cards, handed out from the budget's cards share. */
public record CardLimitAllocationRequest(@NotEmpty List<@Valid CardLimit> limits) {

    public record CardLimit(@NotNull UUID cardId, @NotNull @PositiveOrZero BigDecimal creditLimit) {
    }
}
