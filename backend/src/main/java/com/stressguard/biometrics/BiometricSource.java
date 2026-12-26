package com.stressguard.biometrics;

/**
 * Where a record comes from. Clients must always show this label next to the value: a simulated or typed-in
 * number must never look like a measurement.
 */
public enum BiometricSource {

    /** Read by a real device (a band, a watch, a phone sensor). */
    MEASURED,

    /** Typed in by the person themselves. */
    USER_ENTERED,

    /** Produced by a SIMULATOR device for demos and tests. Left out of any analysis unless asked for. */
    SIMULATED,

    /** A recorded gap: the device could not measure in this window. It carries no values. */
    UNAVAILABLE
}
