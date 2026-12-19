package com.shop.common;

import jakarta.servlet.http.HttpServletRequest;

/** Resolves the real client IP behind the nginx reverse proxy. */
public final class ClientIp {

    private ClientIp() {
    }

    public static String of(HttpServletRequest request) {
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return trim(realIp.trim());
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return trim(forwarded.split(",")[0].trim());
        }
        return trim(request.getRemoteAddr());
    }

    private static String trim(String ip) {
        if (ip == null) return "unknown";
        return ip.length() > 64 ? ip.substring(0, 64) : ip;
    }
}
