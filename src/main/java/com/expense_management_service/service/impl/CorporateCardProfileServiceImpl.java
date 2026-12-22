package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CorporateCardProfileRequest;
import com.expense_management_service.dto.response.CorporateCardProfileResponse;
import com.expense_management_service.entity.CorporateCardProfile;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.Currency;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.repository.CorporateCardProfileRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.service.CorporateCardProfileService;
import com.expense_management_service.security.CurrentUserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Card configurations (Masters). A configuration's currency and cost center come from their masters and must be
 * active when chosen (a value the configuration already had may stay). A named card's configuration has no cost center.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class CorporateCardProfileServiceImpl implements CorporateCardProfileService {

    private static final String ACTIVE = "ACTIVE";

    private final CorporateCardProfileRepository profileRepository;
    private final CorporateCardRepository cardRepository;
    private final CurrencyRepository currencyRepository;
    private final CostCenterRepository costCenterRepository;
    private final CurrentUserService currentUserService;

    /** Bank master: the configuration's bank must be an active bank. Optional so hand-built tests keep working. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.expense_management_service.service.CardIssuingBankService bankService;

    /** Network master: the configuration's network must be an active network. Optional for hand-built tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.expense_management_service.service.CardNetworkService networkService;

    @Override
    @Transactional(readOnly = true)
    public List<CorporateCardProfileResponse> list(boolean activeOnly) {
        Map<UUID, Long> counts = new HashMap<>();
        for (Object[] row : cardRepository.countCardsByProfile()) {
            counts.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        List<CorporateCardProfile> profiles = activeOnly
                ? profileRepository.findByActiveTrueOrderByNameAsc()
                : profileRepository.findAllByOrderByNameAsc();
        return profiles.stream().map(p -> toResponse(p, counts.getOrDefault(p.getProfileId(), 0L))).toList();
    }

    @Override
    public CorporateCardProfileResponse create(CorporateCardProfileRequest request) {
        assertNameFree(request.name(), null);
        CorporateCardProfile profile = new CorporateCardProfile();
        apply(profile, request);
        profile.setActive(true);
        profile.setCreatedBy(currentUserService.getActorId());
        CorporateCardProfile saved = profileRepository.save(profile);
        log.info("Created card configuration {} ({})", saved.getProfileId(), saved.getName());
        return toResponse(saved, 0);
    }

    @Override
    public CorporateCardProfileResponse update(UUID profileId, CorporateCardProfileRequest request) {
        CorporateCardProfile profile = find(profileId);
        assertNameFree(request.name(), profileId);
        apply(profile, request);
        CorporateCardProfile saved = profileRepository.save(profile);
        return toResponse(saved, cardRepository.countByProfile_ProfileId(profileId));
    }

    @Override
    public CorporateCardProfileResponse setActive(UUID profileId, boolean active) {
        CorporateCardProfile profile = find(profileId);
        profile.setActive(active);
        CorporateCardProfile saved = profileRepository.save(profile);
        log.info("Card configuration {} {}", profileId, active ? "activated" : "deactivated");
        return toResponse(saved, cardRepository.countByProfile_ProfileId(profileId));
    }

    @Override
    public void delete(UUID profileId) {
        CorporateCardProfile profile = find(profileId);
        long inUse = cardRepository.countByProfile_ProfileId(profileId);
        if (inUse > 0) {
            throw new ResourceInUseException("\"" + profile.getName() + "\" is used by " + inUse + " card"
                    + (inUse == 1 ? "" : "s") + ". Deactivate it instead, so those cards keep their configuration.");
        }
        profileRepository.delete(profile);
        log.info("Deleted card configuration {} ({})", profileId, profile.getName());
    }

    // ------------------------------------------------------------------ helpers

    private void apply(CorporateCardProfile profile, CorporateCardProfileRequest request) {
        UUID previousCurrency = profile.getCurrency() != null ? profile.getCurrency().getCurrencyId() : null;
        UUID previousCostCenter = profile.getCostCenter() != null ? profile.getCostCenter().getCostCenterId() : null;
        profile.setName(request.name().trim());
        profile.setCardType(request.cardType());
        profile.setNetwork(networkService != null
                ? networkService.requireActiveNetwork(request.network(), profile.getNetwork())
                : request.network().trim().toUpperCase());
        profile.setIssuingBank(bankService != null
                ? bankService.requireActiveBank(request.issuingBank(), profile.getIssuingBank())
                : request.issuingBank().trim());
        profile.setCurrency(findCurrency(request.currencyId(), previousCurrency));
        // Both kinds may carry a cost center: a named card's tells which department it belongs to
        // (empty = the cardholder's own department).
        profile.setCostCenter(findCostCenter(request.costCenterId(), previousCostCenter));
        profile.setDefaultCreditLimit(request.defaultCreditLimit());
        profile.setNotes(request.notes() == null || request.notes().isBlank() ? null : request.notes().trim());
    }

    private Currency findCurrency(UUID currencyId, UUID previous) {
        if (currencyId == null) {
            return null;
        }
        Currency currency = currencyRepository.findById(currencyId)
                .orElseThrow(() -> new ResourceNotFoundException("Currency not found with id: " + currencyId));
        if (!isActive(currency.getStatus()) && !currencyId.equals(previous)) {
            throw new BusinessRuleViolationException("Currency " + currency.getCurrencyCode() + " is not Active and cannot be chosen.");
        }
        return currency;
    }

    private CostCenter findCostCenter(UUID costCenterId, UUID previous) {
        if (costCenterId == null) {
            return null;
        }
        CostCenter cc = costCenterRepository.findById(costCenterId)
                .orElseThrow(() -> new ResourceNotFoundException("Cost center not found with id: " + costCenterId));
        if (!isActive(cc.getStatus()) && !costCenterId.equals(previous)) {
            throw new BusinessRuleViolationException("Cost center " + cc.getCostCenterCode() + " is not Active and cannot be chosen.");
        }
        return cc;
    }

    /** A master row with no status yet counts as active (older rows). */
    private static boolean isActive(String status) {
        return status == null || ACTIVE.equalsIgnoreCase(status);
    }

    private void assertNameFree(String name, UUID currentId) {
        profileRepository.findByNameIgnoreCase(name.trim()).ifPresent(existing -> {
            if (!Objects.equals(existing.getProfileId(), currentId)) {
                throw new DuplicateResourceException("A card configuration named \"" + name.trim() + "\" already exists.");
            }
        });
    }

    private CorporateCardProfile find(UUID profileId) {
        return profileRepository.findById(profileId)
                .orElseThrow(() -> new ResourceNotFoundException("Card configuration not found with id: " + profileId));
    }

    static CorporateCardProfileResponse toResponse(CorporateCardProfile p, long cardCount) {
        Currency currency = p.getCurrency();
        CostCenter cc = p.getCostCenter();
        return new CorporateCardProfileResponse(
                p.getProfileId(), p.getName(),
                p.getCardType() != null ? p.getCardType().name() : null,
                p.getNetwork(),
                p.getIssuingBank(),
                currency != null ? currency.getCurrencyId() : null,
                currency != null ? currency.getCurrencyCode() : null,
                cc != null ? cc.getCostCenterId() : null,
                cc != null ? cc.getCostCenterCode() : null,
                cc != null ? cc.getCostCenterName() : null,
                p.getDefaultCreditLimit(), p.isActive(), p.getNotes(), cardCount,
                p.getCreatedBy(), p.getCreatedAt(), p.getUpdatedAt());
    }
}
