package com.expense_management_service.dto.request;

import java.util.UUID;

/**
 * Link a held card to one of the holder's trips: their expense report or their cash advance (at most one).
 * Both null removes the link, so the card can again be used on any of their reports.
 */
public record CorporateCardTripLinkRequest(
        UUID tripReportId,
        UUID tripCashAdvanceId
) {
}
