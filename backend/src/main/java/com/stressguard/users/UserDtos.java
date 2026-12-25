package com.stressguard.users;

import com.stressguard.shared.security.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class UserDtos {

    private UserDtos() {
    }

    public record CreateUserRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 120) String displayName,
            @NotNull Role role,
            UUID branchId,
            UUID departmentId) {
    }

    public record UpdateUserRequest(
            @NotBlank @Size(max = 120) String displayName,
            UUID branchId,
            UUID departmentId) {
    }

    public record ChangeRoleRequest(@NotNull Role role) {
    }

    /** Never contains a password hash or any token. */
    public record UserResponse(UUID id, String email, String displayName, Role role, UserStatus status,
                               UUID branchId, UUID departmentId, Instant lastLoginAt, Instant createdAt) {
        static UserResponse of(UserAccount u) {
            return new UserResponse(u.getId(), u.getEmail(), u.getDisplayName(), u.getRole(), u.getStatus(),
                    u.getBranchId(), u.getDepartmentId(), u.getLastLoginAt(), u.getCreatedAt());
        }
    }

    /**
     * @param activationToken    only when the server is set to expose it (development); otherwise null
     * @param activationDelivery EXPOSED_IN_RESPONSE, or PENDING_MAIL_MODULE when there is no way to deliver it yet
     */
    public record InvitationResponse(UserResponse user, String activationToken, String activationDelivery) {
    }
}
