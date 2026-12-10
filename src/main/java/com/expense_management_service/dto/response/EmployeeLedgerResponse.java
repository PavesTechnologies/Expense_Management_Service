package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A money ledger: every movement of cash between the company and employees, oldest first, with a running balance.
 * Used for one employee's own ledger and for Finance's ledger of all employees.
 *
 * <p>The balance is the net cash paid to employees: money in to the employee (advances paid out, reimbursements paid,
 * late-bill payments) less money back from them (advance cash returned, salary deductions). Bills settled from an
 * advance move no cash, so they are memo lines: shown, with their amount in {@code memoAmount}, but they do not change
 * the balance.
 */
public record EmployeeLedgerResponse(
        String currencyCode,
        LocalDate from,
        LocalDate to,
        BigDecimal openingBalance,
        BigDecimal totalIn,
        BigDecimal totalOut,
        BigDecimal totalSettledFromAdvance,
        BigDecimal closingBalance,
        List<Entry> entries
) {

    /**
     * One ledger line.
     *
     * @param type         ADVANCE_DISBURSED, REIMBURSEMENT_PAID, LATE_BILL_PAID, ADVANCE_RETURNED, SALARY_DEDUCTION or
     *                     SETTLED_FROM_ADVANCE
     * @param direction    IN (paid to the employee), OUT (paid back by the employee) or MEMO
     * @param linkType     ADVANCE, REPORT or CLAIM: what {@code linkId} opens
     * @param employeeId   whose money it is
     * @param employeeName that employee's name, when known
     * @param processedBy  name (or ID, when the name is unknown) of the person who recorded the payment, when recorded
     * @param processedById employee ID of that person, so a page can tell "processed by you" without comparing names
     */
    public record Entry(
            LocalDateTime date,
            String type,
            String direction,
            String reference,
            String description,
            BigDecimal amountIn,
            BigDecimal amountOut,
            BigDecimal memoAmount,
            BigDecimal runningBalance,
            String linkType,
            UUID linkId,
            String employeeId,
            String employeeName,
            String processedBy,
            String processedById
    ) {
    }
}
