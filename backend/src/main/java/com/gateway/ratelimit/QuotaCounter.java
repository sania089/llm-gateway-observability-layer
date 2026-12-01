package com.gateway.ratelimit;

import java.time.Instant;
import java.util.Optional;

/**
 * One counter a request must fit into: {@code amount} is added to the Redis value at {@code key} if the total
 * stays within {@code limit}. The window ends at {@code resetsAt}. {@code loggedSince} is set for budgets,
 * whose lost counters are rebuilt from the request log from that instant.
 */
record QuotaCounter(
        QuotaLimit type, String key, long limit, long amount, Instant resetsAt, Optional<Instant> loggedSince) {
}
