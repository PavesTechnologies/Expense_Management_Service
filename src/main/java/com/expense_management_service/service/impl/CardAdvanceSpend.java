package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The money of a company card request (a cash advance of type CORPORATE_CARD), settled like a cash advance:
 *
 * <pre>
 *   accepted = the spend limits Finance set on the card(s) given for it (else the approved amount)
 *   spent    = charged on those cards by the employee while holding them
 *   excess   = max(0, spent - accepted)      the employee owes this back (salary deduction), unless Finance bypasses it
 * </pre>
 *
 * Unused limit is not money the employee holds, so nothing is owed for it. {@link CashAdvanceBalanceCalculator} uses the
 * excess as the card request's obligation, so salary deduction, bypass and closing work on the same ledger as cash.
 */
@Component
@RequiredArgsConstructor
public class CardAdvanceSpend {

    private static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);

    private final CorporateCardAssignmentRepository assignmentRepository;
    private final ExpenseLineItemRepository expenseLineItemRepository;

    /**
     * Accepted amount, card spend and the excess over it. {@code cardGiven} is false before any card was given;
     * {@code cardReturned} is true once every card given for it is back with Finance.
     */
    public record Figures(BigDecimal accepted, BigDecimal spent, BigDecimal excess, boolean cardGiven, boolean cardReturned) {
        public static final Figures NONE = new Figures(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, false);
    }

    public Figures figures(CashAdvance advance) {
        if (!CorporateCardServiceImpl.isCardAdvance(advance) || advance.getAdvanceId() == null) {
            return Figures.NONE;
        }
        return figuresOf(advance, assignmentRepository
                .findByTripCashAdvanceIdOrderByAssignedFromDescAssignedAtDesc(advance.getAdvanceId()));
    }

    /** {@link #figures} for many advances; the card assignments are read in one query. */
    public Map<UUID, Figures> figuresFor(Collection<CashAdvance> advances) {
        Map<UUID, Figures> out = new HashMap<>();
        List<UUID> ids = advances.stream()
                .filter(CorporateCardServiceImpl::isCardAdvance)
                .map(CashAdvance::getAdvanceId)
                .filter(Objects::nonNull)
                .toList();
        if (ids.isEmpty()) {
            return out;
        }
        Map<UUID, List<CorporateCardAssignment>> byAdvance = assignmentRepository.findByTripCashAdvanceIdIn(ids).stream()
                .collect(Collectors.groupingBy(CorporateCardAssignment::getTripCashAdvanceId));
        for (CashAdvance advance : advances) {
            if (ids.contains(advance.getAdvanceId())) {
                out.put(advance.getAdvanceId(), figuresOf(advance, byAdvance.getOrDefault(advance.getAdvanceId(), List.of())));
            }
        }
        return out;
    }

    private Figures figuresOf(CashAdvance advance, List<CorporateCardAssignment> assignments) {
        BigDecimal approved = advance.getApprovedAmount() != null ? advance.getApprovedAmount() : nz(advance.getAmount());
        if (assignments.isEmpty()) {
            return new Figures(approved, BigDecimal.ZERO, BigDecimal.ZERO, false, false);
        }
        boolean allLimited = assignments.stream().allMatch(a -> a.getSpendLimit() != null);
        BigDecimal accepted = allLimited
                ? assignments.stream().map(CorporateCardAssignment::getSpendLimit).reduce(BigDecimal.ZERO, BigDecimal::add)
                : approved;
        BigDecimal spent = assignments.stream().map(this::spentDuring).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean returned = assignments.stream().allMatch(a -> a.getAssignedTo() != null);
        return new Figures(accepted, spent, spent.subtract(accepted).max(BigDecimal.ZERO), true, returned);
    }

    /** Charged on the card by its holder during this holding (base currency), as the card limits count it. */
    private BigDecimal spentDuring(CorporateCardAssignment a) {
        if (a.getCard() == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal sum = expenseLineItemRepository.sumCardSpend(a.getCard().getCardId(), a.getEmployeeId(),
                a.getAssignedFrom(), a.getAssignedTo() != null ? a.getAssignedTo() : OPEN_END);
        return nz(sum);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
