package com.stressguard.devices;

import com.stressguard.devices.DeviceDtos.DeviceRenameRequest;
import com.stressguard.devices.DeviceDtos.DeviceRequest;
import com.stressguard.devices.DeviceDtos.DeviceResponse;
import com.stressguard.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/devices")
@Tag(name = "Devices")
public class DeviceController {

    private final DeviceService service;

    public DeviceController(DeviceService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('DEVICE_MANAGE_OWN')")
    @Operation(summary = "Register one of your devices",
            description = "A SIMULATOR device is for demos: everything it sends is stored as SIMULATED.")
    public DeviceResponse register(@Valid @RequestBody DeviceRequest request) {
        return service.register(request);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('DEVICE_MANAGE_OWN')")
    @Operation(summary = "List your devices, newest first")
    public PageResponse<DeviceResponse> list(@RequestParam(required = false) DeviceStatus status,
                                             @RequestParam(required = false) DeviceType type,
                                             @RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        return service.list(status, type, page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('DEVICE_MANAGE_OWN')")
    @Operation(summary = "One of your devices")
    public DeviceResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('DEVICE_MANAGE_OWN')")
    @Operation(summary = "Rename one of your devices")
    public DeviceResponse rename(@PathVariable UUID id, @Valid @RequestBody DeviceRenameRequest request) {
        return service.rename(id, request);
    }

    @PostMapping("/{id}/revoke")
    @PreAuthorize("hasAuthority('DEVICE_MANAGE_OWN')")
    @Operation(summary = "Revoke a device so that it can send nothing any more")
    public DeviceResponse revoke(@PathVariable UUID id) {
        return service.revoke(id);
    }
}
