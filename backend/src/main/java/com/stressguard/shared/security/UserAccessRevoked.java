package com.stressguard.shared.security;

import java.util.UUID;

/** Published when a person must lose every open login (suspension). The auth module ends their sessions. */
public record UserAccessRevoked(UUID orgId, UUID userId) {
}
