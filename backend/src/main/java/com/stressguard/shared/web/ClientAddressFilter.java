package com.stressguard.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Behind a proxy the server only sees the proxy's address, so every client looks the same: one noisy client could
 * use up the sign-in limit of everybody, and the audit log would name the proxy. This filter replaces the address
 * that the rest of the application reads ({@code getRemoteAddr()}) with the real client's.
 *
 * <p>It trusts the {@code X-Forwarded-For} header ONLY as far as the operator says: {@code hops} is the number of
 * proxies in front of the application that each add the address they received the connection from. The real client
 * is then the entry {@code hops} from the right. Entries further left can be forged by the caller and are ignored.
 * With {@code hops = 0} (the default) the header is never read.
 *
 * <p>If the header is missing, too short, or the entry does not look like an address, the address the server sees
 * is kept: the filter fails towards "less trust", never towards "believe the caller".
 */
public final class ClientAddressFilter extends OncePerRequestFilter {

    private static final String HEADER = "X-Forwarded-For";
    /** Plain IPv4 or IPv6 characters, at most 45 (the width of the audit column). */
    private static final Pattern ADDRESS = Pattern.compile("^[0-9A-Fa-f:.]{2,45}$");

    private final int hops;

    public ClientAddressFilter(int hops) {
        if (hops < 0) {
            throw new IllegalArgumentException("hops must not be negative");
        }
        this.hops = hops;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return hops == 0;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String client = resolve(request.getHeader(HEADER), hops);
        chain.doFilter(client == null ? request : new HttpServletRequestWrapper(request) {
            @Override
            public String getRemoteAddr() {
                return client;
            }
        }, response);
    }

    /** The real client address from the header value, or {@code null} when it must not be trusted. */
    static String resolve(String headerValue, int hops) {
        if (headerValue == null || hops <= 0) {
            return null;
        }
        String[] parts = headerValue.split(",");
        int index = parts.length - hops;
        if (index < 0) {
            return null;
        }
        String candidate = parts[index].trim();
        return ADDRESS.matcher(candidate).matches() ? candidate : null;
    }
}
