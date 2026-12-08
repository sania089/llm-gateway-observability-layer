package com.gateway.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * key is the secret guarding /admin/v1/**; blank disables the admin API entirely. Set via GATEWAY_ADMIN_KEY.
 * guestView lets anyone read, but not change, what the dashboard shows. Set via GATEWAY_GUEST_VIEW.
 */
@ConfigurationProperties("gateway.admin")
public record AdminProperties(String key, boolean guestView) {

    public AdminProperties {
        key = key == null ? "" : key;
    }

    boolean isEnabled() {
        return !key.isBlank();
    }
}
