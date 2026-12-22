package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.BudgetAllocationRequest;
import com.expense_management_service.dto.response.BudgetAllocationResponse;
import com.expense_management_service.dto.request.CardLimitAllocationRequest;
import com.expense_management_service.dto.response.BudgetAllocationResponse.Bucket;
import com.expense_management_service.dto.response.BudgetAllocationResponse.CardShare;
import com.expense_management_service.dto.response.BudgetAllocationResponse.Part;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.CostCenterBudget;
import com.expense_management_service.entity.CostCenterBudgetAllocation;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseSplit;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CorporateCardRepository;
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
 * Splits each cost center budget into company cards, liquid cash and a reserve (percentages adding up to 100) and
 * reports what each part has used. Tracking only: spending is never blocked here.
 * <ul>
 *   <li>Cards: handed out as the credit limits of the cost center's active cards (committed); used = everything charged
 *       to those cards.</li>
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
    private final CorporateCardRepository cardRepository;
    private final ExpenseLineItemRepository lineItemRepository;
    private final AuditLogRepository auditLogRepository;
    private final CurrentUserService currentUserService;

    /** Who has each card today; optional so hand-built tests keep working. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.expense_management_service.repository.CorporateCardAssignmentRepository assignmentRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.expense_management_service.repository.EmployeeCacheRepository employeeCacheRepository;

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
        Map<UUID, List<CorporateCard>> cardsByCostCenter = activeCardsByCostCenter();
        Map<UUID, String[]> holders = holders();
        Map<String, Usage> usageByYear = new HashMap<>();
        Map<UUID, CostCenterBudgetAllocation> splits = new HashMap<>();
        allocationRepository.findAll().forEach(a -> splits.put(a.getBudget().getBudgetId(), a));
        return budgets.stream()
                .map(b -> toResponse(b, splits.get(b.getBudgetId()), cardsByCostCenter, holders,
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
        return toResponse(budget, saved, activeCardsByCostCenter(), holders(), usage(String.valueOf(budget.getFiscalYear())));
    }

    @Override
    public BudgetAllocationResponse allocateCardLimits(UUID budgetId, CardLimitAllocationRequest request) {
        CostCenterBudget budget = budgetRepository.findById(budgetId)
                .orElseThrow(() -> new ResourceNotFoundException("Cost center budget not found with id: " + budgetId));
        UUID ccId = budget.getCostCenter() != null ? budget.getCostCenter().getCostCenterId() : null;
        Map<UUID, List<CorporateCard>> cardsByCostCenter = activeCardsByCostCenter();
        Map<UUID, CorporateCard> ownCards = new HashMap<>();
        cardsByCostCenter.getOrDefault(ccId, List.of()).forEach(c -> ownCards.put(c.getCardId(), c));

        Map<UUID, BigDecimal> newLimits = new HashMap<>();
        for (CardLimitAllocationRequest.CardLimit l : request.limits()) {
            if (!ownCards.containsKey(l.cardId())) {
                throw new BusinessRuleViolationException("Card " + l.cardId() + " is not an active card of cost center "
                        + budget.getCostCenter().getCostCenterCode() + ".");
            }
            newLimits.put(l.cardId(), l.creditLimit());
        }
        BigDecimal total = ownCards.values().stream()
                .map(c -> newLimits.getOrDefault(c.getCardId(), nz(c.getCreditLimit())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        CostCenterBudgetAllocation split = allocationRepository.findByBudget_BudgetId(budgetId).orElse(null);
        BigDecimal cardsPct = split == null ? defaultCards : split.getCardsPercent();
        BigDecimal share = money(pool(budget).multiply(cardsPct).divide(HUNDRED, 4, RoundingMode.HALF_UP));
        if (total.compareTo(share) > 0) {
            throw new BusinessRuleViolationException("The card limits add up to " + money(total).toPlainString()
                    + ", more than the cards share of " + share.toPlainString() + " (" + pct(cardsPct)
                    + "% of the budget). Lower some limits or give cards a bigger share.");
        }
        String me = currentUserService.getActorId();
        for (Map.Entry<UUID, BigDecimal> e : newLimits.entrySet()) {
            CorporateCard card = ownCards.get(e.getKey());
            BigDecimal old = card.getCreditLimit();
            if (old != null && old.compareTo(e.getValue()) == 0) {
                continue;
            }
            card.setCreditLimit(e.getValue());
            cardRepository.save(card);
            auditLogRepository.save(AuditLog.builder()
                    .entityName("CorporateCard")
                    .entityId(card.getCardId())
                    .action("CARD_LIMIT_ALLOCATED")
                    .oldValue(old == null ? null : money(old).toPlainString())
                    .newValue(money(e.getValue()).toPlainString())
                    .reason("From the cards share of budget " + budgetId)
                    .performedBy(me)
                    .performedAt(LocalDateTime.now())
                    .build());
        }
        log.info("Budget {}: card limits allocated, total {} of share {}", budgetId, total, share);
        return toResponse(budget, split, activeCardsByCostCenter(), holders(), usage(String.valueOf(budget.getFiscalYear())));
    }

    // ------------------------------------------------------------------ usage

    /** Card and direct spend per cost center, and spend per card, for one fiscal year (base currency). */
    record Usage(Map<UUID, BigDecimal> cards, Map<UUID, BigDecimal> direct, Map<UUID, BigDecimal> perCard) {
    }

    Usage usage(String fiscalYear) {
        Map<UUID, BigDecimal> cards = new HashMap<>();
        Map<UUID, BigDecimal> direct = new HashMap<>();
        Map<UUID, BigDecimal> perCard = new HashMap<>();
        for (ExpenseLineItem line : lineItemRepository.findForBudgetUsage(fiscalYear, NOT_COUNTED)) {
            boolean card = line.getCorporateCard() != null;
            if (card && line.getBaseAmount() != null) {
                perCard.merge(line.getCorporateCard().getCardId(), line.getBaseAmount(), BigDecimal::add);
            }
            if (!card && line.getReport().getCashAdvance() != null) {
                continue; // covered by the cash advance, already counted in that channel
            }
            Map<UUID, BigDecimal> target = card ? cards : direct;
            List<ExpenseSplit> splits = line.getExpenseSplits() == null ? List.of()
                    : line.getExpenseSplits().stream().filter(s -> s.getRemovedAt() == null).toList();
            if (!splits.isEmpty()) {
                for (ExpenseSplit split : splits) {
                    if (split.getCostCenter() != null && split.getAllocatedAmount() != null) {
                        target.merge(split.getCostCenter().getCostCenterId(), split.getAllocatedAmount(), BigDecimal::add);
                    }
                }
            } else {
                CostCenter cc = line.getCostCenter() != null ? line.getCostCenter() : line.getReport().getCostCenter();
                if (cc != null && line.getBaseAmount() != null) {
                    target.merge(cc.getCostCenterId(), line.getBaseAmount(), BigDecimal::add);
                }
            }
        }
        return new Usage(cards, direct, perCard);
    }

    /** Active cards with a cost center, grouped by it (a named card without one follows its holder, so isn't here). */
    private Map<UUID, List<CorporateCard>> activeCardsByCostCenter() {
        Map<UUID, List<CorporateCard>> result = new HashMap<>();
        for (CorporateCard c : cardRepository.findAllByOrderByNicknameAsc()) {
            if (c.getStatus() == CorporateCardStatus.ACTIVE && c.getCostCenter() != null) {
                result.computeIfAbsent(c.getCostCenter().getCostCenterId(), k -> new ArrayList<>()).add(c);
            }
        }
        return result;
    }

    /** cardId -> [employeeId, name] of whoever holds the card today (a future-dated issue doesn't count yet). */
    private Map<UUID, String[]> holders() {
        Map<UUID, String[]> result = new HashMap<>();
        if (assignmentRepository == null) {
            return result;
        }
        java.time.LocalDate today = java.time.LocalDate.now();
        Map<UUID, String> byCard = new HashMap<>();
        assignmentRepository.findByAssignedToIsNull().stream()
                .filter(a -> a.getCard() != null && a.getEmployeeId() != null
                        && (a.getAssignedFrom() == null || !a.getAssignedFrom().isAfter(today)))
                .forEach(a -> byCard.put(a.getCard().getCardId(), a.getEmployeeId()));
        Map<String, String> names = new HashMap<>();
        if (employeeCacheRepository != null && !byCard.isEmpty()) {
            employeeCacheRepository.findByEmployeeIdIn(new java.util.HashSet<>(byCard.values())).forEach(e -> names.put(
                    e.getEmployeeId(), String.join(" ", java.util.stream.Stream.of(e.getFirstName(), e.getLastName())
                            .filter(x -> x != null && !x.isBlank()).toList())));
        }
        byCard.forEach((cardId, emp) -> result.put(cardId, new String[]{emp, names.getOrDefault(emp, null)}));
        return result;
    }

    private static BigDecimal pool(CostCenterBudget b) {
        return nz(b.getBudgetAmount()).add(nz(b.getRolloverFromPrevious()));
    }

    // ------------------------------------------------------------------ mapping

    BudgetAllocationResponse toResponse(CostCenterBudget b, CostCenterBudgetAllocation split,
                                        Map<UUID, List<CorporateCard>> cardsByCostCenter, Map<UUID, String[]> holders,
                                        Usage usage) {
        CostCenter cc = b.getCostCenter();
        UUID ccId = cc != null ? cc.getCostCenterId() : null;
        BigDecimal pool = pool(b);
        boolean isDefault = split == null;
        BigDecimal cardsPct = isDefault ? defaultCards : split.getCardsPercent();
        BigDecimal liquidPct = isDefault ? defaultLiquidCash : split.getLiquidCashPercent();
        BigDecimal reservePct = isDefault ? defaultReserve : split.getReservePercent();

        List<CorporateCard> cards = cardsByCostCenter.getOrDefault(ccId, List.of());
        BigDecimal cardLimits = cards.stream().map(c -> nz(c.getCreditLimit())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal advances = nz(b.getCashAdvanceAllocated()).add(nz(b.getCashAdvanceFeeAllocated()));
        BigDecimal direct = nz(usage.direct().get(ccId));

        List<Bucket> buckets = new ArrayList<>(3);
        buckets.add(bucket(BudgetAllocationResponse.CARDS, "Company cards", cardsPct, pool,
                nz(usage.cards().get(ccId)), cardLimits, List.of()));
        buckets.add(bucket(BudgetAllocationResponse.LIQUID_CASH, "Liquid cash", liquidPct, pool, advances.add(direct), null,
                List.of(new Part("CASH_ADVANCE", "Cash advances", money(advances)),
                        new Part("DIRECT", "Direct expenses", money(direct)))));
        buckets.add(bucket(BudgetAllocationResponse.RESERVE, "Reserve", reservePct, pool, BigDecimal.ZERO, null, List.of()));
        List<CardShare> cardShares = cards.stream().map(c -> cardShare(c, holders.get(c.getCardId()),
                nz(usage.perCard().get(c.getCardId())))).toList();
        return new BudgetAllocationResponse(b.getBudgetId(), ccId, cc != null ? cc.getCostCenterCode() : null,
                cc != null ? cc.getCostCenterName() : null, b.getFiscalYear(), money(pool), isDefault, buckets, cardShares,
                isDefault ? null : split.getUpdatedBy(), isDefault ? null : split.getUpdatedAt());
    }

    static CardShare cardShare(CorporateCard c, String[] holder, BigDecimal spent) {
        BigDecimal limit = c.getCreditLimit();
        BigDecimal remaining = null;
        BigDecimal usedPercent = null;
        String status = BudgetAllocationResponse.OK;
        if (limit != null && limit.signum() > 0) {
            remaining = money(limit.subtract(spent).max(BigDecimal.ZERO));
            usedPercent = spent.multiply(HUNDRED).divide(limit, 1, RoundingMode.HALF_UP);
            status = spent.compareTo(limit) > 0 ? BudgetAllocationResponse.OVER
                    : usedPercent.compareTo(WARN_AT_PERCENT) >= 0 ? BudgetAllocationResponse.WARN : BudgetAllocationResponse.OK;
        } else if (spent.signum() > 0) {
            status = BudgetAllocationResponse.OVER;
        }
        return new CardShare(c.getCardId(), c.displayLabel(), c.getNickname(), c.getIssuingBank(), c.getNetwork(), c.getLastFour(),
                c.getCardType() != null ? c.getCardType().name() : null, holder != null ? holder[0] : null,
                holder != null ? holder[1] : null, limit == null ? null : money(limit), money(spent), remaining, usedPercent, status);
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
