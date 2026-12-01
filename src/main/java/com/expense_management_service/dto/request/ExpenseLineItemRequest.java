package com.expense_management_service.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Request to add/edit an expense line item under a Draft (or Policy-Rejected/Query-Raised)
 * expense report. {@code reportId} is deliberately absent — the parent report is taken from
 * the path, never the body, so a line item can never be attached to a report the caller
 * doesn't own by mismatching path/body identifiers.
 * <p>
 * {@code costCenterId} and {@code projectId} are both optional — a line item may inherit
 * the report's default cost center and may not belong to any project. A client-billable line
 * item needs {@code clientId}, {@code projectId}, or both.
 * <p>
 * {@code amount} is the total amount exactly as printed on the receipt (inclusive of any
 * VAT/GST); {@code taxAmount} is the VAT/GST portion of it, entered exactly as printed —
 * the service never derives it from a percentage. A {@code null} taxAmount is treated as
 * zero. The server derives {@code netAmount = amount - taxAmount}; it is not accepted here.
 */
public record ExpenseLineItemRequest(
        @NotNull UUID categoryId,
        @NotNull LocalDate expenseDate,
        @Size(max = 255) String merchantName,
        String description,
        @NotNull @Positive BigDecimal amount,
        @NotNull UUID currencyId,
        @PositiveOrZero BigDecimal taxAmount,
        UUID costCenterId,
        UUID projectId,
        Boolean clientBillable,
        /** Explicit tax code; null = the category's mapping on the expense date. */
        UUID taxCodeId,
        /** Why the entered tax differs from the tax code's calculation; required at submission when it does. */
        @Size(max = 500) String taxOverrideReason,
        /**
         * RMS client UUID the employee selected for a client-billable line item (from
         * {@code GET /xms/clients}). Ignored when {@code clientBillable} is not true. When null,
         * the client is derived from {@code projectId}'s PMS project instead.
         */
        UUID clientId,
        /**
         * Why the expense is charged to a cost center outside the employee's home department.
         * Optional on save; required at submission when the line (or its split) is cross-department.
         */
        @Size(max = 500) String allocationReason,
        /** How the employee originally paid. Required before the report is submitted (Stage 1, S1-11); null only on older clients. */
        com.expense_management_service.enums.EmployeePaymentMethod employeePaymentMethod,
        /**
         * The corporate card used when {@code employeePaymentMethod} is COMPANY_CARD; ignored otherwise. Null picks the
         * card automatically when the report owner held exactly one on the expense date.
         */
        UUID corporateCardId
) {
    /** Shape before the corporate card was added: the card is picked automatically for a COMPANY_CARD line. */
    public ExpenseLineItemRequest(UUID categoryId, LocalDate expenseDate, String merchantName, String description,
                                  BigDecimal amount, UUID currencyId, BigDecimal taxAmount, UUID costCenterId,
                                  UUID projectId, Boolean clientBillable, UUID taxCodeId, String taxOverrideReason,
                                  UUID clientId, String allocationReason,
                                  com.expense_management_service.enums.EmployeePaymentMethod employeePaymentMethod) {
        this(categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount, costCenterId,
                projectId, clientBillable, taxCodeId, taxOverrideReason, clientId, allocationReason, employeePaymentMethod, null);
    }

    /** Shape before the employee payment method was added: the line carries no payment method (null). */
    public ExpenseLineItemRequest(UUID categoryId, LocalDate expenseDate, String merchantName, String description,
                                  BigDecimal amount, UUID currencyId, BigDecimal taxAmount, UUID costCenterId,
                                  UUID projectId, Boolean clientBillable, UUID taxCodeId, String taxOverrideReason,
                                  UUID clientId, String allocationReason) {
        this(categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount, costCenterId,
                projectId, clientBillable, taxCodeId, taxOverrideReason, clientId, allocationReason, null, null);
    }

    public ExpenseLineItemRequest(UUID categoryId, LocalDate expenseDate, String merchantName, String description,
                                  BigDecimal amount, UUID currencyId, BigDecimal taxAmount, UUID costCenterId,
                                  UUID projectId, Boolean clientBillable, UUID taxCodeId, String taxOverrideReason,
                                  UUID clientId) {
        this(categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount, costCenterId,
                projectId, clientBillable, taxCodeId, taxOverrideReason, clientId, null);
    }

    /** Pre-client-selection shape: a billable line item's client is derived from its project. */
    public ExpenseLineItemRequest(UUID categoryId, LocalDate expenseDate, String merchantName, String description,
                                  BigDecimal amount, UUID currencyId, BigDecimal taxAmount, UUID costCenterId,
                                  UUID projectId, Boolean clientBillable, UUID taxCodeId, String taxOverrideReason) {
        this(categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount, costCenterId,
                projectId, clientBillable, taxCodeId, taxOverrideReason, null, null);
    }

    /** Pre-tax-code shape: {@code taxAmount} is compared with the calculation for the category's code. */
    public ExpenseLineItemRequest(UUID categoryId, LocalDate expenseDate, String merchantName, String description,
                                  BigDecimal amount, UUID currencyId, BigDecimal taxAmount, UUID costCenterId,
                                  UUID projectId, Boolean clientBillable) {
        this(categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount, costCenterId,
                projectId, clientBillable, null, null, null, null);
    }
}
