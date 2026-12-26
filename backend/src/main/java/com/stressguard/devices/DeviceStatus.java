package com.stressguard.devices;

public enum DeviceStatus {
    ACTIVE,
    /** A revoked device can send nothing any more. Its old data stays, labelled as before. */
    REVOKED
}
