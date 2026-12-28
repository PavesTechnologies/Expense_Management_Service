package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.LineItemReviewRequest;
import com.expense_management_service.dto.request.RejectReportRequest;
import com.expense_management_service.dto.response.ApprovalQueueItemResponse;
import com.expense_management_service.dto.response.BudgetEncumbranceOutcome;
import com.expense_management_service.dto.response.BudgetWarning;
import com.expense_management_service.dto.response.CardOverBudget;
import com.expense_management_service.dto.response.ApprovalLevelProgressResponse;
import com.expense_management_service.dto.response.ApprovalStatusResponse;
import com.expense_management_service.dto.response.CorrectionRequestResponse;
import com.expense_management_service.dto.response.ExpenseReportResponse;
import com.expense_management_service.dto.response.LineItemReviewResponse;
import com.expense_management_service.dto.response.PageResponse;
import com.expense_management_service.dto.response.PendingLineItemResponse;
import com.expense_management_service.dto.response.PendingSplitResponse;
import com.expense_management_service.dto.response.SplitReviewResponse;
import com.expense_management_service.entity.ApprovalAssignment;
import com.expense_management_service.entity.ApprovalFlow;
import com.expense_management_service.entity.ApprovalLevel;
import com.expense_management_service.entity.ApprovalLevelApprover;
import com.expense_management_service.entity.ApprovalLevelInstance;
import com.expense_management_service.entity.ApprovalLineItemReview;
import com.expense_management_service.entity.ApprovalSplitReview;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.entity.PolicyViolation;
import com.expense_management_service.entity.ExpenseSplit;
import com.expense_management_service.enums.ApproverSourceType;
import com.expense_management_service.enums.AssignmentStatus;
import com.expense_management_service.enums.LevelInstanceStatus;
import com.expense_management_service.enums.LevelQuorum;
import com.expense_management_service.enums.LevelType;
import com.expense_management_service.enums.LineItemReviewStatus;
import com.expense_management_service.enums.InvoiceHandoffStatus;
import com.expense_management_service.enums.PaymentRoutingStatus;
import com.expense_management_service.enums.ReportStatus;
import com.expense_management_service.mapper.ApprovalFlowMapper;
import com.expense_management_service.mapper.PolicyViolationMapper;
import com.expense_management_service.repository.ApprovalAssignmentRepository;
import com.expense_management_service.repository.ApprovalFlowRepository;
import com.expense_management_service.repository.ApprovalLevelInstanceRepository;
import com.expense_management_service.repository.ApprovalLineItemReviewRepository;
import com.expense_management_service.repository.ApprovalSplitReviewRepository;
import com.expense_management_service.repository.CashAdvanceAdjustmentRepository;
import com.expense_management_service.entity.AuditLog;
import com.expense_management_service.repository.CashAdvanceRepository;
import com.expense_management_service.repository.ExpenseReportRepository;
import com.expense_management_service.repository.PolicyViolationRepository;
import com.expense_management_service.entity.FinanceVerificationReview;
import com.expense_management_service.enums.FinanceVerificationStatus;
import com.expense_management_service.repository.FinanceVerificationReviewRepository;
import com.expense_management_service.service.FinanceVerificationService;

import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CashAdvanceAdjustment;
import com.expense_management_service.service.ApprovalEventPublisher;
import com.expense_management_service.service.ApprovalFlowResolutionService;
import com.expense_management_service.service.ApprovalWorkflowService;
import com.expense_management_service.service.ApproverSourceResolver;
import com.expense_management_service.service.BudgetEncumbranceService;
import com.expense_management_service.service.ChainCorrectnessService;
import com.expense_management_service.service.DelegationService;
import com.expense_management_service.service.LevelReviewStrategy;
import com.expense_management_service.service.MaterialChangeEvaluator;
import com.expense_management_service.service.TaxSnapshotService;
import com.expense_management_service.service.PolicyDecision;
import com.expense_management_service.service.PolicyEvaluationGateway;
import com.expense_management_service.service.SlaPolicyService;
import com.expense_management_service.common.BusinessDayCalculator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;
import com.expense_management_service.entity.CashAdvanceRepayment;

/**
 * The new Approval Flow Engine orchestrator. Replaces EP06's {@code ApprovalWorkflowServiceImpl}
 * (cost-center + amount-range matrix) entirely.
 * <p>
 * <b>Documented simplification on quorum + line-item granularity:</b> {@code ApprovalLineItemReview}
 * is keyed by (lineItem, levelInstance) - one shared review per line item per level, regardless of
 * how many approver entries that level has. This models SEQUENTIAL cleanly (each entryOrder gets its
 * own fresh pass over the line items - reviews reset to PENDING when their turn starts). ANY_OF is
 * exact ("first to complete a full pass wins"). ALL_OF is, for now, treated identically to ANY_OF -
 * true "every approver independently agrees on every line item" would need a review keyed by
 * (lineItem, levelInstance, assignment) instead of just (lineItem, levelInstance), which is a real
 * data-model change left for a future enhancement if strict ALL_OF-at-line-item-granularity is
 * actually needed.
 */
@Service
@RequiredArgsConstructor
@Transactional
@Slf4j
public class ApprovalWorkflowServiceImpl implements ApprovalWorkflowService {

    /** The business clock: real time in the business zone, or the development override. Tests replace it. */
    @Autowired
    private Clock clock = Clock.systemDefaultZone();

    private static final String MATRIX_STATUS_ACTIVE = "ACTIVE";
    /** Mirrors {@code ExpenseLineItemServiceImpl}'s line-item status constants — see {@link #refreshPolicyViolationsForReport}. */
    private static final String LINE_ITEM_STATUS_ACTIVE = "ACTIVE";
    private static final String LINE_ITEM_STATUS_BLOCKED = "BLOCKED";

    /** Report totals are stored in the organization base currency (sum of line baseAmount), so they are labelled with it. */
    @Value("${exchange.rate.base-currency}")
    private String baseCurrencyCode;

    @Value("${expense.submission.deadline-days:30}")
    private int submissionDeadlineDays = SubmissionDeadlinePolicy.DEFAULT_DEADLINE_DAYS;

    @jakarta.annotation.PostConstruct
    void validateSubmissionDeadlineConfig() {
        SubmissionDeadlinePolicy.requireValidDays(submissionDeadlineDays);
    }

    private final ExpenseReportRepository expenseReportRepository;
    private final ApprovalLevelInstanceRepository approvalLevelInstanceRepository;
    private final ApprovalAssignmentRepository approvalAssignmentRepository;
    private final ApprovalLineItemReviewRepository approvalLineItemReviewRepository;
    private final ApprovalSplitReviewRepository approvalSplitReviewRepository;
    private final PolicyViolationRepository policyViolationRepository;
    private final CashAdvanceBalanceLedger cashAdvanceBalanceLedger;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CashAdvanceAdjustmentRepository cashAdvanceAdjustmentRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.expense_management_service.repository.AuditLogRepository auditLogRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CashAdvanceRepository cashAdvanceRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FinanceVerificationReviewRepository financeVerificationReviewRepository;
    /** Source of the mandatory Finance Verification level (the catch-all flow's) - see materializeChain. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovalFlowRepository approvalFlowRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private FinanceVerificationService financeVerificationService;
    /** Authorizes policy exceptions when an approver approves every line at once (see bulkApprove). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.expense_management_service.service.PolicyViolationService policyViolationService;
    /** Tells whether the report's company card spend is over the trip limit (see assertOverLimitReason). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.expense_management_service.service.CorporateCardService corporateCardService;

    private final ApprovalFlowResolutionService approvalFlowResolutionService;
    private final ApproverSourceResolver approverSourceResolver;
    private final ChainCorrectnessService chainCorrectnessService;
    private final BudgetEncumbranceService budgetEncumbranceService;
    private final DelegationService delegationService;

    /** A manager may read their direct reports' submitted reports (see TeamReportAccess). Optional so tests can omit it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.expense_management_service.security.TeamReportAccess teamReportAccess;
    private final PolicyEvaluationGateway policyEvaluationGateway;
    private final ApprovalEventPublisher approvalEventPublisher;
    private final SlaPolicyService slaPolicyService;
    private final PolicyViolationMapper policyViolationMapper;
    private final List<LevelReviewStrategy> levelReviewStrategies;
    private final ExpenseReportResponseFactory expenseReportResponseFactory;
    private final MaterialChangeEvaluator materialChangeEvaluator;
    private final TaxSnapshotService taxSnapshotService;

    // ---------------------------------------------------------------------
    // Submission / resubmission
    // ---------------------------------------------------------------------

    @Override
    public ExpenseReportResponse submit(UUID reportId, String lateSubmissionReason, String overLimitReason, String overBudgetReason) {
        ExpenseReport report = findReport(reportId);
        String budgetReason = cardOverBudgetReason(report, overBudgetReason);

        if (report.getReportStatus() == ReportStatus.AWAITING_CORRECTION) {
            assertOverLimitReason(report, overLimitReason);
            return resubmitCorrection(report, budgetReason);
        }

        assertDraft(report);
        assertHasLineItems(report);
        assertWithinSubmissionDeadline(report, lateSubmissionReason);
        assertOverLimitReason(report, overLimitReason);
        if (report.getCostCenter() == null) {
            throw new IllegalArgumentException("Expense report has no cost center assigned");
        }
        // Rejects un-explained tax overrides and freezes every line's tax snapshot (rolled back with the submit).
        taxSnapshotService.freezeForSubmission(report);

        PolicyDecision decision = policyEvaluationGateway.evaluate(report);
        if (!decision.allowed()) {
            throw new IllegalArgumentException(decision.blockedReason() != null ? decision.blockedReason() : "Submission blocked by Policy Engine: " + decision.violations());
        }

        ApprovalFlow flow = approvalFlowResolutionService.resolveMatchingFlow(report);
        int cycle = nextSubmissionCycle(reportId);

        logBudgetWarnings(encumber(report, cycle, budgetReason));
        materializeChain(report, flow, cycle);
        chainCorrectnessService.applyCorrectnessPasses(report, cycle);

        report.setReportStatus(ReportStatus.PENDING_APPROVAL);
        report.setSubmittedAt(LocalDateTime.now());
        expenseReportRepository.save(report);

        activateNextEligibleLevel(report, cycle, null);
        approvalEventPublisher.publish("REPORT_SUBMITTED", reportId, "flow=" + flow.getFlowId() + " cycle=" + cycle);
        updateCashAdvanceStatusForReportSubmission(report);

        log.info("Submitted expense report {} for approval (cycle {}, flow {})", reportId, cycle, flow.getFlowId());
        return toResponse(findReport(reportId));
    }

    /** Shortest late-submission reason accepted - enough for a real explanation, same as a Finance override reason. */
    static final int MIN_LATE_REASON_LENGTH = 10;

    /**
     * Submission deadline. Advance-linked reports: advance disbursement date + configured days (no clock until the
     * advance is disbursed). Regular reports: trip end date + configured days. A Finance extension replaces the
     * computed date, and a Finance reopen lifts the check entirely.
     * <p>
     * Past the deadline the employee can still submit by giving a reason for the delay: the reason is stored on the
     * report (approvers see it) and in the audit log. Without a reason the submit is refused.
     */
    private void assertWithinSubmissionDeadline(ExpenseReport report, String lateSubmissionReason) {
        // Re-checked at submit: the period end may have been saved on an earlier day. Finance extensions and reopens
        // only move the submission deadline, so they never allow a future reporting period.
        ExpenseReportServiceImpl.assertReportingPeriod(report.getReportingPeriodStart(), report.getReportingPeriodEnd(),
                LocalDate.now(clock));
        CashAdvance advance = report.getCashAdvance();
        boolean linked = CorporateCardServiceImpl.hasCashAdvance(report);
        if (!linked && report.getTripEndDate() == null) {
            throw new BusinessRuleViolationException("Enter the estimated trip end date before submitting this report.");
        }
        LocalDate disbursedOn = linked && advance.getDisbursedAt() != null ? advance.getDisbursedAt().toLocalDate() : null;
        // Finance overrides live on the report, so they apply to this report only (an advance can have several reports).
        LocalDate extendedUntil = report.getExpenseDeadlineExtendedUntil();
        boolean reopened = report.isExpenseDeadlineReopened();

        if (linked && disbursedOn == null && extendedUntil == null) {
            // Advance not yet disbursed: the expense clock has not started, so there is no deadline to miss.
            return;
        }

        LocalDate today = LocalDate.now(clock);
        if (SubmissionDeadlinePolicy.isOverdue(report.getTripEndDate(), linked, disbursedOn, extendedUntil, reopened,
                submissionDeadlineDays, today)) {
            LocalDate deadline = SubmissionDeadlinePolicy.effectiveDeadline(report.getTripEndDate(), linked, disbursedOn,
                    extendedUntil, submissionDeadlineDays);
            String reason = lateSubmissionReason == null ? "" : lateSubmissionReason.trim();
            if (reason.length() < MIN_LATE_REASON_LENGTH) {
                throw new BusinessRuleViolationException("The submission deadline for this report was " + deadline
                        + ". Give a reason for the late submission (at least " + MIN_LATE_REASON_LENGTH
                        + " characters) to submit it.");
            }
            report.setLateSubmissionReason(reason);
            recordLateSubmission(report, deadline, reason);
        }
    }

    /** Audit action holding the employee's reason for company card spend over a cost center's budget. */
    static final String CARD_OVER_BUDGET_REASON_ACTION = "CARD_OVER_BUDGET_REASON";

