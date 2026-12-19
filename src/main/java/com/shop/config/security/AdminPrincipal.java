package com.shop.config.security;

/** Authenticated admin, available via @AuthenticationPrincipal. */
public record AdminPrincipal(long id, String email) {

    /** Label used in confirmations, e.g. "admin panel (owner@shop.com)". */
    public String actorLabel() {
        return "admin panel (" + email + ")";
    }
}
