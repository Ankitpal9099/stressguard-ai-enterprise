package com.stressguard.consent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class ConsentDtos {

    private ConsentDtos() {
    }

    /** granted must be true or false; leaving it out is an error, not "false". */
    public record ConsentRequest(
            @NotNull Boolean granted,
            /** The version of the privacy notice the person was shown. It must be the current one. */
            @NotBlank @Size(max = 32) String policyVersion) {
    }

    /**
     * The state of one purpose. {@code granted} is the EFFECTIVE state: a consent given for an older version of the
     * privacy notice no longer counts, and {@code renewalNeeded} then says so. {@code decidedAt} is empty when the
     * person never decided.
     */
    public record ConsentResponse(
            ConsentPurpose purpose,
            boolean granted,
            boolean renewalNeeded,
            String policyVersion,
            Instant decidedAt) {
    }

    /** One entry for every purpose, so a client can show all switches without knowing the list in advance. */
    public record ConsentOverview(List<ConsentResponse> items, String currentPolicyVersion) {
    }
}
