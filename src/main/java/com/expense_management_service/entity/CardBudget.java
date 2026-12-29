package com.expense_management_service.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The corporate card budget of one cost center for one fiscal year. Kept apart from {@link CostCenterBudget}, which
 * tracks only cash advances and direct (employee-paid) expenses: company card limits and card spend are measured
 * against this row instead. Tracking only - a card limit above what is left raises a warning, it is never blocked.
 */
@Entity
@Table(name = "corporate_card_budget",
        uniqueConstraints = @UniqueConstraint(name = "uk_card_budget_cc_fy", columnNames = {"cost_center_id", "fiscal_year"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class CardBudget {

    public static final BigDecimal DEFAULT_WARNING_PERCENT = BigDecimal.valueOf(90);

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "budget_id", updatable = false, nullable = false)
    @EqualsAndHashCode.Include
    private UUID budgetId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "cost_center_id", nullable = false)
    @ToString.Exclude
    private CostCenter costCenter;

    /** Same "YYYY-YYYY" (April-March) label as {@link CostCenterBudget#getFiscalYear()}. */
    @Column(name = "fiscal_year", length = 255, nullable = false)
    private String fiscalYear;

    /** Base currency. */
    @Column(name = "amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal amount;

    /** Usage (spent + still-open limits) at or above this percentage of {@link #amount} shows as WARN. */
    @Column(name = "warning_percent", precision = 5, scale = 2, nullable = false)
    @Builder.Default
    private BigDecimal warningPercent = DEFAULT_WARNING_PERCENT;

    @Column(name = "notes", length = 500)
    private String notes;

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 255)
    private String updatedBy;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
