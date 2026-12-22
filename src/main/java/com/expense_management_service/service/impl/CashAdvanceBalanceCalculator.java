package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CashAdvanceAdjustment;
import com.expense_management_service.entity.CashAdvanceRepayment;
import com.expense_management_service.repository.CashAdvanceAdjustmentRepository;
import com.expense_management_service.repository.CashAdvanceRepaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * THE authoritative outstanding balance of a cash advance:
 *
 * <pre>
 *   outstanding = amount - carriedOut - sum(ACTIVE adjustments) - sum(repayments)
 * </pre>
 *
 * A company card request (type CORPORATE_CARD) pays no cash: what it owes is the card spend above the accepted limit
 * ({@link CardAdvanceSpend}), less what was recovered by salary deduction, repaid, or bypassed by Finance (all stored as
 * repayments). Unused limit is never owed.
 *
 * Every financial decision (repayment limits, overdue checks, payroll deduction ceilings, recovery, carry-forward
 * capacity, dashboards, notifications, reconciliation) reads the balance through this class.
 *
 * <p>The stored {@code outstandingBalance} column is a cache kept for compatibility. Writers set it from this calculation
 * in the same transaction. It must never be used to decide anything. {@link #findDrift} reports any advance whose cache
 * disagrees with this calculation, with the difference. Discrepancies are reported, never hidden or overwritten.
 *
 * <p>Batch methods load every advance's records in two queries, so dashboards and drift checks do not query per advance.
 */
@Component
@RequiredArgsConstructor
public class CashAdvanceBalanceCalculator {

    private final CashAdvanceAdjustmentRepository adjustmentRepository;
    private final CashAdvanceRepaymentRepository repaymentRepository;

    /** Optional so tests that build the calculator directly still work; without it a card request owes nothing. */
    private CardAdvanceSpend cardSpend;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCardSpend(CardAdvanceSpend cardSpend) {
        this.cardSpend = cardSpend;
    }

    /**
     * Outstanding balance of one advance. Throws if the records imply a negative balance (never clamps), except on a card
     * request: its spend can drop after a recovery (a card line removed), and less spend never means Finance owes money.
     */
    public BigDecimal outstanding(CashAdvance advance) {
        int decimals = decimals(advance);
        if (CorporateCardServiceImpl.isCardAdvance(advance)) {
            return CashAdvanceBalanceRules.roundToCurrency(rawOutstanding(advance).max(BigDecimal.ZERO), decimals);
        }
        return CashAdvanceBalanceRules.requireNonNegative(rawOutstanding(advance), decimals);
    }

    /** The card figures of a company card request (accepted, spent, excess); zeros for any other advance. */
    public CardAdvanceSpend.Figures cardFigures(CashAdvance advance) {
        return cardSpend == null ? CardAdvanceSpend.Figures.NONE : cardSpend.figures(advance);
    }

    /**
     * The same figure without the non-negative check, for reporting and drift detection. A negative value is returned as
     * it is, so the problem is visible rather than hidden.
     */
    public BigDecimal rawOutstanding(CashAdvance advance) {
        UUID id = advance.getAdvanceId();
        BigDecimal offsets = activeOffsets(adjustmentRepository.findByCashAdvance_AdvanceId(id));
        BigDecimal repaid = repaymentTotal(repaymentRepository.findByCashAdvance_AdvanceId(id));
        if (CorporateCardServiceImpl.isCardAdvance(advance)) {
            return cardFigures(advance).excess().subtract(repaid);
        }
        return CashAdvanceBalanceRules.ledgerBalance(advance, offsets, repaid);
    }

    /**
     * Raw outstanding for many advances, keyed by advance id, using two queries in total. Advances with no records yet get
     * their full amount.
     */
    public Map<UUID, BigDecimal> rawOutstandingFor(Collection<CashAdvance> advances) {
        Map<UUID, BigDecimal> result = new HashMap<>();
        partsFor(advances).forEach((id, parts) -> result.put(id, parts.outstanding()));
        return result;
    }

    /**
     * Where an advance's money has gone, from its records: used on approved expenses (active offsets), repaid in cash,
     * carried out to a new advance, and what is still outstanding (the same raw figure as {@link #rawOutstandingFor}).
     */
    public record Parts(BigDecimal usedOnExpenses, BigDecimal repaid, BigDecimal carriedOut, BigDecimal outstanding) {
    }

    /** {@link Parts} for many advances, keyed by advance id, using two queries in total. */
    public Map<UUID, Parts> partsFor(Collection<CashAdvance> advances) {
        Map<UUID, Parts> result = new HashMap<>();
        if (advances == null || advances.isEmpty()) {
            return result;
        }
        List<UUID> ids = advances.stream().map(CashAdvance::getAdvanceId).distinct().toList();
        Map<UUID, List<CashAdvanceAdjustment>> adjustments = adjustmentRepository.findByCashAdvance_AdvanceIdIn(ids).stream()
                .collect(Collectors.groupingBy(a -> a.getCashAdvance().getAdvanceId()));
        Map<UUID, List<CashAdvanceRepayment>> repayments = repaymentRepository.findByCashAdvance_AdvanceIdIn(ids).stream()
                .collect(Collectors.groupingBy(r -> r.getCashAdvance().getAdvanceId()));
        Map<UUID, CardAdvanceSpend.Figures> cards = cardSpend == null ? Map.of() : cardSpend.figuresFor(advances);
        for (CashAdvance advance : advances) {
            UUID id = advance.getAdvanceId();
            BigDecimal offsets = activeOffsets(adjustments.getOrDefault(id, List.of()));
            BigDecimal repaid = repaymentTotal(repayments.getOrDefault(id, List.of()));
            if (CorporateCardServiceImpl.isCardAdvance(advance)) {
                CardAdvanceSpend.Figures card = cards.getOrDefault(id, CardAdvanceSpend.Figures.NONE);
                result.put(id, new Parts(card.spent(), repaid, BigDecimal.ZERO, card.excess().subtract(repaid)));
                continue;
            }
            result.put(id, new Parts(offsets, repaid, CashAdvanceBalanceRules.carriedOut(advance),
                    CashAdvanceBalanceRules.ledgerBalance(advance, offsets, repaid)));
        }
        return result;
    }

    /** The one rule for summing offsets: only ACTIVE rows count. Every caller that sums offsets uses this. */
    public static BigDecimal activeOffsets(List<CashAdvanceAdjustment> rows) {
        if (rows == null) {
            return BigDecimal.ZERO;
        }
        return rows.stream()
                .filter(CashAdvanceAdjustment::isActive)
                .map(CashAdvanceAdjustment::getAdjustedAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The one rule for summing repayments. */
    public static BigDecimal repaymentTotal(List<CashAdvanceRepayment> rows) {
        if (rows == null) {
            return BigDecimal.ZERO;
        }
        return rows.stream()
                .map(CashAdvanceRepayment::getAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Compares every advance's cached balance and status with the calculation. Read-only: nothing is changed. One row per
     * advance that disagrees with its records, with the most serious problem:
     * <ul>
     *   <li>{@link Drift#CLOSED_WITH_BALANCE_OWED}: the advance is CLOSED, but its records show money still owed (no offset
     *       or repayment accounts for it). Reported even when the cached balance agrees.</li>
     *   <li>{@link Drift#BALANCE_NOT_STORED}: no cached value at all (null stored value and no difference).</li>
     *   <li>{@link Drift#BALANCE_MISMATCH}: the cached balance differs from the calculation.</li>
     * </ul>
     */
    public List<Drift> findDrift(List<CashAdvance> advances) {
        Map<UUID, BigDecimal> computed = rawOutstandingFor(advances);
        List<Drift> drift = new ArrayList<>();
        for (CashAdvance a : advances) {
            if (CorporateCardServiceImpl.isCardAdvance(a)) {
                continue; // a company card request: no cash was paid, so there is no balance to check
            }
            BigDecimal calc = computed.get(a.getAdvanceId());
            BigDecimal stored = a.getOutstandingBalance();
            BigDecimal difference = stored == null ? null : stored.subtract(calc);
            String problem;
            if (CashAdvanceBalanceRules.STATUS_CLOSED.equalsIgnoreCase(a.getStatus())
                    && CashAdvanceBalanceRules.roundToCurrency(calc, decimals(a)).signum() > 0) {
                problem = Drift.CLOSED_WITH_BALANCE_OWED;
            } else if (stored == null) {
                problem = Drift.BALANCE_NOT_STORED;
            } else if (stored.compareTo(calc) != 0) {
                problem = Drift.BALANCE_MISMATCH;
            } else {
                continue;
            }
            drift.add(new Drift(a.getAdvanceId(), a.getEmployeeId(), stored, calc, difference,
                    a.getAdvanceNumber(), a.getStatus(), problem));
        }
        return drift;
    }

    private static int decimals(CashAdvance advance) {
        return advance.getCurrency() != null ? advance.getCurrency().getDecimalPlaces() : 2;
    }

    /**
     * One advance whose cached balance or status does not match its records. {@code difference} is stored minus calculated
     * (null when there is no cached value). A positive difference means the cache shows more owed than the records support.
     * {@code status} is the stored status and {@code problem} one of the constants below.
     */
    public record Drift(UUID advanceId, String employeeId, BigDecimal stored, BigDecimal computed, BigDecimal difference,
                        String advanceNumber, String status, String problem) {
        public static final String CLOSED_WITH_BALANCE_OWED = "CLOSED_WITH_BALANCE_OWED";
        public static final String BALANCE_NOT_STORED = "BALANCE_NOT_STORED";
        public static final String BALANCE_MISMATCH = "BALANCE_MISMATCH";
    }
}
