package com.expense_management_service.dto.response;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * An employee's card request still waiting for Finance, for the Corporate Cards page.
 *
 * @param kind      {@code UPCOMING_TRIP} (dates only), {@code CASH_ADVANCE} or {@code EXPENSE_REPORT}
 * @param requestId for {@code UPCOMING_TRIP}: the request id; otherwise the advance or report id (= {@code tripId})
 * @param tripId    the advance or report the card should be linked to; null for {@code UPCOMING_TRIP}
 * @param title     the purpose, or the trip label ("CA-12 (Client visit)")
 */
public record CorporateCardPendingRequest(
        String kind,
        UUID requestId,
        UUID tripId,
        String employeeId,
        String employeeName,
        String title,
        LocalDate startDate,
        LocalDate endDate,
        String note,
        LocalDateTime requestedAt,
        /** How much the employee said they need on the card (base currency); null when not given. */
        java.math.BigDecimal amountNeeded
) {
    public static final String UPCOMING_TRIP = "UPCOMING_TRIP";

    /** The form without an amount. */
    public CorporateCardPendingRequest(String kind, UUID requestId, UUID tripId, String employeeId, String employeeName,
                                       String title, LocalDate startDate, LocalDate endDate, String note,
                                       LocalDateTime requestedAt) {
        this(kind, requestId, tripId, employeeId, employeeName, title, startDate, endDate, note, requestedAt, null);
    }
}
