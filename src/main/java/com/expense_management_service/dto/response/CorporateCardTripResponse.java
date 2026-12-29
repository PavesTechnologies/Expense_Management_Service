package com.expense_management_service.dto.response;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A trip a corporate card can be given for: one of the employee's expense reports or cash advances.
 *
 * @param type      {@code EXPENSE_REPORT} or {@code CASH_ADVANCE}
 * @param reference the report number or advance number
 * @param removed   true when the linked report or advance no longer exists
 */
public record CorporateCardTripResponse(
        String type,
        UUID id,
        String reference,
        String title,
        LocalDate startDate,
        LocalDate endDate,
        String status,
        boolean removed
) {
    public static final String EXPENSE_REPORT = "EXPENSE_REPORT";
    public static final String CASH_ADVANCE = "CASH_ADVANCE";
    /** A company card request (the card flow's own record, {@code corporate_card_request}). */
    public static final String CARD_REQUEST = "CARD_REQUEST";
}
