package com.gateway.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatRequest;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class CacheKeysTest {

    private static final UUID KEY_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final List<ChatMessage> HELLO = List.of(new ChatMessage("user", "Hello"));

    private final ObjectMapper objectMapper = new ObjectMapper();

    private String keyOf(ChatRequest request) {
        return CacheKeys.of(KEY_ID, request, objectMapper);
    }

    private static ChatRequest request(String model, List<ChatMessage> messages, Double temperature, Double topP,
                                       Integer maxTokens) {
        return new ChatRequest(model, messages, temperature, topP, maxTokens, null, null, null, null);
    }

    private static ChatRequest base() {
        return request("m", HELLO, 0.5, 0.9, 100);
    }

    @Test
    void isNamespacedVersionedAndTheSameForEqualRequests() {
        assertThat(keyOf(base())).matches("gw:v1:cache:[0-9a-f]{64}").isEqualTo(keyOf(base()));
    }

    @Test
    void ignoresHowTheAnswerIsDelivered() {
        var streaming = new ChatRequest("m", HELLO, 0.5, 0.9, 100, true, new ChatRequest.StreamOptions(true), null, null);

        assertThat(keyOf(streaming)).isEqualTo(keyOf(base()));
    }

    @Test
    void differsWhenAnythingThatCanChangeTheAnswerDiffers() {
        var variants = Stream.of(
                base(),
                request("other", HELLO, 0.5, 0.9, 100),
                request("m", List.of(new ChatMessage("user", "Hello ")), 0.5, 0.9, 100),
                request("m", List.of(new ChatMessage("system", "Hello")), 0.5, 0.9, 100),
                request("m", List.of(HELLO.get(0), HELLO.get(0)), 0.5, 0.9, 100),
                request("m", HELLO, 0.6, 0.9, 100),
                request("m", HELLO, null, 0.9, 100),
                request("m", HELLO, 0.5, 0.8, 100),
                request("m", HELLO, 0.5, 0.9, 101));

        assertThat(variants.map(this::keyOf)).doesNotHaveDuplicates();
    }

    @Test
    void isPrivateToTheApiKey() {
        assertThat(CacheKeys.of(UUID.randomUUID(), base(), objectMapper)).isNotEqualTo(keyOf(base()));
    }
}
