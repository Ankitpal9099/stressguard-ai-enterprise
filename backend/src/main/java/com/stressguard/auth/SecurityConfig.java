package com.stressguard.auth;

import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.web.ClientAddressFilter;
import com.stressguard.shared.web.FixedWindowRateLimiter;
import com.stressguard.shared.web.RequestIdFilter;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * The rules of the whole API: stateless bearer tokens, everything closed except sign-in and the health check,
 * and the order of the filters (rate limit, token check, tenant context).
 *
 * <p>CSRF protection is switched off on purpose: there are no cookies or sessions, the token travels in the
 * Authorization header, which a foreign web page cannot make a browser add.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, JwtDecoder decoder, UserJwtConverter converter,
                                    SecurityErrorHandlers errors, StressGuardProperties properties,
                                    @Value("${springdoc.api-docs.enabled:true}") boolean docsEnabled) throws Exception {
        FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(
                properties.security().authRequestsPerMinute(), 60_000, System::currentTimeMillis);
        FixedWindowRateLimiter personLimiter = new FixedWindowRateLimiter(
                properties.security().apiRequestsPerMinute(), 60_000, System::currentTimeMillis);
        FixedWindowRateLimiter sensitiveLimiter = new FixedWindowRateLimiter(
                properties.security().sensitiveRequestsPer10Minutes(), 600_000, System::currentTimeMillis);

        http.csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> {
                    a.requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                            "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/auth/activate").permitAll();
                    a.requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll();
                    if (docsEnabled) {
                        // switched off with STRESSGUARD_API_DOCS_ENABLED=false: then these paths need a login like the rest
                        a.requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll();
                    }
                    a.anyRequest().authenticated();
                })
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.decoder(decoder).jwtAuthenticationConverter(converter))
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors))
                .exceptionHandling(e -> e.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .headers(h -> h.referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .addFilterBefore(new RateLimitFilter(limiter, errors), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new PersonRateLimitFilter(personLimiter, sensitiveLimiter, errors), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new TenantContextFilter(), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /** No origin is allowed unless listed in stressguard.cors.allowed-origins. Tokens are never sent as cookies. */
    @Bean
    CorsConfigurationSource corsConfigurationSource(StressGuardProperties properties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(properties.cors().allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", RequestIdFilter.HEADER));
        // a page on another address can read only the headers listed here; Content-Disposition carries the name of the data download
        config.setExposedHeaders(List.of(RequestIdFilter.HEADER, "Retry-After", "Content-Disposition"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /**
     * Second filter: replaces the address the application reads with the real client's, but only as far as the
     * operator said how many proxies there are (default 0 = trust no header). Runs before the security chain, so the
     * sign-in limit, the audit log and the stored sessions all see the same address.
     */
    @Bean
    FilterRegistrationBean<ClientAddressFilter> clientAddressFilter(StressGuardProperties properties) {
        FilterRegistrationBean<ClientAddressFilter> registration =
                new FilterRegistrationBean<>(new ClientAddressFilter(properties.security().trustedProxyHops()));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }

    /** First filter of all, so even a rate-limited or unauthenticated answer carries a request id. */
    @Bean
    FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(new RequestIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
