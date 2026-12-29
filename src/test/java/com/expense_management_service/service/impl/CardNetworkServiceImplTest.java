package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.dto.request.CardNetworkRequest;
import com.expense_management_service.entity.CardNetworkMaster;
import com.expense_management_service.repository.CardNetworkMasterRepository;
import com.expense_management_service.repository.CorporateCardProfileRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.security.CurrentUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CardNetworkServiceImplTest {

    @Mock private CardNetworkMasterRepository networkRepository;
    @Mock private CorporateCardProfileRepository profileRepository;
    @Mock private CorporateCardRepository cardRepository;
    @Mock private CurrentUserService currentUserService;

    private CardNetworkServiceImpl service;
    private CardNetworkMaster visa;

    @BeforeEach
    void setUp() {
        service = new CardNetworkServiceImpl(networkRepository, profileRepository, cardRepository, currentUserService);
        visa = CardNetworkMaster.builder().networkId(UUID.randomUUID()).networkCode("VISA").networkName("Visa").active(true).build();
        when(networkRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(networkRepository.findById(visa.getNetworkId())).thenReturn(Optional.of(visa));
        when(networkRepository.findByNetworkCodeIgnoreCase("VISA")).thenReturn(Optional.of(visa));
    }

    @Test
    void create_uppercasesCodeAndRefusesDuplicateCode() {
        var r = service.create(new CardNetworkRequest("discover", "Discover"));
        assertThat(r.networkCode()).isEqualTo("DISCOVER");
        assertThatThrownBy(() -> service.create(new CardNetworkRequest("visa", "Visa 2")))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    void update_renamesButNeverChangesTheCode() {
        assertThat(service.update(visa.getNetworkId(), new CardNetworkRequest("VISA", "Visa Inc.")).networkName()).isEqualTo("Visa Inc.");
        assertThatThrownBy(() -> service.update(visa.getNetworkId(), new CardNetworkRequest("VISA2", "Visa")))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("cannot be changed");
    }

    @Test
    void delete_refusedWhileInUse() {
        when(cardRepository.countByNetwork("VISA")).thenReturn(4L);
        assertThatThrownBy(() -> service.delete(visa.getNetworkId())).isInstanceOf(ResourceInUseException.class);
        verify(networkRepository, never()).delete(any());
    }

    @Test
    void requireActiveNetwork_checksMasterAndKeepsUnchanged() {
        assertThat(service.requireActiveNetwork("visa", null)).isEqualTo("VISA");
        assertThatThrownBy(() -> service.requireActiveNetwork("NOPE", null))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("network master");
        visa.setActive(false);
        assertThatThrownBy(() -> service.requireActiveNetwork("VISA", null))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("inactive");
        assertThat(service.requireActiveNetwork("VISA", "VISA")).isEqualTo("VISA");
    }
}
