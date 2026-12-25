package com.stressguard.orgs;

import com.stressguard.shared.security.OrgType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Request and response shapes of the organisation module. */
public final class OrgDtos {

    private OrgDtos() {
    }

    public record OrganizationResponse(UUID id, String name, String slug, OrgType type, OrgStatus status, Instant createdAt) {
        static OrganizationResponse of(Organization o) {
            return new OrganizationResponse(o.getId(), o.getName(), o.getSlug(), o.getType(), o.getStatus(), o.getCreatedAt());
        }
    }

    public record RenameOrganizationRequest(@NotBlank @Size(max = 200) String name) {
    }

    public record BranchRequest(@NotBlank @Size(max = 120) String name, @Size(max = 32) String code) {
    }

    public record BranchUpdateRequest(@NotBlank @Size(max = 120) String name, @Size(max = 32) String code, @NotNull Boolean active) {
    }

    public record BranchResponse(UUID id, String name, String code, boolean active, Instant createdAt) {
        static BranchResponse of(Branch b) {
            return new BranchResponse(b.getId(), b.getName(), b.getCode(), b.isActive(), b.getCreatedAt());
        }
    }

    public record DepartmentRequest(@NotBlank @Size(max = 120) String name, UUID branchId) {
    }

    public record DepartmentUpdateRequest(@NotBlank @Size(max = 120) String name, UUID branchId, @NotNull Boolean active) {
    }

    public record DepartmentResponse(UUID id, String name, UUID branchId, boolean active, Instant createdAt) {
        static DepartmentResponse of(Department d) {
            return new DepartmentResponse(d.getId(), d.getName(), d.getBranchId(), d.isActive(), d.getCreatedAt());
        }
    }
}
