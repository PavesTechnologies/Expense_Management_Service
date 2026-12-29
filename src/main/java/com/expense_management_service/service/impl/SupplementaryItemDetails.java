package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.SupplementaryClaimItemRequest;
import com.expense_management_service.dto.response.ClientResponse;
import com.expense_management_service.entity.ProjectCache;
import com.expense_management_service.entity.SupplementaryClaimItem;
import com.expense_management_service.entity.TaxCode;
import com.expense_management_service.enums.TaxSource;
import com.expense_management_service.enums.TaxTreatment;
import com.expense_management_service.integration.pms.PmsClient;
import com.expense_management_service.integration.pms.dto.PmsProjectDetailResponse;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.repository.ProjectCacheRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.ClientService;
import com.expense_management_service.service.TaxCalculationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The tax and client-billing details of one supplementary claim expense, checked the same way as an expense report line
 * item: tax comes from the same calculation engine (category's tax code on the expense date, or the one picked; the tax
 * on the receipt wins only with a reason when it differs beyond rounding), and a client-billable expense needs an active
 * client and, when a project is given, a project the employee is assigned to that belongs to that client.
 *
 * <p>Nothing here changes what is paid: the expense amount is tax-inclusive and stays the amount claimed.
 */
@Component
@RequiredArgsConstructor
public class SupplementaryItemDetails {

    private final TaxCalculationService taxCalculationService;
    private final CurrencyRepository currencyRepository;
    private final ProjectCacheRepository projectCacheRepository;
    private final ClientService clientService;
    private final PmsClient pmsClient;
    private final CurrentUserService currentUserService;

    /** Tax on the expense. {@code item.amount}, date, category and currency must already be set. */
    public void applyTax(SupplementaryClaimItem item, SupplementaryClaimItemRequest request) {
        BigDecimal entered = request.taxAmount();
        if (entered != null && entered.signum() < 0) {
            throw new BusinessRuleViolationException("Tax cannot be negative.");
        }
        if (entered != null && entered.compareTo(item.getAmount()) > 0) {
            throw new BusinessRuleViolationException("Tax cannot exceed the amount paid.");
        }
        int scale = currencyRepository.findByCurrencyCodeIgnoreCase(item.getCurrencyCode())
                .map(c -> c.getDecimalPlaces() == null ? 2 : c.getDecimalPlaces())
                .orElse(2);
        TaxCalculationService.Result result = taxCalculationService.calculate(new TaxCalculationService.Input(
                item.getAmount(), scale, item.getExpenseDate(), item.getCategoryId(), request.taxCodeId(), entered,
                TaxTreatment.INCLUSIVE));

        String reason = trimmedOrNull(request.taxOverrideReason());
        boolean overridden = result.source() == TaxSource.EMPLOYEE_OVERRIDE;
        if (overridden && result.isOverrideBeyondTolerance() && reason == null) {
            throw new BusinessRuleViolationException("The tax differs from the tax code - add a reason.");
        }

        TaxCode code = result.taxCode();
        BigDecimal itc = code != null && code.getItcRecoverablePercent() != null ? code.getItcRecoverablePercent() : BigDecimal.ZERO;
        item.setTaxCodeId(code == null ? null : code.getTaxCodeId());
        item.setTaxCode(code == null ? null : code.getTaxCode());
        item.setTaxRatePercent(code == null ? null : code.getRatePercent());
        item.setCalculatedTaxAmount(result.calculatedTax());
        item.setTaxAmount(result.taxAmount());
        item.setNetAmount(item.getAmount().subtract(result.taxAmount()));
        item.setTaxSource(result.source());
        item.setTaxOverrideReason(overridden ? reason : null);
        item.setItcRecoverablePercent(itc);
        item.setRecoverableTaxAmount(result.taxAmount().multiply(itc).divide(BigDecimal.valueOf(100), scale, RoundingMode.HALF_UP));
        // The supplier's GSTIN is kept only when it is a well-formed GSTIN; the invoice number as printed.
        item.setSupplierGstin(TaxExtractor.normalizeGstin(request.supplierGstin()));
        item.setInvoiceNumber(trimmedOrNull(request.invoiceNumber()));
    }

