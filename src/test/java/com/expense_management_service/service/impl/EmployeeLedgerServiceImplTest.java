package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.EmployeeLedgerResponse;
import com.expense_management_service.dto.response.EmployeeLedgerResponse.Entry;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The balance maths of the ledger, without a database. */
class EmployeeLedgerServiceImplTest {

    private static Entry e(String date, String type, String direction, String amount) {
        return EmployeeLedgerServiceImpl.entry(LocalDateTime.parse(date + "T10:00:00"), type, direction, "REF", "Title", "d",
                new BigDecimal(amount), "ADVANCE", UUID.randomUUID(), "EMP-1", null);
    }

    /**
     * The balance is the advance still outstanding: advance paid out, less bills settled from it and cash returned.
     * A reimbursement is a debit but owes nothing, so it leaves the balance alone. A fully used advance ends at zero.
     */
    @Test
    void runningBalance_isOutstandingAdvance_andTalliesToZero() {
        EmployeeLedgerResponse r = EmployeeLedgerServiceImpl.build(List.of(
                e("2026-03-05", "ADVANCE_RETURNED", "OUT", "2000"),
                e("2026-03-01", "ADVANCE_DISBURSED", "IN", "10000"),
                e("2026-03-03", "SETTLED_FROM_ADVANCE", "MEMO", "8000"),
                e("2026-03-10", "REIMBURSEMENT_PAID", "IN", "500")), null, null, "INR");

        assertThat(r.entries()).extracting(Entry::runningBalance).extracting(BigDecimal::toPlainString)
                .containsExactly("10000", "2000", "0", "0");
        assertThat(r.totalIn()).isEqualByComparingTo("10500");
        assertThat(r.totalAdvanceReceived()).isEqualByComparingTo("10000");
        assertThat(r.totalReimbursed()).isEqualByComparingTo("500");
        assertThat(r.totalOut()).isEqualByComparingTo("2000");
        assertThat(r.totalSettledFromAdvance()).isEqualByComparingTo("8000");
        assertThat(r.closingBalance()).isEqualByComparingTo("0");
    }

    @Test
    void salaryDeduction_reducesOutstanding_likeCashReturned() {
        EmployeeLedgerResponse r = EmployeeLedgerServiceImpl.build(List.of(
                e("2026-03-01", "ADVANCE_DISBURSED", "IN", "5000"),
                e("2026-03-02", "SALARY_DEDUCTION", "OUT", "1500")), null, null, "INR");
        assertThat(r.closingBalance()).isEqualByComparingTo("3500");
    }

    /** A reimbursement of a report also settled from an advance names that advance; without one it names nothing. */
    @Test
    void withAdvance_namesTheAdvance_forExcessReimbursement() {
        com.expense_management_service.entity.CashAdvance a1 = org.mockito.Mockito.mock(com.expense_management_service.entity.CashAdvance.class);
        com.expense_management_service.entity.CashAdvance a2 = org.mockito.Mockito.mock(com.expense_management_service.entity.CashAdvance.class);
        UUID id1 = UUID.randomUUID();
        org.mockito.Mockito.when(a1.getAdvanceNumber()).thenReturn("CA-001");
        org.mockito.Mockito.when(a1.getAdvanceId()).thenReturn(id1);
        org.mockito.Mockito.when(a1.getTitle()).thenReturn("Client visit");
        org.mockito.Mockito.when(a2.getAdvanceNumber()).thenReturn("CA-002");
        org.mockito.Mockito.when(a2.getTitle()).thenReturn("Client visit 2");
        Entry paid = e("2026-03-10", "REIMBURSEMENT_PAID", "IN", "90.65");

        Entry excess = EmployeeLedgerServiceImpl.withAdvance(paid, List.of(a1, a2));
        assertThat(excess.relatedReference()).isEqualTo("CA-001, CA-002");
        assertThat(excess.relatedTitle()).isEqualTo("Client visit, Client visit 2");
        assertThat(excess.relatedLinkType()).isEqualTo("ADVANCE");
        assertThat(excess.relatedLinkId()).isEqualTo(id1);
        assertThat(EmployeeLedgerServiceImpl.withAdvance(paid, null).relatedReference()).isNull();

        // The related record survives the balance pass.
        EmployeeLedgerResponse r = EmployeeLedgerServiceImpl.build(List.of(excess), null, null, "INR");
        assertThat(r.entries().get(0).relatedReference()).isEqualTo("CA-001, CA-002");
    }

    /**
     * Regression: some tokens carry no employee_id claim. My Ledger must then be empty, never everyone's ledger.
     * The service is built without an EntityManager, so any database query here would throw.
     */
    @Test
    void myLedger_withoutEmployeeId_isEmpty_andRunsNoQuery() {
        com.expense_management_service.security.CurrentUserService users =
                org.mockito.Mockito.mock(com.expense_management_service.security.CurrentUserService.class);
        EmployeeLedgerServiceImpl service = new EmployeeLedgerServiceImpl(users,
                org.mockito.Mockito.mock(com.expense_management_service.repository.EmployeeCacheRepository.class));

        for (String missing : new String[]{null, "", "  "}) {
            org.mockito.Mockito.when(users.getEmployeeId()).thenReturn(missing);
            EmployeeLedgerResponse r = service.myLedger(null, null);
            assertThat(r.entries()).isEmpty();
            assertThat(r.closingBalance()).isEqualByComparingTo("0");
        }
    }

    @Test
    void dateRange_movesEarlierLinesIntoOpening_andDropsLaterLines() {
        EmployeeLedgerResponse r = EmployeeLedgerServiceImpl.build(List.of(
                e("2026-01-15", "ADVANCE_DISBURSED", "IN", "10000"),
                e("2026-02-10", "ADVANCE_RETURNED", "OUT", "3000"),
                e("2026-02-20", "SETTLED_FROM_ADVANCE", "MEMO", "4000"),
                e("2026-02-25", "REIMBURSEMENT_PAID", "IN", "700"),
                e("2026-04-01", "ADVANCE_DISBURSED", "IN", "999")),
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 31), "INR");

        assertThat(r.openingBalance()).isEqualByComparingTo("10000");
        assertThat(r.entries()).hasSize(3);
        assertThat(r.closingBalance()).isEqualByComparingTo("3000");
        // opening + advance received - settled - returned = closing
        assertThat(r.openingBalance().add(r.totalAdvanceReceived()).subtract(r.totalSettledFromAdvance()).subtract(r.totalOut()))
                .isEqualByComparingTo(r.closingBalance());
    }
}
