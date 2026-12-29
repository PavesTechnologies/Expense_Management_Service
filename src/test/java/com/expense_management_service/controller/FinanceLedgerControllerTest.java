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
import java.util.List;

import static com.expense_management_service.security.RoleConstants.ROLE_FINANCE;
import static com.expense_management_service.security.RoleConstants.ROLE_GENERAL;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(FinanceLedgerController.class)
@Import({SecurityConfig.class, JwtAuthConverter.class})
@TestPropertySource(properties = "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://test-issuer.invalid")
class FinanceLedgerControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EmployeeLedgerService employeeLedgerService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void teamLedger_returns200_forFinance_andPassesEmployee() throws Exception {
        when(employeeLedgerService.teamLedger(isNull(), isNull(), eq("EMP-7"))).thenReturn(new EmployeeLedgerResponse(
                "INR", null, null, BigDecimal.ZERO, new BigDecimal("5000"), BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("5000"), List.of(), BigDecimal.ZERO, BigDecimal.ZERO));

        mockMvc.perform(get("/xms/finance/ledger").param("employeeId", "EMP-7")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalIn").value(5000));
    }

    @Test
    void teamLedger_returns403_forEmployee() throws Exception {
        mockMvc.perform(get("/xms/finance/ledger").with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL))))
                .andExpect(status().isForbidden());
    }
}
