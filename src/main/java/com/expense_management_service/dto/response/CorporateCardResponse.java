package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** A corporate card as Admin/Finance (and a manager, for their team) see it. Never carries more than the last 4 digits. */
public record CorporateCardResponse(
        UUID cardId,
        String nickname,
        String lastFour,
        /** "•••• 4321" */
        String maskedNumber,
        String network,
        String issuingBank,
        String cardType,
        UUID glAccountId,
        String glAccountCode,
        String glAccountName,
        UUID currencyId,
        String currencyCode,
        BigDecimal creditLimit,
        String status,
        String statusReason,
        String notes,
        /** "HDFC Bank VISA •••• 4321 (Travel Pool Card 2)" */
        String displayLabel,
        /** Who holds the card now; null when it is with Finance. */
        Holder currentHolder,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public record Holder(UUID assignmentId, String employeeId, String employeeName, LocalDate assignedFrom) {
    }
}
