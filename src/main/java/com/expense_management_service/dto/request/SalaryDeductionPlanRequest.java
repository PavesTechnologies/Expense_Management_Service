package com.expense_management_service.dto.request;

import java.math.BigDecimal;
import java.util.List;

/** A new installment plan: one entry per payroll month (yyyy-MM), in order, adding up to the balance to recover. */
public record SalaryDeductionPlanRequest(List<Month> months) {
    public record Month(String payrollMonth, BigDecimal amount) {
    }
}
