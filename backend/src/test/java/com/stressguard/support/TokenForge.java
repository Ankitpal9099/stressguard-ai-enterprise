package com.stressguard.support;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Builds good and bad access tokens, to prove that the bad ones are refused. */
public final class TokenForge {

    private TokenForge() {
    }

    public static String signed(String secret, MacAlgorithm algorithm, String issuer, UUID user, UUID org,
                                Instant issuedAt, Instant expiresAt) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(
                new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), algorithm.getName().replace("HS", "HmacSHA"))));
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer).subject(user.toString()).claim("org", org.toString())
                .id(UUID.randomUUID().toString()).issuedAt(issuedAt).expiresAt(expiresAt).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(algorithm).build(), claims)).getTokenValue();
    }

    /**
     * Signs by hand with the REAL secret but another algorithm (for example HS512), to prove the server accepts
     * only the one algorithm it issues ("algorithm confusion").
     */
    public static String handSigned(String secret, String jwsAlg, String javaMacAlg, UUID user, UUID org) {
        try {
            Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
            long now = Instant.now().getEpochSecond();
            String header = b64.encodeToString(("{\"alg\":\"" + jwsAlg + "\",\"typ\":\"JWT\"}").getBytes(StandardCharsets.UTF_8));
            String payload = b64.encodeToString(("{\"iss\":\"stressguard\",\"sub\":\"" + user + "\",\"org\":\"" + org
                    + "\",\"iat\":" + now + ",\"exp\":" + (now + 900) + "}").getBytes(StandardCharsets.UTF_8));
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance(javaMacAlg);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), javaMacAlg));
            String signature = b64.encodeToString(mac.doFinal((header + "." + payload).getBytes(StandardCharsets.UTF_8)));
            return header + "." + payload + "." + signature;
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A token with the right claims but "alg": "none" and no signature. */
    public static String unsigned(UUID user, UUID org) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long now = Instant.now().getEpochSecond();
        String payload = b64.encodeToString(("{\"iss\":\"stressguard\",\"sub\":\"" + user + "\",\"org\":\"" + org
                + "\",\"iat\":" + now + ",\"exp\":" + (now + 900) + "}").getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".";
    }

    /**
     * Changes one character of the signature part so that the decoded signature really is different.
     *
     * <p>It changes the FIRST character, not the last. An HS256 signature is 32 bytes = 256 bits, written as 43
     * base64url characters of 6 bits each (258 bits): the last character carries only 4 real bits and 2 unused ones.
     * Replacing the last character with 'A' or 'B' leaves the signature unchanged whenever the original last character
     * is one of A, B, C or D (1 token in 16), and the server then rightly accepts the token. An earlier version of this
     * helper did that and made {@code TokenAttackTest} fail about one run in sixteen (it failed once on GitHub).
     */
    public static String withBrokenSignature(String token) {
        int dot = token.lastIndexOf('.');
        char first = token.charAt(dot + 1);
        char replacement = first == 'A' ? 'B' : 'A';
        return token.substring(0, dot + 1) + replacement + token.substring(dot + 2);
    }

    /** Swaps the payload for another one but keeps the old signature. */
    public static String withSwappedPayload(String token, UUID otherUser, UUID otherOrg) {
        String[] parts = token.split("\\.");
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        long now = Instant.now().getEpochSecond();
        String payload = b64.encodeToString(("{\"iss\":\"stressguard\",\"sub\":\"" + otherUser + "\",\"org\":\"" + otherOrg
                + "\",\"iat\":" + now + ",\"exp\":" + (now + 900) + "}").getBytes(StandardCharsets.UTF_8));
        return parts[0] + "." + payload + "." + parts[2];
    }
}
