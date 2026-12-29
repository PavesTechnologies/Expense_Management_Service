package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Finance bypassed (part of) the salary deduction of a company card request's excess spend.
 *
 * @param outstandingAfter what is still owed on the card request after the bypass
 * @param status           the card request's status after it (CLOSED when nothing is owed any more)
 */
public record CardDeductionBypassResponse(
        UUID advanceId,
        UUID repaymentId,
        BigDecimal amount,
        String reason,
        String bypassedBy,
        LocalDateTime bypassedAt,
        BigDecimal outstandingAfter,
        String status
) {
}
