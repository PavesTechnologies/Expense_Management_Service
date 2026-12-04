package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.SalaryDeductionInstallment;
import com.expense_management_service.entity.SalaryDeductionPlan;
import com.expense_management_service.entity.SalaryDeductionRequest;
import com.expense_management_service.repository.SalaryDeductionPlanRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.Optional;

/**
 * Keeps an installment plan in step with its salary deduction requests. Called inside the request's own transaction,
 * after the advance row is locked, so a result is applied to the plan exactly once and together with the posting.
 *
 * <p>Money rules: only Payroll's actual amount (posted by {@link SalaryDeductionService#recordResult}) reduces the
 * balance; a shortfall is never lost, it moves to the next scheduled month (or a new month at the end); and once the
 * balance is cleared every month still scheduled is cancelled, so nothing is deducted twice.
 */
@Component
@RequiredArgsConstructor
public class SalaryDeductionPlanTracker {

    private final SalaryDeductionPlanRepository planRepository;
    private final CashAdvancePayrollPosting payrollPosting;
    private final CashAdvanceBalanceLedger balanceLedger;

    public boolean hasActivePlan(java.util.UUID advanceId) {
        return planRepository.existsByAdvance_AdvanceIdAndStatus(advanceId, SalaryDeductionPlan.ACTIVE);
    }

    /** Payroll's result for a request: settle its installment and move any shortfall on. */
    public void onResult(SalaryDeductionRequest request, CashAdvance advance, BigDecimal actual, String actor) {
        Optional<SalaryDeductionInstallment> found = planRepository.findInstallmentByRequestId(request.getSalaryDeductionRequestId());
        if (found.isEmpty()) {
            return;
        }
        SalaryDeductionInstallment installment = found.get();
        if (!SalaryDeductionInstallment.REQUESTED.equals(installment.getStatus())) {
            return; // already settled: a result is applied once
        }
        SalaryDeductionPlan plan = installment.getPlan();
        BigDecimal requested = installment.getRequestedAmount() != null ? installment.getRequestedAmount() : request.getRequestedAmount();
        BigDecimal shortfall = requested.subtract(actual).max(BigDecimal.ZERO);
        installment.setActualAmount(actual);
        installment.setSettledAt(LocalDateTime.now());
        installment.setStatus(actual.signum() == 0 ? SalaryDeductionInstallment.FAILED
                : shortfall.signum() > 0 ? SalaryDeductionInstallment.SHORT : SalaryDeductionInstallment.DEDUCTED);
        if (shortfall.signum() > 0) {
            carryForward(plan, installment, shortfall, "Payroll deducted " + actual.toPlainString() + " of " + requested.toPlainString());
        }
        closeIfCleared(plan, advance, actor);
        planRepository.save(plan);
        balanceLedger.recordChange("SalaryDeductionPlan", plan.getPlanId(), "SALARY_DEDUCTION_INSTALLMENT_RESULT",
                null, "Month " + installment.getPayrollMonth() + ": " + installment.getStatus() + ", actual " + actual.toPlainString()
                        + (shortfall.signum() > 0 ? ", shortfall " + shortfall.toPlainString() + " moved on" : ""),
                actor, "Installment " + installment.getSequence() + " of plan " + plan.getPlanId());
    }

    /** A request was cancelled before Payroll acted: its amount moves on, so it is still recovered. */
    public void onCancelled(SalaryDeductionRequest request, CashAdvance advance, String actor) {
        Optional<SalaryDeductionInstallment> found = planRepository.findInstallmentByRequestId(request.getSalaryDeductionRequestId());
        if (found.isEmpty() || !SalaryDeductionInstallment.REQUESTED.equals(found.get().getStatus())) {
            return;
        }
        if (request.isSentToPayroll()) {
            return; // Payroll may still act on it; its recorded result settles the installment
        }
        SalaryDeductionInstallment installment = found.get();
        SalaryDeductionPlan plan = installment.getPlan();
        installment.setStatus(SalaryDeductionInstallment.SKIPPED);
        installment.setSettledAt(LocalDateTime.now());
        installment.setActualAmount(BigDecimal.ZERO);
        if (SalaryDeductionPlan.ACTIVE.equals(plan.getStatus())) {
            carryForward(plan, installment, installment.getRequestedAmount(), "Request cancelled before Payroll");
        }
        closeIfCleared(plan, advance, actor);
        planRepository.save(plan);
        balanceLedger.recordChange("SalaryDeductionPlan", plan.getPlanId(), "SALARY_DEDUCTION_INSTALLMENT_SKIPPED",
                null, "Month " + installment.getPayrollMonth() + " skipped", actor, "Request " + request.getPayrollRequestId() + " cancelled");
    }

    /** Adds an amount to the next scheduled month, or to a new month after the last one. */
    static void carryForward(SalaryDeductionPlan plan, SalaryDeductionInstallment from, BigDecimal amount, String why) {
        if (amount == null || amount.signum() <= 0) {
            return;
        }
        SalaryDeductionInstallment next = plan.getInstallments().stream()
                .filter(i -> SalaryDeductionInstallment.SCHEDULED.equals(i.getStatus()) && i.getSequence() > from.getSequence())
                .min(Comparator.comparingInt(SalaryDeductionInstallment::getSequence))
                .orElse(null);
        if (next == null) {
            SalaryDeductionInstallment last = plan.getInstallments().stream()
                    .max(Comparator.comparingInt(SalaryDeductionInstallment::getSequence)).orElse(from);
            next = SalaryDeductionInstallment.builder()
                    .plan(plan)
                    .sequence(last.getSequence() + 1)
                    .payrollMonth(YearMonth.parse(last.getPayrollMonth()).plusMonths(1).toString())
                    .plannedAmount(BigDecimal.ZERO)
                    .carriedInAmount(BigDecimal.ZERO)
                    .status(SalaryDeductionInstallment.SCHEDULED)
                    .build();
            plan.getInstallments().add(next);
        }
        next.setPlannedAmount(next.getPlannedAmount().add(amount));
        next.setCarriedInAmount((next.getCarriedInAmount() == null ? BigDecimal.ZERO : next.getCarriedInAmount()).add(amount));
        next.setNote("Includes " + amount.toPlainString() + " from " + from.getPayrollMonth() + " (" + why + ")");
    }

    /** Balance cleared: months still scheduled are not needed and the plan completes. */
    void closeIfCleared(SalaryDeductionPlan plan, CashAdvance advance, String actor) {
        if (!SalaryDeductionPlan.ACTIVE.equals(plan.getStatus())) {
            return;
        }
        boolean open = plan.getInstallments().stream().anyMatch(i -> SalaryDeductionInstallment.REQUESTED.equals(i.getStatus()));
        if (payrollPosting.currentBalance(advance).signum() > 0 || open) {
            return;
        }
        for (SalaryDeductionInstallment i : plan.getInstallments()) {
            if (SalaryDeductionInstallment.SCHEDULED.equals(i.getStatus())) {
                i.setStatus(SalaryDeductionInstallment.CANCELLED);
                i.setNote("Not needed: the balance is cleared");
            }
        }
        plan.setStatus(SalaryDeductionPlan.COMPLETED);
        plan.setClosedAt(LocalDateTime.now());
        plan.setClosedBy(actor);
        plan.setCloseReason("Balance recovered");
    }
}