    /**
     * Client billing. Not billable: the project is optional and defaults to the report's. Billable: same rules as a
     * report line item (a client or a project is required; the project must be one the employee is assigned to in PMS,
     * and belong to the chosen client; the client must be active in RMS).
     */
    public void applyClient(SupplementaryClaimItem item, SupplementaryClaimItemRequest request, UUID reportProjectId) {
        if (!Boolean.TRUE.equals(request.clientBillable())) {
            UUID projectId = request.projectId() != null ? request.projectId() : reportProjectId;
            if (projectId != null && !projectCacheRepository.existsById(projectId)) {
                throw new ResourceNotFoundException("Project not found.");
            }
            item.setClientBillable(false);
            item.setProjectId(projectId);
            item.setResolvedClientId(null);
            item.setResolvedClientName(null);
            return;
        }
        UUID projectId = request.projectId();
        UUID clientId = request.clientId();
        if (projectId == null && clientId == null) {
            throw new BusinessRuleViolationException("A client must be selected for a client-billable expense.");
        }
        UUID resolvedClientId = null;
        String resolvedClientName = null;
        if (projectId != null) {
            ProjectCache project = assignedProject(projectId);
            if (clientId != null && !clientId.equals(project.getClientId())) {
                throw new BusinessRuleViolationException("Project " + project.getProjectCode() + " does not belong to the selected client.");
            }
            resolvedClientId = project.getClientId();
            resolvedClientName = project.getClientName();
        }
        if (clientId != null) {
            ClientResponse client = clientService.getActiveClients().stream()
                    .filter(c -> clientId.equals(c.clientId()))
                    .findFirst()
                    .orElseThrow(() -> new BusinessRuleViolationException("The selected client was not found in RMS or is no longer active."));
            resolvedClientId = client.clientId();
            resolvedClientName = client.clientName();
        }
        item.setClientBillable(true);
        item.setProjectId(projectId);
        item.setResolvedClientId(resolvedClientId);
        item.setResolvedClientName(resolvedClientName);
    }

    /** A project the caller is assigned to in PMS, with its client as PMS reports it (cache row refreshed). */
    private ProjectCache assignedProject(UUID projectId) {
        ProjectCache project = projectCacheRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project not found."));
        Long pmsProjectId = project.getPmsProjectId();
        if (pmsProjectId == null) {
            throw new BusinessRuleViolationException("Project " + project.getProjectCode()
                    + " has no PMS reference and cannot be used for a client-billable expense.");
        }
        boolean assigned = pmsClient.getMyActiveProjects(currentUserService.getUmsUserId()).stream()
                .anyMatch(p -> pmsProjectId.equals(p.id()));
        if (!assigned) {
            throw new BusinessRuleViolationException("You are not currently assigned to project " + project.getProjectCode()
                    + " in PMS, or it is no longer active.");
        }
        PmsProjectDetailResponse pms = pmsClient.getProject(pmsProjectId)
                .orElseThrow(() -> new BusinessRuleViolationException("Project " + project.getProjectCode() + " could not be found in PMS."));
        if (pms.clientId() == null) {
            throw new BusinessRuleViolationException("Project " + project.getProjectCode() + " has no client associated with it in PMS.");
        }
        if (pms.name() != null) {
            project.setProjectName(pms.name());
        }
        if (pms.projectKey() != null) {
            project.setProjectCode(pms.projectKey());
        }
        project.setStatus(pms.status());
        project.setClientId(pms.clientId());
        project.setSyncedAt(LocalDateTime.now());
        return projectCacheRepository.save(project);
    }

    private static String trimmedOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
