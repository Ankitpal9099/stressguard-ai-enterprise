package com.stressguard.audit;

import com.stressguard.shared.error.AccessDeniedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Keeps a record of every refused request of a signed-in person. */
@Component
class AccessDeniedAuditListener {

    private final AuditService audit;

    AccessDeniedAuditListener(AuditService audit) {
        this.audit = audit;
    }

    @EventListener
    void onDenied(AccessDeniedEvent event) {
        audit.event("ACCESS_DENIED").failure()
                .detail("method", event.method())
                .detail("path", event.path())
                .saveIndependent();
    }
}
