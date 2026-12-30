package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.CardBudgetResponse;
import com.expense_management_service.dto.response.CardFlowSummaryResponse;
import com.expense_management_service.entity.CardRequest;
import com.expense_management_service.entity.SupplementaryExpenseClaim;
import com.expense_management_service.entity.SupplementaryPayment;
import com.expense_management_service.enums.CardRequestStatus;
import com.expense_management_service.repository.CardRequestRepository;
import com.expense_management_service.repository.SupplementaryExpenseClaimRepository;
import com.expense_management_service.repository.SupplementaryPaymentRepository;
import com.expense_management_service.service.CardBudgetService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MoneyFlowsServiceTest {

    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 31);

    @Mock private EmployeeMoneyReportService employeeMoneyReportService;
    @Mock private SupplementaryExpenseClaimRepository claimRepository;
    @Mock private SupplementaryPaymentRepository paymentRepository;
    @Mock private CardRequestRepository cardRequestRepository;
    @Mock private CardRequestService cardRequestService;
    @Mock private CardBudgetService cardBudgetService;
    @InjectMocks private MoneyFlowsService service;

    private static SupplementaryExpenseClaim claim(String status, String amount, String offset, LocalDateTime submitted) {
        SupplementaryExpenseClaim c = new SupplementaryExpenseClaim();
        c.setClaimId(UUID.randomUUID());
        c.setStatus(status);
        c.setTotalAmount(new BigDecimal(amount));
        c.setAdvanceOffsetAmount(offset != null ? new BigDecimal(offset) : null);
        c.setSubmittedAt(submitted);
        return c;
    }

    @Test
    void supplementary_splitsByStageAndAccountsForEveryApprovedRupee() {
        LocalDateTime dec = LocalDateTime.of(2026, 12, 10, 10, 0);
        var waiting = claim(SupplementaryExpenseClaim.PENDING_FINANCE, "300", null, dec);
        var rejected = claim(SupplementaryExpenseClaim.MANAGER_REJECTED, "200", null, dec);
        var settled = claim(SupplementaryExpenseClaim.SETTLED, "1000", "400", dec);
        var approved = claim(SupplementaryExpenseClaim.APPROVED, "500", null, dec);
        var draft = claim(SupplementaryExpenseClaim.DRAFT, "999", null, dec);
        var lastMonth = claim(SupplementaryExpenseClaim.SETTLED, "777", null, dec.minusMonths(1));
        when(claimRepository.findAll()).thenReturn(List.of(waiting, rejected, settled, approved, draft, lastMonth));
        SupplementaryPayment paid = new SupplementaryPayment();
        paid.setClaim(settled);
        paid.setStatus(SupplementaryPayment.PAID);
        paid.setAmount(new BigDecimal("600"));
        when(paymentRepository.findAll()).thenReturn(List.of(paid));

        var s = service.supplementary(FROM, TO);

        assertThat(s.count()).isEqualTo(4);
        assertThat(s.claimed()).isEqualByComparingTo("2000");
        assertThat(s.inApproval()).isEqualByComparingTo("300");
        assertThat(s.rejected()).isEqualByComparingTo("200");
        assertThat(s.approved()).isEqualByComparingTo("1500");
        assertThat(s.setOffAgainstAdvance()).isEqualByComparingTo("400");
        assertThat(s.paid()).isEqualByComparingTo("600");
        assertThat(s.due()).isEqualByComparingTo("500");
        // approved = set off + paid + due
        assertThat(s.setOffAgainstAdvance().add(s.paid()).add(s.due())).isEqualByComparingTo(s.approved());
    }

    @Test
    void cards_runFromTheCardBudgetToSpendAndRecovery() {
        CardBudgetResponse eng = new CardBudgetResponse(UUID.randomUUID(), UUID.randomUUID(), "ENG", "Engineering", "2026-2027",
                new BigDecimal("100000"), null, null, null, null, null, null, "OK", 1, null, null, null, null, null);
        CardBudgetResponse noBudget = new CardBudgetResponse(null, UUID.randomUUID(), "MKT", "Marketing", "2026-2027",
                null, null, null, null, null, null, null, "NO_BUDGET", 1, null, null, null, null, null);
        when(cardBudgetService.list("2026-2027")).thenReturn(List.of(eng, noBudget));
        CardRequest inRange = CardRequest.builder().requestId(UUID.randomUUID()).status(CardRequestStatus.SETTLEMENT_PENDING)
                .createdAt(LocalDateTime.of(2026, 12, 5, 9, 0)).amountRequested(new BigDecimal("30000"))
                .approvedLimit(new BigDecimal("25000")).overspendAmount(new BigDecimal("1200")).build();
        CardRequest earlier = CardRequest.builder().requestId(UUID.randomUUID()).status(CardRequestStatus.CLOSED)
                .createdAt(LocalDateTime.of(2026, 10, 5, 9, 0)).amountRequested(new BigDecimal("9999")).build();
        when(cardRequestRepository.findAll()).thenReturn(List.of(inRange, earlier));
        when(cardRequestService.summary(any(), any())).thenReturn(new CardFlowSummaryResponse(2, 3, new BigDecimal("60000"),
                new BigDecimal("26200"), new BigDecimal("700"), new BigDecimal("500"), 1, List.of()));

        var c = service.cards(FROM, TO, "2026-2027");

        assertThat(c.budget()).isEqualByComparingTo("100000");
        assertThat(c.budgetedCostCenters()).isEqualTo(1);
        assertThat(c.requests()).isEqualTo(1);
        assertThat(c.requested()).isEqualByComparingTo("30000");
        assertThat(c.approvedLimit()).isEqualByComparingTo("25000");
        assertThat(c.spent()).isEqualByComparingTo("26200");
        assertThat(c.overspend()).isEqualByComparingTo("1200");
        assertThat(c.recovered()).isEqualByComparingTo("500");
        assertThat(c.overspendOpen()).isEqualByComparingTo("700");
        assertThat(c.cardsOut()).isEqualTo(3);
        assertThat(c.limitsOpen()).isEqualByComparingTo("60000");
        assertThat(c.waiting()).isEqualTo(2);
        assertThat(c.settlementPending()).isEqualTo(1);
    }
}
