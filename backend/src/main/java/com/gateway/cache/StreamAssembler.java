package com.gateway.cache;

import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Rebuilds a whole {@link ChatResponse} from stream chunks, so streamed and non-streamed requests share cache
 * entries. It holds at most {@code maxChars} of text; a longer answer is given up on rather than truncated.
 */
public final class StreamAssembler {

    private static final String RESPONSE_OBJECT_TYPE = "chat.completion";
    private static final String DEFAULT_ROLE = "assistant";

    private static final class PartialChoice {
        private final StringBuilder content = new StringBuilder();
        private String role = DEFAULT_ROLE;
        private String finishReason;
    }

    private final int maxChars;
    private final Map<Integer, PartialChoice> choices = new TreeMap<>();
    private ChatChunk first;
    private ChatResponse.Usage usage;
    private long length;

    StreamAssembler(int maxChars) {
        this.maxChars = maxChars;
    }

    public void add(ChatChunk chunk) {
        if (isOverLimit()) {
            return;
        }
        first = first == null ? chunk : first;
        usage = chunk.usage() == null ? usage : chunk.usage();
        if (chunk.choices() != null) {
            chunk.choices().forEach(this::addChoice);
        }
    }

    /** Empty when nothing usable arrived or the answer was too long. Call only after the stream ended normally. */
    public Optional<ChatResponse> assemble() {
        if (first == null || isOverLimit()) {
            return Optional.empty();
        }
        List<ChatResponse.Choice> assembled = choices.entrySet().stream()
                .map(entry -> new ChatResponse.Choice(entry.getKey(),
                        new ChatMessage(entry.getValue().role, entry.getValue().content.toString()),
                        entry.getValue().finishReason))
                .toList();
        return Optional.of(new ChatResponse(
                first.id(), RESPONSE_OBJECT_TYPE, first.created(), first.model(), assembled, usage));
    }

    private void addChoice(ChatChunk.Choice choice) {
        var partial = choices.computeIfAbsent(choice.index(), index -> new PartialChoice());
        partial.finishReason = choice.finishReason() == null ? partial.finishReason : choice.finishReason();
        var delta = choice.delta();
        if (delta == null) {
            return;
        }
        partial.role = delta.role() == null ? partial.role : delta.role();
        if (delta.content() != null) {
            length += delta.content().length();
            if (!isOverLimit()) {
                partial.content.append(delta.content());
            }
        }
    }

    private boolean isOverLimit() {
        return maxChars == 0 || length > maxChars;
    }
}
