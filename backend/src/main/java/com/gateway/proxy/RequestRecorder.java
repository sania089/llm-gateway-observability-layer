package com.gateway.proxy;

import com.gateway.auth.ApiKeyPrincipal;
import com.gateway.common.error.GatewayException;
import com.gateway.provider.compat.ProviderQuotaTracker;
import com.gateway.usage.RequestLog;
import com.gateway.usage.RequestLogWriter;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Records the outcome of a call: its request log entry and the tokens charged to the provider's quota. */
@Component
public class RequestRecorder {

    /** nginx's convention for "client closed the request"; there is no standard HTTP status for it. */
    private static final int CLIENT_CLOSED_STATUS = 499;

    private final RequestLogWriter requestLogWriter;
    private final ProviderQuotaTracker quotaTracker;

    RequestRecorder(RequestLogWriter requestLogWriter, ProviderQuotaTracker quotaTracker) {
        this.requestLogWriter = requestLogWriter;
        this.quotaTracker = quotaTracker;
    }

    /** One call being recorded: who made it, for which model and provider, and when it started. */
    public record Call(ApiKeyPrincipal caller, String model, String provider, Instant startedAt, boolean cacheHit) {

        Call servedFromCache() {
            return new Call(caller, model, provider, startedAt, true);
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
}
