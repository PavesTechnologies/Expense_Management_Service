package com.expense_management_service.controller;

import java.util.List;
import java.util.UUID;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.dto.request.ApproverExceptionRequest;
import com.expense_management_service.dto.request.LineItemReviewRequest;
import com.expense_management_service.dto.request.RejectReportRequest;
import com.expense_management_service.dto.response.ApprovalRecordResponse;
import com.expense_management_service.service.ApprovalRecordsService;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import com.expense_management_service.dto.response.ApprovalQueueItemResponse;
import com.expense_management_service.dto.response.ApprovalStatusResponse;
import com.expense_management_service.dto.response.ExpenseReportResponse;
import com.expense_management_service.dto.response.LineItemReviewResponse;
import com.expense_management_service.dto.response.PageResponse;
import com.expense_management_service.dto.response.PolicyWarningResponse;
import com.expense_management_service.dto.response.SplitReviewResponse;
import com.expense_management_service.service.ApprovalWorkflowService;
import com.expense_management_service.service.PolicyViolationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;

/**
 * Replaces EP06's {@code ApprovalTaskController}. Action endpoints (recall/cancel/review/reject) are
 * intentionally open to any authenticated employee at the URL-permission level (§1.5) - the real
 * authorization is the per-task "are you the exact resolved approver or their active delegate" check
 * enforced inside {@code ApprovalWorkflowServiceImpl}, not a role gate. "My Approvals" is
 * presence-based (§9.1) and needs no role restriction either.
 */
@RestController
@RequestMapping("/xms/approvals")
@RequiredArgsConstructor
public class ApprovalWorkflowController {

    private final ApprovalWorkflowService approvalWorkflowService;
    private final PolicyViolationService policyViolationService;
    private final CurrentUserService currentUserService;
    private final ApprovalRecordsService approvalRecordsService;

    @PostMapping("/{reportId}/submit")
    public ApiResponse<ExpenseReportResponse> submit(@PathVariable UUID reportId,
            @RequestBody(required = false) @jakarta.validation.Valid com.expense_management_service.dto.request.SubmitReportRequest body) {
        String lateReason = body != null ? body.lateSubmissionReason() : null;
        String overLimitReason = body != null ? body.overLimitReason() : null;
        String overBudgetReason = body != null ? body.overBudgetReason() : null;
        return ApiResponse.success("Report submitted for approval", approvalWorkflowService.submit(reportId, lateReason, overLimitReason, overBudgetReason));
    }

    /** Owner-only (checked in the service): change the reason for going over the company card's trip limit. */
    @PutMapping("/{reportId}/over-limit-reason")
    public ApiResponse<String> updateOverLimitReason(@PathVariable UUID reportId,
            @RequestBody @jakarta.validation.Valid com.expense_management_service.dto.request.OverLimitReasonRequest body) {
        return ApiResponse.success("Reason updated",
                approvalWorkflowService.updateOverLimitReason(reportId, currentUserService.getEmployeeId(), body.overLimitReason()));
    }

    @PostMapping("/{reportId}/recall")
    public ApiResponse<ExpenseReportResponse> recall(@PathVariable UUID reportId) {
        return ApiResponse.success("Report recalled to Draft", approvalWorkflowService.recall(reportId, currentUserService.getEmployeeId()));
    }

    @PostMapping("/{reportId}/cancel")
    public ApiResponse<ExpenseReportResponse> cancel(@PathVariable UUID reportId) {
        return ApiResponse.success("Report cancelled", approvalWorkflowService.cancel(reportId, currentUserService.getEmployeeId()));
    }

    @PostMapping("/{reportId}/line-items/{lineItemId}/review")
    public ApiResponse<ExpenseReportResponse> reviewLineItem(@PathVariable UUID reportId, @PathVariable UUID lineItemId,
                                                              @Valid @RequestBody LineItemReviewRequest request) {
        return ApiResponse.success("Line item reviewed",
                approvalWorkflowService.reviewLineItem(reportId, lineItemId, currentUserService.getEmployeeId(), request));
    }

