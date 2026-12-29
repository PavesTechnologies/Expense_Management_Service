package com.expense_management_service.repository;

import com.expense_management_service.entity.CardRecovery;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface CardRecoveryRepository extends JpaRepository<CardRecovery, UUID> {

    List<CardRecovery> findByRequest_RequestIdOrderByRecordedAtAsc(UUID requestId);

    List<CardRecovery> findByRequest_EmployeeIdOrderByRecordedAtAsc(String employeeId);

    List<CardRecovery> findByRequest_RequestIdIn(Collection<UUID> requestIds);
}
