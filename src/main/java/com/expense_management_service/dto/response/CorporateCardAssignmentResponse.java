package com.expense_management_service.dto.response;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** One period in a card's assignment history. */
public record CorporateCardAssignmentResponse(
        UUID assignmentId,
        UUID cardId,
        String cardLabel,
        String employeeId,
        String employeeName,
        LocalDate assignedFrom,
        /** Last day held (inclusive); null while the employee still holds the card. */
        LocalDate assignedTo,
        boolean current,
        String assignedBy,
        LocalDateTime assignedAt,
        String notes,
        String unassignedBy,
        LocalDateTime unassignedAt,
        String unassignReason
) {
}
