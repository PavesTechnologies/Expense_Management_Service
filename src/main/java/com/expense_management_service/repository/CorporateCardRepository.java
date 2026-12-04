package com.expense_management_service.repository;

import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.enums.CardNetwork;
import com.expense_management_service.enums.CorporateCardStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CorporateCardRepository extends JpaRepository<CorporateCard, UUID> {

    List<CorporateCard> findAllByOrderByNicknameAsc();

    Optional<CorporateCard> findByNicknameIgnoreCase(String nickname);

    /** Cards (not closed) with the same bank, network and last four digits: almost certainly the same physical card. */
    List<CorporateCard> findByIssuingBankIgnoreCaseAndNetworkAndLastFourAndStatusNot(
            String issuingBank, CardNetwork network, String lastFour, CorporateCardStatus status);
}
