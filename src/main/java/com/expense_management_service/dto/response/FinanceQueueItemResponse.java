package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** One report currently in this caller's Finance queue - the Finance-level equivalent of {@code ApprovalQueueItemResponse}. */
public record FinanceQueueItemResponse(
        UUID reportId,
        String reportNumber,
        String employeeId,
        BigDecimal totalAmount,
        String currencyCode,
        String costCenterName,
        String reportStatus,
        LocalDateTime submittedAt,
        Integer levelOrder,
        List<FinancePendingLineItemResponse> pendingLineItems,
        /** The cash advance this report settles, or null for an ordinary expense report. */
        UUID cashAdvanceId,
        /** The report's own title, shown on My Approvals instead of a list of merchants. */
        String title,
        /** What the company pays the employee: the total less what the linked cash advance covers (set at approval). */
        BigDecimal reimbursableAmount,
        /** The employee's reason when the report was submitted after its deadline; null when on time. */
        String lateSubmissionReason,
        /** The linked advance's request type (e.g. CORPORATE_CARD for a company card trip), or null. */
        String cashAdvanceType
) {
    /** Shape before the linked advance's type was exposed. */
    public FinanceQueueItemResponse(UUID reportId, String reportNumber, String employeeId, BigDecimal totalAmount,
                                    String currencyCode, String costCenterName, String reportStatus,
                                    LocalDateTime submittedAt, Integer levelOrder,
                                    List<FinancePendingLineItemResponse> pendingLineItems, UUID cashAdvanceId, String title,
                                    BigDecimal reimbursableAmount, String lateSubmissionReason) {
        this(reportId, reportNumber, employeeId, totalAmount, currencyCode, costCenterName, reportStatus, submittedAt,
                levelOrder, pendingLineItems, cashAdvanceId, title, reimbursableAmount, lateSubmissionReason, null);
    }

    /** Shape before the reimbursable amount and late reason were exposed. */
    public FinanceQueueItemResponse(UUID reportId, String reportNumber, String employeeId, BigDecimal totalAmount,
                                    String currencyCode, String costCenterName, String reportStatus,
                                    LocalDateTime submittedAt, Integer levelOrder,
                                    List<FinancePendingLineItemResponse> pendingLineItems, UUID cashAdvanceId, String title) {
        this(reportId, reportNumber, employeeId, totalAmount, currencyCode, costCenterName, reportStatus, submittedAt,
                levelOrder, pendingLineItems, cashAdvanceId, title, null, null, null);
    }
}
