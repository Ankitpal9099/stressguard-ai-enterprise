package com.stressguard.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.stressguard.support.Api;
import com.stressguard.support.IntegrationTest;
import com.stressguard.support.TokenForge;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;

/** Every way of presenting a bad access token. All of them must end in 401 on a protected endpoint. */
class TokenAttackTest extends IntegrationTest {

    private static final String PROTECTED = "/api/v1/auth/me";

    private void assertRejected(String label, String token) {
        Api.Res r = api.get(PROTECTED, token);
        assertThat(r.status()).as(label).isEqualTo(401);
        assertThat(r.code()).as(label).isEqualTo("UNAUTHORIZED");
        assertThat(r.raw()).as(label + " must not explain why").doesNotContain("signature").doesNotContain("expired").doesNotContain("Jwt");
    }

    @Test
    void theGoodTokenWorksAsABaseline() {
        Account a = registerIndividual("Baseline");
        assertThat(api.get(PROTECTED, a.access()).status()).isEqualTo(200);
    }

    @Test
    void noTokenAndNonsenseTokensAreRefused() {
        assertRejected("no token", null);
        assertRejected("empty", "");
        assertRejected("one word", "abc");
        assertRejected("two parts", "abc.def");
        assertRejected("three empty parts", "..");
        assertRejected("sql in token", "' OR '1'='1");
    }

    @Test
    void anExpiredTokenIsRefused() {
        Account a = registerIndividual("Expired");
        Instant longAgo = Instant.now().minus(30, ChronoUnit.MINUTES);
        String expired = TokenForge.signed(JWT_SECRET, MacAlgorithm.HS256, "stressguard", a.userId(), a.orgId(),
                longAgo, longAgo.plus(15, ChronoUnit.MINUTES));
        assertRejected("expired 15 minutes ago", expired);

        // control: the same forgery that has not expired is accepted, so the test really tests the expiry
        Instant now = Instant.now();
        String valid = TokenForge.signed(JWT_SECRET, MacAlgorithm.HS256, "stressguard", a.userId(), a.orgId(),
                now, now.plus(15, ChronoUnit.MINUTES));
        assertThat(api.get(PROTECTED, valid).status()).as("control: not expired").isEqualTo(200);
    }

    @Test
    void aTamperedSignatureIsRefused() {
        Account a = registerIndividual("Tamper");
        assertRejected("first signature character changed", TokenForge.withBrokenSignature(a.access()));
    }

    @Test
    void aSwappedPayloadWithTheOldSignatureIsRefused() {
        Account victim = registerIndividual("Victim");
        Account attacker = registerIndividual("Attacker");
        assertRejected("payload of the victim, signature of the attacker",
                TokenForge.withSwappedPayload(attacker.access(), victim.userId(), victim.orgId()));
    }

    @Test
    void aTokenSignedWithAnotherSecretIsRefused() {
        Account a = registerIndividual("Wrong Secret");
        Instant now = Instant.now();
        String forged = TokenForge.signed("another-secret-another-secret-123456", MacAlgorithm.HS256, "stressguard",
                a.userId(), a.orgId(), now, now.plus(15, ChronoUnit.MINUTES));
        assertRejected("wrong secret", forged);
    }

    @Test
    void aTokenWithNoSignatureAndAlgNoneIsRefused() {
        Account a = registerIndividual("None");
        assertRejected("alg none", TokenForge.unsigned(a.userId(), a.orgId()));
    }

    @Test
    void aTokenSignedWithTheRealSecretButAnotherAlgorithmIsRefused() {
        Account a = registerIndividual("Confusion");
        assertRejected("HS512 with the real secret", TokenForge.handSigned(JWT_SECRET, "HS512", "HmacSHA512", a.userId(), a.orgId()));
        assertRejected("HS384 with the real secret", TokenForge.handSigned(JWT_SECRET, "HS384", "HmacSHA384", a.userId(), a.orgId()));
        // control: hand signing with HS256 produces an accepted token, so the helper itself is correct
        assertThat(api.get(PROTECTED, TokenForge.handSigned(JWT_SECRET, "HS256", "HmacSHA256", a.userId(), a.orgId())).status())
                .as("control: hand-made HS256").isEqualTo(200);
    }

    @Test
    void aTokenFromAnotherIssuerIsRefused() {
        Account a = registerIndividual("Issuer");
        Instant now = Instant.now();
        assertRejected("other issuer", TokenForge.signed(JWT_SECRET, MacAlgorithm.HS256, "someone-else", a.userId(), a.orgId(),
                now, now.plus(15, ChronoUnit.MINUTES)));
    }

    @Test
    void aProperlySignedTokenForAPersonWhoDoesNotExistIsRefused() {
        Account a = registerIndividual("Ghost");
        Instant now = Instant.now();
        assertRejected("unknown user", TokenForge.signed(JWT_SECRET, MacAlgorithm.HS256, "stressguard", UUID.randomUUID(), a.orgId(),
                now, now.plus(15, ChronoUnit.MINUTES)));
    }

    @Test
    void aProperlySignedTokenWithTheWrongOrganisationIsRefused() {
        Account a = registerIndividual("Mismatch A");
        Account b = registerIndividual("Mismatch B");
        Instant now = Instant.now();
        assertRejected("real user, other organisation", TokenForge.signed(JWT_SECRET, MacAlgorithm.HS256, "stressguard",
                a.userId(), b.orgId(), now, now.plus(15, ChronoUnit.MINUTES)));
    }

    @Test
    void theTokenDoesNotCarryTheRoleSoItCannotBeEditedIntoOne() {
        Account a = registerIndividual("No Role Claim");
        String payload = new String(java.util.Base64.getUrlDecoder().decode(a.access().split("\\.")[1]), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(payload).contains("\"org\"", "\"sub\"", "\"jti\"").doesNotContain("role").doesNotContain("permission")
                .doesNotContain("email").doesNotContain(a.email());
    }
}
