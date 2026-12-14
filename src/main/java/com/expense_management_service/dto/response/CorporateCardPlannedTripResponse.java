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
        String stageNote
) {
}
