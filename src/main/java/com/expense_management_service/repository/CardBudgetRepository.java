package com.expense_management_service.repository;

import com.expense_management_service.entity.CardBudget;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CardBudgetRepository extends JpaRepository<CardBudget, UUID> {

    @Query("select b from CardBudget b join fetch b.costCenter where lower(b.fiscalYear) = lower(:fiscalYear)")
    List<CardBudget> findByFiscalYearWithCostCenter(@Param("fiscalYear") String fiscalYear);

    Optional<CardBudget> findByCostCenter_CostCenterIdAndFiscalYearIgnoreCase(UUID costCenterId, String fiscalYear);
}
