package com.gateway.proxy;

import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatRequest;
import com.gateway.provider.ChatResponse;
import java.util.Optional;

/** Tracks what a stream has produced so far, so its tokens can be counted however it ends. */
final class StreamTally {

    private ChatResponse.Usage usage;
    private long completionCharacters;
    private boolean hasOutput;

    void add(ChatChunk chunk) {
        hasOutput = true;
        if (chunk.usage() != null) {
            usage = chunk.usage();
        }
        if (chunk.choices() == null) {
            return;
        }
        for (var choice : chunk.choices()) {
            if (choice.delta() != null && choice.delta().content() != null) {
                completionCharacters += choice.delta().content().length();
            }
        }
    }

    Optional<ChatResponse.Usage> reportedUsage() {
        return Optional.ofNullable(usage);
    }

    /** Empty when the provider sent nothing, because then there is nothing to count or estimate. */
    Optional<TokenCount> tokens(ChatRequest request) {
        if (!hasOutput) {
            return Optional.empty();
        }
        return Optional.of(reportedUsage()
                .map(TokenCount::reported)
                .orElseGet(() -> TokenCount.estimate(request, completionCharacters)));
    }
}
