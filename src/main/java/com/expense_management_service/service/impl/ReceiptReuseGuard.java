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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One bill is claimed once. Tracks a receipt file (by its hash) and a bill's details across expense lines and
 * supplementary claims, so the same bill is never added twice: not on two lines of a report, not on two reports,
 * and not on a report and a supplementary claim.
 */
@Component
@RequiredArgsConstructor
public class ReceiptReuseGuard {

    /** Reports that are not a claim: their receipts may be used again. */
    private static final Set<ReportStatus> NOT_CLAIMED = EnumSet.of(ReportStatus.DRAFT, ReportStatus.REJECTED, ReportStatus.CANCELLED);
    /** Supplementary claims still claiming their bills (a cancelled or rejected one no longer does). */
    static final Set<String> LIVE_CLAIM_STATUSES = Set.of(
            SupplementaryExpenseClaim.DRAFT, SupplementaryExpenseClaim.PENDING_MANAGER, SupplementaryExpenseClaim.PENDING_FINANCE,
            SupplementaryExpenseClaim.CLARIFICATION_REQUIRED, SupplementaryExpenseClaim.APPROVED,
            SupplementaryExpenseClaim.PAYMENT_PENDING, SupplementaryExpenseClaim.SETTLED);

    private final ReceiptRepository receiptRepository;
    private final SupplementaryExpenseClaimRepository claimRepository;

    /**
     * Refuses a receipt file for {@code lineItemId} on {@code report} when the same file is already on another line
     * of this report, on a line of a submitted report, or on a live supplementary claim. {@code receiptId} is the
     * receipt being attached itself (null for a new upload); copies that are on nothing are ignored.
     */
    public void assertFileNotUsedElsewhere(String fileHash, UUID receiptId, UUID lineItemId, ExpenseReport report) {
        if (fileHash == null || fileHash.isBlank()) {
            return;
        }
        for (Receipt other : receiptRepository.findByFileHash(fileHash)) {
            if (receiptId != null && receiptId.equals(other.getReceiptId())) {
                continue;
            }
            SupplementaryClaimItem item = other.getSupplementaryClaimItem();
            if (item != null && item.getClaim() != null && LIVE_CLAIM_STATUSES.contains(item.getClaim().getStatus())) {
                throw new BusinessRuleViolationException("This receipt is already claimed on supplementary claim "
                        + item.getClaim().getClaimNumber() + ". The same receipt can't be claimed twice.");
            }
            ExpenseLineItem otherLine = other.getLineItem();
            if (otherLine == null || other.getReport() == null) {
                continue;
            }
            if (lineItemId != null && otherLine.getLineItemId().equals(lineItemId)) {
                if (Receipt.ATTACHMENT_LATE.equals(other.getAttachmentKind())) {
                    continue;
                }
                throw new BusinessRuleViolationException("This receipt is already attached to this expense.");
            }
            boolean sameReport = report != null && Objects.equals(other.getReport().getReportId(), report.getReportId());
            if (sameReport) {
                throw new BusinessRuleViolationException("This receipt is already attached to another expense on this report ("
                        + describe(otherLine.getMerchantName(), otherLine.getExpenseDate(), null, otherLine.getAmount())
                        + "). Add each bill once.");
            }
            if (!NOT_CLAIMED.contains(other.getReport().getReportStatus())) {
                throw new BusinessRuleViolationException("This receipt has already been claimed on expense report "
                        + other.getReport().getReportNumber() + ". The same receipt can't be claimed twice.");
            }
        }
    }

    /**
     * Refuses an expense line on {@code report} for a bill (same date, category, amount, currency and merchant)
     * that is already on a live supplementary claim for the report.
     */
    public void assertBillNotOnASupplementaryClaim(ExpenseReport report, LocalDate date, UUID categoryId, BigDecimal amount,
                                                   String currencyCode, String merchant) {
        if (report == null || report.getReportId() == null) {
            return;
        }
        for (SupplementaryExpenseClaim claim : claimRepository.findByOriginal_ReportIdAndStatusIn(report.getReportId(), LIVE_CLAIM_STATUSES)) {
            for (SupplementaryClaimItem item : claim.getItems()) {
                if (sameBill(item, date, categoryId, amount, currencyCode, merchant)) {
                    throw new BusinessRuleViolationException("This expense is already claimed on supplementary claim "
                            + claim.getClaimNumber() + " (" + describe(item.getMerchantName(), item.getExpenseDate(),
                            item.getCurrencyCode(), item.getAmount()) + "). The same bill can't be claimed twice.");
                }
            }
        }
    }

    static boolean sameBill(SupplementaryClaimItem item, LocalDate date, UUID categoryId, BigDecimal amount,
                            String currency, String merchant) {
        if (item.getExpenseDate() == null || !item.getExpenseDate().equals(date)) {
            return false;
        }
        if (item.getCategoryId() == null || !item.getCategoryId().equals(categoryId)) {
            return false;
        }
        if (item.getAmount() == null || amount == null || item.getAmount().compareTo(amount) != 0) {
            return false;
        }
        if (currency != null && item.getCurrencyCode() != null && !currency.equalsIgnoreCase(item.getCurrencyCode())) {
            return false;
        }
        String a = merchantKey(item.getMerchantName());
        String b = merchantKey(merchant);
        return a.isEmpty() || b.isEmpty() || a.equals(b);
    }

    /** "The Food Court" and "THE FOOD-COURT" are the same merchant. */
    private static String merchantKey(String merchant) {
        return merchant == null ? "" : merchant.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String describe(String merchant, LocalDate date, String currency, BigDecimal amount) {
        return (merchant != null && !merchant.isBlank() ? merchant.trim() + ", " : "") + date + ", "
                + (currency != null ? currency + " " : "") + (amount != null ? amount.setScale(2, RoundingMode.HALF_UP).toPlainString() : "");
    }
}
