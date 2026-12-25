package com.stressguard.shared.security;

import com.stressguard.shared.error.ApiException;
import java.util.Locale;

/**
 * E-mail addresses are stored in lower case, and the database checks that. Only plain ASCII addresses are
 * accepted for now: lower-casing other scripts depends on the database locale and could break that check.
 */
public final class Emails {

    private Emails() {
    }

    public static String normalize(String email) {
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        if (!normalized.chars().allMatch(c -> c > 32 && c < 127)) {
            throw ApiException.badRequest("INVALID_EMAIL", "Only plain ASCII e-mail addresses are supported for now");
        }
        return normalized;
    }
}
