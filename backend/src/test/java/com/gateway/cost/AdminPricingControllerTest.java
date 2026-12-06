package com.gateway.cost;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gateway.auth.AdminAuthorizer;
import com.gateway.auth.AdminProperties;
import com.gateway.auth.ApiKeyService;
import com.gateway.provider.compat.ProviderProperties;
import com.gateway.provider.compat.ProvidersProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(AdminPricingController.class)
@Import({AdminAuthorizer.class, AdminPricingControllerTest.Providers.class})
@EnableConfigurationProperties(AdminProperties.class)
@TestPropertySource(properties = "gateway.admin.key=admin-secret")
class AdminPricingControllerTest {

    private static final String ADMIN = "Bearer admin-secret";

    @TestConfiguration
    static class Providers {
        @Bean
        ProvidersProperties providersProperties() {
            return new ProvidersProperties(Map.of("gemini", new ProviderProperties(
                    "http://gemini", "k", Duration.ofSeconds(1), Duration.ofSeconds(1), List.of("gemini-"))));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ModelPricingRepository pricing;

    /** Needed by the API-key filter that every web slice loads; admin endpoints do not use it. */
    @MockitoBean
    private ApiKeyService apiKeyService;

    private ResultActions putPrice(String authorization, String body) throws Exception {
        return mockMvc.perform(put("/admin/v1/pricing").header("Authorization", authorization)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void listsPrices() throws Exception {
        when(pricing.list(200, 0)).thenReturn(List.of(new PricingEntry(
                "gemini", "gemini-3.5-flash-lite", 300_000, 2_500_000, Instant.parse("2026-01-01T00:00:00Z"), true)));

        mockMvc.perform(get("/admin/v1/pricing").header("Authorization", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].input_micros_per_million").value(300_000))
                .andExpect(jsonPath("$[0].free_tier").value(true));
    }

    @Test
    void savesAPriceEffectiveFromTheGivenInstant() throws Exception {
        putPrice(ADMIN, """
                {"provider":"gemini","model":"gemini-x","input_micros_per_million":100,
                 "output_micros_per_million":200,"effective_from":"2027-01-01T00:00:00Z"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effective_from").value("2027-01-01T00:00:00Z"));

        verify(pricing).save("gemini", "gemini-x", 100, 200, Instant.parse("2027-01-01T00:00:00Z"));
    }

    @Test
    void rejectsAProviderThatIsNotConfigured() throws Exception {
        putPrice(ADMIN, """
                {"provider":"nope","model":"m","input_micros_per_million":1,"output_micros_per_million":1}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("unknown_provider"));
        verifyNoInteractions(pricing);
    }

    @Test
    void rejectsNegativeOrAbsurdPrices() throws Exception {
        putPrice(ADMIN, """
                {"provider":"gemini","model":"m","input_micros_per_million":-1,"output_micros_per_million":1}""")
                .andExpect(status().isBadRequest());
        putPrice(ADMIN, """
                {"provider":"gemini","model":"m","input_micros_per_million":1,
                 "output_micros_per_million":9000000000}""")
                .andExpect(status().isBadRequest());
    }

    @Test
    void requiresTheAdminKey() throws Exception {
        putPrice("Bearer wrong", """
                {"provider":"gemini","model":"m","input_micros_per_million":1,"output_micros_per_million":1}""")
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(pricing);
    }
}
