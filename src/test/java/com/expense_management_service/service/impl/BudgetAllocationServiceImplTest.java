package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.BusinessRuleViolationException;
import com.expense_management_service.dto.request.BudgetAllocationRequest;
import com.expense_management_service.dto.request.CardLimitAllocationRequest;
import com.expense_management_service.dto.response.BudgetAllocationResponse;
import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CostCenter;
import com.expense_management_service.entity.CostCenterBudget;
import com.expense_management_service.entity.CostCenterBudgetAllocation;
import com.expense_management_service.entity.ExpenseLineItem;
import com.expense_management_service.entity.ExpenseReport;
import com.expense_management_service.enums.CorporateCardStatus;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.repository.AuditLogRepository;
import com.expense_management_service.repository.CorporateCardRepository;
import com.expense_management_service.repository.CostCenterBudgetAllocationRepository;
import com.expense_management_service.repository.CostCenterBudgetRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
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
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BudgetAllocationServiceImplTest {

    @Mock private CostCenterBudgetRepository budgetRepository;
    @Mock private CostCenterBudgetAllocationRepository allocationRepository;
    @Mock private CorporateCardRepository cardRepository;
    @Mock private ExpenseLineItemRepository lineItemRepository;
    @Mock private AuditLogRepository auditLogRepository;
    @Mock private CurrentUserService currentUserService;

    private BudgetAllocationServiceImpl service;
    private CostCenter eng;
    private CostCenterBudget budget;
    private CorporateCard visa;
    private CorporateCard rupay;

    @BeforeEach
    void setUp() {
        service = new BudgetAllocationServiceImpl(budgetRepository, allocationRepository, cardRepository, lineItemRepository,
                auditLogRepository, currentUserService);
        eng = CostCenter.builder().costCenterId(UUID.randomUUID()).costCenterCode("Eng").costCenterName("Engineering").build();
        // ₹10L budget: default split 60% cards (₹6L) / 40% liquid cash (₹4L) / 0% reserve.
        budget = CostCenterBudget.builder().budgetId(UUID.randomUUID()).costCenter(eng).fiscalYear("FY2026")
                .budgetAmount(new BigDecimal("1000000")).availableBudget(new BigDecimal("1000000"))
                .cashAdvanceAllocated(new BigDecimal("50000")).cashAdvanceFeeAllocated(new BigDecimal("500")).build();
        visa = card("HDFC Visa", "200000", CorporateCardStatus.ACTIVE);
        rupay = card("RuPay", "100000", CorporateCardStatus.ACTIVE);
        CorporateCard closed = card("Old", "900000", CorporateCardStatus.CLOSED);
        when(budgetRepository.findAll()).thenReturn(List.of(budget));
        when(budgetRepository.findById(budget.getBudgetId())).thenReturn(Optional.of(budget));
        when(cardRepository.findAllByOrderByNicknameAsc()).thenReturn(List.of(visa, rupay, closed));
        when(allocationRepository.findAll()).thenReturn(List.of());
        when(allocationRepository.findByBudget_BudgetId(any())).thenReturn(Optional.empty());
        when(allocationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(currentUserService.getActorId()).thenReturn("9000001");

        ExpenseReport plain = ExpenseReport.builder().reportId(UUID.randomUUID()).costCenter(eng).build();
        ExpenseReport advanceLinked = ExpenseReport.builder().reportId(UUID.randomUUID()).costCenter(eng)
                .cashAdvance(CashAdvance.builder().build()).build();
        when(lineItemRepository.findForBudgetUsage(anyString(), anyCollection())).thenReturn(List.of(
                line(plain, "30000", visa),          // card expense -> cards
                line(plain, "12000", null),          // employee-paid -> liquid cash (direct)
                line(advanceLinked, "40000", null)   // covered by the cash advance, not counted again
        ));
    }

    private CorporateCard card(String nickname, String limit, CorporateCardStatus status) {
        return CorporateCard.builder().cardId(UUID.randomUUID()).nickname(nickname).lastFour("1234")
                .cardType(CorporateCardType.SHARED_POOL).costCenter(eng).creditLimit(new BigDecimal(limit)).status(status).build();
    }

    private static ExpenseLineItem line(ExpenseReport report, String amount, CorporateCard card) {
        return ExpenseLineItem.builder().lineItemId(UUID.randomUUID()).report(report).baseAmount(new BigDecimal(amount))
                .corporateCard(card).expenseSplits(List.of()).build();
    }

    private static BudgetAllocationResponse.Bucket bucket(BudgetAllocationResponse r, String key) {
        return r.buckets().stream().filter(b -> b.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void list_splitsTheBudgetAndTracksEachPart() {
        BudgetAllocationResponse r = service.list("FY2026").get(0);

        assertThat(r.defaultSplit()).isTrue();
        var cards = bucket(r, BudgetAllocationResponse.CARDS);
        assertThat(cards.allocated()).isEqualByComparingTo("600000");
        assertThat(cards.committed()).isEqualByComparingTo("300000"); // active cards only
        assertThat(cards.used()).isEqualByComparingTo("30000");
        assertThat(cards.usedPercent()).isEqualByComparingTo("50.0");
        assertThat(cards.status()).isEqualTo(BudgetAllocationResponse.OK);

        var liquid = bucket(r, BudgetAllocationResponse.LIQUID_CASH);
        assertThat(liquid.allocated()).isEqualByComparingTo("400000");
        assertThat(liquid.used()).isEqualByComparingTo("62500"); // 50,000 + 500 fee + 12,000 direct
        assertThat(liquid.parts()).extracting(BudgetAllocationResponse.Part::amount)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("50500"), new BigDecimal("12000"));

        assertThat(r.cards()).hasSize(2);
        var visaShare = r.cards().get(0);
        assertThat(visaShare.nickname()).isEqualTo("HDFC Visa");
        assertThat(visaShare.spent()).isEqualByComparingTo("30000");
        assertThat(visaShare.remaining()).isEqualByComparingTo("170000");
        assertThat(visaShare.usedPercent()).isEqualByComparingTo("15.0");
        assertThat(visaShare.status()).isEqualTo(BudgetAllocationResponse.OK);
        assertThat(visaShare.holderEmployeeId()).isNull(); // with Finance
    }

    @Test
    void update_requiresTheSplitToAddUpTo100() {
        assertThatThrownBy(() -> service.update(budget.getBudgetId(),
                new BudgetAllocationRequest(new BigDecimal("60"), new BigDecimal("30"), BigDecimal.ZERO)))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("100%");
        verify(allocationRepository, never()).save(any());
    }

    @Test
    void update_savesTheSplitAndAudits() {
        var r = service.update(budget.getBudgetId(),
                new BudgetAllocationRequest(new BigDecimal("50"), new BigDecimal("40"), new BigDecimal("10")));

        assertThat(r.defaultSplit()).isFalse();
        assertThat(bucket(r, BudgetAllocationResponse.RESERVE).allocated()).isEqualByComparingTo("100000");
        verify(auditLogRepository).save(any());
    }

    @Test
    void allocateCardLimits_handsOutTheCardsShare() {
        var r = service.allocateCardLimits(budget.getBudgetId(), new CardLimitAllocationRequest(List.of(
                new CardLimitAllocationRequest.CardLimit(visa.getCardId(), new BigDecimal("400000")),
                new CardLimitAllocationRequest.CardLimit(rupay.getCardId(), new BigDecimal("200000")))));

        assertThat(visa.getCreditLimit()).isEqualByComparingTo("400000");
        assertThat(bucket(r, BudgetAllocationResponse.CARDS).committed()).isEqualByComparingTo("600000");
    }

    @Test
    void allocateCardLimits_refusesMoreThanTheCardsShare() {
        assertThatThrownBy(() -> service.allocateCardLimits(budget.getBudgetId(), new CardLimitAllocationRequest(List.of(
                new CardLimitAllocationRequest.CardLimit(visa.getCardId(), new BigDecimal("550000"))))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("more than the cards share");
        assertThat(visa.getCreditLimit()).isEqualByComparingTo("200000");
    }

    @Test
    void allocateCardLimits_refusesACardOfAnotherCostCenter() {
        assertThatThrownBy(() -> service.allocateCardLimits(budget.getBudgetId(), new CardLimitAllocationRequest(List.of(
                new CardLimitAllocationRequest.CardLimit(UUID.randomUUID(), new BigDecimal("1000"))))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("not an active card");
    }
}
