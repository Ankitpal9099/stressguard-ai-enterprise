package com.stressguard.devices;

import com.stressguard.audit.AuditService;
import com.stressguard.devices.DeviceDtos.DeviceRenameRequest;
import com.stressguard.devices.DeviceDtos.DeviceRequest;
import com.stressguard.devices.DeviceDtos.DeviceResponse;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.PageResponse;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A person's own devices. A device of someone else is never visible, not even to an administrator: asking for
 * one answers 404, the same as for an id that does not exist.
 */
@Service
@Transactional
public class DeviceService {

    /** What another module (the ingestion of biometric summaries) needs to know about a device. */
    public record DeviceRef(UUID id, DeviceType type, DeviceStatus status) {
    }

    private final DeviceStore store;
    private final AuditService audit;

    public DeviceService(DeviceStore store, AuditService audit) {
        this.store = store;
        this.audit = audit;
    }

    public DeviceResponse register(DeviceRequest request) {
        AuthenticatedUser me = CurrentUser.require();
        DeviceStore.Row row = store.insert(me.orgId(), me.userId(), request.name().strip(), request.deviceType(),
                blankToNull(request.manufacturer()), blankToNull(request.model()));
        audit.event("DEVICE_REGISTERED").entity("DEVICE", row.id()).detail("deviceType", row.type().name()).save();
        return DeviceResponse.of(row);
    }

    @Transactional(readOnly = true)
    public PageResponse<DeviceResponse> list(DeviceStatus status, DeviceType type, int page, int size) {
        UUID me = CurrentUser.require().userId();
        Pageable pageable = PageResponse.pageable(page, size, Sort.unsorted());
        List<DeviceStore.Row> rows = store.page(me, status, type, pageable.getPageSize(), pageable.getOffset());
        return PageResponse.of(new PageImpl<>(rows, pageable, store.count(me, status, type)), DeviceResponse::of);
    }

    @Transactional(readOnly = true)
    public DeviceResponse get(UUID id) {
        return DeviceResponse.of(load(id));
    }

    public DeviceResponse rename(UUID id, DeviceRenameRequest request) {
        UUID me = CurrentUser.require().userId();
        DeviceStore.Row existing = load(id);
        if (existing.status() == DeviceStatus.REVOKED) {
            throw new ApiException(HttpStatus.CONFLICT, "DEVICE_REVOKED", "A revoked device cannot be changed");
        }
        store.rename(id, me, request.name().strip());
        audit.event("DEVICE_RENAMED").entity("DEVICE", id).save();
        return DeviceResponse.of(load(id));
    }

    /** Idempotent: revoking a revoked device answers with the device as it is. */
    public DeviceResponse revoke(UUID id) {
        UUID me = CurrentUser.require().userId();
        load(id);
        if (store.revoke(id, me) == 1) {
            audit.event("DEVICE_REVOKED").entity("DEVICE", id).save();
        }
        return DeviceResponse.of(load(id));
    }

    // ---------------------------------------------------------------- for the biometrics module

    /** The signed-in person's own devices among the given ids. Ids that are not theirs are simply missing. */
    @Transactional(readOnly = true)
    public Map<UUID, DeviceRef> ownDevices(Collection<UUID> ids) {
        return store.findAll(ids, CurrentUser.require().userId()).stream()
                .collect(Collectors.toMap(DeviceStore.Row::id, r -> new DeviceRef(r.id(), r.type(), r.status())));
    }

    /** Remembers that these devices were heard from just now. */
    public void markSeen(Collection<UUID> ids) {
        store.markSeen(ids, CurrentUser.require().userId());
    }

    private DeviceStore.Row load(UUID id) {
        return store.find(id, CurrentUser.require().userId()).orElseThrow(() -> ApiException.notFound("Device"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
