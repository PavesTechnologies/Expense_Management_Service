package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One expense report on which a card was charged during an assignment.
 *
 * @param amount sum of the lines' base amounts (the line amount when no base amount was computed)
 */
public record CorporateCardUsageResponse(
        UUID reportId,
        String reportNumber,
        String title,
        String reportStatus,
        long lineCount,
        BigDecimal amount,
        String currencyCode,
        LocalDate firstExpenseDate,
        LocalDate lastExpenseDate
) {
}
