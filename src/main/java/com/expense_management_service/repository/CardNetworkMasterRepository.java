package com.expense_management_service.repository;

import com.expense_management_service.entity.CardNetworkMaster;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CardNetworkMasterRepository extends JpaRepository<CardNetworkMaster, UUID> {

    Optional<CardNetworkMaster> findByNetworkCodeIgnoreCase(String networkCode);

    Optional<CardNetworkMaster> findByNetworkNameIgnoreCase(String networkName);

    List<CardNetworkMaster> findAllByOrderByNetworkNameAsc();

    List<CardNetworkMaster> findByActiveTrueOrderByNetworkNameAsc();
}
