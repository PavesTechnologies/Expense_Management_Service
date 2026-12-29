package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.dto.request.CardRecoveryRequest;
import com.expense_management_service.entity.CardRecovery;
import com.expense_management_service.entity.CardRequest;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.enums.CardRecoveryMethod;
import com.expense_management_service.enums.CardRequestStatus;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CardRecoveryRepository;
import com.expense_management_service.repository.CardRequestRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.security.CurrentUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The card flow's own money: limit, spend, overspend and its recovery, never touching cash advances. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CardRequestServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 28, 10, 0);
    private static final String EMP = "5100014";

    @Mock private CardRequestRepository requestRepository;
    @Mock private CardRecoveryRepository recoveryRepository;
    @Mock private CorporateCardAssignmentRepository assignmentRepository;
    @Mock private ExpenseLineItemRepository expenseLineItemRepository;
    @Mock private EmployeeCacheRepository employeeCacheRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private CurrentUserService currentUserService;

    private CardRequestService service;
    private CardRequest request;
    private CorporateCardAssignment assignment;
    private final List<CardRecovery> recoveries = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new CardRequestService(requestRepository, recoveryRepository, assignmentRepository, expenseLineItemRepository,
                employeeCacheRepository, auditLogRepository, currentUserService);
        ReflectionTestUtils.setField(service, "clock", Clock.fixed(NOW.atZone(IST).toInstant(), IST));
        when(currentUserService.getEmployeeId()).thenReturn(EMP);
        when(currentUserService.getActorId()).thenReturn(EMP);
        when(employeeCacheRepository.findByEmployeeId(any())).thenReturn(Optional.empty());
        when(requestRepository.save(any(CardRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        when(recoveryRepository.save(any(CardRecovery.class))).thenAnswer(inv -> {
            CardRecovery r = inv.getArgument(0);
            r.setRecoveryId(UUID.randomUUID());
            recoveries.add(r);
            return r;
        });

        request = CardRequest.builder().requestId(UUID.randomUUID()).requestNumber("CCR-2026-0001").employeeId(EMP)
                .purpose("Pune").tripStartDate(LocalDate.of(2026, 12, 10)).tripEndDate(LocalDate.of(2026, 12, 12))
                .status(CardRequestStatus.CARD_ASSIGNED).createdAt(NOW.minusDays(20)).build();
        when(requestRepository.findById(request.getRequestId())).thenReturn(Optional.of(request));
        when(recoveryRepository.findByRequest_RequestIdOrderByRecordedAtAsc(request.getRequestId())).thenAnswer(inv -> List.copyOf(recoveries));

        CorporateCard card = CorporateCard.builder().cardId(UUID.randomUUID()).nickname("Travel 1").lastFour("4321")
                .network("VISA").issuingBank("HDFC Bank").cardType(CorporateCardType.SHARED_POOL)
                .status(CorporateCardStatus.ACTIVE).build();
        assignment = CorporateCardAssignment.builder().assignmentId(UUID.randomUUID()).card(card).employeeId(EMP)
                .assignedFrom(LocalDate.of(2026, 12, 9)).spendLimit(new BigDecimal("2000"))
                .cardRequestId(request.getRequestId()).build();
        when(assignmentRepository.findByCardRequestIdOrderByAssignedFromDescAssignedAtDesc(request.getRequestId()))
                .thenReturn(List.of(assignment));
    }

    private void spent(String amount) {
        when(expenseLineItemRepository.sumCardSpend(eq(assignment.getCard().getCardId()), eq(EMP), any(), any()))
                .thenReturn(new BigDecimal(amount));
    }

    private void returned() {
        assignment.setAssignedTo(LocalDate.of(2026, 12, 13));
    }

    @Test
    void nextNumber_countsThisYearsRequests() {
        when(requestRepository.countByNumberPrefix("CCR-2026-")).thenReturn(6L);
        assertThat(service.nextNumber()).isEqualTo("CCR-2026-0007");
    }

    @Test
    void settle_staysAssignedWhileTheCardIsOut() {
        spent("2500");
        service.settle(request);
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.CARD_ASSIGNED);
        assertThat(request.getSpentAmount()).isEqualByComparingTo("2500");
        assertThat(request.getOverspendAmount()).isEqualByComparingTo("500");
    }

    @Test
    void settle_closesWhenReturnedWithinTheLimit() {
        spent("1800");
        returned();
        service.settle(request);
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.CLOSED);
        assertThat(request.getOverspendAmount()).isEqualByComparingTo("0");
        assertThat(request.getClosedAt()).isEqualTo(NOW);
    }

    @Test
    void settle_pendingWhenReturnedOverTheLimit_andReopensOnLaterSpend() {
        spent("1800");
        returned();
        service.settle(request);
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.CLOSED);

        // A card line approved after the return pushes it over the limit.
        spent("2600");
        service.settle(request);
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.SETTLEMENT_PENDING);
        assertThat(request.outstandingOverspend()).isEqualByComparingTo("600");
        assertThat(request.getClosedAt()).isNull();
    }

    @Test
    void settle_noLimitMeansNoOverspend() {
        assignment.setSpendLimit(null);
        spent("9000");
        returned();
        service.settle(request);
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.CLOSED);
        assertThat(request.getOverspendAmount()).isEqualByComparingTo("0");
    }

    @Test
    void recovery_salaryDeductionClosesTheRequest_withoutTouchingAdvances() {
        spent("2500");
        returned();
        var result = service.recordRecovery(request.getRequestId(),
                new CardRecoveryRequest(CardRecoveryMethod.SALARY_DEDUCTION, new BigDecimal("500"), LocalDate.of(2026, 12, 31), "PAY-DEC", null));

        assertThat(recoveries).singleElement().satisfies(r -> {
            assertThat(r.getMethod()).isEqualTo(CardRecoveryMethod.SALARY_DEDUCTION);
            assertThat(r.getAmount()).isEqualByComparingTo("500");
            assertThat(r.getReference()).isEqualTo("PAY-DEC");
        });
        assertThat(result.status()).isEqualTo(CardRequestStatus.CLOSED);
        assertThat(request.getRecoveredAmount()).isEqualByComparingTo("500");
    }

    @Test
    void recovery_partPaymentKeepsItPending() {
        spent("2500");
        returned();
        service.recordRecovery(request.getRequestId(),
                new CardRecoveryRequest(CardRecoveryMethod.EMPLOYEE_REPAYMENT, new BigDecimal("200"), null, null, null));
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.SETTLEMENT_PENDING);
        assertThat(request.outstandingOverspend()).isEqualByComparingTo("300");
    }

    @Test
    void recovery_refusedOverTheOutstanding() {
        spent("2500");
        returned();
        assertThatThrownBy(() -> service.recordRecovery(request.getRequestId(),
                new CardRecoveryRequest(CardRecoveryMethod.EMPLOYEE_REPAYMENT, new BigDecimal("501"), null, null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("500");
        assertThat(recoveries).isEmpty();
    }

    @Test
    void recovery_approvingOverspendNeedsAReason() {
        spent("2500");
        returned();
        assertThatThrownBy(() -> service.recordRecovery(request.getRequestId(),
                new CardRecoveryRequest(CardRecoveryMethod.OVERSPEND_APPROVED, new BigDecimal("500"), null, null, "  ")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reason");

        service.recordRecovery(request.getRequestId(),
                new CardRecoveryRequest(CardRecoveryMethod.OVERSPEND_APPROVED, new BigDecimal("500"), null, null, "Client dinner approved"));
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.CLOSED);
    }

    @Test
    void recovery_refusedWhileTheCardIsOut_orWhenNothingIsOwed() {
        spent("2500");
        assertThatThrownBy(() -> service.recordRecovery(request.getRequestId(),
                new CardRecoveryRequest(CardRecoveryMethod.EMPLOYEE_REPAYMENT, new BigDecimal("100"), null, null, null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("still with the employee");

        spent("1000");
        returned();
        assertThatThrownBy(() -> service.recordRecovery(request.getRequestId(),
                new CardRecoveryRequest(CardRecoveryMethod.EMPLOYEE_REPAYMENT, new BigDecimal("100"), null, null, null)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Nothing is owed");
        verify(recoveryRepository, never()).save(any());
    }

    @Test
    void cardAssigned_carriesTheLimit_andReject_onlyWhileRequested() {
        request.setStatus(CardRequestStatus.REQUESTED);
        service.cardAssigned(request, assignment);
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.CARD_ASSIGNED);
        assertThat(request.getApprovedLimit()).isEqualByComparingTo("2000");

        service.reject(request.getRequestId(), "too late");
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.CARD_ASSIGNED);

        request.setStatus(CardRequestStatus.REQUESTED);
        service.reject(request.getRequestId(), "too late");
        assertThat(request.getStatus()).isEqualTo(CardRequestStatus.REJECTED);
        assertThat(request.getStatusReason()).isEqualTo("too late");
    }

    @Test
    void cancel_onlyByTheRequester_whileWaiting() {
        request.setStatus(CardRequestStatus.REQUESTED);
        when(currentUserService.getEmployeeId()).thenReturn("9999999");
        assertThatThrownBy(() -> service.cancel(request.getRequestId(), null)).isInstanceOf(AccessDeniedException.class);

        when(currentUserService.getEmployeeId()).thenReturn(EMP);
        var result = service.cancel(request.getRequestId(), null);
        assertThat(result.status()).isEqualTo(CardRequestStatus.CANCELLED);
        assertThatThrownBy(() -> service.cancel(request.getRequestId(), null)).isInstanceOf(BusinessRuleViolationException.class);
    }
}
