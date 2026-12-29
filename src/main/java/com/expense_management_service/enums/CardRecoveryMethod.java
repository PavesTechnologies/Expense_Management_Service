package com.expense_management_service.enums;

/** How card overspend (spend above the card request's approved limit) was settled. Card-only: never a cash advance repayment. */
public enum CardRecoveryMethod {
    /** Deducted from the employee's salary through payroll. */
    SALARY_DEDUCTION,
    /** The employee paid the company back (cash, bank transfer, UPI). */
    EMPLOYEE_REPAYMENT,
    /** Finance accepted the overspend as a company expense (no money moves); a reason is required. */
    OVERSPEND_APPROVED
}
