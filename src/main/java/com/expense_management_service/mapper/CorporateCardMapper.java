package com.expense_management_service.mapper;

import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.response.CardCostCenterResponse;
import com.expense_management_service.dto.response.CorporateCardAssignmentResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.dto.response.CorporateCardUsageResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.CostCenter;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

@Component
public class CorporateCardMapper {

    /** Copies the editable fields; the GL account and currency are resolved and set by the service. */
    public void applyRequest(CorporateCard entity, CorporateCardRequest request) {
        entity.setNickname(request.nickname().trim());
        entity.setLastFour(request.lastFour().trim());
        entity.setNetwork(request.network());
        entity.setIssuingBank(request.issuingBank().trim());
        entity.setCardType(request.cardType());
        entity.setCreditLimit(request.creditLimit());
        entity.setNotes(trimToNull(request.notes()));
    }

    public CorporateCardResponse toResponse(CorporateCard card, CorporateCardAssignment current, String holderName) {
        return toResponse(card, current, holderName, null, null);
    }

    /** {@code trip} is the holder's trip (null when none); {@code today} decides whether the card is overdue. */
    public CorporateCardResponse toResponse(CorporateCard card, CorporateCardAssignment current, String holderName,
                                            CorporateCardTripResponse trip, LocalDate today) {
        return toResponse(card, current, holderName, trip, today, null);
    }

    /** As above; {@code handBackReportedAt} is when the holder said they handed the card back (null when not). */
    public CorporateCardResponse toResponse(CorporateCard card, CorporateCardAssignment current, String holderName,
                                            CorporateCardTripResponse trip, LocalDate today,
                                            java.time.LocalDateTime handBackReportedAt) {
        return toResponse(card, current, holderName, trip, today, handBackReportedAt, null);
    }

    /** As above, with what has been charged on the card ({@code spend}, null when not computed). */
    public CorporateCardResponse toResponse(CorporateCard card, CorporateCardAssignment current, String holderName,
                                            CorporateCardTripResponse trip, LocalDate today,
                                            java.time.LocalDateTime handBackReportedAt,
                                            CorporateCardResponse.Spend spend) {
        var currency = card.getCurrency();
        return new CorporateCardResponse(
                card.getCardId(),
                card.getNickname(),
                card.getLastFour(),
                card.maskedNumber(),
                card.getNetwork(),
                card.getIssuingBank(),
                card.getCardType() != null ? card.getCardType().name() : null,
                currency != null ? currency.getCurrencyId() : null,
                currency != null ? currency.getCurrencyCode() : null,
                card.getCreditLimit(),
                card.getStatus() != null ? card.getStatus().name() : null,
                card.getStatusReason(),
                card.getNotes(),
                card.displayLabel(),
                current == null ? null : new CorporateCardResponse.Holder(current.getAssignmentId(),
                        current.getEmployeeId(), holderName, current.getAssignedFrom(),
                        trip, current.getExpectedReturnDate(), isOverdue(current, today), handBackReportedAt,
                        current.getSpendLimit()),
                card.getCreatedBy(),
                card.getCreatedAt(),
                card.getUpdatedAt(),
                spend,
                cardCostCenter(card),
                card.getProfile() == null ? null : new CorporateCardResponse.ProfileRef(
                        card.getProfile().getProfileId(), card.getProfile().getName()));
    }

    /**
     * Where the card itself says its spend goes: CARD for any card with its own cost center (for a named card, the
     * department it belongs to), HOME for a named card without one (the holder's home cost center, so no id here),
     * TRIP for a pooled card without one.
     */
    public static CardCostCenterResponse cardCostCenter(CorporateCard card) {
        if (card.getCostCenter() != null) {
            return costCenter(card.getCostCenter(), CardCostCenterResponse.CARD);
        }
        if (card.getCardType() == com.expense_management_service.enums.CorporateCardType.INDIVIDUAL) {
            return new CardCostCenterResponse(null, null, null, CardCostCenterResponse.HOME);
        }
        return new CardCostCenterResponse(null, null, null, CardCostCenterResponse.TRIP);
    }

    public static CardCostCenterResponse costCenter(CostCenter cc, String source) {
        return cc == null ? null
                : new CardCostCenterResponse(cc.getCostCenterId(), cc.getCostCenterCode(), cc.getCostCenterName(), source);
    }

    public CorporateCardAssignmentResponse toAssignmentResponse(CorporateCardAssignment a, String employeeName) {
        return toAssignmentResponse(a, employeeName, null, null, List.of());
    }

    public CorporateCardAssignmentResponse toAssignmentResponse(CorporateCardAssignment a, String employeeName,
                                                                CorporateCardTripResponse trip, LocalDate today,
                                                                List<CorporateCardUsageResponse> usage) {
        return toAssignmentResponse(a, employeeName, trip, today, usage, null);
    }

