package com.gateway.routing;

import com.gateway.auth.AdminAuthorizer;
import com.gateway.common.error.GatewayException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The model is a query parameter, not a path segment, because model names such as openai/gpt-oss-120b have a slash. */
@RestController
@RequestMapping("/admin/v1/routes")
class AdminRouteController {

    private static final int MAX_MODEL_LENGTH = 100;
    private static final int MAX_FALLBACKS = 5;
    private static final int MAX_PAGE_SIZE = 200;
    private static final String DEFAULT_PAGE_SIZE = "100";

    private final AdminAuthorizer adminAuthorizer;
    private final RoutingService routingService;

    AdminRouteController(AdminAuthorizer adminAuthorizer, RoutingService routingService) {
        this.adminAuthorizer = adminAuthorizer;
        this.routingService = routingService;
    }

    record OverrideRequest(
            @NotBlank @Size(max = MAX_MODEL_LENGTH) String model,
            @NotNull @Size(max = MAX_FALLBACKS) List<@NotBlank @Size(max = MAX_MODEL_LENGTH) String> fallbacks) {
    }

    @GetMapping(params = "!model")
    List<RoutingService.Route> list(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) @Min(1) @Max(MAX_PAGE_SIZE) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset) {
        adminAuthorizer.requireViewer(authorization);
        return routingService.routes(limit, offset);
    }

    @GetMapping(params = "model")
    RoutingService.Route find(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                              @RequestParam String model) {
        adminAuthorizer.requireViewer(authorization);
        return routingService.route(model);
    }

    /** Replaces the model's fallback chain until the override is deleted. */
    @PutMapping
    RoutingService.Route override(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @Valid @RequestBody OverrideRequest request) {
        adminAuthorizer.requireAdmin(authorization);
        return routingService.override(request.model(), request.fallbacks());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeOverride(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                        @RequestParam String model) {
        adminAuthorizer.requireAdmin(authorization);
        if (!routingService.removeOverride(model)) {
            throw new GatewayException(HttpStatus.NOT_FOUND, "invalid_request_error", "route_not_found",
                    "The model '" + model + "' has no fallback override");
        }
    }
}
