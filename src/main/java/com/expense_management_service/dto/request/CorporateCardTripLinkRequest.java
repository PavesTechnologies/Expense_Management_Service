package com.expense_management_service.dto.request;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Link a held card to one of the holder's trips: their expense report or their cash advance (at most one).
 * Both null removes the link, so the card can again be used on any of their reports.
 * {@code expectedReturnDate} is when the card is due back to Finance: required when a trip is linked, since a new
 * trip usually means a new return date. Left null when removing the link, the current return date is kept.
 */
public record CorporateCardTripLinkRequest(
        UUID tripReportId,
        UUID tripCashAdvanceId,
        LocalDate expectedReturnDate
) {
    /** The original two-field form, without a return date. */
    public CorporateCardTripLinkRequest(UUID tripReportId, UUID tripCashAdvanceId) {
        this(tripReportId, tripCashAdvanceId, null);
    }
}
