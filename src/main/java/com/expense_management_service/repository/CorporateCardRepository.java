package com.expense_management_service.repository;

import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.enums.CardNetwork;
import com.expense_management_service.enums.CorporateCardStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CorporateCardRepository extends JpaRepository<CorporateCard, UUID> {

    List<CorporateCard> findAllByOrderByNicknameAsc();

    Optional<CorporateCard> findByNicknameIgnoreCase(String nickname);

    /** Cards (not closed) with the same bank, network and last four digits: almost certainly the same physical card. */
    List<CorporateCard> findByIssuingBankIgnoreCaseAndNetworkAndLastFourAndStatusNot(
            String issuingBank, CardNetwork network, String lastFour, CorporateCardStatus status);

    /**
     * Active GL accounts, lowest code first. Only used to fill the legacy {@code corporate_card.gl_account_id}
     * column, which is still NOT NULL on databases where V54 has not been run.
     */
    @Query("select g.glAccountId from GlAccount g where upper(g.status) = 'ACTIVE' order by g.glAccountCode asc")
    List<UUID> findActiveGlAccountIdsForLegacyColumn();
}
