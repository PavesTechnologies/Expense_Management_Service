package com.expense_management_service.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Finalizes a reviewed receipt into a real expense line item.
 * <p>
 * If {@code lineItemId} is provided, the receipt is linked to that existing line item instead of
 * creating a new one (manual-entry-first flow) — the response then reports whether its amount
 * differs from what OCR extracted. Otherwise a new line item is created from whichever of these
 * fields are supplied, falling back to the receipt's latest OCR result for anything left null.
 * {@code categoryId} is always employee-supplied — OCR never determines it. Constraints only apply to
 * supplied (non-null) values.
 */
public record ReceiptConfirmRequest(
        UUID lineItemId,
        UUID categoryId,
        // No @PastOrPresent here: the expense date is checked by ExpenseDatePolicy when the line is created,
        // the same check a manually entered line gets, so both paths give the same answer and message.
        LocalDate expenseDate,
        String merchantName,
        String description,
        @DecimalMin(value = "0.01") BigDecimal amount,
        UUID currencyId,
        @PositiveOrZero BigDecimal taxAmount,
        UUID costCenterId,
        UUID projectId,
        Boolean clientBillable,
        /** Explicit tax code for the new line; null = the category's mapping on the expense date. */
        UUID taxCodeId,
        @Size(max = 500) String taxOverrideReason,
        /** RMS client for a client-billable new line — see {@code ExpenseLineItemRequest.clientId}. */
        UUID clientId,
        /** See {@code ExpenseLineItemRequest.allocationReason}. */
        @Size(max = 500) String allocationReason,
        /**
         * How the employee paid for the new line. Without it the line is saved with no payment method, and the report
         * cannot be submitted. Ignored when the receipt is linked to an existing line.
         */
        com.expense_management_service.enums.EmployeePaymentMethod employeePaymentMethod,
        /** See {@code ExpenseLineItemRequest.corporateCardId}. Ignored when the receipt is linked to an existing line. */
        UUID corporateCardId
) {
    /** The shape before the corporate card was added. */
    public ReceiptConfirmRequest(UUID lineItemId, UUID categoryId, LocalDate expenseDate, String merchantName,
                                 String description, BigDecimal amount, UUID currencyId, BigDecimal taxAmount,
                                 UUID costCenterId, UUID projectId, Boolean clientBillable, UUID taxCodeId,
                                 String taxOverrideReason, UUID clientId, String allocationReason,
                                 com.expense_management_service.enums.EmployeePaymentMethod employeePaymentMethod) {
        this(lineItemId, categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount,
                costCenterId, projectId, clientBillable, taxCodeId, taxOverrideReason, clientId, allocationReason,
                employeePaymentMethod, null);
    }

    public ReceiptConfirmRequest(UUID lineItemId, UUID categoryId, LocalDate expenseDate, String merchantName,
                                 String description, BigDecimal amount, UUID currencyId, BigDecimal taxAmount,
                                 UUID costCenterId, UUID projectId, Boolean clientBillable, UUID taxCodeId,
                                 String taxOverrideReason, UUID clientId) {
        this(lineItemId, categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount,
                costCenterId, projectId, clientBillable, taxCodeId, taxOverrideReason, clientId, null);
    }

    /** The shape before the employee payment method was added. */
    public ReceiptConfirmRequest(UUID lineItemId, UUID categoryId, LocalDate expenseDate, String merchantName,
                                 String description, BigDecimal amount, UUID currencyId, BigDecimal taxAmount,
                                 UUID costCenterId, UUID projectId, Boolean clientBillable, UUID taxCodeId,
                                 String taxOverrideReason, UUID clientId, String allocationReason) {
        this(lineItemId, categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount,
                costCenterId, projectId, clientBillable, taxCodeId, taxOverrideReason, clientId, allocationReason, null);
    }

    /** Pre-client-selection shape. */
    public ReceiptConfirmRequest(UUID lineItemId, UUID categoryId, LocalDate expenseDate, String merchantName,
                                 String description, BigDecimal amount, UUID currencyId, BigDecimal taxAmount,
                                 UUID costCenterId, UUID projectId, Boolean clientBillable, UUID taxCodeId,
                                 String taxOverrideReason) {
        this(lineItemId, categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount,
                costCenterId, projectId, clientBillable, taxCodeId, taxOverrideReason, null);
    }

    /** Pre-tax-code shape. */
    public ReceiptConfirmRequest(UUID lineItemId, UUID categoryId, LocalDate expenseDate, String merchantName,
                                 String description, BigDecimal amount, UUID currencyId, BigDecimal taxAmount,
                                 UUID costCenterId, UUID projectId, Boolean clientBillable) {
        this(lineItemId, categoryId, expenseDate, merchantName, description, amount, currencyId, taxAmount,
                costCenterId, projectId, clientBillable, null, null, null);
    }
}