    /**
     * A SEPARATE, approver-side authorization of a policy exception — distinct from the employee's
     * own {@code POST .../policy-warnings/{violationId}/justify}. Open at the URL level like every
     * other action endpoint here; the real authorization (must be an active approver or delegate at
     * the report's current Approval level) is enforced inside {@code PolicyViolationServiceImpl}.
     */
    @PostMapping("/{reportId}/line-items/{lineItemId}/policy-warnings/{violationId}/approve-exception")
    public ApiResponse<PolicyWarningResponse> approveException(@PathVariable UUID reportId, @PathVariable UUID lineItemId,
                                                                 @PathVariable UUID violationId,
                                                                 @Valid @RequestBody ApproverExceptionRequest request) {
        return ApiResponse.success("Exception approved",
                policyViolationService.approveException(reportId, lineItemId, violationId, currentUserService.getEmployeeId(), request));
    }

    @PostMapping("/{reportId}/splits/{splitId}/review")
    public ApiResponse<ExpenseReportResponse> reviewSplit(@PathVariable UUID reportId, @PathVariable UUID splitId,
                                                            @Valid @RequestBody LineItemReviewRequest request) {
        return ApiResponse.success("Split reviewed",
                approvalWorkflowService.reviewSplit(reportId, splitId, currentUserService.getEmployeeId(), request));
    }

    @PostMapping("/{reportId}/reject")
    public ApiResponse<ExpenseReportResponse> reject(@PathVariable UUID reportId, @Valid @RequestBody RejectReportRequest request) {
        return ApiResponse.success("Report rejected",
                approvalWorkflowService.rejectReport(reportId, currentUserService.getEmployeeId(), request));
    }

    @PostMapping("/{reportId}/bulk-approve")
    public ApiResponse<ExpenseReportResponse> bulkApprove(@PathVariable UUID reportId,
                                                         @RequestBody(required = false) java.util.Map<String, String> body) {
        // Optional {"justification": "..."}: needed only when lines have policy violations, which it authorizes.
        String justification = body == null ? null : body.get("justification");
        return ApiResponse.success("Report bulk-approved",
                approvalWorkflowService.bulkApprove(reportId, currentUserService.getEmployeeId(), justification));
    }

    @GetMapping("/my-queue")
    public ApiResponse<PageResponse<ApprovalQueueItemResponse>> getMyQueue(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(approvalWorkflowService.getMyQueue(currentUserService.getEmployeeId(), PageRequest.of(page, size)));
    }

    @GetMapping("/{reportId}/line-item-reviews")
    public ApiResponse<List<LineItemReviewResponse>> getLineItemReviews(@PathVariable UUID reportId) {
        return ApiResponse.success(approvalWorkflowService.getLineItemReviews(reportId, currentUserService.getEmployeeId()));
    }

    @GetMapping("/{reportId}/split-reviews")
    public ApiResponse<List<com.expense_management_service.dto.response.SplitReviewResponse>> getSplitReviews(@PathVariable UUID reportId) {
        return ApiResponse.success(approvalWorkflowService.getSplitReviews(reportId, currentUserService.getEmployeeId()));
    }

    @GetMapping("/{reportId}/status")
    public ApiResponse<ApprovalStatusResponse> getApprovalStatus(@PathVariable UUID reportId) {
        return ApiResponse.success(approvalWorkflowService.getApprovalStatus(reportId));
    }

    @GetMapping("/my-history")
    public ApiResponse<PageResponse<ExpenseReportResponse>> getMyHistory(
            @RequestParam(required = false) String outcome,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(
                approvalWorkflowService.getMyHistory(currentUserService.getEmployeeId(), outcome, PageRequest.of(page, size)));
    }

    /**
     * The approver's expense reports and cash advances as one read-only list, newest first, paged on the server.
     * Cash advances are included only for the roles the cash approvals list shows them to.
     */
    @GetMapping("/my-records")
    public ApiResponse<PageResponse<ApprovalRecordResponse>> getMyRecords(
            @RequestParam(defaultValue = "all") String tab,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication) {
        Set<String> cashRoles = Set.of("ROLE_ADMIN", "ROLE_MANAGER", "ROLE_FINANCE", "ROLE_FINANCE_EXECUTIVE", "ROLE_GENERAL");
        boolean includeCash = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(cashRoles::contains);
        return ApiResponse.success(approvalRecordsService.page(
                currentUserService.getEmployeeId(), includeCash, tab, search, page, size));
    }
}
