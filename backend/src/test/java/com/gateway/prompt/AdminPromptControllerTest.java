package com.gateway.prompt;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gateway.auth.AdminAuthorizer;
import com.gateway.auth.AdminProperties;
import com.gateway.auth.ApiKeyService;
import com.gateway.provider.ChatMessage;
import com.gateway.usage.PromptStatsRepository;
import java.time.Instant;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(AdminPromptController.class)
@Import(AdminAuthorizer.class)
@EnableConfigurationProperties(AdminProperties.class)
@TestPropertySource(properties = "gateway.admin.key=admin-secret")
class AdminPromptControllerTest {

    private static final String ADMIN = "Bearer admin-secret";
    private static final String NEW_PROMPT = """
            {"name":"support-bot","created_by":"sam","messages":[{"role":"system","content":"Be brief."}]}""";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PromptService promptService;

    @MockitoBean
    private PromptStatsRepository stats;

    /** Needed by the API-key filter that every web slice loads; admin endpoints do not use it. */
    @MockitoBean
    private ApiKeyService apiKeyService;

    private static MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder request, String body) {
        return request.header("Authorization", ADMIN).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void createsAPrompt() throws Exception {
        var messages = List.of(new ChatMessage("system", "Be brief."));
        when(promptService.create("support-bot", messages, "sam"))
                .thenReturn(new PromptVersion(1, messages, List.of(), "sam", Instant.EPOCH));

        mockMvc.perform(asAdmin(post("/admin/v1/prompts"), NEW_PROMPT))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.created_by").value("sam"));
    }

    @Test
    void rejectsAnInvalidNameRoleOrAlias() throws Exception {
        mockMvc.perform(asAdmin(post("/admin/v1/prompts"), NEW_PROMPT.replace("support-bot", "Support@Bot")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(asAdmin(post("/admin/v1/prompts"), NEW_PROMPT.replace("\"system\"", "\"robot\"")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(asAdmin(put("/admin/v1/prompts/support-bot/aliases/2"), "{\"version\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.type").value("invalid_request_error"));
        verifyNoInteractions(promptService);
    }

    @Test
    void promotesAnAlias() throws Exception {
        when(promptService.promote("support-bot", "prod", 2))
                .thenReturn(new PromptAlias("prod", 2, 1, Instant.EPOCH));

        mockMvc.perform(asAdmin(put("/admin/v1/prompts/support-bot/aliases/prod"), "{\"version\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previous_version").value(1));
    }

    @Test
    void boundsThePageSize() throws Exception {
        mockMvc.perform(get("/admin/v1/prompts").param("limit", "101").header("Authorization", ADMIN))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(promptService);
    }

    @Test
    void rejectsAStatsRangeThatEndsBeforeItStarts() throws Exception {
        mockMvc.perform(get("/admin/v1/prompts/support-bot/stats").header("Authorization", ADMIN)
                        .param("from", "2026-12-02T00:00:00Z").param("to", "2026-12-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("invalid_date_range"));
        verifyNoInteractions(stats);
    }

    @Test
    void requiresTheAdminKey() throws Exception {
        mockMvc.perform(post("/admin/v1/prompts").header("Authorization", "Bearer wrong")
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_PROMPT))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(promptService);
    }
}
