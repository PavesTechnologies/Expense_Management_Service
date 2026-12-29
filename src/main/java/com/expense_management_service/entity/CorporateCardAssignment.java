package com.expense_management_service.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One period during which an employee held a corporate card. Assignments are never overwritten: each hand-over adds a
 * row, so the card's history always shows who held it on any date. {@code assignedTo == null} means the employee still
 * holds the card; a card has at most one such row.
 * <p>
 * Both dates are inclusive. The hand-over day may be shared (the previous holder's {@code assignedTo} equals the next
 * holder's {@code assignedFrom}); periods never overlap otherwise.
 */
@Entity
@Table(name = "corporate_card_assignment", indexes = {
        @Index(name = "idx_card_assignment_card", columnList = "card_id"),
        @Index(name = "idx_card_assignment_employee", columnList = "employee_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class CorporateCardAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "assignment_id", updatable = false, nullable = false)
    @EqualsAndHashCode.Include
    private UUID assignmentId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "card_id", nullable = false)
    @ToString.Exclude
    private CorporateCard card;

    /** EOS employeeId of the holder (same identifier space as {@code ExpenseReport.employeeId}). */
    @Column(name = "employee_id", length = 255, nullable = false)
    private String employeeId;

    /** First day the employee holds the card (inclusive). */
    @Column(name = "assigned_from", nullable = false)
    private LocalDate assignedFrom;

    /** Last day the employee held the card (inclusive); null while they still hold it. */
    @Column(name = "assigned_to")
    private LocalDate assignedTo;

    @Column(name = "assigned_by", length = 255, nullable = false)
    private String assignedBy;

    @Column(name = "assigned_at", nullable = false)
    private LocalDateTime assignedAt;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "unassigned_by", length = 255)
    private String unassignedBy;

    @Column(name = "unassigned_at")
    private LocalDateTime unassignedAt;

    @Column(name = "unassign_reason", length = 500)
    private String unassignReason;

    /** The expense report (trip) the card was given for; null when not linked to a report. */
    @Column(name = "trip_report_id")
    private UUID tripReportId;

    /** The cash advance (trip) the card was given for; null when not linked to an advance. */
    @Column(name = "trip_cash_advance_id")
    private UUID tripCashAdvanceId;

    /** The company card request this card was assigned for (the card flow's own request; never a cash advance). */
    @Column(name = "card_request_id")
    private UUID cardRequestId;

    /** The day the card should be back with Finance, usually the trip end. Null when not given. */
    @Column(name = "expected_return_date")
    private LocalDate expectedReturnDate;

    /**
     * Most that may be charged on the card during this assignment, in the organization base currency. Pre-filled from
     * the amount the employee asked for on the card request; Finance may lower or raise it. Null means no limit.
     * Going over it does not stop an expense from being saved: reviewers see the card as over its limit.
     */
    @Column(name = "spend_limit", precision = 19, scale = 4)
    private java.math.BigDecimal spendLimit;

    /** True when the assignment names a trip, so the card may only be charged on that trip's report. */
    public boolean hasTrip() {
        return tripReportId != null || tripCashAdvanceId != null;
    }

    /** True when the card was assigned for a company card request (it is not tied to one report: any of the holder's reports in the held dates). */
    public boolean hasCardRequest() {
        return cardRequestId != null;
    }

    public boolean isCurrent() {
        return assignedTo == null;
    }

    /** True when the employee held the card on {@code date} (both ends inclusive). */
    public boolean covers(java.time.LocalDate date) {
        return date != null && !date.isBefore(assignedFrom) && (assignedTo == null || !date.isAfter(assignedTo));
    }
}
