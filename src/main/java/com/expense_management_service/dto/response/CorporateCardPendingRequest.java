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
        java.math.BigDecimal amountNeeded,
        /** {@code UPCOMING_TRIP} only: when the card must reach the employee; null when not given. */
        LocalDate neededByDate,
        /** {@code UPCOMING_TRIP} only: when the employee submits the trip's expenses; null when not given. */
        LocalDate settlementDueDate,
        /** History lists only: where the request stands ({@code CARD_ASSIGNED} once a card was given); null on waiting lists. */
        com.expense_management_service.enums.CorporateCardRequestStage stage,
        /** History lists only: the card given for the request ("Travel pool •••• 1234"); null when none yet. */
        String assignedCard,
        /**
         * The cost center whose cards budget should serve the request: the advance's or report's, else (upcoming trip)
         * the requester's home cost center; null when unknown. Finance's "Available cards" shortlist ranks its cards first.
         */
        UUID costCenterId,
        String costCenterCode
) {
    public static final String UPCOMING_TRIP = "UPCOMING_TRIP";

    /** A history row: stage and card as given, no cost center yet (see {@link #withCostCenter}). */
    public CorporateCardPendingRequest(String kind, UUID requestId, UUID tripId, String employeeId, String employeeName,
                                       String title, LocalDate startDate, LocalDate endDate, String note,
                                       LocalDateTime requestedAt, java.math.BigDecimal amountNeeded,
                                       LocalDate neededByDate, LocalDate settlementDueDate,
                                       com.expense_management_service.enums.CorporateCardRequestStage stage,
                                       String assignedCard) {
        this(kind, requestId, tripId, employeeId, employeeName, title, startDate, endDate, note, requestedAt,
                amountNeeded, neededByDate, settlementDueDate, stage, assignedCard, null, null);
    }

    /** The same request with the cost center its card should come from (null leaves it unknown). */
    public CorporateCardPendingRequest withCostCenter(com.expense_management_service.entity.CostCenter costCenter) {
        return new CorporateCardPendingRequest(kind, requestId, tripId, employeeId, employeeName, title, startDate, endDate,
                note, requestedAt, amountNeeded, neededByDate, settlementDueDate, stage, assignedCard,
                costCenter != null ? costCenter.getCostCenterId() : null,
                costCenter != null ? costCenter.getCostCenterCode() : null);
    }

    /** A waiting request: no stage or card on the row. */
    public CorporateCardPendingRequest(String kind, UUID requestId, UUID tripId, String employeeId, String employeeName,
                                       String title, LocalDate startDate, LocalDate endDate, String note,
                                       LocalDateTime requestedAt, java.math.BigDecimal amountNeeded,
                                       LocalDate neededByDate, LocalDate settlementDueDate) {
        this(kind, requestId, tripId, employeeId, employeeName, title, startDate, endDate, note, requestedAt,
                amountNeeded, neededByDate, settlementDueDate, null, null);
    }

    /** A request without the needed-by and settlement dates. */
    public CorporateCardPendingRequest(String kind, UUID requestId, UUID tripId, String employeeId, String employeeName,
                                       String title, LocalDate startDate, LocalDate endDate, String note,
                                       LocalDateTime requestedAt, java.math.BigDecimal amountNeeded) {
        this(kind, requestId, tripId, employeeId, employeeName, title, startDate, endDate, note, requestedAt,
                amountNeeded, null, null);
    }

    /** The form without an amount. */
    public CorporateCardPendingRequest(String kind, UUID requestId, UUID tripId, String employeeId, String employeeName,
                                       String title, LocalDate startDate, LocalDate endDate, String note,
                                       LocalDateTime requestedAt) {
        this(kind, requestId, tripId, employeeId, employeeName, title, startDate, endDate, note, requestedAt, null,
                null, null);
    }
}
