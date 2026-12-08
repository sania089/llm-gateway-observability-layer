package com.gateway.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.gateway.common.error.GatewayException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AdminAuthorizerTest {

    @Test
    void failsClosedWith403WhenNoAdminKeyIsConfigured() {
        var authorizer = new AdminAuthorizer(new AdminProperties("", true));

        assertThatThrownBy(() -> authorizer.requireAdmin("Bearer anything"))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void acceptsOnlyTheExactAdminKey() {
        var authorizer = new AdminAuthorizer(new AdminProperties("secret", false));

        authorizer.requireAdmin("Bearer secret");
        assertThatThrownBy(() -> authorizer.requireAdmin("Bearer secre"))
                .isInstanceOf(GatewayException.class);
        assertThatThrownBy(() -> authorizer.requireAdmin("secret")).isInstanceOf(GatewayException.class);
        assertThatThrownBy(() -> authorizer.requireAdmin(null)).isInstanceOf(GatewayException.class);
        assertThatThrownBy(() -> authorizer.requireViewer(null)).isInstanceOf(GatewayException.class);
    }

    @Test
    void letsGuestsReadButNeverChangeWhenGuestViewIsOn() {
        var authorizer = new AdminAuthorizer(new AdminProperties("secret", true));

        authorizer.requireViewer(null);
        authorizer.requireViewer("Bearer secret");
        assertThatThrownBy(() -> authorizer.requireViewer("Bearer wrong")).isInstanceOf(GatewayException.class);
        assertThatThrownBy(() -> authorizer.requireAdmin(null)).isInstanceOf(GatewayException.class);
    }

    @Test
    void keepsTheAdminApiOffForGuestsWhenNoAdminKeyIsConfigured() {
        var authorizer = new AdminAuthorizer(new AdminProperties("", true));

        assertThatThrownBy(() -> authorizer.requireViewer(null)).isInstanceOf(GatewayException.class);
    }
}
