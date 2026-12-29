package com.expense_management_service.repository;

import com.expense_management_service.entity.CorporateCardAssignment;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CorporateCardAssignmentRepository extends JpaRepository<CorporateCardAssignment, UUID> {

    /** The card's full history, newest first. */
    List<CorporateCardAssignment> findByCard_CardIdOrderByAssignedFromDescAssignedAtDesc(UUID cardId);

    /** The card's current holder, if any (a card has at most one open assignment). */
    Optional<CorporateCardAssignment> findFirstByCard_CardIdAndAssignedToIsNull(UUID cardId);

    /** Every open assignment: who holds which card right now. */
    List<CorporateCardAssignment> findByAssignedToIsNull();

    /** Every card the employee holds or has held, newest first. */
    List<CorporateCardAssignment> findByEmployeeIdOrderByAssignedFromDesc(String employeeId);

    /** Open assignments of a set of employees (a manager's team). */
    List<CorporateCardAssignment> findByEmployeeIdInAndAssignedToIsNull(Collection<String> employeeIds);

    boolean existsByCard_CardId(UUID cardId);

    /** Every card given for this cash advance's trip, newest first. */
    @EntityGraph(attributePaths = {"card", "card.currency"})
    List<CorporateCardAssignment> findByTripCashAdvanceIdOrderByAssignedFromDescAssignedAtDesc(UUID tripCashAdvanceId);

    /** Every card given for any of these cash advances' trips (one query for a whole list of advances). */
    @EntityGraph(attributePaths = {"card", "card.currency"})
    List<CorporateCardAssignment> findByTripCashAdvanceIdIn(Collection<UUID> tripCashAdvanceIds);

    List<CorporateCardAssignment> findByCardRequestIdOrderByAssignedFromDescAssignedAtDesc(UUID cardRequestId);

    List<CorporateCardAssignment> findByCardRequestIdIn(Collection<UUID> cardRequestIds);
}
