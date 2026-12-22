package com.expense_management_service.dto.request;

import java.math.BigDecimal;

/** Bypass the salary deduction of a company card request. {@code amount} null means the whole amount still owed. */
public record CardDeductionBypassRequest(BigDecimal amount, String reason) {
}
