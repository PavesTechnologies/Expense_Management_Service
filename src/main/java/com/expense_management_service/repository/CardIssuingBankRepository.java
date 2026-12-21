package com.expense_management_service.repository;

import com.expense_management_service.entity.CardIssuingBank;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CardIssuingBankRepository extends JpaRepository<CardIssuingBank, UUID> {

    Optional<CardIssuingBank> findByBankNameIgnoreCase(String bankName);

    Optional<CardIssuingBank> findByBankCodeIgnoreCase(String bankCode);

    List<CardIssuingBank> findAllByOrderByBankNameAsc();

    List<CardIssuingBank> findByActiveTrueOrderByBankNameAsc();
}
