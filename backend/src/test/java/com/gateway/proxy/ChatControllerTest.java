package com.gateway.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gateway.auth.ApiKeyLimits;
import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.auth.ApiKeyService;
import com.gateway.common.RequestIdFilter;
import com.gateway.cache.CacheDirectives;
import com.gateway.cache.CacheLookup;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(ChatController.class)
@Import(ChatStreamer.class)
@EnableConfigurationProperties(ProxyProperties.class)
@TestPropertySource(properties = "gateway.proxy.stream-timeout=5s")
class ChatControllerTest {

    private static final String STREAM_BODY = """
            {"model":"gpt-4o","stream":true,"messages":[{"role":"user","content":"Hello"}]}""";
    private static final ChatChunk TEXT_CHUNK = new ChatChunk("c1", ChatChunk.OBJECT_TYPE, 1L, "gpt-4o",
            List.of(new ChatChunk.Choice(0, new ChatChunk.Delta(null, "Hi"), null)), null);

    @Autowired
    private MockMvc mockMvc;

    private static final String VALID_KEY = "gw-valid";
    private static final ApiKeyPrincipal CALLER = new ApiKeyPrincipal(UUID.randomUUID(), "tester", null, ApiKeyLimits.NONE);

    @MockitoBean
    private ProxyService proxyService;

    @MockitoBean
    private ApiKeyService apiKeyService;

    @BeforeEach
    void authenticateValidKey() {
        when(apiKeyService.authenticate(VALID_KEY)).thenReturn(Optional.of(CALLER));
        prepareReturns(CacheLookup.disabled());
    }

    private void prepareReturns(CacheLookup lookup) {
        when(proxyService.prepare(any(ChatRequest.class), eq(CALLER), any(CacheDirectives.class), any()))
                .thenReturn(new ChatExchange(null, null, List.of(), lookup, (name, value) -> { }));
    }

    private ResultActions postChat(String body) throws Exception {
        return mockMvc.perform(post("/v1/chat/completions")
                .header("Authorization", "Bearer " + VALID_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions completeAsync(ResultActions started) throws Exception {
        MvcResult result = started.andExpect(request().asyncStarted()).andReturn();
        result.getAsyncResult();
        return mockMvc.perform(asyncDispatch(result));
    }

    @Test
    void returnsOpenAiShapedCompletion() throws Exception {
        var response = new ChatResponse("chatcmpl-1", "chat.completion", 1L, "gpt-4o",
                List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", "Hi"), "stop")),
                new ChatResponse.Usage(1, 1, 2));
        when(proxyService.chat(any(ChatExchange.class))).thenReturn(response);

        postChat("""
                {"model":"gpt-4o","max_tokens":10,"messages":[{"role":"user","content":"Hello"}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.choices[0].finish_reason").value("stop"))
                .andExpect(jsonPath("$.usage.total_tokens").value(2));
    }

    @Test
    void rejectsRequestWithoutMessagesUsingStandardErrorShape() throws Exception {
        postChat("""
                {"model":"gpt-4o"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.type").value("invalid_request_error"));
    }

    @Test
    void acceptsAPromptReferenceInPlaceOfMessages() throws Exception {
        postChat("""
                {"model":"gpt-4o","prompt":"support-bot@prod","variables":{"product":"billing"}}""")
                .andExpect(status().isOk());
    }

    @Test
    void streamsChunksAsSseAndEndsWithDoneMarker() throws Exception {
        doAnswer(invocation -> {
            invocation.<Consumer<ChatChunk>>getArgument(1).accept(TEXT_CHUNK);
            return java.util.Optional.empty();
        }).when(proxyService).stream(any(ChatExchange.class), any());

        completeAsync(postChat(STREAM_BODY))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"content\":\"Hi\"")))
                .andExpect(content().string(org.hamcrest.Matchers.endsWith("data:[DONE]\n\n")));
    }

    @Test
    void streamsUnderTheRequestsCorrelationId() throws Exception {
        var logged = new AtomicReference<String>();
        doAnswer(invocation -> {
            logged.set(MDC.get(RequestIdFilter.MDC_KEY));
            return java.util.Optional.empty();
        }).when(proxyService).stream(any(ChatExchange.class), any());

        completeAsync(mockMvc.perform(post("/v1/chat/completions")
                .header("Authorization", "Bearer " + VALID_KEY)
                .header(RequestIdFilter.HEADER, "trace-7")
                .contentType(MediaType.APPLICATION_JSON).content(STREAM_BODY)))
                .andExpect(header().string(RequestIdFilter.HEADER, "trace-7"));
        assertThat(logged).hasValue("trace-7");
    }

    @Test
    void answersWithRealHttpErrorWhenStreamFailsBeforeFirstChunk() throws Exception {
        doThrow(new GatewayException(HttpStatus.NOT_FOUND, "invalid_request_error", "model_not_found", "nope"))
                .when(proxyService).stream(any(ChatExchange.class), any());

        completeAsync(postChat(STREAM_BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("model_not_found"));
    }

    @Test
    void reportsACacheMissInTheResponseHeader() throws Exception {
        postChat("""
                {"model":"gpt-4o","messages":[{"role":"user","content":"Hello"}]}""")
                .andExpect(header().string("x-gateway-cache", "MISS"));
    }

    @Test
    void reportsACacheHitInTheHeaderOfAStreamToo() throws Exception {
        var cached = new ChatResponse("c1", "chat.completion", 1L, "gpt-4o", List.of(), null);
        prepareReturns(new CacheLookup(Optional.of(cached), Optional.empty()));

        completeAsync(postChat(STREAM_BODY)).andExpect(header().string("x-gateway-cache", "HIT"));
    }

    @Test
    void passesTheCacheControlHeaderOn() throws Exception {
        mockMvc.perform(post("/v1/chat/completions")
                .header("Authorization", "Bearer " + VALID_KEY)
                .header("Cache-Control", "no-cache")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"model":"gpt-4o","messages":[{"role":"user","content":"Hello"}]}"""));

        verify(proxyService).prepare(
                any(ChatRequest.class), eq(CALLER), eq(new CacheDirectives(false, true)), any());
    }

    @Test
    void keepsTheRateLimitHeadersOnA429AndAddsRetryAfter() throws Exception {
        doAnswer(invocation -> {
            invocation.<BiConsumer<String, String>>getArgument(3).accept("x-ratelimit-remaining-requests", "0");
            throw new GatewayException(HttpStatus.TOO_MANY_REQUESTS, "rate_limit_error", "rate_limit_exceeded",
                    "slow down", false, Duration.ofMillis(1_500));
        }).when(proxyService).prepare(any(ChatRequest.class), eq(CALLER), any(CacheDirectives.class), any());

        postChat(STREAM_BODY)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("x-ratelimit-remaining-requests", "0"))
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.error.code").value("rate_limit_exceeded"));
    }

    @Test
    void rejectsRequestWithoutApiKeyUsingStandardErrorShape() throws Exception {
        mockMvc.perform(post("/v1/chat/completions").contentType(MediaType.APPLICATION_JSON).content(STREAM_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("invalid_api_key"));
    }

    @Test
    void rejectsUnknownApiKey() throws Exception {
        when(apiKeyService.authenticate("gw-unknown")).thenReturn(Optional.empty());

        mockMvc.perform(post("/v1/chat/completions").header("Authorization", "Bearer gw-unknown")
                        .contentType(MediaType.APPLICATION_JSON).content(STREAM_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("invalid_api_key"));
    }
}
