package com.stressguard.devices;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class DeviceDtos {

    private DeviceDtos() {
    }

    public record DeviceRequest(
            @NotBlank @Size(max = 80) String name,
            @NotNull DeviceType deviceType,
            @Size(max = 80) String manufacturer,
            @Size(max = 80) String model) {
    }

    public record DeviceRenameRequest(@NotBlank @Size(max = 80) String name) {
    }

    /** {@code simulated} is true for a SIMULATOR: whatever it sends is demo data and must be shown as such. */
    public record DeviceResponse(
            UUID id,
            String name,
            DeviceType deviceType,
            String manufacturer,
            String model,
            DeviceStatus status,
            boolean simulated,
            Instant lastSeenAt,
            Instant createdAt,
            Instant revokedAt) {

        static DeviceResponse of(DeviceStore.Row r) {
            return new DeviceResponse(r.id(), r.name(), r.type(), r.manufacturer(), r.model(), r.status(),
                    r.type() == DeviceType.SIMULATOR, r.lastSeenAt(), r.createdAt(), r.revokedAt());
        }
    }
}
