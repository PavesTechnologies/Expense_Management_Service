package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.ExpenseLineItemRequest;
import com.expense_management_service.dto.request.ReceiptConfirmRequest;
import com.expense_management_service.dto.response.ExpenseLineItemResponse;
import com.expense_management_service.dto.response.ReceiptConfirmResponse;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.entity.Currency;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.Receipt;
import com.expense_management_service.entity.ReceiptOcr;
import com.expense_management_service.entity.TaxCode;
import com.expense_management_service.enums.TaxTreatment;
import com.expense_management_service.enums.TaxType;
import com.expense_management_service.enums.OcrStatus;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ReceiptOcrRepository;
import com.expense_management_service.repository.ReceiptRepository;
import com.expense_management_service.security.CurrentUser;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.security.RoleConstants;
import com.expense_management_service.service.ExpenseLineItemService;
import com.expense_management_service.service.TaxCalculationService;
import com.expense_management_service.service.TaxSnapshotService;
import com.expense_management_service.service.ReceiptConfirmationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link ReceiptConfirmationService} implementation. Reuses {@code ExpenseLineItemService.create}
 * for actual line item creation rather than duplicating its validation, currency-conversion, and
 * policy-evaluation logic — this class only merges OCR + employee-supplied data into the request
 * shape that service already expects, and links the receipt to the result afterward.
 */
