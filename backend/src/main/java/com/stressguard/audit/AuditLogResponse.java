package com.stressguard.audit;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditLogResponse(
        long id,
        UUID orgId,
        UUID actorUserId,
        String action,
        String entityType,
        String entityId,
        String outcome,
        String ip,
        Instant createdAt,
        Map<String, Object> details) {
}
