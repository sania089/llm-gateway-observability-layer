package com.gateway.prompt;

import com.gateway.provider.ChatRequest;
import java.util.Optional;

/** A request ready to be sent, and the prompt version it was built from if it named one. */
public record PromptResolution(ChatRequest request, Optional<PromptRef> prompt) {
}
