package com.expense_management_service.scheduler;

import com.expense_management_service.service.impl.CashAdvanceBalanceDriftService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CashAdvanceBalanceDriftSchedulerTest {

    @Mock private CashAdvanceBalanceDriftService driftService;
    @InjectMocks private CashAdvanceBalanceDriftScheduler scheduler;

    @Test
    void runDriftCheck_runsTheAlertingCheck() {
        when(driftService.alertFinanceExecutive()).thenReturn(List.of());

        scheduler.runDriftCheck();

        verify(driftService).alertFinanceExecutive();
    }

    @Test
    void runDriftCheck_swallowsFailures_soTheSchedulerThreadSurvives() {
        when(driftService.alertFinanceExecutive()).thenThrow(new RuntimeException("database down"));

        assertThatCode(scheduler::runDriftCheck).doesNotThrowAnyException();
    }
}
