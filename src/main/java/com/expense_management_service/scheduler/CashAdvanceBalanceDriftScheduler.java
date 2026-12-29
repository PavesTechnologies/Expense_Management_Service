package com.expense_management_service.scheduler;

import com.expense_management_service.service.impl.CashAdvanceBalanceDriftService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Nightly cash advance drift check. Runs after the overdue sweep (01:00) so it sees the night's status changes, and
 * alerts the Finance Executive inbox when any advance's stored balance or status disagrees with its records.
 * It never changes an advance.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CashAdvanceBalanceDriftScheduler {

    private final CashAdvanceBalanceDriftService driftService;

    @Scheduled(cron = "${cash-advance.drift.cron:0 30 1 * * *}")
    public void runDriftCheck() {
        log.info("Starting scheduled cash advance drift check");
        try {
            int found = driftService.alertFinanceExecutive().size();
            log.info("Scheduled cash advance drift check completed: {} advance(s) need review", found);
        } catch (Exception e) {
            log.error("Error occurred during scheduled cash advance drift check", e);
        }
    }
}
