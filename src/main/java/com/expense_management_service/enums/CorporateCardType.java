package com.expense_management_service.enums;

/** Whether a corporate card stays with one employee or is handed out from a pool, trip by trip. */
public enum CorporateCardType {
    /**
     * Permanently mapped to one employee (frequent travellers, managers, executives) and kept by them until they leave
     * or their role changes. An employee holds at most one named card; taking it back needs a reason.
     */
    INDIVIDUAL,
    /** Held by Finance and assigned to a traveller for the length of a trip, then returned. */
    SHARED_POOL
}
