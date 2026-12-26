package com.stressguard.biometrics;

import com.stressguard.biometrics.BiometricDtos.BatchResult;
import com.stressguard.biometrics.BiometricDtos.BiometricBatchRequest;
import com.stressguard.biometrics.BiometricDtos.BiometricResponse;
import com.stressguard.biometrics.BiometricDtos.DailySummaryResponse;
import com.stressguard.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Your own biometric summaries. There is no way to ask for another person's: the id of the person is never a parameter. */
@RestController
@RequestMapping("/api/v1/biometrics")
@Tag(name = "Biometrics")
public class BiometricController {

    private final BiometricService service;

    public BiometricController(BiometricService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('BIOMETRIC_WRITE_OWN')")
    @Operation(summary = "Send up to 1000 summaries of your own data",
            description = "Needs your consent for BIOMETRIC_PROCESSING. All or nothing. Every record names its source "
                    + "(MEASURED, USER_ENTERED, SIMULATED, UNAVAILABLE). A window that was stored before is skipped and counted "
                    + "as a duplicate. Answers 201 when something new was stored, otherwise 200.")
    public ResponseEntity<BatchResult> ingest(@Valid @RequestBody BiometricBatchRequest request) {
        BatchResult result = service.ingest(request);
        return ResponseEntity.status(result.accepted() > 0 ? HttpStatus.CREATED : HttpStatus.OK).body(result);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('BIOMETRIC_READ_OWN')")
    @Operation(summary = "List your own summaries, newest first",
            description = "Filters: from (inclusive) and to (exclusive) as ISO-8601 instants, source, deviceId. "
                    + "Every item carries its source: show it next to the value.")
    public PageResponse<BiometricResponse> list(@RequestParam(required = false) Instant from,
                                                @RequestParam(required = false) Instant to,
                                                @RequestParam(required = false) BiometricSource source,
                                                @RequestParam(required = false) UUID deviceId,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return service.list(from, to, source, deviceId, page, size);
    }

    @GetMapping("/daily")
    @PreAuthorize("hasAuthority('BIOMETRIC_READ_OWN')")
    @Operation(summary = "Your daily summaries of days whose raw summaries have expired, newest first",
            description = "Filters: from and to (inclusive dates, UTC), source.")
    public PageResponse<DailySummaryResponse> daily(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                    @RequestParam(required = false) BiometricSource source,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        return service.daily(from, to, source, page, size);
    }
}
