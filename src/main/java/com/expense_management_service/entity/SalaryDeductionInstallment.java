package com.expense_management_service.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One month of a {@link SalaryDeductionPlan}.
 *
 * <p>SCHEDULED until its payroll month comes; REQUESTED once its salary deduction request is raised; then DEDUCTED
 * (Payroll deducted it all), SHORT (less, the rest moves to the next month), FAILED (nothing deducted, all of it moves
 * on), SKIPPED (its request was cancelled, the amount moves on) or CANCELLED (not needed: the balance was cleared or the
 * plan was cancelled). A request is linked to at most one installment.
 */
@Entity
@Table(name = "salary_deduction_installment",
        uniqueConstraints = @UniqueConstraint(name = "uk_installment_request", columnNames = "salary_deduction_request_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString(exclude = "plan")
public class SalaryDeductionInstallment {

    public static final String SCHEDULED = "SCHEDULED";
    public static final String REQUESTED = "REQUESTED";
    public static final String DEDUCTED = "DEDUCTED";
    public static final String SHORT = "SHORT";
    public static final String FAILED = "FAILED";
    public static final String SKIPPED = "SKIPPED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "installment_id", updatable = false, nullable = false)
    private UUID installmentId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false)
    private SalaryDeductionPlan plan;

    @Column(name = "sequence", nullable = false)
    private int sequence;

    /** yyyy-MM. */
    @Column(name = "payroll_month", nullable = false, length = 7)
    private String payrollMonth;

    /** What is planned for this month, including any shortfall carried in from an earlier month. */
    @Column(name = "planned_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal plannedAmount;

    /** Shortfall carried in from earlier months (part of plannedAmount), shown so the schedule explains itself. */
    @Column(name = "carried_in_amount", precision = 19, scale = 4)
    private BigDecimal carriedInAmount;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "salary_deduction_request_id")
    private UUID salaryDeductionRequestId;

    /** What was actually sent to Payroll: the planned amount, capped at the balance still outstanding then. */
    @Column(name = "requested_amount", precision = 19, scale = 4)
    private BigDecimal requestedAmount;

    @Column(name = "actual_amount", precision = 19, scale = 4)
    private BigDecimal actualAmount;

    @Column(name = "requested_at")
    private LocalDateTime requestedAt;

    @Column(name = "settled_at")
    private LocalDateTime settledAt;

    @Column(name = "note", length = 500)
    private String note;
}
