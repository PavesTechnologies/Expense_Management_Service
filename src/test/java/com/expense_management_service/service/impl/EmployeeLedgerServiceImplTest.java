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

    private static Entry e(String date, String direction, String amount) {
        return EmployeeLedgerServiceImpl.entry(LocalDateTime.parse(date + "T10:00:00"), "T", direction, "REF", "d",
                new BigDecimal(amount), "ADVANCE", UUID.randomUUID(), "EMP-1", null);
    }

    @Test
    void runningBalance_addsIn_subtractsOut_andIgnoresMemo() {
        EmployeeLedgerResponse r = EmployeeLedgerServiceImpl.build(List.of(
                e("2026-03-05", "OUT", "2000"),
                e("2026-03-01", "IN", "10000"),
                e("2026-03-03", "MEMO", "6000"),
                e("2026-03-10", "IN", "500")), null, null, "INR");

        assertThat(r.entries()).extracting(Entry::runningBalance).extracting(BigDecimal::toPlainString)
                .containsExactly("10000", "10000", "8000", "8500");
        assertThat(r.totalIn()).isEqualByComparingTo("10500");
        assertThat(r.totalOut()).isEqualByComparingTo("2000");
        assertThat(r.totalSettledFromAdvance()).isEqualByComparingTo("6000");
        assertThat(r.closingBalance()).isEqualByComparingTo("8500");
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
                e("2026-01-15", "IN", "10000"),
                e("2026-02-10", "OUT", "3000"),
                e("2026-04-01", "IN", "999")),
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 31), "INR");

        assertThat(r.openingBalance()).isEqualByComparingTo("10000");
        assertThat(r.entries()).hasSize(1);
        assertThat(r.closingBalance()).isEqualByComparingTo("7000");
        // opening + in - out = closing
        assertThat(r.openingBalance().add(r.totalIn()).subtract(r.totalOut())).isEqualByComparingTo(r.closingBalance());
    }
}
