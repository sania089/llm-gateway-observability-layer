package com.gateway.proxy;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.common.error.GatewayException;
import com.gateway.prompt.PromptRef;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.compat.ProviderQuotaTracker;
import com.gateway.ratelimit.Reservation;
import com.gateway.routing.Target;
import com.gateway.usage.RequestLog;
import com.gateway.usage.RequestLogWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Records the outcome of a call: its request log entry, the tokens charged to the provider's quota, and
 * the settlement of what the call had reserved against its key's limits.
 */
@Component
public class RequestRecorder {

    /** nginx's convention for "client closed the request"; there is no standard HTTP status for it. */
    private static final int CLIENT_CLOSED_STATUS = 499;
    /** Errors raised before anything is sent upstream, so the call used none of its key's limits. */
    private static final Set<String> NEVER_SENT_CODES =
            Set.of("provider_quota_protected", "provider_not_configured", "provider_circuit_open");

    private final RequestLogWriter requestLogWriter;
    private final ProviderQuotaTracker quotaTracker;

    RequestRecorder(RequestLogWriter requestLogWriter, ProviderQuotaTracker quotaTracker) {
        this.requestLogWriter = requestLogWriter;
        this.quotaTracker = quotaTracker;
    }

    /**
     * One call being recorded: who made it, which model they asked for, the model and provider it is (or was last)
     * routed to, and when it started. {@code prompt} is null unless the request was built from one.
     */
    public record Call(ApiKeyPrincipal caller, String requestedModel, String model, String provider,
                       Instant startedAt, boolean cacheHit, Reservation reservation, PromptRef prompt) {

        Call servedFromCache() {
            return new Call(caller, requestedModel, model, provider, startedAt, true, reservation, prompt);
        }

        Call holding(Reservation held) {
            return new Call(caller, requestedModel, model, provider, startedAt, cacheHit, held, prompt);
        }

        /** The call holds nothing at its new target until it reserves there. */
        Call routedTo(Target target) {
            return new Call(caller, requestedModel, target.model(), target.provider().name(), startedAt, cacheHit,
                    Reservation.NONE, prompt);
        }

        Call using(PromptRef used) {
            return new Call(caller, requestedModel, model, provider, startedAt, cacheHit, reservation, used);
        }

        boolean fallbackUsed() {
            return !requestedModel.equals(model);
        }
    }

    void success(Call call, TokenCount tokens) {
        record(call, HttpStatus.OK.value(), tokens, null);
    }

    /** {@code tokens} is null when the call failed before the provider produced anything. */
    void failure(Call call, RuntimeException failure, TokenCount tokens) {
        switch (failure) {
            case GatewayException ex -> record(call, ex.status().value(), tokens, ex.code());
            case ClientDisconnectedException ex -> record(call, CLIENT_CLOSED_STATUS, tokens, "client_disconnected");
            default -> record(call, HttpStatus.INTERNAL_SERVER_ERROR.value(), tokens, "internal_error");
        }
    }

    /** Settles what a failed target held, before the call falls back to the next one. */
    void release(Call call, GatewayException failure) {
        settleReservation(call, null, failure.code());
    }

    private void record(Call call, int status, TokenCount tokens, String errorCode) {
        long latencyMs = Duration.between(call.startedAt(), Instant.now()).toMillis();
        settleReservation(call, tokens, errorCode);
        // A cached answer reaches no provider, so it uses none of its quota.
        if (tokens != null && !call.cacheHit()) {
            quotaTracker.recordTokens(call.provider(), tokens.total());
        }
        requestLogWriter.submit(new RequestLog(call.startedAt(), call.caller().id(), call.requestedModel(),
                call.model(), call.provider(),
                (int) latencyMs, status,
                tokens == null ? null : tokens.prompt(),
                tokens == null ? null : tokens.completion(),
                tokens == null ? null : tokens.total(),
                tokens != null && tokens.estimated(),
                call.cacheHit(),
                errorCode,
                call.prompt() == null ? null : call.prompt().name(),
                call.prompt() == null ? null : call.prompt().version()));
    }

    private static void settleReservation(Call call, TokenCount tokens, String errorCode) {
        // Set.of rejects a null lookup, hence the explicit check.
        if (errorCode != null && NEVER_SENT_CODES.contains(errorCode)) {
            call.reservation().cancel();
            return;
        }
        call.reservation().settle(tokens == null ? new ChatResponse.Usage(0, 0, 0) : tokens.toUsage());
    }
}
