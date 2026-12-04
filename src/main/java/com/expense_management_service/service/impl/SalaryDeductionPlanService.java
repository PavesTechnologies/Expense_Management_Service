package com.expense_management_service.service.impl;

import org.springframework.security.access.AccessDeniedException;
import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.response.SalaryDeductionPlanResponse;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CashAdvanceRecoveryCase;
import com.expense_management_service.entity.SalaryDeductionInstallment;
import com.expense_management_service.entity.SalaryDeductionPlan;
import com.expense_management_service.entity.SalaryDeductionRequest;
import com.expense_management_service.enums.NotificationCategory;
import com.expense_management_service.repository.CashAdvanceRecoveryCaseRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.SalaryDeductionPlanRepository;
import com.expense_management_service.repository.SalaryDeductionRequestRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.NotificationDraft;
import com.expense_management_service.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Installment recovery of a cash advance through salary. Finance sets the months and amounts once; each month's request
 * is then raised automatically when its payroll month comes (the same request and email as a single deduction), and
 * Finance still records what Payroll actually deducted. See {@link SalaryDeductionPlanTracker} for how results move the plan.
 *
 * <p>Money rules: the months add up exactly to what can be recovered now; a month's request is never more than the
 * balance outstanding at that moment; one request is open at a time; and the balance only moves on Payroll's result.
 * Lock order is the advance first, as everywhere else.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SalaryDeductionPlanService {

    static final String SYSTEM_ACTOR = "SYSTEM";
    private static final List<String> OPEN_RECOVERY_STATUSES = List.of(
            CashAdvanceRecoveryCase.NOTICE_SENT, CashAdvanceRecoveryCase.SENT_TO_PAYROLL);

    private final SalaryDeductionPlanRepository planRepository;
    private final SalaryDeductionRequestRepository requestRepository;
    private final CashAdvanceRepository cashAdvanceRepository;
    private final CashAdvanceRecoveryCaseRepository recoveryCaseRepository;
    private final SalaryDeductionService salaryDeductions;
    private final SalaryDeductionPlanTracker tracker;
    private final CashAdvancePayrollPosting payrollPosting;
    private final PayrollMonthPolicy payrollMonths;
    private final CashAdvanceBalanceLedger balanceLedger;
    private final NotificationService notificationService;
    private final CurrentUserService currentUserService;

    @Value("${expense.salary-deduction.max-installments:6}")
    private int maxInstallments = 6;

    /** One month of a new plan, as Finance confirmed it. */
    public record MonthInput(String payrollMonth, BigDecimal amount) {
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public Optional<SalaryDeductionPlanResponse> latestForAdvance(UUID advanceId) {
        salaryDeductions.requireFinance();
        return latest(advanceId);
    }

    /** The employee's own view of the plan on their advance. */
    @Transactional(readOnly = true)
    public Optional<SalaryDeductionPlanResponse> latestForMyAdvance(UUID advanceId) {
        CashAdvance advance = cashAdvanceRepository.findById(advanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Cash advance not found: " + advanceId));
        if (!String.valueOf(currentUserService.getEmployeeId()).equals(advance.getEmployeeId())) {
            throw new AccessDeniedException("You can see the deduction plan only for your own advance.");
        }
        return latest(advanceId);
    }

    public int maxInstallments() {
        return maxInstallments;
    }

    // ------------------------------------------------------------------ create

    @Transactional
    public SalaryDeductionPlanResponse create(UUID advanceId, List<MonthInput> months) {
        String actor = salaryDeductions.requireFinance();
        LocalDate today = LocalDate.now();
        CashAdvance advance = cashAdvanceRepository.findByIdForUpdate(advanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Cash advance not found: " + advanceId));
        salaryDeductions.assertCanDeduct(advance);

        BigDecimal recoverable = salaryDeductions.recoverableNow(advance);
        if (recoverable.signum() <= 0) {
            throw new BusinessRuleViolationException("This advance has no balance that can be recovered from salary now.");
        }
        int decimals = CashAdvancePayrollPosting.decimals(advance);
        List<MonthInput> rows = validateMonths(months, recoverable, decimals, payrollMonths.firstEligibleMonth(today));

        if (planRepository.existsByAdvance_AdvanceIdAndStatus(advanceId, SalaryDeductionPlan.ACTIVE)) {
            throw new BusinessRuleViolationException("An installment plan is already active for this advance.");
        }
        if (salaryDeductions.hasOpenRequest(advanceId)) {
            throw new BusinessRuleViolationException("A salary deduction request is still open for this advance. "
                    + "Wait for Payroll's result, or cancel it, before setting up installments.");
        }
        if (recoveryCaseRepository.findFirstByAdvance_AdvanceIdAndStatusIn(advanceId, OPEN_RECOVERY_STATUSES).isPresent()) {
            throw new BusinessRuleViolationException("An automated refund notice or payroll recovery case is open for this advance. Resolve it first.");
        }

        SalaryDeductionPlan plan = SalaryDeductionPlan.builder()
                .advance(advance)
                .employeeId(advance.getEmployeeId())
                .totalAmount(recoverable)
                .status(SalaryDeductionPlan.ACTIVE)
                .createdBy(actor)
                .createdAt(LocalDateTime.now())
                .build();
        int sequence = 1;
        for (MonthInput row : rows) {
            plan.getInstallments().add(SalaryDeductionInstallment.builder()
                    .plan(plan)
                    .sequence(sequence++)
                    .payrollMonth(row.payrollMonth())
                    .plannedAmount(row.amount())
                    .carriedInAmount(BigDecimal.ZERO)
                    .status(SalaryDeductionInstallment.SCHEDULED)
                    .build());
        }
        plan = planRepository.save(plan);
        balanceLedger.recordChange("SalaryDeductionPlan", plan.getPlanId(), "SALARY_DEDUCTION_PLAN_CREATED", null,
                rows.size() + " month(s), total " + recoverable.toPlainString() + ", from " + rows.get(0).payrollMonth(),
                actor, "Installment plan for advance " + advanceId);

        // The first month goes to Payroll now if its payroll month is already open.
        raiseNext(plan, advance, today, actor);
        notifyEmployee(plan, advance);
        return toResponse(plan, advance);
    }

    /** The months must be in order, at most the configured count, each positive, and add up to exactly {@code total}. */
    List<MonthInput> validateMonths(List<MonthInput> months, BigDecimal total, int decimals, YearMonth firstEligible) {
        if (months == null || months.isEmpty()) {
            throw new BusinessRuleViolationException("Add at least one month to the plan.");
        }
        if (months.size() > maxInstallments) {
            throw new BusinessRuleViolationException("A plan can have at most " + maxInstallments + " months.");
        }
        List<MonthInput> out = new ArrayList<>();
        YearMonth previous = null;
        BigDecimal sum = BigDecimal.ZERO;
        for (MonthInput m : months) {
            YearMonth month;
            try {
                month = YearMonth.parse(m.payrollMonth().trim());
            } catch (RuntimeException e) {
                throw new BusinessRuleViolationException("Each month must be a payroll month (yyyy-MM).");
            }
            if (previous == null && month.isBefore(firstEligible)) {
                throw new BusinessRuleViolationException("The first month can be " + firstEligible + " or later.");
            }
            if (previous != null && !month.isAfter(previous)) {
                throw new BusinessRuleViolationException("Months must be in order with no month repeated.");
            }
            BigDecimal amount = m.amount();
            if (amount == null || amount.signum() <= 0) {
                throw new BusinessRuleViolationException("Every month needs an amount greater than zero.");
            }
            if (amount.stripTrailingZeros().scale() > decimals) {
                throw new BusinessRuleViolationException("Amounts can have at most " + decimals + " decimal places.");
            }
            sum = sum.add(amount);
            out.add(new MonthInput(month.toString(), amount.setScale(Math.max(decimals, 2), RoundingMode.UNNECESSARY)));
            previous = month;
        }
        if (sum.compareTo(total) != 0) {
            throw new BusinessRuleViolationException("The months add up to " + sum.toPlainString() + " but "
                    + total.toPlainString() + " is to be recovered. They must match exactly.");
        }
        return out;
    }

    // ------------------------------------------------------------------ cancel

    @Transactional
    public SalaryDeductionPlanResponse cancel(UUID planId, String reason) {
        String actor = salaryDeductions.requireFinance();
        String note = reason == null ? "" : reason.trim();
        if (note.length() < 5) {
            throw new BusinessRuleViolationException("Enter the reason for cancelling the plan (at least 5 characters).");
        }
        SalaryDeductionPlan probe = planRepository.findById(planId)
                .orElseThrow(() -> new ResourceNotFoundException("Installment plan not found: " + planId));
        CashAdvance advance = cashAdvanceRepository.findByIdForUpdate(probe.getAdvance().getAdvanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Cash advance not found"));
        SalaryDeductionPlan plan = planRepository.findById(planId).orElseThrow();
        if (!SalaryDeductionPlan.ACTIVE.equals(plan.getStatus())) {
            throw new BusinessRuleViolationException("Only an active plan can be cancelled.");
        }
        for (SalaryDeductionInstallment i : plan.getInstallments()) {
            if (SalaryDeductionInstallment.SCHEDULED.equals(i.getStatus())) {
                i.setStatus(SalaryDeductionInstallment.CANCELLED);
                i.setNote("Plan cancelled: " + note);
            }
        }
        plan.setStatus(SalaryDeductionPlan.CANCELLED);
        plan.setClosedAt(LocalDateTime.now());
        plan.setClosedBy(actor);
        plan.setCloseReason(note);
        planRepository.save(plan);
        balanceLedger.recordChange("SalaryDeductionPlan", plan.getPlanId(), "SALARY_DEDUCTION_PLAN_CANCELLED",
                "Status: ACTIVE", "Status: CANCELLED", actor, note);
        return toResponse(plan, advance);
    }

    // ------------------------------------------------------------------ monthly run

    /** Advances with an active plan, for the scheduler. Each is then processed in its own transaction. */
    @Transactional(readOnly = true)
    public List<UUID> advancesWithActivePlans() {
        return planRepository.findAdvanceIdsByStatus(SalaryDeductionPlan.ACTIVE);
    }

    /** Raises the next month's request for one advance when it is due. Returns true when a request was raised. */
    @Transactional
    public boolean raiseDue(UUID advanceId, LocalDate today) {
        CashAdvance advance = cashAdvanceRepository.findByIdForUpdate(advanceId).orElse(null);
        if (advance == null) {
            return false;
        }
        SalaryDeductionPlan plan = planRepository.findFirstByAdvance_AdvanceIdAndStatus(advanceId, SalaryDeductionPlan.ACTIVE).orElse(null);
        if (plan == null) {
            return false;
        }
        boolean raised = raiseNext(plan, advance, today, SYSTEM_ACTOR);
        planRepository.save(plan);
        return raised;
    }

    /**
     * The next scheduled month goes to Payroll when its month is open, no request is open for the advance, and something
     * is still recoverable. The amount is capped at what is recoverable now; any part held back moves to the next month.
     */
    boolean raiseNext(SalaryDeductionPlan plan, CashAdvance advance, LocalDate today, String actor) {
        tracker.closeIfCleared(plan, advance, actor);
        if (!SalaryDeductionPlan.ACTIVE.equals(plan.getStatus())) {
            return false;
        }
        boolean waiting = plan.getInstallments().stream().anyMatch(i -> SalaryDeductionInstallment.REQUESTED.equals(i.getStatus()));
        if (waiting || salaryDeductions.hasOpenRequest(advance.getAdvanceId())) {
            return false;
        }
        SalaryDeductionInstallment next = plan.getInstallments().stream()
                .filter(i -> SalaryDeductionInstallment.SCHEDULED.equals(i.getStatus()))
                .min(Comparator.comparingInt(SalaryDeductionInstallment::getSequence))
                .orElse(null);
        if (next == null) {
            return false;
        }
        YearMonth firstEligible = payrollMonths.firstEligibleMonth(today);
        YearMonth month = YearMonth.parse(next.getPayrollMonth());
        if (month.isAfter(firstEligible)) {
            return false; // not due yet
        }
        BigDecimal recoverable = salaryDeductions.recoverableNow(advance);
        if (recoverable.signum() <= 0) {
            return false; // nothing to deduct now (e.g. an expense in approval covers it); try again next run
        }
        if (month.isBefore(firstEligible)) {
            next.setNote("Moved from " + month + ": that payroll month had already closed");
            month = firstEligible;
            next.setPayrollMonth(month.toString());
        }
        BigDecimal amount = next.getPlannedAmount().min(recoverable);
        BigDecimal heldBack = next.getPlannedAmount().subtract(amount);
        Optional<SalaryDeductionRequest> request = salaryDeductions.initiateForInstallment(advance, amount, month, today, actor,
                "Installment " + next.getSequence() + " of plan " + plan.getPlanId());
        if (request.isEmpty()) {
            log.warn("Installment {} of plan {} not sent: no payroll email configured", next.getSequence(), plan.getPlanId());
            return false;
        }
        next.setStatus(SalaryDeductionInstallment.REQUESTED);
        next.setSalaryDeductionRequestId(request.get().getSalaryDeductionRequestId());
        next.setRequestedAmount(amount);
        next.setRequestedAt(LocalDateTime.now());
        if (heldBack.signum() > 0) {
            // Kept in the plan so it is still recovered if the balance allows; months beyond the balance are cancelled.
            SalaryDeductionPlanTracker.carryForward(plan, next, heldBack, "only " + amount.toPlainString() + " recoverable then");
        }
        return true;
    }

    // ------------------------------------------------------------------ helpers

    private Optional<SalaryDeductionPlanResponse> latest(UUID advanceId) {
        return planRepository.findByAdvance_AdvanceIdOrderByCreatedAtDesc(advanceId).stream().findFirst()
                .map(p -> toResponse(p, p.getAdvance()));
    }

    private void notifyEmployee(SalaryDeductionPlan plan, CashAdvance advance) {
        try {
            List<SalaryDeductionInstallment> months = plan.getInstallments();
            String first = months.get(0).getPayrollMonth();
            String last = months.get(months.size() - 1).getPayrollMonth();
            notificationService.notifyEmployee(plan.getEmployeeId(), NotificationDraft.builder()
                    .category(NotificationCategory.PENDING)
                    .eventType("SALARY_DEDUCTION_PLAN_CREATED")
                    .title("Advance to be recovered from salary in " + months.size() + " month" + (months.size() == 1 ? "" : "s"))
                    .message("The outstanding balance of " + plan.getTotalAmount().toPlainString() + " on "
                            + (advance.getAdvanceNumber() != null ? advance.getAdvanceNumber() : "your cash advance")
                            + " will be deducted from your salary from " + first + " to " + last + ". See the schedule on the advance.")
                    .amount(plan.getTotalAmount())
                    .currencyCode(advance.getCurrency() != null ? advance.getCurrency().getCurrencyCode() : null)
                    .statusLabel("Installments")
                    .link("/expense-management/cash-advance/my")
                    .build());
        } catch (RuntimeException e) {
            log.warn("Could not notify the employee about plan {}", plan.getPlanId(), e);
        }
    }

    SalaryDeductionPlanResponse toResponse(SalaryDeductionPlan plan, CashAdvance advance) {
        BigDecimal recovered = BigDecimal.ZERO;
        BigDecimal scheduled = BigDecimal.ZERO;
        List<SalaryDeductionPlanResponse.Installment> rows = new ArrayList<>();
        for (SalaryDeductionInstallment i : plan.getInstallments().stream()
                .sorted(Comparator.comparingInt(SalaryDeductionInstallment::getSequence)).toList()) {
            if (i.getActualAmount() != null) {
                recovered = recovered.add(i.getActualAmount());
            }
            if (SalaryDeductionInstallment.SCHEDULED.equals(i.getStatus())) {
                scheduled = scheduled.add(i.getPlannedAmount());
            }
            String payrollRequestId = i.getSalaryDeductionRequestId() == null ? null
                    : requestRepository.findById(i.getSalaryDeductionRequestId()).map(SalaryDeductionRequest::getPayrollRequestId).orElse(null);
            rows.add(new SalaryDeductionPlanResponse.Installment(i.getInstallmentId(), i.getSequence(), i.getPayrollMonth(),
                    i.getPlannedAmount(), i.getCarriedInAmount(), i.getStatus(), i.getRequestedAmount(), i.getActualAmount(),
                    payrollRequestId, i.getRequestedAt(), i.getSettledAt(), i.getNote()));
        }
        String currency = advance.getCurrency() != null ? advance.getCurrency().getCurrencyCode() : null;
        return new SalaryDeductionPlanResponse(plan.getPlanId(), advance.getAdvanceId(), plan.getStatus(), plan.getTotalAmount(),
                recovered, scheduled, currency, plan.getCreatedBy(), plan.getCreatedAt(), plan.getClosedAt(), plan.getCloseReason(), rows);
    }
}
