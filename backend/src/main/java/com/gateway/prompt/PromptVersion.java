package com.gateway.prompt;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.gateway.provider.ChatMessage;
import java.time.Instant;
import java.util.List;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PromptVersion(int version, List<ChatMessage> messages, List<String> variables, String createdBy,
                            Instant createdAt) {
}
