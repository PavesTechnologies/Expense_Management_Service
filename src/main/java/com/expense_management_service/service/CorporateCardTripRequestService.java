package com.expense_management_service.service;

import com.expense_management_service.dto.request.CorporateCardPlannedTripRequest;
import com.expense_management_service.dto.request.CorporateCardTripRequest;
import com.expense_management_service.dto.response.CorporateCardPendingRequest;
import com.expense_management_service.dto.response.CorporateCardPlannedTripResponse;
import com.expense_management_service.dto.response.CorporateCardRequestDetails;
import com.expense_management_service.dto.response.CorporateCardTripRequestStatus;
import com.expense_management_service.dto.response.CorporateCardTripResponse;

import com.expense_management_service.entity.CorporateCardAssignment;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Employees ask for a company card before a trip. The request goes to their reporting manager first; once the manager
 * approves it, it reaches Finance (Finance Executive, Finance and Admin inboxes and the Corporate Cards pending list).
 * Finance still chooses the card and assigns it ({@link CorporateCardService#assign}); a request only notifies them.
 * An employee with no reporting manager on record goes straight to Finance.
 * <p>
 * Two ways to ask, both before the trip ends:
 * <ul>
 *   <li>From the trip's cash advance, so the card is linked to that advance.</li>
 *   <li>For an upcoming trip with only dates and a purpose (the expense report comes after the trip). Finance
 *       assigns the card for those dates without a trip link, so it works on the report raised later.</li>
 * </ul>
 */
public interface CorporateCardTripRequestService {

    /**
     * The caller's own cash advances a card can still be requested for (open, trip not ended), latest trip first.
     * Offered on the "Request card for a trip" form so the request is linked to the advance.
     */
    List<CorporateCardTripResponse> myRequestableAdvances();

    /** Whether the caller can request a card for their trip, and why not. */
    CorporateCardTripRequestStatus status(String tripType, UUID tripId);

    /**
     * Read-only card history of a cash advance (request, manager decision, card assigned, its limit and return), for
     * anyone who may view the advance. Does not check that: the caller must have checked access to the advance first.
     * Null when no card was asked for or given for it.
     */
    CorporateCardTripRequestStatus advanceCardHistory(UUID advanceId);

    /**
     * Records the request and notifies the reporting manager (a reminder after the manager approved goes to Finance).
     * Refused when {@link #status} says it cannot be sent.
     */
    CorporateCardTripRequestStatus request(CorporateCardTripRequest request);

    /** Request a card for an upcoming trip that has no report or advance yet. */
    CorporateCardPlannedTripResponse requestPlanned(CorporateCardPlannedTripRequest request);

    /**
     * The caller's card requests from the last 60 days, newest first, each saying if a card was assigned: upcoming-trip
     * requests and requests made for a cash advance (for those, {@code requestId} is the advance id and
     * {@code purpose} the advance label).
     */
    List<CorporateCardPlannedTripResponse> myPlannedRequests();

    /** One upcoming-trip request, for Finance opening it from the notification. */
    CorporateCardPlannedTripResponse plannedRequest(UUID requestId);

    /**
     * Any card request (upcoming trip, or a cash advance / expense report id) on its own page: what was asked, the
     * manager's and Finance's decisions, and the card assigned for it. Without the card's expenses: the caller adds them
     * from {@code assignmentId}. Only for the employee, their reporting manager, Finance and Admin.
     */
    CorporateCardRequestDetails details(UUID requestId);

    /**
     * Requests from the last 60 days approved by the reporting manager and still waiting for a card, oldest first: no
     * card assigned for them since the request, and the trip neither ended nor closed. One row per trip (its latest
     * request).
     */
    List<CorporateCardPendingRequest> pendingRequests();

    /**
     * Requests from the caller's direct reports waiting for the caller's decision as their reporting manager, oldest
     * first. Same window and "still open" rules as {@link #pendingRequests}.
     */
    List<CorporateCardPendingRequest> managerPendingRequests();

    /**
     * The reporting manager approves (it then goes to Finance) or rejects (a reason is required; the employee is told
     * and can ask again) a request waiting for them. {@code requestId} is the {@code requestId} of
     * {@link #managerPendingRequests}.
     */
    CorporateCardPendingRequest decide(UUID requestId, boolean approve, String note);

    /**
     * Finance: requests still with the employees' reporting managers (not yet approved), oldest first, so Finance can
     * see what is coming. Read only; same window and "still open" rules as {@link #pendingRequests}.
     */
    List<CorporateCardPendingRequest> awaitingManagerRequests();

    /**
     * Finance declines a request the manager approved (for example, no card is available). A reason is required; the
     * employee is told and may ask again, which sends it back to the manager. Recorded as an audit row only.
     */
    CorporateCardPendingRequest financeDecline(UUID requestId, String note);

    /**
     * Finance: every request from the last 60 days that reached Finance (manager approved), whatever happened next:
     * still waiting, declined, or given a card ({@code CARD_ASSIGNED}, with the card). Newest first.
     */
    List<CorporateCardPendingRequest> financeRequestHistory();

    /**
     * Reporting manager: every request from the caller's direct reports in the last 60 days, whatever its stage
     * (waiting for them, approved, rejected, declined by Finance or given a card). Newest first.
     */
    List<CorporateCardPendingRequest> managerRequestHistory();

    /**
     * The upcoming-trip request each of these holdings was given for, keyed by assignment id. A card issued for an
     * upcoming trip has no report or advance to link to, so this is how Finance still sees which trip it is for.
     * Holdings already linked to a trip, or that serve no upcoming-trip request, are left out. The trip comes back as
     * type {@code UPCOMING_TRIP}, its id the request id.
     */
    Map<UUID, CorporateCardTripResponse> plannedTripsOf(Collection<CorporateCardAssignment> holdings);
}
