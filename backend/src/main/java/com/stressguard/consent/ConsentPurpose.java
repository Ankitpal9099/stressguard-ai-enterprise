package com.stressguard.consent;

/** What a person can agree to. Each purpose is decided separately, and each can be withdrawn at any time. */
public enum ConsentPurpose {

    /** The service may store and process the person's own biometric summaries. Without it nothing is accepted. */
    BIOMETRIC_PROCESSING,

    /** The person's data may count in group statistics (never shown on its own). Used from Phase 7 on. */
    AGGREGATE_SHARING,

    /**
     * The person's own summaries may be sent to the analysis service (the AI engine) and the result stored. A separate
     * decision from BIOMETRIC_PROCESSING: a person may let the service keep their data without having it analysed.
     */
    STRESS_ANALYSIS,

    /**
     * The service may keep the person's own daily sleep and mood notes (typed in by the person, source USER_ENTERED).
     * A separate decision from the others: it covers nothing that a device measures and nothing that is analysed.
     */
    WELLNESS_CHECKIN
}
