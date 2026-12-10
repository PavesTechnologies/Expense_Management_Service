package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

public record SupplementaryPaymentResponse(
        UUID paymentId,
        UUID claimId,
        String claimNumber,
        String employeeId,
        BigDecimal amount,
        String currencyCode,
        String status,
        /** The Finance user whose approval created this payment request (not the employee who claimed). */
        String requestedBy,
        /** When Finance approved the claim and sent it to AP. */
        LocalDateTime requestedAt,
        String paidBy,
        LocalDateTime paidAt,
        String bankReference,
        String paymentMethod,
        LocalDate paymentDate,
        /** The settled report the missed expenses belong to. */
        String reportNumber,
        /** The settled report's title and cost center, so AP sees what the claim is for without a reference number. */
        String reportTitle,
        String costCenterName,
        /** What the employee claimed in total; amount = claimTotal - advanceOffsetAmount. */
        BigDecimal claimTotal,
        /** Part of the claim set against the cash advance's carried-forward balance (zero when none). */
        BigDecimal advanceOffsetAmount,
        /** When the employee submitted the claim. */
        LocalDateTime claimSubmittedAt,
        /** Display names, so screens never show a raw id or email. Null when the person is not in the employee directory. */
        String employeeName,
        String requestedByName,
        String paidByName
) {
}
