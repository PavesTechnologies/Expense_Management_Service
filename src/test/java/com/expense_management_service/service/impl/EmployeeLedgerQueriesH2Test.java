package com.expense_management_service.service.impl;

import com.expense_management_service.dto.response.EmployeeLedgerResponse;
import com.expense_management_service.security.CurrentUserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Runs every ledger query against an in-memory schema built from the entities, so a JPQL mistake (a wrong field or
 * join) fails here instead of at runtime. The tables are empty; the balance maths is covered in
 * {@link EmployeeLedgerServiceImplTest}.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(EmployeeLedgerServiceImpl.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ledger;MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE,YEAR,MONTH,KEY",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "exchange.rate.base-currency=INR"
})
class EmployeeLedgerQueriesH2Test {

    @Autowired
    private EmployeeLedgerServiceImpl service;

    @MockitoBean
    private CurrentUserService currentUserService;

    @Autowired
    private jakarta.persistence.EntityManager em;

    private com.expense_management_service.entity.CashAdvance advance(com.expense_management_service.entity.Currency inr,
                                                                       String number, String requestType) {
        com.expense_management_service.entity.CashAdvance a = com.expense_management_service.entity.CashAdvance.builder()
                .employeeId("EMP-1").advanceNumber(number).title(number).amount(new java.math.BigDecimal("5000"))
                .currency(inr).status("SETTLEMENT_PENDING").requestType(requestType)
                .disbursedAt(java.time.LocalDateTime.of(2026, 3, 1, 10, 0)).build();
        em.persist(a);
        return a;
    }

    private void repayment(com.expense_management_service.entity.CashAdvance a, String amount, String method) {
        em.persist(com.expense_management_service.entity.CashAdvanceRepayment.builder().cashAdvance(a)
                .amount(new java.math.BigDecimal(amount)).paymentMethod(method).paymentMode(method)
                .paymentReference(method + "-" + amount).repaidAt(java.time.LocalDateTime.of(2026, 3, 5, 10, 0)).build());
    }

    /**
     * A BYPASSED repayment (Finance waiving a card deduction) moved no money, and a legacy card request stored as an
     * advance is card money: neither may appear as advance cash in the ledger. A real cash return still does.
     */
    @Test
    void bypassedRepayments_andCardAdvances_areNotLedgerMoney() {
        when(currentUserService.getEmployeeId()).thenReturn("EMP-1");
        com.expense_management_service.entity.Currency inr = com.expense_management_service.entity.Currency.builder()
                .currencyCode("INR").currencyName("Rupee").decimalPlaces(2).build();
        em.persist(inr);
        com.expense_management_service.entity.CashAdvance cash = advance(inr, "CA-1", "NEW_ADVANCE");
        com.expense_management_service.entity.CashAdvance card = advance(inr, "CA-CARD", CorporateCardServiceImpl.CARD_ADVANCE_TYPE);
        repayment(cash, "1000", "BANK_TRANSFER");
        repayment(cash, "700", CashAdvanceUtilizationCalculator.BYPASS_METHOD);
        repayment(card, "300", "PAYROLL");
        em.flush();
        em.clear();

        EmployeeLedgerResponse mine = service.myLedger(null, null);

        assertThat(mine.entries()).extracting(EmployeeLedgerResponse.Entry::reference).containsOnly("CA-1");
        assertThat(mine.entries()).extracting(EmployeeLedgerResponse.Entry::type)
                .containsExactlyInAnyOrder("ADVANCE_DISBURSED", "ADVANCE_RETURNED");
        assertThat(mine.totalOut()).isEqualByComparingTo("1000");
        assertThat(mine.advances()).extracting(EmployeeLedgerResponse.AdvanceStatus::reference).containsExactly("CA-1");
    }

    @Test
    void everyQueryRuns_forOneEmployee_andForEveryone() {
        when(currentUserService.getEmployeeId()).thenReturn("EMP-1");

        EmployeeLedgerResponse mine = service.myLedger(null, null);
        EmployeeLedgerResponse team = service.teamLedger(null, null, null);
        EmployeeLedgerResponse one = service.teamLedger(null, null, "EMP-1");

        assertThat(mine.entries()).isEmpty();
        assertThat(team.entries()).isEmpty();
        assertThat(one.currencyCode()).isEqualTo("INR");
        // The advance-status queries (advances, deduction plans, payroll requests) run too.
        assertThat(mine.advances()).isEmpty();
        assertThat(team.advances()).isEmpty();
    }
}
