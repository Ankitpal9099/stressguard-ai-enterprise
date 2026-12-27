package com.stressguard.auth;

import com.stressguard.shared.web.FixedWindowRateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limits the sign-in endpoints per client address (registration, login, refresh, ...). Slows down password
 * guessing and mass sign-ups. The address is the one the server sees: behind a proxy, configure trusted
 * forwarding first, or every client shares the proxy's address.
 */
final class RateLimitFilter extends OncePerRequestFilter {

    private final FixedWindowRateLimiter limiter;
    private final SecurityErrorHandlers errors;

    RateLimitFilter(FixedWindowRateLimiter limiter, SecurityErrorHandlers errors) {
        this.limiter = limiter;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || !request.getRequestURI().startsWith("/api/v1/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        FixedWindowRateLimiter.Decision decision = limiter.hit(request.getRemoteAddr() + " " + request.getRequestURI());
        if (!decision.allowed()) {
            response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            errors.write(response, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.");
            return;
        }
        chain.doFilter(request, response);
    }
}
