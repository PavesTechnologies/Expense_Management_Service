package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.request.CardNetworkRequest;
import com.expense_management_service.dto.response.CardNetworkResponse;
import com.expense_management_service.entity.CardNetworkMaster;
import com.expense_management_service.repository.CardNetworkMasterRepository;
import com.expense_management_service.repository.CorporateCardProfileRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.CardNetworkService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class CardNetworkServiceImpl implements CardNetworkService {

    private final CardNetworkMasterRepository networkRepository;
    private final CorporateCardProfileRepository profileRepository;
    private final CorporateCardRepository cardRepository;
    private final CurrentUserService currentUserService;

    @Override
    @Transactional(readOnly = true)
    public List<CardNetworkResponse> list(boolean activeOnly) {
        List<CardNetworkMaster> networks = activeOnly
                ? networkRepository.findByActiveTrueOrderByNetworkNameAsc()
                : networkRepository.findAllByOrderByNetworkNameAsc();
        return networks.stream().map(this::toResponse).toList();
    }

    @Override
    public CardNetworkResponse create(CardNetworkRequest request) {
        String code = request.networkCode().trim().toUpperCase();
        String name = request.networkName().trim();
        networkRepository.findByNetworkCodeIgnoreCase(code).ifPresent(n -> {
            throw new DuplicateResourceException("Network code " + code + " already exists (" + n.getNetworkName() + ").");
        });
        assertNameFree(name, null);
        CardNetworkMaster saved = networkRepository.save(CardNetworkMaster.builder()
                .networkCode(code).networkName(name).active(true).createdBy(currentUserService.getActorId()).build());
        log.info("Added card network {} ({})", code, name);
        return toResponse(saved);
    }

    @Override
    public CardNetworkResponse update(UUID networkId, CardNetworkRequest request) {
        CardNetworkMaster network = find(networkId);
        if (request.networkCode() != null && !network.getNetworkCode().equalsIgnoreCase(request.networkCode().trim())) {
            throw new BusinessRuleViolationException("The network code " + network.getNetworkCode()
                    + " cannot be changed: cards store it. Add a new network instead.");
        }
        String name = request.networkName().trim();
        assertNameFree(name, networkId);
        network.setNetworkName(name);
        return toResponse(networkRepository.save(network));
    }

    @Override
    public CardNetworkResponse setActive(UUID networkId, boolean active) {
        CardNetworkMaster network = find(networkId);
        network.setActive(active);
        return toResponse(networkRepository.save(network));
    }

    @Override
    public void delete(UUID networkId) {
        CardNetworkMaster network = find(networkId);
        long configurations = profileRepository.countByNetwork(network.getNetworkCode());
        long cards = cardRepository.countByNetwork(network.getNetworkCode());
        if (configurations + cards > 0) {
            throw new ResourceInUseException(network.getNetworkName() + " is used by " + configurations
                    + " configuration(s) and " + cards + " card(s). Deactivate it instead, so they keep their network.");
        }
        networkRepository.delete(network);
        log.info("Deleted card network {}", network.getNetworkCode());
    }

    @Override
    @Transactional(readOnly = true)
    public String requireActiveNetwork(String networkCode, String previous) {
        if (networkCode == null || networkCode.isBlank()) {
            throw new BusinessRuleViolationException("Choose the card network.");
        }
        String code = networkCode.trim().toUpperCase();
        if (previous != null && previous.equalsIgnoreCase(code)) {
            return previous; // unchanged: may stay even if the network was deactivated
        }
        CardNetworkMaster network = networkRepository.findByNetworkCodeIgnoreCase(code).orElseThrow(() ->
                new BusinessRuleViolationException("Network " + code + " is not in the network master. Add it under"
                        + " Masters > Card Configuration > Networks, or choose another network."));
        if (!network.isActive()) {
            throw new BusinessRuleViolationException(network.getNetworkName() + " is inactive in the network master and cannot be chosen.");
        }
        return network.getNetworkCode();
    }

    private void assertNameFree(String name, UUID currentId) {
        networkRepository.findByNetworkNameIgnoreCase(name).ifPresent(n -> {
            if (!Objects.equals(n.getNetworkId(), currentId)) {
                throw new DuplicateResourceException("A network named \"" + name + "\" already exists.");
            }
        });
    }

    private CardNetworkMaster find(UUID networkId) {
        return networkRepository.findById(networkId)
                .orElseThrow(() -> new ResourceNotFoundException("Card network not found with id: " + networkId));
    }

    private CardNetworkResponse toResponse(CardNetworkMaster n) {
        return new CardNetworkResponse(n.getNetworkId(), n.getNetworkCode(), n.getNetworkName(), n.isActive(),
                profileRepository.countByNetwork(n.getNetworkCode()), cardRepository.countByNetwork(n.getNetworkCode()),
                n.getCreatedBy(), n.getCreatedAt(), n.getUpdatedAt());
    }
}
