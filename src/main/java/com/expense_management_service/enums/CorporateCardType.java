package com.expense_management_service.enums;

/** Whether a corporate card stays with one employee or is handed out from a pool, trip by trip. */
public enum CorporateCardType {
    /** Issued to one employee and normally kept by them. */
    INDIVIDUAL,
    /** Held by Finance and assigned to a traveller for the length of a trip, then returned. */
    SHARED_POOL
}