    public CorporateCardAssignmentResponse toAssignmentResponse(CorporateCardAssignment a, String employeeName,
                                                                CorporateCardTripResponse trip, LocalDate today,
                                                                List<CorporateCardUsageResponse> usage,
                                                                com.expense_management_service.dto.response.CorporateCardRecoveryResponse recovery) {
        return new CorporateCardAssignmentResponse(
                a.getAssignmentId(),
                a.getCard().getCardId(),
                a.getCard().displayLabel(),
                a.getEmployeeId(),
                employeeName,
                a.getAssignedFrom(),
                a.getAssignedTo(),
                a.isCurrent(),
                a.getAssignedBy(),
                a.getAssignedAt(),
                a.getNotes(),
                a.getUnassignedBy(),
                a.getUnassignedAt(),
                a.getUnassignReason(),
                trip,
                a.getExpectedReturnDate(),
                isOverdue(a, today),
                usage == null ? List.of() : usage,
                a.getSpendLimit(),
                usage == null ? null : usage.stream()
                        .map(u -> u.amount() == null ? java.math.BigDecimal.ZERO : u.amount())
                        .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add),
                recovery);
    }

    public EmployeeCorporateCardResponse toEmployeeResponse(CorporateCardAssignment a, boolean selectable) {
        return toEmployeeResponse(a, selectable, null, null);
    }

    public EmployeeCorporateCardResponse toEmployeeResponse(CorporateCardAssignment a, boolean selectable,
                                                            CorporateCardTripResponse trip, String unavailableReason) {
        return toEmployeeResponse(a, selectable, trip, unavailableReason, null);
    }

    public EmployeeCorporateCardResponse toEmployeeResponse(CorporateCardAssignment a, boolean selectable,
                                                            CorporateCardTripResponse trip, String unavailableReason,
                                                            java.time.LocalDateTime handBackReportedAt) {
        return toEmployeeResponse(a, selectable, trip, unavailableReason, handBackReportedAt, null, null);
    }

    /** As above, with what was charged during this holding ({@code spent}, null when not computed) in {@code currencyCode}. */
    public EmployeeCorporateCardResponse toEmployeeResponse(CorporateCardAssignment a, boolean selectable,
                                                            CorporateCardTripResponse trip, String unavailableReason,
                                                            java.time.LocalDateTime handBackReportedAt,
                                                            java.math.BigDecimal spent, String currencyCode) {
        return toEmployeeResponse(a, selectable, trip, unavailableReason, handBackReportedAt, spent, currencyCode, null);
    }

    /** As above, with why the holder cannot hand the card back yet ({@code returnBlockers}, null when not checked). */
    public EmployeeCorporateCardResponse toEmployeeResponse(CorporateCardAssignment a, boolean selectable,
                                                            CorporateCardTripResponse trip, String unavailableReason,
                                                            java.time.LocalDateTime handBackReportedAt,
                                                            java.math.BigDecimal spent, String currencyCode,
                                                            java.util.List<String> returnBlockers) {
        return toEmployeeResponse(a, selectable, trip, unavailableReason, handBackReportedAt, spent, currencyCode,
                returnBlockers, null);
    }

    /** As above, with the cost center an expense on this card defaults to ({@code defaultCostCenter}, null when none). */
    public EmployeeCorporateCardResponse toEmployeeResponse(CorporateCardAssignment a, boolean selectable,
                                                            CorporateCardTripResponse trip, String unavailableReason,
                                                            java.time.LocalDateTime handBackReportedAt,
                                                            java.math.BigDecimal spent, String currencyCode,
                                                            java.util.List<String> returnBlockers,
                                                            CardCostCenterResponse defaultCostCenter) {
        CorporateCard card = a.getCard();
        return new EmployeeCorporateCardResponse(
                card.getCardId(),
                a.getAssignmentId(),
                card.getNickname(),
                card.maskedNumber(),
                card.getNetwork(),
                card.getIssuingBank(),
                card.getCardType() != null ? card.getCardType().name() : null,
                card.getStatus() != null ? card.getStatus().name() : null,
                card.displayLabel(),
                a.getAssignedFrom(),
                a.getAssignedTo(),
                a.isCurrent(),
                selectable,
                trip,
                a.getExpectedReturnDate(),
                selectable ? null : unavailableReason,
                a.isCurrent() ? handBackReportedAt : null,
                a.getSpendLimit(),
                spent,
                currencyCode,
                a.isCurrent() ? returnBlockers : null,
                defaultCostCenter);
    }

    /** Still held after the day it was due back. False when no date was given or {@code today} is unknown. */
    /** Only pooled cards can be overdue: a named card stays with its holder, whatever return date an old row carries. */
    public static boolean isOverdue(CorporateCardAssignment a, LocalDate today) {
        return a != null && a.isCurrent() && today != null && a.getExpectedReturnDate() != null
                && (a.getCard() == null || a.getCard().getCardType() != com.expense_management_service.enums.CorporateCardType.INDIVIDUAL)
                && today.isAfter(a.getExpectedReturnDate());
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
