package com.gateway.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.gateway.common.error.GatewayException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/v1/api-keys")
class AdminApiKeyController {

    private static final int MAX_OWNER_LENGTH = 100;
    private static final int MAX_CACHE_TTL_SECONDS = 7 * 24 * 60 * 60;

    private final AdminAuthorizer adminAuthorizer;
    private final ApiKeyService apiKeyService;

    AdminApiKeyController(AdminAuthorizer adminAuthorizer, ApiKeyService apiKeyService) {
        this.adminAuthorizer = adminAuthorizer;
        this.apiKeyService = apiKeyService;
    }

    record CreateApiKeyRequest(
            @NotBlank @Size(max = MAX_OWNER_LENGTH) String owner,
            @JsonProperty("cache_ttl_seconds") @Min(0) @Max(MAX_CACHE_TTL_SECONDS) Integer cacheTtlSeconds,
            @Valid ApiKeyLimits limits) {

        CreateApiKeyRequest {
            limits = Objects.requireNonNullElse(limits, ApiKeyLimits.NONE);
        }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    IssuedApiKey create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                        @Valid @RequestBody CreateApiKeyRequest request) {
        adminAuthorizer.requireAdmin(authorization);
        return apiKeyService.create(request.owner(), request.cacheTtlSeconds(), request.limits());
    }

    @GetMapping("/{id}/limits")
    ApiKeyLimits limits(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                        @PathVariable UUID id) {
        adminAuthorizer.requireAdmin(authorization);
        return apiKeyService.findLimits(id).orElseThrow(AdminApiKeyController::keyNotFound);
    }

    /** Replaces all of the key's limits; one that is left out is removed. */
    @PutMapping("/{id}/limits")
    ApiKeyLimits updateLimits(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID id, @Valid @RequestBody ApiKeyLimits limits) {
        adminAuthorizer.requireAdmin(authorization);
        if (!apiKeyService.updateLimits(id, limits)) {
            throw keyNotFound();
        }
        return limits;
    }

    private static GatewayException keyNotFound() {
        return new GatewayException(HttpStatus.NOT_FOUND, "invalid_request_error", "api_key_not_found",
                "No API key has this id");
    }
}
