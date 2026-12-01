package com.gateway.cache;

import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Turns a cached answer back into OpenAI-style chunks: per choice, one with the whole text and one with the
 * finish reason, then the usage. The provider's original chunk boundaries and timing are not reproduced.
 */
public final class StreamReplay {

    private StreamReplay() {
    }

    public static List<ChatChunk> chunks(ChatResponse response) {
        var chunks = new ArrayList<>(response.choices().stream()
                .flatMap(choice -> Stream.of(
                        chunk(response, List.of(new ChatChunk.Choice(choice.index(), new ChatChunk.Delta(
                                choice.message().role(), choice.message().content()), null)), null),
                        chunk(response, List.of(new ChatChunk.Choice(choice.index(), new ChatChunk.Delta(
                                null, null), choice.finishReason())), null)))
                .toList());
        if (response.usage() != null) {
            chunks.add(chunk(response, List.of(), response.usage()));
        }
        return List.copyOf(chunks);
    }

    private static ChatChunk chunk(ChatResponse source, List<ChatChunk.Choice> choices, ChatResponse.Usage usage) {
        return new ChatChunk(source.id(), ChatChunk.OBJECT_TYPE, source.created(), source.model(), choices, usage);
    }
}
