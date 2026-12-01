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

    public boolean isCurrent() {
        return assignedTo == null;
    }

    /** True when the employee held the card on {@code date} (both ends inclusive). */
    public boolean covers(java.time.LocalDate date) {
        return date != null && !date.isBefore(assignedFrom) && (assignedTo == null || !date.isAfter(assignedTo));
    }
}
