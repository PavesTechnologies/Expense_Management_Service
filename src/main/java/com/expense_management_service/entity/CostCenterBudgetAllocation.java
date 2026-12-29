package com.expense_management_service.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * How one cost center budget (one fiscal year) is divided, as percentages that add up to 100: company cards (handed
 * out as the credit limits of the cost center's active cards),
 * liquid cash (cash advances and employee-paid, reimbursed expenses) and an unallocated reserve.
 * Tracking only - nothing is blocked when a channel goes over its share. A budget without a row uses the company
 * default split ({@code xms.budget.allocation.default.*}).
 */
@Entity
@Table(name = "cost_center_budget_allocation",
        uniqueConstraints = @UniqueConstraint(name = "uk_budget_allocation_budget", columnNames = "budget_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CostCenterBudgetAllocation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "allocation_id")
    private UUID allocationId;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "budget_id", nullable = false)
    private CostCenterBudget budget;

    @Column(name = "cards_percent", precision = 5, scale = 2, nullable = false)
    private BigDecimal cardsPercent;

    @Column(name = "liquid_cash_percent", precision = 5, scale = 2, nullable = false)
    private BigDecimal liquidCashPercent;

    @Column(name = "reserve_percent", precision = 5, scale = 2, nullable = false)
    private BigDecimal reservePercent;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
