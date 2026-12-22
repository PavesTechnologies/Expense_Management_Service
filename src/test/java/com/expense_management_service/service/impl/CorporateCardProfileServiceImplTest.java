package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.common.exception.DuplicateResourceException;
import com.expense_management_service.common.exception.ResourceInUseException;
import com.expense_management_service.dto.request.CorporateCardProfileRequest;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.entity.CorporateCardProfile;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.Currency;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.repository.CorporateCardProfileRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.repository.CostCenterRepository;
import com.expense_management_service.repository.CurrencyRepository;
import com.expense_management_service.security.CurrentUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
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
class CorporateCardProfileServiceImplTest {

    @Mock private CorporateCardProfileRepository profileRepository;
    @Mock private CorporateCardRepository cardRepository;
    @Mock private CurrencyRepository currencyRepository;
    @Mock private CostCenterRepository costCenterRepository;
    @Mock private CurrentUserService currentUserService;

    private CorporateCardProfileServiceImpl service;
    private Currency inr;
    private CostCenter marketing;

    @BeforeEach
    void setUp() {
        service = new CorporateCardProfileServiceImpl(profileRepository, cardRepository, currencyRepository,
                costCenterRepository, currentUserService);
        inr = Currency.builder().currencyId(UUID.randomUUID()).currencyCode("INR").status("ACTIVE").build();
        marketing = CostCenter.builder().costCenterId(UUID.randomUUID()).costCenterCode("MKT")
                .costCenterName("Marketing").status("ACTIVE").build();
        when(currencyRepository.findById(inr.getCurrencyId())).thenReturn(Optional.of(inr));
        when(costCenterRepository.findById(marketing.getCostCenterId())).thenReturn(Optional.of(marketing));
        when(profileRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(currentUserService.getActorId()).thenReturn("9000001");
    }

    private CorporateCardProfileRequest request(String name, CorporateCardType type, UUID costCenterId) {
        return new CorporateCardProfileRequest(name, type, "VISA", "HDFC Bank", inr.getCurrencyId(),
                costCenterId, new BigDecimal("50000"), null);
    }

    @Test
    void create_savesActiveConfigurationWithMasters() {
        var r = service.create(request("HDFC Pool", CorporateCardType.SHARED_POOL, marketing.getCostCenterId()));
        assertThat(r.active()).isTrue();
        assertThat(r.currencyCode()).isEqualTo("INR");
        assertThat(r.costCenterCode()).isEqualTo("MKT");
        assertThat(r.createdBy()).isEqualTo("9000001");
        assertThat(r.cardCount()).isZero();
    }

    @Test
    void create_namedCardKeepsItsDepartmentCostCenter() {
        var r = service.create(request("HDFC Named", CorporateCardType.INDIVIDUAL, marketing.getCostCenterId()));
        assertThat(r.costCenterId()).isEqualTo(marketing.getCostCenterId());
    }

    @Test
    void create_refusesDuplicateName() {
        when(profileRepository.findByNameIgnoreCase("HDFC Pool")).thenReturn(Optional.of(
                CorporateCardProfile.builder().profileId(UUID.randomUUID()).name("hdfc pool").build()));
        assertThatThrownBy(() -> service.create(request("HDFC Pool", CorporateCardType.SHARED_POOL, null)))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    void create_refusesInactiveCostCenter() {
        marketing.setStatus("INACTIVE");
        assertThatThrownBy(() -> service.create(request("HDFC Pool", CorporateCardType.SHARED_POOL, marketing.getCostCenterId())))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("MKT");
    }

    @Test
    void update_keepsCostCenterThatWentInactive() {
        CorporateCardProfile existing = CorporateCardProfile.builder().profileId(UUID.randomUUID()).name("HDFC Pool")
                .cardType(CorporateCardType.SHARED_POOL).network("VISA").issuingBank("HDFC Bank")
                .costCenter(marketing).build();
        marketing.setStatus("INACTIVE");
        when(profileRepository.findById(existing.getProfileId())).thenReturn(Optional.of(existing));
        var r = service.update(existing.getProfileId(),
                request("HDFC Pool", CorporateCardType.SHARED_POOL, marketing.getCostCenterId()));
        assertThat(r.costCenterCode()).isEqualTo("MKT");
    }

    @Test
    void delete_refusedWhileCardsUseIt() {
        CorporateCardProfile existing = CorporateCardProfile.builder().profileId(UUID.randomUUID()).name("HDFC Pool").build();
        when(profileRepository.findById(existing.getProfileId())).thenReturn(Optional.of(existing));
        when(cardRepository.countByProfile_ProfileId(existing.getProfileId())).thenReturn(2L);
        assertThatThrownBy(() -> service.delete(existing.getProfileId()))
                .isInstanceOf(ResourceInUseException.class)
                .hasMessageContaining("Deactivate");
        verify(profileRepository, never()).delete(any());
    }

    @Test
    void list_countsCardsPerConfiguration() {
        CorporateCardProfile p = CorporateCardProfile.builder().profileId(UUID.randomUUID()).name("HDFC Pool")
                .cardType(CorporateCardType.SHARED_POOL).network("VISA").build();
        when(profileRepository.findAllByOrderByNameAsc()).thenReturn(List.of(p));
        when(cardRepository.countCardsByProfile()).thenReturn(List.<Object[]>of(new Object[]{p.getProfileId(), 3L}));
        assertThat(service.list(false)).singleElement().satisfies(r -> assertThat(r.cardCount()).isEqualTo(3));
    }

    // --------------------------------------------------- onboarding a card from a configuration

    @Test
    void withProfile_configurationWinsAndFillsBlanks() {
        CorporateCardProfile p = CorporateCardProfile.builder().profileId(UUID.randomUUID()).name("HDFC Pool")
                .cardType(CorporateCardType.SHARED_POOL).network("MASTERCARD").issuingBank("HDFC Bank")
                .currency(inr).costCenter(marketing).defaultCreditLimit(new BigDecimal("75000")).build();
        CorporateCardRequest form = new CorporateCardRequest("Pool 7", "1111", "VISA", "Other Bank",
                CorporateCardType.INDIVIDUAL, null, null, null, null, p.getProfileId());
        CorporateCardRequest r = CorporateCardServiceImpl.withProfile(form, p);
        assertThat(r.network()).isEqualTo("MASTERCARD");
        assertThat(r.issuingBank()).isEqualTo("HDFC Bank");
        assertThat(r.cardType()).isEqualTo(CorporateCardType.SHARED_POOL);
        assertThat(r.currencyId()).isEqualTo(inr.getCurrencyId());
        assertThat(r.costCenterId()).isEqualTo(marketing.getCostCenterId());
        assertThat(r.creditLimit()).isEqualByComparingTo("75000");
    }

    @Test
    void withProfile_formLimitOverridesDefault() {
        CorporateCardProfile p = CorporateCardProfile.builder().profileId(UUID.randomUUID()).name("HDFC Pool")
                .cardType(CorporateCardType.SHARED_POOL).network("VISA").issuingBank("HDFC Bank")
                .defaultCreditLimit(new BigDecimal("75000")).build();
        CorporateCardRequest form = new CorporateCardRequest("Pool 7", "1111", null, null, null, null,
                new BigDecimal("20000"), null, null, p.getProfileId());
        assertThat(CorporateCardServiceImpl.withProfile(form, p).creditLimit()).isEqualByComparingTo("20000");
    }

    @Test
    void withoutProfile_typeNetworkAndBankAreRequired() {
        CorporateCardRequest form = new CorporateCardRequest("Pool 7", "1111", null, "HDFC Bank",
                CorporateCardType.SHARED_POOL, null, null, null);
        assertThatThrownBy(() -> CorporateCardServiceImpl.withProfile(form, null))
                .isInstanceOf(BusinessRuleViolationException.class);
    }
}
