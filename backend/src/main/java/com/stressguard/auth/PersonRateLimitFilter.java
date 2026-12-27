package com.stressguard.auth;

import com.stressguard.shared.security.UserAuthentication;
import com.stressguard.shared.web.FixedWindowRateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limits what ONE signed-in person can ask for. The key is the person, not the network address, so it keeps
 * working behind a proxy where all clients share one address (see the note on the sign-in limit).
 *
 * <p>Two counters: every request of the person (a generous limit that stops a runaway client), and a tight one
 * for the two heavy or irreversible calls (downloading all own data, erasing the account). Counters live in the
 * memory of one application instance.
 */
final class PersonRateLimitFilter extends OncePerRequestFilter {

    static final String EXPORT_PATH = "/api/v1/me/export";
    static final String ERASURE_PATH = "/api/v1/me/erasure";

    private final FixedWindowRateLimiter general;
    private final FixedWindowRateLimiter sensitive;
    private final SecurityErrorHandlers errors;

    PersonRateLimitFilter(FixedWindowRateLimiter general, FixedWindowRateLimiter sensitive, SecurityErrorHandlers errors) {
        this.general = general;
        this.sensitive = sensitive;
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof UserAuthentication person) {
            String key = person.getPrincipal().userId().toString();
            FixedWindowRateLimiter.Decision decision = general.hit(key);
            if (decision.allowed() && isSensitive(request)) {
                decision = sensitive.hit(key + " " + request.getRequestURI());
            }
            if (!decision.allowed()) {
                response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
                errors.write(response, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static boolean isSensitive(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return EXPORT_PATH.equals(uri) || ERASURE_PATH.equals(uri);
    }
}
