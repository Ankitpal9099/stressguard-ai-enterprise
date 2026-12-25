package com.stressguard.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stressguard.shared.error.ApiException;
import org.junit.jupiter.api.Test;

class PasswordServiceTest {

    private final PasswordService passwords = new PasswordService();

    @Test
    void hashIsArgon2idWithOwaspMinimumCostAndRandomSalt() {
        String first = passwords.hash("Correct-Horse-Battery-9");
        String second = passwords.hash("Correct-Horse-Battery-9");

        assertThat(first).startsWith("$argon2id$v=19$m=19456,t=2,p=1$");
        assertThat(first).isNotEqualTo(second); // a new random salt every time
        assertThat(first).doesNotContain("Correct-Horse");
        assertThat(first.length()).isLessThanOrEqualTo(255); // fits the column
    }

    @Test
    void rightPasswordMatchesAndWrongOnesDoNot() {
        String hash = passwords.hash("Correct-Horse-Battery-9");

        assertThat(passwords.matches("Correct-Horse-Battery-9", hash)).isTrue();
        assertThat(passwords.matches("Correct-Horse-Battery-8", hash)).isFalse();
        assertThat(passwords.matches("", hash)).isFalse();
        assertThat(passwords.matches("anything", null)).isFalse();
    }

    @Test
    void policyAcceptsLongPhrasesAndRefusesShortOrGuessableOnes() {
        assertThatCode(() -> passwords.requireStrong("Correct-Horse-Battery-9", "a@example.test")).doesNotThrowAnyException();
        assertThatCode(() -> passwords.requireStrong("just a long sentence with spaces", null)).doesNotThrowAnyException();

        assertWeak("short1!");
        assertWeak("aaaaaaaaaaaaaaaa"); // long but a single repeated character
        assertWeak("x".repeat(PasswordService.MAX_LENGTH + 1)); // upper bound, so hashing cost cannot be abused
        assertThatThrownBy(() -> passwords.requireStrong("alice.example@example.test", "alice.example@example.test"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> passwords.requireStrong("my-alice.example-password", "alice.example@example.test"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void decoyCheckNeverThrows() {
        assertThatCode(() -> passwords.spendTime("whatever")).doesNotThrowAnyException();
    }

    private void assertWeak(String password) {
        assertThatThrownBy(() -> passwords.requireStrong(password, "a@example.test"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("WEAK_PASSWORD"));
    }
}
