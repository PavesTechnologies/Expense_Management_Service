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
 * <p>Read as an employee advance account. Debit ({@code amountIn}): money paid to the employee (advances paid out,
 * reimbursements, late-bill payments). Credit ({@code amountOut}): money paid back (advance cash returned, salary
 * deductions). Settled ({@code memoAmount}): approved bills set off against an advance, no cash moved.
 *
 * <p>The balance is the advance still outstanding: advances paid out less bills settled from them, cash returned and
 * salary deductions. It reaches zero when every advance is fully accounted for. Reimbursements and late bills pay for
 * bills the employee already paid for, so they are listed as debits but leave the balance unchanged.
 *
 * <p>Totals: {@code totalIn} = all debits = {@code totalAdvanceReceived} + {@code totalReimbursed}. So
 * opening + totalAdvanceReceived - totalSettledFromAdvance - totalOut = closing.
 *
 * <p>{@code advances}: for each advance paid out, what is being done with its remaining balance (carried forward,
 * salary deduction scheduled), read from the advance and its deduction plan. These are not ledger lines and do not
 * change any balance above; a page uses them to say how a balance is being cleared.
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
        List<Entry> entries,
        BigDecimal totalAdvanceReceived,
        BigDecimal totalReimbursed,
        List<AdvanceStatus> advances
) {

    /** A ledger without advance statuses. */
    public EmployeeLedgerResponse(String currencyCode, LocalDate from, LocalDate to, BigDecimal openingBalance,
                                  BigDecimal totalIn, BigDecimal totalOut, BigDecimal totalSettledFromAdvance,
                                  BigDecimal closingBalance, List<Entry> entries, BigDecimal totalAdvanceReceived,
                                  BigDecimal totalReimbursed) {
        this(currencyCode, from, to, openingBalance, totalIn, totalOut, totalSettledFromAdvance, closingBalance, entries,
                totalAdvanceReceived, totalReimbursed, List.of());
    }

    /** The same ledger with these advance statuses. */
    public EmployeeLedgerResponse withAdvances(List<AdvanceStatus> statuses) {
        return new EmployeeLedgerResponse(currencyCode, from, to, openingBalance, totalIn, totalOut, totalSettledFromAdvance,
                closingBalance, entries, totalAdvanceReceived, totalReimbursed, statuses == null ? List.of() : statuses);
    }

    /**
     * What is being done with one advance's remaining balance.
     *
     * @param reference        the advance number, as on its ledger lines
     * @param outstanding      the advance's balance still to be accounted for (the advance record's own figure)
     * @param carriedIn        balance brought in from earlier advances
     * @param carriedOut       balance this advance has carried forward (moved off it), including any still held
     * @param carryForwardHeld part of {@code carriedOut} held for the employee's next advance, not taken in yet
     * @param deductions       salary deductions still to come on this advance: plan instalments not yet deducted and
     *                         deduction requests sent to payroll but not confirmed
     */
    public record AdvanceStatus(
            String reference,
            UUID advanceId,
            String employeeId,
            String status,
            BigDecimal outstanding,
            BigDecimal carriedIn,
            BigDecimal carriedOut,
            BigDecimal carryForwardHeld,
            List<Deduction> deductions
    ) {
    }

    /**
     * One salary deduction still to come.
     *
     * @param payrollMonth yyyy-MM
     * @param status       SCHEDULED (planned), REQUESTED (sent to payroll) or SHORT/FAILED (to be taken again)
     */
    public record Deduction(String payrollMonth, BigDecimal amount, String status) {
    }

    /**
     * One ledger line.
     *
     * @param type         ADVANCE_DISBURSED, REIMBURSEMENT_PAID, LATE_BILL_PAID, ADVANCE_RETURNED, SALARY_DEDUCTION or
     *                     SETTLED_FROM_ADVANCE
     * @param direction    IN (debit: paid to the employee), OUT (credit: paid back by the employee) or MEMO (settled
     *                     from an advance, no cash moved)
     * @param runningBalance the advance still outstanding after this line
     * @param title        title of the record the line belongs to (the advance, report or late bill's report), when known
     * @param linkType     ADVANCE, REPORT or CLAIM: what {@code linkId} opens
     * @param employeeId   whose money it is
     * @param employeeName that employee's name, when known
     * @param processedBy  name (or ID, when the name is unknown) of the person who recorded the payment, when recorded
     * @param processedById employee ID of that person, so a page can tell "processed by you" without comparing names
     * @param relatedReference the other record the money belongs with: for bills settled from an advance, the advance;
     *                     for a reimbursement, the advance the report was settled against when the payment is the excess
     *                     over it (null for a direct expense); for a late bill, the original report
     * @param relatedTitle the title (trip or purpose) of that record, when it has one
     * @param relatedLinkType ADVANCE or REPORT: what {@code relatedLinkId} opens
     */
    public record Entry(
            LocalDateTime date,
            String type,
            String direction,
            String reference,
            String title,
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
            String processedById,
            String relatedReference,
            String relatedTitle,
            String relatedLinkType,
            UUID relatedLinkId
    ) {
    }
}
