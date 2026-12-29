package com.expense_management_service.service.impl;

import java.math.BigDecimal;
import java.util.List;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CashAdvanceAdjustmentRequest;
import com.expense_management_service.dto.response.CashAdvanceAdjustmentResponse;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CashAdvanceAdjustment;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.mapper.CashAdvanceAdjustmentMapper;
import com.expense_management_service.repository.CashAdvanceAdjustmentRepository;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.CashAdvanceAdjustmentService;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import com.expense_management_service.enums.PaymentRoutingStatus;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.service.ApprovalEventPublisher;
import com.expense_management_service.security.RoleConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class CashAdvanceAdjustmentServiceImpl implements CashAdvanceAdjustmentService {

    private final CashAdvanceBudgetMovements cashAdvanceBudgetMovements;

    private final CashAdvanceAdjustmentRepository cashAdvanceAdjustmentRepository;
    private final CashAdvanceRepository cashAdvanceRepository;
    private final ExpenseReportRepository expenseReportRepository;
    private final CashAdvanceAdjustmentMapper cashAdvanceAdjustmentMapper;
    private final CurrentUserService currentUserService;
    private final AuditLogRepository auditLogRepository;
    private final ApprovalEventPublisher approvalEventPublisher;
    private final CashAdvanceBalanceLedger cashAdvanceBalanceLedger;

    @Override
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public CashAdvanceAdjustmentResponse create(CashAdvanceAdjustmentRequest request) {
        if (!isFinanceCaller() && !isAdminCaller()) {
            throw new BusinessRuleViolationException("Only Finance Executives can process cash advance settlements");
        }
        String idempotencyKey = request.idempotencyKey() == null || request.idempotencyKey().isBlank()
                ? null
                : request.idempotencyKey().trim();
        if (idempotencyKey != null) {
            // A retry returns the adjustment the first call created. It must not apply the offset a second time.
            java.util.Optional<CashAdvanceAdjustment> earlier = cashAdvanceAdjustmentRepository.findByIdempotencyKey(idempotencyKey);
            if (earlier.isPresent()) {
                CashAdvanceAdjustment prior = earlier.get();
                boolean sameRequest = prior.getCashAdvance() != null
                        && prior.getCashAdvance().getAdvanceId().equals(request.advanceId())
                        && prior.getReport() != null
                        && prior.getReport().getReportId().equals(request.reportId())
                        && prior.getAdjustedAmount().compareTo(request.adjustedAmount()) == 0;
                if (!sameRequest) {
                    throw new BusinessRuleViolationException("This idempotency key was already used for a different adjustment.");
                }
                return cashAdvanceAdjustmentMapper.toResponse(prior);
            }
        }

        // Lock the advance first: two offsets on one advance run one at a time, and the balance read below is current.
        cashAdvanceRepository.findByIdForUpdate(request.advanceId());
        CashAdvance advance = findCashAdvance(request.advanceId());

        List<String> allowedStatuses = List.of(
                "DISBURSED", "IN_PROGRESS", "RECONCILIATION_PENDING", "SUBMITTED_FOR_REVIEW",
                "UNDER_REVIEW", "APPROVED", "SETTLEMENT_PENDING", "EXPENSE_SUBMITTED",
                "EXPENSE_VERIFIED", "PARTIALLY_SETTLED", "PARTIALLY_ADJUSTED",
                // Late bills on an overdue advance can be set against it; the advance stays OVERDUE until cleared.
                "OVERDUE"
        );
        String advStatusUpper = (advance.getStatus() != null) ? advance.getStatus().toUpperCase() : "";
        if (!allowedStatuses.contains(advStatusUpper)) {
            throw new BusinessRuleViolationException("Cash advance must be in an active post-disbursement status to perform settlement adjustment. Current status: " + advance.getStatus());
        }

        ExpenseReport report = findReport(request.reportId());
        if (report.getReportStatus() != ReportStatus.APPROVED && report.getReportStatus() != ReportStatus.CLOSED) {
            throw new BusinessRuleViolationException("Expense report must be fully approved and finance-verified before adjusting against a cash advance. Current report status: " + report.getReportStatus());
        }

        if (report.getPaymentRoutingStatus() == com.expense_management_service.enums.PaymentRoutingStatus.PAYMENT_COMPLETED) {
            throw new BusinessRuleViolationException("Expense report " + report.getReportNumber() + " is already paid, so it can no longer be offset.");
        }
        if (report.getEmployeeId() != null && advance.getEmployeeId() != null
                && !report.getEmployeeId().trim().equalsIgnoreCase(advance.getEmployeeId().trim())
                && !isAdminCaller()) {
            throw new BusinessRuleViolationException("Expense report employee (" + report.getEmployeeId()
                    + ") does not match cash advance employee (" + advance.getEmployeeId() + ")");
        }

        List<CashAdvanceAdjustment> existingAdjustments = cashAdvanceAdjustmentRepository.findByCashAdvance_AdvanceId(advance.getAdvanceId());
        boolean duplicate = existingAdjustments.stream().anyMatch(adj -> adj.isActive() && adj.getReport() != null && adj.getReport().getReportId().equals(report.getReportId()));
        if (duplicate) {
            throw new BusinessRuleViolationException("Expense report " + report.getReportId() + " has already been adjusted against cash advance " + advance.getAdvanceId());
        }
        // A reversed offset does not block a new one: the reversed row stays as history and the new row is active.
        // The database also refuses a second active row for the same advance and report (active_offset_key).

        // The balance comes from the records (amount, active offsets, repayments), so a stored value that drifted is corrected here.
        BigDecimal offsetsSoFar = CashAdvanceBalanceCalculator.activeOffsets(existingAdjustments);
        BigDecimal repaidSoFar = CashAdvanceBalanceCalculator.repaymentTotal(advance.getRepayments());
        BigDecimal currentBalance = CashAdvanceBalanceRules.ledgerBalance(advance, offsetsSoFar, repaidSoFar);

        BigDecimal adjustedAmount = request.adjustedAmount();
        if (adjustedAmount.signum() <= 0) {
            throw new BusinessRuleViolationException("An offset must be greater than zero.");
        }
        if (adjustedAmount.compareTo(currentBalance) > 0) {
            throw new BusinessRuleViolationException("Adjusted amount (" + adjustedAmount + ") cannot exceed cash advance outstanding balance (" + currentBalance + ")");
        }
        // The report's remaining claim: its employee-paid total (company-card lines never count) less the active offsets already applied to it, from any advance.
        // Without this, an offset could clear more than the report owes and pay the difference to nobody.
        BigDecimal reportOpen = ReimbursementCalculator.reimbursable(ReimbursementCalculator.employeePaidGross(expenseReportRepository, report),
                cashAdvanceAdjustmentRepository.findByReport_ReportId(report.getReportId()).stream()
                        .filter(CashAdvanceAdjustment::countsForReport).toList());
        if (adjustedAmount.compareTo(reportOpen) > 0) {
            throw new BusinessRuleViolationException("Offset " + adjustedAmount + " exceeds the amount still open on expense report "
                    + report.getReportNumber() + " (" + reportOpen + ").");
        }

        int decimals = advance.getCurrency() != null ? advance.getCurrency().getDecimalPlaces() : 2;
        BigDecimal newBalance = CashAdvanceBalanceRules.requireNonNegative(
                CashAdvanceBalanceRules.ledgerBalance(advance, offsetsSoFar.add(adjustedAmount), repaidSoFar), decimals);
        advance.setOutstandingBalance(newBalance);

        String previousStatus = advance.getStatus();
        advance.setStatus(cashAdvanceBalanceLedger.statusFor(advance, newBalance, decimals));
        cashAdvanceRepository.save(advance);

        CashAdvanceAdjustment entity = cashAdvanceAdjustmentMapper.toEntity(request);
        entity.setCashAdvance(advance);
        entity.setReport(report);
        entity.setAdjustedAmount(adjustedAmount);
        entity.setAdjustedAt(LocalDateTime.now());
        entity.setIdempotencyKey(idempotencyKey);
        String actingUser = currentUserService.getEmployeeId();
        if (entity.getAdjustedBy() == null || entity.getAdjustedBy().isBlank()) {
            entity.setAdjustedBy(actingUser);
        }

        CashAdvanceAdjustment saved = cashAdvanceAdjustmentRepository.save(entity);
        cashAdvanceBudgetMovements.moveAllocationToUtilized(advance, adjustedAmount, report);
        refreshReimbursable(report);

        auditLogRepository.save(AuditLog.builder()
                .entityName("CashAdvanceAdjustment")
                .entityId(saved.getAdjustmentId())
                .action("ADJUSTMENT_CREATED")
                .oldValue("Balance: " + currentBalance + ", Status: " + previousStatus)
                .newValue("Adjusted: " + adjustedAmount + ", NewBalance: " + advance.getOutstandingBalance() + ", Status: " + advance.getStatus())
                .performedBy(actingUser)
                .performedAt(LocalDateTime.now())
                .build());

        approvalEventPublisher.publish("CASH_ADVANCE_ADJUSTED", advance.getAdvanceId(), "amount=" + adjustedAmount + ", reportId=" + report.getReportId());

        return cashAdvanceAdjustmentMapper.toResponse(saved);
    }

    /**
     * An offset is a financial record and is not edited in place. Editing its amount or links would bypass the balance,
     * report-cap and audit rules that create() enforces. To change an offset, reverse it and create a new one. An update
     * that repeats the stored values is accepted and changes nothing.
     */
    @Override
    public CashAdvanceAdjustmentResponse update(UUID adjustmentId, CashAdvanceAdjustmentRequest request) {
        if (!isFinanceCaller() && !isAdminCaller()) {
            throw new BusinessRuleViolationException("Only Finance Executives can change cash advance settlements");
        }
        CashAdvanceAdjustment entity = findEntity(adjustmentId);
        if (!entity.isActive()) {
            throw new BusinessRuleViolationException("This offset is reversed and cannot be changed.");
        }
        assertNotPaid(entity.getReport());
        boolean sameAmount = entity.getAdjustedAmount() != null
                && entity.getAdjustedAmount().compareTo(request.adjustedAmount()) == 0;
        boolean sameAdvance = entity.getCashAdvance() != null
                && entity.getCashAdvance().getAdvanceId().equals(request.advanceId());
        boolean sameReport = entity.getReport() != null
                && entity.getReport().getReportId().equals(request.reportId());
        if (!(sameAmount && sameAdvance && sameReport)) {
            throw new BusinessRuleViolationException("An offset's amount and links cannot be edited. Reverse it and create a new offset.");
        }
        return cashAdvanceAdjustmentMapper.toResponse(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public CashAdvanceAdjustmentResponse getById(UUID adjustmentId) {
        return cashAdvanceAdjustmentMapper.toResponse(findEntity(adjustmentId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<CashAdvanceAdjustmentResponse> getAll() {
        return cashAdvanceAdjustmentRepository.findAll().stream().map(cashAdvanceAdjustmentMapper::toResponse).toList();
    }

    @Override
    public void delete(UUID adjustmentId) {
        reverse(adjustmentId, "Reversed by Finance (no reason given)");
    }

    @Override
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public CashAdvanceAdjustmentResponse reverse(UUID adjustmentId, String reason) {
        if (!isFinanceCaller() && !isAdminCaller()) {
            throw new BusinessRuleViolationException("Only Finance Executives can reverse cash advance settlements");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessRuleViolationException("A reason is required to reverse an offset.");
        }
        // Lock order is always advance first, then adjustment. The adjustment is loaded only AFTER the advance lock is
        // held, so a concurrent reversal that committed first is seen here (reversed = true) and refused cleanly.
        UUID advanceId = cashAdvanceAdjustmentRepository.findAdvanceIdOf(adjustmentId)
                .orElseThrow(() -> new ResourceNotFoundException("CashAdvanceAdjustment not found with id: " + adjustmentId));
        cashAdvanceRepository.findByIdForUpdate(advanceId);
        CashAdvanceAdjustment entity = findEntity(adjustmentId);
        if (!entity.isActive()) {
            throw new BusinessRuleViolationException("This offset is already reversed.");
        }
        assertNotPaid(entity.getReport());

        CashAdvance advance = entity.getCashAdvance();
        String actingUser = currentUserService.getEmployeeId();

        entity.setReversed(true);
        entity.setReversedAt(LocalDateTime.now());
        entity.setReversedBy(actingUser);
        entity.setReversalReason(reason.trim());
        cashAdvanceAdjustmentRepository.save(entity);

        if (advance != null) {
            // Recompute from the remaining active offsets and repayments rather than adding the amount back.
            List<CashAdvanceAdjustment> all = cashAdvanceAdjustmentRepository.findByCashAdvance_AdvanceId(advance.getAdvanceId());
            BigDecimal offsets = CashAdvanceBalanceCalculator.activeOffsets(all);
            BigDecimal repaid = CashAdvanceBalanceCalculator.repaymentTotal(advance.getRepayments());
            int decimals = advance.getCurrency() != null ? advance.getCurrency().getDecimalPlaces() : 2;
            BigDecimal restored = CashAdvanceBalanceRules.requireNonNegative(
                    CashAdvanceBalanceRules.ledgerBalance(advance, offsets, repaid), decimals);
            BigDecimal previousBalance = advance.getOutstandingBalance();
            advance.setOutstandingBalance(restored);
            advance.setStatus(cashAdvanceBalanceLedger.statusFor(advance, restored, decimals));
            cashAdvanceRepository.save(advance);
            if (entity.getAdjustedAmount() != null) {
                cashAdvanceBudgetMovements.reverseOffset(advance, entity.getAdjustedAmount(), entity.getReport());
            }
            auditLogRepository.save(AuditLog.builder()
                    .entityName("CashAdvance")
                    .entityId(advance.getAdvanceId())
                    .action("ADJUSTMENT_REVERSED")
                    .oldValue("Balance: " + previousBalance)
                    .newValue("Balance: " + restored + ", Status: " + advance.getStatus())
                    .performedBy(actingUser)
                    .performedAt(LocalDateTime.now())
                    .reason(reason.trim())
                    .build());
        }
        if (entity.getReport() != null) {
            refreshReimbursable(entity.getReport(), "Offset reversed: " + reason.trim(), actingUser);
        }
        auditLogRepository.save(AuditLog.builder()
                .entityName("CashAdvanceAdjustment")
                .entityId(adjustmentId)
                .action("ADJUSTMENT_REVERSED")
                .oldValue("Amount: " + entity.getAdjustedAmount() + ", Advance: " + (advance != null ? advance.getAdvanceId() : null))
                .newValue("Reversed")
                .performedBy(actingUser)
                .performedAt(LocalDateTime.now())
                .reason(reason.trim())
                .build());
        return cashAdvanceAdjustmentMapper.toResponse(entity);
    }

        private boolean isFinanceCaller() {
        try {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getAuthorities() != null) {
                return auth.getAuthorities().stream()
                        .anyMatch(a -> RoleConstants.ROLE_FINANCE.equals(a.getAuthority())
                                || RoleConstants.FINANCE.equals(a.getAuthority())
                                || RoleConstants.ROLE_FINANCE_EXECUTIVE.equals(a.getAuthority())
                                || RoleConstants.FINANCE_EXECUTIVE.equals(a.getAuthority()));
            }
        } catch (Exception e) {
            log.debug("Could not determine user authorities from security context", e);
        }
        return false;
    }

private boolean isAdminCaller() {
        try {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getAuthorities() != null) {
                return auth.getAuthorities().stream()
                        .anyMatch(a -> RoleConstants.ROLE_ADMIN.equals(a.getAuthority()) || RoleConstants.ADMIN.equals(a.getAuthority()));
            }
        } catch (Exception e) {
            log.debug("Could not determine user authorities from security context", e);
        }
        return false;
    }

    private CashAdvance findCashAdvance(UUID advanceId) {
        return cashAdvanceRepository.findById(advanceId)
                .orElseThrow(() -> new ResourceNotFoundException("CashAdvance not found with id: " + advanceId));
    }

    private ExpenseReport findReport(UUID reportId) {
        return expenseReportRepository.findById(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("ExpenseReport not found with id: " + reportId));
    }

    private CashAdvanceAdjustment findEntity(UUID adjustmentId) {
        return cashAdvanceAdjustmentRepository.findById(adjustmentId)
                .orElseThrow(() -> new ResourceNotFoundException("CashAdvanceAdjustment not found with id: " + adjustmentId));
    }

    /** Reimbursable = gross less this report's cash advance adjustments (BR-TAX-013). */
    private void refreshReimbursable(ExpenseReport report) {
        refreshReimbursable(report, "Offsets changed", null);
    }

    /**
     * Recalculates what the report still owes after an offset was created or reversed. If AP has not paid yet, the
     * report stays APPROVED_FOR_PAYMENT (or returns to it), so AP pays the new amount. AP must confirm the amount that
     * is owed now, because markPaymentCompleted refuses a mismatch. Every change is recorded on the report's audit trail.
     */
    private void refreshReimbursable(ExpenseReport report, String why, String actor) {
        BigDecimal before = report.getReimbursableAmount();
        PaymentRoutingStatus routingBefore = report.getPaymentRoutingStatus();
        report.setReimbursableAmount(ReimbursementCalculator.payable(ReimbursementCalculator.reimbursable(ReimbursementCalculator.employeePaidGross(expenseReportRepository, report),
                cashAdvanceAdjustmentRepository.findByReport_ReportId(report.getReportId()).stream()
                        .filter(CashAdvanceAdjustment::countsForReport).toList())));
        reconcilePaymentDue(report);
        expenseReportRepository.save(report);
        if (before == null || before.compareTo(report.getReimbursableAmount()) != 0
                || routingBefore != report.getPaymentRoutingStatus()) {
            auditLogRepository.save(AuditLog.builder()
                    .entityName("ExpenseReport")
                    .entityId(report.getReportId())
                    .action("REIMBURSEMENT_RECALCULATED")
                    .oldValue("Owed: " + before + ", Routing: " + routingBefore)
                    .newValue("Owed: " + report.getReimbursableAmount() + ", Routing: " + report.getPaymentRoutingStatus())
                    .reason(why)
                    .performedBy(actor != null ? actor : currentUserService.getEmployeeId())
                    .performedAt(LocalDateTime.now())
                    .build());
        }
    }

    /**
     * An offset made after approval can wipe out what the employee is owed, or (when removed)
     * restore it. AP's queue only ever holds reports with something to pay: a report left with
     * nothing to pay leaves it as "no payment due" (never "paid"), and one owing again rejoins it.
     */
    private void reconcilePaymentDue(ExpenseReport report) {
        if (report.getReportStatus() != ReportStatus.APPROVED) {
            return;
        }
        boolean owed = report.getReimbursableAmount() != null && report.getReimbursableAmount().signum() > 0;
        if (!owed && report.getPaymentRoutingStatus() == PaymentRoutingStatus.APPROVED_FOR_PAYMENT) {
            report.setPaymentRoutingStatus(PaymentRoutingStatus.NONE);
            report.setNoPaymentDue(true);
        } else if (owed && Boolean.TRUE.equals(report.getNoPaymentDue())
                && report.getPaymentRoutingStatus() == PaymentRoutingStatus.NONE) {
            report.setPaymentRoutingStatus(PaymentRoutingStatus.APPROVED_FOR_PAYMENT);
            report.setNoPaymentDue(false);
        }
    }

    private static void assertNotPaid(ExpenseReport report) {
        if (report != null && report.getPaymentRoutingStatus() == PaymentRoutingStatus.PAYMENT_COMPLETED) {
            throw new BusinessRuleViolationException("Expense report " + report.getReportNumber()
                    + " is already paid, so its cash advance adjustment can no longer be changed.");
        }
    }
}
