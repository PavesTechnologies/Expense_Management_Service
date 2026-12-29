package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** An installment plan and its months, in order. Amounts are in the advance's currency. */
public record SalaryDeductionPlanResponse(
        UUID planId,
        UUID advanceId,
        String status,
        BigDecimal totalAmount,
        /** What Payroll has actually deducted under this plan. */
        BigDecimal recoveredAmount,
        /** Still planned in months not yet sent to Payroll. */
        BigDecimal scheduledAmount,
        String currencyCode,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime closedAt,
        String closeReason,
        List<Installment> installments
) {
    public record Installment(
            UUID installmentId,
            int sequence,
            String payrollMonth,
            BigDecimal plannedAmount,
            BigDecimal carriedInAmount,
            String status,
            BigDecimal requestedAmount,
            BigDecimal actualAmount,
            String payrollRequestId,
            LocalDateTime requestedAt,
            LocalDateTime settledAt,
            String note
    ) {
    }
}
