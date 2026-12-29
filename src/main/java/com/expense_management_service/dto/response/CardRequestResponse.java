package com.expense_management_service.dto.response;

import com.expense_management_service.enums.CardRecoveryMethod;
import com.expense_management_service.enums.CardRequestStatus;
import com.expense_management_service.enums.CorporateCardRequestStage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A company card request with its money, in the card flow's own terms (never a cash advance).
 *
 * @param stage        who must act while {@code status} is REQUESTED (manager or Finance); null otherwise
 * @param approvedLimit spending limit Finance approved when assigning the card(s)
 * @param spent        charged on the card(s) given for this request while held (live)
 * @param overspend    max(0, spent - approvedLimit); recovered through {@code recoveries}
 * @param outstanding  overspend still to recover
 */
public record CardRequestResponse(
        UUID requestId,
        String requestNumber,
        String employeeId,
        String employeeName,
        String purpose,
        String note,
        LocalDate tripStartDate,
        LocalDate tripEndDate,
        LocalDate neededByDate,
        LocalDate settlementDueDate,
        String currencyCode,
        UUID costCenterId,
        String costCenterCode,
        String costCenterName,
        CardRequestStatus status,
        CorporateCardRequestStage stage,
        String statusReason,
        BigDecimal amountRequested,
        BigDecimal approvedLimit,
        BigDecimal spent,
        BigDecimal overspend,
        BigDecimal recovered,
        BigDecimal outstanding,
        boolean cardWithEmployee,
        List<Card> cards,
        List<Recovery> recoveries,
        LocalDateTime createdAt,
        LocalDateTime closedAt,
        UUID legacyAdvanceId
) {
    /** A card given for the request. */
    public record Card(UUID assignmentId, UUID cardId, String cardLabel, LocalDate assignedFrom, LocalDate returnedOn,
                       LocalDate expectedReturnDate, BigDecimal spendLimit, BigDecimal spent) {
    }

    /** One overspend recovery. */
    public record Recovery(UUID recoveryId, CardRecoveryMethod method, BigDecimal amount, LocalDate effectiveDate,
                           String reference, String note, String recordedBy, LocalDateTime recordedAt) {
    }
}
