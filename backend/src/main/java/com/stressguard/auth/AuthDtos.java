package com.stressguard.auth;

import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.OrgType;
import com.stressguard.shared.security.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Request and response shapes of the auth module. Request records with secrets hide them in toString(). */
public final class AuthDtos {

    private AuthDtos() {
    }

    public enum AccountType {
        /** A person on their own: gets a private personal space and the role INDIVIDUAL. */
        INDIVIDUAL,
        /** A new company: gets its own organisation and the role ORG_ADMIN. */
        ORGANIZATION
    }

    public record RegisterRequest(
            @NotNull AccountType accountType,
            @NotBlank @Size(max = 120) String displayName,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 128) String password,
            @Size(max = 200) String organizationName) {
        @Override
        public String toString() {
            return "RegisterRequest[email=" + email + ", password=****]";
        }
    }

    public record LoginRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 128) String password) {
        @Override
        public String toString() {
            return "LoginRequest[email=" + email + ", password=****]";
        }
    }

    public record TokenRequest(@NotBlank @Size(max = 200) String refreshToken) {
        @Override
        public String toString() {
            return "TokenRequest[refreshToken=****]";
        }
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                        @NotBlank @Size(max = 128) String newPassword) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[****]";
        }
    }

    public record ActivateRequest(@NotBlank @Size(max = 200) String token, @NotBlank @Size(max = 128) String password) {
        @Override
        public String toString() {
            return "ActivateRequest[****]";
        }
    }

    public record UserSummary(UUID id, String email, String displayName, Role role, UUID orgId, OrgType orgType,
                              UUID branchId, UUID departmentId) {
        static UserSummary of(AuthenticatedUser u) {
            return new UserSummary(u.userId(), u.email(), u.displayName(), u.role(), u.orgId(), u.orgType(),
                    u.branchId(), u.departmentId());
        }
    }

    /** @param expiresIn lifetime of the access token in seconds */
    public record AuthResponse(String accessToken, String tokenType, long expiresIn, String refreshToken, UserSummary user) {
    }

    public record MeResponse(UserSummary user, List<String> permissions) {
    }
}
