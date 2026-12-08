package com.expense_management_service.scheduler;

import com.expense_management_service.service.impl.SalaryDeductionPlanService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Daily: for each active installment plan, sends the month that has come due to Payroll. Each advance is handled in its
 * own transaction under the advance lock; a failure is logged and the rest continue.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SalaryDeductionPlanScheduler {

    private final SalaryDeductionPlanService planService;

    @Scheduled(cron = "${expense.salary-deduction.plan-cron:0 30 1 * * *}")
    public void raiseDueInstallments() {
        LocalDate today = LocalDate.now();
        int raised = 0;
        for (UUID advanceId : planService.advancesWithActivePlans()) {
            try {
                if (planService.raiseDue(advanceId, today)) {
                    raised++;
                }
            } catch (Exception e) {
                log.error("Installment run failed for advance {}", advanceId, e);
            }
        }
        if (raised > 0) {
            log.info("Installment run sent {} month(s) to Payroll", raised);
        }
    }
}
