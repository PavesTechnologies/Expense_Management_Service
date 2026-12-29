package com.expense_management_service.service;

import com.expense_management_service.dto.request.CorporateCardAssignRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.request.CorporateCardSpendLimitRequest;
import com.expense_management_service.dto.request.CorporateCardStatusRequest;
import com.expense_management_service.dto.request.CorporateCardUnassignRequest;
import com.expense_management_service.dto.response.CorporateCardAssignmentResponse;
import com.expense_management_service.dto.response.CorporateCardLimitResponse;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.dto.response.CorporateCardTripResponse;
import com.expense_management_service.dto.response.EmployeeCorporateCardResponse;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.EmployeePaymentMethod;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Corporate cards: Admin/Finance register cards and hand them to employees; employees pick the card they used on a
 * company-card expense line. See the rules on each method of {@code CorporateCardServiceImpl}.
 */
public interface CorporateCardService {

    // ---- Admin / Finance ----

    CorporateCardResponse create(CorporateCardRequest request);

    CorporateCardResponse update(UUID cardId, CorporateCardRequest request);

    CorporateCardResponse getById(UUID cardId);

    List<CorporateCardResponse> getAll();

    /** Only a card that was never assigned or used can be deleted; otherwise it must be closed. */
    void delete(UUID cardId);

    CorporateCardResponse changeStatus(UUID cardId, CorporateCardStatusRequest request);

    CorporateCardAssignmentResponse assign(UUID cardId, CorporateCardAssignRequest request);

    CorporateCardAssignmentResponse unassign(UUID cardId, CorporateCardUnassignRequest request);

    /**
     * Sets the trip of the card's current holding (one of the holder's open reports or advances), or removes it when
     * both ids are null, without handing the card back. Linking a trip needs the date the card is due back; removing
     * the link keeps the current return date when {@code expectedReturnDate} is null.
     */
    CorporateCardResponse linkTrip(UUID cardId, UUID tripReportId, UUID tripCashAdvanceId, LocalDate expectedReturnDate);

    /**
     * Changes the spending limit of the card's current holding (null removes it). The holder is told the new limit
     * and the reason. Going over a limit never blocks an expense; reviewers see it as over the limit.
     */
    CorporateCardResponse changeSpendLimit(UUID cardId, CorporateCardSpendLimitRequest request);

    List<CorporateCardAssignmentResponse> history(UUID cardId);

    /** Every expense charged on the card during one issue, with the trip's requested amount and the total used. */
    com.expense_management_service.dto.response.CorporateCardTransactionsResponse transactions(UUID assignmentId);

    /** The employee's open trips (expense reports and cash advances) a card can be given for, latest first. */
    List<CorporateCardTripResponse> tripOptions(String employeeId);

    // ---- Employee / Manager ----

    /**
     * The cards an employee holds or held. With {@code reportId}, the report owner's cards (the caller must own the
     * report or be Admin); otherwise the caller's. With {@code onDate}, each row says whether it can be chosen on an
     * expense of that date.
     */
    List<EmployeeCorporateCardResponse> myCards(UUID reportId, LocalDate onDate);

    /** Cards currently held by the calling manager's direct reports. */
    List<CorporateCardResponse> teamCards();

    /**
     * Employee: tell Finance they handed back a card they still hold. Nothing changes on the card; Finance confirms by
     * unassigning it. Refused for a card the caller does not hold, and repeated at most once a day.
     */
    EmployeeCorporateCardResponse reportHandedBack(UUID assignmentId, String note);

    /**
     * Daily job: reminds holders whose card is due back tomorrow or is overdue, and sends Finance one summary of the
     * overdue cards. Returns how many notifications were sent.
     */
    int sendReturnReminders();

    // ---- Expense lines ----

    /**
     * Works out the card to store on an expense line and enforces the line rules:
     * <ul>
     *   <li>Payment method other than COMPANY_CARD: no card (null is returned, whatever was sent).</li>
     *   <li>COMPANY_CARD with no card given: the card is picked automatically when the owner held exactly one on the
     *       expense date; otherwise the save is refused with what to do.</li>
     *   <li>The owner must have held the card on the expense date.</li>
     *   <li>A BLOCKED or CLOSED card cannot be newly chosen; a line that already carries it may keep it.</li>
     * </ul>
     *
     * @param previousCardId the card the line carried before this save (null for a new line)
     */
    CorporateCard resolveCardForLine(String ownerEmployeeId, EmployeePaymentMethod method, UUID requestedCardId,
                                     LocalDate expenseDate, UUID previousCardId);

    /**
     * As {@link #resolveCardForLine(String, EmployeePaymentMethod, UUID, LocalDate, UUID)}, and also: a card given for
     * a trip can only be charged on that trip's report ({@code report} itself, or a report raised against the trip's
     * cash advance). {@code report} null skips that check.
     */
    CorporateCard resolveCardForLine(ExpenseReport report, String ownerEmployeeId, EmployeePaymentMethod method,
                                     UUID requestedCardId, LocalDate expenseDate, UUID previousCardId);

    /**
     * The cost center an expense line charged on {@code card} defaults to when none was chosen; null when none can be
     * worked out. A named card: the holder's home cost center. A pooled card: its own cost center, else the cost
     * center of the trip it is checked out for (the holding of {@code ownerEmployeeId} on {@code expenseDate}).
     */
    com.expense_management_service.entity.CostCenter defaultCostCenterForLine(CorporateCard card, ExpenseReport report,
                                                                              String ownerEmployeeId, LocalDate expenseDate);

    /**
     * Spending limit use for an expense report: one row per card holding of the report owner that the report charges
     * or was given for. Visible to the owner, Admin/Finance, the owner's reporting manager and the report's approvers.
     */
    List<CorporateCardLimitResponse> limitsForReport(UUID reportId);

    /** Audit action under which the employee's reason for going over a card's spending limit is kept (on the report). */
    String OVER_LIMIT_REASON_ACTION = "CARD_OVER_LIMIT_REASON";

    /**
     * True when any card holding of the report (see {@link #limitsForReport}) has spent more than its limit. Internal:
     * no caller access check, used by the submit flow.
     */
    boolean isOverCardLimit(UUID reportId);
}
