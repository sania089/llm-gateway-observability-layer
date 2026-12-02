package com.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The whole application with a fake provider: a request is traceable and shows up in the scraped metrics. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"gateway.admin.key=admin-secret", "gateway.providers.gemini.api-key=fake"})
@AutoConfigureObservability(tracing = false)
@Testcontainers(disabledWithoutDocker = true)
class ObservabilityEndToEndTest {

    private static final int REDIS_PORT = 6379;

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

    private static HttpEntity<String> json(String token, String body) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }

    @Test
    void aRequestCarriesAnIdAndAppearsInTheScrapedMetrics() {
        PROVIDER.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson("""
                {"id":"c1","object":"chat.completion","created":1,"model":"gemini-3.5-flash-lite",
                 "choices":[{"index":0,"message":{"role":"assistant","content":"Sure"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""")));
        var created = http.postForEntity("/admin/v1/api-keys", json("admin-secret", "{\"owner\":\"e2e\"}"),
                JsonNode.class);

        var answer = http.postForEntity("/v1/chat/completions", json(created.getBody().get("key").asText(), """
                {"model":"gemini-3.5-flash-lite","messages":[{"role":"user","content":"Help"}]}"""), JsonNode.class);
        var rejected = http.postForEntity("/v1/chat/completions", json("gw-wrong", "{}"), JsonNode.class);

        assertThat(answer.getHeaders().getFirst("x-request-id")).isNotBlank();
        assertThat(rejected.getHeaders().getFirst("x-request-id")).isNotBlank();
        assertThat(http.getForObject("/actuator/prometheus", String.class))
                .contains("gateway_requests_total", "gateway_request_latency_seconds_bucket", "gateway_tokens_total",
                        "resilience4j_circuitbreaker_state", "model=\"gemini-3.5-flash-lite\"");
    }
}
