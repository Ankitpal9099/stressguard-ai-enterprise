package com.stressguard.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/** Request and response shapes of the "my account and my data" module. */
public final class AccountDtos {

    /** The word the person must type, so that erasing is never an accident. */
    public static final String CONFIRMATION_WORD = "DELETE";

    private AccountDtos() {
    }

    /**
     * Erasing an account needs the current password again (a stolen access token alone is not enough) and the
     * word DELETE. The password is hidden in toString().
     */
    public record ErasureRequest(
            @NotBlank @Size(max = 128) String password,
            @NotBlank @Pattern(regexp = CONFIRMATION_WORD, message = "must be the word " + CONFIRMATION_WORD) String confirmation) {

        @Override
        public String toString() {
            return "ErasureRequest[****]";
        }
    }

    /**
     * What happened. {@code removed} holds only counts of rows, never a value. {@code stillKept} says in plain
     * words what an erasure does NOT remove, so nobody is told more than is true.
     */
    public record ErasureResponse(boolean erased, Map<String, Object> removed, List<String> stillKept) {
    }
}
