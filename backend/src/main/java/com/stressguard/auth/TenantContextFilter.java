package com.stressguard.auth;

import com.stressguard.shared.security.UserAuthentication;
import com.stressguard.shared.tenant.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * After the token was accepted: tells the database which organisation this request belongs to, for the
 * whole request, and always clears it again. Not a Spring bean on purpose, so the servlet container does
 * not register it a second time outside the security chain.
 */
final class TenantContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        TenantContext.clear();
        if (SecurityContextHolder.getContext().getAuthentication() instanceof UserAuthentication user) {
            TenantContext.set(TenantContext.forUser(user.getPrincipal().orgId(), user.getPrincipal().userId()));
        }
        try {
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }
}
