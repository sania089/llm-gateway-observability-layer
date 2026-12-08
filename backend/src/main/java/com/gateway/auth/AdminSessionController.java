package com.gateway.auth;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Tells the dashboard who it is talking as, and whether to offer the guest view. */
@RestController
class AdminSessionController {

    record Session(String role) {
    }

    private final AdminAuthorizer adminAuthorizer;

    AdminSessionController(AdminAuthorizer adminAuthorizer) {
        this.adminAuthorizer = adminAuthorizer;
    }

    @GetMapping("/admin/v1/session")
    Session session(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        adminAuthorizer.requireViewer(authorization);
        return new Session(authorization == null ? "guest" : "admin");
    }
}
