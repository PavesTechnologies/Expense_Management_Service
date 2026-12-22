package com.expense_management_service.repository;

import com.expense_management_service.entity.CostCenterBudgetAllocation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CostCenterBudgetAllocationRepository extends JpaRepository<CostCenterBudgetAllocation, UUID> {

    Optional<CostCenterBudgetAllocation> findByBudget_BudgetId(UUID budgetId);
}
