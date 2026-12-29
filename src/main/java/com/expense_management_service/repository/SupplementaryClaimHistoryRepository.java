package com.expense_management_service.repository;

import com.expense_management_service.entity.SupplementaryClaimHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SupplementaryClaimHistoryRepository extends JpaRepository<SupplementaryClaimHistory, UUID> {

    List<SupplementaryClaimHistory> findByClaim_ClaimIdOrderByCreatedAtAsc(UUID claimId);

    /** Decisions one reviewer recorded in one role (MANAGER or FINANCE), newest first. */
    List<SupplementaryClaimHistory> findByActorIdAndActorRoleAndActionInOrderByCreatedAtDesc(
            String actorId, String actorRole, Collection<String> actions);
}
