package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.EmployeeLedgerResponse;
import com.expense_management_service.dto.response.EmployeeLedgerResponse.AdvanceStatus;
import com.expense_management_service.dto.response.EmployeeLedgerResponse.Deduction;
import com.expense_management_service.dto.response.EmployeeLedgerResponse.Entry;
import com.expense_management_service.entity.ApPaymentAllocation;
import com.expense_management_service.entity.ApPaymentBatch;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CashAdvanceAdjustment;
import com.expense_management_service.entity.CashAdvanceRepayment;
import com.expense_management_service.entity.EmployeeCache;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.SalaryDeductionInstallment;
import com.expense_management_service.entity.SalaryDeductionPlan;
import com.expense_management_service.entity.SalaryDeductionRequest;
import com.expense_management_service.entity.SupplementaryPayment;
import com.expense_management_service.enums.PaymentRoutingStatus;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.EmployeeLedgerService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Builds money ledgers from records that already exist; it writes nothing and needs no table of its own.
 *
 * <p>Sources, counted the same way as the employee dashboard so the two always agree:
 * <ul>
 *   <li>IN (paid to the employee): advance cash paid out ({@link CashAdvance#getDisbursedAt()}), AP reimbursement
 *       allocations in a recorded batch, paid late-bill (supplementary) payments, and older reports marked paid that
 *       have no allocation rows.</li>
 *   <li>OUT (paid back by the employee): advance repayments; a repayment posted by payroll is a salary deduction.</li>
 *   <li>MEMO: active (not reversed) bills settled against an advance. No cash moves, so the balance does not change.</li>
 * </ul>
 * One employee's ledger and Finance's ledger of everyone are the same lines; the second also names the employee and
 * who recorded each payment.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EmployeeLedgerServiceImpl implements EmployeeLedgerService {

    static final String IN = "IN";
    static final String OUT = "OUT";
    static final String MEMO = "MEMO";
    static final String ADVANCE_DISBURSED = "ADVANCE_DISBURSED";

    private final CurrentUserService currentUserService;
    private final EmployeeCacheRepository employeeCacheRepository;

    @PersistenceContext
    private EntityManager em;

    @Value("${exchange.rate.base-currency}")
    private String baseCurrencyCode;

    @Override
    public EmployeeLedgerResponse myLedger(LocalDate from, LocalDate to) {
        String me = currentUserService.getEmployeeId();
        // Some accounts' tokens carry no employee_id claim. Such a caller has no ledger of their own: return an empty
        // one. Never fall through to the all-employees query, which would show them everyone's money.
        if (me == null || me.isBlank()) {
            return build(List.of(), from, to, baseCurrencyCode);
        }
        return build(collect(me.trim()), from, to, baseCurrencyCode).withAdvances(advanceStatusesFor(me.trim()));
    }

    @Override
    public EmployeeLedgerResponse teamLedger(LocalDate from, LocalDate to, String employeeId) {
        String one = employeeId == null || employeeId.isBlank() ? null : employeeId.trim();
        List<Entry> lines = one == null ? collectEveryone() : collect(one);
        return build(withNames(lines), from, to, baseCurrencyCode).withAdvances(advanceStatusesFor(one));
    }

    /** Finance only: every employee's lines. Kept apart from {@link #collect} so no missing ID can ever reach it. */
    private List<Entry> collectEveryone() {
        return collectFor(null);
    }

    /** One employee's lines. Refuses a missing ID instead of widening to everyone. */
    private List<Entry> collect(String employeeId) {
        if (employeeId == null || employeeId.isBlank()) {
            throw new IllegalArgumentException("An employee ID is required for a single-employee ledger");
        }
        return collectFor(employeeId);
    }

    /** Every line for one employee, or for all employees when {@code employeeId} is null. Not yet sorted. */
    private List<Entry> collectFor(String employeeId) {
        List<Entry> all = new ArrayList<>();

        // ---- Cash advances paid out. Who paid each one out is on its disbursement audit record.
        List<CashAdvance> advances = query(
                "select a from CashAdvance a where a.disbursedAt is not null", "a.employeeId", employeeId, CashAdvance.class);
        Map<UUID, String> disbursedBy = disbursedBy(advances.stream().map(CashAdvance::getAdvanceId).toList());
        for (CashAdvance a : advances) {
            // Legacy company card requests stored as advances carry no cash: they belong to the card flow's own statement.
            if (CorporateCardServiceImpl.isCardAdvance(a)) continue;
            BigDecimal paid = a.getDisbursedAmount() != null ? a.getDisbursedAmount() : nz(a.getAmount());
            // An advance funded only by a balance carried in pays out no new cash.
            if (paid.signum() == 0) continue;
            all.add(entry(a.getDisbursedAt(), "ADVANCE_DISBURSED", IN, a.getAdvanceNumber(), titleOf(a),
                    join("Cash advance paid out", a.getPurpose(), a.getDisbursementReference()),
                    paid, "ADVANCE", a.getAdvanceId(), a.getEmployeeId(), disbursedBy.get(a.getAdvanceId())));
        }

        // ---- Money returned on advances, in cash or through payroll.
        for (CashAdvanceRepayment r : query(
                "select r from CashAdvanceRepayment r join fetch r.cashAdvance a where 1 = 1", "a.employeeId", employeeId,
                CashAdvanceRepayment.class)) {
            if (r.getAmount() == null) continue;
            // A bypass records Finance waiving a card deduction: no money moved, so it is not a ledger line.
            if (CashAdvanceUtilizationCalculator.isBypass(r)) continue;
            // Recoveries on legacy card requests are card money, never advance cash returned.
            if (CorporateCardServiceImpl.isCardAdvance(r.getCashAdvance())) continue;
            boolean payroll = CashAdvancePayrollPosting.PAYMENT_MODE.equalsIgnoreCase(r.getPaymentMethod())
                    || CashAdvancePayrollPosting.PAYMENT_MODE.equalsIgnoreCase(r.getPaymentMode());
            LocalDateTime when = r.getRepaidAt() != null ? r.getRepaidAt()
                    : r.getTransferDate() != null ? r.getTransferDate().atStartOfDay() : null;
            CashAdvance a = r.getCashAdvance();
            all.add(entry(when, payroll ? "SALARY_DEDUCTION" : "ADVANCE_RETURNED", OUT, a.getAdvanceNumber(), titleOf(a),
                    join(payroll ? "Deducted from salary" : "Advance cash returned", r.getPaymentReference()),
                    r.getAmount(), "ADVANCE", a.getAdvanceId(), a.getEmployeeId(), r.getRepaidBy()));
        }

        // ---- Bills settled against an advance (memo: no cash moves). Each report's advance(s) are kept so a later
        // reimbursement of the same report can say it is the excess over that advance.
        Map<UUID, List<CashAdvance>> advancesOfReport = new HashMap<>();
        for (CashAdvanceAdjustment adj : query(
                "select j from CashAdvanceAdjustment j join fetch j.cashAdvance a left join fetch j.report where j.reversed = false",
                "a.employeeId", employeeId, CashAdvanceAdjustment.class)) {
            if (adj.getAdjustedAmount() == null) continue;
            ExpenseReport report = adj.getReport();
            CashAdvance a = adj.getCashAdvance();
            if (CorporateCardServiceImpl.isCardAdvance(a)) continue;
            if (report != null) {
                List<CashAdvance> list = advancesOfReport.computeIfAbsent(report.getReportId(), k -> new ArrayList<>());
                if (list.stream().noneMatch(x -> x.getAdvanceId().equals(a.getAdvanceId()))) list.add(a);
            }
            all.add(related(entry(adj.getAdjustedAt(), "SETTLED_FROM_ADVANCE", MEMO,
                    report != null ? report.getReportNumber() : a.getAdvanceNumber(),
                    report != null && !nzs(report.getTitle()).isBlank() ? report.getTitle().trim() : titleOf(a),
                    "Bills settled from advance " + nzs(a.getAdvanceNumber()), adj.getAdjustedAmount(),
                    report != null ? "REPORT" : "ADVANCE", report != null ? report.getReportId() : a.getAdvanceId(),
                    a.getEmployeeId(), null), a.getAdvanceNumber(), titleOf(a), "ADVANCE", a.getAdvanceId()));
        }

        // ---- Reimbursements paid by AP, one line per allocation in a recorded batch. Late-bill allocations are left out
        // here: they are listed once below, from their supplementary payment.
        Set<UUID> reportsWithAllocations = new HashSet<>();
        TypedQuery<ApPaymentAllocation> allocQuery = em.createQuery("""
                        select x from ApPaymentAllocation x join fetch x.batch b join fetch x.report r
                        where x.supplementaryClaim is null and b.status = :recorded
                        """ + (employeeId != null ? " and r.employeeId = :emp" : ""), ApPaymentAllocation.class)
                .setParameter("recorded", ApPaymentBatch.RECORDED);
        if (employeeId != null) allocQuery.setParameter("emp", employeeId);
        for (ApPaymentAllocation alloc : allocQuery.getResultList()) {
            ExpenseReport r = alloc.getReport();
            reportsWithAllocations.add(r.getReportId());
            if (alloc.getAmount() == null) continue;
            ApPaymentBatch b = alloc.getBatch();
            LocalDateTime when = b.getPaymentDate() != null ? b.getPaymentDate().atStartOfDay() : b.getRecordedAt();
            all.add(withAdvance(entry(when, "REIMBURSEMENT_PAID", IN, r.getReportNumber(), blankToNull(r.getTitle()),
                    join("Reimbursement paid to bank", b.getBankReference()),
                    alloc.getAmount(), "REPORT", r.getReportId(), r.getEmployeeId(), b.getRecordedBy()),
                    advancesOfReport.get(r.getReportId())));
        }
        // Older reports marked paid before allocation rows existed: one line for the amount AP confirmed.
        TypedQuery<ExpenseReport> paidQuery = em.createQuery(
                        "select r from ExpenseReport r where r.paymentRoutingStatus = :done"
                                + (employeeId != null ? " and r.employeeId = :emp" : ""), ExpenseReport.class)
                .setParameter("done", PaymentRoutingStatus.PAYMENT_COMPLETED);
        if (employeeId != null) paidQuery.setParameter("emp", employeeId);
        for (ExpenseReport r : paidQuery.getResultList()) {
            if (reportsWithAllocations.contains(r.getReportId())) continue;
            BigDecimal amount = r.getPaidAmount() != null ? r.getPaidAmount() : r.getReimbursableAmount();
            if (amount == null || amount.signum() == 0) continue;
            all.add(withAdvance(entry(r.getPaymentCompletedAt(), "REIMBURSEMENT_PAID", IN, r.getReportNumber(),
                    blankToNull(r.getTitle()), "Reimbursement paid to bank", amount, "REPORT", r.getReportId(),
                    r.getEmployeeId(), r.getPaymentCompletedBy()), advancesOfReport.get(r.getReportId())));
        }

        // ---- Late bills (supplementary claims) paid by AP.
        TypedQuery<SupplementaryPayment> lateQuery = em.createQuery("""
                        select p from SupplementaryPayment p join fetch p.claim c where p.status = :paid
                        """ + (employeeId != null ? " and c.employeeId = :emp" : ""), SupplementaryPayment.class)
                .setParameter("paid", SupplementaryPayment.PAID);
        if (employeeId != null) lateQuery.setParameter("emp", employeeId);
        for (SupplementaryPayment p : lateQuery.getResultList()) {
            if (p.getAmount() == null) continue;
            LocalDateTime when = p.getPaidAt() != null ? p.getPaidAt()
                    : p.getPaymentDate() != null ? p.getPaymentDate().atStartOfDay() : null;
            ExpenseReport original = p.getClaim().getOriginal();
            Entry late = entry(when, "LATE_BILL_PAID", IN, p.getClaim().getClaimNumber(),
                    original != null ? blankToNull(original.getTitle()) : null,
                    join("Late bill paid to bank", p.getBankReference()),
                    p.getAmount(), "CLAIM", p.getClaim().getClaimId(), p.getClaim().getEmployeeId(), p.getPaidBy());
            all.add(original != null ? related(late, original.getReportNumber(), blankToNull(original.getTitle()), "REPORT", original.getReportId()) : late);
        }
        return all;
    }

    /**
     * For each advance paid out (one employee's, or everyone's when {@code employeeId} is null): what is being done with
     * its remaining balance. Carried-forward amounts come from the advance record; salary deductions still to come from
     * its active deduction plan, and from deduction requests sent to payroll outside a plan. Read only.
     */
    private List<AdvanceStatus> advanceStatusesFor(String employeeId) {
        List<CashAdvance> advances = query(
                "select a from CashAdvance a where a.disbursedAt is not null", "a.employeeId", employeeId, CashAdvance.class);
        Map<UUID, List<Deduction>> coming = new HashMap<>();
        Set<UUID> planRequests = new HashSet<>();
        for (SalaryDeductionPlan plan : query(
                "select distinct p from SalaryDeductionPlan p join fetch p.advance left join fetch p.installments where p.status = '"
                        + SalaryDeductionPlan.ACTIVE + "'", "p.employeeId", employeeId, SalaryDeductionPlan.class)) {
            for (SalaryDeductionInstallment i : plan.getInstallments()) {
                if (i.getSalaryDeductionRequestId() != null) planRequests.add(i.getSalaryDeductionRequestId());
                boolean toCome = SalaryDeductionInstallment.SCHEDULED.equals(i.getStatus())
                        || SalaryDeductionInstallment.REQUESTED.equals(i.getStatus());
                if (!toCome) continue;
                BigDecimal amount = i.getRequestedAmount() != null ? i.getRequestedAmount()
                        : nz(i.getPlannedAmount()).add(nz(i.getCarriedInAmount()));
                coming.computeIfAbsent(plan.getAdvance().getAdvanceId(), k -> new ArrayList<>())
                        .add(new Deduction(i.getPayrollMonth(), amount, i.getStatus()));
            }
        }
        for (SalaryDeductionRequest r : query(
                "select r from SalaryDeductionRequest r join fetch r.advance where r.status in ('"
                        + SalaryDeductionRequest.PENDING_SEND + "', '" + SalaryDeductionRequest.SENT_TO_PAYROLL + "')",
                "r.employeeId", employeeId, SalaryDeductionRequest.class)) {
            if (planRequests.contains(r.getSalaryDeductionRequestId()) || r.getRequestedAmount() == null) continue;
            coming.computeIfAbsent(r.getAdvance().getAdvanceId(), k -> new ArrayList<>())
                    .add(new Deduction(r.getPayrollMonth(), r.getRequestedAmount(), SalaryDeductionInstallment.REQUESTED));
        }
        coming.values().forEach(list -> list.sort(Comparator.comparing(Deduction::payrollMonth, Comparator.nullsLast(Comparator.naturalOrder()))));

        return advances.stream()
                .filter(a -> !CorporateCardServiceImpl.isCardAdvance(a))
                .map(a -> new AdvanceStatus(a.getAdvanceNumber(), a.getAdvanceId(), a.getEmployeeId(), a.getStatus(),
                        nz(a.getOutstandingBalance()), nz(a.getCarriedInAmount()), nz(a.getCarriedOutAmount()),
                        nz(a.getCarryForwardReadyAmount()), coming.getOrDefault(a.getAdvanceId(), List.of())))
                .toList();
    }

    /** Runs {@code jpql}, narrowed to one employee when {@code employeeId} is set. The JPQL must already have a where. */
    private <T> List<T> query(String jpql, String employeeField, String employeeId, Class<T> type) {
        TypedQuery<T> q = em.createQuery(employeeId != null ? jpql + " and " + employeeField + " = :emp" : jpql, type);
        if (employeeId != null) q.setParameter("emp", employeeId);
        return q.getResultList();
    }

    /** Who paid out each advance, from its latest disbursement audit record. */
    private Map<UUID, String> disbursedBy(List<UUID> advanceIds) {
        Map<UUID, String> result = new HashMap<>();
        if (advanceIds.isEmpty()) return result;
        // Ordered oldest first, so the latest record wins.
        for (int i = 0; i < advanceIds.size(); i += 1000) {
            em.createQuery("""
                            select l from AuditLog l where l.entityName = 'CashAdvance' and l.action = 'CASH_ADVANCE_DISBURSED'
                            and l.entityId in :ids order by l.performedAt asc
                            """, AuditLog.class)
                    .setParameter("ids", advanceIds.subList(i, Math.min(advanceIds.size(), i + 1000)))
                    .getResultList()
                    .forEach(l -> result.put(l.getEntityId(), l.getPerformedBy()));
        }
        return result;
    }

    /** Fills in employee names and turns "processed by" IDs into names, from the employee cache. */
    private List<Entry> withNames(List<Entry> entries) {
        Set<String> ids = new HashSet<>();
        entries.forEach(e -> {
            if (e.employeeId() != null) ids.add(e.employeeId());
            if (e.processedBy() != null) ids.add(e.processedBy());
        });
        Map<String, String> names = new HashMap<>();
        if (!ids.isEmpty()) {
            for (EmployeeCache c : employeeCacheRepository.findByEmployeeIdIn(ids)) {
                String name = (nzs(c.getFirstName()) + " " + nzs(c.getLastName())).trim();
                if (!name.isEmpty()) names.put(c.getEmployeeId(), name);
            }
        }
        return entries.stream().map(e -> new Entry(e.date(), e.type(), e.direction(), e.reference(), e.title(), e.description(),
                e.amountIn(), e.amountOut(), e.memoAmount(), e.runningBalance(), e.linkType(), e.linkId(),
                e.employeeId(), names.getOrDefault(e.employeeId(), e.employeeId()),
                e.processedBy() == null ? null : names.getOrDefault(e.processedBy(), e.processedBy()),
                e.processedById(), e.relatedReference(), e.relatedTitle(), e.relatedLinkType(), e.relatedLinkId())).toList();
    }

    /**
     * Sorts the lines, sums everything before {@code from} into the opening balance, keeps the lines inside the range
     * and gives each its running balance. Lines without a date cannot be placed in time, so they sort last and count
     * only when no {@code to} date is set. Package-private so it can be tested without a database.
     */
    static EmployeeLedgerResponse build(List<Entry> all, LocalDate from, LocalDate to, String currency) {
        LocalDateTime start = from != null ? from.atStartOfDay() : null;
        LocalDateTime end = to != null ? to.atTime(LocalTime.MAX) : null;
        List<Entry> sorted = all.stream()
                .sorted(Comparator.comparing(Entry::date, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        BigDecimal opening = BigDecimal.ZERO;
        for (Entry e : sorted) {
            if (start != null && e.date() != null && e.date().isBefore(start)) {
                opening = opening.add(net(e));
            }
        }
        BigDecimal balance = opening;
        BigDecimal totalIn = BigDecimal.ZERO;
        BigDecimal totalOut = BigDecimal.ZERO;
        BigDecimal totalMemo = BigDecimal.ZERO;
        BigDecimal totalAdvance = BigDecimal.ZERO;
        List<Entry> visible = new ArrayList<>();
        for (Entry e : sorted) {
            if (start != null && e.date() != null && e.date().isBefore(start)) continue;
            if (end != null && (e.date() == null || e.date().isAfter(end))) continue;
            balance = balance.add(net(e));
            totalIn = totalIn.add(nz(e.amountIn()));
            totalOut = totalOut.add(nz(e.amountOut()));
            totalMemo = totalMemo.add(nz(e.memoAmount()));
            if (ADVANCE_DISBURSED.equals(e.type())) totalAdvance = totalAdvance.add(nz(e.amountIn()));
            visible.add(new Entry(e.date(), e.type(), e.direction(), e.reference(), e.title(), e.description(),
                    e.amountIn(), e.amountOut(), e.memoAmount(), balance, e.linkType(), e.linkId(),
                    e.employeeId(), e.employeeName(), e.processedBy(), e.processedById(),
                    e.relatedReference(), e.relatedTitle(), e.relatedLinkType(), e.relatedLinkId()));
        }
        return new EmployeeLedgerResponse(currency, from, to, opening, totalIn, totalOut, totalMemo, balance, visible,
                totalAdvance, totalIn.subtract(totalAdvance));
    }

    static Entry entry(LocalDateTime date, String type, String direction, String reference, String title, String description,
                       BigDecimal amount, String linkType, UUID linkId, String employeeId, String processedBy) {
        return new Entry(date, type, direction, reference, title, description,
                IN.equals(direction) ? amount : null,
                OUT.equals(direction) ? amount : null,
                MEMO.equals(direction) ? amount : null,
                null, linkType, linkId, employeeId, null, processedBy, processedBy, null, null, null, null);
    }

    /** A copy of {@code e} that names the other record its money belongs with. */
    static Entry related(Entry e, String reference, String title, String linkType, UUID linkId) {
        return new Entry(e.date(), e.type(), e.direction(), e.reference(), e.title(), e.description(), e.amountIn(),
                e.amountOut(), e.memoAmount(), e.runningBalance(), e.linkType(), e.linkId(), e.employeeId(),
                e.employeeName(), e.processedBy(), e.processedById(), reference, title, linkType, linkId);
    }

    /**
     * A reimbursement of a report that was also settled from an advance is the excess over that advance: name the
     * advance (all of them, comma-separated, when several; the link opens the first). No advance: a direct expense.
     */
    static Entry withAdvance(Entry e, List<CashAdvance> advances) {
        if (advances == null || advances.isEmpty()) return e;
        String refs = String.join(", ", advances.stream().map(a -> nzs(a.getAdvanceNumber())).toList());
        // Titles only when every advance has one, so the list never mixes titles and numbers.
        List<String> titles = advances.stream().map(EmployeeLedgerServiceImpl::titleOf).toList();
        String title = titles.stream().allMatch(t -> t != null) ? String.join(", ", titles) : null;
        return related(e, refs, title, "ADVANCE", advances.get(0).getAdvanceId());
    }

    /**
     * How a line moves the employee's outstanding advance: an advance paid out raises it; bills settled from the advance,
     * cash returned and salary deductions bring it down. Reimbursements and late bills pay for bills the employee already
     * paid for, so nothing is owed on them and they leave the outstanding advance as it is.
     */
    static BigDecimal net(Entry e) {
        if (MEMO.equals(e.direction())) return nz(e.memoAmount()).negate();
        if (OUT.equals(e.direction())) return nz(e.amountOut()).negate();
        if (IN.equals(e.direction()) && ADVANCE_DISBURSED.equals(e.type())) return nz(e.amountIn());
        return BigDecimal.ZERO;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String nzs(String v) {
        return v == null ? "" : v;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** An advance's title, or its purpose when it has no title. */
    private static String titleOf(CashAdvance a) {
        String title = blankToNull(a.getTitle());
        return title != null ? title : blankToNull(a.getPurpose());
    }

    /** "Label · detail · detail", skipping blank details. */
    private static String join(String label, String... details) {
        StringBuilder sb = new StringBuilder(label);
        for (String d : details) {
            if (d != null && !d.isBlank()) sb.append(" · ").append(d.trim());
        }
        return sb.toString();
    }
}
