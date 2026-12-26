package com.stressguard.devices;

/** What kind of thing sends the data. SIMULATOR is for demos: its data is always labelled SIMULATED. */
public enum DeviceType {
    BLE_HEART_RATE_BAND,
    SMARTWATCH,
    SMARTPHONE,
    SIMULATOR
}
