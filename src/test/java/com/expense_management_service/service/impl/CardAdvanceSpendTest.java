package com.expense_management_service.service.impl;

import com.expense_management_service.entity.CashAdvance;
import com.expense_management_service.entity.CorporateCard;
import com.expense_management_service.entity.CorporateCardAssignment;
import com.expense_management_service.repository.CorporateCardAssignmentRepository;
import com.expense_management_service.repository.ExpenseLineItemRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A company card request owes only its spend above the card limit; unused limit is never owed. */
class CardAdvanceSpendTest {

    private final CorporateCardAssignmentRepository assignments = mock(CorporateCardAssignmentRepository.class);
    private final ExpenseLineItemRepository lines = mock(ExpenseLineItemRepository.class);
    private final CardAdvanceSpend spend = new CardAdvanceSpend(assignments, lines);

    private final UUID advanceId = UUID.randomUUID();
    private final UUID cardId = UUID.randomUUID();

    private CashAdvance cardRequest() {
        return CashAdvance.builder().advanceId(advanceId).requestType("CORPORATE_CARD").status("CARD_ISSUED")
                .amount(new BigDecimal("2000")).approvedAmount(new BigDecimal("2000")).build();
    }

    private void givenCard(BigDecimal limit, LocalDate returned, String spent) {
        CorporateCardAssignment a = CorporateCardAssignment.builder().card(CorporateCard.builder().cardId(cardId).build())
                .employeeId("E1").assignedFrom(LocalDate.of(2026, 12, 1)).assignedTo(returned)
                .tripCashAdvanceId(advanceId).spendLimit(limit).build();
        when(assignments.findByTripCashAdvanceIdOrderByAssignedFromDescAssignedAtDesc(advanceId)).thenReturn(List.of(a));
        when(lines.sumCardSpend(eq(cardId), eq("E1"), any(), any())).thenReturn(new BigDecimal(spent));
    }

    @Test
    void spendAboveTheLimit_isOwedBack() {
        givenCard(new BigDecimal("2000"), LocalDate.of(2026, 12, 20), "2600");
        CardAdvanceSpend.Figures f = spend.figures(cardRequest());
        assertThat(f.accepted()).isEqualByComparingTo("2000");
        assertThat(f.spent()).isEqualByComparingTo("2600");
        assertThat(f.excess()).isEqualByComparingTo("600");
        assertThat(f.cardReturned()).isTrue();
    }

    @Test
    void spendWithinTheLimit_owesNothing() {
        givenCard(new BigDecimal("2000"), null, "1500");
        CardAdvanceSpend.Figures f = spend.figures(cardRequest());
        assertThat(f.excess()).isEqualByComparingTo("0");
        assertThat(f.cardReturned()).isFalse();
    }

    @Test
    void withoutASpendLimit_theApprovedAmountIsAccepted() {
        givenCard(null, null, "2500");
        assertThat(spend.figures(cardRequest()).excess()).isEqualByComparingTo("500");
    }

    @Test
    void aCashAdvance_hasNoCardFigures() {
        CashAdvance cash = CashAdvance.builder().advanceId(advanceId).requestType("COMPLETE_NEW").build();
        assertThat(spend.figures(cash)).isEqualTo(CardAdvanceSpend.Figures.NONE);
    }
}
