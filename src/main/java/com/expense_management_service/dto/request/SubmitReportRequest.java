package com.expense_management_service.dto.request;

import jakarta.validation.constraints.Size;

/**
 * Optional body of the submit call. {@code lateSubmissionReason} is needed only when the report is past its submission
 * deadline: the employee explains the delay and the report is submitted with that reason recorded.
 */
public record SubmitReportRequest(
        @Size(max = 2000) String lateSubmissionReason,
        /** Needed only when the report's company card spend is over the trip's spending limit: why it went over. */
        @Size(max = 2000) String overLimitReason,
        /** Needed only when the report's company card spend takes a cost center over its budget: why it went over. */
        @Size(max = 2000) String overBudgetReason
) {
    public SubmitReportRequest(String lateSubmissionReason) {
        this(lateSubmissionReason, null, null);
    }

    public SubmitReportRequest(String lateSubmissionReason, String overLimitReason) {
        this(lateSubmissionReason, overLimitReason, null);
    }
}
