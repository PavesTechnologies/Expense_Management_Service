package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.AttentionItem;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.CategorySlice;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.DepartmentBudget;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.ExpenseMetrics;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.MonthPoint;
import com.expense_management_service.dto.response.OverviewDepartmentListResponse;
import com.expense_management_service.dto.response.OverviewDepartmentListResponse.OverviewDepartment;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.PaymentRoutingStatus;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.integration.departments.DepartmentClient;
import com.expense_management_service.integration.departments.dto.DepartmentResponse;
import com.expense_management_service.service.FinanceOverviewService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Period- and department-filtered expense aggregates for the Financial Overview dashboard.
 * <p>
 * <b>Department roll-up.</b> A report belongs to {@code costCenter.departmentUuid}; when it carries no
 * cost center, to its employee's cached {@code departmentUuid}; otherwise to the "Unassigned" bucket
 * (null uuid). Both endpoints here apply exactly that rule, so the filter dropdown's counts and the
 * metrics always reconcile.
 * <p>
 * <b>Dates.</b> Every figure is counted by submission date inside the window, except
 * {@code reimbursedCash} (payment-completion date) and {@code pendingAmount}/{@code pendingCount},
 * which are "open right now, submitted on or before the window's end" - XMS keeps no status history,
 * so a true as-of-date snapshot is not available.
 * <p>
 * <b>Amounts</b> are summed from line items' base-currency {@code baseAmount}; payment-side figures
 * use what AP confirmed paying, else the reimbursable amount, matching {@code DashboardServiceImpl}.
 */
