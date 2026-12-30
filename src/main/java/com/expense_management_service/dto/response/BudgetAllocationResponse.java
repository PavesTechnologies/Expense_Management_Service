package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * One cost center budget divided into liquid cash and a reserve, with what each part has used. The cost center budget
 * covers only cash advances and direct expenses: company cards have a separate card budget
 * ({@link CardBudgetResponse}), so there is no CARDS bucket and {@code cards} is always empty (kept for compatibility).
 *
 * @param pool         the amount being divided: budget plus any rollover from the previous year
 * @param defaultSplit true when no split was saved for this budget and the company default is shown
 * @param cards        always empty: card limits are tracked on the card budget (kept so older clients still parse)
 */
public record BudgetAllocationResponse(
        UUID budgetId,
        UUID costCenterId,
        String costCenterCode,
        String costCenterName,
        String fiscalYear,
        BigDecimal pool,
        boolean defaultSplit,
        List<Bucket> buckets,
        List<CardShare> cards,
        String updatedBy,
        LocalDateTime updatedAt
) {

    /** Part keys, in display order. CARDS is no longer produced (cards use the card budget). */
    @Deprecated
    public static final String CARDS = "CARDS";
    public static final String LIQUID_CASH = "LIQUID_CASH";
    public static final String RESERVE = "RESERVE";

    /** Usage status: under 80% of the share, 80% or more, or over the share. */
    public static final String OK = "OK";
    public static final String WARN = "WARN";
    public static final String OVER = "OVER";

    /**
     * @param percent     share of the pool given to this part
     * @param allocated   {@code pool * percent / 100}
     * @param used        spent through this part this fiscal year (submitted, not rejected/cancelled reports; for
     *                    liquid cash also the approved cash advances and their fees)
     * @param committed   cards only: credit limits handed to the cost center's active cards; null otherwise
     * @param usedPercent the larger of used and committed, as a percentage of allocated (null when nothing allocated)
     * @param status      OK, WARN (80%+) or OVER, from {@code usedPercent}
     * @param parts       what {@code used} is made of (liquid cash: cash advances, direct expenses); empty otherwise
     */
    public record Bucket(String key, String label, BigDecimal percent, BigDecimal allocated, BigDecimal used,
                         BigDecimal committed, BigDecimal usedPercent, String status, List<Part> parts) {
    }

    public record Part(String key, String label, BigDecimal amount) {
    }

    /**
     * An active card of the cost center: its limit (its share of the cards part) and what was spent on it this fiscal
     * year.
     *
     * @param holderEmployeeId who has the card today (null = with Finance)
     * @param remaining        limit less spent, never negative (null when the card has no limit)
     * @param usedPercent      spent as a percentage of the limit (null when the card has no limit)
     * @param status           OK, WARN (80%+) or OVER, like the parts
     */
    public record CardShare(UUID cardId, String label, String nickname, String issuingBank, String network, String lastFour,
                            String cardType, String holderEmployeeId, String holderName, BigDecimal creditLimit,
                            BigDecimal spent, BigDecimal remaining, BigDecimal usedPercent, String status) {
    }

    /** The company default split, in percent. {@code cardsPercent} is legacy: it is folded into liquid cash. */
    public record DefaultSplit(BigDecimal cardsPercent, BigDecimal liquidCashPercent, BigDecimal reservePercent) {
    }
}
