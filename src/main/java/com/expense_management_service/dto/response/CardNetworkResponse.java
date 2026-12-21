package com.expense_management_service.dto.response;

import java.time.LocalDateTime;
import java.util.UUID;

/** A card network in the network master, with how many configurations and cards use it. */
public record CardNetworkResponse(
        UUID networkId,
        String networkCode,
        String networkName,
        boolean active,
        long configurationCount,
        long cardCount,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