@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class ReceiptConfirmationServiceImpl implements ReceiptConfirmationService {

    /** A claimed amount within a cent of the receipt total is a rounding difference, not a mismatch. */
    private static final BigDecimal AMOUNT_TOLERANCE = new BigDecimal("0.01");

    private final ReceiptRepository receiptRepository;
    private final ReceiptOcrRepository receiptOcrRepository;
    private final ExpenseLineItemRepository expenseLineItemRepository;
    private final ExpenseLineItemService expenseLineItemService;
    private final CurrencyRepository currencyRepository;
    private final CurrentUserService currentUserService;
    private final TaxSnapshotService taxSnapshotService;
    private final AuditLogRepository auditLogRepository;
    private final TaxCalculationService taxCalculationService;
    private final ReceiptReuseGuard receiptReuseGuard;

    /** OCR's tax and a code's inclusive tax on the same amount within this are the same rate (rounding on the bill). */
    private static final BigDecimal RATE_MATCH_TOLERANCE = new BigDecimal("1.00");
    /** The form's preview and the server's calculation can differ by a component's rounding. */
    private static final BigDecimal ASSUMED_TAX_TOLERANCE = new BigDecimal("0.02");

    @Override
    public ReceiptConfirmResponse confirm(UUID receiptId, ReceiptConfirmRequest request) {
        Receipt receipt = findReceipt(receiptId);
        assertOwnerOrAdmin(receipt.getEmployeeId());
        if (Receipt.ATTACHMENT_LATE.equals(receipt.getAttachmentKind())) {
            throw new BusinessRuleViolationException("A late receipt is already attached to its expense and can't be confirmed as a new one.");
        }

        // The same receipt file can't become a second expense: not on this report, another claim, or a supplementary claim.
        receiptReuseGuard.assertFileNotUsedElsewhere(receipt.getFileHash(), receipt.getReceiptId(), request.lineItemId(), receipt.getReport());

        Optional<ReceiptOcr> latestOcr = receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId)
                .filter(ocr -> ocr.getProcessingStatus() == OcrStatus.OCR_COMPLETED);

        ReceiptConfirmResponse response = request.lineItemId() != null
                ? attachToExistingLineItem(receipt, request, latestOcr)
                : createNewLineItem(receipt, request, latestOcr);

        receipt.setOcrStatus(OcrStatus.VERIFIED.name());
        receiptRepository.save(receipt);
        return response;
    }

    private ReceiptConfirmResponse createNewLineItem(Receipt receipt, ReceiptConfirmRequest request, Optional<ReceiptOcr> latestOcr) {
        if (request.categoryId() == null) {
            throw new IllegalArgumentException("categoryId is required to create a new line item — OCR never determines category");
        }
        BigDecimal amount = firstNonNull(request.amount(), latestOcr.map(ReceiptOcr::getAmount).orElse(null));
        if (amount == null) {
            throw new IllegalArgumentException("amount is required — OCR did not extract one and none was supplied");
        }
        LocalDate expenseDate = firstNonNull(request.expenseDate(), latestOcr.map(ReceiptOcr::getReceiptDate).orElse(null));
        if (expenseDate == null) {
            throw new IllegalArgumentException("expenseDate is required — OCR did not extract one and none was supplied");
        }
        String merchantName = firstNonNull(request.merchantName(), latestOcr.map(ReceiptOcr::getMerchantName).orElse(null));
        BigDecimal ocrTax = latestOcr.map(ReceiptOcr::getTaxAmount).orElse(null);
        BigDecimal taxAmount = firstNonNull(request.taxAmount(), ocrTax);
        // The bill showed no tax, yet the form sent the category's own calculation (saved before its tax code
        // was settled): that is an assumed rate, not the bill's tax. Drop it, so the bill decides (no tax -> 0%).
        if (latestOcr.isPresent() && ocrTax == null && isCategoryRateAssumed(request, amount, expenseDate)) {
            taxAmount = null;
        }
        UUID currencyId = resolveCurrencyId(request.currencyId(), latestOcr.map(ReceiptOcr::getCurrencyCode).orElse(null));

        BigDecimal extractedAmount = latestOcr.map(ReceiptOcr::getAmount).orElse(null);
        boolean amountMismatch = isAmountMismatch(amount, extractedAmount, currencyId, latestOcr);
        if (amountMismatch && amount.compareTo(extractedAmount) > 0 && !hasText(request.description())) {
            throw new BusinessRuleViolationException("The receipt total is " + extractedAmount.toPlainString()
                    + " but " + amount.toPlainString() + " was entered. Claim no more than the receipt shows, "
                    + "or add a description explaining the difference.");
        }

        ExpenseLineItemRequest lineItemRequest = new ExpenseLineItemRequest(
                request.categoryId(), expenseDate, merchantName, request.description(), amount, currencyId,
                taxAmount, request.costCenterId(), request.projectId(), request.clientBillable(),
                scannedTaxCodeId(request.taxCodeId(), request.categoryId(), amount, taxAmount, expenseDate),
                request.taxOverrideReason(), request.clientId(), request.allocationReason(),
                request.employeePaymentMethod(), request.corporateCardId());

        ExpenseLineItemResponse created = expenseLineItemService.create(receipt.getReport().getReportId(), lineItemRequest);
        markCreatedByOcr(created.lineItemId(), latestOcr.isPresent());
        linkReceiptToLineItem(receipt, created.lineItemId());
        // The line was policy-checked inside create(), before this receipt was linked: check it again so a
        // receipt-required category is not left BLOCKED for a receipt it now has.
        expenseLineItemService.refreshPolicy(created.lineItemId());
        attachOcrTax(created.lineItemId(), latestOcr);
        if (amountMismatch) {
            auditAmountMismatch(created.lineItemId(), amount, extractedAmount, request.description());
        }

        log.info("Confirmed receipt {} — created line item {} (amountMismatch={})",
                receipt.getReceiptId(), created.lineItemId(), amountMismatch);
        return new ReceiptConfirmResponse(receipt.getReceiptId(), created.lineItemId(), OcrStatus.VERIFIED, amountMismatch,
                amount, extractedAmount);
    }

    /**
     * The claimed amount differs from the receipt total OCR read, beyond a cent of rounding. Only compared when
     * both are in the same currency - a claim entered in another currency than the receipt's can't be checked
     * against its total.
     */
    private boolean isAmountMismatch(BigDecimal amount, BigDecimal extractedAmount, UUID currencyId, Optional<ReceiptOcr> latestOcr) {
        if (extractedAmount == null || extractedAmount.signum() <= 0) {
            return false;
        }
        String ocrCurrency = latestOcr.map(ReceiptOcr::getCurrencyCode).orElse(null);
        if (ocrCurrency != null) {
            Optional<String> lineCurrency = currencyRepository.findById(currencyId).map(Currency::getCurrencyCode);
            if (lineCurrency.isPresent() && !lineCurrency.get().equalsIgnoreCase(ocrCurrency)) {
                return false;
            }
        }
        return amount.subtract(extractedAmount).abs().compareTo(AMOUNT_TOLERANCE) > 0;
    }

    /** Records what the receipt said against what was claimed, so a reviewer can trace the difference. */
    private void auditAmountMismatch(UUID lineItemId, BigDecimal amount, BigDecimal extractedAmount, String description) {
        auditLogRepository.save(AuditLog.builder()
                .entityName("ExpenseLineItem")
                .entityId(lineItemId)
                .action("RECEIPT_AMOUNT_MISMATCH")
                .oldValue("Receipt total " + extractedAmount.toPlainString())
                .newValue("Claimed " + amount.toPlainString())
                .reason(hasText(description) ? description.trim() : null)
                .performedBy(currentUserService.getCurrentUser().employeeId())
                .performedAt(LocalDateTime.now())
                .build());
    }

    /**
     * The tax code for a scanned bill when the employee did not pick one: taken from the bill, never assumed.
     * No tax on the bill -> the zero-rated (EXEMPT) code, so the category's default rate is not applied.
     * Tax on the bill -> the code whose rate gives that tax on this amount (the category's own code first);
     * if none fits, null - the category code with the bill's tax kept as entered.
     */
    UUID scannedTaxCodeId(UUID requested, UUID categoryId, BigDecimal amount, BigDecimal billTax, LocalDate date) {
        if (requested != null) {
            return requested;
        }
        List<TaxCode> codes = taxCalculationService.applicableCodes(date);
        if (billTax == null || billTax.signum() == 0) {
            return codes.stream()
                    .filter(code -> code.getTaxType() == TaxType.EXEMPT)
                    .findFirst()
                    .or(() -> codes.stream().filter(code -> code.getRatePercent() != null && code.getRatePercent().signum() == 0).findFirst())
                    .map(TaxCode::getTaxCodeId)
                    .orElse(null);
        }
        UUID categoryCodeId = categoryId == null ? null
                : taxCalculationService.resolveTaxCode(categoryId, null, date).map(TaxCode::getTaxCodeId).orElse(null);
        return codes.stream()
                .filter(code -> code.getRatePercent() != null && code.getRatePercent().signum() > 0)
                .filter(code -> inclusiveTax(amount, code.getRatePercent()).subtract(billTax).abs().compareTo(RATE_MATCH_TOLERANCE) <= 0)
                .min(Comparator.<TaxCode>comparingInt(code -> code.getTaxCodeId().equals(categoryCodeId) ? 0 : 1)
                        .thenComparing(code -> inclusiveTax(amount, code.getRatePercent()).subtract(billTax).abs()))
                .map(TaxCode::getTaxCodeId)
                .orElse(null);
    }

    /** The request's tax is just the category default's calculation, with no code, or a 0% code, chosen. */
    boolean isCategoryRateAssumed(ReceiptConfirmRequest request, BigDecimal amount, LocalDate date) {
        BigDecimal sent = request.taxAmount();
        if (sent == null || sent.signum() <= 0 || request.categoryId() == null) {
            return false;
        }
        if (request.taxCodeId() != null) {
            boolean zeroRated = taxCalculationService.resolveTaxCode(null, request.taxCodeId(), date)
                    .map(code -> code.getRatePercent() == null || code.getRatePercent().signum() == 0)
                    .orElse(false);
            if (!zeroRated) {
                return false;
            }
        }
        BigDecimal categoryTax = taxCalculationService.calculate(new TaxCalculationService.Input(
                amount, 2, date, request.categoryId(), null, null, TaxTreatment.INCLUSIVE)).taxAmount();
        return categoryTax != null && categoryTax.subtract(sent).abs().compareTo(ASSUMED_TAX_TOLERANCE) <= 0;
    }

    private static BigDecimal inclusiveTax(BigDecimal amount, BigDecimal ratePercent) {
        BigDecimal hundred = BigDecimal.valueOf(100);
        return amount.multiply(ratePercent).divide(hundred.add(ratePercent), 2, RoundingMode.HALF_UP);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private ReceiptConfirmResponse attachToExistingLineItem(Receipt receipt, ReceiptConfirmRequest request, Optional<ReceiptOcr> latestOcr) {
        ExpenseLineItem existing = expenseLineItemRepository.findById(request.lineItemId())
                .orElseThrow(() -> new ResourceNotFoundException("ExpenseLineItem not found with id: " + request.lineItemId()));
        if (!existing.getReport().getReportId().equals(receipt.getReport().getReportId())) {
            throw new IllegalArgumentException("lineItemId does not belong to this receipt's expense report");
        }

        BigDecimal enteredAmount = existing.getAmount();
        BigDecimal extractedAmount = latestOcr.map(ReceiptOcr::getAmount).orElse(null);
        boolean amountMismatch = existing.getCurrency() != null
                ? isAmountMismatch(enteredAmount, extractedAmount, existing.getCurrency().getCurrencyId(), latestOcr)
                : extractedAmount != null && enteredAmount.subtract(extractedAmount).abs().compareTo(AMOUNT_TOLERANCE) > 0;

        linkReceiptToLineItem(receipt, existing.getLineItemId());
        attachOcrTax(existing.getLineItemId(), latestOcr);
        expenseLineItemService.refreshPolicy(existing.getLineItemId());
        if (amountMismatch) {
            auditAmountMismatch(existing.getLineItemId(), enteredAmount, extractedAmount, existing.getDescription());
        }

        log.info("Confirmed receipt {} — linked to existing line item {} (amountMismatch={})",
                receipt.getReceiptId(), existing.getLineItemId(), amountMismatch);
        return new ReceiptConfirmResponse(receipt.getReceiptId(), existing.getLineItemId(), OcrStatus.VERIFIED,
                amountMismatch, enteredAmount, extractedAmount);
    }

    /** Copies OCR's tax (and how sure it was) and the supplier GSTIN onto the line as evidence and re-validates the line's tax. */
    private void attachOcrTax(UUID lineItemId, Optional<ReceiptOcr> latestOcr) {
        latestOcr.filter(ocr -> ocr.getTaxAmount() != null || ocr.getSupplierGstin() != null).ifPresent(ocr ->
                expenseLineItemRepository.findById(lineItemId).ifPresent(line ->
                        taxSnapshotService.attachOcrEvidence(line, ocr.getTaxAmount(), ocr.getTaxConfidence(), ocr.getSupplierGstin())));
    }

    private void linkReceiptToLineItem(Receipt receipt, UUID lineItemId) {
        ExpenseLineItem lineItem = expenseLineItemRepository.findById(lineItemId)
                .orElseThrow(() -> new ResourceNotFoundException("ExpenseLineItem not found with id: " + lineItemId));
        List<Receipt> existingReceipts = receiptRepository.findByLineItem_LineItemId(lineItemId);
        for (Receipt existing : existingReceipts) {
            // A late receipt stays attached to its expense: confirming another receipt onto the line must not unlink it.
            if (!existing.getReceiptId().equals(receipt.getReceiptId())
                    && !Receipt.ATTACHMENT_LATE.equals(existing.getAttachmentKind())) {
                existing.setLineItem(null);
                receiptRepository.save(existing);
            }
        }
        receipt.setLineItem(lineItem);
        // Keep the line's in-memory receipts in step, so the policy re-check the caller runs next sees this receipt.
        // Only add: the collection has orphanRemoval, so removing an entry would delete that receipt.
        if (lineItem.getReceipts() != null && lineItem.getReceipts().stream()
                .noneMatch(r -> r.getReceiptId() != null && r.getReceiptId().equals(receipt.getReceiptId()))) {
            lineItem.getReceipts().add(receipt);
        }
    }

    /**
     * Patches {@code createdBy} directly through the repository rather than through
     * {@code ExpenseLineItemService}, which has no parameter for it — a deliberately narrow
     * exception to "reuse create() as-is", limited to one purely informational column that
     * nothing else in that module reads or branches on.
     */
    private void markCreatedByOcr(UUID lineItemId, boolean fromOcr) {
        if (!fromOcr) {
            return;
        }
        expenseLineItemRepository.findById(lineItemId).ifPresent(lineItem -> {
            lineItem.setCreatedBy("OCR");
            expenseLineItemRepository.save(lineItem);
        });
    }

    private UUID resolveCurrencyId(UUID requestedCurrencyId, String extractedCurrencyCode) {
        if (requestedCurrencyId != null) {
            return requestedCurrencyId;
        }
        if (extractedCurrencyCode != null) {
            Optional<Currency> resolved = currencyRepository.findByCurrencyCodeIgnoreCase(extractedCurrencyCode);
            if (resolved.isPresent()) {
                return resolved.get().getCurrencyId();
            }
        }
        throw new IllegalArgumentException(
                "currencyId is required — OCR's extracted currency code did not match a known currency");
    }

    private <T> T firstNonNull(T preferred, T fallback) {
        return preferred != null ? preferred : fallback;
    }

    private Receipt findReceipt(UUID receiptId) {
        return receiptRepository.findById(receiptId)
                .orElseThrow(() -> new ResourceNotFoundException("Receipt not found with id: " + receiptId));
    }

    private void assertOwnerOrAdmin(String employeeId) {
        CurrentUser caller = currentUserService.getCurrentUser();
        if (hasRole(caller, RoleConstants.ADMIN)) {
            return;
        }
        if (!employeeId.equals(caller.employeeId())) {
            throw new AccessDeniedException("You can only confirm receipts on your own expense report");
        }
    }

    private boolean hasRole(CurrentUser caller, String role) {
        return caller.roles() != null && caller.roles().stream().anyMatch(r -> r.equalsIgnoreCase(role));
    }
}
