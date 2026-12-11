package com.expense_management_service.dto.response;

import com.expense_management_service.enums.CorporateCardRequestStage;

import java.time.LocalDateTime;

/**
 * Whether the employee can ask for a company card for this trip.
 *
 * @param trip            the trip (expense report or cash advance)
 * @param canRequest      true when the request button should be enabled
 * @param reason          why not, in plain words; null when {@code canRequest}
 * @param lastRequestedAt when the employee last asked for a card for this trip; null if never
 * @param heldCardLabel   the card they already hold that works on this trip; null if none
 * @param stage           where the last request stands (manager, Finance, rejected); null if never asked
 * @param stageNote       the manager's note on their decision (the reason, when rejected); null if none
 */
public record CorporateCardTripRequestStatus(
        CorporateCardTripResponse trip,
        boolean canRequest,
        String reason,
        LocalDateTime lastRequestedAt,
        String heldCardLabel,
        CorporateCardRequestStage stage,
        String stageNote
) {
}
