package com.gateway.prompt;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.gateway.auth.AdminAuthorizer;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatMessage;
import com.gateway.usage.PromptStatsRepository;
import com.gateway.usage.PromptVersionStats;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Versions are immutable and nothing is deleted, so a version named in the request log can always be read. */
@RestController
@RequestMapping("/admin/v1/prompts")
class AdminPromptController {

    private static final int MAX_MESSAGES = 20;
    private static final int MAX_CONTENT_LENGTH = 20_000;
    private static final int MAX_AUTHOR_LENGTH = 100;
    private static final int MAX_PAGE_SIZE = 100;
    private static final String DEFAULT_PAGE_SIZE = "20";
    private static final Duration DEFAULT_STATS_PERIOD = Duration.ofDays(7);

    private final AdminAuthorizer adminAuthorizer;
    private final PromptService promptService;
    private final PromptStatsRepository stats;

    AdminPromptController(AdminAuthorizer adminAuthorizer, PromptService promptService,
                          PromptStatsRepository stats) {
        this.adminAuthorizer = adminAuthorizer;
        this.promptService = promptService;
        this.stats = stats;
    }

    record TemplateMessage(
            @NotNull @Pattern(regexp = "system|user|assistant") String role,
            @NotBlank @Size(max = MAX_CONTENT_LENGTH) String content) {

        static List<ChatMessage> toChatMessages(List<TemplateMessage> messages) {
            return messages.stream().map(message -> new ChatMessage(message.role(), message.content())).toList();
        }
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record CreateRequest(
            @NotNull @Pattern(regexp = PromptService.NAME_REGEX) String name,
            @NotEmpty @Size(max = MAX_MESSAGES) List<@NotNull @Valid TemplateMessage> messages,
            @NotBlank @Size(max = MAX_AUTHOR_LENGTH) String createdBy) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record VersionRequest(
            @NotEmpty @Size(max = MAX_MESSAGES) List<@NotNull @Valid TemplateMessage> messages,
            @NotBlank @Size(max = MAX_AUTHOR_LENGTH) String createdBy) {
    }

    record PromoteRequest(@NotNull @Positive Integer version) {
    }

    record PromptDetails(PromptSummary prompt, List<PromptAlias> aliases) {
    }

    record StatsReport(String name, Instant from, Instant to, List<PromptVersionStats> versions) {
    }

    /** Creates the prompt with its version 1. No alias points at it until one is promoted. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PromptVersion create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                         @Valid @RequestBody CreateRequest request) {
        adminAuthorizer.requireAdmin(authorization);
        return promptService.create(
                request.name(), TemplateMessage.toChatMessages(request.messages()), request.createdBy());
    }

    @GetMapping
    List<PromptSummary> list(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) @Min(1) @Max(MAX_PAGE_SIZE) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset) {
        adminAuthorizer.requireViewer(authorization);
        return promptService.list(limit, offset);
    }

    @GetMapping("/{name}")
    PromptDetails get(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                      @PathVariable String name) {
        adminAuthorizer.requireViewer(authorization);
        return new PromptDetails(promptService.get(name), promptService.aliases(name));
    }

    @PostMapping("/{name}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    PromptVersion addVersion(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable String name, @Valid @RequestBody VersionRequest request) {
        adminAuthorizer.requireAdmin(authorization);
        return promptService.addVersion(
                name, TemplateMessage.toChatMessages(request.messages()), request.createdBy());
    }

    /** Newest first. */
    @GetMapping("/{name}/versions")
    List<PromptVersion> versions(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable String name,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) @Min(1) @Max(MAX_PAGE_SIZE) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset) {
        adminAuthorizer.requireViewer(authorization);
        return promptService.versions(name, limit, offset);
    }

    @GetMapping("/{name}/versions/{version}")
    PromptVersion version(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                          @PathVariable String name, @PathVariable int version) {
        adminAuthorizer.requireViewer(authorization);
        return promptService.version(name, version);
    }

    @PutMapping("/{name}/aliases/{alias}")
    PromptAlias promote(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                        @PathVariable String name,
                        @PathVariable @Pattern(regexp = PromptService.ALIAS_REGEX) String alias,
                        @Valid @RequestBody PromoteRequest request) {
        adminAuthorizer.requireAdmin(authorization);
        return promptService.promote(name, alias, request.version());
    }

    @PostMapping("/{name}/aliases/{alias}/rollback")
    PromptAlias rollBack(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                         @PathVariable String name, @PathVariable String alias) {
        adminAuthorizer.requireAdmin(authorization);
        return promptService.rollBack(name, alias);
    }

    /** Per-version cost, latency and error rate for requests in {@code [from, to)}; the last 7 days by default. */
    @GetMapping("/{name}/stats")
    StatsReport stats(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                      @PathVariable String name,
                      @RequestParam(required = false) Instant from,
                      @RequestParam(required = false) Instant to) {
        adminAuthorizer.requireViewer(authorization);
        Instant end = Objects.requireNonNullElseGet(to, Instant::now);
        Instant start = Objects.requireNonNullElseGet(from, () -> end.minus(DEFAULT_STATS_PERIOD));
        if (!start.isBefore(end)) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", "invalid_date_range",
                    "'from' must be before 'to'");
        }
        promptService.get(name);
        return new StatsReport(name, start, end, stats.findByVersion(name, start, end));
    }
}
