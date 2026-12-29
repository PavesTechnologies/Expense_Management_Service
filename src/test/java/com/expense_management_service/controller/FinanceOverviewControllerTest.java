package com.expense_management_service.controller;

import com.expense_management_service.config.SecurityConfig;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.AttentionItem;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.CategorySlice;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.DepartmentBudget;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.ExpenseMetrics;
import com.expense_management_service.dto.response.FinanceOverviewExpensesResponse.MonthPoint;
import com.expense_management_service.dto.response.OverviewDepartmentListResponse;
import com.expense_management_service.dto.response.OverviewDepartmentListResponse.OverviewDepartment;
import com.expense_management_service.security.JwtAuthConverter;
import com.expense_management_service.service.FinanceOverviewService;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static com.expense_management_service.security.RoleConstants.ROLE_ADMIN;
import static com.expense_management_service.security.RoleConstants.ROLE_FINANCE;
import static com.expense_management_service.security.RoleConstants.ROLE_GENERAL;
import static com.expense_management_service.security.RoleConstants.ROLE_MANAGER;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-layer slice test for {@link FinanceOverviewController}: the REST contract, the date/department
 * query parameters and RBAC (401/403/200/400/422), with {@link FinanceOverviewService} mocked and
 * {@link JwtDecoder} stubbed only to satisfy {@link SecurityConfig}'s bean graph.
 */
@WebMvcTest(FinanceOverviewController.class)
@Import({SecurityConfig.class, JwtAuthConverter.class})
@TestPropertySource(properties = "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://test-issuer.invalid")
class FinanceOverviewControllerTest {

    private static final String EXPENSES = "/xms/finance/overview/expenses";
    private static final String DEPARTMENTS = "/xms/finance/overview/departments";
    private static final UUID DEPARTMENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private FinanceOverviewService financeOverviewService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private static ExpenseMetrics metrics(long total) {
        BigDecimal amount = BigDecimal.valueOf(total);
        return new ExpenseMetrics(amount, 3, amount, 2, BigDecimal.ZERO, 1, BigDecimal.ZERO, 0,
                amount, 1, BigDecimal.ZERO, 0, amount, BigDecimal.ZERO, 0, 1);
    }

