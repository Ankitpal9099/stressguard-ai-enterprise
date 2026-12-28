package com.stressguard.checkin;

import com.stressguard.checkin.CheckinDtos.CheckinRequest;
import com.stressguard.checkin.CheckinDtos.CheckinResponse;
import com.stressguard.checkin.CheckinDtos.Saved;
import com.stressguard.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Your own daily sleep and mood check-ins. There is no way to ask for another person's: the id of the person is never a parameter. */
@RestController
@RequestMapping("/api/v1/checkins")
@Tag(name = "Check-in")
public class CheckinController {

    private final CheckinService service;

    public CheckinController(CheckinService service) {
        this.service = service;
    }

    @PutMapping("/{day}")
    @PreAuthorize("hasAuthority('CHECKIN_WRITE_OWN')")
    @Operation(summary = "Save your sleep and mood note for one day (replaces that day)",
            description = "Needs your consent for WELLNESS_CHECKIN. day is a date (YYYY-MM-DD, your own calendar day): not later than "
                    + "tomorrow (UTC) and not older than 366 days. At least one of sleepHours (0 to 24, the night that ended on that day), "
                    + "sleepQuality (1 very poor to 5 very good) and mood (1 very low to 5 very good) must be sent. A value that is left "
                    + "out is removed from that day. These are numbers you typed in (source USER_ENTERED): not a measurement, not a "
                    + "diagnosis, and not used by the stress analysis. Answers 201 for a new day and 200 when it replaced an earlier note.")
    public ResponseEntity<CheckinResponse> save(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                                                @Valid @RequestBody CheckinRequest request) {
        Saved saved = service.save(day, request);
        return ResponseEntity.status(saved.created() ? HttpStatus.CREATED : HttpStatus.OK).body(saved.checkin());
    }

    @GetMapping
    @PreAuthorize("hasAuthority('CHECKIN_READ_OWN')")
    @Operation(summary = "List your own check-ins, newest day first",
            description = "Filters: from and to (inclusive dates). Needs no consent: you can always read what is kept about you. "
                    + "Every item carries its source: show it next to the values.")
    public PageResponse<CheckinResponse> list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return service.list(from, to, page, size);
    }

    @DeleteMapping("/{day}")
    @PreAuthorize("hasAuthority('CHECKIN_DELETE_OWN')")
    @Operation(summary = "Delete your note for one day",
            description = "Cannot be undone. Needs no consent. Answers 204, or 404 when there is no note for that day.")
    public ResponseEntity<Void> delete(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        service.delete(day);
        return ResponseEntity.noContent().build();
    }
}
