package com.expense_management_service.repository;

import com.expense_management_service.entity.CorporateCard;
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
            String issuingBank, String network, String lastFour, CorporateCardStatus status);

    /**
     * Active GL accounts, lowest code first. Only used to fill the legacy {@code corporate_card.gl_account_id}
     * column, which is still NOT NULL on databases where V54 has not been run.
     */
    @Query("select g.glAccountId from GlAccount g where upper(g.status) = 'ACTIVE' order by g.glAccountCode asc")
    List<UUID> findActiveGlAccountIdsForLegacyColumn();

    /** Cards onboarded from a card configuration. */
    long countByProfile_ProfileId(UUID profileId);

    /** Cards of one bank (bank master usage). */
    long countByIssuingBankIgnoreCase(String issuingBank);

    /** Cards of one network (network master usage). */
    long countByNetwork(String network);

    /** Renaming a bank in the bank master renames it on its cards. */
    @org.springframework.data.jpa.repository.Modifying
    @Query("update CorporateCard c set c.issuingBank = :newName where lower(c.issuingBank) = lower(:oldName)")
    int renameIssuingBank(@org.springframework.data.repository.query.Param("oldName") String oldName,
                          @org.springframework.data.repository.query.Param("newName") String newName);

    /** [profileId, number of cards] for every configuration in use. */
    @Query("select c.profile.profileId, count(c) from CorporateCard c where c.profile is not null group by c.profile.profileId")
    List<Object[]> countCardsByProfile();
}
