package com.expense_management_service.dto.request;

import com.expense_management_service.enums.EmployeePaymentMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One missing expense on a supplementary claim, with the same fields as a report line item except cost center and
 * currency, which are the original report's. The currency is the claim's currency, so it is not sent.
 *
 * <p>Tax works as on a line item: {@code taxCodeId} null = the category's code on the expense date; {@code taxAmount}
 * null = take the calculation, otherwise the tax the receipt shows (a reason is needed when it differs beyond rounding).
 */
public record SupplementaryClaimItemRequest(
        @NotNull LocalDate expenseDate,
        @NotNull UUID categoryId,
        @Size(max = 255) String merchantName,
        @Size(max = 500) String description,
        @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
        EmployeePaymentMethod employeePaymentMethod,
        @Size(max = 500) String notes,
        @PositiveOrZero BigDecimal taxAmount,
        UUID taxCodeId,
        @Size(max = 500) String taxOverrideReason,
        @Size(max = 20) String supplierGstin,
        @Size(max = 60) String invoiceNumber,
        Boolean clientBillable,
        UUID clientId,
        UUID projectId
) {
    /** An expense without tax or client details (the category's tax code is applied, not client billable). */
    public SupplementaryClaimItemRequest(LocalDate expenseDate, UUID categoryId, String merchantName, String description,
                                         BigDecimal amount, EmployeePaymentMethod employeePaymentMethod, String notes) {
        this(expenseDate, categoryId, merchantName, description, amount, employeePaymentMethod, notes,
                null, null, null, null, null, null, null, null);
    }
}
