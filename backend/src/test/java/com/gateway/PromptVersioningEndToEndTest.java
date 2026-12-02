package com.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The whole application with a fake provider: moving the prod alias changes what is sent upstream. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"gateway.admin.key=admin-secret", "gateway.providers.gemini.api-key=fake"})
@Testcontainers(disabledWithoutDocker = true)
class PromptVersioningEndToEndTest {

    private static final int REDIS_PORT = 6379;
    private static final String COMPLETIONS = "/chat/completions";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(REDIS_PORT);

    @RegisterExtension
    static final WireMockExtension PROVIDER = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort()).build();

    @DynamicPropertySource
    static void connect(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(REDIS_PORT));
        registry.add("gateway.providers.gemini.base-url", PROVIDER::baseUrl);
    }

    @Autowired
    private TestRestTemplate http;

    private ResponseEntity<JsonNode> send(HttpMethod method, String path, String token, String body) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> admin(HttpMethod method, String path, String body) {
        var response = send(method, "/admin/v1" + path, "admin-secret", body);
        assertThat(response.getStatusCode().is2xxSuccessful()).as("%s %s: %s", method, path, response).isTrue();
        return response;
    }

    private ResponseEntity<JsonNode> ask(String key) {
        return send(HttpMethod.POST, "/v1/chat/completions", key, """
                {"model":"gemini-3.5-flash-lite","prompt":"support-bot@prod","variables":{"product":"billing"},
                 "messages":[{"role":"user","content":"Help"}]}""");
    }

    @Test
    void changingTheProdAliasChangesBehaviourAndStatsAreQueryablePerVersion() {
        PROVIDER.stubFor(post(urlEqualTo(COMPLETIONS)).willReturn(okJson("""
                {"id":"c1","object":"chat.completion","created":1,"model":"gemini-3.5-flash-lite",
                 "choices":[{"index":0,"message":{"role":"assistant","content":"Sure"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":1000,"completion_tokens":500,"total_tokens":1500}}""")));
        String key = admin(HttpMethod.POST, "/api-keys", "{\"owner\":\"e2e\"}").getBody().get("key").asText();
        admin(HttpMethod.POST, "/prompts", """
                {"name":"support-bot","created_by":"sam",
                 "messages":[{"role":"system","content":"Version one for {{product}}"}]}""");
        admin(HttpMethod.POST, "/prompts/support-bot/versions", """
                {"created_by":"sam","messages":[{"role":"system","content":"Version two for {{product}}"}]}""");

        admin(HttpMethod.PUT, "/prompts/support-bot/aliases/prod", "{\"version\":1}");
        var first = ask(key);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getHeaders().getFirst("x-gateway-prompt")).isEqualTo("support-bot@1");

        admin(HttpMethod.PUT, "/prompts/support-bot/aliases/prod", "{\"version\":2}");
        var second = ask(key);
        assertThat(second.getHeaders().getFirst("x-gateway-prompt")).isEqualTo("support-bot@2");
        // The same client request now renders differently, so it is not answered from version 1's cache entry.
        assertThat(second.getHeaders().getFirst("x-gateway-cache")).isEqualTo("MISS");

        admin(HttpMethod.POST, "/prompts/support-bot/aliases/prod/rollback", null);
        var rolledBack = ask(key);
        assertThat(rolledBack.getHeaders().getFirst("x-gateway-prompt")).isEqualTo("support-bot@1");
        assertThat(rolledBack.getHeaders().getFirst("x-gateway-cache")).isEqualTo("HIT");

        for (String version : new String[] {"one", "two"}) {
            PROVIDER.verify(1, postRequestedFor(urlEqualTo(COMPLETIONS)).withRequestBody(
                    matchingJsonPath("$.messages[0][?(@.content == 'Version " + version + " for billing')]")));
        }
        PROVIDER.getAllServeEvents().forEach(event -> assertThat(event.getRequest().getBodyAsString())
                .doesNotContain("\"prompt\"", "\"variables\""));

        // Request logs are written asynchronously.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            var versions = admin(HttpMethod.GET, "/prompts/support-bot/stats", null).getBody().get("versions");
            assertThat(versions).hasSize(2);
            assertThat(versions.get(0).get("requests").asInt()).isEqualTo(2);
            assertThat(versions.get(0).get("cache_hits").asInt()).isEqualTo(1);
            assertThat(versions.get(0).get("error_rate").asDouble()).isZero();
            assertThat(versions.get(0).get("avg_cost_micros").asDouble()).isEqualTo(1_550);
            assertThat(versions.get(1).get("requests").asInt()).isEqualTo(1);
        });

        var missing = send(HttpMethod.POST, "/v1/chat/completions", key, """
                {"model":"gemini-3.5-flash-lite","prompt":"support-bot@prod"}""");
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missing.getBody().path("error").path("code").asText()).isEqualTo("missing_prompt_variables");
    }
}