@Service
@Slf4j
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FinanceOverviewServiceImpl implements FinanceOverviewService {

    private static final int ATTENTION_SIZE = 10;
    /** The trend chart always shows at least this many months, ending with the selected period. */
    private static final int MIN_TREND_MONTHS = 6;
    private static final String UNASSIGNED = "Unassigned";

    /** Never submitted or abandoned: not spend, left out of every figure. */
    private static final Set<ReportStatus> EXCLUDED =
            EnumSet.of(ReportStatus.DRAFT, ReportStatus.CANCELLED);
    /** Decided in the claimant's favour - the money is committed. */
    private static final Set<ReportStatus> APPROVED =
            EnumSet.of(ReportStatus.APPROVED, ReportStatus.CLOSED, ReportStatus.REIMBURSED);
    /** Still moving through the workflow - nobody has decided yet. */
    private static final Set<ReportStatus> PENDING = EnumSet.of(ReportStatus.SUBMITTED, ReportStatus.PENDING_APPROVAL,
            ReportStatus.PENDING_FINANCE_VERIFICATION, ReportStatus.AWAITING_CORRECTION, ReportStatus.QUERY_RAISED);
    private static final Set<ReportStatus> REJECTED =
            EnumSet.of(ReportStatus.REJECTED, ReportStatus.POLICY_REJECTED);

    @PersistenceContext
    private EntityManager em;

    private final DepartmentClient departmentClient;

    @Value("${exchange.rate.base-currency}")
    private String baseCurrencyCode;

    // ------------------------------------------------------------------ expenses

    @Override
    public FinanceOverviewExpensesResponse expenses(LocalDate from, LocalDate to, UUID departmentUuid) {
        LocalDate previousTo = from.minusDays(1);
        LocalDate previousFrom = previousTo.minusDays(Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays());

        Period current = loadPeriod(from, to, departmentUuid);
        Period previous = loadPeriod(previousFrom, previousTo, departmentUuid);

        Map<UUID, String> departmentNames = departmentNames();
        return new FinanceOverviewExpensesResponse(
                from, to, previousFrom, previousTo,
                departmentUuid,
                departmentUuid == null ? null : departmentNames.getOrDefault(departmentUuid, "Unknown department"),
                baseCurrencyCode,
                metrics(current),
                metrics(previous),
                monthly(from, to, departmentUuid),
                categories(current.reportIds()),
                budgets(departmentNames),
                attention(current));
    }

    /** One window's reports, already department-filtered, with the money that goes with them. */
    private Period loadPeriod(LocalDate from, LocalDate to, UUID departmentUuid) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();

        List<ExpenseReport> submitted = em.createQuery("""
                        select r from ExpenseReport r
                        where r.submittedAt >= :start and r.submittedAt < :end and r.reportStatus not in :excluded
                        """, ExpenseReport.class)
                .setParameter("start", start).setParameter("end", end).setParameter("excluded", EXCLUDED)
                .getResultList();

        List<ExpenseReport> paidInWindow = em.createQuery("""
                        select r from ExpenseReport r
                        where r.paymentCompletedAt >= :start and r.paymentCompletedAt < :end
                          and r.reportStatus not in :excluded
                        """, ExpenseReport.class)
                .setParameter("start", start).setParameter("end", end).setParameter("excluded", EXCLUDED)
                .getResultList();

        // Open right now and submitted by the window's end - see the class javadoc on dates.
        List<ExpenseReport> openNow = em.createQuery("""
                        select r from ExpenseReport r
                        where r.submittedAt < :end and r.reportStatus in :pending
                        """, ExpenseReport.class)
                .setParameter("end", end).setParameter("pending", PENDING)
                .getResultList();

        List<ExpenseReport> all = new ArrayList<>(submitted);
        all.addAll(paidInWindow);
        all.addAll(openNow);
        Map<UUID, UUID> byDepartment = departmentsOf(all);

        Predicate<ExpenseReport> inDepartment = departmentUuid == null
                ? r -> true
                : r -> departmentUuid.equals(byDepartment.get(r.getReportId()));

        List<ExpenseReport> reports = submitted.stream().filter(inDepartment).toList();
        List<ExpenseReport> paid = paidInWindow.stream().filter(inDepartment).toList();
        List<ExpenseReport> open = openNow.stream().filter(inDepartment).toList();

        List<UUID> ids = new ArrayList<>(reports.stream().map(ExpenseReport::getReportId).toList());
        ids.addAll(paid.stream().map(ExpenseReport::getReportId).toList());
        ids.addAll(open.stream().map(ExpenseReport::getReportId).toList());
        return new Period(reports, paid, open, baseAmountsByReport(ids), byDepartment);
    }

    private ExpenseMetrics metrics(Period p) {
        Map<UUID, BigDecimal> gross = p.amounts();
        List<ExpenseReport> approved = p.reports().stream().filter(r -> APPROVED.contains(r.getReportStatus())).toList();
        List<ExpenseReport> pending = p.reports().stream().filter(r -> PENDING.contains(r.getReportStatus())).toList();
        List<ExpenseReport> rejected = p.reports().stream().filter(r -> REJECTED.contains(r.getReportStatus())).toList();
        List<ExpenseReport> reimbursed = p.reports().stream()
                .filter(r -> r.getPaymentRoutingStatus() == PaymentRoutingStatus.PAYMENT_COMPLETED).toList();
        List<ExpenseReport> awaiting = p.reports().stream()
                .filter(r -> r.getPaymentRoutingStatus() == PaymentRoutingStatus.APPROVED_FOR_PAYMENT).toList();

        return new ExpenseMetrics(
                sum(approved, gross).add(sum(pending, gross)),
                approved.size() + pending.size(),
                sum(approved, gross), approved.size(),
                sum(pending, gross), pending.size(),
                sum(rejected, gross), rejected.size(),
                sumPayments(reimbursed, gross), reimbursed.size(),
                sumPayments(awaiting, gross), awaiting.size(),
                sumPayments(p.paid(), gross),
                sum(p.open(), gross), p.open().size(),
                violations(p.reportIds()));
    }

    /**
     * Monthly approved / pending spend and cash paid out, over at least {@link #MIN_TREND_MONTHS}
     * months ending with {@code to}'s month - the window the dashboard's trend chart draws.
     */
    private List<MonthPoint> monthly(LocalDate from, LocalDate to, UUID departmentUuid) {
        YearMonth last = YearMonth.from(to);
        YearMonth first = YearMonth.from(from);
        if (first.isAfter(last.minusMonths(MIN_TREND_MONTHS - 1L))) first = last.minusMonths(MIN_TREND_MONTHS - 1L);

        Period trend = loadPeriod(first.atDay(1), to, departmentUuid);

        Map<YearMonth, BigDecimal[]> byMonth = new LinkedHashMap<>();
        for (YearMonth m = first; !m.isAfter(last); m = m.plusMonths(1)) {
            byMonth.put(m, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        }
        for (ExpenseReport r : trend.reports()) {
            BigDecimal[] slot = byMonth.get(YearMonth.from(r.getSubmittedAt()));
            if (slot == null) continue;
            BigDecimal value = trend.amounts().getOrDefault(r.getReportId(), BigDecimal.ZERO);
            if (APPROVED.contains(r.getReportStatus())) slot[0] = slot[0].add(value);
            else if (PENDING.contains(r.getReportStatus())) slot[1] = slot[1].add(value);
        }
        for (ExpenseReport r : trend.paid()) {
            BigDecimal[] slot = byMonth.get(YearMonth.from(r.getPaymentCompletedAt()));
            if (slot == null) continue;
            slot[2] = slot[2].add(sumPayments(List.of(r), trend.amounts()));
        }
        return byMonth.entrySet().stream()
                .map(e -> new MonthPoint(e.getKey().toString(),
                        e.getKey().getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                        e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .toList();
    }

    private List<CategorySlice> categories(Collection<UUID> reportIds) {
        if (reportIds.isEmpty()) return List.of();
        List<Object[]> rows = em.createQuery("""
                        select c.categoryId, c.categoryName, count(l), sum(l.baseAmount)
                        from ExpenseLineItem l join l.category c
                        where l.report.reportId in :ids
                        group by c.categoryId, c.categoryName
                        """, Object[].class)
                .setParameter("ids", Set.copyOf(reportIds)).getResultList();
        return rows.stream()
                .map(row -> new CategorySlice((UUID) row[0], (String) row[1], (Long) row[2], amount(row[3])))
                .sorted(Comparator.comparing(CategorySlice::amount).reversed())
                .toList();
    }

    /**
     * Cost-center budgets rolled up per department, so the budget card can show spent vs budget.
     * Deliberately ignores the department filter: the card keeps listing every department while one
     * of them is selected.
     */
    private List<DepartmentBudget> budgets(Map<UUID, String> names) {
        List<Object[]> rows = em.createQuery("""
                        select cc.departmentUuid, b.fiscalYear, sum(b.budgetAmount),
                               sum(b.budgetAmount - coalesce(b.availableBudget, b.budgetAmount))
                        from CostCenterBudget b join b.costCenter cc
                        group by cc.departmentUuid, b.fiscalYear
                        """, Object[].class)
                .getResultList();
        return rows.stream()
                .map(row -> {
                    UUID id = (UUID) row[0];
                    return new DepartmentBudget(id, departmentName(id, names), (String) row[1], amount(row[2]), amount(row[3]));
                })
                .sorted(Comparator.comparing(DepartmentBudget::budgetAmount).reversed())
                .toList();
    }

    private List<AttentionItem> attention(Period p) {
        LocalDateTime now = LocalDateTime.now();
        List<AttentionItem> items = new ArrayList<>(p.open().stream()
                .sorted(Comparator.comparing(ExpenseReport::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(r -> item(r, p.amounts(), kindOf(r.getReportStatus()), r.getSubmittedAt(), now))
                .toList());

        // Approved but still unpaid: nothing is pending a decision, but somebody still owes the employee.
        p.reports().stream()
                .filter(r -> r.getPaymentRoutingStatus() == PaymentRoutingStatus.APPROVED_FOR_PAYMENT)
                .sorted(Comparator.comparing(ExpenseReport::getApprovedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(r -> item(r, p.amounts(), "Reimbursement", r.getApprovedAt(), now))
                .forEach(items::add);

        return items.stream().limit(ATTENTION_SIZE).toList();
    }

    // ------------------------------------------------------------------ departments

    @Override
    public OverviewDepartmentListResponse departments(LocalDate from, LocalDate to, boolean includeEmpty) {
        Period period = loadPeriod(from, to, null);
        Map<UUID, String> names = departmentNames();

        Map<UUID, long[]> counts = new HashMap<>();
        Map<UUID, BigDecimal> totals = new HashMap<>();
        for (ExpenseReport r : period.reports()) {
            if (!APPROVED.contains(r.getReportStatus()) && !PENDING.contains(r.getReportStatus())) continue;
            UUID department = period.departments().get(r.getReportId());
            counts.computeIfAbsent(department, k -> new long[1])[0]++;
            totals.merge(department, period.amounts().getOrDefault(r.getReportId(), BigDecimal.ZERO), BigDecimal::add);
        }
        if (includeEmpty) names.keySet().forEach(id -> counts.computeIfAbsent(id, k -> new long[1]));

        List<OverviewDepartment> departments = counts.keySet().stream()
                .map(id -> new OverviewDepartment(id, departmentName(id, names), id == null || names.containsKey(id),
                        counts.get(id)[0], totals.getOrDefault(id, BigDecimal.ZERO)))
                // Unassigned always last, everything else by amount, highest first.
                .sorted(Comparator.comparing((OverviewDepartment d) -> d.departmentUuid() == null)
                        .thenComparing(OverviewDepartment::totalAmount, Comparator.reverseOrder()))
                .toList();

        return new OverviewDepartmentListResponse(from, to, baseCurrencyCode,
                departments.stream().mapToLong(OverviewDepartment::claimCount).sum(),
                departments.stream().map(OverviewDepartment::totalAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
                departments);
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Report to department: cost center first, the employee's cached department as a fallback, null
     * ("Unassigned") when neither is known.
     */
    private Map<UUID, UUID> departmentsOf(Collection<ExpenseReport> reports) {
        if (reports.isEmpty()) return Map.of();
        Set<UUID> ids = reports.stream().map(ExpenseReport::getReportId).collect(Collectors.toSet());

        Map<UUID, UUID> byCostCenter = em.createQuery(
                        "select r.reportId, cc.departmentUuid from ExpenseReport r join r.costCenter cc where r.reportId in :ids",
                        Object[].class)
                .setParameter("ids", ids).getResultList().stream()
                .filter(row -> row[1] != null)
                .collect(Collectors.toMap(row -> (UUID) row[0], row -> (UUID) row[1]));

        Set<String> employeeIds = reports.stream()
                .filter(r -> !byCostCenter.containsKey(r.getReportId()))
                .map(ExpenseReport::getEmployeeId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, UUID> byEmployee = employeeIds.isEmpty() ? Map.of() : em.createQuery(
                        "select e.employeeId, e.departmentUuid from EmployeeCache e where e.employeeId in :ids", Object[].class)
                .setParameter("ids", employeeIds).getResultList().stream()
                .map(row -> new Object[]{row[0], parseUuid((String) row[1])})
                .filter(row -> row[1] != null)
                .collect(Collectors.toMap(row -> (String) row[0], row -> (UUID) row[1], (a, b) -> a));

        Map<UUID, UUID> result = new HashMap<>();
        for (ExpenseReport r : reports) {
            UUID department = byCostCenter.get(r.getReportId());
            if (department == null && r.getEmployeeId() != null) department = byEmployee.get(r.getEmployeeId());
            result.put(r.getReportId(), department);
        }
        return result;
    }

    /**
     * Department names from Employee Onboarding. A failure there must not take the dashboard down:
     * the figures are XMS's own, so an empty map simply renders every department as "Unknown".
     */
    private Map<UUID, String> departmentNames() {
        try {
            return departmentClient.getAllDepartments().stream()
                    .filter(d -> d.departmentUuid() != null)
                    .collect(Collectors.toMap(DepartmentResponse::departmentUuid,
                            d -> Optional.ofNullable(d.departmentName()).orElse("Unnamed department"), (a, b) -> a,
                            LinkedHashMap::new));
        } catch (RuntimeException e) {
            log.warn("Employee Onboarding department lookup failed; falling back to unnamed departments", e);
            return Map.of();
        }
    }

    private static String departmentName(UUID id, Map<UUID, String> names) {
        if (id == null) return UNASSIGNED;
        return names.getOrDefault(id, "Unknown department");
    }

    private Map<UUID, BigDecimal> baseAmountsByReport(Collection<UUID> reportIds) {
        if (reportIds.isEmpty()) return Map.of();
        return em.createQuery("""
                        select l.report.reportId, sum(l.baseAmount) from ExpenseLineItem l
                        where l.report.reportId in :ids group by l.report.reportId
                        """, Object[].class)
                .setParameter("ids", Set.copyOf(reportIds)).getResultList().stream()
                .collect(Collectors.toMap(row -> (UUID) row[0], row -> amount(row[1])));
    }

    /** Reports in the window carrying at least one policy violation. */
    private long violations(Collection<UUID> reportIds) {
        if (reportIds.isEmpty()) return 0;
        return em.createQuery("""
                        select count(distinct v.lineItem.report.reportId) from PolicyViolation v
                        where v.lineItem.report.reportId in :ids
                        """, Long.class)
                .setParameter("ids", Set.copyOf(reportIds)).getSingleResult();
    }

    private static AttentionItem item(ExpenseReport r, Map<UUID, BigDecimal> amounts, String kind,
                                      LocalDateTime waitingSince, LocalDateTime now) {
        return new AttentionItem(r.getReportId(), r.getReportNumber(), r.getTitle(), r.getEmployeeId(),
                r.getReportStatus().name(), kind, amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO),
                waitingSince, waitingSince == null ? 0 : Math.max(Duration.between(waitingSince, now).toDays(), 0));
    }

    private static String kindOf(ReportStatus status) {
        return status == ReportStatus.PENDING_FINANCE_VERIFICATION || status == ReportStatus.QUERY_RAISED
                ? "Finance verification" : "Manager approval";
    }

    private static BigDecimal sum(Collection<ExpenseReport> reports, Map<UUID, BigDecimal> amounts) {
        return reports.stream().map(r -> amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Payment-side money: what AP confirmed paying once paid, otherwise what the employee is owed
     * (gross less cash-advance offsets) - never the gross claim, which overstates both.
     */
    private static BigDecimal sumPayments(Collection<ExpenseReport> reports, Map<UUID, BigDecimal> gross) {
        return reports.stream()
                .map(r -> r.getPaidAmount() != null ? r.getPaidAmount()
                        : r.getReimbursableAmount() != null ? r.getReimbursableAmount()
                        : gross.getOrDefault(r.getReportId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal amount(Object value) {
        return value instanceof BigDecimal b ? b : BigDecimal.ZERO;
    }

    private static UUID parseUuid(String value) {
        try {
            return value == null || value.isBlank() ? null : UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * One window's reports: those submitted in it, those paid in it, and those still open at its end,
     * with base amounts and department for all three.
     */
    private record Period(List<ExpenseReport> reports, List<ExpenseReport> paid, List<ExpenseReport> open,
                          Map<UUID, BigDecimal> amounts, Map<UUID, UUID> departments) {

        /** Only the submitted-in-window reports - what category and violation figures are built from. */
        List<UUID> reportIds() {
            return reports.stream().map(ExpenseReport::getReportId).toList();
        }
    }
}
