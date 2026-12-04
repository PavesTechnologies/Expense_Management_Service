package com.expense_management_service.controller;

import com.expense_management_service.config.SecurityConfig;
import com.expense_management_service.dto.request.CorporateCardRequest;
import com.expense_management_service.dto.response.CorporateCardResponse;
import com.expense_management_service.enums.CardNetwork;
import com.expense_management_service.enums.CorporateCardType;
import com.expense_management_service.security.JwtAuthConverter;
import com.expense_management_service.service.CorporateCardService;
import com.expense_management_service.service.CorporateCardTripRequestService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static com.expense_management_service.security.RoleConstants.ROLE_ADMIN;
import static com.expense_management_service.security.RoleConstants.ROLE_FINANCE;
import static com.expense_management_service.security.RoleConstants.ROLE_FINANCE_EXECUTIVE;
import static com.expense_management_service.security.RoleConstants.ROLE_GENERAL;
import static com.expense_management_service.security.RoleConstants.ROLE_MANAGER;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** REST contract and RBAC for corporate cards: Admin and Finance manage, Finance Executive views, employees cannot. */
@WebMvcTest({CorporateCardController.class, EmployeeCorporateCardController.class})
@Import({SecurityConfig.class, JwtAuthConverter.class})
@TestPropertySource(properties = "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://test-issuer.invalid")
class CorporateCardControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @MockitoBean
    private CorporateCardService corporateCardService;

    @MockitoBean
    private CorporateCardTripRequestService tripRequestService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private static CorporateCardResponse sample() {
        return new CorporateCardResponse(UUID.randomUUID(), "Travel Pool 1", "4321", "•••• 4321", "VISA", "HDFC Bank",
                "SHARED_POOL", UUID.randomUUID(), "GL-2100", "Card liability", null, null, null, "ACTIVE", null, null,
                "HDFC Bank VISA •••• 4321 (Travel Pool 1)", null, "9000001", LocalDateTime.now(), LocalDateTime.now());
    }

    private String body() throws Exception {
        return objectMapper.writeValueAsString(new CorporateCardRequest("Travel Pool 1", "4321", CardNetwork.VISA,
                "HDFC Bank", CorporateCardType.SHARED_POOL, UUID.randomUUID(), null, null, null));
    }

    @Test
    void create_allowedForAdminAndFinance() throws Exception {
        when(corporateCardService.create(any())).thenReturn(sample());
        for (String role : List.of(ROLE_ADMIN, ROLE_FINANCE)) {
            mockMvc.perform(post("/xms/admin/corporate-cards").with(jwt().authorities(new SimpleGrantedAuthority(role)))
                            .contentType("application/json").content(body()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.lastFour").value("4321"));
        }
    }

    @Test
    void create_forbiddenForEmployeeManagerAndFinanceExecutive() throws Exception {
        for (String role : List.of(ROLE_GENERAL, ROLE_MANAGER, ROLE_FINANCE_EXECUTIVE)) {
            mockMvc.perform(post("/xms/admin/corporate-cards").with(jwt().authorities(new SimpleGrantedAuthority(role)))
                            .contentType("application/json").content(body()))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void create_rejectsMoreThanLastFourDigits() throws Exception {
        String json = body().replace("\"4321\"", "\"4111111111111111\"");
        mockMvc.perform(post("/xms/admin/corporate-cards").with(jwt().authorities(new SimpleGrantedAuthority(ROLE_ADMIN)))
                        .contentType("application/json").content(json))
                .andExpect(status().isBadRequest());
    }

    @Test
    void assign_forbiddenForEmployee() throws Exception {
        mockMvc.perform(post("/xms/admin/corporate-cards/" + UUID.randomUUID() + "/assign")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL)))
                        .contentType("application/json").content("{\"employeeId\":\"5100014\",\"assignedFrom\":\"2026-12-01\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void editAssignAndUnassign_allowedForFinanceExecutive() throws Exception {
        String base = "/xms/admin/corporate-cards/" + UUID.randomUUID();
        SimpleGrantedAuthority role = new SimpleGrantedAuthority(ROLE_FINANCE_EXECUTIVE);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base)
                        .with(jwt().authorities(role)).contentType("application/json").content(body()))
                .andExpect(status().isOk());
        mockMvc.perform(post(base + "/assign").with(jwt().authorities(role))
                        .contentType("application/json").content("{\"employeeId\":\"5100014\",\"assignedFrom\":\"2026-12-01\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post(base + "/unassign").with(jwt().authorities(role))
                        .contentType("application/json").content("{\"returnDate\":\"2026-12-02\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void linkTrip_forAssignersOnly() throws Exception {
        String path = "/xms/admin/corporate-cards/" + UUID.randomUUID() + "/trip";
        String body = "{\"tripCashAdvanceId\":\"" + UUID.randomUUID() + "\"}";
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL))).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE_EXECUTIVE))).contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Card linked to the trip"));
    }

    @Test
    void blockCloseAndDelete_stillForbiddenForFinanceExecutive() throws Exception {
        String base = "/xms/admin/corporate-cards/" + UUID.randomUUID();
        SimpleGrantedAuthority role = new SimpleGrantedAuthority(ROLE_FINANCE_EXECUTIVE);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(base + "/status")
                        .with(jwt().authorities(role)).contentType("application/json").content("{\"status\":\"BLOCKED\",\"reason\":\"lost\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(base).with(jwt().authorities(role)))
                .andExpect(status().isForbidden());
    }

    @Test
    void list_viewableByFinanceExecutive() throws Exception {
        when(corporateCardService.getAll()).thenReturn(List.of(sample()));
        mockMvc.perform(get("/xms/admin/corporate-cards").with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE_EXECUTIVE))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].maskedNumber").value("•••• 4321"));
    }

    @Test
    void myCards_openToEmployees() throws Exception {
        when(corporateCardService.myCards(any(), any())).thenReturn(List.of());
        mockMvc.perform(get("/xms/employee/corporate-cards").param("date", "2026-12-05")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL))))
                .andExpect(status().isOk());
    }

    @Test
    void teamCards_onlyForManagers() throws Exception {
        mockMvc.perform(get("/xms/manager/corporate-cards").with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL))))
                .andExpect(status().isForbidden());
        when(corporateCardService.teamCards()).thenReturn(List.of(sample()));
        mockMvc.perform(get("/xms/manager/corporate-cards").with(jwt().authorities(new SimpleGrantedAuthority(ROLE_MANAGER))))
                .andExpect(status().isOk());
    }

    @Test
    void cardRequest_openToEmployees() throws Exception {
        UUID tripId = UUID.randomUUID();
        mockMvc.perform(get("/xms/employee/corporate-cards/requests").param("tripType", "EXPENSE_REPORT")
                        .param("tripId", tripId.toString())
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/xms/employee/corporate-cards/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL)))
                        .contentType("application/json")
                        .content("{\"tripType\":\"CASH_ADVANCE\",\"tripId\":\"" + tripId + "\",\"note\":\"From the 5th\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void upcomingTripRequest_openToEmployees_detailOnlyForFinance() throws Exception {
        SimpleGrantedAuthority employee = new SimpleGrantedAuthority(ROLE_GENERAL);
        mockMvc.perform(post("/xms/employee/corporate-cards/requests/planned").with(jwt().authorities(employee))
                        .contentType("application/json")
                        .content("{\"startDate\":\"2026-12-10\",\"endDate\":\"2026-12-12\",\"purpose\":\"Client visit\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/xms/employee/corporate-cards/requests/planned").with(jwt().authorities(employee)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/xms/admin/corporate-cards/requests").with(jwt().authorities(employee)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/xms/admin/corporate-cards/requests").with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE))))
                .andExpect(status().isOk());

        String detail = "/xms/admin/corporate-cards/requests/" + UUID.randomUUID();
        mockMvc.perform(get(detail).with(jwt().authorities(employee))).andExpect(status().isForbidden());
        mockMvc.perform(get(detail).with(jwt().authorities(new SimpleGrantedAuthority(ROLE_FINANCE_EXECUTIVE))))
                .andExpect(status().isOk());
    }

    @Test
    void upcomingTripRequest_needsPurpose() throws Exception {
        mockMvc.perform(post("/xms/employee/corporate-cards/requests/planned")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL)))
                        .contentType("application/json")
                        .content("{\"startDate\":\"2026-12-10\",\"endDate\":\"2026-12-12\",\"purpose\":\" \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void cardRequest_rejectsUnknownTripType() throws Exception {
        mockMvc.perform(post("/xms/employee/corporate-cards/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority(ROLE_GENERAL)))
                        .contentType("application/json")
                        .content("{\"tripType\":\"HOTEL\",\"tripId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unauthenticated_isRejected() throws Exception {
        mockMvc.perform(get("/xms/admin/corporate-cards")).andExpect(status().isUnauthorized());
    }
}
