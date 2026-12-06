package com.gateway.auth;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(AdminApiKeyController.class)
@Import(AdminAuthorizer.class)
@EnableConfigurationProperties(AdminProperties.class)
@TestPropertySource(properties = "gateway.admin.key=admin-secret")
class AdminApiKeyControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ApiKeyService apiKeyService;

    private ResultActions createKey(String authorization, String body) throws Exception {
        var request = post("/admin/v1/api-keys").contentType(MediaType.APPLICATION_JSON).content(body);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return mockMvc.perform(request);
    }

    private static IssuedApiKey issued(Integer cacheTtlSeconds, ApiKeyLimits limits) {
        return new IssuedApiKey(UUID.randomUUID(), "billing", "gw-abcde", "gw-abcdefghijk", cacheTtlSeconds,
                true, limits, Instant.now());
    }

    private ResultActions putLimits(UUID id, String body) throws Exception {
        return mockMvc.perform(put("/admin/v1/api-keys/{id}/limits", id)
                .header("Authorization", "Bearer admin-secret")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void createsKeyAndReturnsRawKeyOnce() throws Exception {
        when(apiKeyService.create("billing", null, true, ApiKeyLimits.NONE))
                .thenReturn(issued(null, ApiKeyLimits.NONE));

        createKey("Bearer admin-secret", "{\"owner\":\"billing\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.key").value("gw-abcdefghijk"))
                .andExpect(jsonPath("$.key_prefix").value("gw-abcde"));
    }

    @Test
    void rejectsWrongAdminKey() throws Exception {
        createKey("Bearer wrong", "{\"owner\":\"billing\"}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("invalid_admin_key"));
    }

    @Test
    void rejectsMissingAdminKey() throws Exception {
        createKey(null, "{\"owner\":\"billing\"}").andExpect(status().isUnauthorized());
    }

    @Test
    void createsAKeyWithItsOwnCacheTtl() throws Exception {
        when(apiKeyService.create("billing", 0, true, ApiKeyLimits.NONE)).thenReturn(issued(0, ApiKeyLimits.NONE));

        createKey("Bearer admin-secret", "{\"owner\":\"billing\",\"cache_ttl_seconds\":0}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cache_ttl_seconds").value(0));
    }

    @Test
    void rejectsACacheTtlOutsideTheAllowedRange() throws Exception {
        createKey("Bearer admin-secret", "{\"owner\":\"billing\",\"cache_ttl_seconds\":-1}")
                .andExpect(status().isBadRequest());
        createKey("Bearer admin-secret", "{\"owner\":\"billing\",\"cache_ttl_seconds\":604801}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void createsAKeyWithLimits() throws Exception {
        var limits = new ApiKeyLimits(10, null, null, 5_000_000L, null, null, 25);
        when(apiKeyService.create("billing", null, true, limits)).thenReturn(issued(null, limits));

        createKey("Bearer admin-secret", """
                {"owner":"billing","limits":{"requests_per_minute":10,"monthly_budget_micros":5000000,
                 "provider_share_percent":25}}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.limits.requests_per_minute").value(10))
                .andExpect(jsonPath("$.limits.monthly_budget_micros").value(5_000_000));
    }

    @Test
    void replacesTheLimitsOfAKey() throws Exception {
        var id = UUID.randomUUID();
        var limits = new ApiKeyLimits(null, 8_000, null, null, 100_000L, null, null);
        when(apiKeyService.updateLimits(id, limits)).thenReturn(true);

        putLimits(id, "{\"tokens_per_minute\":8000,\"daily_token_budget\":100000}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokens_per_minute").value(8_000));

        verify(apiKeyService).updateLimits(id, limits);
    }

    @Test
    void returnsTheLimitsOfAKey() throws Exception {
        var id = UUID.randomUUID();
        when(apiKeyService.findLimits(id))
                .thenReturn(Optional.of(new ApiKeyLimits(3, null, null, null, null, null, null)));

        mockMvc.perform(get("/admin/v1/api-keys/{id}/limits", id).header("Authorization", "Bearer admin-secret"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requests_per_minute").value(3));
    }

    @Test
    void answers404ForTheLimitsOfAnUnknownKey() throws Exception {
        putLimits(UUID.randomUUID(), "{}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("api_key_not_found"));
        mockMvc.perform(get("/admin/v1/api-keys/{id}/limits", UUID.randomUUID())
                        .header("Authorization", "Bearer admin-secret"))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsLimitsOutsideTheAllowedRange() throws Exception {
        putLimits(UUID.randomUUID(), "{\"requests_per_minute\":0}").andExpect(status().isBadRequest());
        putLimits(UUID.randomUUID(), "{\"provider_share_percent\":101}").andExpect(status().isBadRequest());
        createKey("Bearer admin-secret", "{\"owner\":\"a\",\"limits\":{\"daily_budget_micros\":-1}}")
                .andExpect(status().isBadRequest());

        verifyNoInteractions(apiKeyService);
    }

    @Test
    void rejectsAMisspeltLimitInsteadOfRemovingAllLimits() throws Exception {
        putLimits(UUID.randomUUID(), "{\"request_per_minute\":10}").andExpect(status().isBadRequest());

        verifyNoInteractions(apiKeyService);
    }

    @Test
    void requiresTheAdminKeyToChangeLimits() throws Exception {
        mockMvc.perform(put("/admin/v1/api-keys/{id}/limits", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(apiKeyService);
    }

    @Test
    void rejectsBlankOwner() throws Exception {
        createKey("Bearer admin-secret", "{\"owner\":\" \"}").andExpect(status().isBadRequest());
    }

    @Test
    void listsKeys() throws Exception {
        var info = new ApiKeyInfo(UUID.randomUUID(), "billing", "gw-abcde", "active", null, true,
                ApiKeyLimits.NONE, Instant.now());
        when(apiKeyService.list(100, 0)).thenReturn(java.util.List.of(info));

        mockMvc.perform(get("/admin/v1/api-keys").header("Authorization", "Bearer admin-secret"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key_prefix").value("gw-abcde"))
                .andExpect(jsonPath("$[0].store_payloads").value(true))
                .andExpect(jsonPath("$[0].key").doesNotExist());
    }

    @Test
    void revokesAKeyAndReportsAnUnknownOne() throws Exception {
        var id = UUID.randomUUID();
        var unknown = UUID.randomUUID();
        when(apiKeyService.revoke(id)).thenReturn(true);

        mockMvc.perform(post("/admin/v1/api-keys/{id}/revoke", id).header("Authorization", "Bearer admin-secret"))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/admin/v1/api-keys/{id}/revoke", unknown)
                        .header("Authorization", "Bearer admin-secret"))
                .andExpect(status().isNotFound());
    }

    @Test
    void updatesAKeysSettings() throws Exception {
        var id = UUID.randomUUID();
        when(apiKeyService.updateSettings(id, 0, false)).thenReturn(true);

        mockMvc.perform(put("/admin/v1/api-keys/{id}/settings", id)
                        .header("Authorization", "Bearer admin-secret").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cache_ttl_seconds\":0,\"store_payloads\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.store_payloads").value(false));
    }

    @Test
    void rejectsSettingsWithoutThePayloadFlag() throws Exception {
        mockMvc.perform(put("/admin/v1/api-keys/{id}/settings", UUID.randomUUID())
                        .header("Authorization", "Bearer admin-secret").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cache_ttl_seconds\":5}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void keyAdminEndpointsRequireTheAdminKey() throws Exception {
        mockMvc.perform(get("/admin/v1/api-keys")).andExpect(status().isUnauthorized());
        verifyNoInteractions(apiKeyService);
    }
}
