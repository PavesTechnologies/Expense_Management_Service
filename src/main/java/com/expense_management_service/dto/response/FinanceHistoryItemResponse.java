package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One report in Finance Verification's "Verified" or "Queried" history tab - the completed
 * counterpart to {@link FinanceQueueItemResponse} (which only ever holds PENDING reports).
 * {@code verificationStatus} is always {@code VERIFIED} or {@code QUERIED} - there is no
 * "REJECTED" outcome at this level (a query sends the report back for correction instead of
 * terminating it).
 */
public record FinanceHistoryItemResponse(
        UUID reportId,
        String reportNumber,
        String employeeId,
        BigDecimal totalAmount,
        String currencyCode,
        String costCenterName,
        String reportStatus,
        String verificationStatus,
        Integer levelOrder,
        String actedBy,
        LocalDateTime actionedAt,
        String comment,
        /** Where the reimbursement stands after verification: NONE, APPROVED_FOR_PAYMENT (with AP) or PAYMENT_COMPLETED. */
        String paymentRoutingStatus,
        LocalDateTime paymentCompletedAt,
        /** NOT_APPLICABLE, or PENDING/COMPLETED for a client-billable report's invoice handoff. */
        String invoiceHandoffStatus,
        /** The cash advance this report settles, or null for an ordinary expense report. */
        UUID cashAdvanceId,
        String title,
        LocalDateTime submittedAt,
        /** What the company pays the employee: the total less what the linked cash advance covers. */
        BigDecimal reimbursableAmount,
        /** What AP confirmed paying; null until the payment is completed. */
        BigDecimal amountPaid,
        /** The linked advance's request type (e.g. CORPORATE_CARD for a company card trip), or null. */
        String cashAdvanceType
) {
    /** Shape before the linked advance's type was exposed. */
    public FinanceHistoryItemResponse(UUID reportId, String reportNumber, String employeeId, BigDecimal totalAmount,
                                      String currencyCode, String costCenterName, String reportStatus,
                                      String verificationStatus, Integer levelOrder, String actedBy,
                                      LocalDateTime actionedAt, String comment, String paymentRoutingStatus,
                                      LocalDateTime paymentCompletedAt, String invoiceHandoffStatus, UUID cashAdvanceId,
                                      String title, LocalDateTime submittedAt, BigDecimal reimbursableAmount,
                                      BigDecimal amountPaid) {
        this(reportId, reportNumber, employeeId, totalAmount, currencyCode, costCenterName, reportStatus,
                verificationStatus, levelOrder, actedBy, actionedAt, comment, paymentRoutingStatus, paymentCompletedAt,
                invoiceHandoffStatus, cashAdvanceId, title, submittedAt, reimbursableAmount, amountPaid, null);
    }

    /** Shape before the title, submission date and payment figures were exposed. */
    public FinanceHistoryItemResponse(UUID reportId, String reportNumber, String employeeId, BigDecimal totalAmount,
                                      String currencyCode, String costCenterName, String reportStatus,
                                      String verificationStatus, Integer levelOrder, String actedBy,
                                      LocalDateTime actionedAt, String comment, String paymentRoutingStatus,
                                      LocalDateTime paymentCompletedAt, String invoiceHandoffStatus, UUID cashAdvanceId) {
        this(reportId, reportNumber, employeeId, totalAmount, currencyCode, costCenterName, reportStatus,
                verificationStatus, levelOrder, actedBy, actionedAt, comment, paymentRoutingStatus, paymentCompletedAt,
                invoiceHandoffStatus, cashAdvanceId, null, null, null, null, null);
    }
}
