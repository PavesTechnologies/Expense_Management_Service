package com.expense_management_service.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * A cost center whose budget a report's company card spend went over, accepted because the employee gave a reason
 * (the card was already charged by the bank, so the spend can't be undone). {@code overBy} is how far past the
 * cost center's Effective Available Budget this report took it.
 */
public record CardOverBudget(UUID costCenterId, String costCenterCode, BigDecimal overBy) {
}
