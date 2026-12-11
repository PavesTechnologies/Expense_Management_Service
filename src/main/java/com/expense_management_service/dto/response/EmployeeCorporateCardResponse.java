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
        java.time.LocalDateTime handBackReportedAt
) {
}
