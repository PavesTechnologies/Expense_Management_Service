package com.expense_management_service.controller;

import com.expense_management_service.common.ApiResponse;
import com.expense_management_service.dto.request.CardBudgetRequest;
import com.expense_management_service.dto.response.CardBudgetResponse;
import com.expense_management_service.service.CardBudgetService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Corporate card budgets, one per cost center and fiscal year: kept apart from the cost center budget, which covers only
 * cash advances and direct expenses. Admin sets them; Finance can see them.
 */
@RestController
@RequestMapping("/xms/admin/card-budgets")
@RequiredArgsConstructor
public class CardBudgetController {

    private final CardBudgetService cardBudgetService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<List<CardBudgetResponse>> list(@RequestParam(required = false) String fiscalYear) {
        return ApiResponse.success(cardBudgetService.list(fiscalYear));
    }

    @GetMapping("/{budgetId}")
    @PreAuthorize("hasAnyRole('ADMIN','FINANCE','FINANCE_EXECUTIVE')")
    public ApiResponse<CardBudgetResponse> get(@PathVariable UUID budgetId) {
        return ApiResponse.success(cardBudgetService.get(budgetId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CardBudgetResponse> create(@Valid @RequestBody CardBudgetRequest request) {
        return ApiResponse.success("Card budget created", cardBudgetService.create(request));
    }

    @PutMapping("/{budgetId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CardBudgetResponse> update(@PathVariable UUID budgetId, @Valid @RequestBody CardBudgetRequest request) {
        return ApiResponse.success("Card budget updated", cardBudgetService.update(budgetId, request));
    }

    @DeleteMapping("/{budgetId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void delete(@PathVariable UUID budgetId) {
        cardBudgetService.delete(budgetId);
    }
}
