package com.gateway.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gateway.admin.DashboardRepository.Filter;
import com.gateway.admin.DashboardResponses.Summary;
import com.gateway.auth.AdminAuthorizer;
import com.gateway.auth.AdminProperties;
import com.gateway.auth.ApiKeyService;
import com.gateway.common.error.GatewayException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AdminDashboardController.class)
@Import(AdminAuthorizer.class)
@EnableConfigurationProperties(AdminProperties.class)
@TestPropertySource(properties = "gateway.admin.key=admin-secret")
class AdminDashboardControllerTest {

    private static final String ADMIN = "Bearer admin-secret";
    private static final String BASE = "/admin/v1/dashboard";
    private static final DashboardRange RANGE =
            new DashboardRange(Instant.parse("2026-12-05T00:00:00Z"), Instant.parse("2026-12-06T00:00:00Z"));

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DashboardService service;

    /** Needed by the API-key filter that every web slice loads; admin endpoints do not use it. */
    @MockitoBean
    private ApiKeyService apiKeyService;

    @Test
    void everyEndpointRequiresTheAdminKey() throws Exception {
        for (String path : List.of("/summary", "/timeseries", "/breakdown?dimension=model", "/requests", "/cache",
                "/providers")) {
            mockMvc.perform(get(BASE + path)).andExpect(status().isUnauthorized());
            mockMvc.perform(get(BASE + path).header("Authorization", "Bearer wrong"))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
    }

    @Test
    void servesTheSummaryAsSnakeCaseJson() throws Exception {
        var kpis = new Kpis(10, 1, 0.1, 4, 0.4, 2, 100, 200, 300, 5_000, 50, 700, 120.5, 90.0, 400.0, 800.0);
        when(service.range(any(), any())).thenReturn(RANGE);
        when(service.summary(eq(RANGE), any())).thenReturn(new Summary(RANGE.from(), RANGE.to(), kpis, kpis));

        mockMvc.perform(get(BASE + "/summary").header("Authorization", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current.requests").value(10))
                .andExpect(jsonPath("$.current.error_rate").value(0.1))
                .andExpect(jsonPath("$.current.p95_latency_ms").value(400.0))
                .andExpect(jsonPath("$.current.notional_cost_micros").value(5000))
                .andExpect(jsonPath("$.previous.cache_hit_rate").value(0.4))
                .andExpect(jsonPath("$.from").value("2026-12-05T00:00:00Z"));
    }

    @Test
    void passesTheFiltersThrough() throws Exception {
        var key = UUID.randomUUID();
        when(service.range(any(), any())).thenReturn(RANGE);
        when(service.summary(any(), any())).thenReturn(new Summary(RANGE.from(), RANGE.to(), null, null));

        mockMvc.perform(get(BASE + "/summary").header("Authorization", ADMIN)
                        .param("model", "m1").param("provider", "groq").param("api_key_id", key.toString()))
                .andExpect(status().isOk());

        verify(service).summary(RANGE, new Filter("m1", "groq", key));
    }

    @Test
    void turnsARejectedRangeIntoABadRequest() throws Exception {
        when(service.range(any(), any())).thenThrow(new GatewayException(HttpStatus.BAD_REQUEST,
                "invalid_request_error", "invalid_date_range", "'from' must be before 'to'"));

        mockMvc.perform(get(BASE + "/cache").header("Authorization", ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_date_range"));
    }

    @Test
    void rejectsMalformedParameters() throws Exception {
        mockMvc.perform(get(BASE + "/summary").header("Authorization", ADMIN).param("from", "yesterday"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE + "/summary").header("Authorization", ADMIN).param("api_key_id", "nope"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE + "/breakdown").header("Authorization", ADMIN))
                .andExpect(status().isBadRequest());
    }

    @Test
    void boundsThePageAndBreakdownSizes() throws Exception {
        mockMvc.perform(get(BASE + "/requests").header("Authorization", ADMIN).param("limit", "101"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE + "/requests").header("Authorization", ADMIN).param("limit", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE + "/requests").header("Authorization", ADMIN).param("offset", "-1"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE + "/breakdown").header("Authorization", ADMIN)
                        .param("dimension", "model").param("limit", "101"))
                .andExpect(status().isBadRequest());
    }
}
