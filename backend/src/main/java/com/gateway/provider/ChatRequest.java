package com.gateway.provider;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * OpenAI-compatible chat completion request; also the gateway's internal model. {@code prompt} and
 * {@code variables} are the gateway's extension: they are rendered into messages and never sent upstream.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatRequest(
        @NotBlank String model,
        List<@Valid ChatMessage> messages,
        Double temperature,
        Double topP,
        Integer maxTokens,
        Boolean stream,
        StreamOptions streamOptions,
        @Size(max = 128) String prompt,
        @Size(max = 50) Map<String, String> variables) {

    public ChatRequest {
        messages = Objects.requireNonNullElse(messages, List.of());
    }

    @JsonIgnore
    @AssertTrue(message = "messages must not be empty unless a prompt is referenced")
    public boolean isContentPresent() {
        return prompt != null || !messages.isEmpty();
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StreamOptions(boolean includeUsage) {
    }

    /** Ignored by Jackson, which would otherwise send a "streaming" field that providers reject. */
    @JsonIgnore
    public boolean isStreaming() {
        return Boolean.TRUE.equals(stream);
    }

    public long inputCharacters() {
        return messages.stream().mapToLong(message -> message.content().length()).sum();
    }

    /** The same request for another model, used when the gateway falls back. */
    public ChatRequest withModel(String newModel) {
        return new ChatRequest(
                newModel, messages, temperature, topP, maxTokens, stream, streamOptions, prompt, variables);
    }

    public ChatRequest withMaxTokens(Integer newMaxTokens) {
        return new ChatRequest(
                model, messages, temperature, topP, newMaxTokens, stream, streamOptions, prompt, variables);
    }

    /** Usage is needed at end of stream for cost tracking, whatever the client asked for. */
    public ChatRequest withUsageInStream() {
        return new ChatRequest(model, messages, temperature, topP, maxTokens, stream, new StreamOptions(true), prompt,
                variables);
    }

    /** The request with its prompt reference replaced by the messages rendered from it. */
    public ChatRequest withRenderedPrompt(List<ChatMessage> rendered) {
        return new ChatRequest(model, rendered, temperature, topP, maxTokens, stream, streamOptions, null, null);
    }
}
