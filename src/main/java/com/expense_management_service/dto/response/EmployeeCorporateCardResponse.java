package com.expense_management_service.dto.response;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A card as the employee sees it: one row per period they held it. {@code selectable} says whether it can be chosen
 * on an expense dated {@code onDate} (the employee held it that day and the card is ACTIVE); false when no date was
 * asked for.
 */
public record EmployeeCorporateCardResponse(
        UUID cardId,
        UUID assignmentId,
        String nickname,
        String maskedNumber,
        String network,
        String issuingBank,
        String cardType,
        String cardStatus,
        String displayLabel,
        LocalDate assignedFrom,
        LocalDate assignedTo,
        boolean current,
        boolean selectable,
        /** The trip the card was given for; null when none was named. */
        CorporateCardTripResponse trip,
        LocalDate expectedReturnDate,
        /** Why the card cannot be chosen on the asked date/report; null when it can (or nothing was asked). */
        String unavailableReason,
        /** When the employee told Finance they handed this card back; null when they have not (or it is returned). */
        java.time.LocalDateTime handBackReportedAt,
        /** Most that may be charged during this holding (base currency); null when Finance set no limit. */
        java.math.BigDecimal spendLimit,
        /** Charged on the card during this holding so far (base currency). */
        java.math.BigDecimal spent,
        /** Currency of {@code spendLimit} and {@code spent}: the organization base currency. */
        String limitCurrencyCode,
        /**
         * Why the holder cannot hand the card back yet: one line per report whose expenses on this card are not yet
         * approved by the Manager and Finance. Empty when it can be returned; null when not checked (past holdings).
         */
        java.util.List<String> returnBlockers,
        /**
         * The cost center an expense on this card defaults to (the employee can still change it on the line); null
         * when none could be worked out or the card cannot be chosen on the asked date/report.
         */
        CardCostCenterResponse defaultCostCenter
) {
    /** The form without a default cost center. */
    public EmployeeCorporateCardResponse(UUID cardId, UUID assignmentId, String nickname, String maskedNumber,
                                         String network, String issuingBank, String cardType, String cardStatus,
                                         String displayLabel, LocalDate assignedFrom, LocalDate assignedTo,
                                         boolean current, boolean selectable, CorporateCardTripResponse trip,
                                         LocalDate expectedReturnDate, String unavailableReason,
                                         java.time.LocalDateTime handBackReportedAt, java.math.BigDecimal spendLimit,
                                         java.math.BigDecimal spent, String limitCurrencyCode,
                                         java.util.List<String> returnBlockers) {
        this(cardId, assignmentId, nickname, maskedNumber, network, issuingBank, cardType, cardStatus, displayLabel,
                assignedFrom, assignedTo, current, selectable, trip, expectedReturnDate, unavailableReason,
                handBackReportedAt, spendLimit, spent, limitCurrencyCode, returnBlockers, null);
    }

    /** The form without return blockers. */
    public EmployeeCorporateCardResponse(UUID cardId, UUID assignmentId, String nickname, String maskedNumber,
                                         String network, String issuingBank, String cardType, String cardStatus,
                                         String displayLabel, LocalDate assignedFrom, LocalDate assignedTo,
                                         boolean current, boolean selectable, CorporateCardTripResponse trip,
                                         LocalDate expectedReturnDate, String unavailableReason,
                                         java.time.LocalDateTime handBackReportedAt, java.math.BigDecimal spendLimit,
                                         java.math.BigDecimal spent, String limitCurrencyCode) {
        this(cardId, assignmentId, nickname, maskedNumber, network, issuingBank, cardType, cardStatus, displayLabel,
                assignedFrom, assignedTo, current, selectable, trip, expectedReturnDate, unavailableReason,
                handBackReportedAt, spendLimit, spent, limitCurrencyCode, null);
    }

    /** The form without spend figures. */
    public EmployeeCorporateCardResponse(UUID cardId, UUID assignmentId, String nickname, String maskedNumber,
                                         String network, String issuingBank, String cardType, String cardStatus,
                                         String displayLabel, LocalDate assignedFrom, LocalDate assignedTo,
                                         boolean current, boolean selectable, CorporateCardTripResponse trip,
                                         LocalDate expectedReturnDate, String unavailableReason,
                                         java.time.LocalDateTime handBackReportedAt) {
        this(cardId, assignmentId, nickname, maskedNumber, network, issuingBank, cardType, cardStatus, displayLabel,
                assignedFrom, assignedTo, current, selectable, trip, expectedReturnDate, unavailableReason,
                handBackReportedAt, null, null, null);
    }
}
