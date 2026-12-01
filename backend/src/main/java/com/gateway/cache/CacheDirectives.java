package com.gateway.cache;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * What the client's {@code Cache-Control} header allows. {@code no-cache} asks for a fresh answer (which then
 * replaces the cached one); {@code no-store} also forbids saving it.
 */
public record CacheDirectives(boolean mayRead, boolean mayStore) {

    public static CacheDirectives parse(String cacheControlHeader) {
        if (cacheControlHeader == null) {
            return new CacheDirectives(true, true);
        }
        List<String> directives = Arrays.stream(cacheControlHeader.split(","))
                .map(directive -> directive.strip().toLowerCase(Locale.ROOT))
                .toList();
        boolean noStore = directives.contains("no-store");
        return new CacheDirectives(!noStore && !directives.contains("no-cache"), !noStore);
    }
}
