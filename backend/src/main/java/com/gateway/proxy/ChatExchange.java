package com.gateway.proxy;

import com.gateway.cache.CacheLookup;
import com.gateway.cache.CacheStatus;
import com.gateway.provider.ChatRequest;
import com.gateway.ratelimit.Reservation;
import com.gateway.routing.Target;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * An accepted call, validated and looked up in the cache but not yet answered. The split lets the controller
 * set response headers before any of a stream is written.
 *
 * <p>While it is answered the call can fall back along its targets, so the current target and the recorded
 * {@link RequestRecorder.Call} change. An exchange belongs to one request and is used by one thread at a time.
 */
public final class ChatExchange {

    private final ChatRequest request;
    private final List<Target> targets;
    private final CacheLookup cacheLookup;
    private final BiConsumer<String, String> responseHeaders;
    private RequestRecorder.Call call;
    private int position;

    ChatExchange(RequestRecorder.Call call, ChatRequest request, List<Target> targets, CacheLookup cacheLookup,
                 BiConsumer<String, String> responseHeaders) {
        this.call = call;
        this.request = request;
        this.targets = List.copyOf(targets);
        this.cacheLookup = cacheLookup;
        this.responseHeaders = responseHeaders;
    }

    /** The request as the client sent it, with the gateway's limits applied. */
    public ChatRequest request() {
        return request;
    }

    public CacheLookup cacheLookup() {
        return cacheLookup;
    }

    public CacheStatus cacheStatus() {
        return cacheLookup.status();
    }

    RequestRecorder.Call call() {
        return call;
    }

    BiConsumer<String, String> responseHeaders() {
        return responseHeaders;
    }

    Target target() {
        return targets.get(position);
    }

    /** What is sent to the current target: the client's request, addressed to the target's model. */
    ChatRequest upstreamRequest() {
        return request.withModel(target().model());
    }

    int position() {
        return position;
    }

    boolean hasNextTarget() {
        return position + 1 < targets.size();
    }

    void routeTo(int targetIndex) {
        position = targetIndex;
        call = call.routedTo(targets.get(targetIndex));
    }

    void hold(Reservation reservation) {
        call = call.holding(reservation);
    }

    void servedFromCache() {
        call = call.servedFromCache();
    }
}
