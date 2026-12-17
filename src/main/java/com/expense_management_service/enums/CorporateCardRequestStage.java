package com.expense_management_service.enums;

/**
 * Where an employee's company card request stands. A request goes to the employee's reporting manager first; only
 * once the manager approves it does it reach Finance, who then choose and assign a card.
 * <p>
 * Not stored as a column: it is worked out from the request's audit rows, so there is no schema change.
 */
public enum CorporateCardRequestStage {
    /** Sent to the reporting manager, not decided yet. Finance does not see it. */
    PENDING_MANAGER,
    /** Approved by the reporting manager (or sent straight on when the employee has none); waiting for Finance. */
    PENDING_FINANCE,
    /** Rejected by the reporting manager. The employee can ask again. */
    MANAGER_REJECTED,
    /** Approved by the manager, then declined by Finance with a reason (e.g. no card available). The employee can ask again. */
    FINANCE_DECLINED,
    /** Finance assigned a card for the request. Only reported on the request history lists. */
    CARD_ASSIGNED
}