    private static FinanceOverviewExpensesResponse expensesResponse() {
        return new FinanceOverviewExpensesResponse(
                LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31),
                LocalDate.of(2026, 7, 2), LocalDate.of(2026, 9, 30),
                DEPARTMENT_ID, "Engineering", "INR",
                metrics(182000), metrics(174000),
                List.of(new MonthPoint("2026-11", "Nov", BigDecimal.valueOf(120000), BigDecimal.valueOf(20000),
                        BigDecimal.valueOf(90000))),
                List.of(new CategorySlice(UUID.randomUUID(), "Travel", 12, BigDecimal.valueOf(96000))),
                List.of(new DepartmentBudget(DEPARTMENT_ID, "Engineering", "2026-27",
                        BigDecimal.valueOf(500000), BigDecimal.valueOf(182000))),
                List.of(new AttentionItem(UUID.randomUUID(), "EXP-1001", "Client visit", "5100014",
                        "PENDING_APPROVAL", "Manager approval", BigDecimal.valueOf(18400),
                        LocalDateTime.of(2026, 11, 11, 9, 0), 4)));
    }

    private static OverviewDepartmentListResponse departmentsResponse() {
        return new OverviewDepartmentListResponse(
                LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31), "INR", 171, BigDecimal.valueOf(765000),
                List.of(new OverviewDepartment(DEPARTMENT_ID, "Engineering", true, 164, BigDecimal.valueOf(742000)),
                        new OverviewDepartment(null, "Unassigned", true, 7, BigDecimal.valueOf(23000))));
    }

    // ------------------------------------------------------------------ expenses

    @Test
    void expensesReturnsCurrentAndPreviousPeriodForFinance() throws Exception {
        when(financeOverviewService.expenses(any(), any(), any())).thenReturn(expensesResponse());

        mockMvc.perform(get(EXPENSES)
                        .param("from", "2026-10-01").param("to", "2026-12-31")
                        .param("departmentId", DEPARTMENT_ID.toString())
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.baseCurrencyCode").value("INR"))
                .andExpect(jsonPath("$.data.departmentName").value("Engineering"))
                .andExpect(jsonPath("$.data.current.total").value(182000))
                .andExpect(jsonPath("$.data.previous.total").value(174000))
                .andExpect(jsonPath("$.data.monthly[0].label").value("Nov"))
                .andExpect(jsonPath("$.data.categories[0].categoryName").value("Travel"))
                .andExpect(jsonPath("$.data.attention[0].kind").value("Manager approval"));

        verify(financeOverviewService).expenses(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31), DEPARTMENT_ID);
    }

    @Test
    void expensesPassesNullDepartmentWhenFilterIsOmitted() throws Exception {
        when(financeOverviewService.expenses(any(), any(), any())).thenReturn(expensesResponse());

        mockMvc.perform(get(EXPENSES)
                        .param("from", "2026-10-01").param("to", "2026-12-31")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_ADMIN))))
                .andExpect(status().isOk());

        verify(financeOverviewService).expenses(any(), any(), isNull());
    }

    @Test
    void expensesRejectsAnInvertedRange() throws Exception {
        mockMvc.perform(get(EXPENSES)
                        .param("from", "2026-12-31").param("to", "2026-10-01")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void expensesRejectsARangeOverAYear() throws Exception {
        mockMvc.perform(get(EXPENSES)
                        .param("from", "2024-01-01").param("to", "2026-12-31")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void expensesRequiresTheDateParameters() throws Exception {
        mockMvc.perform(get(EXPENSES)
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void expensesRejectsAGeneralUser() throws Exception {
        mockMvc.perform(get(EXPENSES)
                        .param("from", "2026-10-01").param("to", "2026-12-31")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL))))
                .andExpect(status().isForbidden());
    }

    @Test
    void expensesRejectsAnAnonymousCaller() throws Exception {
        mockMvc.perform(get(EXPENSES).param("from", "2026-10-01").param("to", "2026-12-31"))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ departments

    @Test
    void departmentsReturnsTheFilterOptionsForFinance() throws Exception {
        when(financeOverviewService.departments(any(), any(), anyBoolean())).thenReturn(departmentsResponse());

        mockMvc.perform(get(DEPARTMENTS)
                        .param("from", "2026-10-01").param("to", "2026-12-31")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalClaimCount").value(171))
                .andExpect(jsonPath("$.data.departments[0].departmentUuid").value(DEPARTMENT_ID.toString()))
                .andExpect(jsonPath("$.data.departments[0].departmentName").value("Engineering"))
                .andExpect(jsonPath("$.data.departments[1].departmentUuid").doesNotExist())
                .andExpect(jsonPath("$.data.departments[1].departmentName").value("Unassigned"));

        verify(financeOverviewService).departments(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31), false);
    }

    @Test
    void departmentsHonoursIncludeEmpty() throws Exception {
        when(financeOverviewService.departments(any(), any(), anyBoolean())).thenReturn(departmentsResponse());

        mockMvc.perform(get(DEPARTMENTS)
                        .param("from", "2026-10-01").param("to", "2026-12-31").param("includeEmpty", "true")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isOk());

        verify(financeOverviewService).departments(any(), any(), eq(true));
    }

    @Test
    void departmentsRejectsAManager() throws Exception {
        mockMvc.perform(get(DEPARTMENTS)
                        .param("from", "2026-10-01").param("to", "2026-12-31")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_MANAGER))))
                .andExpect(status().isForbidden());
    }

    @Test
    void departmentsRejectsAnAnonymousCaller() throws Exception {
        mockMvc.perform(get(DEPARTMENTS).param("from", "2026-10-01").param("to", "2026-12-31"))
                .andExpect(status().isUnauthorized());
    }
}
