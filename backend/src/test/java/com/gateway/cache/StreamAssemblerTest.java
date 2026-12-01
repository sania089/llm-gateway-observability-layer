package com.gateway.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.gateway.provider.ChatChunk;
import com.gateway.provider.ChatMessage;
import com.gateway.provider.ChatResponse;
import java.util.List;
import org.junit.jupiter.api.Test;

class StreamAssemblerTest {

    private static final ChatResponse.Usage USAGE = new ChatResponse.Usage(3, 4, 7);
    private static final ChatResponse ANSWER = new ChatResponse("id", "chat.completion", 9L, "m",
            List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", "Hello there"), "stop")), USAGE);

    private static ChatChunk delta(String role, String content, String finishReason) {
        return new ChatChunk("id", ChatChunk.OBJECT_TYPE, 9L, "m",
                List.of(new ChatChunk.Choice(0, new ChatChunk.Delta(role, content), finishReason)), null);
    }

    @Test
    void joinsDeltasIntoOneResponse() {
        var assembler = new StreamAssembler(100);
        assembler.add(delta("assistant", "Hello ", null));
        assembler.add(delta(null, "there", null));
        assembler.add(delta(null, null, "stop"));
        assembler.add(new ChatChunk("id", ChatChunk.OBJECT_TYPE, 9L, "m", List.of(), USAGE));

        assertThat(assembler.assemble()).contains(ANSWER);
    }

    @Test
    void replayedChunksRebuildTheSameResponse() {
        var assembler = new StreamAssembler(100);

        StreamReplay.chunks(ANSWER).forEach(assembler::add);

        assertThat(assembler.assemble()).contains(ANSWER);
    }

    @Test
    void givesUpOnAnAnswerLongerThanTheLimitInsteadOfTruncatingIt() {
        var assembler = new StreamAssembler(5);
        assembler.add(delta("assistant", "Hel", null));
        assembler.add(delta(null, "lo there", "stop"));

        assertThat(assembler.assemble()).isEmpty();
    }

    @Test
    void producesNothingForAnEmptyStream() {
        assertThat(new StreamAssembler(100).assemble()).isEmpty();
    }
}
