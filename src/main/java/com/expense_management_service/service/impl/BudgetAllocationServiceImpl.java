package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.BudgetAllocationRequest;
import com.expense_management_service.dto.response.BudgetAllocationResponse;
import com.expense_management_service.dto.response.BudgetAllocationResponse.Bucket;
import com.expense_management_service.dto.response.BudgetAllocationResponse.Part;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.CostCenterBudget;
import com.expense_management_service.entity.CostCenterBudgetAllocation;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseSplit;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CostCenterBudgetAllocationRepository;
import com.expense_management_service.repository.CostCenterBudgetRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.BudgetAllocationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Splits each cost center budget into liquid cash and a reserve and reports what each part has used. Tracking only:
 * spending is never blocked here.
 * <p>
 * The cost center budget covers ONLY cash advances and direct (employee-paid) expenses. Company cards have their own,
 * separate budget ({@code CardBudgetService}, {@code /xms/admin/card-budgets}): card limits and card spend never show
 * here. A saved {@code cardsPercent} is a legacy share from when cards were funded from this budget; it is folded into
 * liquid cash.
 * <ul>
 *   <li>Liquid cash: approved cash advances (principal plus fees) and direct expenses - not paid by card, on reports not
 *       linked to a cash advance (those are covered by the advance).</li>
 *   <li>Reserve: kept aside, nothing is charged to it.</li>
 * </ul>
 * Reports count once submitted; drafts, rejected, policy-rejected and cancelled reports don't.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class BudgetAllocationServiceImpl implements BudgetAllocationService {

    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    static final BigDecimal WARN_AT_PERCENT = BigDecimal.valueOf(80);
    private static final Set<ReportStatus> NOT_COUNTED =
            EnumSet.of(ReportStatus.DRAFT, ReportStatus.REJECTED, ReportStatus.POLICY_REJECTED, ReportStatus.CANCELLED);

    private final CostCenterBudgetRepository budgetRepository;
    private final CostCenterBudgetAllocationRepository allocationRepository;
    private final ExpenseLineItemRepository lineItemRepository;
    private final AuditLogRepository auditLogRepository;
    private final CurrentUserService currentUserService;

    @Value("${xms.budget.allocation.default.cards:60}")
    private BigDecimal defaultCards = BigDecimal.valueOf(60);
    @Value("${xms.budget.allocation.default.liquid-cash:40}")
    private BigDecimal defaultLiquidCash = BigDecimal.valueOf(40);
    @Value("${xms.budget.allocation.default.reserve:0}")
    private BigDecimal defaultReserve = BigDecimal.ZERO;

    @Override
    @Transactional(readOnly = true)
    public List<BudgetAllocationResponse> list(String fiscalYear) {
        List<CostCenterBudget> budgets = budgetRepository.findAll().stream()
                .filter(b -> fiscalYear == null || fiscalYear.isBlank() || fiscalYear.trim().equalsIgnoreCase(b.getFiscalYear()))
                .sorted(Comparator.comparing((CostCenterBudget b) -> b.getFiscalYear() == null ? "" : b.getFiscalYear()).reversed()
                        .thenComparing(b -> b.getCostCenter() == null ? "" : b.getCostCenter().getCostCenterCode()))
                .toList();
        Map<String, Usage> usageByYear = new HashMap<>();
        Map<UUID, CostCenterBudgetAllocation> splits = new HashMap<>();
        allocationRepository.findAll().forEach(a -> splits.put(a.getBudget().getBudgetId(), a));
        return budgets.stream()
                .map(b -> toResponse(b, splits.get(b.getBudgetId()),
                        usageByYear.computeIfAbsent(String.valueOf(b.getFiscalYear()), this::usage)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public BudgetAllocationResponse.DefaultSplit defaults() {
        return new BudgetAllocationResponse.DefaultSplit(defaultCards, defaultLiquidCash, defaultReserve);
    }

    @Override
    public BudgetAllocationResponse update(UUID budgetId, BudgetAllocationRequest request) {
        CostCenterBudget budget = budgetRepository.findById(budgetId)
                .orElseThrow(() -> new ResourceNotFoundException("Cost center budget not found with id: " + budgetId));
        BigDecimal total = request.cardsPercent().add(request.liquidCashPercent()).add(request.reservePercent());
        if (total.compareTo(HUNDRED) != 0) {
            throw new BusinessRuleViolationException("The split must add up to 100% (it adds up to "
                    + total.stripTrailingZeros().toPlainString() + "%).");
        }
        CostCenterBudgetAllocation allocation = allocationRepository.findByBudget_BudgetId(budgetId)
                .orElseGet(() -> CostCenterBudgetAllocation.builder().budget(budget).build());
        String before = allocation.getAllocationId() == null
                ? "default " + describe(defaultCards, defaultLiquidCash, defaultReserve)
                : describe(allocation.getCardsPercent(), allocation.getLiquidCashPercent(), allocation.getReservePercent());
        allocation.setCardsPercent(request.cardsPercent());
        allocation.setLiquidCashPercent(request.liquidCashPercent());
        allocation.setReservePercent(request.reservePercent());
        String me = currentUserService.getActorId();
        allocation.setUpdatedBy(me);
        allocation.setUpdatedAt(LocalDateTime.now());
        CostCenterBudgetAllocation saved = allocationRepository.save(allocation);
        auditLogRepository.save(AuditLog.builder()
                .entityName("CostCenterBudget")
                .entityId(budgetId)
                .action("BUDGET_ALLOCATION_SET")
                .oldValue(before)
                .newValue(describe(request.cardsPercent(), request.liquidCashPercent(), request.reservePercent()))
                .performedBy(me)
                .performedAt(LocalDateTime.now())
                .build());
        log.info("Budget {} split set to {}", budgetId, describe(request.cardsPercent(), request.liquidCashPercent(),
                request.reservePercent()));
        return toResponse(budget, saved, usage(String.valueOf(budget.getFiscalYear())));
    }

    // ------------------------------------------------------------------ usage

    /** Direct (employee-paid) spend per cost center for one fiscal year (base currency); card lines are left out. */
    record Usage(Map<UUID, BigDecimal> direct) {
    }

    Usage usage(String fiscalYear) {
        Map<UUID, BigDecimal> direct = new HashMap<>();
        for (ExpenseLineItem line : lineItemRepository.findForBudgetUsage(fiscalYear, NOT_COUNTED)) {
            if (BudgetEncumbranceServiceImpl.isCardLine(line)) {
                continue; // company card spend: tracked on the separate card budget
            }
            if (line.getReport().getCashAdvance() != null) {
                continue; // covered by the cash advance, already counted in that channel
            }
            List<ExpenseSplit> splits = line.getExpenseSplits() == null ? List.of()
                    : line.getExpenseSplits().stream().filter(s -> s.getRemovedAt() == null).toList();
            if (!splits.isEmpty()) {
                for (ExpenseSplit split : splits) {
                    if (split.getCostCenter() != null && split.getAllocatedAmount() != null) {
                        direct.merge(split.getCostCenter().getCostCenterId(), split.getAllocatedAmount(), BigDecimal::add);
                    }
                }
            } else {
                CostCenter cc = line.getCostCenter() != null ? line.getCostCenter() : line.getReport().getCostCenter();
                if (cc != null && line.getBaseAmount() != null) {
                    direct.merge(cc.getCostCenterId(), line.getBaseAmount(), BigDecimal::add);
                }
            }
        }
        return new Usage(direct);
    }

    private static BigDecimal pool(CostCenterBudget b) {
        return nz(b.getBudgetAmount()).add(nz(b.getRolloverFromPrevious()));
    }

    // ------------------------------------------------------------------ mapping

    BudgetAllocationResponse toResponse(CostCenterBudget b, CostCenterBudgetAllocation split, Usage usage) {
        CostCenter cc = b.getCostCenter();
        UUID ccId = cc != null ? cc.getCostCenterId() : null;
        BigDecimal pool = pool(b);
        boolean isDefault = split == null;
        BigDecimal cardsPct = isDefault ? defaultCards : split.getCardsPercent();
        BigDecimal liquidPct = (isDefault ? defaultLiquidCash : split.getLiquidCashPercent()).add(nz(cardsPct));
        BigDecimal reservePct = isDefault ? defaultReserve : split.getReservePercent();

        BigDecimal advances = nz(b.getCashAdvanceAllocated()).add(nz(b.getCashAdvanceFeeAllocated()));
        BigDecimal direct = nz(usage.direct().get(ccId));

        List<Bucket> buckets = new ArrayList<>(2);
        buckets.add(bucket(BudgetAllocationResponse.LIQUID_CASH, "Liquid cash", liquidPct, pool, advances.add(direct), null,
                List.of(new Part("CASH_ADVANCE", "Cash advances", money(advances)),
                        new Part("DIRECT", "Direct expenses", money(direct)))));
        buckets.add(bucket(BudgetAllocationResponse.RESERVE, "Reserve", reservePct, pool, BigDecimal.ZERO, null, List.of()));
        return new BudgetAllocationResponse(b.getBudgetId(), ccId, cc != null ? cc.getCostCenterCode() : null,
                cc != null ? cc.getCostCenterName() : null, b.getFiscalYear(), money(pool), isDefault, buckets, List.of(),
                isDefault ? null : split.getUpdatedBy(), isDefault ? null : split.getUpdatedAt());
    }

    static Bucket bucket(String key, String label, BigDecimal percent, BigDecimal pool, BigDecimal used, BigDecimal committed,
                         List<Part> parts) {
        BigDecimal allocated = money(pool.multiply(percent).divide(HUNDRED, 4, RoundingMode.HALF_UP));
        BigDecimal measure = committed != null ? used.max(committed) : used;
        BigDecimal usedPercent = allocated.signum() > 0
                ? measure.multiply(HUNDRED).divide(allocated, 1, RoundingMode.HALF_UP) : null;
        String status;
        if (allocated.signum() <= 0) {
            status = measure.signum() > 0 ? BudgetAllocationResponse.OVER : BudgetAllocationResponse.OK;
        } else if (measure.compareTo(allocated) > 0) {
            status = BudgetAllocationResponse.OVER;
        } else if (usedPercent.compareTo(WARN_AT_PERCENT) >= 0) {
            status = BudgetAllocationResponse.WARN;
        } else {
            status = BudgetAllocationResponse.OK;
        }
        return new Bucket(key, label, percent, allocated, money(used), committed == null ? null : money(committed),
                usedPercent, status, parts);
    }

    private static String describe(BigDecimal cards, BigDecimal liquidCash, BigDecimal reserve) {
        return "cards " + pct(cards) + "%, liquid cash " + pct(liquidCash) + "%, reserve " + pct(reserve) + "%";
    }

    private static String pct(BigDecimal v) {
        return v == null ? "-" : v.stripTrailingZeros().toPlainString();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
