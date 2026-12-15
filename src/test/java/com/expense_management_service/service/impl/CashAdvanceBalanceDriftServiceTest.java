package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.enums.NotificationCategory;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.service.NotificationDraft;
import com.expense_management_service.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The nightly alert: one Finance Executive notification when anything drifts, nothing when all advances agree. */
@ExtendWith(MockitoExtension.class)
class CashAdvanceBalanceDriftServiceTest {

    @Mock private CashAdvanceRepository cashAdvanceRepository;
    @Mock private CashAdvanceBalanceCalculator calculator;
    @Mock private NotificationService notificationService;
    @InjectMocks private CashAdvanceBalanceDriftService service;

    private static CashAdvanceBalanceCalculator.Drift drift(String number, String problem) {
        return new CashAdvanceBalanceCalculator.Drift(UUID.randomUUID(), "EMP001", BigDecimal.ZERO,
                new BigDecimal("500.00"), new BigDecimal("-500.00"), number, "CLOSED", problem);
    }

    @Test
    void alert_sendsNothing_whenEveryAdvanceAgreesWithItsRecords() {
        when(cashAdvanceRepository.findAll()).thenReturn(List.of(new CashAdvance()));
        when(calculator.findDrift(anyList())).thenReturn(List.of());

        assertThat(service.alertFinanceExecutive()).isEmpty();
        verifyNoInteractions(notificationService);
    }

    @Test
    void alert_notifiesFinanceExecutiveInboxOnce_withCountsAndAdvanceNumbers() {
        when(cashAdvanceRepository.findAll()).thenReturn(List.of());
        when(calculator.findDrift(anyList())).thenReturn(List.of(
                drift("CA-1", CashAdvanceBalanceCalculator.Drift.CLOSED_WITH_BALANCE_OWED),
                drift("CA-2", CashAdvanceBalanceCalculator.Drift.CLOSED_WITH_BALANCE_OWED),
                drift("CA-7", CashAdvanceBalanceCalculator.Drift.BALANCE_MISMATCH)));

        assertThat(service.alertFinanceExecutive()).hasSize(3);

        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyRole(eq("FINANCE_EXECUTIVE"), draft.capture());
        NotificationDraft d = draft.getValue();
        assertThat(d.category()).isEqualTo(NotificationCategory.ACTION_REQUIRED);
        assertThat(d.eventType()).isEqualTo("CASH_ADVANCE_BALANCE_DRIFT");
        assertThat(d.link()).isEqualTo("/expense-management/cash-advance/settlement");
        assertThat(d.message())
                .startsWith("3 cash advances do not match their settlement records")
                .contains("2 closed with money still owed", "1 balance mismatch", "CA-1, CA-2, CA-7")
                .contains("No balance was changed");
    }

    @Test
    void alert_namesAtMostTenAdvances_andCountsTheRest() {
        List<CashAdvanceBalanceCalculator.Drift> many = new ArrayList<>();
        IntStream.rangeClosed(1, 12).forEach(i -> many.add(drift("CA-" + i, CashAdvanceBalanceCalculator.Drift.BALANCE_MISMATCH)));
        when(cashAdvanceRepository.findAll()).thenReturn(List.of());
        when(calculator.findDrift(anyList())).thenReturn(many);

        service.alertFinanceExecutive();

        ArgumentCaptor<NotificationDraft> draft = ArgumentCaptor.forClass(NotificationDraft.class);
        verify(notificationService).notifyRole(any(), draft.capture());
        assertThat(draft.getValue().message()).contains("CA-10 and 2 more").doesNotContain("CA-11");
    }

    @Test
    void findDrift_isReadOnly_andNeverNotifies() {
        when(cashAdvanceRepository.findAll()).thenReturn(List.of());
        when(calculator.findDrift(anyList())).thenReturn(List.of(drift("CA-1", CashAdvanceBalanceCalculator.Drift.BALANCE_MISMATCH)));

        assertThat(service.findDrift()).hasSize(1);
        verify(notificationService, never()).notifyRole(any(), any());
    }

    @Test
    void summary_usesSingularForOneAdvance() {
        assertThat(CashAdvanceBalanceDriftService.summary(List.of(
                drift("CA-9", CashAdvanceBalanceCalculator.Drift.BALANCE_NOT_STORED))))
                .startsWith("1 cash advance does not match")
                .contains("1 no stored balance");
    }
}
