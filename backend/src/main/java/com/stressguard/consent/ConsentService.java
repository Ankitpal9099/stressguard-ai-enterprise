package com.stressguard.consent;

import com.stressguard.audit.AuditService;
import com.stressguard.consent.ConsentDtos.ConsentOverview;
import com.stressguard.consent.ConsentDtos.ConsentRequest;
import com.stressguard.consent.ConsentDtos.ConsentResponse;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import com.stressguard.shared.web.ClientInfo;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A person decides, per purpose, what the service may do with their data. Only the person themselves can do it:
 * every query is about the signed-in person, and the database refuses anything else.
 */
@Service
@Transactional
public class ConsentService {

    private final ConsentStore store;
    private final AuditService audit;
    private final String currentPolicyVersion;

    public ConsentService(ConsentStore store, AuditService audit, StressGuardProperties properties) {
        this.store = store;
        this.audit = audit;
        this.currentPolicyVersion = properties.privacy().policyVersion();
    }

    @Transactional(readOnly = true)
    public ConsentOverview overview() {
        AuthenticatedUser me = CurrentUser.require();
        Map<ConsentPurpose, ConsentStore.Row> latest = new EnumMap<>(ConsentPurpose.class);
        store.latestPerPurpose(me.userId()).forEach(row -> latest.put(row.purpose(), row));
        List<ConsentResponse> items = new ArrayList<>();
        for (ConsentPurpose purpose : ConsentPurpose.values()) {
            items.add(toResponse(purpose, latest.get(purpose)));
        }
        return new ConsentOverview(items, currentPolicyVersion);
    }

    public ConsentResponse decide(ConsentPurpose purpose, ConsentRequest request) {
        AuthenticatedUser me = CurrentUser.require();
        if (!currentPolicyVersion.equals(request.policyVersion())) {
            throw new ApiException(HttpStatus.CONFLICT, "POLICY_VERSION_MISMATCH",
                    "The privacy notice has changed. Show the current version " + currentPolicyVersion + " and ask again.");
        }
        ConsentStore.Row before = store.latest(me.userId(), purpose).orElse(null);
        boolean unchanged = before != null && before.granted() == request.granted()
                && before.policyVersion().equals(request.policyVersion());
        if (!unchanged) {
            store.append(me.orgId(), me.userId(), purpose, request.granted(), request.policyVersion(), ClientInfo.current().ip());
            audit.event(request.granted() ? "CONSENT_GRANTED" : "CONSENT_WITHDRAWN")
                    .entity("CONSENT", purpose.name())
                    .detail("purpose", purpose.name())
                    .detail("policyVersion", request.policyVersion())
                    .save();
        }
        return toResponse(purpose, store.latest(me.userId(), purpose).orElseThrow());
    }

    /** True when the signed-in person has an effective consent for the purpose (granted, for the current notice). */
    @Transactional(readOnly = true)
    public boolean isGranted(ConsentPurpose purpose) {
        return store.latest(CurrentUser.require().userId(), purpose)
                .map(row -> row.granted() && currentPolicyVersion.equals(row.policyVersion()))
                .orElse(false);
    }

    /** Stops the request with 403 CONSENT_REQUIRED unless the signed-in person has an effective consent. */
    @Transactional(readOnly = true)
    public void requireGranted(ConsentPurpose purpose) {
        if (!isGranted(purpose)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CONSENT_REQUIRED",
                    "Consent for " + purpose + " is needed first. Give it with PUT /api/v1/consents/" + purpose + ".");
        }
    }

    private ConsentResponse toResponse(ConsentPurpose purpose, ConsentStore.Row row) {
        if (row == null) {
            return new ConsentResponse(purpose, false, false, null, null);
        }
        boolean current = currentPolicyVersion.equals(row.policyVersion());
        return new ConsentResponse(purpose, row.granted() && current, row.granted() && !current, row.policyVersion(), row.createdAt());
    }
}
