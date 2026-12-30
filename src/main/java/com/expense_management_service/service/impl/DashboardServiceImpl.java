package com.expense_management_service.service.impl;

import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.dto.response.CashAdvanceResponse;
import com.expense_management_service.dto.response.DashboardResponse;
import com.expense_management_service.dto.response.DashboardResponse.Budget;
import com.expense_management_service.dto.response.DashboardResponse.Item;
import com.expense_management_service.dto.response.DashboardResponse.Kpi;
import com.expense_management_service.dto.response.DashboardResponse.Slice;
import com.expense_management_service.dto.response.DashboardResponse.Stage;
import com.expense_management_service.dto.response.DashboardResponse.TrendPoint;
import com.expense_management_service.entity.ApprovalAssignment;
import com.expense_management_service.entity.CostCenterBudget;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.AssignmentStatus;
import com.expense_management_service.enums.FinanceVerificationStatus;
import com.expense_management_service.enums.InvoiceHandoffStatus;
import com.expense_management_service.enums.LevelInstanceStatus;
import com.expense_management_service.enums.LevelType;
import com.expense_management_service.enums.LineItemReviewStatus;
import com.expense_management_service.enums.PaymentRoutingStatus;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.CashAdvanceService;
import com.expense_management_service.service.DashboardService;
import com.expense_management_service.service.DelegationService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Aggregates for the role dashboards. Amounts are always summed from line items' base-currency
 * {@code baseAmount}; report totals are in each report's own currency and can't be added up.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardServiceImpl implements DashboardService {

    private static final int TREND_MONTHS = 6;
    private static final int ADMIN_TREND_MONTHS = 12;
    private static final int LIST_SIZE = 6;

    private static final Set<ReportStatus> NEEDS_EMPLOYEE_ACTION =
            EnumSet.of(ReportStatus.AWAITING_CORRECTION, ReportStatus.POLICY_REJECTED, ReportStatus.QUERY_RAISED);
    private static final Set<ReportStatus> NOT_SUBMITTED = EnumSet.of(ReportStatus.DRAFT, ReportStatus.CANCELLED);
    private static final Set<String> LATE_BILL_NOT_SUBMITTED = Set.of(
            com.expense_management_service.entity.SupplementaryExpenseClaim.DRAFT,
            com.expense_management_service.entity.SupplementaryExpenseClaim.CANCELLED);
    private static final Set<String> LATE_BILL_APPROVED = Set.of(
            com.expense_management_service.entity.SupplementaryExpenseClaim.APPROVED,
            com.expense_management_service.entity.SupplementaryExpenseClaim.PAYMENT_PENDING,
            com.expense_management_service.entity.SupplementaryExpenseClaim.SETTLED);

    @PersistenceContext
    private EntityManager em;

    private final CurrentUserService currentUserService;
    private final DelegationService delegationService;
    private final com.expense_management_service.service.TaxReportService taxReportService;
    private final CashAdvanceService cashAdvanceService;
    private final CashAdvanceRepository cashAdvanceRepository;
    private final CashAdvanceBalanceCalculator balanceCalculator;

    @Value("${exchange.rate.base-currency}")
    private String baseCurrencyCode;

    // ------------------------------------------------------------------ employee

    @Override
    public DashboardResponse employee() {
        String me = currentUserService.getEmployeeId();
        List<ExpenseReport> reports = em.createQuery(
                        "select r from ExpenseReport r where r.employeeId = :me", ExpenseReport.class)
                .setParameter("me", me).getResultList();
        Map<UUID, BigDecimal> amounts = baseAmountsByReport(reports.stream().map(ExpenseReport::getReportId).toList());

        Map<UUID, BigDecimal> payments = paymentAmounts(reports, amounts);
        BigDecimal awaitingReimbursement = sum(reports, payments, r -> r.getPaymentRoutingStatus() == PaymentRoutingStatus.APPROVED_FOR_PAYMENT);
        BigDecimal reimbursed = sum(reports, payments, r -> r.getPaymentRoutingStatus() == PaymentRoutingStatus.PAYMENT_COMPLETED);

        LocalDate trendStart = firstMonth(TREND_MONTHS).atDay(1);
        List<Object[]> lines = em.createQuery("""
                        select l.expenseDate, l.baseAmount, c.categoryName, l.employeePaymentMethod from ExpenseLineItem l left join l.category c
                        where l.report.employeeId = :me
                          and l.report.reportStatus not in :notSubmitted
                        """, Object[].class)
                .setParameter("me", me).setParameter("notSubmitted", NOT_SUBMITTED)
                .getResultList();
        // The spend charts show every line. The money ledgers show only what the employee paid: a company-card line was
        // paid by the company, so it is neither owed to the employee nor paid from their advance.
        BigDecimal claimed = lines.stream().filter(row -> !(row.length > 3 && isCompanyCard(row[3]))).map(row -> amount(row[1]))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<UUID, BigDecimal> companyCard = companyCardAmountsByReport(reports.stream().map(ExpenseReport::getReportId).toList());

        // One flow, one unit: every report sits in exactly one stage, and each stage is the report total in the base
        // currency. The stages therefore add up to everything claimed in the period.
        Map<String, BigDecimal> stageTotals = new java.util.LinkedHashMap<>();
        Map<String, Long> stageCounts = new java.util.LinkedHashMap<>();
        for (String key : List.of("draft", "action", "approvals", "finance", "payment", "settled", "paid")) {
            stageTotals.put(key, BigDecimal.ZERO);
            stageCounts.put(key, 0L);
        }
        for (ExpenseReport r : reports) {
            String stage = employeeStage(r);
            if (stage == null) continue;
            stageTotals.merge(stage, amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO), BigDecimal::add);
            stageCounts.merge(stage, 1L, Long::sum);
        }
        // Open balance from the authoritative calculator (records, not the cached column), one batch for all of them.
        List<com.expense_management_service.entity.CashAdvance> openAdvances = cashAdvanceRepository.findByEmployeeIdAndStatusIn(
                me, List.of("DISBURSED", "IN_PROGRESS", "SETTLEMENT_PENDING", "AWAITING_REIMBURSEMENT")).stream()
                // Legacy card requests stored as advances are card money (tracked in the card flow), not advance cash.
                .filter(a -> !CorporateCardServiceImpl.isCardAdvance(a))
                .toList();
        BigDecimal openAdvanceBalance = balanceCalculator.rawOutstandingFor(openAdvances).values().stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // ---- Cash advance flow for the employee: requested -> approved -> disbursed -> settled -> outstanding.
        // Only advances that are live (not draft, rejected or cancelled) count. Outstanding comes from the calculator.
        List<com.expense_management_service.entity.CashAdvance> allAdvances = cashAdvanceRepository.findByEmployeeId(me);
        List<com.expense_management_service.entity.CashAdvance> myAdvances = allAdvances.stream()
                .filter(a -> a.getStatus() != null && !List.of("DRAFT", "REJECTED", "CANCELLED").contains(a.getStatus().toUpperCase()))
                .filter(a -> !CorporateCardServiceImpl.isCardAdvance(a)) // a card request asks for no cash
                .toList();
        BigDecimal caRequested = BigDecimal.ZERO;
        BigDecimal caApproved = BigDecimal.ZERO;
        // Reduced by the approvers, on approved advances only: cash asked for less cash approved.
        BigDecimal caCut = BigDecimal.ZERO;
        // Asked for, not approved yet (with the manager, cost-center owner or Finance, or deferred back to the employee).
        // An approver can only approve the full amount or less, so Approved = Requested - Awaiting approval - Cut off.
        // Requested and Approved are new cash only: a balance carried in from an earlier advance is the same money moving
        // on, so counting it here as well would count it twice.
        BigDecimal caAwaitingApproval = BigDecimal.ZERO;
        BigDecimal caDisbursed = BigDecimal.ZERO;
        BigDecimal caSettled = BigDecimal.ZERO;
        List<com.expense_management_service.entity.CashAdvance> disbursedAdvances = new java.util.ArrayList<>();
        for (com.expense_management_service.entity.CashAdvance a : myAdvances) {
            boolean plusCarryForward = com.expense_management_service.enums.CashAdvanceRequestType.ADVANCE_PLUS_CARRY_FORWARD.name()
                    .equals(a.getRequestType());
            // What the employee typed. Older records have no requested amount; for an "advance + carry forward" request the
            // amount has already grown by the carried part, so fall back to the new cash asked for, not the grown amount.
            BigDecimal requested = a.getRequestedAmount() != null ? a.getRequestedAmount()
                    : plusCarryForward && a.getAdditionalAmountRequested() != null ? a.getAdditionalAmountRequested()
                    : nz(a.getAmount());
            caRequested = caRequested.add(requested);
            boolean approved = a.getApprovedAmount() != null || a.getDisbursedAt() != null || "APPROVED".equalsIgnoreCase(a.getStatus());
            if (approved) {
                // Cash approved: the approved amount includes any balance carried in, which is not newly approved money.
                // Every page reads Requested -> Cut off -> Approved -> Disbursed in cash, with Carried in shown apart.
                BigDecimal approvedTotal = a.getApprovedAmount() != null ? a.getApprovedAmount() : nz(a.getAmount());
                BigDecimal approvedCash = approvedTotal.subtract(CashAdvanceBalanceRules.carriedIn(a)).max(BigDecimal.ZERO);
                caApproved = caApproved.add(approvedCash);
                caCut = caCut.add(requested.subtract(approvedCash).max(BigDecimal.ZERO));
            } else {
                caAwaitingApproval = caAwaitingApproval.add(requested);
            }
            if (a.getDisbursedAt() != null) {
                disbursedAdvances.add(a);
                caDisbursed = caDisbursed.add(a.getDisbursedAmount() != null ? a.getDisbursedAmount() : nz(a.getAmount()));
            }
        }
        // Where the received money has gone, read from the advance records (never derived as received - outstanding):
        // received = used on expenses + returned + carried to a new advance + outstanding.
        // The balance rule starts from the advance amount; if the recorded paid-out amount differs, the ledger cannot
        // balance. That difference is reported as caRecordGap so the dashboard can say so, not hidden.
        Map<UUID, CashAdvanceBalanceCalculator.Parts> partsByAdvance = balanceCalculator.partsFor(disbursedAdvances);
        BigDecimal caOutstanding = BigDecimal.ZERO;
        BigDecimal caUsedOnBills = BigDecimal.ZERO;
        BigDecimal caReturned = BigDecimal.ZERO;
        BigDecimal caCarriedForward = BigDecimal.ZERO;
        // Balance carried in from an earlier advance: held by the employee but not cash paid out (disbursed = amount -
        // carried in). Counted once, here, and netted against what was carried out below.
        BigDecimal caCarriedIn = BigDecimal.ZERO;
        int recordMismatches = 0;
        for (com.expense_management_service.entity.CashAdvance a : disbursedAdvances) {
            CashAdvanceBalanceCalculator.Parts p = partsByAdvance.get(a.getAdvanceId());
            if (p == null) continue;
            caOutstanding = caOutstanding.add(nz(p.outstanding()));
            caUsedOnBills = caUsedOnBills.add(nz(p.usedOnExpenses()));
            caReturned = caReturned.add(nz(p.repaid()));
            caCarriedForward = caCarriedForward.add(nz(p.carriedOut()));
            BigDecimal disbursed = a.getDisbursedAmount() != null ? a.getDisbursedAmount() : nz(a.getAmount());
            BigDecimal carriedIn = CashAdvanceBalanceRules.carriedIn(a);
            caCarriedIn = caCarriedIn.add(carriedIn);
            // A carry-in is not a mismatch: cash paid out + carried in should equal the advance amount.
            if (disbursed.add(carriedIn).compareTo(nz(a.getAmount())) != 0) recordMismatches++;
        }
        // A carry between two of the employee's own paid-out advances is not money leaving them: it leaves one advance
        // ("carried out") and arrives in the other ("carried in"), where it is then spent, returned or still owed. Counting
        // both would show the same money twice, so across all advances only the net carry is shown: balance held for, or
        // moved into, an advance not paid out yet. Then Received = Used + Returned + Carried forward + Still to settle.
        caCarriedForward = caCarriedForward.subtract(caCarriedIn).max(BigDecimal.ZERO);
        caSettled = caUsedOnBills.add(caReturned).add(caCarriedForward);
        // received = used on bills + returned + carried forward (net) + outstanding.
        BigDecimal caRecordGap = caDisbursed.subtract(caSettled).subtract(caOutstanding);
        // Carry-forward only moves money between this employee's own advances, so what was carried in should equal what
        // was carried out and has arrived (carried out less what is still held for the next advance). A positive gap is
        // money carried in with no source on the records; a negative one is money that left an advance and went nowhere.
        BigDecimal caCarryUnmatched = BigDecimal.ZERO;
        for (com.expense_management_service.entity.CashAdvance a : allAdvances) {
            BigDecimal held = a.getCarryForwardReadyAmount() == null ? BigDecimal.ZERO : a.getCarryForwardReadyAmount().max(BigDecimal.ZERO);
            caCarryUnmatched = caCarryUnmatched.add(CashAdvanceBalanceRules.carriedIn(a))
                    .subtract(CashAdvanceBalanceRules.carriedOut(a).subtract(held));
        }

        // ---- Expense reimbursement, split into the two flows the system has:
        //   direct  = reports not linked to a cash advance: approved -> paid to the bank by AP
        //   advance = reports linked to a cash advance: approved -> paid from the advance, any extra paid to the bank
        // Per flow: approved = paid from advance + payable; payable = not yet with AP + waiting for AP + paid.
        // The er* totals are direct + advance, so the two flows always add up to the overall figures.
        final int DIRECT = 0, ADVANCE = 1;
        BigDecimal[] flClaimed = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] flApproved = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] flOffset = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] flToSendAp = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] flPendingAp = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] flPaid = {BigDecimal.ZERO, BigDecimal.ZERO};
        // The supplementary (late bill) part of each flow's figures above, shown on its own: claimed, approved, paid
        // to the bank, and approved but not paid yet (with AP or about to be sent).
        BigDecimal[] suClaimed = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] suApproved = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] suPaid = {BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal[] suPending = {BigDecimal.ZERO, BigDecimal.ZERO};
        long[] suCount = {0, 0};
        BigDecimal erCompanyCard = BigDecimal.ZERO;
        BigDecimal erNoPaymentDue = BigDecimal.ZERO;
        for (ExpenseReport r : reports) {
            // What the employee paid: the report total less its company-card lines. Reimbursable already leaves the card
            // lines out, so gross - reimbursable is then only the part paid from a cash advance, never the card.
            BigDecimal card = companyCard.getOrDefault(r.getReportId(), BigDecimal.ZERO);
            BigDecimal gross = amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO).subtract(card).max(BigDecimal.ZERO);
            boolean approved = r.getReportStatus() == ReportStatus.APPROVED || r.getReportStatus() == ReportStatus.REIMBURSED
                    || r.getReportStatus() == ReportStatus.CLOSED;
            BigDecimal notPayable = approved && r.getReimbursableAmount() != null
                    ? gross.subtract(r.getReimbursableAmount()).max(BigDecimal.ZERO) : BigDecimal.ZERO;
            // Only a report linked to a cash advance has money paid from one. Without an advance, an approved amount that
            // is not payable (a write-off under the threshold) is "no payment due", never "from advance".
            boolean linked = CorporateCardServiceImpl.hasCashAdvance(r);
            BigDecimal offset = linked ? notPayable : BigDecimal.ZERO;
            if (!linked) erNoPaymentDue = erNoPaymentDue.add(notPayable);
            int f = linked ? ADVANCE : DIRECT;
            if (r.getReportStatus() != null && !NOT_SUBMITTED.contains(r.getReportStatus())) {
                flClaimed[f] = flClaimed[f].add(gross);
            }
            if (approved) {
                flApproved[f] = flApproved[f].add(gross);
                flOffset[f] = flOffset[f].add(offset);
                erCompanyCard = erCompanyCard.add(card);
            }
            PaymentRoutingStatus routing = r.getPaymentRoutingStatus();
            if (routing == PaymentRoutingStatus.APPROVED_FOR_PAYMENT) {
                // waiting for AP: what is still owed; the part AP already paid is shown as paid
                flPendingAp[f] = flPendingAp[f].add(remainingPayable(owedOf(r, amounts), r.getPaidAmount()));
                flPaid[f] = flPaid[f].add(nz(r.getPaidAmount()));
            } else if (routing == PaymentRoutingStatus.PAYMENT_COMPLETED) {
                flPaid[f] = flPaid[f].add(payments.getOrDefault(r.getReportId(), BigDecimal.ZERO));
            } else if (approved) {
                // approved but not yet with AP
                flToSendAp[f] = flToSendAp[f].add(owedOf(r, amounts));
            }
        }
        // ---- Late bills (supplementary claims): a separate claim on an earlier trip, never part of its report's figures.
        // Each one is counted once, in the flow of its trip: what the employee paid (company-card bills left out), how
        // much was set against an advance, and the rest as one AP payment (requested, then paid).
        List<com.expense_management_service.entity.SupplementaryExpenseClaim> lateBills = em.createQuery("""
                        select distinct c from SupplementaryExpenseClaim c left join fetch c.items left join fetch c.original o
                        left join fetch o.cashAdvance where c.employeeId = :me
                        """, com.expense_management_service.entity.SupplementaryExpenseClaim.class)
                .setParameter("me", me).getResultList();
        Map<UUID, com.expense_management_service.entity.SupplementaryPayment> lateBillPayments = new java.util.HashMap<>();
        for (com.expense_management_service.entity.SupplementaryPayment p : em.createQuery(
                        "select p from SupplementaryPayment p where p.claim.employeeId = :me",
                        com.expense_management_service.entity.SupplementaryPayment.class)
                .setParameter("me", me).getResultList()) {
            lateBillPayments.put(p.getClaim().getClaimId(), p);
        }
        for (com.expense_management_service.entity.SupplementaryExpenseClaim c : lateBills) {
            String status = c.getStatus() == null ? "" : c.getStatus();
            if (LATE_BILL_NOT_SUBMITTED.contains(status)) continue;
            BigDecimal owed = c.amountOwedToEmployee();
            boolean onAdvance = c.getSettledAdvanceId() != null
                    || (c.getOriginal() != null && c.getOriginal().getCashAdvance() != null);
            int f = onAdvance ? ADVANCE : DIRECT;
            flClaimed[f] = flClaimed[f].add(owed);
            claimed = claimed.add(owed);
            suClaimed[f] = suClaimed[f].add(owed);
            suCount[f]++;
            if (!LATE_BILL_APPROVED.contains(status)) continue;
            BigDecimal offset = nz(c.getAdvanceOffsetAmount()).min(owed);
            flApproved[f] = flApproved[f].add(owed);
            suApproved[f] = suApproved[f].add(owed);
            flOffset[f] = flOffset[f].add(offset);
            erCompanyCard = erCompanyCard.add(c.companyCardAmount());
            com.expense_management_service.entity.SupplementaryPayment p = lateBillPayments.get(c.getClaimId());
            if (p != null && com.expense_management_service.entity.SupplementaryPayment.PAID.equals(p.getStatus())) {
                flPaid[f] = flPaid[f].add(nz(p.getAmount()));
                suPaid[f] = suPaid[f].add(nz(p.getAmount()));
            } else if (p != null) {
                flPendingAp[f] = flPendingAp[f].add(nz(p.getAmount()));
                suPending[f] = suPending[f].add(nz(p.getAmount()));
            } else {
                // Approved, payment not requested yet (only for a moment, inside Finance's approval).
                BigDecimal toSend = owed.subtract(offset).max(BigDecimal.ZERO);
                flToSendAp[f] = flToSendAp[f].add(toSend);
                suPending[f] = suPending[f].add(toSend);
            }
        }

        BigDecimal erApproved = flApproved[DIRECT].add(flApproved[ADVANCE]);
        BigDecimal erAdvanceOffset = flOffset[DIRECT].add(flOffset[ADVANCE]);
        BigDecimal erToSendAp = flToSendAp[DIRECT].add(flToSendAp[ADVANCE]);
        BigDecimal erPendingAp = flPendingAp[DIRECT].add(flPendingAp[ADVANCE]);
        BigDecimal erPaid = flPaid[DIRECT].add(flPaid[ADVANCE]);
        BigDecimal erPayable = erToSendAp.add(erPendingAp).add(erPaid);
        BigDecimal erNotApproved = claimed.subtract(erApproved).max(BigDecimal.ZERO);

        List<Kpi> kpis = new java.util.ArrayList<>();
        // Claimed is every submitted line, so it matches the category donut (closed and paid reports included).
        BigDecimal totalClaimed = claimed;
        kpis.add(new Kpi("claimed", "Total claimed", totalClaimed, "money", reports.size() + " report(s), all stages", "indigo"));
        kpis.add(new Kpi("draft", "Draft", stageTotals.get("draft"), "money", stageCounts.get("draft") + " report(s), not yet submitted", "gray"));
        kpis.add(new Kpi("action", "Needs your action", stageTotals.get("action"), "money", stageCounts.get("action") + " report(s) sent back", stageCounts.get("action") > 0 ? "amber" : "gray"));
        kpis.add(new Kpi("approvals", "With approvers", stageTotals.get("approvals"), "money", stageCounts.get("approvals") + " report(s)", "blue"));
        kpis.add(new Kpi("finance", "With Finance", stageTotals.get("finance"), "money", stageCounts.get("finance") + " report(s)", "blue"));
        kpis.add(new Kpi("payment", "Awaiting payment", stageTotals.get("payment"), "money", stageCounts.get("payment") + " report(s) with AP", "indigo"));
        kpis.add(new Kpi("settled", "Settled, nothing due", stageTotals.get("settled"), "money", stageCounts.get("settled") + " report(s) covered by advance", "gray"));
        kpis.add(new Kpi("paid", "Paid to you", stageTotals.get("paid"), "money", stageCounts.get("paid") + " report(s) paid", "emerald"));
        kpis.add(new Kpi("advanceBalance", "Open cash advance balance", openAdvanceBalance, "money", "Still owed against your advances", openAdvanceBalance.signum() > 0 ? "amber" : "gray"));
        // Flow figures for the employee dashboard: each step reads the one before it (see the dashboard's flow rows).
        kpis.add(new Kpi("caRequested", "Requested", caRequested, "money", myAdvances.size() + " advance(s)", "indigo"));
        kpis.add(new Kpi("caApproved", "Approved", caApproved, "money", "Amount your manager and Finance approved", "blue"));
        kpis.add(new Kpi("caAwaitingApproval", "Awaiting approval", caAwaitingApproval, "money", "Still with your manager or Finance", caAwaitingApproval.signum() > 0 ? "amber" : "gray"));
        kpis.add(new Kpi("caCut", "Cut off", caCut, "money", "Reduced by the approvers", caCut.signum() > 0 ? "rose" : "gray"));
        kpis.add(new Kpi("caDisbursed", "Received", caDisbursed, "money", disbursedAdvances.size() + " advance(s) paid to you", "blue"));
        kpis.add(new Kpi("caCarriedIn", "Carried in", caCarriedIn, "money", "Balance moved in from your earlier advances", "gray"));
        kpis.add(new Kpi("caSettled", "Settled", caSettled, "money", "Used on bills + returned + carried forward", "emerald"));
        kpis.add(new Kpi("caUsedOnBills", "Used on bills", caUsedOnBills, "money", "Approved expenses paid from your advance", "emerald"));
        kpis.add(new Kpi("caReturned", "Returned by you", caReturned, "money", "Cash you paid back", "emerald"));
        kpis.add(new Kpi("caCarriedForward", "Carried to a new advance", caCarriedForward, "money", "Balance held for, or moved to, an advance not paid out yet", "gray"));
        kpis.add(new Kpi("caOutstanding", "Still to settle", caOutstanding, "money", "Submit bills or return this amount", caOutstanding.signum() > 0 ? "amber" : "gray"));
        kpis.add(new Kpi("caCarryUnmatched", "Carry-forward mismatch", caCarryUnmatched, "money",
                "Carried in less carried out across your advances; should be zero", caCarryUnmatched.signum() != 0 ? "amber" : "gray"));
        kpis.add(new Kpi("caRecordGap", "Record mismatch", caRecordGap, "money",
                recordMismatches + " advance(s) where the paid-out amount differs from the advance amount",
                caRecordGap.signum() != 0 ? "amber" : "gray"));
        kpis.add(new Kpi("erClaimed", "Claimed", claimed, "money", "All reports you have submitted", "indigo"));
        kpis.add(new Kpi("erNotApproved", "Not approved yet", erNotApproved, "money", "Pending, returned or rejected", "gray"));
        kpis.add(new Kpi("erApproved", "Approved", erApproved, "money", "Approved for reimbursement", "blue"));
        kpis.add(new Kpi("erAdvanceOffset", "Paid from advance", erAdvanceOffset, "money", "Approved expenses paid from your cash advance, not to your bank", "gray"));
        kpis.add(new Kpi("erPayable", "Payable to you", erPayable, "money", "Approved less paid from advance", "blue"));
        kpis.add(new Kpi("erNoPaymentDue", "No payment due", erNoPaymentDue, "money",
                "Approved, nothing to pay and no advance used (amounts under the write-off threshold)", "gray"));
        kpis.add(new Kpi("erCompanyCard", "Paid by company card", erCompanyCard, "money",
                "Approved lines the company paid directly; not owed to you and not taken from your advance", "gray"));
        kpis.add(new Kpi("erToSendAp", "Not yet with AP", erToSendAp, "money", "Approved, waiting to be sent to AP", "gray"));
        kpis.add(new Kpi("erPendingAp", "Waiting for AP", erPendingAp, "money", "Sent to AP, not paid yet", erPendingAp.signum() > 0 ? "amber" : "gray"));
        kpis.add(new Kpi("erPaid", "Paid to you", erPaid, "money", "Reimbursement already paid", "emerald"));
        // The same figures per flow: dr* = direct expenses, av* = expenses against a cash advance.
        for (int f : new int[]{DIRECT, ADVANCE}) {
            String px = f == DIRECT ? "dr" : "av";
            String who = f == DIRECT ? "Direct expenses" : "Expenses against your advance";
            BigDecimal payable = flToSendAp[f].add(flPendingAp[f]).add(flPaid[f]);
            kpis.add(new Kpi(px + "Claimed", "Claimed", flClaimed[f], "money", who + ", submitted", "indigo"));
            kpis.add(new Kpi(px + "NotApproved", "Not approved yet", flClaimed[f].subtract(flApproved[f]).max(BigDecimal.ZERO), "money", "Pending, returned or rejected", "gray"));
            kpis.add(new Kpi(px + "Approved", "Approved", flApproved[f], "money", who + ", approved", "blue"));
            kpis.add(new Kpi(px + "AdvanceOffset", "Paid from advance", flOffset[f], "money", "Paid from your cash advance", "gray"));
            kpis.add(new Kpi(px + "Payable", "Payable to your bank", payable, "money", "Approved less paid from advance", "blue"));
            kpis.add(new Kpi(px + "ToSendAp", "Not yet with AP", flToSendAp[f], "money", "Approved, waiting to be sent to AP", "gray"));
            kpis.add(new Kpi(px + "PendingAp", "Waiting for AP", flPendingAp[f], "money", "Sent to AP, not paid yet", flPendingAp[f].signum() > 0 ? "amber" : "gray"));
            kpis.add(new Kpi(px + "Paid", "Paid to your bank", flPaid[f], "money", "Already paid", "emerald"));
            // Supplementary claims: already counted in the figures above; these say how much of each is late bills.
            kpis.add(new Kpi(px + "SuppClaimed", "Supplementary claimed", suClaimed[f], "money",
                    suCount[f] + " supplementary claim(s), included in Claimed", "indigo"));
            kpis.add(new Kpi(px + "SuppApproved", "Supplementary approved", suApproved[f], "money",
                    "Included in Approved", "blue"));
            kpis.add(new Kpi(px + "SuppPaid", "Supplementary paid", suPaid[f], "money", "Included in Paid to your bank", "emerald"));
            kpis.add(new Kpi(px + "SuppPending", "Supplementary not paid yet", suPending[f], "money",
                    "Approved, waiting for AP; included in the pending figures", suPending[f].signum() > 0 ? "amber" : "gray"));
        }
        kpis.add(new Kpi("erSuppApproved", "Supplementary approved", suApproved[DIRECT].add(suApproved[ADVANCE]), "money",
                suCount[DIRECT] + suCount[ADVANCE] + " supplementary claim(s); included in Approved", "blue"));

        // Every report the employee can still follow is in exactly one step, so the steps add up to their reports.
        // "Settled" ends a report that was fully covered by an advance (nothing to pay). "action" (sent back to the
        // employee) is not a step on the line; the journey shows it as a callout.
        Map<String, Long> journey = new java.util.LinkedHashMap<>();
        for (String key : List.of("draft", "approval", "finance", "ap", "paid", "settled", "noPayment", "action")) {
            journey.put(key, 0L);
        }
        for (ExpenseReport r : reports) {
            String step = journeyStep(r, amounts);
            if (step != null) journey.merge(step, 1L, Long::sum);
        }
        List<Stage> pipeline = List.of(
                new Stage("draft", "Draft", journey.get("draft")),
                new Stage("approval", "Manager approval", journey.get("approval")),
                new Stage("finance", "Finance check", journey.get("finance")),
                new Stage("ap", "With AP", journey.get("ap")),
                new Stage("paid", "Paid", journey.get("paid")),
                new Stage("settled", "Settled", journey.get("settled")),
                new Stage("noPayment", "No payment due", journey.get("noPayment")),
                new Stage("action", "Sent back to you", journey.get("action")));

        List<Item> attention = reports.stream()
                .filter(r -> NEEDS_EMPLOYEE_ACTION.contains(r.getReportStatus()) || r.getReportStatus() == ReportStatus.DRAFT)
                .sorted(Comparator.comparing((ExpenseReport r) -> NEEDS_EMPLOYEE_ACTION.contains(r.getReportStatus()) ? 0 : 1)
                        .thenComparing(ExpenseReport::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(LIST_SIZE)
                .map(r -> item(r, amounts, r.getUpdatedAt(),
                        r.getReportStatus() == ReportStatus.DRAFT ? "Not submitted yet" : "Fix and resubmit"))
                .toList();

        List<Item> activity = reports.stream()
                .sorted(Comparator.comparing(ExpenseReport::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(LIST_SIZE)
                .map(r -> item(r, amounts, r.getUpdatedAt(), null))
                .toList();

        return new DashboardResponse("employee", baseCurrencyCode, kpis,
                "Your monthly spend", monthlyAmounts(lines, TREND_MONTHS),
                pipeline,
                "Reimbursement by category", categoryRanking(lines, 8),
                "Your reports by status", statusSlices(reports, amounts),
                List.of(), List.of(), attention, activity);
    }

    // ------------------------------------------------------------------ manager

    @Override
    public DashboardResponse manager() {
        String me = currentUserService.getEmployeeId();
        LocalDateTime now = LocalDateTime.now();

        // Same scope as the approvals page's my-queue: the caller's own assignments plus any
        // delegated to them by another approver.
        Set<String> actingFor = delegationService.resolveApproverIdsActingFor(me);
        List<ApprovalAssignment> pending = em.createQuery("""
                        select a from ApprovalAssignment a join fetch a.levelInstance li join fetch li.report r
                        where a.approverId in :ids and a.status = :active
                        """, ApprovalAssignment.class)
                .setParameter("ids", actingFor).setParameter("active", AssignmentStatus.ACTIVE).getResultList();
        List<ExpenseReport> pendingReports = pending.stream().map(a -> a.getLevelInstance().getReport()).distinct().toList();
        Map<UUID, BigDecimal> amounts = baseAmountsByReport(pendingReports.stream().map(ExpenseReport::getReportId).toList());
        BigDecimal pendingValue = pendingReports.stream().map(r -> amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long overdue = pending.stream().filter(a -> a.getDueDate() != null && a.getDueDate().isBefore(now)).count();

        // Cash advances awaiting this approver - the same list the Cash Advances approvals tab shows
        Page<CashAdvanceResponse> caPending = cashAdvanceService.getMyApprovals(me, null, PageRequest.of(0, 1000));
        long caPendingCount = caPending.getTotalElements();
        BigDecimal caPendingValue = caPending.getContent().stream()
                .map(c -> c.baseAmount() != null ? c.baseAmount() : c.amount() != null ? c.amount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        LocalDateTime trendStart = firstMonth(TREND_MONTHS).atDay(1).atStartOfDay();
        // ApprovalLineItemReview.actedBy is only set when a delegate acted; null means the level's
        // assigned approver acted. So a decision is the caller's if they acted as a delegate, or
        // if nobody else did and the caller held the (now completed) assignment on that level.
        List<Object[]> decisions = em.createQuery("""
                        select rv.status, rv.actionedAt from ApprovalLineItemReview rv
                        where rv.actionedAt >= :start and rv.status <> :pendingStatus
                          and (rv.actedBy = :me
                               or (rv.actedBy is null and exists (
                                   select 1 from ApprovalAssignment a
                                   where a.levelInstance = rv.levelInstance and a.approverId = :me
                                     and a.status = :completed)))
                        """, Object[].class)
                .setParameter("completed", AssignmentStatus.COMPLETED)
                .setParameter("me", me).setParameter("start", trendStart)
                .setParameter("pendingStatus", LineItemReviewStatus.PENDING).getResultList();

        LocalDateTime last30 = now.minusDays(30);
        long approved30 = decisions.stream().filter(d -> d[0] == LineItemReviewStatus.APPROVED && ((LocalDateTime) d[1]).isAfter(last30)).count();
        long sentBack30 = decisions.stream().filter(d -> d[0] == LineItemReviewStatus.NEEDS_CORRECTION && ((LocalDateTime) d[1]).isAfter(last30)).count();
        long rejected30 = em.createQuery(
                        "select count(r) from ExpenseReport r where r.rejectedBy = :me and r.rejectedAt >= :since", Long.class)
                .setParameter("me", me).setParameter("since", last30).getSingleResult();

        // Cash advance decisions this approver made in the last 30 days, from the audit trail
        List<String> caDecisions = em.createQuery("""
                        select a.action from AuditLog a
                        where a.entityName = :entity and a.performedBy = :me and a.performedAt >= :since
                          and a.action in :actions
                        """, String.class)
                .setParameter("entity", "CashAdvance").setParameter("me", me).setParameter("since", last30)
                .setParameter("actions", List.of("CASH_ADVANCE_APPROVED", "CASH_ADVANCE_REJECTED"))
                .getResultList();
        long caApproved30 = caDecisions.stream().filter("CASH_ADVANCE_APPROVED"::equals).count();
        long caRejected30 = caDecisions.stream().filter("CASH_ADVANCE_REJECTED"::equals).count();

        List<Kpi> kpis = List.of(
                new Kpi("pending", "Waiting for you", BigDecimal.valueOf(pendingReports.size() + caPendingCount), "count",
                        "Expense reports and cash advances to review", "indigo"),
                new Kpi("pendingValue", "Value waiting", pendingValue.add(caPendingValue), "money",
                        "Across those expense reports and cash advances", "blue"),
                new Kpi("overdue", "Overdue", BigDecimal.valueOf(overdue), "count", "Past their due date", overdue > 0 ? "rose" : "gray"),
                new Kpi("approved30", "Approved (30 days)", BigDecimal.valueOf(approved30 + caApproved30), "count",
                        "Line items and cash advances", "emerald"),
                new Kpi("sentBack30", "Sent back (30 days)", BigDecimal.valueOf(sentBack30), "count", "Needs correction", "amber"));

        // Trend: approved line items (count) with sent-back as the secondary series.
        Map<YearMonth, long[]> byMonth = emptyMonths(TREND_MONTHS, () -> new long[2]);
        decisions.forEach(d -> {
            long[] slot = byMonth.get(YearMonth.from((LocalDateTime) d[1]));
            if (slot != null) slot[d[0] == LineItemReviewStatus.APPROVED ? 0 : 1]++;
        });
        List<TrendPoint> trend = byMonth.entrySet().stream()
                .map(e -> new TrendPoint(e.getKey().toString(), monthLabel(e.getKey()), BigDecimal.valueOf(e.getValue()[0]), e.getValue()[0], e.getValue()[1]))
                .toList();

        List<Slice> decisionMix = List.of(
                new Slice("approved", "Approved", approved30 + caApproved30, null),
                new Slice("sentBack", "Sent back", sentBack30, null),
                new Slice("rejected", "Rejected", rejected30 + caRejected30, null));

        List<Slice> aging = agingBuckets(pending.stream().map(ApprovalAssignment::getAssignedAt).toList(), now);

        List<Item> attention = pending.stream()
                .sorted(Comparator.comparing(ApprovalAssignment::getAssignedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(LIST_SIZE)
                .map(a -> {
                    ExpenseReport r = a.getLevelInstance().getReport();
                    String note = a.getDueDate() != null && a.getDueDate().isBefore(now) ? "Overdue" : "Waiting " + daysSince(a.getAssignedAt(), now) + "d";
                    return item(r, amounts, a.getAssignedAt(), note);
                })
                .toList();

        return new DashboardResponse("manager", baseCurrencyCode, kpis,
                "Your decisions per month", trend,
                List.of(),
                "Decisions (last 30 days)", decisionMix,
                null, List.of(),
                aging, List.of(), attention, List.of());
    }

    // ------------------------------------------------------------------ finance

    @Override
    public DashboardResponse finance() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime monthStart = YearMonth.now().atDay(1).atStartOfDay();

        List<Object[]> queue = em.createQuery("""
                        select li.report, li.createdAt from ApprovalLevelInstance li
                        where li.status = :active and li.levelType = :finance
                          and li.report.reportStatus = :pendingFinance
                        """, Object[].class)
                .setParameter("active", LevelInstanceStatus.ACTIVE).setParameter("finance", LevelType.FINANCE_VERIFICATION)
                .setParameter("pendingFinance", ReportStatus.PENDING_FINANCE_VERIFICATION).getResultList();
        List<ExpenseReport> queueReports = queue.stream().map(row -> (ExpenseReport) row[0]).distinct().toList();
        Map<UUID, BigDecimal> amounts = baseAmountsByReport(queueReports.stream().map(ExpenseReport::getReportId).toList());
        BigDecimal queueValue = queueReports.stream().map(r -> amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        LocalDateTime trendStart = firstMonth(TREND_MONTHS).atDay(1).atStartOfDay();
        List<Object[]> reviews = em.createQuery("""
                        select rv.status, rv.actionedAt, l.baseAmount, rv.levelInstance.report.reportId from FinanceVerificationReview rv
                        join rv.lineItem l
                        where rv.actionedAt >= :start and rv.status <> :pendingStatus
                        """, Object[].class)
                .setParameter("start", trendStart).setParameter("pendingStatus", FinanceVerificationStatus.PENDING).getResultList();

        long verifiedThisMonth = reviews.stream()
                .filter(r -> r[0] == FinanceVerificationStatus.VERIFIED && !((LocalDateTime) r[1]).isBefore(monthStart))
                .map(r -> r[3]).distinct().count();
        long openQueries = em.createQuery("""
                        select count(distinct rv.levelInstance.report) from FinanceVerificationReview rv
                        where rv.status = :queried and rv.levelInstance.report.reportStatus = :awaiting
                        """, Long.class)
                .setParameter("queried", FinanceVerificationStatus.QUERIED)
                .setParameter("awaiting", ReportStatus.AWAITING_CORRECTION).getSingleResult();
        long exceptions = em.createQuery(
                        "select count(v) from PolicyViolation v where v.lineItem.report.reportStatus = :pendingFinance", Long.class)
                .setParameter("pendingFinance", ReportStatus.PENDING_FINANCE_VERIFICATION).getSingleResult();
        long withAp = countByRouting(PaymentRoutingStatus.APPROVED_FOR_PAYMENT);
        long invoicePending = em.createQuery(
                        "select count(r) from ExpenseReport r where r.invoiceHandoffStatus = :pending", Long.class)
                .setParameter("pending", InvoiceHandoffStatus.PENDING).getSingleResult();

        List<Kpi> kpis = List.of(
                new Kpi("toVerify", "To verify", BigDecimal.valueOf(queueReports.size()), "count", "Reports in the queue", "amber"),
                new Kpi("queueValue", "Queue value", queueValue, "money", "Awaiting verification", "indigo"),
                new Kpi("queries", "Open queries", BigDecimal.valueOf(openQueries), "count", "Back with employees", openQueries > 0 ? "rose" : "gray"),
                new Kpi("verified", "Verified this month", BigDecimal.valueOf(verifiedThisMonth), "count", "Reports", "emerald"),
                new Kpi("exceptions", "Policy exceptions", BigDecimal.valueOf(exceptions), "count", "On reports in the queue", exceptions > 0 ? "amber" : "gray"));

        // Trend: verified amount per month, with verified / queried line counts.
        Map<YearMonth, Object[]> byMonth = emptyMonths(TREND_MONTHS, () -> new Object[]{BigDecimal.ZERO, 0L, 0L});
        reviews.forEach(r -> {
            Object[] slot = byMonth.get(YearMonth.from((LocalDateTime) r[1]));
            if (slot == null) return;
            if (r[0] == FinanceVerificationStatus.VERIFIED) {
                slot[0] = ((BigDecimal) slot[0]).add(amount(r[2]));
                slot[1] = (long) slot[1] + 1;
            } else {
                slot[2] = (long) slot[2] + 1;
            }
        });
        List<TrendPoint> trend = byMonth.entrySet().stream()
                .map(e -> new TrendPoint(e.getKey().toString(), monthLabel(e.getKey()), (BigDecimal) e.getValue()[0], (long) e.getValue()[1], (long) e.getValue()[2]))
                .toList();

        List<Stage> pipeline = List.of(
                new Stage("toVerify", "To verify", queueReports.size()),
                new Stage("queried", "Queried", openQueries),
                new Stage("withAp", "With AP", withAp),
                new Stage("paid", "Paid", countByRouting(PaymentRoutingStatus.PAYMENT_COMPLETED)),
                new Stage("invoice", "Invoice pending", invoicePending));

        List<Object[]> queueByCategory = em.createQuery("""
                        select c.categoryName, count(l), sum(l.baseAmount) from ExpenseLineItem l left join l.category c
                        where l.report.reportStatus = :pendingFinance group by c.categoryName
                        """, Object[].class)
                .setParameter("pendingFinance", ReportStatus.PENDING_FINANCE_VERIFICATION).getResultList();

        List<Item> attention = queue.stream()
                .sorted(Comparator.comparing(row -> (LocalDateTime) row[1], Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(LIST_SIZE)
                .map(row -> item((ExpenseReport) row[0], amounts, (LocalDateTime) row[1], "Waiting " + daysSince((LocalDateTime) row[1], now) + "d"))
                .toList();

        List<Item> activity = latestFinanceActions();

        return new DashboardResponse("finance", baseCurrencyCode, kpis,
                "Verified per month", trend,
                pipeline,
                null, List.of(),
                "Queue by category", rankGrouped(queueByCategory, 5),
                agingBuckets(queue.stream().map(row -> (LocalDateTime) row[1]).toList(), now),
                List.of(), attention, activity, taxReportService.summary(TREND_MONTHS));
    }

    private List<Item> latestFinanceActions() {
        List<Object[]> rows = em.createQuery("""
                        select rv.levelInstance.report, rv.status, rv.actionedAt, rv.actedBy from FinanceVerificationReview rv
                        where rv.actionedAt is not null and rv.status <> :pendingStatus order by rv.actionedAt desc
                        """, Object[].class)
                .setParameter("pendingStatus", FinanceVerificationStatus.PENDING)
                .setMaxResults(40).getResultList();
        // One row per report (its latest action), newest first.
        Map<UUID, Object[]> latest = new LinkedHashMap<>();
        rows.forEach(row -> latest.putIfAbsent(((ExpenseReport) row[0]).getReportId(), row));
        List<Object[]> top = latest.values().stream().limit(LIST_SIZE).toList();
        Map<UUID, BigDecimal> amounts = baseAmountsByReport(top.stream().map(row -> ((ExpenseReport) row[0]).getReportId()).toList());
        return top.stream().map(row -> {
            ExpenseReport r = (ExpenseReport) row[0];
            String action = row[1] == FinanceVerificationStatus.VERIFIED ? "Verified" : "Queried";
            return new Item(r.getReportId(), r.getReportNumber(), r.getTitle(), r.getEmployeeId(), action,
                    amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO), (LocalDateTime) row[2], (String) row[3]);
        }).toList();
    }

    // ------------------------------------------------------------------ AP

    @Override
    public DashboardResponse ap() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime monthStart = YearMonth.now().atDay(1).atStartOfDay();

        List<ExpenseReport> toPay = em.createQuery("""
                        select r from ExpenseReport r left join fetch r.costCenter
                        where r.reportStatus = :approved and r.paymentRoutingStatus = :forPayment
                        """, ExpenseReport.class)
                .setParameter("approved", ReportStatus.APPROVED)
                .setParameter("forPayment", PaymentRoutingStatus.APPROVED_FOR_PAYMENT).getResultList();

        LocalDateTime trendStart = firstMonth(TREND_MONTHS).atDay(1).atStartOfDay();
        List<ExpenseReport> paid = em.createQuery("""
                        select r from ExpenseReport r
                        where r.paymentRoutingStatus = :completed and r.paymentCompletedAt >= :start
                        """, ExpenseReport.class)
                .setParameter("completed", PaymentRoutingStatus.PAYMENT_COMPLETED).setParameter("start", trendStart).getResultList();

        List<UUID> ids = new ArrayList<>();
        toPay.forEach(r -> ids.add(r.getReportId()));
        paid.forEach(r -> ids.add(r.getReportId()));
        List<ExpenseReport> all = new ArrayList<>(toPay);
        all.addAll(paid);
        Map<UUID, BigDecimal> gross = baseAmountsByReport(ids);
        Map<UUID, BigDecimal> amounts = paymentAmounts(all, gross);
        // Amount to pay: only what is still unpaid on each report (owed less confirmed batch allocations).
        Map<UUID, BigDecimal> payable = new java.util.HashMap<>();
        toPay.forEach(r -> payable.put(r.getReportId(), remainingPayable(owedOf(r, gross), r.getPaidAmount())));

        BigDecimal toPayValue = sum(toPay, payable, r -> true);
        List<ExpenseReport> paidThisMonth = paid.stream().filter(r -> !r.getPaymentCompletedAt().isBefore(monthStart)).toList();
        BigDecimal paidThisMonthValue = sum(paidThisMonth, amounts, r -> true);
        List<ExpenseReport> paid90 = paid.stream()
                .filter(r -> r.getApprovedAt() != null && r.getPaymentCompletedAt().isAfter(now.minusDays(90))).toList();
        BigDecimal avgDaysToPay = paid90.isEmpty() ? BigDecimal.ZERO : BigDecimal.valueOf(
                paid90.stream().mapToLong(r -> Duration.between(r.getApprovedAt(), r.getPaymentCompletedAt()).toHours()).average().orElse(0) / 24.0)
                .setScale(1, RoundingMode.HALF_UP);
        long failed = countByRouting(PaymentRoutingStatus.HANDOFF_FAILED);

        List<Kpi> kpis = List.of(
                new Kpi("toPay", "To pay", BigDecimal.valueOf(toPay.size()), "count", "Reports waiting", "indigo"),
                new Kpi("toPayValue", "Amount to pay", toPayValue, "money", "Owed to employees", "blue"),
                new Kpi("paidMonth", "Paid this month", paidThisMonthValue, "money", paidThisMonth.size() + " report(s)", "emerald"),
                new Kpi("avgDays", "Avg time to pay", avgDaysToPay, "days", "Approval to payment, 90 days", "gray"),
                new Kpi("failed", "Handoff failed", BigDecimal.valueOf(failed), "count", "Needs follow-up", failed > 0 ? "rose" : "gray"));

        Map<YearMonth, Object[]> byMonth = emptyMonths(TREND_MONTHS, () -> new Object[]{BigDecimal.ZERO, 0L});
        paid.forEach(r -> {
            Object[] slot = byMonth.get(YearMonth.from(r.getPaymentCompletedAt()));
            if (slot == null) return;
            slot[0] = ((BigDecimal) slot[0]).add(amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO));
            slot[1] = (long) slot[1] + 1;
        });
        List<TrendPoint> trend = byMonth.entrySet().stream()
                .map(e -> new TrendPoint(e.getKey().toString(), monthLabel(e.getKey()), (BigDecimal) e.getValue()[0], (long) e.getValue()[1], 0))
                .toList();

        Map<String, Slice> byCostCenter = new HashMap<>();
        toPay.forEach(r -> {
            String name = r.getCostCenter() != null ? r.getCostCenter().getCostCenterName() : "No cost center";
            Slice s = byCostCenter.getOrDefault(name, new Slice(name, name, 0, BigDecimal.ZERO));
            byCostCenter.put(name, new Slice(name, name, s.count() + 1, s.amount().add(payable.getOrDefault(r.getReportId(), BigDecimal.ZERO))));
        });

        List<Item> attention = toPay.stream()
                .sorted(Comparator.comparing(ExpenseReport::getApprovedAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(LIST_SIZE)
                .map(r -> item(r, payable, r.getApprovedAt(), "Approved " + daysSince(r.getApprovedAt(), now) + "d ago"))
                .toList();
        List<Item> activity = paid.stream()
                .sorted(Comparator.comparing(ExpenseReport::getPaymentCompletedAt).reversed())
                .limit(LIST_SIZE)
                .map(r -> item(r, amounts, r.getPaymentCompletedAt(), "Paid"))
                .toList();

        return new DashboardResponse("ap", baseCurrencyCode, kpis,
                "Paid per month", trend,
                List.of(),
                null, List.of(),
                "To pay by cost center", topSlices(byCostCenter.values(), 5),
                agingBuckets(toPay.stream().map(ExpenseReport::getApprovedAt).toList(), now),
                List.of(), attention, activity);
    }

    // ------------------------------------------------------------------ admin

    @Override
    public DashboardResponse admin() {
        LocalDateTime now = LocalDateTime.now();
        YearMonth thisMonth = YearMonth.now();
        LocalDate trendStart = firstMonth(ADMIN_TREND_MONTHS).atDay(1);

        List<Object[]> lines = em.createQuery("""
                        select l.expenseDate, l.baseAmount, c.categoryName from ExpenseLineItem l left join l.category c
                        where l.expenseDate >= :start and l.report.reportStatus not in :notSubmitted
                        """, Object[].class)
                .setParameter("start", trendStart).setParameter("notSubmitted", NOT_SUBMITTED).getResultList();
        BigDecimal spendThisMonth = lines.stream()
                .filter(row -> YearMonth.from((LocalDate) row[0]).equals(thisMonth))
                .map(row -> amount(row[1])).reduce(BigDecimal.ZERO, BigDecimal::add);

        LocalDateTime monthStart = thisMonth.atDay(1).atStartOfDay();
        long submittedThisMonth = em.createQuery(
                        "select count(r) from ExpenseReport r where r.submittedAt >= :since", Long.class)
                .setParameter("since", monthStart).getSingleResult();
        long claimants = em.createQuery(
                        "select count(distinct r.employeeId) from ExpenseReport r where r.submittedAt >= :since", Long.class)
                .setParameter("since", monthStart).getSingleResult();
        List<Object[]> cycles = em.createQuery(
                        "select r.submittedAt, r.approvedAt from ExpenseReport r where r.approvedAt >= :since and r.submittedAt is not null", Object[].class)
                .setParameter("since", now.minusDays(90)).getResultList();
        BigDecimal avgApprovalDays = cycles.isEmpty() ? BigDecimal.ZERO : BigDecimal.valueOf(
                cycles.stream().mapToLong(c -> Duration.between((LocalDateTime) c[0], (LocalDateTime) c[1]).toHours()).average().orElse(0) / 24.0)
                .setScale(1, RoundingMode.HALF_UP);
        long openViolations = em.createQuery("""
                        select count(v) from PolicyViolation v
                        where v.justification is null and v.lineItem.report.reportStatus not in :closed
                        """, Long.class)
                .setParameter("closed", EnumSet.of(ReportStatus.CANCELLED, ReportStatus.REJECTED, ReportStatus.APPROVED,
                        ReportStatus.CLOSED, ReportStatus.REIMBURSED)).getSingleResult();

        List<Kpi> kpis = List.of(
                new Kpi("spendMonth", "Spend this month", spendThisMonth, "money", "Submitted expenses", "indigo"),
                new Kpi("submitted", "Reports submitted", BigDecimal.valueOf(submittedThisMonth), "count", "This month", "blue"),
                new Kpi("claimants", "Active claimants", BigDecimal.valueOf(claimants), "count", "Employees this month", "gray"),
                new Kpi("cycle", "Avg approval time", avgApprovalDays, "days", "Submit to approved, 90 days", "gray"),
                new Kpi("violations", "Open policy issues", BigDecimal.valueOf(openViolations), "count", "Unjustified, on open reports", openViolations > 0 ? "amber" : "gray"));

        List<Object[]> statusCounts = em.createQuery(
                "select r.reportStatus, count(r) from ExpenseReport r group by r.reportStatus", Object[].class).getResultList();
        Map<ReportStatus, Long> byStatus = new HashMap<>();
        statusCounts.forEach(row -> byStatus.put((ReportStatus) row[0], (Long) row[1]));

        List<Stage> pipeline = List.of(
                new Stage("draft", "Draft", byStatus.getOrDefault(ReportStatus.DRAFT, 0L)),
                new Stage("approval", "Manager approval", byStatus.getOrDefault(ReportStatus.PENDING_APPROVAL, 0L)),
                new Stage("finance", "Finance check", byStatus.getOrDefault(ReportStatus.PENDING_FINANCE_VERIFICATION, 0L)),
                new Stage("ap", "With AP", countByRouting(PaymentRoutingStatus.APPROVED_FOR_PAYMENT)),
                new Stage("paid", "Paid", countByRouting(PaymentRoutingStatus.PAYMENT_COMPLETED)));

        List<Slice> statusBreakdown = byStatus.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<ReportStatus, Long>comparingByValue().reversed())
                .map(e -> new Slice(e.getKey().name(), statusLabel(e.getKey()), e.getValue(), null))
                .toList();

        return new DashboardResponse("admin", baseCurrencyCode, kpis,
                "Monthly spend (12 months)", monthlyAmounts(lines, ADMIN_TREND_MONTHS),
                pipeline,
                "Reports by status", statusBreakdown,
                "Top categories (12 months)", categoryRanking(lines, 6),
                List.of(), budgets(), List.of(), recentSubmissions(), taxReportService.summary(ADMIN_TREND_MONTHS));
    }

    private List<Budget> budgets() {
        List<CostCenterBudget> all = em.createQuery(
                "select b from CostCenterBudget b join fetch b.costCenter", CostCenterBudget.class).getResultList();
        String latestYear = all.stream().map(CostCenterBudget::getFiscalYear).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        return all.stream()
                .filter(b -> Objects.equals(b.getFiscalYear(), latestYear) && b.getBudgetAmount() != null
                        && b.getBudgetAmount().signum() > 0)
                .map(b -> new Budget(b.getCostCenter().getCostCenterName(), b.getFiscalYear(), b.getBudgetAmount(),
                        b.getBudgetAmount().subtract(b.getAvailableBudget() != null ? b.getAvailableBudget() : b.getBudgetAmount()),
                        b.getWarningThreshold()))
                .sorted(Comparator.comparing((Budget b) -> b.usedAmount().divide(b.budgetAmount(), 4, RoundingMode.HALF_UP)).reversed())
                .limit(6)
                .toList();
    }

    private List<Item> recentSubmissions() {
        List<ExpenseReport> recent = em.createQuery(
                        "select r from ExpenseReport r where r.submittedAt is not null order by r.submittedAt desc", ExpenseReport.class)
                .setMaxResults(LIST_SIZE).getResultList();
        Map<UUID, BigDecimal> amounts = baseAmountsByReport(recent.stream().map(ExpenseReport::getReportId).toList());
        return recent.stream().map(r -> item(r, amounts, r.getSubmittedAt(), null)).toList();
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The step of the employee's "Where your reports are" journey a report is in. Approved reports end in "paid" (money
     * received), "ap" (still owed: with AP or on its way there), "settled" (fully covered by a linked cash advance) or
     * "noPayment" (nothing payable and no advance involved, e.g. only non-reimbursable or company-paid lines).
     * Rejected and cancelled reports have left the journey (null).
     */
    static String journeyStep(ExpenseReport r, Map<UUID, BigDecimal> gross) {
        ReportStatus status = r.getReportStatus();
        if (status == null) return null;
        switch (status) {
            case DRAFT:
                return "draft";
            case AWAITING_CORRECTION:
            case POLICY_REJECTED:
            case QUERY_RAISED:
                return "action";
            case SUBMITTED:
            case PENDING_APPROVAL:
                return "approval";
            case PENDING_FINANCE_VERIFICATION:
                return "finance";
            case APPROVED:
            case CLOSED:
            case REIMBURSED: {
                PaymentRoutingStatus routing = r.getPaymentRoutingStatus();
                if (status == ReportStatus.REIMBURSED || routing == PaymentRoutingStatus.PAYMENT_COMPLETED) return "paid";
                if (routing == PaymentRoutingStatus.APPROVED_FOR_PAYMENT) return "ap";
                if (remainingPayable(owedOf(r, gross), r.getPaidAmount()).signum() > 0) return "ap";
                // Nothing to pay: "settled" only when an advance covered it; otherwise nothing was owed at all.
                return CorporateCardServiceImpl.hasCashAdvance(r) ? "settled" : "noPayment";
            }
            default:
                return null;
        }
    }

    /** The one flow stage a report is in, for the employee dashboard. */
    private static String employeeStage(ExpenseReport r) {
        ReportStatus status = r.getReportStatus();
        if (status == null) return null;
        if (status == ReportStatus.DRAFT) return "draft";
        if (NEEDS_EMPLOYEE_ACTION.contains(status)) return "action";
        if (status == ReportStatus.PENDING_APPROVAL) return "approvals";
        if (status == ReportStatus.PENDING_FINANCE_VERIFICATION) return "finance";
        if (status == ReportStatus.APPROVED) {
            if (r.getPaymentRoutingStatus() == PaymentRoutingStatus.APPROVED_FOR_PAYMENT) return "payment";
            if (r.getPaymentRoutingStatus() == PaymentRoutingStatus.PAYMENT_COMPLETED) return "paid";
            return "settled";
        }
        return null;
    }

    private Map<UUID, BigDecimal> baseAmountsByReport(Collection<UUID> reportIds) {
        if (reportIds.isEmpty()) return Map.of();
        List<Object[]> rows = em.createQuery(
                        "select l.report.reportId, sum(l.baseAmount) from ExpenseLineItem l where l.report.reportId in :ids group by l.report.reportId",
                        Object[].class)
                .setParameter("ids", Set.copyOf(reportIds)).getResultList();
        return rows.stream().collect(Collectors.toMap(row -> (UUID) row[0], row -> amount(row[1])));
    }

    /** Company-card lines per report (base currency): paid by the company, not by the employee. */
    private Map<UUID, BigDecimal> companyCardAmountsByReport(Collection<UUID> reportIds) {
        if (reportIds.isEmpty()) return Map.of();
        List<Object[]> rows = em.createQuery(
                        "select l.report.reportId, sum(l.baseAmount) from ExpenseLineItem l where l.report.reportId in :ids"
                                + " and l.employeePaymentMethod = :card group by l.report.reportId", Object[].class)
                .setParameter("ids", Set.copyOf(reportIds))
                .setParameter("card", com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD)
                .getResultList();
        return rows.stream().collect(Collectors.toMap(row -> (UUID) row[0], row -> amount(row[1])));
    }

    private static boolean isCompanyCard(Object paymentMethod) {
        return paymentMethod == com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD;
    }

    /**
     * Payment-side money per report: what AP confirmed paying once paid, otherwise what the employee
     * is owed (gross less cash-advance offsets) - never the gross claim, which overstates both.
     */
    private static Map<UUID, BigDecimal> paymentAmounts(Collection<ExpenseReport> reports, Map<UUID, BigDecimal> gross) {
        Map<UUID, BigDecimal> result = new java.util.HashMap<>();
        for (ExpenseReport r : reports) {
            BigDecimal value = r.getPaidAmount() != null ? r.getPaidAmount()
                    : r.getReimbursableAmount() != null ? r.getReimbursableAmount()
                    : gross.getOrDefault(r.getReportId(), BigDecimal.ZERO);
            result.put(r.getReportId(), value);
        }
        return result;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** What the employee is owed on a report before any payment: reimbursable, else the gross claim. */
    static BigDecimal owedOf(ExpenseReport report, Map<UUID, BigDecimal> gross) {
        return report.getReimbursableAmount() != null ? report.getReimbursableAmount()
                : gross.getOrDefault(report.getReportId(), BigDecimal.ZERO);
    }

    /**
     * Still payable: owed less what has already been paid, never below zero. Paid amounts are subtracted once, here, and
     * nowhere else. A fully paid report gives zero, and an unpaid report gives its full owed amount.
     */
    static BigDecimal remainingPayable(BigDecimal owed, BigDecimal paid) {
        BigDecimal remaining = (owed == null ? BigDecimal.ZERO : owed)
                .subtract(paid == null ? BigDecimal.ZERO : paid);
        return remaining.signum() < 0 ? BigDecimal.ZERO : remaining;
    }

    private long countByRouting(PaymentRoutingStatus status) {
        return em.createQuery("select count(r) from ExpenseReport r where r.paymentRoutingStatus = :s", Long.class)
                .setParameter("s", status).getSingleResult();
    }

    /** Sum of line-item base amounts per month, for rows of (expenseDate, baseAmount, ...). */
    private List<TrendPoint> monthlyAmounts(List<Object[]> lines, int months) {
        Map<YearMonth, Object[]> byMonth = emptyMonths(months, () -> new Object[]{BigDecimal.ZERO, 0L});
        lines.forEach(row -> {
            Object[] slot = byMonth.get(YearMonth.from((LocalDate) row[0]));
            if (slot == null) return;
            slot[0] = ((BigDecimal) slot[0]).add(amount(row[1]));
            slot[1] = (long) slot[1] + 1;
        });
        return byMonth.entrySet().stream()
                .map(e -> new TrendPoint(e.getKey().toString(), monthLabel(e.getKey()), (BigDecimal) e.getValue()[0], (long) e.getValue()[1], 0))
                .toList();
    }

    /** Top categories by amount for rows of (expenseDate, baseAmount, categoryName); the tail folds into "Other". */
    private List<Slice> categoryRanking(List<Object[]> lines, int top) {
        Map<String, Slice> byCategory = new HashMap<>();
        lines.forEach(row -> {
            String name = row[2] != null ? (String) row[2] : "Uncategorized";
            Slice s = byCategory.getOrDefault(name, new Slice(name, name, 0, BigDecimal.ZERO));
            byCategory.put(name, new Slice(name, name, s.count() + 1, s.amount().add(amount(row[1]))));
        });
        return topSlices(byCategory.values(), top);
    }

    /** Rows of (name, count, sum) from a GROUP BY query. */
    private List<Slice> rankGrouped(List<Object[]> rows, int top) {
        return topSlices(rows.stream().map(row -> {
            String name = row[0] != null ? (String) row[0] : "Uncategorized";
            return new Slice(name, name, (Long) row[1], amount(row[2]));
        }).toList(), top);
    }

    private List<Slice> topSlices(Collection<Slice> slices, int top) {
        List<Slice> sorted = slices.stream().sorted(Comparator.comparing(Slice::amount).reversed()).toList();
        if (sorted.size() <= top) return sorted;
        List<Slice> result = new ArrayList<>(sorted.subList(0, top));
        List<Slice> tail = sorted.subList(top, sorted.size());
        result.add(new Slice("other", "Other (" + tail.size() + ")", tail.stream().mapToLong(Slice::count).sum(),
                tail.stream().map(Slice::amount).reduce(BigDecimal.ZERO, BigDecimal::add)));
        return result;
    }

    private List<Slice> statusSlices(List<ExpenseReport> reports, Map<UUID, BigDecimal> amounts) {
        Map<ReportStatus, List<ExpenseReport>> byStatus = reports.stream().collect(Collectors.groupingBy(ExpenseReport::getReportStatus));
        return byStatus.entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<ReportStatus, List<ExpenseReport>> e) -> e.getValue().size()).reversed())
                .map(e -> new Slice(e.getKey().name(), statusLabel(e.getKey()), e.getValue().size(),
                        sum(e.getValue(), amounts, r -> true)))
                .toList();
    }

    /** Fixed waiting-time buckets, so every dashboard reads the same way. */
    private List<Slice> agingBuckets(List<LocalDateTime> since, LocalDateTime now) {
        long[] b = new long[4];
        since.forEach(t -> {
            long days = daysSince(t, now);
            b[days < 1 ? 0 : days <= 3 ? 1 : days <= 7 ? 2 : 3]++;
        });
        return List.of(
                new Slice("lt1", "Under 1 day", b[0], null),
                new Slice("1to3", "1–3 days", b[1], null),
                new Slice("4to7", "4–7 days", b[2], null),
                new Slice("gt7", "Over 7 days", b[3], null));
    }

    private static <T> Map<YearMonth, T> emptyMonths(int months, java.util.function.Supplier<T> init) {
        Map<YearMonth, T> map = new LinkedHashMap<>();
        YearMonth start = firstMonth(months);
        for (int i = 0; i < months; i++) map.put(start.plusMonths(i), init.get());
        return map;
    }

    private static YearMonth firstMonth(int months) {
        return YearMonth.now().minusMonths(months - 1L);
    }

    private static String monthLabel(YearMonth m) {
        return m.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
    }

    private static long daysSince(LocalDateTime t, LocalDateTime now) {
        return t == null ? 0 : Math.max(Duration.between(t, now).toDays(), 0);
    }

    private static BigDecimal amount(Object value) {
        return value instanceof BigDecimal b ? b : BigDecimal.ZERO;
    }


    private static BigDecimal sum(List<ExpenseReport> reports, Map<UUID, BigDecimal> amounts, Function<ExpenseReport, Boolean> test) {
        return reports.stream().filter(test::apply)
                .map(r -> amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Item item(ExpenseReport r, Map<UUID, BigDecimal> amounts, LocalDateTime at, String note) {
        return new Item(r.getReportId(), r.getReportNumber(), r.getTitle(), r.getEmployeeId(), r.getReportStatus().name(),
                amounts.getOrDefault(r.getReportId(), BigDecimal.ZERO), at, note);
    }

    private static String statusLabel(ReportStatus s) {
        return switch (s) {
            case DRAFT -> "Draft";
            case PENDING_APPROVAL -> "Pending approval";
            case PENDING_FINANCE_VERIFICATION -> "Finance check";
            case AWAITING_CORRECTION -> "Awaiting correction";
            case POLICY_REJECTED -> "Policy rejected";
            case QUERY_RAISED -> "Query raised";
            case APPROVED -> "Approved";
            case REJECTED -> "Rejected";
            case CANCELLED -> "Cancelled";
            case CLOSED -> "Closed";
            case REIMBURSED -> "Reimbursed";
            case SUBMITTED -> "Submitted";
        };
    }
}
