package com.stressguard.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Network address and browser string of the current request, cut to the column sizes.
 * The address is the one the server sees; behind a proxy it is the proxy's address until trusted
 * forwarding is configured (documented in SECURITY.md).
 */
public record ClientInfo(String ip, String userAgent) {

    public static ClientInfo current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return new ClientInfo(cut(request.getRemoteAddr(), 45), cut(request.getHeader("User-Agent"), 200));
        }
        return new ClientInfo(null, null);
    }

    private static String cut(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
