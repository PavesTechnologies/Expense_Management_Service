package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * How much of a company card's spending limit is used: one row per card holding (assignment) that an expense report
 * charges or was given for. Amounts are in the organization base currency ({@code currencyCode}).
 * <p>
 * Going over the limit never blocks an expense; {@code overLimit} is how reviewers (manager, approvers, Finance) see it.
 *
 * @param spendLimit null when Finance set no limit (then {@code remaining} and {@code overBy} are null too)
 * @param spent      everything charged on the card during this holding, on any of the employee's reports
 * @param remaining  {@code spendLimit - spent}, never below zero
 * @param overBy     how far {@code spent} is above the limit; zero when within it
 * @param overLimitReason the employee's reason for going over the limit, given when submitting the report (null if none)
 */
public record CorporateCardLimitResponse(
        UUID assignmentId,
        UUID cardId,
        String cardLabel,
        String employeeId,
        LocalDate assignedFrom,
        LocalDate assignedTo,
        CorporateCardTripResponse trip,
        BigDecimal spendLimit,
        BigDecimal spent,
        BigDecimal remaining,
        BigDecimal overBy,
        boolean overLimit,
        String currencyCode,
        String overLimitReason
) {
}
