package com.gateway.prompt;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.time.Instant;

/** {@code previousVersion} is what a rollback would return to, or null. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PromptAlias(String alias, int version, Integer previousVersion, Instant updatedAt) {
}
