package com.expense_management_service.repository;

import com.expense_management_service.entity.CorporateCardProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CorporateCardProfileRepository extends JpaRepository<CorporateCardProfile, UUID> {

    Optional<CorporateCardProfile> findByNameIgnoreCase(String name);

    List<CorporateCardProfile> findAllByOrderByNameAsc();

    List<CorporateCardProfile> findByActiveTrueOrderByNameAsc();

    /** Configurations of one bank (bank master usage). */
    long countByIssuingBankIgnoreCase(String issuingBank);

    /** Configurations of one network (network master usage). */
    long countByNetwork(String network);

    /** Renaming a bank in the bank master renames it on its configurations. */
    @Modifying
    @Query("update CorporateCardProfile p set p.issuingBank = :newName where lower(p.issuingBank) = lower(:oldName)")
    int renameIssuingBank(@Param("oldName") String oldName, @Param("newName") String newName);
}