    /**
     * The reason to submit with when company card spend takes a cost center over its budget: the one given now, else
     * the latest one given on an earlier submit of this report; null when there is none (then the budget check stays
     * strict and asks for one if it is needed). A reason given now must be at least
     * {@link #MIN_OVER_LIMIT_REASON_LENGTH} characters.
     */
    private String cardOverBudgetReason(ExpenseReport report, String overBudgetReason) {
        String reason = overBudgetReason == null ? "" : overBudgetReason.trim();
        if (!reason.isEmpty()) {
            if (reason.length() < MIN_OVER_LIMIT_REASON_LENGTH) {
                throw new BusinessRuleViolationException("Give a reason for the company card spend over budget of at least "
                        + MIN_OVER_LIMIT_REASON_LENGTH + " characters.");
            }
            return reason;
        }
        if (auditLogRepository == null) {
            return null;
        }
        return auditLogRepository.findByEntityNameAndActionAndEntityIdInOrderByPerformedAtDesc("ExpenseReport",
                        CARD_OVER_BUDGET_REASON_ACTION, List.of(report.getReportId())).stream()
                .map(AuditLog::getReason).filter(r -> r != null && !r.isBlank()).findFirst().orElse(null);
    }

    /** Reserves the report's budget; with a reason, company card spend may take a cost center over its budget. */
    private BudgetEncumbranceOutcome encumber(ExpenseReport report, int cycle, String budgetReason) {
        if (budgetReason == null) {
            return budgetEncumbranceService.validateAndEncumber(report, cycle);
        }
        BudgetEncumbranceOutcome outcome = budgetEncumbranceService.validateAndEncumber(report, cycle, true);
        recordCardOverBudget(report, budgetReason, outcome == null ? List.of() : outcome.cardOverBudget());
        return outcome;
    }

    /** Audit trail (and approvers' view) of company card spend that went over a cost center's budget, with the reason. */
    private void recordCardOverBudget(ExpenseReport report, String reason, List<CardOverBudget> overBudget) {
        if (overBudget == null || overBudget.isEmpty()) {
            return;
        }
        String detail = overBudget.stream()
                .map(o -> o.costCenterCode() + " over by " + o.overBy().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())
                .collect(java.util.stream.Collectors.joining("; "));
        log.warn("Report {}: company card spend over budget accepted with reason ({})", report.getReportId(), detail);
        approvalEventPublisher.publish("CARD_SPEND_OVER_BUDGET", report.getReportId(), detail);
        if (auditLogRepository == null) {
            return;
        }
        auditLogRepository.save(AuditLog.builder()
                .entityName("ExpenseReport")
                .entityId(report.getReportId())
                .action(CARD_OVER_BUDGET_REASON_ACTION)
                .oldValue(detail)
                .newValue(reason)
                .performedBy(report.getEmployeeId())
                .performedAt(LocalDateTime.now())
                .reason(reason.length() > 500 ? reason.substring(0, 500) : reason)
                .build());
    }

    /** Shortest reason accepted for going over a company card's spending limit, same as a late-submission reason. */
    static final int MIN_OVER_LIMIT_REASON_LENGTH = 10;

    /**
     * Company card spend over the trip's spending limit never blocks a report (the bank has already paid), but the
     * employee must say why: the reason is kept in the report's audit trail and shown to every approver and Finance next
     * to the over-limit banner. A reason given on an earlier submit of the same report is enough; a new one replaces it.
     */
    private void assertOverLimitReason(ExpenseReport report, String overLimitReason) {
        String reason = overLimitReason == null ? "" : overLimitReason.trim();
        if (corporateCardService == null || !corporateCardService.isOverCardLimit(report.getReportId())) {
            return;
        }
        if (reason.isEmpty() && hasOverLimitReason(report)) {
            return;
        }
        if (reason.length() < MIN_OVER_LIMIT_REASON_LENGTH) {
            throw new BusinessRuleViolationException("Company card spend on this trip is over its spending limit. Give a reason"
                    + " for the extra spend (at least " + MIN_OVER_LIMIT_REASON_LENGTH + " characters) to submit the report.");
        }
        if (auditLogRepository == null) {
            return;
        }
        auditLogRepository.save(AuditLog.builder()
                .entityName("ExpenseReport")
                .entityId(report.getReportId())
                .action(com.expense_management_service.service.CorporateCardService.OVER_LIMIT_REASON_ACTION)
                .newValue(reason)
                .performedBy(report.getEmployeeId())
                .performedAt(LocalDateTime.now())
                .reason(reason.length() > 500 ? reason.substring(0, 500) : reason)
                .build());
    }

    /** Report statuses in which the owner may still change their over-limit reason: nothing has been decided yet. */
    static final java.util.Set<ReportStatus> OVER_LIMIT_REASON_EDITABLE = java.util.EnumSet.of(ReportStatus.DRAFT,
            ReportStatus.PENDING_APPROVAL, ReportStatus.AWAITING_CORRECTION, ReportStatus.QUERY_RAISED, ReportStatus.POLICY_REJECTED);

    @Override
    public String updateOverLimitReason(UUID reportId, String actingEmployeeId, String overLimitReason) {
        ExpenseReport report = findReport(reportId);
        if (!Objects.equals(report.getEmployeeId(), actingEmployeeId)) {
            throw new AccessDeniedException("Only the report's owner may change the reason for the extra card spend");
        }
        if (!OVER_LIMIT_REASON_EDITABLE.contains(report.getReportStatus())) {
            throw new BusinessRuleViolationException("This report is " + report.getReportStatus()
                    + ", so the reason for the extra card spend can no longer be changed.");
        }
        if (corporateCardService == null || !corporateCardService.isOverCardLimit(reportId)) {
            throw new BusinessRuleViolationException("Company card spend on this report is within its limit, so no reason is needed.");
        }
        String reason = overLimitReason == null ? "" : overLimitReason.trim();
        if (reason.length() < MIN_OVER_LIMIT_REASON_LENGTH) {
            throw new BusinessRuleViolationException("Give a reason for the extra spend of at least "
                    + MIN_OVER_LIMIT_REASON_LENGTH + " characters.");
        }
        if (auditLogRepository == null) {
            throw new IllegalStateException("Audit log is not available");
        }
        String previous = auditLogRepository.findByEntityNameAndActionAndEntityIdInOrderByPerformedAtDesc("ExpenseReport",
                        com.expense_management_service.service.CorporateCardService.OVER_LIMIT_REASON_ACTION, List.of(reportId))
                .stream().map(AuditLog::getNewValue).filter(Objects::nonNull).findFirst().orElse(null);
        if (reason.equals(previous)) {
            return reason;
        }
        auditLogRepository.save(AuditLog.builder()
                .entityName("ExpenseReport")
                .entityId(reportId)
                .action(com.expense_management_service.service.CorporateCardService.OVER_LIMIT_REASON_ACTION)
                .oldValue(previous)
                .newValue(reason)
                .performedBy(actingEmployeeId)
                .performedAt(LocalDateTime.now())
                .reason(reason.length() > 500 ? reason.substring(0, 500) : reason)
                .build());
        log.info("Over-limit reason of report {} changed by {}", reportId, actingEmployeeId);
        return reason;
    }

    private boolean hasOverLimitReason(ExpenseReport report) {
        return auditLogRepository != null && !auditLogRepository.findByEntityNameAndActionAndEntityIdInOrderByPerformedAtDesc(
                "ExpenseReport", com.expense_management_service.service.CorporateCardService.OVER_LIMIT_REASON_ACTION,
                List.of(report.getReportId())).isEmpty();
    }

    /** Audit trail for a late submission: who submitted, the missed deadline and the employee's reason. */
    private void recordLateSubmission(ExpenseReport report, LocalDate deadline, String reason) {
        approvalEventPublisher.publish("REPORT_SUBMITTED_LATE", report.getReportId(), "deadline=" + deadline);
        if (auditLogRepository == null) {
            return;
        }
        auditLogRepository.save(AuditLog.builder()
                .entityName("ExpenseReport")
                .entityId(report.getReportId())
                .action("SUBMITTED_LATE")
                .oldValue("deadline=" + deadline)
                .newValue("submittedOn=" + LocalDate.now(clock))
                .performedBy(report.getEmployeeId())
                .performedAt(LocalDateTime.now())
                .reason(reason)
                .build());
    }

    /**
     * Employee resubmits after Needs Correction/Query (§2.8/§4.3). Manager-originated correction:
     * resume in place if the same flow still matches, else full restart - unchanged. Finance-
     * originated correction (Finance Verification): resume Finance in place only if BOTH the same
     * flow still matches AND {@code MaterialChangeEvaluator} finds no material change - otherwise
     * full restart back at Manager, since a client-billable flip (for one example) is never a
     * flow-matching criterion at all but must still force re-approval.
     */
    private ExpenseReportResponse resubmitCorrection(ExpenseReport report, String budgetReason) {
        taxSnapshotService.freezeForSubmission(report);
        PolicyDecision decision = policyEvaluationGateway.evaluate(report);
        if (!decision.allowed()) {
            throw new IllegalArgumentException(decision.blockedReason() != null ? decision.blockedReason() : "Resubmission blocked by Policy Engine: " + decision.violations());
        }

        int currentCycle = currentSubmissionCycle(report.getReportId());
        var currentInstances = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(report.getReportId(), currentCycle);
        UUID currentFlowId = currentInstances.isEmpty() ? null : currentInstances.get(0).getFlowId();
        ApprovalLevelInstance correctionSourceInstance = currentInstances.stream()
                .filter(i -> i.getStatus() == LevelInstanceStatus.ACTIVE)
                .findFirst()
                .orElse(null);
        LevelType correctionSourceLevelType = correctionSourceInstance != null ? correctionSourceInstance.getLevelType() : LevelType.APPROVAL;

        ApprovalFlow rematchedFlow = approvalFlowResolutionService.resolveMatchingFlow(report);
        boolean sameFlow = rematchedFlow.getFlowId().equals(currentFlowId);

        boolean restart;
        if (correctionSourceLevelType == LevelType.FINANCE_VERIFICATION) {
            boolean materialChange = correctionSourceInstance != null
                    && materialChangeEvaluator.hasMaterialChange(report, correctionSourceInstance);
            restart = !sameFlow || materialChange;
        } else {
            restart = !sameFlow;
        }

        return restart ? fullRestart(report, rematchedFlow, budgetReason) : resumeInPlace(report, currentCycle, budgetReason);
    }

    private ExpenseReportResponse resumeInPlace(ExpenseReport report, int cycle, String budgetReason) {
        var activeInstance = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleAndStatus(report.getReportId(), cycle, LevelInstanceStatus.ACTIVE)
                .orElseThrow(() -> new IllegalStateException(
                        "Report " + report.getReportId() + " is AWAITING_CORRECTION but has no ACTIVE level instance"));

        // Production-readiness audit, Parts 1-3: this is the ONLY correction path that can change
        // budget-impacting data (amounts, Cost Centers, added/removed splits) without going through
        // fullRestart's materialize-a-new-cycle path - resolveMatchingFlow re-matching the same flow
        // says nothing about whether the underlying splits changed. Must run BEFORE the existing
        // NEEDS_CORRECTION-only reset below, so a review reset here for a material change is not
        // then skipped by that narrower check.
        if (budgetReason == null) {
            budgetEncumbranceService.reconcileForCycle(report, cycle);
        } else {
            recordCardOverBudget(report, budgetReason, budgetEncumbranceService.reconcileForCycle(report, cycle, true));
        }
        if (activeInstance.getLevelType() == LevelType.APPROVAL) {
            reconcileSplitOwnerApprovals(report, activeInstance);
        }

        // BR-TAX-010: a tax-only change is not material for approvers but Finance re-verifies that line.
        LevelReviewStrategy strategy = resolveStrategy(activeInstance.getLevelType());
        strategy.reopenReviewsForRevisedTax(activeInstance)
                .forEach(taxSnapshotService::recordFinanceVerificationReset);
        strategy.resumeCorrectedReviews(activeInstance);
        // Every line changed or added during the correction is reviewed again at this level - not
        // just the ones the reviewer flagged.
        strategy.reopenReviewsForRevisedLines(activeInstance).forEach(line -> approvalEventPublisher.publish(
                "LINE_ITEM_REOPENED", report.getReportId(), "lineItem=" + line.getLineItemId() + " reason=revised"));
        strategy.addReviewsForNewLines(activeInstance, report.getExpenseLineItems()).forEach(line -> approvalEventPublisher.publish(
                "LINE_ITEM_REOPENED", report.getReportId(), "lineItem=" + line.getLineItemId() + " reason=added"));
        resumeCorrectedSplitReviews(activeInstance);

        report.setReportStatus(activeInstance.getLevelType() == LevelType.FINANCE_VERIFICATION
                ? ReportStatus.PENDING_FINANCE_VERIFICATION : ReportStatus.PENDING_APPROVAL);
        expenseReportRepository.save(report);
        approvalEventPublisher.publish("REPORT_RESUMED", report.getReportId(), "level=" + activeInstance.getLevelOrder());
        if (activeInstance.getLevelType() == LevelType.FINANCE_VERIFICATION) {
            approvalEventPublisher.publish("VERIFICATION_QUERY_RESOLVED", report.getReportId(), "level=" + activeInstance.getLevelOrder());
        }

        log.info("Report {} resumed in place at level {} (same flow still matches)", report.getReportId(), activeInstance.getLevelOrder());
        return toResponse(findReport(report.getReportId()));
    }

