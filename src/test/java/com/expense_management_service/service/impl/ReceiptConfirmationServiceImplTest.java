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
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.Receipt;
import com.expense_management_service.entity.ReceiptOcr;
import com.expense_management_service.enums.OcrStatus;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ReceiptOcrRepository;
import com.expense_management_service.repository.ReceiptRepository;
import com.expense_management_service.security.CurrentUser;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.ExpenseLineItemService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReceiptConfirmationServiceImplTest {

    @org.mockito.Mock
    private com.expense_management_service.service.TaxSnapshotService taxSnapshotService;

    @Mock
    private ReceiptReuseGuard receiptReuseGuard;

    @Mock
    private ReceiptRepository receiptRepository;
    @Mock
    private ReceiptOcrRepository receiptOcrRepository;
    @Mock
    private ExpenseLineItemRepository expenseLineItemRepository;
    @Mock
    private ExpenseLineItemService expenseLineItemService;
    @Mock
    private CurrencyRepository currencyRepository;
    @Mock
    private CurrentUserService currentUserService;
    @Mock
    private AuditLogRepository auditLogRepository;
    @Mock
    private com.expense_management_service.service.TaxCalculationService taxCalculationService;

    private ReceiptConfirmationServiceImpl confirmationService;

    private final String employeeId = "5100014";
    private UUID receiptId;
    private UUID reportId;
    private Receipt receipt;

    @BeforeEach
    void setUp() {
        confirmationService = new ReceiptConfirmationServiceImpl(receiptRepository, receiptOcrRepository,
                expenseLineItemRepository, expenseLineItemService, currencyRepository, currentUserService, taxSnapshotService,
                auditLogRepository, taxCalculationService, receiptReuseGuard);

        reportId = UUID.randomUUID();
        ExpenseReport report = ExpenseReport.builder().reportId(reportId).employeeId(employeeId).build();
        receiptId = UUID.randomUUID();
        receipt = Receipt.builder().receiptId(receiptId).report(report).employeeId(employeeId).build();

        // lenient: the not-found test never reaches assertOwnerOrAdmin/save.
        lenient().when(currentUserService.getCurrentUser())
                .thenReturn(new CurrentUser(UUID.randomUUID(), null, employeeId, "jordan@example.com", "Jordan", List.of("GENERAL"), List.of()));
        lenient().when(receiptRepository.findById(receiptId)).thenReturn(Optional.of(receipt));
        lenient().when(receiptRepository.save(any(Receipt.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private ReceiptOcr completedOcr() {
        return ReceiptOcr.builder().receipt(receipt).processingStatus(OcrStatus.OCR_COMPLETED)
                .merchantName("Acme Taxi").receiptDate(LocalDate.of(2026, 1, 15))
                .amount(new BigDecimal("123.45")).taxAmount(new BigDecimal("10.00")).currencyCode("USD").build();
    }

    private ReceiptConfirmRequest requestWithCategoryOnly(UUID categoryId) {
        return new ReceiptConfirmRequest(null, categoryId, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void confirm_createsNewLineItem_usingOcrDefaults_whenRequestOmitsFields() {
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(completedOcr()));
        when(currencyRepository.findByCurrencyCodeIgnoreCase("USD"))
                .thenReturn(Optional.of(Currency.builder().currencyId(UUID.randomUUID()).currencyCode("USD").build()));
        UUID categoryId = UUID.randomUUID();
        UUID lineItemId = UUID.randomUUID();
        when(expenseLineItemService.create(eq(reportId), any(ExpenseLineItemRequest.class)))
                .thenReturn(sampleLineItemResponse(lineItemId));
        ExpenseLineItem createdEntity = ExpenseLineItem.builder().lineItemId(lineItemId).build();
        when(expenseLineItemRepository.findById(lineItemId)).thenReturn(Optional.of(createdEntity));

        ReceiptConfirmResponse response = confirmationService.confirm(receiptId, requestWithCategoryOnly(categoryId));

        assertThat(response.lineItemId()).isEqualTo(lineItemId);
        assertThat(response.receiptStatus()).isEqualTo(OcrStatus.VERIFIED);
        assertThat(response.amountMismatch()).isFalse();
        assertThat(receipt.getOcrStatus()).isEqualTo("VERIFIED");
        assertThat(receipt.getLineItem()).isSameAs(createdEntity);

        ArgumentCaptor<ExpenseLineItemRequest> captor = ArgumentCaptor.forClass(ExpenseLineItemRequest.class);
        verify(expenseLineItemService).create(eq(reportId), captor.capture());
        assertThat(captor.getValue().merchantName()).isEqualTo("Acme Taxi");
        assertThat(captor.getValue().amount()).isEqualByComparingTo("123.45");
        assertThat(captor.getValue().taxAmount()).isEqualByComparingTo("10.00");
        assertThat(captor.getValue().expenseDate()).isEqualTo(LocalDate.of(2026, 1, 15));

        assertThat(createdEntity.getCreatedBy()).isEqualTo("OCR");
        // Policy was checked inside create(), before the receipt was linked: it is re-checked with the receipt on the line.
        assertThat(createdEntity.getReceipts()).containsExactly(receipt);
        verify(expenseLineItemService).refreshPolicy(lineItemId);
    }

    @Test
    void confirm_employeeSuppliedValues_takePrecedenceOverOcr() {
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(completedOcr()));
        UUID categoryId = UUID.randomUUID();
        UUID currencyId = UUID.randomUUID();
        UUID lineItemId = UUID.randomUUID();
        ReceiptConfirmRequest request = new ReceiptConfirmRequest(null, categoryId, LocalDate.of(2026, 2, 1),
                "Corrected Merchant", "biz trip", new BigDecimal("999.99"), currencyId, new BigDecimal("50.00"), null, null, true);
        when(expenseLineItemService.create(eq(reportId), any(ExpenseLineItemRequest.class)))
                .thenReturn(sampleLineItemResponse(lineItemId));
        when(expenseLineItemRepository.findById(lineItemId))
                .thenReturn(Optional.of(ExpenseLineItem.builder().lineItemId(lineItemId).build()));

        confirmationService.confirm(receiptId, request);

        ArgumentCaptor<ExpenseLineItemRequest> captor = ArgumentCaptor.forClass(ExpenseLineItemRequest.class);
        verify(expenseLineItemService).create(eq(reportId), captor.capture());
        assertThat(captor.getValue().merchantName()).isEqualTo("Corrected Merchant");
        assertThat(captor.getValue().amount()).isEqualByComparingTo("999.99");
        assertThat(captor.getValue().currencyId()).isEqualTo(currencyId);
        verify(currencyRepository, never()).findByCurrencyCodeIgnoreCase(any());
    }

    @Test
    void confirm_resolvesCurrencyFromOcrCode_whenRequestOmitsCurrencyId() {
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(completedOcr()));
        UUID categoryId = UUID.randomUUID();
        UUID resolvedCurrencyId = UUID.randomUUID();
        Currency usd = Currency.builder().currencyId(resolvedCurrencyId).currencyCode("USD").build();
        when(currencyRepository.findByCurrencyCodeIgnoreCase("USD")).thenReturn(Optional.of(usd));
        UUID lineItemId = UUID.randomUUID();
        when(expenseLineItemService.create(eq(reportId), any(ExpenseLineItemRequest.class)))
                .thenReturn(sampleLineItemResponse(lineItemId));
        when(expenseLineItemRepository.findById(lineItemId))
                .thenReturn(Optional.of(ExpenseLineItem.builder().lineItemId(lineItemId).build()));

        confirmationService.confirm(receiptId, requestWithCategoryOnly(categoryId));

        ArgumentCaptor<ExpenseLineItemRequest> captor = ArgumentCaptor.forClass(ExpenseLineItemRequest.class);
        verify(expenseLineItemService).create(eq(reportId), captor.capture());
        assertThat(captor.getValue().currencyId()).isEqualTo(resolvedCurrencyId);
    }

    @Test
    void confirm_sendsTheScannedDateThroughTheSameLineItemRuleAsManualEntry() {
        LocalDate scanned = LocalDate.of(2026, 11, 2);
        UUID categoryId = UUID.randomUUID();
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(completedOcr()));
        when(currencyRepository.findByCurrencyCodeIgnoreCase("USD"))
                .thenReturn(Optional.of(Currency.builder().currencyId(UUID.randomUUID()).currencyCode("USD").build()));
        when(expenseLineItemService.create(eq(reportId), any(ExpenseLineItemRequest.class)))
                .thenThrow(new IllegalArgumentException("The trip starts on 2026-10-31, so no expense can be dated yet."));
        ReceiptConfirmRequest request = new ReceiptConfirmRequest(null, categoryId, scanned, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("The trip starts on 2026-10-31");

        ArgumentCaptor<ExpenseLineItemRequest> captor = ArgumentCaptor.forClass(ExpenseLineItemRequest.class);
        verify(expenseLineItemService).create(eq(reportId), captor.capture());
        assertThat(captor.getValue().expenseDate()).isEqualTo(scanned);
    }

    @Test
    void confirm_throwsIllegalArgument_whenCurrencyCannotBeResolved() {
        ReceiptOcr ocrWithUnknownCurrency = ReceiptOcr.builder().receipt(receipt).processingStatus(OcrStatus.OCR_COMPLETED)
                .amount(new BigDecimal("50.00")).receiptDate(LocalDate.of(2026, 1, 1)).currencyCode("XYZ").build();
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(ocrWithUnknownCurrency));
        when(currencyRepository.findByCurrencyCodeIgnoreCase("XYZ")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, requestWithCategoryOnly(UUID.randomUUID())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("currencyId");
    }

    @Test
    void confirm_throwsIllegalArgument_whenCategoryIdMissingForNewLineItem() {
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(completedOcr()));

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, requestWithCategoryOnly(null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("categoryId");

        verify(expenseLineItemService, never()).create(any(), any());
    }

    @Test
    void confirm_throwsIllegalArgument_whenAmountMissing_andNoOcrData() {
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, requestWithCategoryOnly(UUID.randomUUID())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amount");
    }

    // ---------------------------------------------------------------------
    // Receipt total (OCR) vs the amount entered for a new line item
    // ---------------------------------------------------------------------

    /** A new-line request in the receipt's own currency (USD), entering {@code amount} against OCR's 123.45. */
    private ReceiptConfirmRequest newLineRequest(String amount, String description, UUID currencyId) {
        return new ReceiptConfirmRequest(null, UUID.randomUUID(), LocalDate.of(2026, 1, 15), "Acme Taxi", description,
                new BigDecimal(amount), currencyId, null, null, null, false);
    }

    private UUID stubUsdLineCreation(UUID lineItemId) {
        UUID usdId = UUID.randomUUID();
        lenient().when(currencyRepository.findById(usdId))
                .thenReturn(Optional.of(Currency.builder().currencyId(usdId).currencyCode("USD").build()));
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(completedOcr()));
        lenient().when(expenseLineItemService.create(eq(reportId), any(ExpenseLineItemRequest.class)))
                .thenReturn(sampleLineItemResponse(lineItemId));
        lenient().when(expenseLineItemRepository.findById(lineItemId))
                .thenReturn(Optional.of(ExpenseLineItem.builder().lineItemId(lineItemId).build()));
        return usdId;
    }

    @Test
    void confirm_newLineItem_claimingLessThanTheReceipt_isAllowed_butFlaggedAndAudited() {
        UUID lineItemId = UUID.randomUUID();
        UUID usdId = stubUsdLineCreation(lineItemId);

        ReceiptConfirmResponse response = confirmationService.confirm(receiptId, newLineRequest("100.00", null, usdId));

        assertThat(response.amountMismatch()).isTrue();
        assertThat(response.enteredAmount()).isEqualByComparingTo("100.00");
        assertThat(response.extractedAmount()).isEqualByComparingTo("123.45");
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        assertThat(audit.getValue().getAction()).isEqualTo("RECEIPT_AMOUNT_MISMATCH");
        assertThat(audit.getValue().getEntityId()).isEqualTo(lineItemId);
        assertThat(audit.getValue().getOldValue()).contains("123.45");
        assertThat(audit.getValue().getNewValue()).contains("100.00");
        assertThat(audit.getValue().getPerformedBy()).isEqualTo(employeeId);
    }

    @Test
    void confirm_newLineItem_claimingMoreThanTheReceipt_withoutAnExplanation_isRejected() {
        UUID usdId = stubUsdLineCreation(UUID.randomUUID());

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, newLineRequest("150.00", "  ", usdId)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("123.45")
                .hasMessageContaining("150.00");

        verify(expenseLineItemService, never()).create(any(), any());
        verify(auditLogRepository, never()).save(any());
    }

    @Test
    void confirm_newLineItem_claimingMoreThanTheReceipt_withAnExplanation_isAllowed_andTheReasonIsAudited() {
        UUID lineItemId = UUID.randomUUID();
        UUID usdId = stubUsdLineCreation(lineItemId);

        ReceiptConfirmResponse response = confirmationService.confirm(receiptId,
                newLineRequest("150.00", "Tip paid in cash, not on the receipt", usdId));

        assertThat(response.amountMismatch()).isTrue();
        ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(audit.capture());
        assertThat(audit.getValue().getReason()).isEqualTo("Tip paid in cash, not on the receipt");
    }

    @Test
    void confirm_newLineItem_withinACentOfTheReceipt_isNotAMismatch() {
        UUID usdId = stubUsdLineCreation(UUID.randomUUID());

        ReceiptConfirmResponse response = confirmationService.confirm(receiptId, newLineRequest("123.46", null, usdId));

        assertThat(response.amountMismatch()).isFalse();
        verify(auditLogRepository, never()).save(any());
    }

    @Test
    void confirm_newLineItem_inAnotherCurrencyThanTheReceipt_isNotCompared() {
        stubUsdLineCreation(UUID.randomUUID());
        UUID inrId = UUID.randomUUID();
        when(currencyRepository.findById(inrId))
                .thenReturn(Optional.of(Currency.builder().currencyId(inrId).currencyCode("INR").build()));

        ReceiptConfirmResponse response = confirmationService.confirm(receiptId, newLineRequest("10250.00", null, inrId));

        assertThat(response.amountMismatch()).isFalse();
        verify(auditLogRepository, never()).save(any());
    }

    @Test
    void confirm_attachesToExistingLineItem_andFlagsAmountMismatch() {
        UUID lineItemId = UUID.randomUUID();
        ExpenseReport report = receipt.getReport();
        ExpenseLineItem existing = ExpenseLineItem.builder().lineItemId(lineItemId).report(report).amount(new BigDecimal("50.00")).build();
        when(expenseLineItemRepository.findById(lineItemId)).thenReturn(Optional.of(existing));
        ReceiptOcr ocr = completedOcr(); // amount 123.45
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId)).thenReturn(Optional.of(ocr));

        ReceiptConfirmRequest request = new ReceiptConfirmRequest(lineItemId, null, null, null, null, null, null, null, null, null, null);
        ReceiptConfirmResponse response = confirmationService.confirm(receiptId, request);

        assertThat(response.amountMismatch()).isTrue();
        assertThat(response.enteredAmount()).isEqualByComparingTo("50.00");
        assertThat(response.extractedAmount()).isEqualByComparingTo("123.45");
        assertThat(receipt.getLineItem()).isSameAs(existing);
        assertThat(existing.getReceipts()).containsExactly(receipt);
        verify(expenseLineItemService).refreshPolicy(lineItemId);
        verify(expenseLineItemService, never()).create(any(), any());
    }

    @Test
    void confirm_attachesToExistingLineItem_noMismatch_whenAmountsMatch() {
        UUID lineItemId = UUID.randomUUID();
        ExpenseReport report = receipt.getReport();
        ExpenseLineItem existing = ExpenseLineItem.builder().lineItemId(lineItemId).report(report).amount(new BigDecimal("123.45")).build();
        when(expenseLineItemRepository.findById(lineItemId)).thenReturn(Optional.of(existing));
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId)).thenReturn(Optional.of(completedOcr()));

        ReceiptConfirmRequest request = new ReceiptConfirmRequest(lineItemId, null, null, null, null, null, null, null, null, null, null);
        ReceiptConfirmResponse response = confirmationService.confirm(receiptId, request);

        assertThat(response.amountMismatch()).isFalse();
    }

    @Test
    void confirm_newLineItem_rechecksPolicyOnlyAfterTheReceiptIsOnTheLine() {
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId))
                .thenReturn(Optional.of(completedOcr()));
        when(currencyRepository.findByCurrencyCodeIgnoreCase("USD"))
                .thenReturn(Optional.of(Currency.builder().currencyId(UUID.randomUUID()).currencyCode("USD").build()));
        UUID lineItemId = UUID.randomUUID();
        when(expenseLineItemService.create(eq(reportId), any(ExpenseLineItemRequest.class)))
                .thenReturn(sampleLineItemResponse(lineItemId));
        ExpenseLineItem createdEntity = ExpenseLineItem.builder().lineItemId(lineItemId).build();
        when(expenseLineItemRepository.findById(lineItemId)).thenReturn(Optional.of(createdEntity));
        // The re-check must see the receipt on the line, else a receipt-required category stays BLOCKED.
        org.mockito.Mockito.doAnswer(inv -> {
            assertThat(createdEntity.getReceipts()).containsExactly(receipt);
            return null;
        }).when(expenseLineItemService).refreshPolicy(lineItemId);

        confirmationService.confirm(receiptId, requestWithCategoryOnly(UUID.randomUUID()));

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(expenseLineItemService);
        order.verify(expenseLineItemService).create(eq(reportId), any(ExpenseLineItemRequest.class));
        order.verify(expenseLineItemService).refreshPolicy(lineItemId);
    }

    @Test
    void confirm_existingLineItem_rechecksPolicyWithTheReceiptOnTheLine() {
        UUID lineItemId = UUID.randomUUID();
        ExpenseLineItem existing = ExpenseLineItem.builder().lineItemId(lineItemId).report(receipt.getReport())
                .amount(new BigDecimal("123.45")).build();
        when(expenseLineItemRepository.findById(lineItemId)).thenReturn(Optional.of(existing));
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId)).thenReturn(Optional.of(completedOcr()));
        org.mockito.Mockito.doAnswer(inv -> {
            assertThat(existing.getReceipts()).containsExactly(receipt);
            return null;
        }).when(expenseLineItemService).refreshPolicy(lineItemId);

        confirmationService.confirm(receiptId,
                new ReceiptConfirmRequest(lineItemId, null, null, null, null, null, null, null, null, null, null));

        verify(expenseLineItemService).refreshPolicy(lineItemId);
    }

    // ---- Scanned tax: taken from the bill, never assumed ----

    private static com.expense_management_service.entity.TaxCode code(String name, String rate,
            com.expense_management_service.enums.TaxType type) {
        return com.expense_management_service.entity.TaxCode.builder().taxCodeId(UUID.randomUUID()).taxCode(name)
                .ratePercent(new BigDecimal(rate)).taxType(type).build();
    }

    private final com.expense_management_service.entity.TaxCode exempt = code("EXEMPT", "0", com.expense_management_service.enums.TaxType.EXEMPT);
    private final com.expense_management_service.entity.TaxCode gst5 = code("GST5", "5", com.expense_management_service.enums.TaxType.CGST_SGST);
    private final com.expense_management_service.entity.TaxCode gst12 = code("GST12", "12", com.expense_management_service.enums.TaxType.CGST_SGST);
    private final com.expense_management_service.entity.TaxCode gst18 = code("GST18", "18", com.expense_management_service.enums.TaxType.CGST_SGST);
    private final com.expense_management_service.entity.TaxCode igst18 = code("IGST18", "18", com.expense_management_service.enums.TaxType.IGST);
    private final LocalDate billDate = LocalDate.of(2026, 12, 13);

    private ReceiptConfirmRequest scanRequest(UUID categoryId, String tax, UUID taxCodeId) {
        return new ReceiptConfirmRequest(null, categoryId, billDate, "PAVES", null, new BigDecimal("1250"), null,
                tax == null ? null : new BigDecimal(tax), null, null, false, taxCodeId, null, null);
    }

    private void categoryCalculates(UUID categoryId, String tax) {
        com.expense_management_service.service.TaxCalculationService.Result result =
                org.mockito.Mockito.mock(com.expense_management_service.service.TaxCalculationService.Result.class);
        when(result.taxAmount()).thenReturn(new BigDecimal(tax));
        when(taxCalculationService.calculate(org.mockito.ArgumentMatchers.argThat(in ->
                categoryId.equals(in.categoryId()) && in.taxCodeId() == null && in.enteredTax() == null))).thenReturn(result);
    }

    @Test
    void scannedTax_savedBeforeTheCodeSettled_theCategorysCalculationIsNotTakenAsTheBillsTax() {
        UUID categoryId = UUID.randomUUID();
        categoryCalculates(categoryId, "133.93"); // GST12 on 1250, what the form's preview showed

        // no code chosen yet, and the figure is the category's rate (component rounding: 133.92)
        assertThat(confirmationService.isCategoryRateAssumed(scanRequest(categoryId, "133.92", null), new BigDecimal("1250"), billDate)).isTrue();
        // Exempt chosen but the preview was still the category's
        when(taxCalculationService.resolveTaxCode(null, exempt.getTaxCodeId(), billDate)).thenReturn(Optional.of(exempt));
        assertThat(confirmationService.isCategoryRateAssumed(scanRequest(categoryId, "133.92", exempt.getTaxCodeId()), new BigDecimal("1250"), billDate)).isTrue();
    }

    @Test
    void scannedTax_aTaxTheEmployeeEntered_orAChosenRate_isKept() {
        UUID categoryId = UUID.randomUUID();
        lenient().when(taxCalculationService.resolveTaxCode(null, gst12.getTaxCodeId(), billDate)).thenReturn(Optional.of(gst12));
        // a rate the employee picked
        assertThat(confirmationService.isCategoryRateAssumed(scanRequest(categoryId, "133.92", gst12.getTaxCodeId()), new BigDecimal("1250"), billDate)).isFalse();
        // no figure, or 0
        assertThat(confirmationService.isCategoryRateAssumed(scanRequest(categoryId, null, null), new BigDecimal("1250"), billDate)).isFalse();
        assertThat(confirmationService.isCategoryRateAssumed(scanRequest(categoryId, "0", null), new BigDecimal("1250"), billDate)).isFalse();
        // a different figure: typed from the bill
        categoryCalculates(categoryId, "133.93");
        assertThat(confirmationService.isCategoryRateAssumed(scanRequest(categoryId, "60.00", null), new BigDecimal("1250"), billDate)).isFalse();
    }

    @Test
    void scannedTax_billWithNoTax_isZeroRated_notTheCategoryDefault() {
        when(taxCalculationService.applicableCodes(billDate)).thenReturn(List.of(exempt, gst5, gst12));

        assertThat(confirmationService.scannedTaxCodeId(null, UUID.randomUUID(), new BigDecimal("1250"), null, billDate))
                .isEqualTo(exempt.getTaxCodeId());
        assertThat(confirmationService.scannedTaxCodeId(null, UUID.randomUUID(), new BigDecimal("1250"), BigDecimal.ZERO, billDate))
                .isEqualTo(exempt.getTaxCodeId());
    }

    @Test
    void scannedTax_billWithTax_takesTheCodeMatchingTheBill() {
        UUID categoryId = UUID.randomUUID();
        when(taxCalculationService.applicableCodes(billDate)).thenReturn(List.of(exempt, gst5, gst12, gst18));
        when(taxCalculationService.resolveTaxCode(categoryId, null, billDate)).thenReturn(Optional.of(gst12));

        // 357 incl. 17.00 is 5%, whatever the category's own rate is.
        assertThat(confirmationService.scannedTaxCodeId(null, categoryId, new BigDecimal("357"), new BigDecimal("17.00"), billDate))
                .isEqualTo(gst5.getTaxCodeId());
    }

    @Test
    void scannedTax_prefersTheCategoryCode_whenTwoCodesHaveTheBillsRate() {
        UUID categoryId = UUID.randomUUID();
        when(taxCalculationService.applicableCodes(billDate)).thenReturn(List.of(gst18, igst18));
        when(taxCalculationService.resolveTaxCode(categoryId, null, billDate)).thenReturn(Optional.of(igst18));

        assertThat(confirmationService.scannedTaxCodeId(null, categoryId, new BigDecimal("1180"), new BigDecimal("180"), billDate))
                .isEqualTo(igst18.getTaxCodeId());
    }

    @Test
    void scannedTax_keepsTheEmployeesChoice_andFitsNoCodeToAnOddTax() {
        UUID chosen = UUID.randomUUID();
        assertThat(confirmationService.scannedTaxCodeId(chosen, null, new BigDecimal("100"), null, billDate)).isEqualTo(chosen);

        when(taxCalculationService.applicableCodes(billDate)).thenReturn(List.of(exempt, gst5, gst18));
        // 40 on 100 matches no rate: no code is forced; the bill's tax is kept as entered.
        assertThat(confirmationService.scannedTaxCodeId(null, null, new BigDecimal("100"), new BigDecimal("40"), billDate)).isNull();
    }

    @Test
    void confirm_throwsIllegalArgument_whenExistingLineItemBelongsToDifferentReport() {
        UUID lineItemId = UUID.randomUUID();
        ExpenseReport otherReport = ExpenseReport.builder().reportId(UUID.randomUUID()).employeeId(employeeId).build();
        ExpenseLineItem existing = ExpenseLineItem.builder().lineItemId(lineItemId).report(otherReport).amount(new BigDecimal("50.00")).build();
        when(expenseLineItemRepository.findById(lineItemId)).thenReturn(Optional.of(existing));
        when(receiptOcrRepository.findFirstByReceipt_ReceiptIdOrderByProcessedAtDesc(receiptId)).thenReturn(Optional.empty());

        ReceiptConfirmRequest request = new ReceiptConfirmRequest(lineItemId, null, null, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong");
    }

    @Test
    void confirm_throwsAccessDenied_whenCallerDoesNotOwnReceipt() {
        receipt.setEmployeeId("someone-else");

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, requestWithCategoryOnly(UUID.randomUUID())))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void confirm_throwsResourceNotFound_whenReceiptMissing() {
        when(receiptRepository.findById(receiptId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> confirmationService.confirm(receiptId, requestWithCategoryOnly(UUID.randomUUID())))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private ExpenseLineItemResponse sampleLineItemResponse(UUID lineItemId) {
        return new ExpenseLineItemResponse(lineItemId, reportId, "EXP-001", "DRAFT", UUID.randomUUID(), "Travel",
                true, false, null, LocalDate.of(2026, 1, 15), "Acme Taxi", null, new BigDecimal("123.45"),
                UUID.randomUUID(), "USD", BigDecimal.ONE, new BigDecimal("123.45"), "USD",
                new BigDecimal("10.00"), new BigDecimal("113.45"), null, null, null, null, null, null, true, "ACTIVE", null, null, List.of(), null);
    }
}
