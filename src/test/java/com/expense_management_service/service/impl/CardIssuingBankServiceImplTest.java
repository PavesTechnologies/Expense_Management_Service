package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.dto.request.CardIssuingBankRequest;
import com.expense_management_service.entity.CardIssuingBank;
import com.expense_management_service.repository.CardIssuingBankRepository;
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
class CardIssuingBankServiceImplTest {

    @Mock private CardIssuingBankRepository bankRepository;
    @Mock private CorporateCardProfileRepository profileRepository;
    @Mock private CorporateCardRepository cardRepository;
    @Mock private CurrentUserService currentUserService;

    private CardIssuingBankServiceImpl service;
    private CardIssuingBank hdfc;

    @BeforeEach
    void setUp() {
        service = new CardIssuingBankServiceImpl(bankRepository, profileRepository, cardRepository, currentUserService);
        hdfc = CardIssuingBank.builder().bankId(UUID.randomUUID()).bankName("HDFC Bank").bankCode("HDFC").active(true).build();
        when(bankRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(bankRepository.findById(hdfc.getBankId())).thenReturn(Optional.of(hdfc));
        when(bankRepository.findByBankNameIgnoreCase("hdfc bank")).thenReturn(Optional.of(hdfc));
        when(bankRepository.findByBankNameIgnoreCase("HDFC Bank")).thenReturn(Optional.of(hdfc));
        when(currentUserService.getActorId()).thenReturn("9000001");
    }

    @Test
    void create_uppercasesCodeAndRefusesDuplicates() {
        var r = service.create(new CardIssuingBankRequest("Axis Bank", "axis"));
        assertThat(r.bankCode()).isEqualTo("AXIS");
        assertThat(r.active()).isTrue();
        assertThatThrownBy(() -> service.create(new CardIssuingBankRequest("HDFC Bank", null)))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    void rename_cascadesToConfigurationsAndCards() {
        service.update(hdfc.getBankId(), new CardIssuingBankRequest("HDFC Bank Ltd", "HDFC"));
        verify(profileRepository).renameIssuingBank("HDFC Bank", "HDFC Bank Ltd");
        verify(cardRepository).renameIssuingBank("HDFC Bank", "HDFC Bank Ltd");
    }

    @Test
    void delete_refusedWhileInUse() {
        when(cardRepository.countByIssuingBankIgnoreCase("HDFC Bank")).thenReturn(3L);
        assertThatThrownBy(() -> service.delete(hdfc.getBankId())).isInstanceOf(ResourceInUseException.class);
        verify(bankRepository, never()).delete(any());
    }

    @Test
    void requireActiveBank_usesMasterSpelling() {
        assertThat(service.requireActiveBank("hdfc bank", null)).isEqualTo("HDFC Bank");
    }

    @Test
    void requireActiveBank_refusesUnknownAndInactive() {
        assertThatThrownBy(() -> service.requireActiveBank("Unknown Bank", null))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("bank master");
        hdfc.setActive(false);
        assertThatThrownBy(() -> service.requireActiveBank("HDFC Bank", null))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("inactive");
    }

    @Test
    void requireActiveBank_keepsUnchangedOlderValue() {
        assertThat(service.requireActiveBank("hdfc", "hdfc")).isEqualTo("hdfc");
    }
}
