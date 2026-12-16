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
