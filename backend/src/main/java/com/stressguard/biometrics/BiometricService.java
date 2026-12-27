package com.stressguard.biometrics;

import com.stressguard.audit.AuditService;
import com.stressguard.biometrics.BiometricDtos.BatchResult;
import com.stressguard.biometrics.BiometricDtos.BiometricBatchRequest;
import com.stressguard.biometrics.BiometricDtos.BiometricResponse;
import com.stressguard.biometrics.BiometricDtos.BiometricSample;
import com.stressguard.biometrics.BiometricDtos.DailySummaryResponse;
import com.stressguard.biometrics.BiometricDtos.OwnRecords;
import com.stressguard.consent.ConsentPurpose;
import com.stressguard.consent.ConsentService;
import com.stressguard.devices.DeviceService;
import com.stressguard.devices.DeviceService.DeviceRef;
import com.stressguard.devices.DeviceStatus;
import com.stressguard.devices.DeviceType;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.error.InvalidRequestException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.PageResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Receives and lists a person's own biometric summaries.
 *
 * <p>Order of checks on ingestion: sign-in and permission (controller) -> shape of the request (bean validation)
 * -> consent -> every rule below, all problems collected -> store. The whole request is one transaction: it is
 * stored completely or not at all.
 */
@Service
@Transactional
public class BiometricService {

    /** A device clock may run a little ahead. Anything further in the future is refused. */
    static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(5);
    static final int DEFAULT_WINDOW_SECONDS = 60;

    private final BiometricStore store;
    private final DeviceService devices;
    private final ConsentService consent;
    private final AuditService audit;
    private final StressGuardProperties properties;
    private final Clock clock;

