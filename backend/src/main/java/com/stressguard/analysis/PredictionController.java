package com.stressguard.analysis;

import com.stressguard.analysis.AnalysisDtos.DeleteResult;
import com.stressguard.analysis.AnalysisDtos.PredictionResponse;
import com.stressguard.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Your own stored analysis results. Nobody else can read them: not an administrator, not HR, not a manager. */
@RestController
@RequestMapping("/api/v1/predictions")
@Tag(name = "Analysis")
public class PredictionController {

    private final PredictionService service;

    public PredictionController(PredictionService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PREDICTION_READ_OWN')")
    @Operation(summary = "List your own stored results, newest first",
            description = "Filters: from (inclusive) and to (exclusive) as ISO-8601 instants, on the start of the analysed window. "
                    + "Every item names its data basis (MEASURED, USER_ENTERED, SIMULATED or MIXED) and the model card it came from: show both next to the number.")
    public PageResponse<PredictionResponse> list(@RequestParam(required = false) Instant from,
                                                 @RequestParam(required = false) Instant to,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return service.list(from, to, page, size);
    }

    @DeleteMapping
    @PreAuthorize("hasAuthority('PREDICTION_DELETE_OWN')")
    @Operation(summary = "Delete all your own stored results",
            description = "Cannot be undone. Your biometric summaries are not touched.")
    public DeleteResult deleteAll() {
        return service.deleteAll();
    }
}
