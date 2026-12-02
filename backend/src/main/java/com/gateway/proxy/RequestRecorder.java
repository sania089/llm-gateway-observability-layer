package com.gateway.proxy;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatResponse;
import com.gateway.provider.compat.ProviderQuotaTracker;
import com.gateway.ratelimit.Reservation;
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
            Set.of("provider_quota_protected", "provider_not_configured");

    private final RequestLogWriter requestLogWriter;
    private final ProviderQuotaTracker quotaTracker;

    RequestRecorder(RequestLogWriter requestLogWriter, ProviderQuotaTracker quotaTracker) {
        this.requestLogWriter = requestLogWriter;
        this.quotaTracker = quotaTracker;
    }

    /** One call being recorded: who made it, for which model and provider, and when it started. */
    public record Call(ApiKeyPrincipal caller, String model, String provider, Instant startedAt, boolean cacheHit,
                       Reservation reservation) {

        Call servedFromCache() {
            return new Call(caller, model, provider, startedAt, true, reservation);
        }

        Call holding(Reservation held) {
            return new Call(caller, model, provider, startedAt, cacheHit, held);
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

    private void record(Call call, int status, TokenCount tokens, String errorCode) {
        long latencyMs = Duration.between(call.startedAt(), Instant.now()).toMillis();
        settleReservation(call, tokens, errorCode);
        // A cached answer reaches no provider, so it uses none of its quota.
        if (tokens != null && !call.cacheHit()) {
            quotaTracker.recordTokens(call.provider(), tokens.total());
        }
        requestLogWriter.submit(new RequestLog(call.startedAt(), call.caller().id(), call.model(), call.provider(),
                (int) latencyMs, status,
                tokens == null ? null : tokens.prompt(),
                tokens == null ? null : tokens.completion(),
                tokens == null ? null : tokens.total(),
                tokens != null && tokens.estimated(),
                call.cacheHit(),
                errorCode));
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
