package com.stressguard.auth;

import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.security.AuthenticatedUser;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues short-lived access tokens (JWT, HS256). The token only identifies a person and their organisation;
 * the role and the permissions are read from the database on every request, so a change applies at once.
 */
@Service
public class JwtService {

    public record AccessToken(String value, long expiresInSeconds) {
    }

    private final JwtEncoder encoder;
    private final StressGuardProperties.Security settings;

    public JwtService(JwtEncoder encoder, StressGuardProperties properties) {
        this.encoder = encoder;
        this.settings = properties.security();
    }

    public AccessToken issue(AuthenticatedUser user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(settings.issuer())
                .subject(user.userId().toString())
                .claim("org", user.orgId().toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plus(settings.accessTtl()))
                .build();
        String value = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new AccessToken(value, settings.accessTtl().toSeconds());
    }
}
