package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.ExpenseReportResponse;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.PolicyViolation;
import com.expense_management_service.mapper.ExpenseReportMapper;
import com.expense_management_service.repository.PolicyViolationRepository;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Shared read-model assembly for {@code ExpenseReportResponse}, extracted so both {@code
 * ApprovalWorkflowServiceImpl} and {@code FinanceVerificationServiceImpl} render a report's
 * editable/deletable/policy-warning fields identically rather than duplicating the same two
 * repository queries in each.
 */
@Component
@RequiredArgsConstructor
public class ExpenseReportResponseFactory {

    private final ExpenseReportMapper expenseReportMapper;
    private final PolicyViolationRepository policyViolationRepository;

    public ExpenseReportResponse toResponse(ExpenseReport report) {
        var violations = policyViolationRepository.findByLineItem_Report_ReportId(report.getReportId());
        int unjustified = (int) violations.stream().filter(v -> v.getJustification() == null).count();
        return expenseReportMapper.toResponse(report, report.getReportStatus().isEditable(), report.getReportStatus().isDeletable(),
                violations.size(), unjustified);
    }

    /**
     * Same as {@link #toResponse(ExpenseReport)} for a whole page of reports, reading every report's
     * violations in one query instead of one query per report.
     */
    public List<ExpenseReportResponse> toResponses(List<ExpenseReport> reports) {
        if (reports.isEmpty()) {
            return List.of();
        }
        List<UUID> reportIds = reports.stream().map(ExpenseReport::getReportId).toList();
        Map<UUID, List<PolicyViolation>> byReport = policyViolationRepository.findByLineItem_Report_ReportIdIn(reportIds).stream()
                .collect(Collectors.groupingBy(v -> v.getLineItem().getReport().getReportId()));
        return reports.stream()
                .map(report -> {
                    var violations = byReport.getOrDefault(report.getReportId(), List.of());
                    int unjustified = (int) violations.stream().filter(v -> v.getJustification() == null).count();
                    return expenseReportMapper.toResponse(report, report.getReportStatus().isEditable(),
                            report.getReportStatus().isDeletable(), violations.size(), unjustified);
                })
                .toList();
    }
}
