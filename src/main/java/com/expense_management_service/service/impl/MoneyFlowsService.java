package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.CardBudgetResponse;
import com.expense_management_service.dto.response.CardFlowSummaryResponse;
import com.expense_management_service.dto.response.EmployeeMoneyReportResponse;
import com.expense_management_service.dto.response.MoneyFlowsResponse;
import com.expense_management_service.entity.CardRequest;
import com.expense_management_service.entity.SupplementaryExpenseClaim;
import com.expense_management_service.entity.SupplementaryPayment;
import com.expense_management_service.repository.CardRequestRepository;
import com.expense_management_service.repository.SupplementaryExpenseClaimRepository;
import com.expense_management_service.repository.SupplementaryPaymentRepository;
import com.expense_management_service.service.CardBudgetService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The Finance dashboard's money flows: cost center budget, cash advances, direct expenses with supplementary claims
 * as their own component, and the separate corporate card flow. Read only; every figure comes from the services that
 * own it, so the dashboard and the detailed pages agree.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MoneyFlowsService {

    private static final Set<String> SUPP_IN_APPROVAL = Set.of(SupplementaryExpenseClaim.PENDING_MANAGER,
            SupplementaryExpenseClaim.PENDING_FINANCE, SupplementaryExpenseClaim.CLARIFICATION_REQUIRED);
    private static final Set<String> SUPP_REJECTED = Set.of(SupplementaryExpenseClaim.MANAGER_REJECTED,
            SupplementaryExpenseClaim.FINANCE_REJECTED);
    private static final Set<String> SUPP_APPROVED = Set.of(SupplementaryExpenseClaim.APPROVED,
            SupplementaryExpenseClaim.PAYMENT_PENDING, SupplementaryExpenseClaim.SETTLED);

    private final EmployeeMoneyReportService employeeMoneyReportService;
    private final SupplementaryExpenseClaimRepository supplementaryClaimRepository;
    private final SupplementaryPaymentRepository supplementaryPaymentRepository;
    private final CardRequestRepository cardRequestRepository;
    private final CardRequestService cardRequestService;
    private final CardBudgetService cardBudgetService;

    @org.springframework.beans.factory.annotation.Autowired
    private Clock clock = Clock.systemDefaultZone();

    public MoneyFlowsResponse flows(LocalDate from, LocalDate to) {
        EmployeeMoneyReportResponse report = employeeMoneyReportService.report(from, to);
        LocalDate start = report.from() != null ? report.from() : from;
        LocalDate end = report.to() != null ? report.to() : (to != null ? to : LocalDate.now(clock));
        if (start == null) {
            start = end.withDayOfYear(1);
        }
        EmployeeMoneyReportResponse.Group total = report.total();
        EmployeeMoneyReportResponse.Budget b = total != null ? total.budget() : null;
        MoneyFlowsResponse.CostCenterBudget budget = b == null ? null
                : new MoneyFlowsResponse.CostCenterBudget(b.costCenterCount(), b.budget(), b.used(), b.reserved(),
                b.effectiveAvailable());
        String fiscalYear = report.fiscalYear() != null ? report.fiscalYear() : ExpenseReportServiceImpl.fiscalYearFor(end);
        return new MoneyFlowsResponse(report.baseCurrencyCode(), fiscalYear, start, end, budget,
                total != null ? total.advances() : null,
                total != null ? total.expenses() : null,
                supplementary(start, end),
                cards(start, end, fiscalYear));
    }

    MoneyFlowsResponse.Supplementary supplementary(LocalDate from, LocalDate to) {
        List<SupplementaryExpenseClaim> claims = supplementaryClaimRepository.findAll().stream()
                .filter(c -> c.getStatus() != null && !SupplementaryExpenseClaim.DRAFT.equals(c.getStatus())
                        && !SupplementaryExpenseClaim.CANCELLED.equals(c.getStatus()))
                .filter(c -> within(c.getSubmittedAt() != null ? c.getSubmittedAt() : c.getCreatedAt(), from, to))
                .toList();
        Map<UUID, SupplementaryPayment> payments = supplementaryPaymentRepository.findAll().stream()
                .filter(p -> p.getClaim() != null && SupplementaryPayment.PAID.equals(p.getStatus()))
                .collect(Collectors.toMap(p -> p.getClaim().getClaimId(), Function.identity(), (a, x) -> a));

        BigDecimal claimed = sum(claims, SupplementaryExpenseClaim::getTotalAmount);
        BigDecimal inApproval = sum(claims.stream().filter(c -> SUPP_IN_APPROVAL.contains(c.getStatus())).toList(),
                SupplementaryExpenseClaim::getTotalAmount);
        BigDecimal rejected = sum(claims.stream().filter(c -> SUPP_REJECTED.contains(c.getStatus())).toList(),
                SupplementaryExpenseClaim::getTotalAmount);
        List<SupplementaryExpenseClaim> approvedClaims = claims.stream().filter(c -> SUPP_APPROVED.contains(c.getStatus())).toList();
        BigDecimal approved = sum(approvedClaims, SupplementaryExpenseClaim::getTotalAmount);
        BigDecimal setOff = sum(approvedClaims, SupplementaryExpenseClaim::getAdvanceOffsetAmount);
        BigDecimal paid = approvedClaims.stream().map(c -> payments.get(c.getClaimId())).filter(Objects::nonNull)
                .map(SupplementaryPayment::getAmount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal due = approved.subtract(setOff).subtract(paid).max(BigDecimal.ZERO);
        return new MoneyFlowsResponse.Supplementary(claims.size(), claimed, inApproval, rejected, approved, setOff, paid, due);
    }

    MoneyFlowsResponse.Cards cards(LocalDate from, LocalDate to, String fiscalYear) {
        List<CardBudgetResponse> budgets = cardBudgetService.list(fiscalYear).stream().filter(r -> r.budgetId() != null).toList();
        BigDecimal budget = sum(budgets, CardBudgetResponse::amount);
        List<CardRequest> requests = cardRequestRepository.findAll().stream()
                .filter(r -> within(r.getCreatedAt(), from, to))
                .toList();
        CardFlowSummaryResponse summary = cardRequestService.summary(from, to);
        return new MoneyFlowsResponse.Cards(budget, budgets.size(), requests.size(),
                sum(requests, CardRequest::getAmountRequested), sum(requests, CardRequest::getApprovedLimit),
                summary.requestsWaiting(), summary.cardsOut(), summary.limitOut(), summary.spent(),
                sum(requests, CardRequest::getOverspendAmount), summary.recovered(), summary.overspendOpen(),
                summary.settlementPending());
    }

    private static boolean within(LocalDateTime at, LocalDate from, LocalDate to) {
        if (at == null) {
            return false;
        }
        LocalDate d = at.toLocalDate();
        return !d.isBefore(from) && !d.isAfter(to);
    }

    private static <T> BigDecimal sum(List<T> items, Function<T, BigDecimal> amount) {
        return items.stream().map(amount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
