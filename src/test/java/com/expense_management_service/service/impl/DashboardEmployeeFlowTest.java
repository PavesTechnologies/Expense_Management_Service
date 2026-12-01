package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.DashboardResponse;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.SupplementaryExpenseClaim;
import com.expense_management_service.entity.SupplementaryPayment;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.PaymentRoutingStatus;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.security.CurrentUserService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Employee money flows: the cash advance chain (requested, approved, disbursed, settled, outstanding) and the expense
 * chain (claimed, approved, covered by advance, waiting for AP, paid), plus the category donut, which must add up to the
 * claimed total.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DashboardEmployeeFlowTest {

    private static final String ME = "EMP001";

    @Mock private CurrentUserService currentUserService;
    @Mock private CashAdvanceRepository cashAdvanceRepository;
    @Mock private CashAdvanceBalanceCalculator balanceCalculator;
    @InjectMocks private DashboardServiceImpl service;

    private EntityManager em;
    private UUID disbursedAdvanceId;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        em = mock(EntityManager.class);
        ReflectionTestUtils.setField(service, "em", em);
        ReflectionTestUtils.setField(service, "baseCurrencyCode", "INR");
        when(currentUserService.getEmployeeId()).thenReturn(ME);
        disbursedAdvanceId = UUID.randomUUID();
    }

    private static ExpenseReport report(String number, ReportStatus status, PaymentRoutingStatus routing,
                                        String reimbursable, String paid) {
        return ExpenseReport.builder()
                .reportId(UUID.randomUUID())
                .reportNumber(number)
                .employeeId(ME)
                .title("Trip " + number)
                .reportStatus(status)
                .paymentRoutingStatus(routing)
                .approvedAt(LocalDateTime.now().minusDays(3))
                .updatedAt(LocalDateTime.now())
                .reimbursableAmount(reimbursable == null ? null : new BigDecimal(reimbursable))
                .paidAmount(paid == null ? null : new BigDecimal(paid))
                .build();
    }

    /** Links a report to a cash advance, as submitting it against an advance does. */
    private static ExpenseReport againstAdvance(ExpenseReport r) {
        r.setCashAdvance(CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME).build());
        return r;
    }

    private static BigDecimal kpi(DashboardResponse r, String key) {
        return r.kpis().stream().filter(k -> key.equals(k.key())).findFirst()
                .orElseThrow(() -> new AssertionError("missing KPI " + key)).value();
    }

    @SuppressWarnings("unchecked")
    private void stubData(List<ExpenseReport> reports, List<Object[]> lines, List<Object[]> gross) {
        TypedQuery<ExpenseReport> reportQuery = mock(TypedQuery.class, RETURNS_SELF);
        when(reportQuery.getResultList()).thenReturn(reports);
        when(em.createQuery(contains("where r.employeeId = :me"), eq(ExpenseReport.class))).thenReturn(reportQuery);

        TypedQuery<Object[]> lineQuery = mock(TypedQuery.class, RETURNS_SELF);
        when(lineQuery.getResultList()).thenReturn(lines);
        when(em.createQuery(contains("left join l.category"), eq(Object[].class))).thenReturn(lineQuery);

        TypedQuery<Object[]> grossQuery = mock(TypedQuery.class, RETURNS_SELF);
        when(grossQuery.getResultList()).thenReturn(gross);
        when(em.createQuery(contains("sum(l.baseAmount)"), eq(Object[].class))).thenReturn(grossQuery);
        stubCompanyCard(List.of());
        stubLateBills(List.of(), List.of());
    }

    @SuppressWarnings("unchecked")
    private void stubLateBills(List<SupplementaryExpenseClaim> claims, List<SupplementaryPayment> payments) {
        TypedQuery<SupplementaryExpenseClaim> claimQuery = mock(TypedQuery.class, RETURNS_SELF);
        when(claimQuery.getResultList()).thenReturn(claims);
        when(em.createQuery(contains("from SupplementaryExpenseClaim"), eq(SupplementaryExpenseClaim.class))).thenReturn(claimQuery);
        TypedQuery<SupplementaryPayment> paymentQuery = mock(TypedQuery.class, RETURNS_SELF);
        when(paymentQuery.getResultList()).thenReturn(payments);
        when(em.createQuery(contains("from SupplementaryPayment"), eq(SupplementaryPayment.class))).thenReturn(paymentQuery);
    }

    private static SupplementaryExpenseClaim lateBill(ExpenseReport original, String status, String offset,
                                                      String... cashThenCard) {
        SupplementaryExpenseClaim c = SupplementaryExpenseClaim.builder().claimId(UUID.randomUUID()).employeeId(ME)
                .original(original).status(status).advanceOffsetAmount(offset == null ? null : new BigDecimal(offset)).build();
        c.getItems().add(com.expense_management_service.entity.SupplementaryClaimItem.builder().amount(new BigDecimal(cashThenCard[0]))
                .employeePaymentMethod(com.expense_management_service.enums.EmployeePaymentMethod.CASH).build());
        if (cashThenCard.length > 1) {
            c.getItems().add(com.expense_management_service.entity.SupplementaryClaimItem.builder().amount(new BigDecimal(cashThenCard[1]))
                    .employeePaymentMethod(com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD).build());
        }
        return c;
    }

    @Test
    void lateBills_areCountedOnceInTheirTripsFlow_advanceSetOffThenApPayment() {
        // A trip against an advance had a 4,000 report fully covered by it. Two late bills followed:
        //  L1 4,200: 2,500 set against the advance, 1,700 paid by AP.
        //  L2 900 cash + 600 on the company card: nothing left on an advance, 900 requested from AP.
        // A direct trip had a late bill L3 of 300, still with the manager.
        ExpenseReport trip = againstAdvance(report("ER-TRIP", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0", null));
        ExpenseReport direct = report("ER-DIR", ReportStatus.APPROVED, PaymentRoutingStatus.PAYMENT_COMPLETED, "500", "500");
        stubData(List.of(trip, direct),
                List.<Object[]>of(new Object[]{LocalDate.now(), new BigDecimal("4000"), "Travel"},
                        new Object[]{LocalDate.now(), new BigDecimal("500"), "Meals"}),
                List.<Object[]>of(new Object[]{trip.getReportId(), new BigDecimal("4000")},
                        new Object[]{direct.getReportId(), new BigDecimal("500")}));
        SupplementaryExpenseClaim l1 = lateBill(trip, SupplementaryExpenseClaim.SETTLED, "2500", "4200");
        SupplementaryExpenseClaim l2 = lateBill(trip, SupplementaryExpenseClaim.PAYMENT_PENDING, null, "900", "600");
        SupplementaryExpenseClaim l3 = lateBill(direct, SupplementaryExpenseClaim.PENDING_MANAGER, null, "300");
        SupplementaryExpenseClaim draft = lateBill(direct, SupplementaryExpenseClaim.DRAFT, null, "999");
        stubLateBills(List.of(l1, l2, l3, draft), List.of(
                SupplementaryPayment.builder().claim(l1).amount(new BigDecimal("1700")).status(SupplementaryPayment.PAID).build(),
                SupplementaryPayment.builder().claim(l2).amount(new BigDecimal("900")).status(SupplementaryPayment.REQUESTED).build()));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("9100").compareTo(kpi(r, "avApproved")), "4,000 report + 4,200 + 900 (the card's 600 is not the employee's)");
        assertEquals(0, new BigDecimal("6500").compareTo(kpi(r, "avAdvanceOffset")), "4,000 + 2,500 set off");
        assertEquals(0, new BigDecimal("1700").compareTo(kpi(r, "avPaid")));
        assertEquals(0, new BigDecimal("900").compareTo(kpi(r, "avPendingAp")));
        assertEquals(0, kpi(r, "avApproved").compareTo(kpi(r, "avAdvanceOffset").add(kpi(r, "avPayable"))),
                "approved = from advance + to your bank, nothing twice");
        assertEquals(0, new BigDecimal("800").compareTo(kpi(r, "drClaimed")), "500 report + 300 late bill with the manager");
        assertEquals(0, new BigDecimal("300").compareTo(kpi(r, "drNotApproved")));
        assertEquals(0, new BigDecimal("500").compareTo(kpi(r, "drApproved")));
        assertEquals(0, new BigDecimal("600").compareTo(kpi(r, "erCompanyCard")));
        assertEquals(0, new BigDecimal("9900").compareTo(kpi(r, "erClaimed")), "4,500 of reports + 4,200 + 900 + 300; drafts not counted");
        assertEquals(0, kpi(r, "erApproved").compareTo(kpi(r, "drApproved").add(kpi(r, "avApproved"))));
    }

    @SuppressWarnings("unchecked")
    private void stubCompanyCard(List<Object[]> card) {
        TypedQuery<Object[]> cardQuery = mock(TypedQuery.class, RETURNS_SELF);
        when(cardQuery.getResultList()).thenReturn(card);
        when(em.createQuery(contains("employeePaymentMethod = :card"), eq(Object[].class))).thenReturn(cardQuery);
    }

    private static CashAdvance advance(String requested, String amount, String approved, String cash, String carriedIn,
                                       String carriedOut, String status) {
        return CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME).status(status)
                .requestedAmount(new BigDecimal(requested)).amount(new BigDecimal(amount))
                .approvedAmount(approved == null ? null : new BigDecimal(approved))
                .disbursedAmount(cash == null ? null : new BigDecimal(cash))
                .disbursedAt(cash == null ? null : LocalDateTime.now())
                .carriedInAmount(carriedIn == null ? null : new BigDecimal(carriedIn))
                .carriedOutAmount(carriedOut == null ? null : new BigDecimal(carriedOut))
                .build();
    }

    /** The demo story (Priya, one quarter): every figure on the banner and the three ledgers, each counted once. */
    @Test
    void priyasQuarter_everyBannerAndLedgerFigure_matchesTheDemoExample() {
        // Direct expenses
        ExpenseReport d1 = report("D1", ReportStatus.APPROVED, PaymentRoutingStatus.PAYMENT_COMPLETED, "10000", "10000");
        ExpenseReport d2 = report("D2", ReportStatus.APPROVED, PaymentRoutingStatus.APPROVED_FOR_PAYMENT, "5000", null);
        ExpenseReport d3 = report("D3", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "2000", null);
        ExpenseReport d4 = report("D4", ReportStatus.PENDING_APPROVAL, PaymentRoutingStatus.NONE, null, null);
        // Cash advances: A1 7,000 of bills, 3,000 carried to A2; A2 5,000 cash + 3,000 carried in, 9,000 of bills
        // (8,000 from the advance, 1,000 paid by AP); A3 not decided; A4 3,000 with Payroll; A5 1,000 deducted.
        CashAdvance a1 = advance("10000", "10000", "10000", "10000", null, "3000", "CLOSED");
        CashAdvance a2 = advance("6000", "8000", "8000", "5000", "3000", null, "CLOSED");
        CashAdvance a3 = advance("4000", "4000", null, null, null, null, "PENDING_MANAGER_APPROVAL");
        CashAdvance a4 = advance("5000", "5000", "5000", "5000", null, null, "SETTLEMENT_PENDING");
        CashAdvance a5 = advance("2000", "2000", "2000", "2000", null, null, "CLOSED");
        ExpenseReport r1 = report("A1-bills", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0", null);
        ExpenseReport r2 = report("A2-bills", ReportStatus.APPROVED, PaymentRoutingStatus.PAYMENT_COMPLETED, "1000", "1000");
        ExpenseReport r4 = report("A4-bills", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0", null);
        ExpenseReport r5 = report("A5-bills", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0", null);
        r1.setCashAdvance(a1);
        r2.setCashAdvance(a2);
        r4.setCashAdvance(a4);
        r5.setCashAdvance(a5);
        List<ExpenseReport> reports = List.of(d1, d2, d3, d4, r1, r2, r4, r5);
        String[] totals = {"10000", "5000", "2000", "3000", "7000", "9000", "2000", "1000"};
        List<Object[]> lines = new java.util.ArrayList<>();
        List<Object[]> gross = new java.util.ArrayList<>();
        for (int i = 0; i < reports.size(); i++) {
            lines.add(new Object[]{LocalDate.now(), new BigDecimal(totals[i]), "Travel"});
            gross.add(new Object[]{reports.get(i).getReportId(), new BigDecimal(totals[i])});
        }
        stubData(reports, lines, gross);
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of(a1, a2, a3, a4, a5));
        when(balanceCalculator.partsFor(any())).thenReturn(Map.of(
                a1.getAdvanceId(), parts("7000", "0", "3000", "0"),
                a2.getAdvanceId(), parts("8000", "0", "0", "0"),
                a4.getAdvanceId(), parts("2000", "0", "0", "3000"),
                a5.getAdvanceId(), parts("1000", "1000", "0", "0")));

        DashboardResponse r = service.employee();

        // 1.2 Top banner
        assertEquals(0, new BigDecimal("10000").compareTo(kpi(r, "drPaid")), "Direct: paid to your bank");
        assertEquals(0, new BigDecimal("17000").compareTo(kpi(r, "drApproved")), "Direct: approved");
        assertEquals(0, new BigDecimal("7000").compareTo(kpi(r, "drToSendAp").add(kpi(r, "drPendingAp"))), "Direct: on its way");
        assertEquals(0, new BigDecimal("3000").compareTo(kpi(r, "caOutstanding")), "Cash advance: still to settle");
        assertEquals(0, new BigDecimal("22000").compareTo(kpi(r, "caDisbursed")), "Cash advance: received");
        assertEquals(0, new BigDecimal("19000").compareTo(kpi(r, "caUsedOnBills").add(kpi(r, "caReturned")).add(kpi(r, "caCarriedForward"))),
                "Cash advance: used, returned or carried");
        assertEquals(0, new BigDecimal("36000").compareTo(kpi(r, "erApproved")), "Total approved");
        assertEquals(0, new BigDecimal("18000").compareTo(kpi(r, "erAdvanceOffset")), "Total: from advance");
        assertEquals(0, new BigDecimal("18000").compareTo(kpi(r, "erPayable")), "Total: to your bank");
        // 1.3 Direct expense ledger
        assertEquals(0, new BigDecimal("20000").compareTo(kpi(r, "drClaimed")));
        assertEquals(0, new BigDecimal("3000").compareTo(kpi(r, "drNotApproved")));
        assertEquals(0, new BigDecimal("2000").compareTo(kpi(r, "drToSendAp")));
        assertEquals(0, new BigDecimal("5000").compareTo(kpi(r, "drPendingAp")));
        // 1.4 Cash advance ledger, check 1 and check 2
        assertEquals(0, new BigDecimal("27000").compareTo(kpi(r, "caRequested")), "new cash only, never the carried-in 3,000");
        assertEquals(0, new BigDecimal("4000").compareTo(kpi(r, "caAwaitingApproval")));
        assertEquals(0, new BigDecimal("1000").compareTo(kpi(r, "caCut")));
        assertEquals(0, new BigDecimal("22000").compareTo(kpi(r, "caApproved")));
        assertEquals(0, new BigDecimal("18000").compareTo(kpi(r, "caUsedOnBills")));
        assertEquals(0, new BigDecimal("1000").compareTo(kpi(r, "caReturned")));
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caCarriedForward")), "A1 -> A2 is the same money, counted once");
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caRecordGap")));
        assertEquals(0, new BigDecimal("19000").compareTo(kpi(r, "avApproved")), "Bills against your advance: approved");
        assertEquals(0, new BigDecimal("1000").compareTo(kpi(r, "avPayable")), "Extra, to your bank");
        // 1.5 Total
        assertEquals(0, kpi(r, "erApproved").compareTo(kpi(r, "drApproved").add(kpi(r, "avApproved"))), "36,000 = 17,000 + 19,000");
        assertEquals(0, new BigDecimal("11000").compareTo(kpi(r, "erPaid")), "11,000 = 10,000 + 1,000");
    }

    @Test
    void companyCardLines_areNeitherPaidFromAnAdvance_norOwedToTheEmployee() {
        // A direct report: 10,750 of bills, 8,000 of them on the company card. Reimbursable leaves the card out: 2,750.
        ExpenseReport direct = report("ER-CARD", ReportStatus.APPROVED, PaymentRoutingStatus.APPROVED_FOR_PAYMENT, "2750.00", null);
        stubData(List.of(direct),
                List.<Object[]>of(new Object[]{LocalDate.now(), new BigDecimal("8000.00"), "Travel",
                                com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD},
                        new Object[]{LocalDate.now(), new BigDecimal("2750.00"), "Travel",
                                com.expense_management_service.enums.EmployeePaymentMethod.CASH}),
                List.<Object[]>of(new Object[]{direct.getReportId(), new BigDecimal("10750.00")}));
        stubCompanyCard(List.<Object[]>of(new Object[]{direct.getReportId(), new BigDecimal("8000.00")}));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "erAdvanceOffset")), "no advance: nothing is paid from one");
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "avApproved")), "the report stays a direct expense");
        assertEquals(0, new BigDecimal("2750.00").compareTo(kpi(r, "drApproved")), "only what the employee paid");
        assertEquals(0, new BigDecimal("2750.00").compareTo(kpi(r, "drPendingAp")));
        assertEquals(0, new BigDecimal("2750.00").compareTo(kpi(r, "erClaimed")), "card lines are not the employee's claim");
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "erNotApproved")));
        assertEquals(0, new BigDecimal("8000.00").compareTo(kpi(r, "erCompanyCard")));
        assertEquals(0, kpi(r, "erApproved").compareTo(kpi(r, "erAdvanceOffset").add(kpi(r, "erPayable"))),
                "total approved = from advance + to your bank");
    }

    @Test
    void cashAdvanceChain_requested_approved_disbursed_settled_outstanding() {
        CashAdvance disbursed = CashAdvance.builder().advanceId(disbursedAdvanceId).employeeId(ME)
                .amount(new BigDecimal("9000.00")).requestedAmount(new BigDecimal("10000.00"))
                .approvedAmount(new BigDecimal("9000.00")).disbursedAmount(new BigDecimal("9000.00"))
                .disbursedAt(LocalDateTime.now()).status("DISBURSED").build();
        CashAdvance approvedOnly = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME)
                .amount(new BigDecimal("2000.00")).requestedAmount(new BigDecimal("2000.00"))
                .approvedAmount(new BigDecimal("2000.00")).status("APPROVED").build();
        CashAdvance draft = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME)
                .amount(new BigDecimal("5000.00")).status("DRAFT").build();
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of(disbursed, approvedOnly, draft));
        when(balanceCalculator.partsFor(any())).thenReturn(Map.of(disbursedAdvanceId, new CashAdvanceBalanceCalculator.Parts(
                new BigDecimal("4500.00"), new BigDecimal("1000.00"), new BigDecimal("500.00"), new BigDecimal("3000.00"))));
        stubData(List.of(), List.of(), List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("12000.00").compareTo(kpi(r, "caRequested")), "10,000 + 2,000; the draft is excluded");
        assertEquals(0, new BigDecimal("11000.00").compareTo(kpi(r, "caApproved")), "9,000 + 2,000");
        assertEquals(0, new BigDecimal("9000.00").compareTo(kpi(r, "caDisbursed")), "only the paid advance");
        assertEquals(0, new BigDecimal("4500.00").compareTo(kpi(r, "caUsedOnBills")));
        assertEquals(0, new BigDecimal("1000.00").compareTo(kpi(r, "caReturned")));
        assertEquals(0, new BigDecimal("500.00").compareTo(kpi(r, "caCarriedForward")));
        assertEquals(0, new BigDecimal("6000.00").compareTo(kpi(r, "caSettled")), "used 4,500 + returned 1,000 + carried 500");
        assertEquals(0, new BigDecimal("3000.00").compareTo(kpi(r, "caOutstanding")));
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caRecordGap")), "received = settled + outstanding");
    }

    /**
     * An approver approves the full amount or less, never more, so the approval steps only take away:
     * Approved = Requested - Awaiting approval - Cut off, all in new cash. A carried-in balance is never counted as
     * requested or approved: it is money the employee already holds, moving on from an earlier advance.
     */
    @Test
    void cashAdvanceApproval_reconciles_requestedLessAwaitingLessCut_inNewCashOnly() {
        // Asked 6,000, approved 5,000: cut 1,000.
        CashAdvance reduced = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME)
                .amount(new BigDecimal("5000.00")).requestedAmount(new BigDecimal("6000.00"))
                .approvedAmount(new BigDecimal("5000.00")).status("APPROVED").build();
        // Asked 5,000 of new cash; 1,518 carried in on approval, so the advance is 6,518 but only 5,000 is new cash.
        CashAdvance plusCarry = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME)
                .requestType("ADVANCE_PLUS_CARRY_FORWARD")
                .amount(new BigDecimal("6518.00")).requestedAmount(new BigDecimal("5000.00"))
                .carriedInAmount(new BigDecimal("1518.00")).approvedAmount(new BigDecimal("6518.00")).status("APPROVED").build();
        // Same, but an older record with no requested amount: falls back to the new cash asked for, not the grown amount.
        CashAdvance legacyPlusCarry = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME)
                .requestType("ADVANCE_PLUS_CARRY_FORWARD").additionalAmountRequested(new BigDecimal("3000.00"))
                .amount(new BigDecimal("3500.00")).carriedInAmount(new BigDecimal("500.00"))
                .approvedAmount(new BigDecimal("3500.00")).status("APPROVED").build();
        CashAdvance withManager = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME)
                .amount(new BigDecimal("4000.00")).requestedAmount(new BigDecimal("4000.00")).status("SUBMITTED").build();
        CashAdvance deferred = CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME)
                .amount(new BigDecimal("1500.00")).requestedAmount(new BigDecimal("1500.00")).status("DEFERRED").build();
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of(reduced, plusCarry, legacyPlusCarry, withManager, deferred));
        when(balanceCalculator.partsFor(any())).thenReturn(Map.of());
        stubData(List.of(), List.of(), List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("19500.00").compareTo(kpi(r, "caRequested")), "6,000 + 5,000 + 3,000 + 4,000 + 1,500");
        assertEquals(0, new BigDecimal("5500.00").compareTo(kpi(r, "caAwaitingApproval")), "submitted 4,000 + deferred 1,500");
        assertEquals(0, new BigDecimal("1000.00").compareTo(kpi(r, "caCut")), "asked 6,000, approved 5,000");
        assertEquals(0, new BigDecimal("13000.00").compareTo(kpi(r, "caApproved")), "5,000 + 5,000 + 3,000 of new cash");
        assertEquals(0, kpi(r, "caRequested").subtract(kpi(r, "caAwaitingApproval")).subtract(kpi(r, "caCut"))
                .compareTo(kpi(r, "caApproved")), "approved = requested - awaiting - cut");
    }

    /** Direct reports and reports against an advance are counted in separate flows, and the flows add up to the totals. */
    @Test
    void reimbursement_splitsDirectAndAdvanceFlows_andTheyAddUpToTotals() {
        // Direct: 1,000 approved, paid to the bank.
        ExpenseReport direct = report("ER-DIR", ReportStatus.CLOSED, PaymentRoutingStatus.PAYMENT_COMPLETED, "1000.00", "1000.00");
        // Against an advance: 1,500 approved, 1,200 paid from the advance, 300 extra sent to AP.
        ExpenseReport advance = report("ER-ADV", ReportStatus.APPROVED, PaymentRoutingStatus.APPROVED_FOR_PAYMENT, "300.00", null);
        advance.setCashAdvance(CashAdvance.builder().advanceId(UUID.randomUUID()).build());
        stubData(List.of(direct, advance),
                List.<Object[]>of(new Object[]{LocalDate.now(), new BigDecimal("1000.00"), "Travel"},
                        new Object[]{LocalDate.now(), new BigDecimal("1500.00"), "Travel"}),
                List.<Object[]>of(new Object[]{direct.getReportId(), new BigDecimal("1000.00")},
                        new Object[]{advance.getReportId(), new BigDecimal("1500.00")}));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("1000.00").compareTo(kpi(r, "drApproved")));
        assertEquals(0, new BigDecimal("1000.00").compareTo(kpi(r, "drPaid")));
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "drAdvanceOffset")));
        assertEquals(0, new BigDecimal("1500.00").compareTo(kpi(r, "avApproved")));
        assertEquals(0, new BigDecimal("1200.00").compareTo(kpi(r, "avAdvanceOffset")));
        assertEquals(0, new BigDecimal("300.00").compareTo(kpi(r, "avPendingAp")));
        assertEquals(0, new BigDecimal("300.00").compareTo(kpi(r, "avPayable")));
        for (String k : List.of("Claimed", "Approved", "AdvanceOffset", "Payable", "ToSendAp", "PendingAp", "Paid")) {
            assertEquals(0, kpi(r, "er" + k).compareTo(kpi(r, "dr" + k).add(kpi(r, "av" + k))), "er" + k + " = direct + advance");
        }
    }

    /** Paid-out amount recorded lower than the advance amount: the gap is reported, never folded into another figure. */
    @Test
    void cashAdvance_paidOutRecordedLowerThanAmount_reportsRecordGap() {
        CashAdvance a = CashAdvance.builder().advanceId(disbursedAdvanceId).employeeId(ME)
                .amount(new BigDecimal("10000.00")).approvedAmount(new BigDecimal("10000.00"))
                .disbursedAmount(new BigDecimal("8500.00")).disbursedAt(LocalDateTime.now()).status("DISBURSED").build();
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of(a));
        // Calculator starts from the amount (10,000): 4,000 used, 6,000 outstanding.
        when(balanceCalculator.partsFor(any())).thenReturn(Map.of(disbursedAdvanceId, new CashAdvanceBalanceCalculator.Parts(
                new BigDecimal("4000.00"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("6000.00"))));
        stubData(List.of(), List.of(), List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("4000.00").compareTo(kpi(r, "caSettled")), "settled is what the records say, not received - outstanding");
        assertEquals(0, new BigDecimal("-1500.00").compareTo(kpi(r, "caRecordGap")), "8,500 received - 4,000 - 6,000");
    }

    /** "Where your reports are": every report the employee can follow is in one step, so the steps add up. */
    @Test
    void journey_putsEveryReportInOneStep_includingSettledBySAdvance_andSentBack() {
        ExpenseReport draft = report("ER-D", ReportStatus.DRAFT, PaymentRoutingStatus.NONE, null, null);
        ExpenseReport submitted = report("ER-S", ReportStatus.SUBMITTED, PaymentRoutingStatus.NONE, null, null);
        ExpenseReport withManager = report("ER-M", ReportStatus.PENDING_APPROVAL, PaymentRoutingStatus.NONE, null, null);
        ExpenseReport queried = report("ER-Q", ReportStatus.QUERY_RAISED, PaymentRoutingStatus.NONE, null, null);
        ExpenseReport atFinance = report("ER-F", ReportStatus.PENDING_FINANCE_VERIFICATION, PaymentRoutingStatus.NONE, null, null);
        // Approved, 700 still owed, not routed to AP yet: on its way to payment, not settled.
        ExpenseReport owed = report("ER-O", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "700.00", null);
        ExpenseReport withAp = report("ER-A", ReportStatus.APPROVED, PaymentRoutingStatus.APPROVED_FOR_PAYMENT, "500.00", null);
        ExpenseReport paid = report("ER-P", ReportStatus.CLOSED, PaymentRoutingStatus.PAYMENT_COMPLETED, "400.00", "400.00");
        // Fully covered by the advance: nothing to pay. These were missing from the journey before.
        ExpenseReport covered1 = againstAdvance(report("ER-C1", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0.00", null));
        ExpenseReport covered2 = againstAdvance(report("ER-C2", ReportStatus.CLOSED, PaymentRoutingStatus.NONE, "0.00", null));
        // Nothing payable and no advance involved: not "covered by advance", just no payment due.
        ExpenseReport nothingDue = report("ER-N", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0.00", null);
        ExpenseReport rejected = report("ER-R", ReportStatus.REJECTED, PaymentRoutingStatus.NONE, null, null);
        stubData(List.of(draft, submitted, withManager, queried, atFinance, owed, withAp, paid, covered1, covered2, nothingDue, rejected),
                List.of(), List.of());
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        java.util.Map<String, Long> steps = r.pipeline().stream()
                .collect(java.util.stream.Collectors.toMap(DashboardResponse.Stage::key, DashboardResponse.Stage::count));
        assertEquals(1L, steps.get("draft"));
        assertEquals(2L, steps.get("approval"), "submitted + with the manager");
        assertEquals(1L, steps.get("finance"));
        assertEquals(2L, steps.get("ap"), "with AP + approved and still owed");
        assertEquals(1L, steps.get("paid"));
        assertEquals(2L, steps.get("settled"), "covered by the linked advance, nothing to pay");
        assertEquals(1L, steps.get("noPayment"), "nothing payable, no advance involved");
        assertEquals(1L, steps.get("action"), "sent back to the employee");
        assertEquals(11L, steps.values().stream().mapToLong(Long::longValue).sum(), "all but the rejected report");
    }

    @Test
    void reimbursementChain_claimed_approved_coveredByAdvance_waitingForAp_paid() {
        ExpenseReport approved = againstAdvance(report("ER-1", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "700.00", null));
        ExpenseReport waiting = report("ER-2", ReportStatus.APPROVED, PaymentRoutingStatus.APPROVED_FOR_PAYMENT, "500.00", null);
        ExpenseReport paid = report("ER-3", ReportStatus.CLOSED, PaymentRoutingStatus.PAYMENT_COMPLETED, "400.00", "400.00");
        UUID id1 = approved.getReportId();
        UUID id2 = waiting.getReportId();
        UUID id3 = paid.getReportId();
        stubData(
                List.of(approved, waiting, paid),
                List.of(
                        new Object[]{LocalDate.now(), new BigDecimal("1000.00"), "Meals"},
                        new Object[]{LocalDate.now(), new BigDecimal("500.00"), "Travel"},
                        new Object[]{LocalDate.now(), new BigDecimal("400.00"), "Travel"}),
                List.<Object[]>of(new Object[]{id1, new BigDecimal("1000.00")},
                        new Object[]{id2, new BigDecimal("500.00")},
                        new Object[]{id3, new BigDecimal("400.00")}));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("1900.00").compareTo(kpi(r, "erClaimed")), "all claimed");
        assertEquals(0, new BigDecimal("1900.00").compareTo(kpi(r, "erApproved")), "all three reports are approved: 1000 + 500 + 400");
        assertEquals(0, new BigDecimal("300.00").compareTo(kpi(r, "erAdvanceOffset")), "ER-1: 1000 approved, 700 payable");
        assertEquals(0, new BigDecimal("500.00").compareTo(kpi(r, "erPendingAp")), "ER-2 still waiting for AP");
        assertEquals(0, new BigDecimal("400.00").compareTo(kpi(r, "erPaid")), "ER-3 paid");
        assertEquals(0, new BigDecimal("700.00").compareTo(kpi(r, "erToSendAp")), "ER-1 approved, not yet with AP");
        assertEquals(0, new BigDecimal("1600.00").compareTo(kpi(r, "erPayable")), "700 + 500 + 400");
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "erNotApproved")), "everything claimed is approved here");
    }

    @Test
    void reimbursementChain_reconciles_approvedEqualsOffsetPlusPayable() {
        // approved = covered by advance + what is payable (waiting or paid), with nothing lost or counted twice
        ExpenseReport waiting = againstAdvance(report("ER-9", ReportStatus.APPROVED, PaymentRoutingStatus.APPROVED_FOR_PAYMENT, "800.00", null));
        UUID id = waiting.getReportId();
        stubData(List.of(waiting),
                List.<Object[]>of(new Object[]{LocalDate.now(), new BigDecimal("1000.00"), "Lodging"}),
                List.<Object[]>of(new Object[]{id, new BigDecimal("1000.00")}));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        BigDecimal approved = kpi(r, "erApproved");
        BigDecimal offset = kpi(r, "erAdvanceOffset");
        assertEquals(0, approved.compareTo(offset.add(kpi(r, "erPayable"))), "1000 = 200 offset + 800 payable");
        assertEquals(0, kpi(r, "erPayable").compareTo(kpi(r, "erToSendAp").add(kpi(r, "erPendingAp")).add(kpi(r, "erPaid"))),
                "payable = not yet with AP + waiting + paid");
    }

    /** A paid-out advance: {@code amount} = cash paid + carried in. */
    private static CashAdvance paidOut(String amount, String cash, String carriedIn, String carriedOut) {
        return CashAdvance.builder().advanceId(UUID.randomUUID()).employeeId(ME).status("IN_PROGRESS")
                .amount(new BigDecimal(amount)).requestedAmount(new BigDecimal(cash)).approvedAmount(new BigDecimal(amount))
                .disbursedAmount(new BigDecimal(cash)).disbursedAt(LocalDateTime.now())
                .requestType(carriedIn == null ? null : com.expense_management_service.enums.CashAdvanceRequestType.ADVANCE_PLUS_CARRY_FORWARD.name())
                .carriedInAmount(carriedIn == null ? null : new BigDecimal(carriedIn))
                .carriedOutAmount(carriedOut == null ? null : new BigDecimal(carriedOut))
                .build();
    }

    private static CashAdvanceBalanceCalculator.Parts parts(String used, String repaid, String carriedOut, String owed) {
        return new CashAdvanceBalanceCalculator.Parts(new BigDecimal(used), new BigDecimal(repaid), new BigDecimal(carriedOut), new BigDecimal(owed));
    }

    @Test
    void carryBetweenOwnPaidOutAdvances_isCountedOnce_soEverythingFitsInsideWhatWasReceived() {
        // 1,500 carried from one paid-out advance into another, then spent there: it never left the employee.
        CashAdvance jaipur = paidOut("7000", "7000", null, "1500");    // 5,500 spent, 1,500 carried out
        CashAdvance next = paidOut("2500", "1000", "1500", null);      // 1,000 cash + 1,500 carried in, 2,500 spent
        CashAdvance bengaluru = paidOut("5000", "5000", null, null);   // 4,032 spent, 968 owed
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of(jaipur, next, bengaluru));
        when(balanceCalculator.partsFor(any())).thenReturn(Map.of(
                jaipur.getAdvanceId(), parts("5500", "0", "1500", "0"),
                next.getAdvanceId(), parts("2500", "0", "0", "0"),
                bengaluru.getAdvanceId(), parts("4032", "0", "0", "968")));
        stubData(List.of(), List.of(), List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("13000").compareTo(kpi(r, "caDisbursed")), "cash paid out");
        assertEquals(0, new BigDecimal("12032").compareTo(kpi(r, "caUsedOnBills")));
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caCarriedForward")), "the 1,500 stayed with the employee");
        assertEquals(0, new BigDecimal("968").compareTo(kpi(r, "caOutstanding")));
        assertEquals(0, kpi(r, "caDisbursed").compareTo(kpi(r, "caSettled").add(kpi(r, "caOutstanding"))),
                "received = used + returned + carried forward + still to settle");
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caRecordGap")));
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caCarryUnmatched")), "1,500 out, 1,500 in");
    }

    @Test
    void balanceHeldForTheNextAdvance_isStillShownAsCarriedForward_andIsNotAMismatch() {
        // 535 carried out and held: no advance has taken it in yet. That is normal, not money gone missing.
        CashAdvance visit = paidOut("3500", "3500", null, "535");
        visit.setCarryForwardReadyAmount(new BigDecimal("535"));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of(visit));
        when(balanceCalculator.partsFor(any())).thenReturn(Map.of(visit.getAdvanceId(), parts("2965", "0", "535", "0")));
        stubData(List.of(), List.of(), List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("535").compareTo(kpi(r, "caCarriedForward")));
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caRecordGap")));
        assertEquals(0, BigDecimal.ZERO.compareTo(kpi(r, "caCarryUnmatched")), "held for the next advance");
    }

    @Test
    void carryIntoAnAdvanceWithNoSourceOnRecord_isFlaggedAsAMismatch() {
        // 550 carried out (and already taken in), but 1,518 carried in: 968 arrived from nowhere.
        CashAdvance pune = paidOut("4000", "4000", null, "550");
        CashAdvance visit = paidOut("3518", "2000", "1518", null);
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of(pune, visit));
        when(balanceCalculator.partsFor(any())).thenReturn(Map.of(
                pune.getAdvanceId(), parts("3450", "0", "550", "0"),
                visit.getAdvanceId(), parts("0", "0", "0", "3518")));
        stubData(List.of(), List.of(), List.of());

        assertEquals(0, new BigDecimal("968").compareTo(kpi(service.employee(), "caCarryUnmatched")));
    }

    @Test
    void notPayableWithoutAnAdvance_isNoPaymentDue_notCoveredByAdvance() {
        // An approved report with nothing reimbursable and no linked advance (e.g. company-paid lines): 194.25 is not
        // "covered by advance". approved = covered by advance + no payment due + payable still holds.
        ExpenseReport noAdvance = report("ER-X", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0.00", null);
        ExpenseReport covered = againstAdvance(report("ER-Y", ReportStatus.APPROVED, PaymentRoutingStatus.NONE, "0.00", null));
        stubData(List.of(noAdvance, covered),
                List.of(new Object[]{LocalDate.now(), new BigDecimal("194.25"), "Meals"},
                        new Object[]{LocalDate.now(), new BigDecimal("4032.00"), "Travel"}),
                List.<Object[]>of(new Object[]{noAdvance.getReportId(), new BigDecimal("194.25")},
                        new Object[]{covered.getReportId(), new BigDecimal("4032.00")}));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("4032.00").compareTo(kpi(r, "erAdvanceOffset")), "only the report linked to an advance");
        assertEquals(0, new BigDecimal("194.25").compareTo(kpi(r, "erNoPaymentDue")));
        assertEquals(0, kpi(r, "erApproved").compareTo(kpi(r, "erAdvanceOffset").add(kpi(r, "erNoPaymentDue")).add(kpi(r, "erPayable"))));
    }

    @Test
    void partlyPaidReport_countsThePaidPartAsPaid_andTheRemainderAsWaiting() {
        ExpenseReport partly = report("ER-7", ReportStatus.APPROVED, PaymentRoutingStatus.APPROVED_FOR_PAYMENT, "1000.00", "400.00");
        UUID id = partly.getReportId();
        stubData(List.of(partly),
                List.<Object[]>of(new Object[]{LocalDate.now(), new BigDecimal("1000.00"), "Travel"}),
                List.<Object[]>of(new Object[]{id, new BigDecimal("1000.00")}));
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        assertEquals(0, new BigDecimal("600.00").compareTo(kpi(r, "erPendingAp")), "1000 owed less 400 already paid");
        assertEquals(0, new BigDecimal("400.00").compareTo(kpi(r, "erPaid")), "the paid part is not lost");
        assertEquals(0, new BigDecimal("1000.00").compareTo(kpi(r, "erPayable")), "waiting + paid = owed");
    }

    @Test
    void categoryDonut_addsUpToTheClaimedTotal() {
        stubData(List.of(),
                List.<Object[]>of(new Object[]{LocalDate.now(), new BigDecimal("600.00"), "Meals"},
                        new Object[]{LocalDate.now(), new BigDecimal("400.00"), "Travel"},
                        new Object[]{LocalDate.now(), new BigDecimal("250.00"), "Travel"}),
                List.of());
        when(cashAdvanceRepository.findByEmployeeId(ME)).thenReturn(List.of());

        DashboardResponse r = service.employee();

        BigDecimal donut = r.breakdown().stream().map(s -> s.amount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, kpi(r, "erClaimed").compareTo(donut), "every claimed rupee is in one category slice");
        assertEquals("Reimbursement by category", r.breakdownTitle());
    }
}
