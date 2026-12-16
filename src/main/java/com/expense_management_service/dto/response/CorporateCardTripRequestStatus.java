package com.expense_management_service.dto.response;

import com.expense_management_service.enums.CorporateCardRequestStage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Whether the employee can ask for a company card for this trip.
 *
 * @param trip            the trip (expense report or cash advance)
 * @param canRequest      true when the request button should be enabled
 * @param reason          why not, in plain words; null when {@code canRequest}
 * @param lastRequestedAt when the employee last asked for a card for this trip; null if never
 * @param heldCardLabel   the card already given to them for this trip (linked to it); null if none. Blocks a new request.
 * @param stage           where the last request stands (manager, Finance, rejected); null if never asked
 * @param stageNote       the manager's note on their decision (the reason, when rejected); null if none
 * @param otherCardLabel  a general card (no trip link) they already hold that covers the trip's dates; null if none.
 *                        It does not block a request: they may still ask for another card for this trip.
 * @param progress        the request's journey so far (amount asked, manager decision, card assigned, its limit), for
 *                        the trip page's card panel; null when no card was ever asked for or given for this trip
 */
public record CorporateCardTripRequestStatus(
        CorporateCardTripResponse trip,
        boolean canRequest,
        String reason,
        LocalDateTime lastRequestedAt,
        String heldCardLabel,
        CorporateCardRequestStage stage,
        String stageNote,
        String otherCardLabel,
        Progress progress
) {

    public CorporateCardTripRequestStatus(CorporateCardTripResponse trip, boolean canRequest, String reason,
                                          LocalDateTime lastRequestedAt, String heldCardLabel, CorporateCardRequestStage stage,
                                          String stageNote, String otherCardLabel) {
        this(trip, canRequest, reason, lastRequestedAt, heldCardLabel, stage, stageNote, otherCardLabel, null);
    }

    public CorporateCardTripRequestStatus withProgress(Progress p) {
        return new CorporateCardTripRequestStatus(trip, canRequest, reason, lastRequestedAt, heldCardLabel, stage, stageNote,
                otherCardLabel, p);
    }

    /**
     * Where the card request for this trip stands, step by step.
     *
     * @param firstRequestedAt   when the card was first asked for on this trip
     * @param amountRequested    the amount the employee asked for on the card (latest request); null if none given
     * @param requestNote        the employee's note on the latest request
     * @param managerName        who approved or rejected it; null while waiting
     * @param managerDecidedAt   when they decided; null while waiting
     * @param cardLabel          the card Finance assigned for this trip; null until assigned
     * @param assignedByName     who in Finance assigned it
     * @param assignedAt         when it was assigned
     * @param assignedFrom       first day the card may be used
     * @param expectedReturnDate when it is due back to Finance
     * @param returnedOn         the day it was handed back; null while still held
     * @param returnRecordedBy   who recorded the card's return (Finance, or the employee handing it back); null while held
     * @param returnNote         the note given when the card came back; null if none
     * @param spendLimit         the approved spending limit on the card for this trip; null means no limit set
     * @param currencyCode       currency of the amounts (organization base currency)
     */
    public record Progress(
            LocalDateTime firstRequestedAt,
            BigDecimal amountRequested,
            String requestNote,
            String managerName,
            LocalDateTime managerDecidedAt,
            String cardLabel,
            String assignedByName,
            LocalDateTime assignedAt,
            LocalDate assignedFrom,
            LocalDate expectedReturnDate,
            LocalDate returnedOn,
            String returnRecordedBy,
            String returnNote,
            BigDecimal spendLimit,
            String currencyCode
    ) {
    }
}
