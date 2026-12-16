package com.expense_management_service.dto.response;

import com.expense_management_service.enums.CorporateCardRequestStage;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A card request for an upcoming trip (no expense report or cash advance yet).
 *
 * @param requestId     id of the request (used in Finance's notification link)
 * @param assignedCard  the card Finance assigned for these dates after the request; null while still waiting
 * @param stage         where the request stands with the reporting manager and Finance
 * @param stageNote     the manager's note on their decision (the reason, when rejected); null if none
 */
public record CorporateCardPlannedTripResponse(
        UUID requestId,
        String employeeId,
        String employeeName,
        LocalDate startDate,
        LocalDate endDate,
        String purpose,
        String note,
        LocalDateTime requestedAt,
        String assignedCard,
        CorporateCardRequestStage stage,
        String stageNote,
        /** How much the employee said they need on the card (base currency); null when not given. */
        java.math.BigDecimal amountNeeded,
        /**
         * For a request made on a trip: {@code CASH_ADVANCE} or {@code EXPENSE_REPORT}, and {@code requestId} is that
         * trip's id (so the employee's list can open it). Null for an upcoming-trip request.
         */
        String tripType,
        /** Upcoming-trip requests: when the card must reach the employee; null when not given. */
        LocalDate neededByDate,
        /** Upcoming-trip requests: when the employee submits the trip's expenses; null when not given. */
        LocalDate settlementDueDate
) {
    /** A request made on a trip (no needed-by or settlement date). */
    public CorporateCardPlannedTripResponse(UUID requestId, String employeeId, String employeeName, LocalDate startDate,
                                            LocalDate endDate, String purpose, String note, LocalDateTime requestedAt,
                                            String assignedCard, CorporateCardRequestStage stage, String stageNote,
                                            java.math.BigDecimal amountNeeded, String tripType) {
        this(requestId, employeeId, employeeName, startDate, endDate, purpose, note, requestedAt, assignedCard, stage,
                stageNote, amountNeeded, tripType, null, null);
    }

    /** An upcoming-trip request (no trip to open). */
    public CorporateCardPlannedTripResponse(UUID requestId, String employeeId, String employeeName, LocalDate startDate,
                                            LocalDate endDate, String purpose, String note, LocalDateTime requestedAt,
                                            String assignedCard, CorporateCardRequestStage stage, String stageNote,
                                            java.math.BigDecimal amountNeeded) {
        this(requestId, employeeId, employeeName, startDate, endDate, purpose, note, requestedAt, assignedCard, stage,
                stageNote, amountNeeded, null, null, null);
    }

    /** The form without an amount. */
    public CorporateCardPlannedTripResponse(UUID requestId, String employeeId, String employeeName, LocalDate startDate,
                                            LocalDate endDate, String purpose, String note, LocalDateTime requestedAt,
                                            String assignedCard, CorporateCardRequestStage stage, String stageNote) {
        this(requestId, employeeId, employeeName, startDate, endDate, purpose, note, requestedAt, assignedCard, stage,
                stageNote, null, null, null, null);
    }
}