    private ExpenseReportResponse fullRestart(ExpenseReport report, ApprovalFlow newFlow, String budgetReason) {
        int oldCycle = currentSubmissionCycle(report.getReportId());
        cancelAllOpenInstances(report, oldCycle);

        int newCycle = oldCycle + 1;
        logBudgetWarnings(encumber(report, newCycle, budgetReason));
        materializeChain(report, newFlow, newCycle);
        chainCorrectnessService.applyCorrectnessPasses(report, newCycle);

        report.setReportStatus(ReportStatus.PENDING_APPROVAL);
        expenseReportRepository.save(report);
        activateNextEligibleLevel(report, newCycle, null);
        approvalEventPublisher.publish("REPORT_RESTARTED", report.getReportId(), "newFlow=" + newFlow.getFlowId() + " cycle=" + newCycle);

        log.info("Report {} full-restarted (a corrected line changed the matched flow): cycle {} -> {}, flow -> {}",
                report.getReportId(), oldCycle, newCycle, newFlow.getFlowId());
        return toResponse(findReport(report.getReportId()));
    }

    // ---------------------------------------------------------------------
    // Recall / Cancel (§6) - one unified restriction: blocked once any level has approved
    // ---------------------------------------------------------------------

    @Override
    public ExpenseReportResponse recall(UUID reportId, String actingEmployeeId) {
        ExpenseReport report = findReport(reportId);
        assertOwner(report, actingEmployeeId);
        if (!isWithdrawable(report)) {
            throw new IllegalArgumentException(withdrawalBlockedMessage(report));
        }

        cancelAllOpenInstances(report, currentSubmissionCycle(reportId));
        report.setReportStatus(ReportStatus.DRAFT);
        expenseReportRepository.save(report);
        approvalEventPublisher.publish("REPORT_RECALLED", reportId, "by=" + actingEmployeeId);

        log.info("Report {} recalled to DRAFT by {}", reportId, actingEmployeeId);
        return toResponse(findReport(reportId));
    }

    @Override
    public ExpenseReportResponse cancel(UUID reportId, String actingEmployeeId) {
        ExpenseReport report = findReport(reportId);
        assertOwner(report, actingEmployeeId);
        if (!isCancelEligible(report)) {
            throw new IllegalArgumentException(withdrawalBlockedMessage(report));
        }

        if (report.getReportStatus() != ReportStatus.DRAFT) {
            cancelAllOpenInstances(report, currentSubmissionCycle(reportId));
        }
        report.setReportStatus(ReportStatus.CANCELLED);
        expenseReportRepository.save(report);
        approvalEventPublisher.publish("REPORT_CANCELLED", reportId, "by=" + actingEmployeeId);

        log.info("Report {} cancelled by {}", reportId, actingEmployeeId);
        return toResponse(findReport(reportId));
    }

    // ---------------------------------------------------------------------
    // Line-item review (§4.7) - the real unit of approver action
    // ---------------------------------------------------------------------

