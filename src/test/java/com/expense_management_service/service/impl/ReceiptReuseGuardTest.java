package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.Receipt;
import com.expense_management_service.entity.SupplementaryClaimItem;
import com.expense_management_service.entity.SupplementaryExpenseClaim;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.ReceiptRepository;
import com.expense_management_service.repository.SupplementaryExpenseClaimRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** One bill is claimed once: across lines of a report, across reports, and between a report and its supplementary claims. */
@ExtendWith(MockitoExtension.class)
class ReceiptReuseGuardTest {

    @Mock ReceiptRepository receiptRepository;
    @Mock SupplementaryExpenseClaimRepository claimRepository;

    private static final String HASH = "3131aede";
    private static final LocalDate RIDE = LocalDate.of(2026, 12, 12);
    private final UUID conveyance = UUID.randomUUID();

    private ReceiptReuseGuard guard() {
        return new ReceiptReuseGuard(receiptRepository, claimRepository);
    }

    private static ExpenseReport report(ReportStatus status) {
        return ExpenseReport.builder().reportId(UUID.randomUUID()).reportNumber("EXP-1").reportStatus(status).build();
    }

    private static Receipt onLine(ExpenseReport report) {
        ExpenseLineItem line = ExpenseLineItem.builder().lineItemId(UUID.randomUUID()).merchantName("TAXI")
                .expenseDate(RIDE).amount(new BigDecimal("250")).build();
        return Receipt.builder().receiptId(UUID.randomUUID()).report(report).lineItem(line).fileHash(HASH).build();
    }

    private SupplementaryExpenseClaim claim(String status) {
        SupplementaryExpenseClaim claim = SupplementaryExpenseClaim.builder().claimId(UUID.randomUUID())
                .claimNumber("SUP-20261223-BB7847").status(status).build();
        SupplementaryClaimItem item = SupplementaryClaimItem.builder().claimItemId(UUID.randomUUID()).claim(claim)
                .merchantName("Taxi").expenseDate(RIDE).categoryId(conveyance).amount(new BigDecimal("250.00")).currencyCode("INR").build();
        claim.getItems().add(item);
        return claim;
    }

    private static Receipt onSupplementary(SupplementaryExpenseClaim claim) {
        return Receipt.builder().receiptId(UUID.randomUUID()).supplementaryClaimItem(claim.getItems().get(0)).fileHash(HASH).build();
    }

    @Test
    void aReceiptOnALiveSupplementaryClaim_cannotBecomeAnExpense() {
        when(receiptRepository.findByFileHash(HASH)).thenReturn(List.of(onSupplementary(claim(SupplementaryExpenseClaim.SETTLED))));

        assertThatThrownBy(() -> guard().assertFileNotUsedElsewhere(HASH, UUID.randomUUID(), null, report(ReportStatus.DRAFT)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("SUP-20261223-BB7847");
    }

    @Test
    void aReceiptOnACancelledSupplementaryClaim_isFreeAgain() {
        when(receiptRepository.findByFileHash(HASH)).thenReturn(List.of(onSupplementary(claim(SupplementaryExpenseClaim.CANCELLED))));

        assertThatCode(() -> guard().assertFileNotUsedElsewhere(HASH, UUID.randomUUID(), null, report(ReportStatus.DRAFT)))
                .doesNotThrowAnyException();
    }

    @Test
    void theSameReceipt_onAnotherLineOfTheSameDraftReport_isRefused() {
        ExpenseReport draft = report(ReportStatus.DRAFT);
        when(receiptRepository.findByFileHash(HASH)).thenReturn(List.of(onLine(draft)));

        assertThatThrownBy(() -> guard().assertFileNotUsedElsewhere(HASH, UUID.randomUUID(), UUID.randomUUID(), draft))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("another expense on this report");
    }

    @Test
    void theSameReceipt_onASubmittedReport_isRefused_butADraftElsewhereIsNotAClaim() {
        when(receiptRepository.findByFileHash(HASH)).thenReturn(List.of(onLine(report(ReportStatus.APPROVED))));
        assertThatThrownBy(() -> guard().assertFileNotUsedElsewhere(HASH, null, UUID.randomUUID(), report(ReportStatus.DRAFT)))
                .hasMessageContaining("already been claimed on expense report EXP-1");

        when(receiptRepository.findByFileHash(HASH)).thenReturn(List.of(onLine(report(ReportStatus.DRAFT))));
        assertThatCode(() -> guard().assertFileNotUsedElsewhere(HASH, null, UUID.randomUUID(), report(ReportStatus.DRAFT)))
                .doesNotThrowAnyException();
    }

    @Test
    void theReceiptBeingConfirmed_andUnusedCopies_doNotCount() {
        Receipt self = Receipt.builder().receiptId(UUID.randomUUID()).fileHash(HASH).build();
        Receipt unusedCopy = Receipt.builder().receiptId(UUID.randomUUID()).fileHash(HASH).build();
        when(receiptRepository.findByFileHash(HASH)).thenReturn(List.of(self, unusedCopy));

        assertThatCode(() -> guard().assertFileNotUsedElsewhere(HASH, self.getReceiptId(), null, report(ReportStatus.DRAFT)))
                .doesNotThrowAnyException();
    }

    @Test
    void aBillAlreadyOnASupplementaryClaim_cannotBeAddedToTheReport() {
        ExpenseReport report = report(ReportStatus.APPROVED);
        when(claimRepository.findByOriginal_ReportIdAndStatusIn(eq(report.getReportId()), any()))
                .thenReturn(List.of(claim(SupplementaryExpenseClaim.SETTLED)));

        assertThatThrownBy(() -> guard().assertBillNotOnASupplementaryClaim(report, RIDE, conveyance, new BigDecimal("250"), "INR", "TAXI"))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("SUP-20261223-BB7847");
        // another bill is fine
        assertThatCode(() -> guard().assertBillNotOnASupplementaryClaim(report, RIDE, conveyance, new BigDecimal("180"), "INR", "TAXI"))
                .doesNotThrowAnyException();
    }
}
