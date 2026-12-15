package com.expense_management_service.scheduler;

import com.expense_management_service.service.CorporateCardService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once a day: reminds employees whose company card is due back today or tomorrow, reminds holders of overdue cards,
 * and sends Finance one summary of the overdue cards. Running once a day keeps it to one reminder per card per day.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CorporateCardReturnReminderScheduler {

    private final CorporateCardService corporateCardService;

    @Scheduled(cron = "${corporate-card.return-reminder.cron:0 0 9 * * *}")
    public void sendReturnReminders() {
        try {
            corporateCardService.sendReturnReminders();
        } catch (Exception e) {
            log.error("Corporate card return reminder run failed", e);
        }
    }
}
