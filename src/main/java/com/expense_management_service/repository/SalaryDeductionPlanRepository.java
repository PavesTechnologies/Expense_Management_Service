package com.expense_management_service.repository;

import com.expense_management_service.entity.SalaryDeductionInstallment;
import com.expense_management_service.entity.SalaryDeductionPlan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SalaryDeductionPlanRepository extends JpaRepository<SalaryDeductionPlan, UUID> {

    Optional<SalaryDeductionPlan> findFirstByAdvance_AdvanceIdAndStatus(UUID advanceId, String status);

    List<SalaryDeductionPlan> findByAdvance_AdvanceIdOrderByCreatedAtDesc(UUID advanceId);

    boolean existsByAdvance_AdvanceIdAndStatus(UUID advanceId, String status);

    @Query("select p.advance.advanceId from SalaryDeductionPlan p where p.status = :status")
    List<UUID> findAdvanceIdsByStatus(@Param("status") String status);

    @Query("select i from SalaryDeductionInstallment i where i.salaryDeductionRequestId = :requestId")
    Optional<SalaryDeductionInstallment> findInstallmentByRequestId(@Param("requestId") UUID requestId);
}
