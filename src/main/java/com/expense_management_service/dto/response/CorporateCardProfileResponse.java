package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** A card configuration, with how many cards use it ({@code cardCount}). */
public record CorporateCardProfileResponse(
        UUID profileId,
        String name,
        String cardType,
        String network,
        String issuingBank,
        UUID currencyId,
        String currencyCode,
        UUID costCenterId,
        String costCenterCode,
        String costCenterName,
        BigDecimal defaultCreditLimit,
        boolean active,
        String notes,
        long cardCount,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
