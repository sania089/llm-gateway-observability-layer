package com.gateway.metrics;

import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The values one metric tag may take. Every distinct value is a new time series that lives as long as the
 * process, so only a limited number is admitted.
 */
final class BoundedTagValues {

    static final String OTHER = "other";

    private final Set<String> admitted = ConcurrentHashMap.newKeySet();
    private final int limit;

    BoundedTagValues(int limit, Collection<String> initial) {
        this.limit = limit;
        admitted.addAll(initial);
    }

    /** Admits the value if there is room. Concurrent callers may overshoot the limit by a few values. */
    String admit(String value) {
        if (admitted.contains(value)) {
            return value;
        }
        if (admitted.size() >= limit) {
            return OTHER;
        }
        admitted.add(value);
        return value;
    }

    /** The value only if it was admitted before. */
    String known(String value) {
        return admitted.contains(value) ? value : OTHER;
    }
}
