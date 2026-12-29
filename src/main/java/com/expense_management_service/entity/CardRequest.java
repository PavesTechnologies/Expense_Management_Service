package com.expense_management_service.entity;

import com.expense_management_service.enums.CardRequestStatus;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A company card request: the employee asks for a card for a trip, the reporting manager approves, Finance assigns a
 * card ({@link CorporateCardAssignment#getCardRequestId()}). When the card comes back, spend above the approved limit
 * is recovered on this request ({@link CardRecovery}).
 * <p>
 * This is the corporate card flow's own record. It is never a cash advance: no cash is paid, no cash-advance budget is
 * reserved, and none of the cash advance balance, carry-forward or salary-deduction rules apply to it.
 */
@Entity
@Table(name = "corporate_card_request", indexes = {
        @Index(name = "idx_card_request_employee", columnList = "employee_id"),
        @Index(name = "idx_card_request_status", columnList = "status")
}, uniqueConstraints = @UniqueConstraint(name = "uk_card_request_number", columnNames = "request_number"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class CardRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "request_id", updatable = false, nullable = false)
    @EqualsAndHashCode.Include
    private UUID requestId;

    /** Readable number, e.g. CCR-2026-0007. */
    @Column(name = "request_number", length = 32, nullable = false)
    private String requestNumber;

    @Column(name = "employee_id", length = 255, nullable = false)
    private String employeeId;

    /** Reporting manager when the request was made (null when none on record). */
    @Column(name = "manager_id", length = 255)
    private String managerId;

    /** Where and why, e.g. "Client visit, Pune". */
    @Column(name = "purpose", length = 200, nullable = false)
    private String purpose;

    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "trip_start_date", nullable = false)
    private LocalDate tripStartDate;

    @Column(name = "trip_end_date", nullable = false)
    private LocalDate tripEndDate;

    @Column(name = "needed_by_date")
    private LocalDate neededByDate;

    @Column(name = "settlement_due_date")
    private LocalDate settlementDueDate;

    /** Amount the employee expects to spend on the card (base currency); pre-fills Finance's spending limit. */
    @Column(name = "amount_requested", precision = 19, scale = 4)
    private BigDecimal amountRequested;

    /** The spending limit Finance approved when assigning the card (base currency). Null until assigned / no limit. */
    @Column(name = "approved_limit", precision = 19, scale = 4)
    private BigDecimal approvedLimit;

    @Column(name = "currency_code", length = 3, nullable = false)
    private String currencyCode;

    /** Cost center whose card budget the request uses (the employee's home cost center when known). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cost_center_id")
    @ToString.Exclude
    private CostCenter costCenter;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 30, nullable = false)
    private CardRequestStatus status;

    /** Why it was rejected, declined or cancelled. */
    @Column(name = "status_reason", length = 1000)
    private String statusReason;

    /** Card spend counted when the last card came back (base currency). */
    @Column(name = "spent_amount", precision = 19, scale = 4)
    private BigDecimal spentAmount;

    /** Spend above the approved limit when the last card came back. */
    @Column(name = "overspend_amount", precision = 19, scale = 4)
    private BigDecimal overspendAmount;

    /** Overspend recovered or approved so far (sum of {@link CardRecovery} rows). */
    @Column(name = "recovered_amount", precision = 19, scale = 4)
    private BigDecimal recoveredAmount;

    /** The cash advance this request was moved from (data migration of old card-type advances); null otherwise. */
    @Column(name = "legacy_advance_id")
    private UUID legacyAdvanceId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    /** Overspend still to recover (never negative). */
    public BigDecimal outstandingOverspend() {
        BigDecimal over = overspendAmount != null ? overspendAmount : BigDecimal.ZERO;
        BigDecimal rec = recoveredAmount != null ? recoveredAmount : BigDecimal.ZERO;
        return over.subtract(rec).max(BigDecimal.ZERO);
    }
}
