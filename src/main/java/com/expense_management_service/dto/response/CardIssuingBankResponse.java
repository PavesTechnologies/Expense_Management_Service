package com.expense_management_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/** A bank in the card bank master, with how many configurations and cards use it. */
public record CardIssuingBankResponse(
        UUID bankId,
        String bankName,
        String bankCode,
        boolean active,
        long configurationCount,
        long cardCount,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