    @Override
    public ExpenseReportResponse reviewLineItem(UUID reportId, UUID lineItemId, String actingEmployeeId, LineItemReviewRequest request) {
        assertNotOwnReport(findReport(reportId), actingEmployeeId);
        if (request.decision() == LineItemReviewStatus.PENDING) {
            throw new IllegalArgumentException("decision must be APPROVED or NEEDS_CORRECTION");
        }
        if (request.decision() == LineItemReviewStatus.NEEDS_CORRECTION
                && (request.comment() == null || request.comment().isBlank())) {
            throw new IllegalArgumentException("A comment is required when flagging a line item as Needs Correction");
        }

        ExpenseReport report = findReport(reportId);
        int cycle = currentSubmissionCycle(reportId);
        ApprovalLevelInstance activeInstance = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleAndStatus(reportId, cycle, LevelInstanceStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("Report " + reportId + " has no level currently active for review"));
        if (activeInstance.getLevelType() != LevelType.APPROVAL) {
            if (activeInstance.getLevelType() == LevelType.FINANCE_VERIFICATION && financeVerificationService != null) {
                if (request.decision() == LineItemReviewStatus.APPROVED) {
                    return financeVerificationService.verifyLineItem(reportId, lineItemId, actingEmployeeId);
                } else if (request.decision() == LineItemReviewStatus.NEEDS_CORRECTION) {
                    return financeVerificationService.queryLineItem(reportId, lineItemId, actingEmployeeId, request.comment());
                }
            }
            throw new IllegalArgumentException("Report " + reportId + "'s active level is a Finance Verification level - "
                    + "use the Finance Verification API, not the generic approval review endpoint");
        }

        // Split-owner assignments (Phase 4) are deliberately excluded here - they exist ONLY to
        // track a Cost Center Owner's own splits, never as a stand-in completer for the shared
        // line-item review, even when the same person's approverId also happens to be resolvable
        // there. Without this exclusion, a split-owner reviewing an (also-shared) line item would
        // have completeLevelOrAdvanceSequential wrongly mark their OWN split-owner assignment
        // COMPLETED, even though their actual splits are still untouched.
        ApprovalAssignment authorizing = approvalAssignmentRepository.findByLevelInstance_InstanceId(activeInstance.getInstanceId())
                .stream()
                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE)
                .filter(a -> a.getSplitReviews().isEmpty())
                .filter(a -> delegationService.canAct(actingEmployeeId, a.getApproverId()))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException(
                        "You are not an active approver (or delegate) for this report's current level"));

        ApprovalLineItemReview review = approvalLineItemReviewRepository
                .findByLineItem_LineItemIdAndLevelInstance_InstanceId(lineItemId, activeInstance.getInstanceId())
                .orElseThrow(() -> new ResourceNotFoundException("No pending review for line item " + lineItemId + " at this level"));
        if (review.getStatus() != LineItemReviewStatus.PENDING) {
            throw new IllegalArgumentException("This line item has already been reviewed at this level: " + review.getStatus());
        }

        review.setStatus(request.decision());
        review.setComment(request.comment());
        review.setActedBy(actingEmployeeId.equals(authorizing.getApproverId()) ? null : actingEmployeeId);
        review.setActionedAt(LocalDateTime.now());
        approvalLineItemReviewRepository.save(review);
        // comment= last: the audit listener keeps it as the reason, so an approver's correction
        // request survives in the report history after this review row is reused on resume.
        approvalEventPublisher.publish("LINE_ITEM_REVIEWED", reportId,
                "lineItem=" + lineItemId + " decision=" + request.decision() + " by=" + actingEmployeeId
                        + (request.comment() != null && !request.comment().isBlank() ? " comment=" + request.comment() : ""));

        if (request.decision() == LineItemReviewStatus.NEEDS_CORRECTION) {
            report.setReportStatus(ReportStatus.AWAITING_CORRECTION);
            expenseReportRepository.save(report);
            approvalEventPublisher.publish("REPORT_AWAITING_CORRECTION", reportId, "lineItem=" + lineItemId);
            return toResponse(findReport(reportId));
        }

        if (isInstanceFullyApproved(activeInstance)) {
            completeLevelOrAdvanceSequential(report, activeInstance, authorizing, cycle);
        }
        return toResponse(findReport(reportId));
    }

    // ---------------------------------------------------------------------
    // Split review (Phase 4) - the Cost Center Owner's per-split decision, independent of
    // reviewLineItem. Keyed by (split, assignment) rather than a level-wide shared row, so one
    // owner's rejection of their own split can never block a different owner's (or the normal
    // track's) ability to act at the same level.
    // ---------------------------------------------------------------------

    @Override
    public ExpenseReportResponse reviewSplit(UUID reportId, UUID splitId, String actingEmployeeId, LineItemReviewRequest request) {
        assertNotOwnReport(findReport(reportId), actingEmployeeId);
        if (request.decision() == LineItemReviewStatus.PENDING) {
            throw new IllegalArgumentException("decision must be APPROVED or NEEDS_CORRECTION");
        }
        if (request.decision() == LineItemReviewStatus.NEEDS_CORRECTION
                && (request.comment() == null || request.comment().isBlank())) {
            throw new IllegalArgumentException("A comment is required when flagging a split as Needs Correction");
        }

        ExpenseReport report = findReport(reportId);
        int cycle = currentSubmissionCycle(reportId);
        ApprovalLevelInstance activeInstance = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleAndStatus(reportId, cycle, LevelInstanceStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("Report " + reportId + " has no level currently active for review"));
        if (activeInstance.getLevelType() != LevelType.APPROVAL) {
            throw new IllegalArgumentException("Report " + reportId + "'s active level is a Finance Verification level - "
                    + "splits are only reviewable at an Approval level");
        }

        ApprovalAssignment authorizing = approvalAssignmentRepository.findByLevelInstance_InstanceId(activeInstance.getInstanceId())
                .stream()
                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE)
                .filter(a -> !a.getSplitReviews().isEmpty())
                .filter(a -> a.getSplitReviews().stream().anyMatch(r -> r.getSplit().getSplitId().equals(splitId)))
                .filter(a -> delegationService.canAct(actingEmployeeId, a.getApproverId()))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException(
                        "You are not the active Cost Center Owner (or delegate) for this split at this report's current level"));

        ApprovalSplitReview review = approvalSplitReviewRepository
                .findBySplit_SplitIdAndAssignment_AssignmentId(splitId, authorizing.getAssignmentId())
                .orElseThrow(() -> new ResourceNotFoundException("No pending review for split " + splitId + " at this level"));
        if (review.getSplit().getRemovedAt() != null) {
            throw new IllegalArgumentException("This split was removed from the allocation during correction and no longer needs review.");
        }
        if (review.getStatus() != LineItemReviewStatus.PENDING) {
            throw new IllegalArgumentException("This split has already been reviewed at this level: " + review.getStatus());
        }

        review.setStatus(request.decision());
        review.setComment(request.comment());
        review.setActedBy(actingEmployeeId.equals(authorizing.getApproverId()) ? null : actingEmployeeId);
        review.setActionedAt(LocalDateTime.now());
        approvalSplitReviewRepository.save(review);
        approvalEventPublisher.publish("SPLIT_REVIEWED", reportId,
                "split=" + splitId + " decision=" + request.decision() + " by=" + actingEmployeeId);

        if (request.decision() == LineItemReviewStatus.NEEDS_CORRECTION) {
            report.setReportStatus(ReportStatus.AWAITING_CORRECTION);
            expenseReportRepository.save(report);
            approvalEventPublisher.publish("REPORT_AWAITING_CORRECTION", reportId, "split=" + splitId);
            return toResponse(findReport(reportId));
        }

        boolean assignmentDone = approvalSplitReviewRepository.findByAssignment_AssignmentId(authorizing.getAssignmentId())
                .stream().allMatch(r -> r.getStatus() == LineItemReviewStatus.APPROVED);
        if (assignmentDone) {
            completeSplitOwnerAssignment(report, activeInstance, authorizing, cycle);
        }
        return toResponse(findReport(reportId));
    }

    // ---------------------------------------------------------------------
    // Whole-report Reject (§6) - terminal, distinct from Needs Correction
    // ---------------------------------------------------------------------

    @Override
    public ExpenseReportResponse rejectReport(UUID reportId, String actingEmployeeId, RejectReportRequest request) {
        assertNotOwnReport(findReport(reportId), actingEmployeeId);
        ExpenseReport report = findReport(reportId);
        int cycle = currentSubmissionCycle(reportId);
        ApprovalLevelInstance activeInstance = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleAndStatus(reportId, cycle, LevelInstanceStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("Report " + reportId + " has no level currently active"));

        boolean authorized = approvalAssignmentRepository.findByLevelInstance_InstanceId(activeInstance.getInstanceId())
                .stream()
                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE)
                .anyMatch(a -> delegationService.canAct(actingEmployeeId, a.getApproverId()));
        if (!authorized) {
            throw new AccessDeniedException("You are not an active approver (or delegate) for this report's current level");
        }

        cancelAllOpenInstances(report, cycle);
        report.setReportStatus(ReportStatus.REJECTED);
        report.setRejectedBy(actingEmployeeId);
        report.setRejectionComment(request.comment());
        report.setRejectedAt(LocalDateTime.now());
        expenseReportRepository.save(report);
        approvalEventPublisher.publish("REPORT_REJECTED", reportId, "by=" + actingEmployeeId + " comment=" + request.comment());

        log.info("Report {} rejected (terminal) by {} - comment: {}", reportId, actingEmployeeId, request.comment());
        return toResponse(findReport(reportId));
    }

    // ---------------------------------------------------------------------
    // My Queue (§1.5/§9.1) - presence-based
    // ---------------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ApprovalQueueItemResponse> getMyQueue(String actingEmployeeId, Pageable pageable) {
        Set<String> approverIds = delegationService.resolveApproverIdsActingFor(actingEmployeeId);

        Page<UUID> reportIdsPage = approvalAssignmentRepository
                .findDistinctReportIdsByStatusAndApproverIdIn(AssignmentStatus.ACTIVE, approverIds, pageable);

        List<ApprovalQueueItemResponse> items = reportIdsPage.getContent().stream()
                .map(reportId -> matchingAssignments(reportId, approverIds))
                .filter(assignments -> !assignments.isEmpty())
                .map(this::toQueueItem)
                .toList();

        return PageResponse.of(new PageImpl<>(items, pageable, reportIdsPage.getTotalElements()));
    }

    /**
     * Every ACTIVE assignment this caller (or a delegator they act for) currently holds on a given
     * report - production-readiness audit, Part 4: a caller can hold BOTH a normal-track assignment
     * AND one or more split-owner assignments on the same report at the same level, and the queue
     * row must surface every one of them, not just whichever came first. Previously only the first
     * match was used, silently hiding a dual-role caller's other responsibility.
     */
    private List<ApprovalAssignment> matchingAssignments(UUID reportId, Set<String> approverIds) {
        return approvalAssignmentRepository.findByLevelInstance_Report_ReportId(reportId).stream()
                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE)
                .filter(a -> approverIds.contains(a.getApproverId()))
                .toList();
    }

    private ApprovalQueueItemResponse toQueueItem(List<ApprovalAssignment> assignments) {
        ApprovalLevelInstance instance = assignments.get(0).getLevelInstance();
        ExpenseReport report = instance.getReport();

        var pendingReviews = approvalLineItemReviewRepository
                .findByLevelInstance_InstanceIdAndStatus(instance.getInstanceId(), LineItemReviewStatus.PENDING);

        // Every violation on the report in one query, grouped by line item: it used to be one query per pending
        // line item plus another for the bulk-approve check below.
        var reportViolations = policyViolationRepository.findByLineItem_Report_ReportId(report.getReportId());
        Map<UUID, List<PolicyViolation>> violationsByLineItem = reportViolations.stream()
                .collect(Collectors.groupingBy(v -> v.getLineItem().getLineItemId()));

        List<PendingLineItemResponse> pendingLineItems = pendingReviews.stream()
                .map(review -> {
                    ExpenseLineItem lineItem = review.getLineItem();
                    var violations = violationsByLineItem.getOrDefault(lineItem.getLineItemId(), List.of()).stream()
                            .map(policyViolationMapper::toResponse)
                            .toList();
                    return new PendingLineItemResponse(
                            lineItem.getLineItemId(), review.getReviewId(),
                            lineItem.getCategory() != null ? lineItem.getCategory().getCategoryName() : null,
                            lineItem.getMerchantName(), lineItem.getDescription(), lineItem.getExpenseDate(),
                            lineItem.getAmount(), lineItem.getCurrency() != null ? lineItem.getCurrency().getCurrencyCode() : null,
                            violations);
                })
                .toList();

        // Scoped to the caller's OWN matched assignments, not the whole level - unlike
        // pendingLineItems (a level-wide shared review), split ownership is assignment-specific: a
        // different Cost Center Owner's splits must never appear in this caller's queue item. A
        // dual-role caller's normal-track assignment contributes none (empty splitReviews), so this
        // naturally aggregates only the split-owner assignment(s) among `assignments`.
        List<PendingSplitResponse> pendingSplits = assignments.stream()
                .flatMap(a -> a.getSplitReviews().stream())
                .filter(review -> review.getStatus() == LineItemReviewStatus.PENDING)
                .filter(review -> review.getSplit().getRemovedAt() == null)
                .map(review -> {
                    ExpenseSplit split = review.getSplit();
                    CostCenter costCenter = split.getCostCenter();
                    return new PendingSplitResponse(
                            split.getSplitId(), review.getReviewId(), split.getLineItem().getLineItemId(),
                            costCenter != null ? costCenter.getCostCenterId() : null,
                            costCenter != null ? costCenter.getCostCenterCode() : null,
                            costCenter != null ? costCenter.getCostCenterName() : null,
                            split.getAllocatedAmount());
                })
                .toList();

        boolean eligibleForBulkApprove = reportViolations.isEmpty();

        return new ApprovalQueueItemResponse(
                report.getReportId(), report.getReportNumber(), report.getEmployeeId(), report.getTotalAmount(),
                baseCurrencyCode,
                report.getCostCenter() != null ? report.getCostCenter().getCostCenterName() : null,
                report.getReportStatus() != null ? report.getReportStatus().name() : null,
                report.getSubmittedAt(),
                instance.getLevelOrder(), pendingLineItems, pendingSplits, eligibleForBulkApprove,
                report.getCashAdvance() != null ? report.getCashAdvance().getAdvanceId() : null,
                report.getTitle(),
                report.getCashAdvance() != null ? report.getCashAdvance().getRequestType() : null);
    }

    // ---------------------------------------------------------------------
    // Bulk approve (§4.4/§10.3) - only for reports with zero pending flags
    // ---------------------------------------------------------------------

    @Override
    public ExpenseReportResponse bulkApprove(UUID reportId, String actingEmployeeId) {
        return bulkApprove(reportId, actingEmployeeId, null);
    }

    /**
     * Approves every line at once. Lines with policy violations the approver has not yet authorized need one
     * justification: it is recorded as the approver's exception on each of those violations (audited, the same as
     * "Authorize Exception" line by line), and then everything is approved. Without it, the request is refused.
     */
    @Override
    public ExpenseReportResponse bulkApprove(UUID reportId, String actingEmployeeId, String justification) {
        assertNotOwnReport(findReport(reportId), actingEmployeeId);
        List<com.expense_management_service.entity.PolicyViolation> open = policyViolationRepository.findByLineItem_Report_ReportId(reportId)
                .stream().filter(v -> v.getApproverJustifiedAt() == null).toList();
        if (!open.isEmpty()) {
            if (justification == null || justification.isBlank() || policyViolationService == null) {
                throw new IllegalArgumentException("Report " + reportId + " has " + open.size() + " policy violation"
                        + (open.size() == 1 ? "" : "s") + ". Give a justification to authorize "
                        + (open.size() == 1 ? "it" : "them") + " and approve every line.");
            }
            for (com.expense_management_service.entity.PolicyViolation v : open) {
                policyViolationService.approveException(reportId, v.getLineItem().getLineItemId(), v.getViolationId(), actingEmployeeId,
                        new com.expense_management_service.dto.request.ApproverExceptionRequest(justification.trim()));
            }
        }

        int cycle = currentSubmissionCycle(reportId);
        ApprovalLevelInstance activeInstance = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleAndStatus(reportId, cycle, LevelInstanceStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("Report " + reportId + " has no level currently active for review"));

        if (activeInstance.getLevelType() == LevelType.FINANCE_VERIFICATION) {
            if (financeVerificationReviewRepository != null && financeVerificationService != null) {
                var pendingFinanceReviews = financeVerificationReviewRepository
                        .findByLevelInstance_InstanceIdAndStatus(activeInstance.getInstanceId(), FinanceVerificationStatus.PENDING);
                for (FinanceVerificationReview review : pendingFinanceReviews) {
                    financeVerificationService.verifyLineItem(reportId, review.getLineItem().getLineItemId(), actingEmployeeId);
                }
            }
            log.info("Bulk-approved finance verification level on report {} by {}", reportId, actingEmployeeId);
            return toResponse(findReport(reportId));
        }

        var pendingReviews = approvalLineItemReviewRepository
                .findByLevelInstance_InstanceIdAndStatus(activeInstance.getInstanceId(), LineItemReviewStatus.PENDING);
        if (pendingReviews.stream().anyMatch(r -> policyViolationRepository.findByLineItem_LineItemId(r.getLineItem().getLineItemId()).stream()
                .anyMatch(v -> v.getApproverJustifiedAt() == null))) {
            throw new IllegalArgumentException("Report " + reportId + " has flagged line items and is not eligible for bulk approval");
        }

        Set<UUID> reviewedSplitIds = new java.util.HashSet<>();

        boolean canApproveSharedLineItems = approvalAssignmentRepository.findByLevelInstance_InstanceId(activeInstance.getInstanceId()).stream()
                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE)
                .filter(a -> a.getSplitReviews().isEmpty())
                .anyMatch(a -> delegationService.canAct(actingEmployeeId, a.getApproverId()));

        if (canApproveSharedLineItems) {
            for (ApprovalLineItemReview review : pendingReviews) {
                reviewLineItem(reportId, review.getLineItem().getLineItemId(), actingEmployeeId,
                        new LineItemReviewRequest(LineItemReviewStatus.APPROVED, null));
            }
        }

        for (ApprovalAssignment assignment : approvalAssignmentRepository.findByLevelInstance_InstanceId(activeInstance.getInstanceId()).stream()
                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE)
                .filter(a -> !a.getSplitReviews().isEmpty())
                .filter(a -> delegationService.canAct(actingEmployeeId, a.getApproverId()))
                .toList()) {
            for (ApprovalSplitReview review : assignment.getSplitReviews()) {
                if (review.getStatus() != LineItemReviewStatus.PENDING) {
                    continue;
                }
                UUID splitId = review.getSplit().getSplitId();
                if (review.getSplit().getRemovedAt() != null || !reviewedSplitIds.add(splitId)) {
                    continue;
                }
                reviewSplit(reportId, splitId, actingEmployeeId,
                        new LineItemReviewRequest(LineItemReviewStatus.APPROVED, null));
            }
        }

        log.info("Bulk-approved report {} by {} (shared line items + own split approvals)", reportId, actingEmployeeId);
        return toResponse(findReport(reportId));
    }

    // ---------------------------------------------------------------------
    // Read models: correction visibility, status pill, history (§14 backend gaps)
    // ---------------------------------------------------------------------

    @Override
    @Transactional(readOnly = true)
    public List<LineItemReviewResponse> getLineItemReviews(UUID reportId, String actingEmployeeId) {
        ExpenseReport report = findReport(reportId);
        assertCanViewLineItemReviews(report, actingEmployeeId);

        int cycle = currentSubmissionCycle(reportId);
        var instances = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(reportId, cycle);

        List<LineItemReviewResponse> result = new java.util.ArrayList<>();
        for (ApprovalLevelInstance instance : instances) {
            for (ApprovalLineItemReview review : approvalLineItemReviewRepository.findByLevelInstance_InstanceId(instance.getInstanceId())) {
                result.add(new LineItemReviewResponse(
                        review.getLineItem().getLineItemId(),
                        review.getReviewId(),
                        review.getStatus(),
                        review.getComment(),
                        review.getActedBy(),
                        review.getActionedAt(),
                        instance.getLevelOrder(),
                        instance.getLevelName(),
                        ApprovalFlowMapper.resolveDisplayName(instance.getLevelName(), instance.getLevelOrder())));
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SplitReviewResponse> getSplitReviews(UUID reportId, String actingEmployeeId) {
        ExpenseReport report = findReport(reportId);
        assertCanViewLineItemReviews(report, actingEmployeeId);

        int cycle = currentSubmissionCycle(reportId);
        var instances = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(reportId, cycle);

        List<SplitReviewResponse> result = new java.util.ArrayList<>();
        for (ApprovalLevelInstance instance : instances) {
            for (ApprovalAssignment assignment : approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId())) {
                for (ApprovalSplitReview review : assignment.getSplitReviews()) {
                    ExpenseSplit split = review.getSplit();
                    CostCenter costCenter = split.getCostCenter();
                    result.add(new SplitReviewResponse(
                            split.getSplitId(),
                            review.getReviewId(),
                            split.getLineItem().getLineItemId(),
                            costCenter != null ? costCenter.getCostCenterId() : null,
                            costCenter != null ? costCenter.getCostCenterCode() : null,
                            review.getStatus(),
                            review.getComment(),
                            review.getActedBy(),
                            review.getActionedAt(),
                            instance.getLevelOrder(),
                            instance.getLevelName(),
                            ApprovalFlowMapper.resolveDisplayName(instance.getLevelName(), instance.getLevelOrder())));
                }
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public ApprovalStatusResponse getApprovalStatus(UUID reportId) {
        ExpenseReport report = findReport(reportId);
        int cycle = currentSubmissionCycle(reportId);
        var instances = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(reportId, cycle);

        ApprovalLevelInstance active = instances.stream()
                .filter(i -> i.getStatus() == LevelInstanceStatus.ACTIVE)
                .findFirst().orElse(null);

        Integer currentLevelOrder = active != null ? active.getLevelOrder() : null;
        String currentLevelName = active != null ? active.getLevelName() : null;
        String displayName = active != null
                ? ApprovalFlowMapper.resolveDisplayName(active.getLevelName(), active.getLevelOrder())
                : null;

        String correctionRequestedBy = null;
        List<CorrectionRequestResponse> correctionRequests = List.of();
        if (active != null && (report.getReportStatus() == ReportStatus.AWAITING_CORRECTION
                || report.getReportStatus() == ReportStatus.QUERY_RAISED)) {
            // Both an approver's Needs Correction and a Finance query leave the report
            // AWAITING_CORRECTION; the level still ACTIVE (it resumes in place) says which it was.
            if (active.getLevelType() == LevelType.FINANCE_VERIFICATION) {
                correctionRequestedBy = "FINANCE";
                if (financeVerificationReviewRepository != null) {
                    correctionRequests = financeVerificationReviewRepository
                            .findByLevelInstance_InstanceIdAndStatus(active.getInstanceId(), FinanceVerificationStatus.QUERIED).stream()
                            .map(r -> new CorrectionRequestResponse(r.getLineItem().getLineItemId(), r.getComment(), r.getActedBy(),
                                    r.getActionedAt(), r.getQueryCategory() != null ? r.getQueryCategory().name() : null))
                            .toList();
                }
            } else {
                correctionRequestedBy = "APPROVER";
                correctionRequests = approvalLineItemReviewRepository
                        .findByLevelInstance_InstanceIdAndStatus(active.getInstanceId(), LineItemReviewStatus.NEEDS_CORRECTION).stream()
                        .map(r -> new CorrectionRequestResponse(r.getLineItem().getLineItemId(), r.getComment(), r.getActedBy(), r.getActionedAt()))
                        .toList();
            }
        }

        return new ApprovalStatusResponse(currentLevelOrder, currentLevelName, displayName, instances.size(),
                isRecallEligible(report), isCancelEligible(report), correctionRequestedBy, correctionRequests,
                report.getReportStatus() != null ? report.getReportStatus().name() : null,
                levelProgress(report, instances));
    }

    /** Who approves at each level and who acted, for the Approval Progress view. */
    private List<ApprovalLevelProgressResponse> levelProgress(ExpenseReport report, List<ApprovalLevelInstance> instances) {
        boolean rejected = report.getReportStatus() == ReportStatus.REJECTED;
        // A rejection cancels every open level; the first cancelled one is where it was rejected.
        Integer rejectedAtLevel = rejected ? instances.stream()
                .filter(i -> i.getStatus() == LevelInstanceStatus.CANCELLED)
                .map(ApprovalLevelInstance::getLevelOrder)
                .findFirst().orElse(null) : null;

        return instances.stream().map(instance -> {
            List<ApprovalAssignment> assignments = approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId())
                    .stream()
                    .filter(a -> a.getStatus() != AssignmentStatus.SUPERSEDED)
                    .sorted(Comparator.comparing(ApprovalAssignment::getEntryOrder, Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            List<String> approverIds = assignments.stream().map(ApprovalAssignment::getApproverId).distinct().toList();

            String decidedBy = null;
            LocalDateTime decidedAt = null;
            String decision = null;
            if (instance.getLevelType() == LevelType.FINANCE_VERIFICATION) {
                if (financeVerificationReviewRepository != null) {
                    var latest = financeVerificationReviewRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                            .filter(r -> r.getActionedAt() != null)
                            .max(Comparator.comparing(FinanceVerificationReview::getActionedAt));
                    if (latest.isPresent()) {
                        decidedBy = latest.get().getActedBy();
                        decidedAt = latest.get().getActionedAt();
                        decision = latest.get().getStatus() != null ? latest.get().getStatus().name() : null;
                    }
                }
            } else {
                var latest = approvalLineItemReviewRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                        .filter(r -> r.getStatus() != LineItemReviewStatus.PENDING && r.getActionedAt() != null)
                        .max(Comparator.comparing(ApprovalLineItemReview::getActionedAt));
                if (latest.isPresent()) {
                    // actedBy is recorded only for a delegate; otherwise it was the assigned approver.
                    decidedBy = latest.get().getActedBy() != null ? latest.get().getActedBy()
                            : approverIds.size() == 1 ? approverIds.get(0) : null;
                    decidedAt = latest.get().getActionedAt();
                    decision = latest.get().getStatus().name();
                }
            }
            if (rejectedAtLevel != null && rejectedAtLevel.equals(instance.getLevelOrder())) {
                decidedBy = report.getRejectedBy();
                decidedAt = report.getRejectedAt();
                decision = "REJECTED";
            }

            return new ApprovalLevelProgressResponse(
                    instance.getLevelOrder(),
                    ApprovalFlowMapper.resolveDisplayName(instance.getLevelName(), instance.getLevelOrder()),
                    roleLabel(instance, assignments),
                    instance.getLevelType() != null ? instance.getLevelType().name() : null,
                    instance.getStatus() != null ? instance.getStatus().name() : null,
                    approverIds, decidedBy, decidedAt, decision);
        }).toList();
    }

    private static String roleLabel(ApprovalLevelInstance instance, List<ApprovalAssignment> assignments) {
        if (instance.getLevelType() == LevelType.FINANCE_VERIFICATION) {
            return "Finance Verification";
        }
        List<String> roles = assignments.stream()
                .map(ApprovalAssignment::getSourceType)
                .filter(java.util.Objects::nonNull)
                .map(source -> switch (source) {
                    case REPORTING_MANAGER -> "Reporting Manager";
                    case COST_CENTER_OWNER -> "Cost Center Owner";
                    case DEPARTMENT_OWNER -> "Department Head";
                    case FINANCE_OWNER -> "Finance Owner";
                    case NAMED_USER -> "Named Approver";
                })
                .distinct()
                .toList();
        return roles.isEmpty() ? ApprovalFlowMapper.resolveDisplayName(instance.getLevelName(), instance.getLevelOrder())
                : String.join(" / ", roles);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ExpenseReportResponse> getMyHistory(String actingEmployeeId, String outcome, Pageable pageable) {
        boolean includeApproved = outcome == null || outcome.equalsIgnoreCase("APPROVED");
        boolean includeRejected = outcome == null || outcome.equalsIgnoreCase("REJECTED");

        Page<ExpenseReport> page = expenseReportRepository
                .findHistoryForApprover(actingEmployeeId, includeApproved, includeRejected, pageable);
        // Batched: one violations query for the whole page instead of one per report.
        List<ExpenseReportResponse> content = expenseReportResponseFactory.toResponses(page.getContent());
        return PageResponse.of(new PageImpl<>(content, pageable, page.getTotalElements()));
    }

    // ---------------------------------------------------------------------
    // Re-entry point for non-APPROVAL level-type strategies (Finance Verification)
    // ---------------------------------------------------------------------

    @Override
    public void advanceAfterLevelReviewed(UUID reportId, UUID instanceId, String completingApproverId) {
        ExpenseReport report = findReport(reportId);
        ApprovalLevelInstance instance = approvalLevelInstanceRepository.findById(instanceId)
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalLevelInstance not found with id: " + instanceId));

        if (!resolveStrategy(instance.getLevelType()).isLevelComplete(instance)) {
            return;
        }

        ApprovalAssignment completingAssignment = approvalAssignmentRepository.findByLevelInstance_InstanceId(instanceId)
                .stream()
                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE)
                .filter(a -> a.getApproverId().equals(completingApproverId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No ACTIVE assignment for approver " + completingApproverId + " at level instance " + instanceId));

        completeLevelOrAdvanceSequential(report, instance, completingAssignment, currentSubmissionCycle(reportId));
    }

    @Override
    @Transactional(readOnly = true)
    public int getCurrentSubmissionCycle(UUID reportId) {
        return currentSubmissionCycle(reportId);
    }

    // ---------------------------------------------------------------------
    // Chain materialisation & activation
    // ---------------------------------------------------------------------

    /**
     * Snapshot-at-submission (§3.1): materialises every level as a QUEUED instance up front; nothing is ACTIVE yet.
     * <p>
     * Finance Verification is mandatory for every report: it is what routes an approved report to
     * AP for payment ({@link #applyPaymentRouting}), so a flow configured with approval levels only
     * gets the organisation's Finance Verification level appended as its final level - see
     * {@link #mandatoryFinanceLevel}.
     */
    private void materializeChain(ExpenseReport report, ApprovalFlow flow, int cycle) {
        List<ApprovalLevel> levels = flow.getLevels().stream()
                .sorted(Comparator.comparing(ApprovalLevel::getLevelOrder))
                .toList();

        boolean clientBillableAny = report.getExpenseLineItems() != null && report.getExpenseLineItems().stream()
                .anyMatch(li -> Boolean.TRUE.equals(li.getClientBillable()));
        String glAccountFingerprint = materialChangeEvaluator.computeGlAccountFingerprint(report);

        for (ApprovalLevel level : levels) {
            materializeLevel(report, flow, level, level.getLevelOrder(), cycle, clientBillableAny, glAccountFingerprint);
        }

        if (levels.stream().noneMatch(l -> l.getLevelType() == LevelType.FINANCE_VERIFICATION)) {
            ApprovalLevel finance = mandatoryFinanceLevel(flow);
            if (finance != null) {
                int nextOrder = levels.stream().map(ApprovalLevel::getLevelOrder).max(Integer::compare).orElse(0) + 1;
                log.info("Flow {} has no Finance Verification level - appending the mandatory one as level {} for report {}",
                        flow.getFlowId(), nextOrder, report.getReportId());
                materializeLevel(report, flow, finance, nextOrder, cycle, clientBillableAny, glAccountFingerprint);
            } else {
                log.warn("Flow {} has no Finance Verification level and none is configured on the catch-all flow - "
                        + "report {} will be approved without Finance Verification or AP payment routing",
                        flow.getFlowId(), report.getReportId());
            }
        }
    }

    /**
     * The organisation's Finance Verification level: the one configured on the catch-all flow (who
     * verifies is set there, once, for every flow). Null when there is none to copy - only then is a
     * report approved without Finance Verification.
     */
    private ApprovalLevel mandatoryFinanceLevel(ApprovalFlow flow) {
        if (approvalFlowRepository == null || Boolean.TRUE.equals(flow.getIsCatchAll())) {
            return null;
        }
        return approvalFlowRepository.findByIsCatchAllTrue()
                .flatMap(catchAll -> catchAll.getLevels().stream()
                        .filter(l -> l.getLevelType() == LevelType.FINANCE_VERIFICATION)
                        .max(Comparator.comparing(ApprovalLevel::getLevelOrder)))
                .orElse(null);
    }

    private void materializeLevel(ExpenseReport report, ApprovalFlow flow, ApprovalLevel level, int levelOrder, int cycle,
                                  boolean clientBillableAny, String glAccountFingerprint) {
        ApprovalLevelInstance instance = ApprovalLevelInstance.builder()
                .report(report)
                .flowId(flow.getFlowId())
                .levelOrder(levelOrder)
                .levelName(level.getLevelName())
                .quorum(level.getQuorum())
                .levelType(level.getLevelType())
                .submissionCycle(cycle)
                .status(LevelInstanceStatus.QUEUED)
                .materializedTotalAmount(report.getTotalAmount())
                .materializedCostCenterId(report.getCostCenter() != null ? report.getCostCenter().getCostCenterId() : null)
                .materializedClientBillableAny(clientBillableAny)
                .materializedGlAccountFingerprint(glAccountFingerprint)
                .build();
        ApprovalLevelInstance savedInstance = approvalLevelInstanceRepository.save(instance);
        updateCashAdvanceStatusForReportReview(report);

        List<ApprovalLevelApprover> entries = level.getApprovers().stream()
                .sorted(Comparator.comparing(ApprovalLevelApprover::getEntryOrder, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        for (ApprovalLevelApprover entry : entries) {
            approverSourceResolver.resolve(entry, report).ifPresent(approverId ->
                    approvalAssignmentRepository.save(ApprovalAssignment.builder()
                            .levelInstance(savedInstance)
                            .approverId(approverId)
                            .sourceType(entry.getSourceType())
                            .entryOrder(entry.getEntryOrder())
                            .status(AssignmentStatus.PENDING)
                            .build()));
        }

        boolean hasCostCenterOwnerEntry = entries.stream().anyMatch(e -> e.getSourceType() == ApproverSourceType.COST_CENTER_OWNER);
        if (hasCostCenterOwnerEntry && level.getLevelType() == LevelType.APPROVAL) {
            createSplitOwnerAssignments(report, savedInstance);
        }

        if (approvalAssignmentRepository.findByLevelInstance_InstanceId(savedInstance.getInstanceId()).isEmpty()) {
            log.error("Level {} of flow {} resolved zero approvers - check its approver-source configuration "
                    + "(e.g. REPORTING_MANAGER with no manager in EmployeeCache, a DEPARTMENT_OWNER with no "
                    + "DepartmentApprover mapping, or a COST_CENTER_OWNER with no owner set)",
                    levelOrder, flow.getFlowId());
            boolean reportingManagerLevel = entries.stream()
                    .anyMatch(e -> e.getSourceType() == ApproverSourceType.REPORTING_MANAGER);
            throw new BusinessRuleViolationException(reportingManagerLevel
                    ? "Your reporting manager is not set up, so this report cannot be sent for approval. "
                      + "Ask HR to add your reporting manager, then submit again."
                    : "No approver could be found for this report. Please contact the admin to check the approval flow setup.");
        }
    }

    /**
     * Split-aware {@code COST_CENTER_OWNER} resolution (Phase 4), Approval levels only. A no-op for
     * any report with zero {@code ExpenseSplit} rows - the level's normal, single header-cost-center
     * resolution (already handled by the entries loop above) is completely unaffected. When the
     * report DOES have splits, resolves one owner per distinct split cost center, combines every
     * split that resolves to the same owner (whether from the same line item or different ones)
     * into ONE {@code ApprovalAssignment}, and gives it one {@code ApprovalSplitReview} child per
     * split - additive alongside the header-cost-center assignment the entries loop may have also
     * created (covering any of this report's line items that are NOT split).
     */
    /** Every currently-active (non-removed) ExpenseSplit across the report's line items - a soft-deleted split (removedAt != null) is excluded from all live resolution, kept only so its historical ApprovalSplitReview can still resolve its FK. */
    private List<ExpenseSplit> activeSplits(ExpenseReport report) {
        return report.getExpenseLineItems() == null ? List.of()
                : report.getExpenseLineItems().stream()
                        .flatMap(li -> li.getExpenseSplits().stream())
                        .filter(s -> s.getRemovedAt() == null)
                        .toList();
    }

    private void createSplitOwnerAssignments(ExpenseReport report, ApprovalLevelInstance instance) {
        List<ExpenseSplit> allSplits = activeSplits(report);
        if (allSplits.isEmpty()) {
            return;
        }

        Map<String, List<ExpenseSplit>> splitsByOwner = new LinkedHashMap<>();
        for (ExpenseSplit split : allSplits) {
            String ownerId = split.getCostCenter() != null ? split.getCostCenter().getOwnerEmployeeId() : null;
            if (ownerId == null || ownerId.isBlank()) {
                log.warn("Split {} cost center {} has no ownerEmployeeId configured - skipping its Cost Center Owner assignment",
                        split.getSplitId(), split.getCostCenter() != null ? split.getCostCenter().getCostCenterId() : null);
                continue;
            }
            splitsByOwner.computeIfAbsent(ownerId, k -> new ArrayList<>()).add(split);
        }

        for (Map.Entry<String, List<ExpenseSplit>> ownerEntry : splitsByOwner.entrySet()) {
            ApprovalAssignment assignment = approvalAssignmentRepository.save(ApprovalAssignment.builder()
                    .levelInstance(instance)
                    .approverId(ownerEntry.getKey())
                    .sourceType(ApproverSourceType.COST_CENTER_OWNER)
                    .status(AssignmentStatus.PENDING)
                    .build());
            for (ExpenseSplit split : ownerEntry.getValue()) {
                ApprovalSplitReview review = approvalSplitReviewRepository.save(ApprovalSplitReview.builder()
                        .split(split)
                        .assignment(assignment)
                        .status(LineItemReviewStatus.PENDING)
                        .build());
                // Keep both sides of the association in sync in-memory - materializeChain and
                // activateNextEligibleLevel run in the SAME transaction as this save, and the
                // inverse mappedBy collection on `assignment` would otherwise still read back
                // empty for the rest of this call chain (JPA does not do this automatically).
                assignment.getSplitReviews().add(review);
            }
        }
    }

    /** Activates the next QUEUED level after {@code afterLevelOrder} (null = from the start). Report reaches APPROVED if none remain. */
    private void activateNextEligibleLevel(ExpenseReport report, int cycle, Integer afterLevelOrder) {
        var instances = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(report.getReportId(), cycle);

        var nextQueued = instances.stream()
                .filter(i -> i.getStatus() == LevelInstanceStatus.QUEUED)
                .filter(i -> afterLevelOrder == null || i.getLevelOrder() > afterLevelOrder)
                .findFirst();

        if (nextQueued.isEmpty()) {
            completeReport(report);
            return;
        }

        ApprovalLevelInstance instance = nextQueued.get();
        if (allAssignmentsAlreadySkipped(instance)) {
            completeSkippedLevel(report, instance, cycle);
            return;
        }
        activateLevelInstance(instance, report);
    }

    /**
     * True when every assignment {@code ChainCorrectnessServiceImpl}'s duplicate-approver pass (§2.6)
     * already resolved for this level was SKIPPED as a cross-level duplicate - i.e. nobody is left who
     * could ever act on it. Bug fix: previously {@code activateNextEligibleLevel} activated such a
     * level anyway, leaving it stuck ACTIVE with zero live assignments (e.g. Reporting Manager and
     * Cost Center Owner resolving to the same employee silently stalled the chain instead of
     * proceeding to Finance Executive).
     */
    private boolean allAssignmentsAlreadySkipped(ApprovalLevelInstance instance) {
        List<ApprovalAssignment> assignments = approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId());
        return !assignments.isEmpty() && assignments.stream().allMatch(a -> a.getStatus() == AssignmentStatus.SKIPPED);
    }

    /** Waives a level nobody can act on (see {@link #allAssignmentsAlreadySkipped}) - marks it COMPLETED without ever activating it, and proceeds to the next level. */
    private void completeSkippedLevel(ExpenseReport report, ApprovalLevelInstance instance, int cycle) {
        instance.setStatus(LevelInstanceStatus.COMPLETED);
        approvalLevelInstanceRepository.save(instance);
        approvalEventPublisher.publish("LEVEL_COMPLETED", report.getReportId(),
                "level=" + instance.getLevelOrder() + " reason=all-approvers-duplicate");
        activateNextEligibleLevel(report, cycle, instance.getLevelOrder());
    }

    private void activateLevelInstance(ApprovalLevelInstance instance, ExpenseReport report) {
        instance.setStatus(LevelInstanceStatus.ACTIVE);
        approvalLevelInstanceRepository.save(instance);

        report.setReportStatus(instance.getLevelType() == LevelType.FINANCE_VERIFICATION
                ? ReportStatus.PENDING_FINANCE_VERIFICATION : ReportStatus.PENDING_APPROVAL);
        expenseReportRepository.save(report);

        var openAssignments = approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                .filter(a -> a.getStatus() != AssignmentStatus.SKIPPED)
                .toList();

        // Split-owner assignments (Phase 4) always activate immediately and act in parallel,
        // independent of the level's configured quorum - each owns a disjoint slice of the report
        // (their own splits), so there is nothing to sequence or race between them.
        var splitOwnerAssignments = openAssignments.stream().filter(a -> !a.getSplitReviews().isEmpty()).toList();
        var normalAssignments = openAssignments.stream().filter(a -> a.getSplitReviews().isEmpty())
                .sorted(Comparator.comparing(ApprovalAssignment::getEntryOrder, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        if (instance.getQuorum() == LevelQuorum.SEQUENTIAL) {
            normalAssignments.stream().findFirst().ifPresent(this::activateAssignment);
        } else {
            normalAssignments.forEach(this::activateAssignment);
        }
        splitOwnerAssignments.forEach(this::activateAssignment);

        resolveStrategy(instance.getLevelType()).createPendingReviews(instance, report.getExpenseLineItems());
        approvalEventPublisher.publish("LEVEL_ACTIVATED", report.getReportId(), "level=" + instance.getLevelOrder());
        if (instance.getLevelType() == LevelType.FINANCE_VERIFICATION) {
            approvalEventPublisher.publish("FINANCE_VERIFICATION_ACTIVATED", report.getReportId(), "level=" + instance.getLevelOrder());
        }
    }

    /** SLA clock starts only now, not at materialisation (§5.4/§7.3) - mirrors EP06's exact same rule. */
    private void activateAssignment(ApprovalAssignment assignment) {
        LocalDateTime now = LocalDateTime.now();
        assignment.setStatus(AssignmentStatus.ACTIVE);
        assignment.setAssignedAt(now);
        assignment.setDueDate(BusinessDayCalculator.addBusinessDays(now, slaPolicyService.resolveSlaBusinessDays()));
        approvalAssignmentRepository.save(assignment);
    }

    private boolean isInstanceFullyApproved(ApprovalLevelInstance instance) {
        return resolveStrategy(instance.getLevelType()).isLevelComplete(instance);
    }

    private LevelReviewStrategy resolveStrategy(LevelType levelType) {
        return levelReviewStrategies.stream()
                .filter(strategy -> strategy.levelType() == levelType)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No LevelReviewStrategy registered for level type " + levelType));
    }

    /**
     * SEQUENTIAL: the completing assignment's entryOrder finishes; if another entry remains, it
     * becomes ACTIVE with a fresh pass (reviews reset to PENDING). ANY_OF/ALL_OF (documented
     * simplification, see class Javadoc): the level completes as soon as one pass finishes.
     */
    private void completeLevelOrAdvanceSequential(ExpenseReport report, ApprovalLevelInstance instance,
                                                   ApprovalAssignment completingAssignment, int cycle) {
        completingAssignment.setStatus(AssignmentStatus.COMPLETED);
        approvalAssignmentRepository.save(completingAssignment);

        if (instance.getQuorum() == LevelQuorum.SEQUENTIAL) {
            var remaining = approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                    .filter(a -> a.getStatus() == AssignmentStatus.PENDING)
                    .sorted(Comparator.comparing(ApprovalAssignment::getEntryOrder, Comparator.nullsLast(Comparator.naturalOrder())))
                    .findFirst();

            if (remaining.isPresent()) {
                ApprovalAssignment next = remaining.get();
                activateAssignment(next);

                resolveStrategy(instance.getLevelType()).resetPendingReviews(instance);
                approvalEventPublisher.publish("SEQUENTIAL_ENTRY_ADVANCED", report.getReportId(),
                        "level=" + instance.getLevelOrder() + " nextApprover=" + next.getApproverId());
                return;
            }
        } else {
            // Split-owner assignments (Phase 4) are deliberately excluded here - the documented
            // ANY_OF/ALL_OF simplification ("one pass finishes -> the shared line-item review is
            // done for everyone") applies only to the normal track. Each split-owner assignment
            // completes independently, only when its OWN split reviews are all approved (see
            // completeSplitOwnerAssignment / reviewSplit) - it must never be force-completed just
            // because a different, unrelated normal-track approver finished their own pass.
            approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                    .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE || a.getStatus() == AssignmentStatus.PENDING)
                    .filter(a -> a.getSplitReviews().isEmpty())
                    .forEach(a -> {
                        a.setStatus(AssignmentStatus.COMPLETED);
                        approvalAssignmentRepository.save(a);
                    });
        }

        finishInstanceIfFullyDone(report, instance, cycle);
    }

    /**
     * The normal (line-item) track has finished its own pass, or a split-owner assignment has just
     * finished its own splits - either way, only actually completes the level instance and advances
     * to the next level once BOTH tracks are done (Phase 4). For any level with no split-owner
     * assignments (the overwhelming majority, and every level before Phase 4), this reduces to
     * exactly the check the normal track already used, so behavior is unchanged.
     */
    private void finishInstanceIfFullyDone(ExpenseReport report, ApprovalLevelInstance instance, int cycle) {
        if (!isEntireInstanceDone(instance)) {
            return;
        }

        instance.setStatus(LevelInstanceStatus.COMPLETED);
        approvalLevelInstanceRepository.save(instance);
        approvalEventPublisher.publish("LEVEL_COMPLETED", report.getReportId(), "level=" + instance.getLevelOrder());
        if (instance.getLevelType() == LevelType.FINANCE_VERIFICATION) {
            approvalEventPublisher.publish("FINANCE_VERIFICATION_COMPLETED", report.getReportId(), "level=" + instance.getLevelOrder());
        }

        activateNextEligibleLevel(report, cycle, instance.getLevelOrder());
    }

    /**
     * Normal track's final pass done AND every non-skipped split-owner assignment's own splits are
     * all approved. A review whose split has since been removed from the allocation (production-
     * readiness audit, Part 2/3: {@code removedAt != null}) is excluded from this requirement,
     * exactly like a SKIPPED assignment's splits are - the split no longer exists to be approved.
     * <p>
     * Bug fix (production-readiness follow-up): the normal track's {@code isLevelComplete} gate
     * (every {@code ApprovalLineItemReview} at this level APPROVED - a level-wide shared review every
     * line item gets, split or not, deliberately requiring the normal-track approver to also sign off
     * a split line item's shared review alongside its split-owners' own allocation reviews) is only
     * even consulted when at least one normal-track assignment (one with no split reviews) at this
     * level actually SURVIVES (not SKIPPED). When a level's only normal-track assignment gets
     * legitimately skipped as a cross-level duplicate approver (§2.6) - e.g. the report's header Cost
     * Center happens to be one of its own split's Cost Centers, and that owner already appeared at an
     * earlier level - nobody remains who could ever satisfy that shared review, which would otherwise
     * block this level (and the whole chain) from ever completing no matter how many split reviews get
     * approved. With nobody left holding the normal track's responsibility, it imposes no requirement,
     * and completion depends purely on the split track - mirroring the split track's own established
     * "a SKIPPED assignment's splits are waived" rule, just applied to the normal track's assignments.
     */
    private boolean isEntireInstanceDone(ApprovalLevelInstance instance) {
        List<ApprovalAssignment> assignments = approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId());

        boolean anyNormalTrackAssignmentSurvives = assignments.stream()
                .anyMatch(a -> a.getStatus() != AssignmentStatus.SKIPPED && a.getSplitReviews().isEmpty());
        if (anyNormalTrackAssignmentSurvives && !resolveStrategy(instance.getLevelType()).isLevelComplete(instance)) {
            return false;
        }

        return assignments.stream()
                .filter(a -> a.getStatus() != AssignmentStatus.SKIPPED)
                .filter(a -> !a.getSplitReviews().isEmpty())
                .allMatch(a -> a.getSplitReviews().stream()
                        .filter(r -> r.getSplit().getRemovedAt() == null)
                        .allMatch(r -> r.getStatus() == LineItemReviewStatus.APPROVED));
    }

    /** A split-owner assignment has just approved all of its own splits - mirrors completeLevelOrAdvanceSequential's tail for the normal track. */
    private void completeSplitOwnerAssignment(ExpenseReport report, ApprovalLevelInstance instance, ApprovalAssignment splitOwnerAssignment, int cycle) {
        splitOwnerAssignment.setStatus(AssignmentStatus.COMPLETED);
        approvalAssignmentRepository.save(splitOwnerAssignment);
        finishInstanceIfFullyDone(report, instance, cycle);
    }

    /**
     * Production-readiness audit, Parts 2-3: re-evaluates every split-owner assignment's own
     * reviews against the CURRENT live split state, and creates/extends assignments for any
     * newly-added split Cost Center. Runs once per {@code resumeInPlace} call, comparing against
     * this SAME cycle's original materialization - not against whatever the previous correction
     * looked like, so any number of successive corrections keep reconciling correctly.
     * <p>
     * A split whose Cost Center is unchanged but whose amount/mode changed is detected via {@code
     * ExpenseSplit.updatedAt} having moved past this instance's own {@code createdAt} - Hibernate's
     * dirty-checking only bumps {@code updatedAt} when a field actually changed (see {@code
     * ExpenseSplitServiceImpl}'s reconcile-in-place javadoc), so an untouched split's review is never
     * disturbed. Its review is reset to PENDING regardless of prior status - a stale APPROVED review
     * must never stand in for a materially different allocation (the locked example: Owner A approved
     * CC-A at 50%; after correction CC-A is 20% - that old approval cannot cover the new 20% figure).
     * A split whose Cost Center was removed from the set is never revisited here - {@code
     * isEntireInstanceDone} already excludes a removed split's review from the completion gate, the
     * same way it already excludes a SKIPPED assignment's splits.
     */
    private void reconcileSplitOwnerApprovals(ExpenseReport report, ApprovalLevelInstance instance) {
        List<ExpenseSplit> currentSplits = activeSplits(report);
        if (currentSplits.isEmpty()) {
            return;
        }

        var splitOwnerAssignments = approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                .filter(a -> !a.getSplitReviews().isEmpty())
                .toList();

        Set<UUID> coveredSplitIds = new java.util.HashSet<>();
        for (ApprovalAssignment assignment : splitOwnerAssignments) {
            boolean anyReactivated = false;
            for (ApprovalSplitReview review : assignment.getSplitReviews()) {
                coveredSplitIds.add(review.getSplit().getSplitId());
                boolean changedSinceMaterialization = review.getSplit().getUpdatedAt() != null
                        && review.getSplit().getUpdatedAt().isAfter(instance.getCreatedAt());
                if (changedSinceMaterialization && review.getStatus() != LineItemReviewStatus.PENDING) {
                    review.setStatus(LineItemReviewStatus.PENDING);
                    review.setComment(null);
                    review.setActedBy(null);
                    review.setActionedAt(null);
                    approvalSplitReviewRepository.save(review);
                    anyReactivated = true;
                }
            }
            // A stale review reset above may belong to an assignment that already finished (or was
            // superseded by an earlier cancellation pass) - it must become actionable again so the
            // owner can actually re-approve it.
            if (anyReactivated && assignment.getStatus() == AssignmentStatus.COMPLETED) {
                assignment.setStatus(AssignmentStatus.ACTIVE);
                approvalAssignmentRepository.save(assignment);
            }
        }

        // Any currently-active split with no existing review at all is newly added this correction.
        Map<String, List<ExpenseSplit>> newSplitsByOwner = new LinkedHashMap<>();
        for (ExpenseSplit split : currentSplits) {
            if (coveredSplitIds.contains(split.getSplitId())) {
                continue;
            }
            String ownerId = split.getCostCenter() != null ? split.getCostCenter().getOwnerEmployeeId() : null;
            if (ownerId == null || ownerId.isBlank()) {
                log.warn("New split {} (Cost Center {}) added during correction has no ownerEmployeeId configured - skipping its Cost Center Owner assignment",
                        split.getSplitId(), split.getCostCenter() != null ? split.getCostCenter().getCostCenterId() : null);
                continue;
            }
            newSplitsByOwner.computeIfAbsent(ownerId, k -> new ArrayList<>()).add(split);
        }

        for (Map.Entry<String, List<ExpenseSplit>> entry : newSplitsByOwner.entrySet()) {
            ApprovalAssignment assignment = splitOwnerAssignments.stream()
                    .filter(a -> a.getApproverId().equals(entry.getKey()))
                    .findFirst()
                    .orElse(null);
            if (assignment == null) {
                assignment = approvalAssignmentRepository.save(ApprovalAssignment.builder()
                        .levelInstance(instance)
                        .approverId(entry.getKey())
                        .sourceType(ApproverSourceType.COST_CENTER_OWNER)
                        .status(AssignmentStatus.PENDING)
                        .build());
                activateAssignment(assignment); // the level is already ACTIVE - a brand-new owner starts acting immediately (Phase 4's parallel-activation rule)
            } else if (assignment.getStatus() == AssignmentStatus.COMPLETED) {
                assignment.setStatus(AssignmentStatus.ACTIVE);
                approvalAssignmentRepository.save(assignment);
            }
            for (ExpenseSplit split : entry.getValue()) {
                ApprovalSplitReview review = approvalSplitReviewRepository.save(ApprovalSplitReview.builder()
                        .split(split)
                        .assignment(assignment)
                        .status(LineItemReviewStatus.PENDING)
                        .build());
                assignment.getSplitReviews().add(review);
            }
        }
    }

    /** Split-review counterpart of {@code LevelReviewStrategy.resumeCorrectedReviews} - resets only this instance's NEEDS_CORRECTION split reviews back to PENDING; a no-op for any instance with no split reviews at all. */
    private void resumeCorrectedSplitReviews(ApprovalLevelInstance instance) {
        approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                .flatMap(a -> a.getSplitReviews().stream())
                .filter(r -> r.getStatus() == LineItemReviewStatus.NEEDS_CORRECTION)
                .forEach(r -> {
                    r.setStatus(LineItemReviewStatus.PENDING);
                    approvalSplitReviewRepository.save(r);
                });
    }

    /** §11.1: Reimbursement Tracking only ever receives one, single, fully-approved whole report. */
    private void completeReport(ExpenseReport report) {
        report.setReportStatus(ReportStatus.APPROVED);
        report.setApprovedAt(LocalDateTime.now());
        // Reconcile against the cash advance first: it settles reimbursableAmount, which decides whether there is
        // anything for AP to pay at all.
        autoOffsetCashAdvance(report);
        processCashAdvanceAdjustmentsForReport(report);
        applyPaymentRouting(report);
        expenseReportRepository.save(report);
        // Last, so the status sees this report's final reimbursable amount: an offset that covers the advance
        // leaves it open while the employee is still owed the rest.
        recheckLinkedCashAdvanceStatus(report);
        approvalEventPublisher.publish("REPORT_APPROVED", report.getReportId(), "handoff=reimbursement-tracking");
        log.info("Report {} fully approved - handed off to Reimbursement Tracking", report.getReportId());
    }

    private void updateCashAdvanceStatusForReportSubmission(ExpenseReport report) {
        if (cashAdvanceAdjustmentRepository == null || cashAdvanceRepository == null || report == null) return;
        List<CashAdvanceAdjustment> adjustments = cashAdvanceAdjustmentRepository.findByReport_ReportId(report.getReportId()).stream().filter(CashAdvanceAdjustment::countsForReport)
                .filter(CashAdvanceAdjustment::isActive).toList();
        if (adjustments == null || adjustments.isEmpty()) return;
        for (CashAdvanceAdjustment adjustment : adjustments) {
            CashAdvance advance = adjustment.getCashAdvance();
            if (advance != null) {
                String st = advance.getStatus() != null ? advance.getStatus().toUpperCase() : "";
                if (List.of("DISBURSED", "IN_PROGRESS", "IN PROGRESS", "RECONCILIATION_PENDING", "RECONCILIATION PENDING").contains(st)) {
                    advance.setStatus("SUBMITTED_FOR_REVIEW");
                    cashAdvanceRepository.save(advance);
                }
            }
        }
    }

    private void updateCashAdvanceStatusForReportReview(ExpenseReport report) {
        if (cashAdvanceAdjustmentRepository == null || cashAdvanceRepository == null || report == null) return;
        List<CashAdvanceAdjustment> adjustments = cashAdvanceAdjustmentRepository.findByReport_ReportId(report.getReportId()).stream().filter(CashAdvanceAdjustment::countsForReport)
                .filter(CashAdvanceAdjustment::isActive).toList();
        if (adjustments == null || adjustments.isEmpty()) return;
        for (CashAdvanceAdjustment adjustment : adjustments) {
            CashAdvance advance = adjustment.getCashAdvance();
            if (advance != null) {
                String st = advance.getStatus() != null ? advance.getStatus().toUpperCase() : "";
                if (List.of("DISBURSED", "IN_PROGRESS", "IN PROGRESS", "RECONCILIATION_PENDING", "RECONCILIATION PENDING", "SUBMITTED_FOR_REVIEW", "SUBMITTED FOR REVIEW").contains(st)) {
                    advance.setStatus("UNDER_REVIEW");
                    cashAdvanceRepository.save(advance);
                }
            }
        }
    }

    /**
     * Approval reconciles the report against its cash advance without a separate Finance step: the approved total, up to
     * the advance's outstanding balance, is recorded as an adjustment and the balance is updated. It runs once per report
     * (an existing adjustment means it has already been reconciled) and does nothing when the advance has no balance left.
     */
    /** Re-derives the linked advance's status, so an advance is open while any linked reimbursement is unpaid. */
    private void recheckLinkedCashAdvanceStatus(ExpenseReport report) {
        CashAdvance advance = report.getCashAdvance();
        if (advance == null || advance.getDisbursedAt() == null || cashAdvanceBalanceLedger == null) {
            return;
        }
        cashAdvanceBalanceLedger.refreshStatus(advance, "SYSTEM",
                "Status rechecked on approval of report " + report.getReportNumber());
        cashAdvanceRepository.save(advance);
    }

    private void autoOffsetCashAdvance(ExpenseReport report) {
        CashAdvance advance = report.getCashAdvance();
        if (advance == null || advance.getDisbursedAt() == null || cashAdvanceAdjustmentRepository == null) {
            return;
        }
        if (cashAdvanceAdjustmentRepository.findByReport_ReportId(report.getReportId()).stream().anyMatch(CashAdvanceAdjustment::countsForReport)) {
            return;
        }
        BigDecimal approved = report.getTotalAmount() != null ? report.getTotalAmount() : BigDecimal.ZERO;
        BigDecimal offsetsSoFar = cashAdvanceAdjustmentRepository.findByCashAdvance_AdvanceId(advance.getAdvanceId()).stream()
                .filter(CashAdvanceAdjustment::isActive)
                .map(CashAdvanceAdjustment::getAdjustedAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal repaidSoFar = advance.getRepayments() == null ? BigDecimal.ZERO : advance.getRepayments().stream()
                .map(CashAdvanceRepayment::getAmount)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal balance = CashAdvanceBalanceRules.ledgerBalance(advance, offsetsSoFar, repaidSoFar);
        BigDecimal amount = approved.min(balance);
        if (amount.signum() <= 0) {
            return;
        }

        CashAdvanceAdjustment adjustment = CashAdvanceAdjustment.builder()
                .cashAdvance(advance)
                .report(report)
                .adjustedAmount(amount)
                .adjustedBy("SYSTEM")
                .adjustedAt(LocalDateTime.now())
                .idempotencyKey("auto-offset-" + report.getReportId())
                .build();
        cashAdvanceAdjustmentRepository.save(adjustment);

        cashAdvanceBalanceLedger.applyBalance(advance, CashAdvanceBalanceRules.ledgerBalance(advance, offsetsSoFar.add(amount), repaidSoFar),
                "AUTO_RECONCILED_ON_APPROVAL", "SYSTEM",
                "Approved report " + report.getReportNumber() + " reconciled automatically for " + amount);
        cashAdvanceRepository.save(advance);
        log.info("Report {} reconciled automatically against advance {} for {}", report.getReportId(), advance.getAdvanceId(), amount);
    }

    /**
     * At final approval: each cash advance adjustment is capped at what the approved report still
     * has left to absorb (approval can only lower the gross, so an adjustment planned against the
     * submitted total may now be too high), the advances' balances are re-derived, and the
     * report's reimbursable amount is fixed as gross less adjustments (BR-TAX-013).
     * <p>
     * Previously each adjustment was overwritten with {@code reimbursableAmount}, which was never
     * computed (always 0) - so approval reset every adjustment to 0 and advances never settled.
     */
    private void processCashAdvanceAdjustmentsForReport(ExpenseReport report) {
        // Company-card lines are excluded from what the employee is owed (Stage 1, S1-12), except on a report linked to
        // a cash advance: there they count against the advance like cash (see ReimbursementCalculator.grossForReport).
        BigDecimal reimbursableGross = expenseReportRepository.sumReimbursableBaseAmount(report.getReportId(),
                com.expense_management_service.enums.EmployeePaymentMethod.COMPANY_CARD);
        BigDecimal gross = ReimbursementCalculator.grossForReport(CorporateCardServiceImpl.hasCashAdvance(report),
                report.getTotalAmount(), reimbursableGross);
        List<CashAdvanceAdjustment> adjustments = cashAdvanceAdjustmentRepository == null ? List.of()
                : cashAdvanceAdjustmentRepository.findByReport_ReportId(report.getReportId()).stream().filter(CashAdvanceAdjustment::countsForReport)
                        .filter(CashAdvanceAdjustment::isActive).toList();
        if (adjustments == null) {
            adjustments = List.of();
        }

        BigDecimal remaining = gross;
        for (CashAdvanceAdjustment adjustment : adjustments) {
            BigDecimal planned = adjustment.getAdjustedAmount() != null ? adjustment.getAdjustedAmount() : BigDecimal.ZERO;
            BigDecimal applied = planned.min(remaining).max(BigDecimal.ZERO);
            if (applied.compareTo(planned) != 0) {
                String before = "Adjusted: " + planned;
                adjustment.setAdjustedAmount(applied);
                cashAdvanceBalanceLedger.recordChange("CashAdvanceAdjustment", adjustment.getAdjustmentId(),
                        "ADJUSTMENT_CAPPED", before, "Adjusted: " + applied, "SYSTEM",
                        "Capped to the remaining verified total on approval of report " + report.getReportNumber());
                cashAdvanceAdjustmentRepository.save(adjustment);
            }
            remaining = remaining.subtract(applied);
        }
        // Under the write-off threshold nothing is paid: the amount becomes zero, so the report settles with no payment.
        report.setReimbursableAmount(ReimbursementCalculator.payable(ReimbursementCalculator.reimbursable(gross, adjustments)));
        expenseReportRepository.save(report);
        if (cashAdvanceRepository == null) return;

        for (CashAdvanceAdjustment adjustment : adjustments) {
            CashAdvance advance = adjustment.getCashAdvance();
            if (advance == null) continue;
            BigDecimal verifiedAmount = adjustment.getAdjustedAmount();

            List<CashAdvanceAdjustment> allAdjustments = cashAdvanceAdjustmentRepository.findByCashAdvance_AdvanceId(advance.getAdvanceId());
            BigDecimal totalAdjusted = allAdjustments.stream()
                    .filter(CashAdvanceAdjustment::isActive)
                    .map(a -> a.getAdjustedAmount() != null ? a.getAdjustedAmount() : java.math.BigDecimal.ZERO)
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);

            BigDecimal totalRepaid = advance.getRepayments() != null 
                    ? advance.getRepayments().stream().map(r -> r.getAmount() != null ? r.getAmount() : java.math.BigDecimal.ZERO).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add)
                    : java.math.BigDecimal.ZERO;

            BigDecimal newBalance = CashAdvanceBalanceRules.ledgerBalance(advance, totalAdjusted, totalRepaid);
            cashAdvanceBalanceLedger.applyBalance(advance, newBalance, "CASH_ADVANCE_BALANCE_RECALCULATED", "SYSTEM",
                    "Recalculated on approval of report " + report.getReportNumber());
            cashAdvanceRepository.save(advance);
            if (newBalance.signum() > 0) {
                // The employee spent less than the advance: Finance must choose carry forward or salary deduction.
                approvalEventPublisher.publish("CASH_ADVANCE_UNDERSPEND", report.getReportId(), "advanceId=" + advance.getAdvanceId());
            }
            approvalEventPublisher.publish("CASH_ADVANCE_ADJUSTED", advance.getAdvanceId(), "reportId=" + report.getReportId() + " amount=" + verifiedAmount);
        }
    }

    /**
     * Downstream payment/invoice routing (Finance Verification Phase 6) - deliberately independent
     * of {@code reportStatus} (Rule #8: never mix downstream payment state into workflow state).
     * A no-op (leaves {@code paymentRoutingStatus = NONE}) for any chain with no Finance level at
     * all, so existing Manager-only flows are completely unaffected. Only ever runs once, at the
     * same moment the report reaches APPROVED - there is no separate "Finance verified but payment
     * routing pending" state, since nothing in this codebase can complete a chain without also
     * completing its last level.
     */
    private void applyPaymentRouting(ExpenseReport report) {
        int cycle = currentSubmissionCycle(report.getReportId());
        boolean hadFinanceLevel = approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(report.getReportId(), cycle)
                .stream()
                .anyMatch(instance -> instance.getLevelType() == LevelType.FINANCE_VERIFICATION);
        if (!hadFinanceLevel) {
            return;
        }
        // Idempotency guard (Finance Verification Phase 8): applyPaymentRouting/completeReport can
        // only reach here once per report under normal state-machine flow, but a concurrent
        // near-simultaneous verify on the last two line items could both observe "level complete"
        // before either commits - ExpenseReport.version already forces one of those two racing
        // transactions to fail at commit, and this explicit check makes the second,
        // already-rolled-forward case a clean no-op instead of relying on that alone.
        if (report.getPaymentRoutingStatus() != PaymentRoutingStatus.NONE) {
            return;
        }

        // Budget is NOT consumed here - only once payment actually completes (AP Payment Phase 2:
        // ApPaymentServiceImpl.markPaymentCompleted). Reaching APPROVED_FOR_PAYMENT/INVOICE_HANDOFF_PENDING
        // is a routing decision, not a financial commitment yet.
        boolean anyClientBillable = report.getExpenseLineItems() != null && report.getExpenseLineItems().stream()
                .anyMatch(lineItem -> Boolean.TRUE.equals(lineItem.getClientBillable()));

        // Every approved report that still owes the employee money goes to AP — client-billable
        // included. Invoicing the client is a separate, parallel track (invoiceHandoffStatus),
        // never a replacement for paying the employee. Nothing owed (fully offset by a cash
        // advance, or company-paid) = settled with no payment: kept out of AP's queue and never
        // shown as paid.
        boolean nothingToPay = report.isCompanyPaid()
                || (report.getReimbursableAmount() != null && report.getReimbursableAmount().signum() <= 0);
        if (nothingToPay) {
            report.setNoPaymentDue(true);
            approvalEventPublisher.publish("REPORT_SETTLED_NO_PAYMENT", report.getReportId(), "reason=nothing-owed");
        } else {
            report.setPaymentRoutingStatus(PaymentRoutingStatus.APPROVED_FOR_PAYMENT);
            approvalEventPublisher.publish("REPORT_APPROVED_FOR_PAYMENT", report.getReportId(),
                    anyClientBillable ? "reason=client-billable" : "reason=internal");
        }

        if (anyClientBillable) {
            report.setInvoiceHandoffStatus(InvoiceHandoffStatus.PENDING);
            approvalEventPublisher.publish("REPORT_INVOICE_HANDOFF", report.getReportId(), "reason=client-billable");
            // AR integration (BR-TAX-023): ids only - AR pulls the authoritative billing payload by line.
            report.getExpenseLineItems().stream()
                    .filter(lineItem -> Boolean.TRUE.equals(lineItem.getClientBillable()))
                    .forEach(lineItem -> approvalEventPublisher.publish("EXPENSE_BILLABLE_READY", report.getReportId(),
                            "lineItemId=" + lineItem.getLineItemId() + " payloadVersion=" + BillingPayloadFactory.PAYLOAD_VERSION));
        }
    }

    /**
     * Releases the cycle's ACTIVE budget encumbrances (Phase 5) BEFORE touching any level instance -
     * this single choke point is reached by recall, cancel, rejectReport, and fullRestart's old-cycle
     * teardown, so none of those call sites need their own release call. A no-op if nothing is ACTIVE
     * for this report/cycle (e.g. a report that was never actually submitted, or normal reports
     * predating Phase 3/5's budget wiring).
     */
    private void cancelAllOpenInstances(ExpenseReport report, int cycle) {
        budgetEncumbranceService.releaseActiveForCycle(report.getReportId(), cycle);
        approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(report.getReportId(), cycle)
                .forEach(instance -> {
                    if (instance.getStatus() != LevelInstanceStatus.COMPLETED) {
                        instance.setStatus(LevelInstanceStatus.CANCELLED);
                        approvalLevelInstanceRepository.save(instance);
                        // Close every still-open assignment on this instance too - under ANY_OF/ALL_OF
                        // quorum more than one co-approver can be ACTIVE at once, and unlike the normal
                        // completion path (completeLevelOrAdvanceSequential), reject/recall/cancel never
                        // otherwise touches sibling assignments. Left ACTIVE, a co-approver's "My Queue"
                        // (assignment-status based, not report-status based) would keep showing a report
                        // whose approval workflow has already terminated.
                        approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                                .filter(a -> a.getStatus() == AssignmentStatus.ACTIVE || a.getStatus() == AssignmentStatus.PENDING)
                                .forEach(a -> {
                                    a.setStatus(AssignmentStatus.SUPERSEDED);
                                    approvalAssignmentRepository.save(a);
                                });
                    }
                });
    }

    // ---------------------------------------------------------------------
    // Guards & helpers
    // ---------------------------------------------------------------------

    /** Warnings never block submission (Decision 6/Phase 3's "warn only" rule) - just surfaced to the log for now; Phase 7 owns exposing them on the response itself. */
    private void logBudgetWarnings(BudgetEncumbranceOutcome outcome) {
        if (outcome == null) {
            return;
        }
        for (BudgetWarning warning : outcome.warnings()) {
            log.warn("Cost center {} Effective Available Budget fell below its warning threshold ({}) after this submission's encumbrance: now {}",
                    warning.costCenterCode(), warning.warningThreshold(), warning.effectiveAvailableAfterEncumbrance());
        }
    }

    private void assertDraft(ExpenseReport report) {
        if (report.getReportStatus() != ReportStatus.DRAFT) {
            throw new IllegalArgumentException(
                    "Expense report must be in DRAFT status to submit, current status: " + report.getReportStatus());
        }
    }

    private void assertHasLineItems(ExpenseReport report) {
        if (report.getExpenseLineItems() == null || report.getExpenseLineItems().isEmpty()) {
            throw new IllegalArgumentException("Expense report has no line items");
        }
    }

    /** Self-approval guard (confirmed requirement): nobody may review, approve, reject or bulk-approve their own report. */
    private void assertNotOwnReport(ExpenseReport report, String actingEmployeeId) {
        if (Objects.equals(report.getEmployeeId(), actingEmployeeId)) {
            throw new AccessDeniedException("You cannot review or approve your own expense report");
        }
    }

    private void assertOwner(ExpenseReport report, String actingEmployeeId) {
        if (!Objects.equals(report.getEmployeeId(), actingEmployeeId)) {
            throw new AccessDeniedException("Only the report's owner may recall or cancel it");
        }
    }

    /**
     * Employee withdrawal rule (Stage 1, S1-02 to S1-05, client-confirmed): a submitted report may be
     * withdrawn only while it is PENDING_APPROVAL and no approver has taken any action on it in the
     * current cycle. Recall (back to DRAFT) and cancel (to CANCELLED) share this one restriction.
     * Once an approver has approved, flagged for correction or rejected a line, or split-reviewed,
     * the employee must use the correction and resubmission process instead.
     */
    private boolean isWithdrawable(ExpenseReport report) {
        return report.getReportStatus() == ReportStatus.PENDING_APPROVAL && !hasAnyApproverAction(report);
    }

    /** Recall eligibility is the shared withdrawal rule. */
    private boolean isRecallEligible(ExpenseReport report) {
        return isWithdrawable(report);
    }

    /**
     * Cancel eligibility is the shared withdrawal rule for a submitted report. A DRAFT has never been
     * submitted, so it may still be cancelled (existing behaviour; the employee may also delete it).
     */
    private boolean isCancelEligible(ExpenseReport report) {
        return report.getReportStatus() == ReportStatus.DRAFT || isWithdrawable(report);
    }

    /** True once any approver has acted in the current cycle: a level completed, a line reviewed, or a split reviewed. */
    private boolean hasAnyApproverAction(ExpenseReport report) {
        int cycle = currentSubmissionCycle(report.getReportId());
        return approvalLevelInstanceRepository
                .findByReport_ReportIdAndSubmissionCycleOrderByLevelOrderAsc(report.getReportId(), cycle)
                .stream()
                .anyMatch(instance -> instance.getStatus() == LevelInstanceStatus.COMPLETED
                        || approvalLineItemReviewRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                                .anyMatch(review -> review.getStatus() != LineItemReviewStatus.PENDING)
                        || approvalAssignmentRepository.findByLevelInstance_InstanceId(instance.getInstanceId()).stream()
                                .flatMap(assignment -> approvalSplitReviewRepository
                                        .findByAssignment_AssignmentId(assignment.getAssignmentId()).stream())
                                .anyMatch(split -> split.getStatus() != LineItemReviewStatus.PENDING));
    }

    /** The message shown when a withdrawal or cancellation is refused. */
    private String withdrawalBlockedMessage(ExpenseReport report) {
        if (report.getReportStatus() == ReportStatus.PENDING_APPROVAL
                || report.getReportStatus() == ReportStatus.AWAITING_CORRECTION) {
            return "This report has already been reviewed by an approver, so it can no longer be withdrawn or cancelled. "
                    + "Correct the flagged lines and resubmit instead.";
        }
        return "A report in status " + report.getReportStatus() + " cannot be withdrawn or cancelled.";
    }

    private void assertCanViewLineItemReviews(ExpenseReport report, String actingEmployeeId) {
        if (Objects.equals(report.getEmployeeId(), actingEmployeeId)) {
            return;
        }
        boolean everAssigned = approvalAssignmentRepository.findByLevelInstance_Report_ReportId(report.getReportId())
                .stream()
                .anyMatch(a -> delegationService.canAct(actingEmployeeId, a.getApproverId()));
        if (!everAssigned && teamReportAccess != null && teamReportAccess.isDirectManager(report, actingEmployeeId)) {
            return;
        }
        if (!everAssigned) {
            throw new AccessDeniedException("You may not view this report's approval history");
        }
    }

    private int nextSubmissionCycle(UUID reportId) {
        return currentSubmissionCycle(reportId) + 1;
    }

    /** 0 if the report has never been through the approval engine yet. */
    private int currentSubmissionCycle(UUID reportId) {
        return approvalLevelInstanceRepository.findMaxSubmissionCycle(reportId);
    }

    private ExpenseReport findReport(UUID reportId) {
        return expenseReportRepository.findById(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("ExpenseReport not found with id: " + reportId));
    }

    private ExpenseReportResponse toResponse(ExpenseReport report) {
        return expenseReportResponseFactory.toResponse(report);
    }
}
