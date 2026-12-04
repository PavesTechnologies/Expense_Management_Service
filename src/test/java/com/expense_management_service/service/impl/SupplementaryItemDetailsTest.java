package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.dto.request.SupplementaryClaimItemRequest;
import com.expense_management_service.dto.response.ClientResponse;
import com.expense_management_service.entity.Currency;
import com.expense_management_service.entity.ProjectCache;
import com.expense_management_service.entity.SupplementaryClaimItem;
import com.expense_management_service.entity.TaxCode;
import com.expense_management_service.enums.TaxSource;
import com.expense_management_service.enums.TaxTreatment;
import com.expense_management_service.integration.pms.PmsClient;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.ProjectCacheRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.ClientService;
import com.expense_management_service.service.TaxCalculationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SupplementaryItemDetailsTest {

    @Mock TaxCalculationService taxCalculationService;
    @Mock CurrencyRepository currencyRepository;
    @Mock ProjectCacheRepository projectCacheRepository;
    @Mock ClientService clientService;
    @Mock PmsClient pmsClient;
    @Mock CurrentUserService currentUserService;
    @InjectMocks SupplementaryItemDetails details;

    private final UUID category = UUID.randomUUID();
    private final TaxCode gst18 = TaxCode.builder().taxCodeId(UUID.randomUUID()).taxCode("GST18")
            .ratePercent(new BigDecimal("18")).itcRecoverablePercent(new BigDecimal("100")).build();

    @BeforeEach
    void setUp() {
        Currency inr = new Currency();
        inr.setDecimalPlaces(2);
        when(currencyRepository.findByCurrencyCodeIgnoreCase("INR")).thenReturn(Optional.of(inr));
    }

    private SupplementaryClaimItem item(String amount) {
        return SupplementaryClaimItem.builder().amount(new BigDecimal(amount)).currencyCode("INR")
                .expenseDate(LocalDate.of(2026, 11, 14)).categoryId(category).build();
    }

    private static SupplementaryClaimItemRequest request(BigDecimal tax, String reason, String gstin, Boolean billable,
                                                         UUID clientId, UUID projectId) {
        return new SupplementaryClaimItemRequest(LocalDate.of(2026, 11, 14), UUID.randomUUID(), "Hotel", null,
                new BigDecimal("3450"), null, null, tax, null, reason, gstin, "INV-1", billable, clientId, projectId);
    }

    private TaxCalculationService.Result result(String tax, String calculated, TaxSource source, List<String> reasons) {
        return new TaxCalculationService.Result(gst18, TaxTreatment.INCLUSIVE, new BigDecimal("3450"), null,
                calculated == null ? null : new BigDecimal(calculated), new BigDecimal(tax), new BigDecimal("0.02"),
                source, null, reasons, List.of());
    }

    @Test
    void taxComesFromTheSameEngineAsALineItem_andTheAmountStaysTaxInclusive() {
        when(taxCalculationService.calculate(any())).thenReturn(result("526.27", "526.27", TaxSource.CALCULATED, List.of()));
        SupplementaryClaimItem item = item("3450");

        details.applyTax(item, request(null, null, "27aapfu0939f1zv", null, null, null));

        ArgumentCaptor<TaxCalculationService.Input> input = ArgumentCaptor.forClass(TaxCalculationService.Input.class);
        verify(taxCalculationService).calculate(input.capture());
        assertThat(input.getValue().treatment()).isEqualTo(TaxTreatment.INCLUSIVE);
        assertThat(input.getValue().amount()).isEqualByComparingTo("3450");
        assertThat(item.getAmount()).isEqualByComparingTo("3450");
        assertThat(item.getTaxAmount()).isEqualByComparingTo("526.27");
        assertThat(item.getNetAmount()).isEqualByComparingTo("2923.73");
        assertThat(item.getTaxCode()).isEqualTo("GST18");
        assertThat(item.getRecoverableTaxAmount()).isEqualByComparingTo("526.27");
        assertThat(item.getSupplierGstin()).isEqualTo("27AAPFU0939F1ZV");
        assertThat(item.getInvoiceNumber()).isEqualTo("INV-1");
    }

    @Test
    void receiptTaxThatDiffersFromTheCode_needsAReason() {
        when(taxCalculationService.calculate(any()))
                .thenReturn(result("150", "526.27", TaxSource.EMPLOYEE_OVERRIDE, List.of(TaxCalculationService.REASON_OVERRIDE)));

        assertThatThrownBy(() -> details.applyTax(item("3450"), request(new BigDecimal("150"), " ", null, null, null, null)))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("add a reason");

        SupplementaryClaimItem item = item("3450");
        details.applyTax(item, request(new BigDecimal("150"), "Hotel charged GST on room only", null, null, null, null));
        assertThat(item.getTaxAmount()).isEqualByComparingTo("150");
        assertThat(item.getTaxOverrideReason()).isEqualTo("Hotel charged GST on room only");
    }

    @Test
    void taxAboveTheAmount_isRefusedBeforeCalculating() {
        assertThatThrownBy(() -> details.applyTax(item("100"), request(new BigDecimal("101"), null, null, null, null, null)))
                .isInstanceOf(BusinessRuleViolationException.class);
        verify(taxCalculationService, never()).calculate(any());
    }

    @Test
    void notBillable_inheritsTheReportsProject_withoutCallingPmsOrRms() {
        UUID reportProject = UUID.randomUUID();
        when(projectCacheRepository.existsById(reportProject)).thenReturn(true);
        SupplementaryClaimItem item = item("10");

        details.applyClient(item, request(null, null, null, false, null, null), reportProject);

        assertThat(item.getClientBillable()).isFalse();
        assertThat(item.getProjectId()).isEqualTo(reportProject);
        verifyNoInteractions(pmsClient, clientService);
    }

    @Test
    void billable_needsAClientOrProject_andTheProjectMustBelongToTheClient() {
        assertThatThrownBy(() -> details.applyClient(item("10"), request(null, null, null, true, null, null), null))
                .isInstanceOf(BusinessRuleViolationException.class);

        UUID projectId = UUID.randomUUID();
        UUID projectClient = UUID.randomUUID();
        ProjectCache project = ProjectCache.builder().projectId(projectId).projectCode("P-1").pmsProjectId(7L).clientId(projectClient).build();
        when(projectCacheRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(projectCacheRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(currentUserService.getUmsUserId()).thenReturn(1L);
        when(pmsClient.getMyActiveProjects(1L)).thenReturn(List.of(new com.expense_management_service.integration.pms.dto.PmsProjectSummaryResponse(
                7L, "P-1", "Project", null, "ACTIVE")));
        when(pmsClient.getProject(7L)).thenReturn(Optional.of(new com.expense_management_service.integration.pms.dto.PmsProjectDetailResponse(
                7L, "P-1", "Project", null, "ACTIVE", projectClient, null, null, null, null)));

        assertThatThrownBy(() -> details.applyClient(item("10"), request(null, null, null, true, UUID.randomUUID(), projectId), null))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("does not belong");

        when(clientService.getActiveClients()).thenReturn(List.of(new ClientResponse(projectClient, "Acme")));
        SupplementaryClaimItem item = item("10");
        details.applyClient(item, request(null, null, null, true, projectClient, projectId), null);
        assertThat(item.getClientBillable()).isTrue();
        assertThat(item.getProjectId()).isEqualTo(projectId);
        assertThat(item.getResolvedClientName()).isEqualTo("Acme");
    }
}
