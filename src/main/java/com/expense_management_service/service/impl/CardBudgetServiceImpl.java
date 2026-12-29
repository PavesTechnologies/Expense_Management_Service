package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CardBudgetRequest;
import com.expense_management_service.dto.response.CardBudgetResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CardBudget;
import com.expense_management_service.entity.CardRequest;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CardBudgetRepository;
import com.expense_management_service.repository.CardRequestRepository;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.CardBudgetService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Corporate card budgets, tracked apart from the cost center budget (which covers only cash advances and direct
 * expenses). Per cost center and fiscal year:
 * <ul>
 *   <li><b>committed</b>: the spending limits of the cards out right now - current assignments ({@code assignedTo} null)
 *       whose {@code assignedFrom} falls in the fiscal year. Cost center: the card request's, else the card's own,
 *       else the holder's home cost center (an active cost center of their department, first by code).</li>
 *   <li><b>spent</b>: base amount of company card lines (a corporate card set) on the fiscal year's reports, except
 *       draft, rejected, policy-rejected and cancelled reports (the same statuses the cost center usage leaves out).
 *       Cost center: the card request of the assignment that covered the expense date, else the card's own, else the
 *       line's, else the report's. Splits are not followed: card spend is charged whole to one card budget.</li>
 *   <li><b>committedUnspent</b>: per current assignment, its limit less the counted spend charged on it by the holder
 *       since {@code assignedFrom} (never negative).</li>
 *   <li><b>available</b> = amount - spent - committedUnspent (may go negative); <b>usedPercent</b> = (spent +
 *       committedUnspent) / amount; status OVER above the amount, WARN from {@code warningPercent}, else OK.</li>
 * </ul>
 * Tracking only: nothing here blocks a card assignment or an expense.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class CardBudgetServiceImpl implements CardBudgetService {

    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    static final Set<ReportStatus> NOT_COUNTED =
            EnumSet.of(ReportStatus.DRAFT, ReportStatus.REJECTED, ReportStatus.POLICY_REJECTED, ReportStatus.CANCELLED);
    private static final Pattern FISCAL_YEAR = Pattern.compile("(\\d{4})-(\\d{4})");
    private static final String ACTIVE = "ACTIVE";

    private final CardBudgetRepository cardBudgetRepository;
    private final CostCenterRepository costCenterRepository;
    private final CorporateCardAssignmentRepository assignmentRepository;
    private final CardRequestRepository cardRequestRepository;
    private final ExpenseLineItemRepository lineItemRepository;
    private final EmployeeCacheRepository employeeCacheRepository;
    private final AuditLogRepository auditLogRepository;
    private final CurrentUserService currentUserService;

    // ------------------------------------------------------------------ read

    @Override
    @Transactional(readOnly = true)
    public List<CardBudgetResponse> list(String fiscalYear) {
        String fy = fiscalYear == null || fiscalYear.isBlank() ? ExpenseReportServiceImpl.fiscalYearFor(LocalDate.now())
                : fiscalYear.trim();
        Usage usage = usage(fy);
        List<CardBudgetResponse> result = new ArrayList<>();
        Set<UUID> budgeted = new HashSet<>();
        for (CardBudget b : cardBudgetRepository.findByFiscalYearWithCostCenter(fy)) {
            budgeted.add(b.getCostCenter().getCostCenterId());
            result.add(toResponse(b, b.getCostCenter(), fy, usage));
        }
        for (Map.Entry<UUID, CostCenter> e : usage.costCenters().entrySet()) {
            if (!budgeted.contains(e.getKey())) {
                result.add(toResponse(null, e.getValue(), fy, usage));
            }
        }
        result.sort(Comparator.comparing((CardBudgetResponse r) -> r.costCenterCode() == null ? "" : r.costCenterCode(),
                String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public CardBudgetResponse get(UUID budgetId) {
        CardBudget b = find(budgetId);
        return toResponse(b, b.getCostCenter(), b.getFiscalYear(), usage(b.getFiscalYear()));
    }

    // ------------------------------------------------------------------ write

    @Override
    public CardBudgetResponse create(CardBudgetRequest request) {
        String fy = validFiscalYear(request.fiscalYear());
        CostCenter cc = costCenterRepository.findById(request.costCenterId())
                .orElseThrow(() -> new ResourceNotFoundException("Cost center not found with id: " + request.costCenterId()));
        cardBudgetRepository.findByCostCenter_CostCenterIdAndFiscalYearIgnoreCase(cc.getCostCenterId(), fy).ifPresent(x -> {
            throw new DuplicateResourceException("Cost center " + cc.getCostCenterCode() + " already has a card budget for " + fy + ".");
        });
        String me = currentUserService.getActorId();
        CardBudget saved = cardBudgetRepository.save(CardBudget.builder()
                .costCenter(cc)
                .fiscalYear(fy)
                .amount(request.amount())
                .warningPercent(request.warningPercent() != null ? request.warningPercent() : CardBudget.DEFAULT_WARNING_PERCENT)
                .notes(blankToNull(request.notes()))
                .createdBy(me)
                .updatedBy(me)
                .build());
        audit(saved.getBudgetId(), "CARD_BUDGET_CREATED", null, describe(saved), me);
        log.info("Card budget {} created for {} {}: {}", saved.getBudgetId(), cc.getCostCenterCode(), fy, request.amount());
        return toResponse(saved, cc, fy, usage(fy));
    }

    @Override
    public CardBudgetResponse update(UUID budgetId, CardBudgetRequest request) {
        CardBudget b = find(budgetId);
        String fy = validFiscalYear(request.fiscalYear());
        CostCenter cc = b.getCostCenter();
        if (!Objects.equals(cc.getCostCenterId(), request.costCenterId())) {
            cc = costCenterRepository.findById(request.costCenterId())
                    .orElseThrow(() -> new ResourceNotFoundException("Cost center not found with id: " + request.costCenterId()));
        }
        CostCenter target = cc;
        cardBudgetRepository.findByCostCenter_CostCenterIdAndFiscalYearIgnoreCase(target.getCostCenterId(), fy)
                .filter(other -> !other.getBudgetId().equals(budgetId))
                .ifPresent(x -> {
                    throw new DuplicateResourceException("Cost center " + target.getCostCenterCode()
                            + " already has a card budget for " + fy + ".");
                });
        String before = describe(b);
        String me = currentUserService.getActorId();
        b.setCostCenter(target);
        b.setFiscalYear(fy);
        b.setAmount(request.amount());
        if (request.warningPercent() != null) {
            b.setWarningPercent(request.warningPercent());
        }
        b.setNotes(blankToNull(request.notes()));
        b.setUpdatedBy(me);
        b.setUpdatedAt(LocalDateTime.now());
        CardBudget saved = cardBudgetRepository.save(b);
        audit(budgetId, "CARD_BUDGET_UPDATED", before, describe(saved), me);
        return toResponse(saved, target, fy, usage(fy));
    }

    @Override
    public void delete(UUID budgetId) {
        CardBudget b = find(budgetId);
        String before = describe(b);
        cardBudgetRepository.delete(b);
        audit(budgetId, "CARD_BUDGET_DELETED", before, null, currentUserService.getActorId());
        log.info("Card budget {} deleted ({})", budgetId, before);
    }

    // ------------------------------------------------------------------ assignment warning

    /**
     * Runs in its own read-only transaction, so that a failure while working out the warning (swallowed below) can never
     * mark the caller's card-assignment transaction rollback-only.
     */
    @Override
    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public String assignmentWarning(UUID costCenterId, LocalDate onDate, BigDecimal newLimit) {
        try {
            BigDecimal limit = newLimit == null ? BigDecimal.ZERO : newLimit.max(BigDecimal.ZERO);
            if (costCenterId == null) {
                return "This card has no cost center, so its limit is not tracked against any card budget.";
            }
            String fy = ExpenseReportServiceImpl.fiscalYearFor(onDate != null ? onDate : LocalDate.now());
            CardBudget b = cardBudgetRepository.findByCostCenter_CostCenterIdAndFiscalYearIgnoreCase(costCenterId, fy).orElse(null);
            String code = b != null ? b.getCostCenter().getCostCenterCode()
                    : costCenterRepository.findById(costCenterId).map(CostCenter::getCostCenterCode).orElse(String.valueOf(costCenterId));
            if (b == null) {
                return "Cost center " + code + " has no card budget for " + fy + ", so this card limit"
                        + (limit.signum() > 0 ? " of " + fmt(limit) : "") + " is not tracked against a budget.";
            }
            Usage usage = usage(fy);
            BigDecimal amount = nz(b.getAmount());
            BigDecimal used = nz(usage.spent().get(costCenterId)).add(nz(usage.committedUnspent().get(costCenterId)));
            BigDecimal available = amount.subtract(used);
            BigDecimal after = available.subtract(limit);
            if (after.signum() < 0) {
                return "This card limit of " + fmt(limit) + " goes over the " + fy + " card budget of cost center " + code
                        + " by " + fmt(after.negate()) + " (only " + fmt(available.max(BigDecimal.ZERO))
                        + " of " + fmt(amount) + " is left).";
            }
            if (amount.signum() > 0) {
                BigDecimal pct = used.add(limit).multiply(HUNDRED).divide(amount, 1, RoundingMode.HALF_UP);
                if (pct.compareTo(nz(b.getWarningPercent())) >= 0) {
                    return "With this card limit, " + pct.stripTrailingZeros().toPlainString() + "% of the " + fy
                            + " card budget of cost center " + code + " is used (" + fmt(after) + " of "
                            + fmt(amount) + " left).";
                }
            }
            return null;
        } catch (RuntimeException e) {
            // A warning must never stop a card from being assigned.
            log.warn("Card budget warning for cost center {} could not be worked out", costCenterId, e);
            return null;
        }
    }

    // ------------------------------------------------------------------ usage

    /** Per cost center for one fiscal year: limits out, their unspent part, spend, open assignment count. */
    record Usage(Map<UUID, BigDecimal> committed, Map<UUID, BigDecimal> committedUnspent, Map<UUID, BigDecimal> spent,
                 Map<UUID, Integer> activeCards, Map<UUID, CostCenter> costCenters) {
    }

    Usage usage(String fiscalYear) {
        Map<UUID, BigDecimal> committed = new HashMap<>();
        Map<UUID, BigDecimal> unspent = new HashMap<>();
        Map<UUID, BigDecimal> spent = new HashMap<>();
        Map<UUID, Integer> activeCards = new HashMap<>();
        Map<UUID, CostCenter> costCenters = new LinkedHashMap<>();

        List<CorporateCardAssignment> assignments = assignmentRepository.findAll();
        Map<UUID, CardRequest> requests = new HashMap<>();
        Set<UUID> requestIds = new HashSet<>();
        assignments.forEach(a -> {
            if (a.getCardRequestId() != null) {
                requestIds.add(a.getCardRequestId());
            }
        });
        if (!requestIds.isEmpty()) {
            cardRequestRepository.findAllById(requestIds).forEach(r -> requests.put(r.getRequestId(), r));
        }
        List<ExpenseLineItem> lines = lineItemRepository.findCardLinesForBudget(fiscalYear, NOT_COUNTED);

        // Spend
        for (ExpenseLineItem line : lines) {
            BigDecimal amount = line.getBaseAmount();
            if (amount == null || line.getCorporateCard() == null || line.getReport() == null) {
                continue;
            }
            CorporateCardAssignment holding = holding(assignments, line);
            CostCenter cc = requestCostCenter(holding, requests);
            if (cc == null) {
                cc = line.getCorporateCard().getCostCenter();
            }
            if (cc == null) {
                cc = line.getCostCenter() != null ? line.getCostCenter() : line.getReport().getCostCenter();
            }
            if (cc != null) {
                spent.merge(cc.getCostCenterId(), amount, BigDecimal::add);
                costCenters.putIfAbsent(cc.getCostCenterId(), cc);
            }
        }

        // Limits out right now
        Map<String, CostCenter> homeCache = new HashMap<>();
        for (CorporateCardAssignment a : assignments) {
            if (!a.isCurrent() || a.getSpendLimit() == null || a.getCard() == null || a.getAssignedFrom() == null
                    || !fiscalYear.equalsIgnoreCase(ExpenseReportServiceImpl.fiscalYearFor(a.getAssignedFrom()))) {
                continue;
            }
            CostCenter cc = requestCostCenter(a, requests);
            if (cc == null) {
                cc = a.getCard().getCostCenter();
            }
            if (cc == null) {
                cc = homeCache.computeIfAbsent(a.getEmployeeId(), this::homeCostCenter);
            }
            if (cc == null) {
                continue;
            }
            UUID id = cc.getCostCenterId();
            BigDecimal limit = a.getSpendLimit().max(BigDecimal.ZERO);
            BigDecimal charged = lines.stream()
                    .filter(l -> l.getBaseAmount() != null && l.getCorporateCard() != null
                            && a.getCard().getCardId().equals(l.getCorporateCard().getCardId())
                            && Objects.equals(a.getEmployeeId(), l.getReport().getEmployeeId())
                            && l.getExpenseDate() != null && a.covers(l.getExpenseDate()))
                    .map(ExpenseLineItem::getBaseAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            committed.merge(id, limit, BigDecimal::add);
            unspent.merge(id, limit.subtract(charged).max(BigDecimal.ZERO), BigDecimal::add);
            activeCards.merge(id, 1, Integer::sum);
            costCenters.putIfAbsent(id, cc);
        }
        return new Usage(committed, unspent, spent, activeCards, costCenters);
    }

    /** The assignment under which the report's owner held the line's card on the expense date. */
    private static CorporateCardAssignment holding(List<CorporateCardAssignment> assignments, ExpenseLineItem line) {
        String owner = line.getReport().getEmployeeId();
        LocalDate date = line.getExpenseDate();
        UUID cardId = line.getCorporateCard().getCardId();
        if (owner == null || date == null || cardId == null) {
            return null;
        }
        return assignments.stream()
                .filter(a -> a.getCard() != null && cardId.equals(a.getCard().getCardId())
                        && owner.equals(a.getEmployeeId()) && a.covers(date))
                .findFirst().orElse(null);
    }

    private static CostCenter requestCostCenter(CorporateCardAssignment a, Map<UUID, CardRequest> requests) {
        if (a == null || a.getCardRequestId() == null) {
            return null;
        }
        CardRequest r = requests.get(a.getCardRequestId());
        return r != null ? r.getCostCenter() : null;
    }

    /** An active cost center of the employee's department, first by code; null when none can be found. */
    private CostCenter homeCostCenter(String employeeId) {
        if (employeeId == null || employeeCacheRepository == null) {
            return null;
        }
        String department = employeeCacheRepository.findByEmployeeId(employeeId)
                .map(e -> e.getDepartmentUuid()).orElse(null);
        if (department == null || department.isBlank()) {
            return null;
        }
        try {
            return costCenterRepository.findByDepartmentUuidOrderByCostCenterCodeAsc(UUID.fromString(department.trim()))
                    .stream().filter(cc -> ACTIVE.equalsIgnoreCase(cc.getStatus())).findFirst().orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ mapping

    CardBudgetResponse toResponse(CardBudget b, CostCenter cc, String fiscalYear, Usage usage) {
        UUID id = cc != null ? cc.getCostCenterId() : null;
        BigDecimal committed = nz(usage.committed().get(id));
        BigDecimal unspent = nz(usage.committedUnspent().get(id));
        BigDecimal spent = nz(usage.spent().get(id));
        int activeCards = usage.activeCards().getOrDefault(id, 0);
        String code = cc != null ? cc.getCostCenterCode() : null;
        String name = cc != null ? cc.getCostCenterName() : null;
        if (b == null) {
            return new CardBudgetResponse(null, id, code, name, fiscalYear, null, null, money(committed), money(unspent),
                    money(spent), null, null, CardBudgetResponse.NO_BUDGET, activeCards, null, null, null, null, null);
        }
        BigDecimal amount = nz(b.getAmount());
        BigDecimal used = spent.add(unspent);
        BigDecimal available = amount.subtract(used);
        BigDecimal usedPercent = amount.signum() > 0 ? used.multiply(HUNDRED).divide(amount, 1, RoundingMode.HALF_UP) : null;
        String status;
        if (used.compareTo(amount) > 0) {
            status = CardBudgetResponse.OVER;
        } else if (usedPercent != null && usedPercent.compareTo(nz(b.getWarningPercent())) >= 0) {
            status = CardBudgetResponse.WARN;
        } else {
            status = CardBudgetResponse.OK;
        }
        return new CardBudgetResponse(b.getBudgetId(), id, code, name, b.getFiscalYear(), money(amount),
                b.getWarningPercent(), money(committed), money(unspent), money(spent), money(available), usedPercent, status,
                activeCards, b.getNotes(), b.getCreatedBy(), b.getCreatedAt(), b.getUpdatedBy(), b.getUpdatedAt());
    }

    // ------------------------------------------------------------------ helpers

    private CardBudget find(UUID budgetId) {
        return cardBudgetRepository.findById(budgetId)
                .orElseThrow(() -> new ResourceNotFoundException("Card budget not found with id: " + budgetId));
    }

    /** "2026-2027": four-digit years, the second one after the first (the April-March label budgets use). */
    static String validFiscalYear(String fiscalYear) {
        String fy = fiscalYear == null ? "" : fiscalYear.trim();
        var m = FISCAL_YEAR.matcher(fy);
        if (!m.matches() || Integer.parseInt(m.group(2)) != Integer.parseInt(m.group(1)) + 1) {
            throw new BusinessRuleViolationException("Fiscal year must look like 2026-2027 (April to March).");
        }
        return fy;
    }

    private void audit(UUID id, String action, String before, String after, String me) {
        auditLogRepository.save(AuditLog.builder()
                .entityName("CardBudget")
                .entityId(id)
                .action(action)
                .oldValue(before)
                .newValue(after)
                .performedBy(me)
                .performedAt(LocalDateTime.now())
                .build());
    }

    private static String describe(CardBudget b) {
        return (b.getCostCenter() != null ? b.getCostCenter().getCostCenterCode() : "-") + " " + b.getFiscalYear()
                + ": " + fmt(nz(b.getAmount())) + ", warn at " + (b.getWarningPercent() == null ? "-"
                : b.getWarningPercent().stripTrailingZeros().toPlainString()) + "%";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String fmt(BigDecimal v) {
        return String.format(Locale.ROOT, "%,.2f", v);
    }
}
