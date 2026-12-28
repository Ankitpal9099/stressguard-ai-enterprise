package com.stressguard.checkin;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import tools.jackson.databind.annotation.JsonDeserialize;

/** Request and response shapes of the daily sleep and mood check-in. */
public final class CheckinDtos {

    /** What every check-in says about itself: the person typed it in. There is no other source. */
    public static final String SOURCE = "USER_ENTERED";

    private CheckinDtos() {
    }

    /**
     * What the person noted for one day. All three are optional, but at least one must be there. Saving a day again
     * REPLACES that day: a value that is left out is removed, not kept. The person and the organisation are never
     * taken from the request.
     *
     * <p>sleepHours is the night that ENDED on that day. sleepQuality: 1 very poor, 2 poor, 3 fair, 4 good, 5 very good.
     * mood: 1 very low, 2 low, 3 okay, 4 good, 5 very good. These are the person's own words as numbers; they are not a
     * measurement and not a diagnosis.
     */
    public record CheckinRequest(
            @DecimalMin("0") @DecimalMax("24") @Digits(integer = 2, fraction = 2) BigDecimal sleepHours,
            @JsonDeserialize(using = WholeNumber.class) @Min(1) @Max(5) Integer sleepQuality,
            @JsonDeserialize(using = WholeNumber.class) @Min(1) @Max(5) Integer mood) {

        boolean isEmpty() {
            return sleepHours == null && sleepQuality == null && mood == null;
        }
    }

    /** One saved day. {@code source} is always USER_ENTERED: show it next to the values. */
    public record CheckinResponse(
            LocalDate day,
            BigDecimal sleepHours,
            Integer sleepQuality,
            Integer mood,
            String source,
            Instant createdAt,
            Instant updatedAt) {
    }

    /** The saved day and whether it was new (answered 201) or replaced an earlier note for the same day (answered 200). */
    public record Saved(CheckinResponse checkin, boolean created) {
    }
}
