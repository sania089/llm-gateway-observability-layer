package com.gateway.cost;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.gateway.auth.AdminAuthorizer;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.compat.ProvidersProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Edits the reference prices behind notional cost; a change never rewrites the cost of past requests. */
@RestController
@RequestMapping("/admin/v1/pricing")
class AdminPricingController {

    private static final int MAX_NAME_LENGTH = 100;
    private static final long MAX_PRICE_MICROS_PER_MILLION = 1_000_000_000L;
    private static final int MAX_PAGE_SIZE = 500;
    private static final String DEFAULT_PAGE_SIZE = "200";

    private final AdminAuthorizer adminAuthorizer;
    private final ModelPricingRepository pricing;
    private final ProvidersProperties providers;

    AdminPricingController(AdminAuthorizer adminAuthorizer, ModelPricingRepository pricing,
                           ProvidersProperties providers) {
        this.adminAuthorizer = adminAuthorizer;
        this.pricing = pricing;
        this.providers = providers;
    }

    /** {@code effectiveFrom} defaults to now. */
    record PriceRequest(
            @NotBlank @Size(max = MAX_NAME_LENGTH) String provider,
            @NotBlank @Size(max = MAX_NAME_LENGTH) String model,
            @JsonProperty("input_micros_per_million") @Min(0) @Max(MAX_PRICE_MICROS_PER_MILLION)
            long inputMicrosPerMillion,
            @JsonProperty("output_micros_per_million") @Min(0) @Max(MAX_PRICE_MICROS_PER_MILLION)
            long outputMicrosPerMillion,
            @JsonProperty("effective_from") Instant effectiveFrom) {
    }

    /** Newest price of each model first. */
    @GetMapping
    List<PricingEntry> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) @Min(1) @Max(MAX_PAGE_SIZE) int limit,
                            @RequestParam(defaultValue = "0") @Min(0) int offset) {
        adminAuthorizer.requireViewer(authorization);
        return pricing.list(limit, offset);
    }

    @PutMapping
    PriceRequest save(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                      @Valid @RequestBody PriceRequest request) {
        adminAuthorizer.requireAdmin(authorization);
        if (!providers.providers().containsKey(request.provider())) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", "unknown_provider",
                    "The provider '" + request.provider() + "' is not configured");
        }
        var effectiveFrom = Objects.requireNonNullElseGet(request.effectiveFrom(), Instant::now);
        pricing.save(request.provider(), request.model(), request.inputMicrosPerMillion(),
                request.outputMicrosPerMillion(), effectiveFrom);
        return new PriceRequest(request.provider(), request.model(), request.inputMicrosPerMillion(),
                request.outputMicrosPerMillion(), effectiveFrom);
    }
}
