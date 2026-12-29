package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record SupplementaryClaimItemResponse(
        UUID claimItemId,
        LocalDate expenseDate,
        UUID categoryId,
        String merchantName,
        String description,
        BigDecimal amount,
        String currencyCode,
        String employeePaymentMethod,
        String notes,
        List<SupplementaryReceiptResponse> receipts,
        // Tax, as on a report line item.
        UUID taxCodeId,
        String taxCode,
        BigDecimal taxRatePercent,
        BigDecimal calculatedTaxAmount,
        BigDecimal taxAmount,
        BigDecimal netAmount,
        String taxSource,
        String taxOverrideReason,
        BigDecimal recoverableTaxAmount,
        String supplierGstin,
        String invoiceNumber,
        // Client billing.
        Boolean clientBillable,
        UUID projectId,
        UUID clientId,
        String clientName
) {
}
