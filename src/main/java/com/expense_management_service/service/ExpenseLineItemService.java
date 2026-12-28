package com.expense_management_service.service;

import com.expense_management_service.dto.request.ExpenseLineItemRequest;
import com.expense_management_service.dto.response.ExpenseLineItemResponse;
import java.util.List;
import java.util.UUID;
import com.expense_management_service.dto.response.ExpenseDateRangeResponse;

/**
 * Add/edit/delete expense line item business logic (EP02-S2).
 * <p>
 * Every operation is scoped to a parent report ({@code reportId}), never addressed by
 * {@code lineItemId} alone — this guarantees a line item can only be reached through the
 * report it actually belongs to, and lets the implementation enforce ownership and
 * status-gating (Draft / Policy Rejected / Query Raised only) at the report level.
 */
public interface ExpenseLineItemService {

    ExpenseLineItemResponse create(UUID reportId, ExpenseLineItemRequest request);

    ExpenseLineItemResponse update(UUID reportId, UUID lineItemId, ExpenseLineItemRequest request);

    ExpenseLineItemResponse getById(UUID reportId, UUID lineItemId);

    List<ExpenseLineItemResponse> getAllForReport(UUID reportId);

    /** The dates an expense line on this report may carry, for the entry forms. */
    ExpenseDateRangeResponse expenseDateRange(UUID reportId);

    void delete(UUID reportId, UUID lineItemId);

    /**
     * Re-runs the policy rules on a saved line and resets its ACTIVE/BLOCKED status. For changes made
     * outside create/update that a rule depends on, such as a scanned receipt linked after the line was created.
     */
    void refreshPolicy(UUID lineItemId);

    /**
     * Runs the report owner's policy rules against the line-item form as it currently stands and
     * returns the warnings it would raise, without saving anything.
     */
    List<com.expense_management_service.dto.response.PolicyWarningResponse> previewPolicy(
            UUID reportId, com.expense_management_service.dto.request.PolicyPreviewRequest request);
}
