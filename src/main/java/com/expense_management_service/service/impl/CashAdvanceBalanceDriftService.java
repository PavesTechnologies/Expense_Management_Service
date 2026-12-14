package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.enums.NotificationCategory;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.service.NotificationDraft;
import com.expense_management_service.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Drift check: compares every advance's stored outstanding balance and status with what its records support.
 * It never changes an advance. Repairing a drift is a Finance decision and is not automated.
 *
 * <p>{@link #findDrift} is read-only and backs the Finance drift endpoint. {@link #alertFinanceExecutive} runs the same
 * check for the nightly job and, when anything disagrees, puts one summary notification in the Finance Executive inbox.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CashAdvanceBalanceDriftService {

    static final String EVENT_TYPE = "CASH_ADVANCE_BALANCE_DRIFT";
    static final String LINK = "/expense-management/cash-advance/settlement";
    /** How many advance numbers the notification names; the rest are counted. The full list is on the drift endpoint. */
    static final int NAMED_IN_ALERT = 10;

    private final CashAdvanceRepository cashAdvanceRepository;
    private final CashAdvanceBalanceCalculator calculator;
    private final NotificationService notificationService;

    @Transactional(readOnly = true)
    public List<CashAdvanceBalanceCalculator.Drift> findDrift() {
        return check();
    }

    /**
     * Runs the drift check and, if any advance disagrees with its records, notifies the Finance Executive inbox once with
     * a summary. Nothing is sent when every advance agrees. The alert repeats each night until the drift is resolved.
     *
     * @return the advances found, so the caller can log the count
     */
    @Transactional
    public List<CashAdvanceBalanceCalculator.Drift> alertFinanceExecutive() {
        List<CashAdvanceBalanceCalculator.Drift> drift = check();
        if (!drift.isEmpty()) {
            notificationService.notifyRole(NotificationService.ROLE_FINANCE, NotificationDraft.builder()
                    .category(NotificationCategory.ACTION_REQUIRED)
                    .eventType(EVENT_TYPE)
                    .title("Cash advance balances need review")
                    .message(summary(drift))
                    .statusLabel(drift.size() + " to review")
                    .actionLabel("Review")
                    .link(LINK)
                    .build());
        }
        return drift;
    }

    private List<CashAdvanceBalanceCalculator.Drift> check() {
        List<CashAdvance> advances = cashAdvanceRepository.findAll();
        List<CashAdvanceBalanceCalculator.Drift> drift = calculator.findDrift(advances);
        if (!drift.isEmpty()) {
            // Log the advance ids and amounts only. No employee names or bank details.
            log.warn("Cash advance balance drift on {} advance(s): {}", drift.size(),
                    drift.stream().map(d -> d.advanceId() + " " + d.problem() + " status=" + d.status()
                            + " stored=" + d.stored() + " computed=" + d.computed()).toList());
        }
        return drift;
    }

    /** e.g. "3 cash advances do not match their records (2 closed with money still owed, 1 balance mismatch): CA-1, CA-2, CA-7." */
    static String summary(List<CashAdvanceBalanceCalculator.Drift> drift) {
        Map<String, Long> byProblem = drift.stream()
                .collect(Collectors.groupingBy(CashAdvanceBalanceCalculator.Drift::problem, TreeMap::new, Collectors.counting()));
        String counts = byProblem.entrySet().stream()
                .map(e -> e.getValue() + " " + label(e.getKey()))
                .collect(Collectors.joining(", "));
        List<String> named = drift.stream()
                .map(d -> d.advanceNumber() != null ? d.advanceNumber() : d.advanceId().toString())
                .limit(NAMED_IN_ALERT)
                .toList();
        String more = drift.size() > NAMED_IN_ALERT ? " and " + (drift.size() - NAMED_IN_ALERT) + " more" : "";
        String noun = drift.size() == 1 ? "cash advance does" : "cash advances do";
        return drift.size() + " " + noun + " not match their settlement records (" + counts + "): "
                + String.join(", ", named) + more
                + ". No balance was changed. Review each one and decide the correction.";
    }

    private static String label(String problem) {
        return switch (problem) {
            case CashAdvanceBalanceCalculator.Drift.CLOSED_WITH_BALANCE_OWED -> "closed with money still owed";
            case CashAdvanceBalanceCalculator.Drift.BALANCE_NOT_STORED -> "no stored balance";
            default -> "balance mismatch";
        };
    }
}
