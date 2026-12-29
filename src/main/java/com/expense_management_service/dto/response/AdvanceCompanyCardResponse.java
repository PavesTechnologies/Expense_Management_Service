package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The company card Finance gave for a cash advance's trip. Giving the card is how the money reached the employee, so an
 * advance carrying this counts as disbursed (by company card) even when no cash was paid on it.
 *
 * @param current true while the employee still holds the card; false once it was returned
 */
public record AdvanceCompanyCardResponse(
        UUID assignmentId,
        UUID cardId,
        String displayLabel,
        String maskedNumber,
        BigDecimal spendLimit,
        String limitCurrencyCode,
        LocalDate assignedFrom,
        LocalDate assignedTo,
        boolean current
) {
}
