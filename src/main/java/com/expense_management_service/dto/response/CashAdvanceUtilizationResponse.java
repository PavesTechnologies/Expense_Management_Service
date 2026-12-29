package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Server-calculated utilization of one cash advance. The frontend displays these values as they are and
 * never recomputes them. All money is in the advance's currency (line amounts are read in base currency).
 */
public record CashAdvanceUtilizationResponse(
        UUID advanceId,
        String currencyCode,
        BigDecimal advanceAmount,
        /** Sum of every line on the linked reports, company-card lines included (they count against the advance). */
        BigDecimal claimedAmount,
        /** Lines whose line-level review is fully APPROVED. */
        BigDecimal approvedAmount,
        /** Lines sent back for correction (NEEDS_CORRECTION). */
        BigDecimal returnedAmount,
        /** Lines still awaiting a decision, including lines never reviewed. */
        BigDecimal pendingReviewAmount,
        /** Active budget reservations held by the linked reports (submitted, not yet paid). */
        BigDecimal submittedReservationAmount,
        /** Sum of applied offsets: approved expense that has been set against the advance. */
        BigDecimal approvedUtilization,
        BigDecimal totalRepaidAmount,
        int repaymentCount,
        /** Stored outstanding balance on the advance. */
        BigDecimal outstandingBalance,
        /** True when advanceAmount - approvedUtilization - totalRepaidAmount equals the stored outstanding balance. */
        boolean balanceConsistent,
        String advanceStatus,
        /**
         * CLOSED, REPAYMENT_DUE (part of the balance can be settled now), AWAITING_EXPENSE_APPROVAL (the whole balance is
         * held for expenses still in approval), REIMBURSEMENT_DUE or PENDING_CLOSURE (zero balance, not yet closed).
         */
        String closureStatus,
        boolean closed,
        /**
         * Unpaid part of the approved linked reports' reimbursable amounts. The advance stays open until this is paid.
         * A report still in approval owes nothing yet: its reimbursable amount is only fixed at approval.
         */
        BigDecimal reimbursementOwedAmount,
        List<LinkedReport> linkedReports,
        List<CategoryUtilization> categories,
        /** Claimed on linked reports that are not approved yet (draft, in approval, sent back). Not set against the advance yet. */
        BigDecimal inApprovalAmount,
        /**
         * The part of the outstanding balance that can be settled now, by salary deduction or carry forward: the
         * outstanding balance less what is held for expenses in approval. Never negative.
         */
        BigDecimal settleableAmount,
        /**
         * Only on a company card request: the card limit, what was charged, the excess over the limit (what the employee
         * owes back), and how it was cleared. Null on a cash advance.
         */
        CardSettlement card
) {

    /** Without the card part: a cash advance. */
    public CashAdvanceUtilizationResponse(UUID advanceId, String currencyCode, BigDecimal advanceAmount, BigDecimal claimedAmount,
                                          BigDecimal approvedAmount, BigDecimal returnedAmount, BigDecimal pendingReviewAmount,
                                          BigDecimal submittedReservationAmount, BigDecimal approvedUtilization,
                                          BigDecimal totalRepaidAmount, int repaymentCount, BigDecimal outstandingBalance,
                                          boolean balanceConsistent, String advanceStatus, String closureStatus, boolean closed,
                                          BigDecimal reimbursementOwedAmount, List<LinkedReport> linkedReports,
                                          List<CategoryUtilization> categories, BigDecimal inApprovalAmount,
                                          BigDecimal settleableAmount) {
        this(advanceId, currencyCode, advanceAmount, claimedAmount, approvedAmount, returnedAmount, pendingReviewAmount,
                submittedReservationAmount, approvedUtilization, totalRepaidAmount, repaymentCount, outstandingBalance,
                balanceConsistent, advanceStatus, closureStatus, closed, reimbursementOwedAmount, linkedReports, categories,
                inApprovalAmount, settleableAmount, null);
    }

    /**
     * A company card request settled like a cash advance.
     *
     * @param acceptedAmount  the spend limit(s) of the card(s) given, else the approved amount
     * @param spentAmount     charged on the card(s) by the employee while holding them
     * @param excessAmount    spent above the accepted amount: what the employee owes back
     * @param recoveredAmount cleared by salary deduction or repayment
     * @param bypassedAmount  cleared by Finance's bypass (no deduction), with the reasons in {@code bypasses}
     * @param cardReturned    every card given for it is back with Finance (settling comes after that)
     */
    public record CardSettlement(
            BigDecimal acceptedAmount,
            BigDecimal spentAmount,
            BigDecimal excessAmount,
            BigDecimal recoveredAmount,
            BigDecimal bypassedAmount,
            boolean cardGiven,
            boolean cardReturned,
            List<CardBypass> bypasses
    ) {
    }

    /** One bypass Finance recorded instead of a salary deduction. */
    public record CardBypass(
            UUID repaymentId,
            BigDecimal amount,
            String reason,
            String bypassedBy,
            java.time.LocalDateTime bypassedAt
    ) {
    }

    public record LinkedReport(
            UUID reportId,
            String reportNumber,
            String reportStatus,
            BigDecimal claimedAmount,
            BigDecimal reservedAmount
    ) {
    }

    public record CategoryUtilization(
            UUID categoryId,
            String categoryCode,
            String categoryName,
            boolean receiptRequired,
            int lineCount,
            /** Lines in a receipt-required category with no receipt attached. */
            int missingReceiptCount,
            BigDecimal claimedAmount,
            BigDecimal approvedAmount,
            BigDecimal returnedAmount,
            BigDecimal pendingReviewAmount,
            List<LineUtilization> lines
    ) {
    }

    public record LineUtilization(
            UUID lineItemId,
            UUID reportId,
            LocalDate expenseDate,
            String merchantName,
            String description,
            BigDecimal claimedAmount,
            /** APPROVED, RETURNED, PENDING_REVIEW or NOT_REVIEWED. */
            String verificationStatus,
            List<ReceiptLink> receipts
    ) {
    }

    /** Metadata only. The frontend fetches a pre-signed URL from /xms/employee/receipts/{receiptId}/view on demand. */
    public record ReceiptLink(
            UUID receiptId,
            String originalFileName,
            String contentType
    ) {
    }
}
