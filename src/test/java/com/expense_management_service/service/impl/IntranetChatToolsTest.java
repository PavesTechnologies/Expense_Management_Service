package com.expense_management_service.service.impl;

import com.expense_management_service.integration.intranet.IntranetClient;
import com.expense_management_service.security.CurrentUserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IntranetChatToolsTest {

    @Mock private IntranetClient client;
    @Mock private CurrentUserService currentUserService;

    private final ObjectMapper mapper = new ObjectMapper();
    private IntranetChatTools tools;
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @BeforeEach
    void setUp() {
        tools = new IntranetChatTools(client, currentUserService);
        ReflectionTestUtils.setField(tools, "businessTimeZone", "Asia/Kolkata");
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    @Test
    void handlesOnlyItsOwnTools() {
        assertThat(tools.handles(IntranetChatTools.LEAVE_BALANCE)).isTrue();
        assertThat(tools.handles(ChatbotTools.MY_EXPENSE_REPORTS)).isFalse();
    }

    @Test
    void leaveBalance_usesTheCallersOwnUserId_andUnwrapsData() throws Exception {
        when(currentUserService.getUmsUserId()).thenReturn(42L);
        when(client.leaveBalance(eq(42L), anyInt()))
                .thenReturn(json("{\"data\":[{\"leaveName\":\"Earned Leave\",\"remainingBalance\":14.75}]}"));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.LEAVE_BALANCE);

        verify(client).leaveBalance(42L, today.getYear());
        assertThat(out.get("leaveTypes").toString()).contains("Earned Leave").contains("14.75");
    }

    @Test
    void holidays_keepsOnlyUpcomingOnes_soonestFirst() throws Exception {
        String past = today.minusDays(3).toString();
        String later = today.plusDays(20).toString();
        String soon = today.plusDays(2).toString();
        when(client.holidays(anyInt())).thenReturn(json("[{\"holidayName\":\"Old\",\"holidayDate\":\"" + past + "\"},"
                + "{\"holidayName\":\"Later\",\"holidayDate\":\"" + later + "\"},"
                + "{\"holidayName\":\"Soon\",\"holidayDate\":\"" + soon + "\"}]"));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.HOLIDAYS);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> upcoming = (List<Map<String, Object>>) out.get("upcoming");

        assertThat(upcoming).extracting(h -> h.get("name")).containsExactly("Soon", "Later");
    }

    @Test
    void celebrations_areSortedByNextOccurrence() throws Exception {
        java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yy");
        when(client.celebrations()).thenReturn(json("{\"birthdays\":["
                + "{\"name\":\"Far\",\"date\":\"" + today.plusDays(40).format(f) + "\"},"
                + "{\"name\":\"Today\",\"date\":\"" + today.format(f) + "\"}],"
                + "\"workAnniversaries\":[{\"name\":\"Suresh\",\"date\":\"" + today.plusDays(5).format(f) + "\",\"anniversaryYear\":3}],"
                + "\"newJoinees\":[]}"));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.CELEBRATIONS);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> birthdays = (List<Map<String, Object>>) out.get("birthdays");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> anniversaries = (List<Map<String, Object>>) out.get("workAnniversaries");

        assertThat(birthdays).extracting(b -> b.get("name")).containsExactly("Today", "Far");
        assertThat(birthdays.get(0).get("inDays")).isEqualTo(0L);
        assertThat(anniversaries.get(0).get("years")).isEqualTo(3);
    }

    @Test
    void workSummary_usesTheCallersOwnUserId() throws Exception {
        when(currentUserService.getUmsUserId()).thenReturn(7L);
        when(client.workSummary(7L)).thenReturn(json("{\"activeProjectCount\":2}"));

        assertThat(tools.execute(IntranetChatTools.WORK_SUMMARY).toString()).contains("activeProjectCount").contains("2");
    }

    @Test
    void offersTheTenModuleTools() {
        assertThat(tools.definitions()).hasSize(10);
        for (String name : List.of(IntranetChatTools.BENCH_SUMMARY, IntranetChatTools.RECRUITMENT_SUMMARY,
                IntranetChatTools.PAYABLES_SUMMARY, IntranetChatTools.RECEIVABLES_SUMMARY)) {
            assertThat(tools.handles(name)).as(name).isTrue();
        }
    }

    // ---- self-only rule: the assistant never looks up or returns other employees' details ----

    @Test
    void doesNotOfferColleagueLookupOrOtherUsersRoles() {
        assertThat(tools.handles("find_colleague")).isFalse();
        assertThat(tools.handles("get_users_and_roles")).isFalse();
        assertThat(tools.definitions().toString()).doesNotContain("find_colleague").doesNotContain("get_users_and_roles");
    }

    @Test
    @SuppressWarnings("unchecked")
    void noToolAcceptsAUserOrEmployeeId() {
        for (Map<String, Object> def : tools.definitions()) {
            Map<String, Object> fn = (Map<String, Object>) def.get("function");
            Map<String, Object> params = (Map<String, Object>) fn.get("parameters");
            Map<String, Object> props = (Map<String, Object>) params.get("properties");
            for (String key : props.keySet()) {
                assertThat(key.toLowerCase()).as(fn.get("name") + "." + key)
                        .doesNotContain("user").doesNotContain("employee").doesNotContain("email")
                        .isNotEqualTo("id").isNotEqualTo("name");
            }
        }
    }

    @Test
    void removedToolNames_areRefused_withoutCallingAnyModule() {
        String out = String.valueOf(tools.execute("find_colleague", Map.of("name", "ravi")));
        assertThat(out).contains("error").contains("Unknown tool");
        org.mockito.Mockito.verifyNoInteractions(client);
    }

    @Test
    void aModuleThatIsNotConnected_saysSo_withoutFailing() {
        when(client.payablesSummary()).thenThrow(new IntranetClient.ModuleNotConnectedException("Accounts Payable"));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.PAYABLES_SUMMARY);

        assertThat((String) out.get("error")).contains("Accounts Payable is not connected");
    }

    @Test
    void aModuleThatRefusesTheUser_saysTheyHaveNoAccess() {
        when(client.benchKpis()).thenThrow(org.springframework.web.client.HttpClientErrorException.create(
                org.springframework.http.HttpStatus.FORBIDDEN, "Forbidden", null, null, null));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.BENCH_SUMMARY);

        assertThat((String) out.get("error")).contains("does not have access");
    }

    @Test
    void whenOnePartFails_theOtherPartStillAnswers() throws Exception {
        when(client.recruitmentStats()).thenReturn(json("{\"data\":{\"openCampaigns\":4}}"));
        when(client.hiringFunnel(30)).thenThrow(new RuntimeException("AIRS timeout"));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.RECRUITMENT_SUMMARY);

        assertThat(out.get("stats").toString()).contains("openCampaigns").contains("4");
        assertThat(out.get("hiringFunnelLast30Days").toString()).contains("could not be loaded");
    }

    @Test
    void receivables_looksUpInvoicesOnlyWhenSearched_andTrimsLongLists() throws Exception {
        StringBuilder items = new StringBuilder("[");
        for (int i = 0; i < 25; i++) items.append(i == 0 ? "" : ",").append("{\"invoice\":\"INV-").append(i).append("\"}");
        items.append("]");
        when(client.receivablesSummary("MTD")).thenReturn(json("{\"data\":{\"kpis\":{\"outstanding\":1200},\"worklist\":" + items
                + ",\"trend\":[1,2,3]}}"));

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.RECEIVABLES_SUMMARY);
        JsonNode summary = (JsonNode) mapper.valueToTree(out.get("summaryThisMonth"));

        assertThat(summary.path("kpis").path("outstanding").asInt()).isEqualTo(1200);
        assertThat(summary.path("worklist").size()).isEqualTo(10);
        assertThat(summary.has("trend")).isFalse();
        assertThat(out).doesNotContainKey("invoices");
        verify(client, org.mockito.Mockito.never()).receivablesInvoices(org.mockito.ArgumentMatchers.any(), anyInt());
    }

    @Test
    void anEmptyServiceResponse_doesNotFailTheTool() {
        when(client.todayOnLeave()).thenReturn(null);

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tools.execute(IntranetChatTools.ON_LEAVE_TODAY);

        assertThat(out.get("count")).isEqualTo(0);
    }
}
