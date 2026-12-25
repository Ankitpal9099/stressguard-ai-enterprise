package com.stressguard.auth;

import com.stressguard.shared.error.ApiException;
import java.util.Locale;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Passwords are stored as Argon2id hashes with the OWASP-recommended minimum cost (19 MiB memory, 2 passes,
 * 1 lane) and a random salt per password. The policy follows NIST SP 800-63B: length matters, composition
 * rules do not.
 */
@Service
public class PasswordService {

    static final int MIN_LENGTH = 12;
    static final int MAX_LENGTH = 128;

    private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);

    /** A hash of a random value, used to spend the same time when the e-mail is unknown. */
    private final String decoyHash = encoder.encode(java.util.UUID.randomUUID().toString());

    public String hash(String password) {
        return encoder.encode(password);
    }

    public boolean matches(String password, String hash) {
        return hash != null && encoder.matches(password, hash);
    }

    /** Spends about as much time as a real check, so response time does not reveal whether an e-mail exists. */
    public void spendTime(String password) {
        encoder.matches(password, decoyHash);
    }

    public void requireStrong(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw ApiException.badRequest("WEAK_PASSWORD", "The password must have at least " + MIN_LENGTH + " characters");
        }
        if (password.length() > MAX_LENGTH) {
            throw ApiException.badRequest("WEAK_PASSWORD", "The password may have at most " + MAX_LENGTH + " characters");
        }
        if (email != null) {
            String lowered = password.toLowerCase(Locale.ROOT);
            String local = email.toLowerCase(Locale.ROOT).split("@")[0];
            if (lowered.equals(email.toLowerCase(Locale.ROOT)) || (local.length() >= 6 && lowered.contains(local))) {
                throw ApiException.badRequest("WEAK_PASSWORD", "The password must not contain your e-mail address");
            }
        }
        if (password.chars().distinct().count() < 5) {
            throw ApiException.badRequest("WEAK_PASSWORD", "The password is too repetitive");
        }
    }
}
