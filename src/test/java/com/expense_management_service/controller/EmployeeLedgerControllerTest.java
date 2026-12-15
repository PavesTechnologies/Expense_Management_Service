package com.expense_management_service.controller;

import com.expense_management_service.config.SecurityConfig;
import com.expense_management_service.dto.response.EmployeeLedgerResponse;
import com.expense_management_service.security.JwtAuthConverter;
import com.expense_management_service.service.EmployeeLedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.expense_management_service.security.RoleConstants.ROLE_GENERAL;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EmployeeLedgerController.class)
@Import({SecurityConfig.class, JwtAuthConverter.class})
@TestPropertySource(properties = "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://test-issuer.invalid")
class EmployeeLedgerControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EmployeeLedgerService employeeLedgerService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void myLedger_returns200_forEmployee_andPassesDates() throws Exception {
        LocalDate from = LocalDate.of(2026, 1, 1);
        LocalDate to = LocalDate.of(2026, 12, 31);
        when(employeeLedgerService.myLedger(eq(from), eq(to))).thenReturn(new EmployeeLedgerResponse(
                "INR", from, to, BigDecimal.ZERO, new BigDecimal("1000"), new BigDecimal("200"), BigDecimal.ZERO,
                new BigDecimal("800"), List.of(), BigDecimal.ZERO, BigDecimal.ZERO));

        mockMvc.perform(get("/xms/employee/ledger/me").param("from", "2026-01-01").param("to", "2026-12-31")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.closingBalance").value(800));
    }

    @Test
    void myLedger_returns401_withoutToken() throws Exception {
        mockMvc.perform(get("/xms/employee/ledger/me")).andExpect(status().isUnauthorized());
    }
}
