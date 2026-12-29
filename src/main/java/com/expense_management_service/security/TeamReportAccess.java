package com.expense_management_service.security;

import java.util.Objects;
import java.util.UUID;

import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.repository.EmployeeCacheRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.repository.ReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets a manager read (never change) a submitted report of one of their direct reports - the same team the manager's
 * "All Expenses" page lists (EmployeeCache.managerEmployeeId = caller). Drafts stay private to their owner.
 *
 * <p>Used two ways: from {@code @PreAuthorize} on the read-only report, line item and receipt endpoints, so a
 * Reporting Manager gets past the role gate only for their own team's reports; and from those services' "can view"
 * checks, which otherwise allow only the owner, an assigned approver or a privileged reviewer role.
 */
@Component("teamReportAccess")
@RequiredArgsConstructor
public class TeamReportAccess {

    private final EmployeeCacheRepository employeeCacheRepository;
    private final ExpenseReportRepository expenseReportRepository;
    private final ExpenseLineItemRepository expenseLineItemRepository;
    private final ReceiptRepository receiptRepository;
    private final CurrentUserService currentUserService;

    /** True when {@code callerEmployeeId} is the report owner's manager and the report has been submitted. */
    @Transactional(readOnly = true)
    public boolean isDirectManager(ExpenseReport report, String callerEmployeeId) {
        if (report == null || callerEmployeeId == null || callerEmployeeId.isBlank()
                || report.getReportStatus() == ReportStatus.DRAFT
                || Objects.equals(report.getEmployeeId(), callerEmployeeId)) {
            return false;
        }
        return employeeCacheRepository.findByEmployeeId(report.getEmployeeId())
                .map(owner -> owner.getManagerEmployeeId() != null
                        && callerEmployeeId.trim().equals(owner.getManagerEmployeeId().trim()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean canViewReport(UUID reportId) {
        return reportId != null && expenseReportRepository.findById(reportId)
                .map(r -> isDirectManager(r, callerId()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean canViewLineItem(UUID lineItemId) {
        return lineItemId != null && expenseLineItemRepository.findById(lineItemId)
                .map(li -> isDirectManager(li.getReport(), callerId()))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean canViewReceipt(UUID receiptId) {
        return receiptId != null && receiptRepository.findById(receiptId)
                .map(r -> isDirectManager(r.getReport(), callerId()))
                .orElse(false);
    }

    private String callerId() {
        try {
            return currentUserService.getEmployeeId();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
