package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

public record CashAdvanceResponse(
        UUID advanceId,
        String employeeId,
        String managerId,
        UUID costCenterId,
        String costCenterName,
        BigDecimal amount,
        UUID currencyId,
        String currencyCode,
        BigDecimal baseAmount,
        String purpose,
        String status,
        LocalDate settlementDueDate,
        LocalDate neededByDate,
        BigDecimal outstandingBalance,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String title,
        String notes,
        /** Balance carried in from earlier advances. It is part of {@code amount}, so Finance pays amount minus this. */
        BigDecimal carriedInAmount,
        /** Balance this advance has carried out to later advances (carry-forward). */
        BigDecimal carriedOutAmount,
        LocalDate expectedTripStartDate,
        LocalDate expectedTripEndDate,
        /** Amount frozen at final approval. Finance cannot change it after this. */
        BigDecimal approvedAmount,
        /** Cash actually paid at disbursement. Compare with approvedAmount for the audit. */
        BigDecimal disbursedAmount,
        /** Why the manager or Finance rejected the request. Null unless the status is REJECTED. */
        String rejectionReason,
        /** Why the manager deferred the request. Null unless the status is DEFERRED. */
        String deferredReason,
        /** COMPLETE_NEW or ADVANCE_PLUS_OUTSTANDING. Null on older rows. */
        String requestType,
        BigDecimal additionalAmountRequested,
        BigDecimal totalAdvanceAllocation,
        String employeeJustification,
        /** Reference in the same form as an expense report number, e.g. ADV-2026-2027-1A2B3C4D. Null on rows before V50 until backfilled. */
        String advanceNumber,
        /** What the employee asked for. Differs from {@code amount} when the manager approved a lower amount. */
        BigDecimal requestedAmount,
        /** Manager's decision: FULL_ADVANCE, REDUCED, SET_OFF or DEFERRED. Null until the manager decides. */
        String managerTreatment,
        /**
         * Balance requested to carry forward that has not moved yet. It stays outstanding on this advance until the
         * employee's next advance takes it in. Null when no carry-forward is waiting.
         */
        BigDecimal carryForwardReadyAmount,
        /** SET_OFF: the earlier balance the manager set off (after Finance's approval, what actually moved in). */
        BigDecimal recommendedSetOffAmount,
        /**
         * The company card Finance gave for this advance's trip (the one still held, else the latest). Giving the card
         * disburses the advance by card. Null when no card was given for it.
         */
        AdvanceCompanyCardResponse companyCard
) {
    public CashAdvanceResponse(
            UUID advanceId,
            String employeeId,
            String managerId,
            BigDecimal amount,
            UUID currencyId,
            String currencyCode,
            BigDecimal baseAmount,
            String purpose,
            String status,
            LocalDate settlementDueDate,
            LocalDate neededByDate,
            BigDecimal outstandingBalance,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this(advanceId, employeeId, managerId, null, null, amount, currencyId, currencyCode, baseAmount,
                purpose, status, settlementDueDate, neededByDate, outstandingBalance, createdAt, updatedAt,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public CashAdvanceResponse(
            UUID advanceId,
            String employeeId,
            String managerId,
            BigDecimal amount,
            UUID currencyId,
            String currencyCode,
            BigDecimal baseAmount,
            String purpose,
            String status,
            LocalDate settlementDueDate,
            BigDecimal outstandingBalance,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this(advanceId, employeeId, managerId, null, null, amount, currencyId, currencyCode, baseAmount,
            purpose, status, settlementDueDate, settlementDueDate, outstandingBalance, createdAt, updatedAt,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public CashAdvanceResponse(
            UUID advanceId,
            String employeeId,
            BigDecimal amount,
            UUID currencyId,
            String currencyCode,
            BigDecimal baseAmount,
            String purpose,
            String status,
            LocalDate settlementDueDate,
            BigDecimal outstandingBalance,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        this(advanceId, employeeId, null, null, null, amount, currencyId, currencyCode, baseAmount,
            purpose, status, settlementDueDate, settlementDueDate, outstandingBalance, createdAt, updatedAt,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public CashAdvanceResponse(
            UUID advanceId,
            String employeeId,
            BigDecimal amount,
            UUID currencyId,
            String currencyCode,
            BigDecimal baseAmount,
            String purpose,
            String status,
            LocalDate settlementDueDate,
            BigDecimal outstandingBalance
    ) {
        this(advanceId, employeeId, null, null, null, amount, currencyId, currencyCode, baseAmount,
            purpose, status, settlementDueDate, settlementDueDate, outstandingBalance, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
