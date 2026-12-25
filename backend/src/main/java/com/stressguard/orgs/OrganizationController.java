package com.stressguard.orgs;

import com.stressguard.orgs.OrgDtos.OrganizationResponse;
import com.stressguard.orgs.OrgDtos.RenameOrganizationRequest;
import com.stressguard.shared.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Organisations")
public class OrganizationController {

    private final OrganizationService service;
    private final PlatformOrganizationService platform;

    public OrganizationController(OrganizationService service, PlatformOrganizationService platform) {
        this.service = service;
        this.platform = platform;
    }

    @GetMapping("/organizations/current")
    @PreAuthorize("hasAuthority('ORG_READ')")
    @Operation(summary = "Your own organisation")
    public OrganizationResponse current() {
        return service.current();
    }

    @PatchMapping("/organizations/current")
    @PreAuthorize("hasAuthority('ORG_UPDATE')")
    @Operation(summary = "Rename your organisation")
    public OrganizationResponse rename(@Valid @RequestBody RenameOrganizationRequest request) {
        return service.rename(request.name());
    }

    @GetMapping("/platform/organizations")
    @PreAuthorize("hasAuthority('ORG_LIST_ALL')")
    @Operation(summary = "Every organisation on the platform (Super Admin)")
    public PageResponse<OrganizationResponse> listAll(@RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return platform.list(page, size);
    }

    @GetMapping("/platform/organizations/{id}")
    @PreAuthorize("hasAuthority('ORG_LIST_ALL')")
    @Operation(summary = "One organisation (Super Admin)")
    public OrganizationResponse getOne(@PathVariable UUID id) {
        return platform.get(id);
    }

    @PostMapping("/platform/organizations/{id}/suspend")
    @PreAuthorize("hasAuthority('ORG_SUSPEND')")
    @Operation(summary = "Suspend an organisation: nobody in it can sign in or use a token (Super Admin)")
    public OrganizationResponse suspend(@PathVariable UUID id) {
        return platform.suspend(id);
    }

    @PostMapping("/platform/organizations/{id}/reactivate")
    @PreAuthorize("hasAuthority('ORG_SUSPEND')")
    @Operation(summary = "Reactivate a suspended organisation (Super Admin)")
    public OrganizationResponse reactivate(@PathVariable UUID id) {
        return platform.reactivate(id);
    }
}