    public BiometricService(BiometricStore store, DeviceService devices, ConsentService consent, AuditService audit,
                            StressGuardProperties properties, Clock clock) {
        this.store = store;
        this.devices = devices;
        this.consent = consent;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    public BatchResult ingest(BiometricBatchRequest request) {
        AuthenticatedUser me = CurrentUser.require();
        consent.requireGranted(ConsentPurpose.BIOMETRIC_PROCESSING);

        List<BiometricSample> samples = request.records();
        Map<UUID, DeviceRef> ownDevices = devices.ownDevices(samples.stream()
                .map(BiometricSample::deviceId).filter(java.util.Objects::nonNull).collect(Collectors.toSet()));
        validate(samples, ownDevices, me.userId());

        int accepted = 0;
        Set<UUID> usedDevices = new HashSet<>();
        Map<BiometricSource, Integer> bySource = new EnumMap<>(BiometricSource.class);
        for (BiometricSample sample : samples) {
            int window = sample.windowSeconds() == null ? DEFAULT_WINDOW_SECONDS : sample.windowSeconds();
            if (store.insertIfNew(me.orgId(), me.userId(), sample, window)) {
                accepted++;
                bySource.merge(sample.source(), 1, Integer::sum);
            }
            if (sample.deviceId() != null) {
                usedDevices.add(sample.deviceId());
            }
        }
        devices.markSeen(usedDevices);
        BatchResult result = new BatchResult(samples.size(), accepted, samples.size() - accepted);
        // counts only: the audit log never holds a measured value
        audit.event("BIOMETRIC_BATCH_RECEIVED")
                .detail("received", result.received()).detail("accepted", result.accepted())
                .detail("duplicates", result.duplicates()).detail("acceptedBySource", bySource.toString())
                .save();
        return result;
    }

    @Transactional(readOnly = true)
    public PageResponse<BiometricResponse> list(Instant from, Instant to, BiometricSource source, UUID deviceId, int page, int size) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw badRange("from", "must be before 'to'");
        }
        UUID me = CurrentUser.require().userId();
        Pageable pageable = PageResponse.pageable(page, size, Sort.unsorted());
        List<BiometricResponse> rows = store.page(me, from, to, source, deviceId, pageable.getPageSize(), pageable.getOffset());
        return PageResponse.of(new PageImpl<>(rows, pageable, store.count(me, from, to, source, deviceId)), r -> r);
    }

    @Transactional(readOnly = true)
    public PageResponse<DailySummaryResponse> daily(LocalDate from, LocalDate to, BiometricSource source, int page, int size) {
        if (from != null && to != null && from.isAfter(to)) {
            throw badRange("from", "must not be after 'to'");
        }
        UUID me = CurrentUser.require().userId();
        Pageable pageable = PageResponse.pageable(page, size, Sort.unsorted());
        List<DailySummaryResponse> rows = store.dailyPage(me, from, to, source, pageable.getPageSize(), pageable.getOffset());
        return PageResponse.of(new PageImpl<>(rows, pageable, store.dailyCount(me, from, to, source)), r -> r);
    }

    /**
     * The signed-in person's own summaries for the analysis, oldest first: at most {@code limit} of the NEWEST ones in
     * [from, to], of one data family (simulated or real, never both). There is no person parameter, so this is not a way
     * to read someone else's data, and the database policy filters the same way. The caller must have checked consent
     * and permission.
     */
    @Transactional(readOnly = true)
    public OwnRecords ownRecordsForAnalysis(Instant from, Instant to, boolean simulated, int limit) {
        UUID me = CurrentUser.require().userId();
        List<BiometricResponse> newestFirst = new java.util.ArrayList<>(store.newestOfFamily(me, from, to, simulated, limit + 1));
        boolean truncated = newestFirst.size() > limit;
        if (truncated) {
            newestFirst.remove(newestFirst.size() - 1); // the extra one is the oldest
        }
        java.util.Collections.reverse(newestFirst);
        return new OwnRecords(List.copyOf(newestFirst), truncated);
    }

    // ------------------------------------------------------------------------------------ the rules

    private void validate(List<BiometricSample> samples, Map<UUID, DeviceRef> ownDevices, UUID userId) {
        InvalidRequestException.Collector problems = new InvalidRequestException.Collector();
        Instant now = clock.instant();
        Instant latest = now.plus(FUTURE_TOLERANCE);
        Instant earliest = earliestAccepted(now);
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < samples.size(); i++) {
            BiometricSample s = samples.get(i);
            String at = "records[" + i + "]";
            if (s.recordedAt().isAfter(latest)) {
                problems.add(at + ".recordedAt", "is in the future");
            } else if (s.recordedAt().isBefore(earliest)) {
                problems.add(at + ".recordedAt", "is older than the retention period (earliest accepted: " + earliest + ")");
            }
            checkSourceRules(problems, at, s, ownDevices);
            if (!seen.add(s.deviceId() + "|" + s.recordedAt())) {
                problems.add(at, "appears twice in this request (same device and recordedAt)");
            }
        }

        // days that were already rolled up into a daily summary are closed: a late record would be counted twice
        if (problems.isEmpty()) {
            LocalDate first = samples.stream().map(s -> day(s.recordedAt())).min(LocalDate::compareTo).orElseThrow();
            LocalDate last = samples.stream().map(s -> day(s.recordedAt())).max(LocalDate::compareTo).orElseThrow();
            Set<String> closed = store.rolledUpDays(userId, first, last);
            if (!closed.isEmpty()) {
                for (int i = 0; i < samples.size(); i++) {
                    BiometricSample s = samples.get(i);
                    if (closed.contains(day(s.recordedAt()) + "|" + s.source())) {
                        problems.add("records[" + i + "].recordedAt", "belongs to a day that was already rolled up into a daily summary");
                    }
                }
            }
        }
        problems.throwIfAny();
    }

    private static void checkSourceRules(InvalidRequestException.Collector problems, String at, BiometricSample s,
                                         Map<UUID, DeviceRef> ownDevices) {
        switch (s.source()) {
            case MEASURED, SIMULATED -> {
                checkDevice(problems, at, s, ownDevices);
                if (s.qualityScore() == null) {
                    problems.add(at + ".qualityScore", "is required for " + s.source() + " records");
                }
                if (!s.hasValue()) {
                    problems.add(at, "needs at least one measured value");
                }
            }
            case USER_ENTERED -> {
                if (s.deviceId() != null) {
                    problems.add(at + ".deviceId", "must be empty for USER_ENTERED records");
                }
                if (!s.hasValue()) {
                    problems.add(at, "needs at least one value");
                }
            }
            case UNAVAILABLE -> {
                if (s.hasValue() || s.qualityScore() != null) {
                    problems.add(at, "a gap (UNAVAILABLE) carries no values and no quality score");
                }
                if (s.deviceId() != null) {
                    checkDevice(problems, at, s, ownDevices);
                }
            }
        }
    }

    private static void checkDevice(InvalidRequestException.Collector problems, String at, BiometricSample s, Map<UUID, DeviceRef> ownDevices) {
        if (s.deviceId() == null) {
            problems.add(at + ".deviceId", "is required for " + s.source() + " records");
            return;
        }
        DeviceRef device = ownDevices.get(s.deviceId());
        if (device == null) {
            problems.add(at + ".deviceId", "is not one of your devices");
        } else if (device.status() == DeviceStatus.REVOKED) {
            problems.add(at + ".deviceId", "belongs to a revoked device");
        } else if (s.source() == BiometricSource.MEASURED && device.type() == DeviceType.SIMULATOR) {
            problems.add(at + ".source", "a SIMULATOR device can only send SIMULATED records, never MEASURED ones");
        } else if (s.source() == BiometricSource.SIMULATED && device.type() != DeviceType.SIMULATOR) {
            problems.add(at + ".source", "SIMULATED records need a SIMULATOR device");
        }
    }

    /** The oldest start time that is still accepted: the first moment of the first day that is not rolled up yet, plus a day of margin. */
    Instant earliestAccepted(Instant now) {
        Instant cutoffDay = now.minus(Duration.ofDays(properties.retention().rawDays()))
                .atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
        return cutoffDay.plus(Duration.ofDays(1));
    }

    private static LocalDate day(Instant instant) {
        return instant.atZone(ZoneOffset.UTC).toLocalDate();
    }

    private static InvalidRequestException badRange(String field, String message) {
        return new InvalidRequestException(List.of(Map.of("field", field, "message", message)));
    }
}
