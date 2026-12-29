package com.expense_management_service.repository;

import com.expense_management_service.entity.CardRequest;
import com.expense_management_service.enums.CardRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CardRequestRepository extends JpaRepository<CardRequest, UUID> {

    List<CardRequest> findByEmployeeIdOrderByCreatedAtDesc(String employeeId);

    List<CardRequest> findByStatusIn(Collection<CardRequestStatus> statuses);

    Optional<CardRequest> findByLegacyAdvanceId(UUID legacyAdvanceId);

    @Query("select count(r) from CardRequest r where r.requestNumber like concat(:prefix, '%')")
    long countByNumberPrefix(String prefix);
}
