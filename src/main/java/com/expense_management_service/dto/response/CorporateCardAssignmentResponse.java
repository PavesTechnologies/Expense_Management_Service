package com.expense_management_service.dto.response;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * One period in a card's assignment history: who held it, for which trip, when it was due back, and the expense
 * reports it was charged on during that period.
 */
public record CorporateCardAssignmentResponse(
        UUID assignmentId,
        UUID cardId,
        String cardLabel,
        String employeeId,
        String employeeName,
        LocalDate assignedFrom,
        /** Last day held (inclusive); null while the employee still holds the card. */
        LocalDate assignedTo,
        boolean current,
        String assignedBy,
        LocalDateTime assignedAt,
        String notes,
        String unassignedBy,
        LocalDateTime unassignedAt,
        String unassignReason,
        /** The trip the card was given for; null when none was named. */
        CorporateCardTripResponse trip,
        LocalDate expectedReturnDate,
        /** Still held after the expected return date. */
        boolean overdue,
        /** Reports the card was charged on in this period; empty when not loaded or none. */
        List<CorporateCardUsageResponse> usage,
        /** Most that may be charged during this period (base currency); null when no limit was set. */
        java.math.BigDecimal spendLimit,
        /** Charged on the card during this period (base currency); null when not computed. */
        java.math.BigDecimal spent,
        /** Spend above the limit and how it was recovered (salary deduction, waiver); null when not linked to a card request. */
        CorporateCardRecoveryResponse recovery,
        /** Set only on the assign response: how the new limit sits against the cost center's card budget (warn only). */
        String budgetWarning
) {
    /** The form without a budget warning. */
    public CorporateCardAssignmentResponse(UUID assignmentId, UUID cardId, String cardLabel, String employeeId,
                                           String employeeName, LocalDate assignedFrom, LocalDate assignedTo,
                                           boolean current, String assignedBy, LocalDateTime assignedAt, String notes,
                                           String unassignedBy, LocalDateTime unassignedAt, String unassignReason,
                                           CorporateCardTripResponse trip, LocalDate expectedReturnDate,
                                           boolean overdue, List<CorporateCardUsageResponse> usage,
                                           java.math.BigDecimal spendLimit, java.math.BigDecimal spent,
                                           CorporateCardRecoveryResponse recovery) {
        this(assignmentId, cardId, cardLabel, employeeId, employeeName, assignedFrom, assignedTo, current, assignedBy,
                assignedAt, notes, unassignedBy, unassignedAt, unassignReason, trip, expectedReturnDate, overdue,
                usage, spendLimit, spent, recovery, null);
    }

    public CorporateCardAssignmentResponse withBudgetWarning(String warning) {
        return new CorporateCardAssignmentResponse(assignmentId, cardId, cardLabel, employeeId, employeeName, assignedFrom,
                assignedTo, current, assignedBy, assignedAt, notes, unassignedBy, unassignedAt, unassignReason, trip,
                expectedReturnDate, overdue, usage, spendLimit, spent, recovery, warning);
    }

    /** The form without spend figures. */
    public CorporateCardAssignmentResponse(UUID assignmentId, UUID cardId, String cardLabel, String employeeId,
                                           String employeeName, LocalDate assignedFrom, LocalDate assignedTo,
                                           boolean current, String assignedBy, LocalDateTime assignedAt, String notes,
                                           String unassignedBy, LocalDateTime unassignedAt, String unassignReason,
                                           CorporateCardTripResponse trip, LocalDate expectedReturnDate,
                                           boolean overdue, List<CorporateCardUsageResponse> usage) {
        this(assignmentId, cardId, cardLabel, employeeId, employeeName, assignedFrom, assignedTo, current, assignedBy,
                assignedAt, notes, unassignedBy, unassignedAt, unassignReason, trip, expectedReturnDate, overdue,
                usage, null, null, null, null);
    }
}
