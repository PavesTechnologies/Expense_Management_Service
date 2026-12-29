package com.expense_management_service.enums;

/**
 * Lifecycle of a company card request ({@code corporate_card_request}). This is the card flow's own status, separate
 * from cash advance statuses: a card request is never a cash advance.
 * <p>
 * While {@link #REQUESTED}, who must act (manager or Finance) is {@link CorporateCardRequestStage}, worked out from the
 * request's approval audit rows.
 */
public enum CardRequestStatus {
    /** Waiting for the reporting manager, then Finance. */
    REQUESTED,
    /** Rejected by the manager or declined by Finance (reason on the request). Final; the employee can ask again. */
    REJECTED,
    /** Withdrawn by the employee before a card was assigned. Final. */
    CANCELLED,
    /** Finance assigned a card for the trip; the card is with the employee. */
    CARD_ASSIGNED,
    /** Every card given for the request is back and card spend went over the approved limit: the overspend is being recovered. */
    SETTLEMENT_PENDING,
    /** Every card is back and nothing is owed (spend within the limit, or the overspend recovered or approved). Final. */
    CLOSED;

    public boolean isOpen() {
        return this == REQUESTED;
    }

    public boolean isFinal() {
        return this == REJECTED || this == CANCELLED || this == CLOSED;
    }
}
