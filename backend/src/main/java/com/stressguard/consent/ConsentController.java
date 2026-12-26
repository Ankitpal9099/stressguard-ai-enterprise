package com.stressguard.consent;

import com.stressguard.consent.ConsentDtos.ConsentOverview;
import com.stressguard.consent.ConsentDtos.ConsentRequest;
import com.stressguard.consent.ConsentDtos.ConsentResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/consents")
@Tag(name = "Consent")
public class ConsentController {

    private final ConsentService service;

    public ConsentController(ConsentService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('CONSENT_MANAGE_OWN')")
    @Operation(summary = "Your consent decisions, one entry per purpose")
    public ConsentOverview overview() {
        return service.overview();
    }

    @PutMapping("/{purpose}")
    @PreAuthorize("hasAuthority('CONSENT_MANAGE_OWN')")
    @Operation(summary = "Give or withdraw your consent for one purpose",
            description = "Appends a decision to your consent history. Repeating the current decision changes nothing.")
    public ConsentResponse decide(@PathVariable ConsentPurpose purpose, @Valid @RequestBody ConsentRequest request) {
        return service.decide(purpose, request);
    }
}
