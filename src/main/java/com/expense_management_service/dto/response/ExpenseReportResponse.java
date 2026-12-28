package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

public record ExpenseReportResponse(
        UUID reportId,
        String reportNumber,
        String employeeId,
        String title,
        String businessPurpose,
        String fiscalYear,
        UUID costCenterId,
        String costCenterName,
        String reportStatus,
        String paymentRoutingStatus,
        String invoiceHandoffStatus,
        UUID currencyId,
        String currencyCode,
        /** Currency of {@code totalAmount} - the organization base currency, not the report's own {@code currencyCode}. */
        String baseCurrencyCode,
        BigDecimal totalAmount,
        BigDecimal reimbursableAmount,
        LocalDateTime submittedAt,
        LocalDateTime approvedAt,
        LocalDateTime closedAt,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        int lineItemCount,
        boolean editable,
        boolean deletable,
        int policyWarningCount,
        int policyUnjustifiedCount,
        /** The cash advance this report settles, or null for an ordinary report. */
        UUID cashAdvanceId,
        /** Start date of the trip or client meeting, or null if not yet entered. */
        LocalDate tripStartDate,
        /** Estimated trip end date entered by the employee, or null if not yet entered. */
        LocalDate tripEndDate,
        /** Last date the report may be submitted (trip end + configured days), or null without a trip end date. */
        LocalDate submissionDeadline,
        /** The configured {@code expense.submission.deadline-days}, so clients never hard-code the rule. */
        int submissionDeadlineDays,
        /** Actual reporting period start, or null if not entered. */
        LocalDate reportingPeriodStart,
        /** Actual reporting period end, or null if not entered. Never in the future. */
        LocalDate reportingPeriodEnd,
        /** Approved with nothing to pay the employee (e.g. fully covered by a cash advance) - never "paid". */
        boolean noPaymentDue,
        /** What AP recorded when confirming the actual payment; null until then. */
        PaymentConfirmation paymentConfirmation,
        /** The internal project the report is for (null when none is set). */
        UUID projectId,
        /** The RMS client the report is for (null when none is set). */
        UUID clientId,
        /** The employee's reason for submitting after the deadline, or null when it was submitted on time. */
        String lateSubmissionReason,
        /** The linked advance's request type (e.g. CORPORATE_CARD for a company card trip), or null. */
        String cashAdvanceType
) {
    /** Shape before the linked advance's type was exposed. */
    public ExpenseReportResponse(UUID reportId, String reportNumber, String employeeId, String title,
                                 String businessPurpose, String fiscalYear, UUID costCenterId, String costCenterName,
                                 String reportStatus, String paymentRoutingStatus, String invoiceHandoffStatus,
                                 UUID currencyId, String currencyCode, String baseCurrencyCode,
                                 BigDecimal totalAmount, BigDecimal reimbursableAmount,
                                 LocalDateTime submittedAt, LocalDateTime approvedAt, LocalDateTime closedAt,
                                 LocalDateTime createdAt, LocalDateTime updatedAt,
                                 int lineItemCount, boolean editable, boolean deletable,
                                 int policyWarningCount, int policyUnjustifiedCount, UUID cashAdvanceId,
                                 LocalDate tripStartDate, LocalDate tripEndDate, LocalDate submissionDeadline,
                                 int submissionDeadlineDays, LocalDate reportingPeriodStart, LocalDate reportingPeriodEnd,
                                 boolean noPaymentDue, PaymentConfirmation paymentConfirmation, UUID projectId, UUID clientId,
                                 String lateSubmissionReason) {
        this(reportId, reportNumber, employeeId, title, businessPurpose, fiscalYear, costCenterId, costCenterName,
                reportStatus, paymentRoutingStatus, invoiceHandoffStatus, currencyId, currencyCode, baseCurrencyCode,
                totalAmount, reimbursableAmount, submittedAt, approvedAt, closedAt, createdAt, updatedAt,
                lineItemCount, editable, deletable, policyWarningCount, policyUnjustifiedCount, cashAdvanceId,
                tripStartDate, tripEndDate, submissionDeadline, submissionDeadlineDays, reportingPeriodStart,
                reportingPeriodEnd, noPaymentDue, paymentConfirmation, projectId, clientId, lateSubmissionReason, null);
    }

    /** Shape before the late-submission reason was exposed. */
    public ExpenseReportResponse(UUID reportId, String reportNumber, String employeeId, String title,
                                 String businessPurpose, String fiscalYear, UUID costCenterId, String costCenterName,
                                 String reportStatus, String paymentRoutingStatus, String invoiceHandoffStatus,
                                 UUID currencyId, String currencyCode, String baseCurrencyCode,
                                 BigDecimal totalAmount, BigDecimal reimbursableAmount,
                                 LocalDateTime submittedAt, LocalDateTime approvedAt, LocalDateTime closedAt,
                                 LocalDateTime createdAt, LocalDateTime updatedAt,
                                 int lineItemCount, boolean editable, boolean deletable,
                                 int policyWarningCount, int policyUnjustifiedCount, UUID cashAdvanceId,
                                 LocalDate tripStartDate, LocalDate tripEndDate, LocalDate submissionDeadline,
                                 int submissionDeadlineDays, LocalDate reportingPeriodStart, LocalDate reportingPeriodEnd,
                                 boolean noPaymentDue, PaymentConfirmation paymentConfirmation, UUID projectId, UUID clientId) {
        this(reportId, reportNumber, employeeId, title, businessPurpose, fiscalYear, costCenterId, costCenterName,
                reportStatus, paymentRoutingStatus, invoiceHandoffStatus, currencyId, currencyCode, baseCurrencyCode,
                totalAmount, reimbursableAmount, submittedAt, approvedAt, closedAt, createdAt, updatedAt,
                lineItemCount, editable, deletable, policyWarningCount, policyUnjustifiedCount, cashAdvanceId,
                tripStartDate, tripEndDate, submissionDeadline, submissionDeadlineDays, reportingPeriodStart,
                reportingPeriodEnd, noPaymentDue, paymentConfirmation, projectId, clientId, null);
    }

    public record PaymentConfirmation(
            LocalDateTime confirmedAt,
            String confirmedBy,
            String paymentReference,
            String paymentMethod,
            LocalDate paymentDate,
            BigDecimal amountPaid,
            String remarks
    ) {
    }

    /** Shape before trip dates, the submission deadline and payment confirmation details were exposed. */
    public ExpenseReportResponse(UUID reportId, String reportNumber, String employeeId, String title,
                                 String businessPurpose, String fiscalYear, UUID costCenterId, String costCenterName,
                                 String reportStatus, String paymentRoutingStatus, String invoiceHandoffStatus,
                                 UUID currencyId, String currencyCode, String baseCurrencyCode,
                                 BigDecimal totalAmount, BigDecimal reimbursableAmount,
                                 LocalDateTime submittedAt, LocalDateTime approvedAt, LocalDateTime closedAt,
                                 LocalDateTime createdAt, LocalDateTime updatedAt,
                                 int lineItemCount, boolean editable, boolean deletable,
                                 int policyWarningCount, int policyUnjustifiedCount, UUID cashAdvanceId) {
        this(reportId, reportNumber, employeeId, title, businessPurpose, fiscalYear, costCenterId, costCenterName,
                reportStatus, paymentRoutingStatus, invoiceHandoffStatus, currencyId, currencyCode, baseCurrencyCode,
                totalAmount, reimbursableAmount, submittedAt, approvedAt, closedAt, createdAt, updatedAt,
                lineItemCount, editable, deletable, policyWarningCount, policyUnjustifiedCount, cashAdvanceId,
                null, null, null, 0, null, null, false, null, null, null);
    }


    /** Report without a cash advance link (the shape used before the link existed). */
    public ExpenseReportResponse(UUID reportId, String reportNumber, String employeeId, String title,
                                 String businessPurpose, String fiscalYear, UUID costCenterId, String costCenterName,
                                 String reportStatus, String paymentRoutingStatus, String invoiceHandoffStatus,
                                 UUID currencyId, String currencyCode, String baseCurrencyCode,
                                 BigDecimal totalAmount, BigDecimal reimbursableAmount,
                                 LocalDateTime submittedAt, LocalDateTime approvedAt, LocalDateTime closedAt,
                                 LocalDateTime createdAt, LocalDateTime updatedAt,
                                 int lineItemCount, boolean editable, boolean deletable,
                                 int policyWarningCount, int policyUnjustifiedCount) {
        this(reportId, reportNumber, employeeId, title, businessPurpose, fiscalYear, costCenterId, costCenterName,
                reportStatus, paymentRoutingStatus, invoiceHandoffStatus, currencyId, currencyCode, baseCurrencyCode,
                totalAmount, reimbursableAmount, submittedAt, approvedAt, closedAt, createdAt, updatedAt,
                lineItemCount, editable, deletable, policyWarningCount, policyUnjustifiedCount, null, null, null, null, 0,
                null, null, false, null, null, null);
    }
}
