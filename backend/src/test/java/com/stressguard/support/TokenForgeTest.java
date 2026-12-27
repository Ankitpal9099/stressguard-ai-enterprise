package com.stressguard.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Base64;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The test helper itself: a "broken" signature must always decode to different bytes (no database, no Spring). */
class TokenForgeTest {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    @Test
    void aBrokenSignatureAlwaysDecodesToDifferentBytes() {
        Random random = new Random(42); // fixed seed: the same 2,000 signatures every run
        for (int i = 0; i < 2_000; i++) {
            byte[] signature = new byte[32]; // HS256 is 32 bytes = 43 base64url characters
            random.nextBytes(signature);
            String token = "header.payload." + ENCODER.encodeToString(signature);

            String broken = TokenForge.withBrokenSignature(token);

            assertThat(broken).as("the token text changed").isNotEqualTo(token);
            assertThat(broken.length()).as("same length").isEqualTo(token.length());
            byte[] decoded = DECODER.decode(broken.substring(broken.lastIndexOf('.') + 1));
            assertThat(Arrays.equals(decoded, signature))
                    .as("signature %d decodes to the same 32 bytes after the change: %s", i, token)
                    .isFalse();
        }
    }
}
