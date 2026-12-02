package com.gateway.ratelimit;

import com.gateway.provider.ChatResponse;

/**
 * The tokens, budget and provider share held for a request while it runs. One of the two methods must be
 * called when it ends. Neither throws: the request has already been answered by then.
 */
public interface Reservation {

    /** For requests that hold nothing, such as cache hits. */
    Reservation NONE = new Reservation() {
        @Override
        public void settle(ChatResponse.Usage used) {
        }

        @Override
        public void cancel() {
        }
    };

    /** Replaces the held worst case with what was used; pass zeros if the provider produced nothing. */
    void settle(ChatResponse.Usage used);

    /** Releases everything, for a request that never reached the provider. */
    void cancel();
}
