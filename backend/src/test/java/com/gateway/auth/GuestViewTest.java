package com.gateway.auth;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.RequestBuilder;

@WebMvcTest({AdminApiKeyController.class, AdminSessionController.class})
@Import(AdminAuthorizer.class)
@EnableConfigurationProperties(AdminProperties.class)
@TestPropertySource(properties = {"gateway.admin.key=admin-secret", "gateway.admin.guest-view=true"})
class GuestViewTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ApiKeyService apiKeyService;

    @Test
    void tellsTheDashboardWhoIsLooking() throws Exception {
        mockMvc.perform(get("/admin/v1/session")).andExpect(jsonPath("$.role").value("guest"));
        mockMvc.perform(get("/admin/v1/session").header("Authorization", "Bearer admin-secret"))
                .andExpect(jsonPath("$.role").value("admin"));
        mockMvc.perform(get("/admin/v1/session").header("Authorization", "Bearer wrong"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void letsAGuestListKeys() throws Exception {
        mockMvc.perform(get("/admin/v1/api-keys")).andExpect(status().isOk());
    }

    @Test
    void refusesEveryKeyChangeFromAGuest() throws Exception {
        var id = UUID.randomUUID();
        var writes = new RequestBuilder[] {
            post("/admin/v1/api-keys").contentType(MediaType.APPLICATION_JSON).content("{\"owner\":\"x\"}"),
            post("/admin/v1/api-keys/{id}/revoke", id),
            put("/admin/v1/api-keys/{id}/limits", id).contentType(MediaType.APPLICATION_JSON).content("{}"),
            put("/admin/v1/api-keys/{id}/settings", id).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"store_payloads\":true}"),
        };

        for (var write : writes) {
            mockMvc.perform(write).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(apiKeyService);
    }
}
