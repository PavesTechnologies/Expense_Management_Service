package com.expense_management_service.entity;

import com.expense_management_service.enums.CardRecoveryMethod;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One settlement of card overspend on a {@link CardRequest}: salary deduction, employee repayment, or Finance approving
 * the overspend. Card-only; cash advance repayments live in {@code cash_advance_repayment}.
 */
@Entity
@Table(name = "corporate_card_recovery", indexes = @Index(name = "idx_card_recovery_request", columnList = "request_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class CardRecovery {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "recovery_id", updatable = false, nullable = false)
    @EqualsAndHashCode.Include
    private UUID recoveryId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "request_id", nullable = false)
    @ToString.Exclude
    private CardRequest request;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", length = 30, nullable = false)
    private CardRecoveryMethod method;

    @Column(name = "amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal amount;

    /** Payroll month (salary deduction) or payment date (repayment). */
    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    /** Payroll batch, UTR or receipt reference. */
    @Column(name = "reference", length = 120)
    private String reference;

    @Column(name = "note", length = 1000)
    private String note;

    @Column(name = "recorded_by", length = 255, nullable = false)
    private String recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private LocalDateTime recordedAt;
}
