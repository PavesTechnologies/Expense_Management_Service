package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * The corporate card flow at a glance (Finance dashboard), kept apart from cash advances and direct expenses.
 *
 * @param requestsWaiting  card requests with the manager or Finance
 * @param cardsOut         cards currently with employees
 * @param limitOut         spending limits on cards currently out
 * @param spent            card spend in the period (all card-paid expense lines)
 * @param overspendOpen    overspend still to recover on returned cards
 * @param recovered        overspend recovered or approved in the period
 */
public record CardFlowSummaryResponse(
        long requestsWaiting,
        long cardsOut,
        BigDecimal limitOut,
        BigDecimal spent,
        BigDecimal overspendOpen,
        BigDecimal recovered,
        long settlementPending,
        List<Month> monthly
) {
    public record Month(String month, BigDecimal spent, BigDecimal recovered) {
    }
}
