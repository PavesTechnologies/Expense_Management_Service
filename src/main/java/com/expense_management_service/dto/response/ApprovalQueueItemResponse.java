package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** One report currently awaiting this caller's action (§9.1, presence-based "My Approvals"). */
public record ApprovalQueueItemResponse(
        UUID reportId,
        String reportNumber,
        String employeeId,
        BigDecimal totalAmount,
        String currencyCode,
        String costCenterName,
        String reportStatus,
        LocalDateTime submittedAt,
        Integer levelOrder,
        List<PendingLineItemResponse> pendingLineItems,
        List<PendingSplitResponse> pendingSplits,
        boolean eligibleForBulkApprove,
        UUID cashAdvanceId,
        /** The report's own title, shown on My Approvals instead of a list of merchants. */
        String title,
        /** The linked advance's request type (e.g. CORPORATE_CARD for a company card trip), or null. */
        String cashAdvanceType
) {
    /** Shape before the linked advance's type was exposed. */
    public ApprovalQueueItemResponse(UUID reportId, String reportNumber, String employeeId, BigDecimal totalAmount,
                                     String currencyCode, String costCenterName, String reportStatus,
                                     LocalDateTime submittedAt, Integer levelOrder,
                                     List<PendingLineItemResponse> pendingLineItems, List<PendingSplitResponse> pendingSplits,
                                     boolean eligibleForBulkApprove, UUID cashAdvanceId, String title) {
        this(reportId, reportNumber, employeeId, totalAmount, currencyCode, costCenterName, reportStatus, submittedAt,
                levelOrder, pendingLineItems, pendingSplits, eligibleForBulkApprove, cashAdvanceId, title, null);
    }
}
