package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.SalaryDeductionInstallment;
import com.expense_management_service.entity.SalaryDeductionPlan;
import com.expense_management_service.entity.SalaryDeductionRequest;
import com.expense_management_service.repository.CashAdvanceRecoveryCaseRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.SalaryDeductionPlanRepository;
import com.expense_management_service.repository.SalaryDeductionRequestRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Installment recovery: the months add up, nothing is deducted twice and nothing is lost. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SalaryDeductionPlanServiceTest {

    @Mock SalaryDeductionPlanRepository planRepository;
    @Mock SalaryDeductionRequestRepository requestRepository;
    @Mock CashAdvanceRepository cashAdvanceRepository;
    @Mock CashAdvanceRecoveryCaseRepository recoveryCaseRepository;
    @Mock SalaryDeductionService salaryDeductions;
    @Mock CashAdvancePayrollPosting payrollPosting;
    @Mock CashAdvanceBalanceLedger balanceLedger;
    @Mock NotificationService notificationService;
    @Mock CurrentUserService currentUserService;

    SalaryDeductionPlanTracker tracker;
    SalaryDeductionPlanService service;

    private final LocalDate today = LocalDate.of(2026, 12, 3);
    private final PayrollMonthPolicy months = new PayrollMonthPolicy(12, 0);
    private CashAdvance advance;

    @BeforeEach
    void setUp() {
        tracker = new SalaryDeductionPlanTracker(planRepository, payrollPosting, balanceLedger);
        service = new SalaryDeductionPlanService(planRepository, requestRepository, cashAdvanceRepository, recoveryCaseRepository,
                salaryDeductions, tracker, payrollPosting, months, balanceLedger, notificationService, currentUserService);
        advance = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId("E1").status("SETTLEMENT_PENDING").build();
        when(cashAdvanceRepository.findByIdForUpdate(advance.getAdvanceId())).thenReturn(Optional.of(advance));
        when(salaryDeductions.requireFinance()).thenReturn("finance-1");
        when(planRepository.save(any())).thenAnswer(inv -> {
            SalaryDeductionPlan p = inv.getArgument(0);
            if (p.getPlanId() == null) {
                p.setPlanId(UUID.randomUUID());
            }
            return p;
        });
        when(salaryDeductions.initiateForInstallment(any(), any(), any(), any(), anyString(), anyString())).thenAnswer(inv -> {
            SalaryDeductionRequest r = SalaryDeductionRequest.builder().salaryDeductionRequestId(UUID.randomUUID())
                    .requestedAmount(inv.getArgument(1)).payrollMonth(inv.getArgument(2).toString()).build();
            return Optional.of(r);
        });
    }

    private static SalaryDeductionPlanService.MonthInput m(String month, String amount) {
        return new SalaryDeductionPlanService.MonthInput(month, new BigDecimal(amount));
    }

    private void balance(String b) {
        when(payrollPosting.currentBalance(advance)).thenReturn(new BigDecimal(b));
        when(salaryDeductions.recoverableNow(advance)).thenReturn(new BigDecimal(b));
    }

    @Test
    void theMonthsMustAddUpExactlyToTheBalance_inOrder_andWithinTheLimit() {
        BigDecimal total = new BigDecimal("9000");
        YearMonth first = YearMonth.of(2026, 12);
        assertThat(service.validateMonths(List.of(m("2026-12", "3000"), m("2027-01", "3000"), m("2027-02", "3000")), total, 2, first))
                .hasSize(3);
        assertThatThrownBy(() -> service.validateMonths(List.of(m("2026-12", "3000"), m("2027-01", "3000")), total, 2, first))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("must match exactly");
        assertThatThrownBy(() -> service.validateMonths(List.of(m("2027-01", "4500"), m("2026-12", "4500")), total, 2, first))
                .hasMessageContaining("in order");
        assertThatThrownBy(() -> service.validateMonths(List.of(m("2026-11", "9000")), total, 2, first))
                .hasMessageContaining("2026-12 or later");
        assertThatThrownBy(() -> service.validateMonths(List.of(
                m("2026-12", "1000"), m("2027-01", "1000"), m("2027-02", "1000"), m("2027-03", "1000"),
                m("2027-04", "1000"), m("2027-05", "1000"), m("2027-06", "3000")), total, 2, first))
                .hasMessageContaining("at most 6");
        assertThatThrownBy(() -> service.validateMonths(List.of(m("2026-12", "9000.001")), total, 2, first))
                .hasMessageContaining("decimal places");
    }

    @Test
    void creatingAPlan_sendsOnlyTheDueMonthToPayroll_andSchedulesTheRest() {
        balance("9000");
        var response = service.create(advance.getAdvanceId(), List.of(m("2026-12", "3000"), m("2027-01", "3000"), m("2027-02", "3000")));

        verify(salaryDeductions).initiateForInstallment(eq(advance), eq(new BigDecimal("3000.00")), eq(YearMonth.of(2026, 12)),
                any(), anyString(), anyString());
        assertThat(response.installments()).extracting(i -> i.status())
                .containsExactly("REQUESTED", "SCHEDULED", "SCHEDULED");
        assertThat(response.scheduledAmount()).isEqualByComparingTo("6000");
    }

    @Test
    void aPlanCannotStartWhileADeductionOrAnotherPlanIsOpen() {
        balance("9000");
        when(salaryDeductions.hasOpenRequest(advance.getAdvanceId())).thenReturn(true);
        assertThatThrownBy(() -> service.create(advance.getAdvanceId(), List.of(m("2026-12", "9000"))))
                .hasMessageContaining("still open");

        when(salaryDeductions.hasOpenRequest(advance.getAdvanceId())).thenReturn(false);
        when(planRepository.existsByAdvance_AdvanceIdAndStatus(advance.getAdvanceId(), SalaryDeductionPlan.ACTIVE)).thenReturn(true);
        assertThatThrownBy(() -> service.create(advance.getAdvanceId(), List.of(m("2026-12", "9000"))))
                .hasMessageContaining("already active");
        verify(salaryDeductions, never()).initiateForInstallment(any(), any(), any(), any(), anyString(), anyString());
    }

    private SalaryDeductionPlan planWithFirstRequested() {
        balance("9000");
        service.create(advance.getAdvanceId(), List.of(m("2026-12", "3000"), m("2027-01", "3000"), m("2027-02", "3000")));
        org.mockito.ArgumentCaptor<SalaryDeductionPlan> saved = org.mockito.ArgumentCaptor.forClass(SalaryDeductionPlan.class);
        verify(planRepository, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        return saved.getValue();
    }

    private SalaryDeductionRequest requestOf(SalaryDeductionInstallment i) {
        when(planRepository.findInstallmentByRequestId(i.getSalaryDeductionRequestId())).thenReturn(Optional.of(i));
        return SalaryDeductionRequest.builder().salaryDeductionRequestId(i.getSalaryDeductionRequestId())
                .requestedAmount(i.getRequestedAmount()).payrollRequestId("PR-1").build();
    }

    @Test
    void aShortDeduction_movesTheShortfallToTheNextMonth_soNothingIsLost() {
        SalaryDeductionPlan plan = planWithFirstRequested();
        SalaryDeductionInstallment first = plan.getInstallments().get(0);
        balance("7000"); // Payroll deducted 2,000 of 3,000

        tracker.onResult(requestOf(first), advance, new BigDecimal("2000"), "finance-1");

        assertThat(first.getStatus()).isEqualTo(SalaryDeductionInstallment.SHORT);
        assertThat(plan.getInstallments().get(1).getPlannedAmount()).isEqualByComparingTo("4000");
        assertThat(plan.getInstallments().get(1).getCarriedInAmount()).isEqualByComparingTo("1000");
        assertThat(plan.getStatus()).isEqualTo(SalaryDeductionPlan.ACTIVE);

        // The same result recorded again changes nothing.
        tracker.onResult(requestOf(first), advance, new BigDecimal("2000"), "finance-1");
        assertThat(plan.getInstallments().get(1).getPlannedAmount()).isEqualByComparingTo("4000");
    }

    @Test
    void aFailedLastMonth_addsANewMonthAtTheEnd() {
        SalaryDeductionPlan plan = planWithFirstRequested();
        plan.getInstallments().get(0).setStatus(SalaryDeductionInstallment.DEDUCTED);
        plan.getInstallments().get(1).setStatus(SalaryDeductionInstallment.DEDUCTED);
        SalaryDeductionInstallment last = plan.getInstallments().get(2);
        last.setStatus(SalaryDeductionInstallment.REQUESTED);
        last.setSalaryDeductionRequestId(UUID.randomUUID());
        last.setRequestedAmount(new BigDecimal("3000"));
        balance("3000");

        tracker.onResult(requestOf(last), advance, BigDecimal.ZERO, "finance-1");

        assertThat(last.getStatus()).isEqualTo(SalaryDeductionInstallment.FAILED);
        assertThat(plan.getInstallments()).hasSize(4);
        assertThat(plan.getInstallments().get(3).getPayrollMonth()).isEqualTo("2027-03");
        assertThat(plan.getInstallments().get(3).getPlannedAmount()).isEqualByComparingTo("3000");
    }

    @Test
    void whenTheBalanceIsCleared_theRemainingMonthsAreCancelled_andThePlanCompletes() {
        SalaryDeductionPlan plan = planWithFirstRequested();
        SalaryDeductionInstallment first = plan.getInstallments().get(0);
        balance("0"); // e.g. the employee repaid the rest meanwhile

        tracker.onResult(requestOf(first), advance, new BigDecimal("3000"), "finance-1");

        assertThat(first.getStatus()).isEqualTo(SalaryDeductionInstallment.DEDUCTED);
        assertThat(plan.getInstallments().subList(1, 3)).extracting(SalaryDeductionInstallment::getStatus)
                .containsOnly(SalaryDeductionInstallment.CANCELLED);
        assertThat(plan.getStatus()).isEqualTo(SalaryDeductionPlan.COMPLETED);
    }

    @Test
    void theMonthlyRun_capsTheMonthAtWhatIsStillOwed_andWaitsWhileARequestIsOpen() {
        SalaryDeductionPlan plan = planWithFirstRequested();
        plan.getInstallments().get(0).setStatus(SalaryDeductionInstallment.DEDUCTED);
        when(planRepository.findFirstByAdvance_AdvanceIdAndStatus(advance.getAdvanceId(), SalaryDeductionPlan.ACTIVE))
                .thenReturn(Optional.of(plan));

        // January is not due on 3 Dec.
        assertThat(service.raiseDue(advance.getAdvanceId(), today)).isFalse();

        // In January, with a request opened by hand, it waits.
        LocalDate january = LocalDate.of(2027, 1, 2);
        when(salaryDeductions.hasOpenRequest(advance.getAdvanceId())).thenReturn(true);
        balance("2500");
        assertThat(service.raiseDue(advance.getAdvanceId(), january)).isFalse();

        // Once clear, only the 2,500 still owed is requested; the 500 held back stays in the plan for later.
        when(salaryDeductions.hasOpenRequest(advance.getAdvanceId())).thenReturn(false);
        assertThat(service.raiseDue(advance.getAdvanceId(), january)).isTrue();
        verify(salaryDeductions).initiateForInstallment(eq(advance), eq(new BigDecimal("2500")), eq(YearMonth.of(2027, 1)),
                any(), anyString(), anyString());
        assertThat(plan.getInstallments().get(2).getPlannedAmount()).isEqualByComparingTo("3500");
    }
}
