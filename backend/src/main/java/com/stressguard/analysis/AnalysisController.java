package com.stressguard.analysis;

import com.stressguard.analysis.AnalysisDtos.AnalysisRequest;
import com.stressguard.analysis.AnalysisDtos.AnalysisResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Runs the analysis of your own summaries. There is no way to analyse another person: the person is never a parameter. */
@RestController
@RequestMapping("/api/v1/analyses")
@Tag(name = "Analysis")
public class AnalysisController {

    private final AnalysisService service;

    public AnalysisController(AnalysisService service) {
        this.service = service;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ANALYSIS_RUN_OWN')")
    @Operation(summary = "Analyse your own recent summaries",
            description = "Needs your consent for BIOMETRIC_PROCESSING and for STRESS_ANALYSIS. Sends only the signals of your own summaries "
                    + "(no names, no ids) to the analysis service over an encrypted connection and keeps the result. "
                    + "The body is optional: basis MEASURED (default; real readings and values you typed in) or SIMULATED (demo readings; the two "
                    + "are never mixed), and asOf, the moment to analyse (default: now). Answers 201 when a result was stored, 200 when there was "
                    + "not enough data (status INSUFFICIENT_DATA: nothing is estimated and nothing is stored). 503 when the analysis service is not "
                    + "set up or cannot be reached, 502 when its answer cannot be used: in both cases nothing is stored. "
                    + "The result is a wellness indicator relative to your own usual resting state. It is NOT a medical measurement or a diagnosis.")
    public ResponseEntity<AnalysisResponse> analyse(@RequestBody(required = false) AnalysisRequest request) {
        AnalysisResponse response = service.run(request);
        return ResponseEntity.status("OK".equals(response.status()) ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }
}
