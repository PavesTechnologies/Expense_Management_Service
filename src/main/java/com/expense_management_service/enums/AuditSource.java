package com.expense_management_service.enums;

/** Who or what made an audited change ({@code audit_log.source}). */
public enum AuditSource {
    EMPLOYEE,
    OCR,
    FINANCE,
    ADMIN,
    SYSTEM,
    /**
     * Changes made directly in the database rather than through the application: MANUAL for a corrective update,
     * SEED for test data, FIX for a one-off data fix. The application never writes these; they exist so audit rows
     * already recorded with them can be read (audit rows are never rewritten).
     */
    MANUAL,
    SEED,
    FIX
}
