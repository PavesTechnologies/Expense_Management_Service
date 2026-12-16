package com.expense_management_service.dto.response;

import com.expense_management_service.enums.CorporateCardRequestStage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One company card request on its own page, like a cash advance: what was asked, where it stands, the card Finance
 * assigned and every expense charged on that card (the request's line items).
 *
 * @param kind             {@code UPCOMING_TRIP}, {@code CASH_ADVANCE} or {@code EXPENSE_REPORT}
 * @param requestId        the id the request is known by (upcoming-trip request id, or the advance / report id)
 * @param tripId           the advance or report the card is for; null for an upcoming trip
 * @param stage            where the request stands with the manager and Finance; null when a card was given without a request
 * @param stageNote        the manager's or Finance's note on their decision (the reason, when rejected)
 * @param stageDecidedAt   when that decision was made; null while waiting for the manager
 * @param waitingForCard   true while the request is still open (no card assigned for it, trip not ended or closed)
 * @param canDecide        true when the caller is the employee's reporting manager and the request waits for them
 * @param progress         the card's story (manager decision, card assigned, limit, return); null when nothing happened yet
 * @param assignmentId     the card issue the request was served with; null until Finance assigns a card
 * @param transactions     the expenses charged on that card issue; null until a card is assigned
 */
public record CorporateCardRequestDetails(
        String kind,
        UUID requestId,
        UUID tripId,
        String employeeId,
        String employeeName,
        String title,
        LocalDate startDate,
        LocalDate endDate,
        String note,
        LocalDateTime requestedAt,
        BigDecimal amountNeeded,
        LocalDate neededByDate,
        LocalDate settlementDueDate,
        CorporateCardRequestStage stage,
        String stageNote,
        LocalDateTime stageDecidedAt,
        boolean waitingForCard,
        boolean canDecide,
        CorporateCardTripRequestStatus.Progress progress,
        UUID assignmentId,
        CorporateCardTransactionsResponse transactions
) {
    public CorporateCardRequestDetails withTransactions(CorporateCardTransactionsResponse lines) {
        return new CorporateCardRequestDetails(kind, requestId, tripId, employeeId, employeeName, title, startDate, endDate,
                note, requestedAt, amountNeeded, neededByDate, settlementDueDate, stage, stageNote, stageDecidedAt,
                waitingForCard, canDecide, progress, assignmentId, lines);
    }
}
