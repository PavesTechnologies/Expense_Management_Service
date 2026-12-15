package com.expense_management_service.service;

import com.expense_management_service.dto.response.EmployeeLedgerResponse;

import java.time.LocalDate;

/** Read-only money ledgers: every cash movement between the company and its employees. */
public interface EmployeeLedgerService {

    /**
     * The caller's ledger between {@code from} and {@code to} (both inclusive, either may be null for open-ended).
     * Movements before {@code from} are summed into the opening balance.
     */
    EmployeeLedgerResponse myLedger(LocalDate from, LocalDate to);

    /**
     * Finance's ledger: the same lines for every employee, or for one when {@code employeeId} is given, with who
     * recorded each payment. Same date rules as {@link #myLedger}.
     */
    EmployeeLedgerResponse teamLedger(LocalDate from, LocalDate to, String employeeId);
}
