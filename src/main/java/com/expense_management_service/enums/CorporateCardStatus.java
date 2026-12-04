package com.expense_management_service.enums;

/**
 * Lifecycle of a corporate card.
 * <ul>
 *   <li>{@link #ACTIVE}: can be assigned and selected on new expense lines.</li>
 *   <li>{@link #BLOCKED}: temporarily stopped (lost, suspected misuse). It cannot be newly assigned or newly
 *       selected on a line; lines already saved with it keep it. It can go back to ACTIVE.</li>
 *   <li>{@link #CLOSED}: permanently retired. Terminal; the card must be unassigned first.</li>
 * </ul>
 */
public enum CorporateCardStatus {
    ACTIVE,
    BLOCKED,
    CLOSED
}
