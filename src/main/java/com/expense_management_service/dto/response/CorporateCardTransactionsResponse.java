package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Everything charged on a corporate card during one issue (assignment), line by line, with what the trip asked for.
 *
 * @param requestedLabel  what {@code requestedAmount} is: "Cash advance requested" or "Expense report total"; null with no trip
 * @param requestedAmount the linked cash advance's approved (else requested) amount, or the linked report's total
 * @param usedAmount      sum of the card lines' base amounts (the line amount when no base amount was computed)
 */
public record CorporateCardTransactionsResponse(
        UUID assignmentId,
        String employeeId,
        String employeeName,
        LocalDate assignedFrom,
        LocalDate assignedTo,
        CorporateCardTripResponse trip,
        String requestedLabel,
        BigDecimal requestedAmount,
        BigDecimal usedAmount,
        String currencyCode,
        List<Line> lines
) {
    /** One expense paid with the card. */
    public record Line(
            UUID lineItemId,
            LocalDate expenseDate,
            String merchantName,
            String categoryName,
            String description,
            BigDecimal amount,
            String currencyCode,
            BigDecimal baseAmount,
            String lineStatus,
            UUID reportId,
            String reportNumber,
            String reportTitle,
            String reportStatus
    ) {
    }
}
