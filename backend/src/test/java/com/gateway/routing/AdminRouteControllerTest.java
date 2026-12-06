package com.gateway.routing;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gateway.auth.AdminAuthorizer;
import com.gateway.auth.AdminProperties;
import com.gateway.auth.ApiKeyService;
import java.util.List;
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

@WebMvcTest(AdminRouteController.class)
@Import(AdminAuthorizer.class)
@EnableConfigurationProperties(AdminProperties.class)
@TestPropertySource(properties = "gateway.admin.key=admin-secret")
class AdminRouteControllerTest {

    private static final String ADMIN = "Bearer admin-secret";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RoutingService routingService;

    /** Needed by the API-key filter that every web slice loads; admin endpoints do not use it. */
    @MockitoBean
    private ApiKeyService apiKeyService;

    private ResultActions putOverride(String authorization, String body) throws Exception {
        return mockMvc.perform(put("/admin/v1/routes").header("Authorization", authorization)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void listsEveryRoute() throws Exception {
        when(routingService.routes(100, 0)).thenReturn(List.of(
                new RoutingService.Route("gemini-3.5-flash-lite", List.of("openai/gpt-oss-120b"), true)));

        mockMvc.perform(get("/admin/v1/routes").header("Authorization", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].model").value("gemini-3.5-flash-lite"))
                .andExpect(jsonPath("$[0].overridden").value(true));
    }

    @Test
    void showsAModelsFallbackChainAndWhereItComesFrom() throws Exception {
        when(routingService.route("openai/gpt-oss-120b")).thenReturn(
                new RoutingService.Route("openai/gpt-oss-120b", List.of("gemini-3.5-flash-lite"), false));

        mockMvc.perform(get("/admin/v1/routes").param("model", "openai/gpt-oss-120b").header("Authorization", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fallbacks[0]").value("gemini-3.5-flash-lite"))
                .andExpect(jsonPath("$.overridden").value(false));
    }

    @Test
    void overridesAChain() throws Exception {
        when(routingService.override("gemini-a", List.of("openai/gpt-oss-120b")))
                .thenReturn(new RoutingService.Route("gemini-a", List.of("openai/gpt-oss-120b"), true));

        putOverride(ADMIN, """
                {"model":"gemini-a","fallbacks":["openai/gpt-oss-120b"]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overridden").value(true));
    }

    @Test
    void rejectsAnOverrideWithoutAFallbackList() throws Exception {
        putOverride(ADMIN, """
                {"model":"gemini-a"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.type").value("invalid_request_error"));
        verifyNoInteractions(routingService);
    }

    @Test
    void answers404WhenDeletingAMissingOverride() throws Exception {
        when(routingService.removeOverride("gemini-a")).thenReturn(false);

        mockMvc.perform(delete("/admin/v1/routes").param("model", "gemini-a").header("Authorization", ADMIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("route_not_found"));
    }

    @Test
    void deletesAnOverride() throws Exception {
        when(routingService.removeOverride("gemini-a")).thenReturn(true);

        mockMvc.perform(delete("/admin/v1/routes").param("model", "gemini-a").header("Authorization", ADMIN))
                .andExpect(status().isNoContent());
    }

    @Test
    void requiresTheAdminKey() throws Exception {
        putOverride("Bearer wrong", """
                {"model":"gemini-a","fallbacks":[]}""")
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(routingService);
    }
}
