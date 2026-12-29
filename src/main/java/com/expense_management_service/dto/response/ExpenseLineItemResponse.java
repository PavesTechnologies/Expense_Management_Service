package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record ExpenseLineItemResponse(
        UUID lineItemId,
        UUID reportId,
        String reportNumber,
        String reportStatus,
        UUID categoryId,
        String categoryName,
        boolean categoryActive,
        boolean receiptRequired,
        BigDecimal categoryMaxLimit,
        LocalDate expenseDate,
        String merchantName,
        String description,
        BigDecimal amount,
        UUID currencyId,
        String currencyCode,
        BigDecimal exchangeRate,
        BigDecimal baseAmount,
        /** ISO code of the currency {@code baseAmount} is denominated in — the Organization Base Currency, not the report's own currency. */
        String baseCurrencyCode,
        BigDecimal taxAmount,
        BigDecimal netAmount,
        UUID costCenterId,
        String costCenterName,
        UUID projectId,
        String projectName,
        /** Frozen at submission time — see {@code ExpenseLineItem.resolvedClientId}'s javadoc. Null for non-billable line items. */
        UUID resolvedClientId,
        String resolvedClientName,
        Boolean clientBillable,
        String lineStatus,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        List<PolicyWarningResponse> policyWarnings,
        /** The tax snapshot (code, components, source, status); null only for hand-built test fixtures. */
        LineTaxResponse tax,
        /** Why the expense is charged outside the employee's home department; null when not given. */
        String allocationReason,
        /** How the employee paid for this line (CASH, PERSONAL_CARD, UPI, COMPANY_CARD, OTHER); null when not given. */
        com.expense_management_service.enums.EmployeePaymentMethod employeePaymentMethod,
        /** The corporate card used on a COMPANY_CARD line; null otherwise. */
        UUID corporateCardId,
        /** "HDFC Bank VISA •••• 4321 (Travel Pool Card 2)"; null when no card. Never more than the last 4 digits. */
        String corporateCardLabel
) {
    /** Shape before the corporate card was added. */
    public ExpenseLineItemResponse(UUID lineItemId, UUID reportId, String reportNumber, String reportStatus,
                                   UUID categoryId, String categoryName, boolean categoryActive, boolean receiptRequired,
                                   BigDecimal categoryMaxLimit, LocalDate expenseDate, String merchantName,
                                   String description, BigDecimal amount, UUID currencyId, String currencyCode,
                                   BigDecimal exchangeRate, BigDecimal baseAmount, String baseCurrencyCode,
                                   BigDecimal taxAmount, BigDecimal netAmount, UUID costCenterId, String costCenterName,
                                   UUID projectId, String projectName, UUID resolvedClientId, String resolvedClientName,
                                   Boolean clientBillable, String lineStatus, LocalDateTime createdAt,
                                   LocalDateTime updatedAt, List<PolicyWarningResponse> policyWarnings,
                                   LineTaxResponse tax, String allocationReason,
                                   com.expense_management_service.enums.EmployeePaymentMethod employeePaymentMethod) {
        this(lineItemId, reportId, reportNumber, reportStatus, categoryId, categoryName, categoryActive, receiptRequired,
                categoryMaxLimit, expenseDate, merchantName, description, amount, currencyId, currencyCode, exchangeRate,
                baseAmount, baseCurrencyCode, taxAmount, netAmount, costCenterId, costCenterName, projectId, projectName,
                resolvedClientId, resolvedClientName, clientBillable, lineStatus, createdAt, updatedAt, policyWarnings,
                tax, allocationReason, employeePaymentMethod, null, null);
    }

    public ExpenseLineItemResponse(UUID lineItemId, UUID reportId, String reportNumber, String reportStatus,
                                   UUID categoryId, String categoryName, boolean categoryActive, boolean receiptRequired,
                                   BigDecimal categoryMaxLimit, LocalDate expenseDate, String merchantName,
                                   String description, BigDecimal amount, UUID currencyId, String currencyCode,
                                   BigDecimal exchangeRate, BigDecimal baseAmount, String baseCurrencyCode,
                                   BigDecimal taxAmount, BigDecimal netAmount, UUID costCenterId, String costCenterName,
                                   UUID projectId, String projectName, UUID resolvedClientId, String resolvedClientName,
                                   Boolean clientBillable, String lineStatus, LocalDateTime createdAt,
                                   LocalDateTime updatedAt, List<PolicyWarningResponse> policyWarnings,
                                   LineTaxResponse tax) {
        this(lineItemId, reportId, reportNumber, reportStatus, categoryId, categoryName, categoryActive, receiptRequired,
                categoryMaxLimit, expenseDate, merchantName, description, amount, currencyId, currencyCode, exchangeRate,
                baseAmount, baseCurrencyCode, taxAmount, netAmount, costCenterId, costCenterName, projectId, projectName,
                resolvedClientId, resolvedClientName, clientBillable, lineStatus, createdAt, updatedAt, policyWarnings,
                tax, null, null);
    }
}
