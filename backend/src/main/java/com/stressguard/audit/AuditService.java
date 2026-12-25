package com.stressguard.audit;

import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.UserAuthentication;
import com.stressguard.shared.tenant.TenantContext;
import com.stressguard.shared.web.ClientInfo;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the audit log. Two ways to write:
 * <ul>
 *   <li>{@link Entry#save()} joins the running transaction: the log line and the change commit or fail together.</li>
 *   <li>{@link Entry#saveIndependent()} uses its own transaction: for failures (a wrong password, a refused
 *       request) that must be kept even though the request itself is rolled back or rejected.</li>
 * </ul>
 * Never put passwords, tokens or health data into the details.
 */
@Service
public class AuditService {

    private static final String INSERT = """
            INSERT INTO audit_logs (org_id, actor_user_id, action, entity_type, entity_id, outcome, ip, user_agent, details)
            VALUES (:org, :actor, :action, :entityType, :entityId, :outcome, :ip, :ua, CAST(:details AS jsonb))
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionTemplate joining;
    private final TransactionTemplate separate;

    public AuditService(JdbcClient jdbc, JsonMapper json, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.json = json;
        this.joining = new TransactionTemplate(transactions);
        this.separate = new TransactionTemplate(transactions);
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Entry event(String action) {
        return new Entry(action);
    }

    public final class Entry {
        private final String action;
        private UUID org;
        private UUID actor;
        private String entityType;
        private String entityId;
        private String outcome = "SUCCESS";
        private final Map<String, Object> details = new LinkedHashMap<>();

        private Entry(String action) {
            this.action = action;
            if (SecurityContextHolder.getContext().getAuthentication() instanceof UserAuthentication auth) {
                AuthenticatedUser user = auth.getPrincipal();
                this.actor = user.userId();
                this.org = user.orgId();
            } else {
                this.org = TenantContext.current().orgId();
            }
        }

        public Entry org(UUID orgId) {
            this.org = orgId;
            return this;
        }

        public Entry actor(UUID userId) {
            this.actor = userId;
            return this;
        }

        public Entry entity(String type, Object id) {
            this.entityType = type;
            this.entityId = id == null ? null : id.toString();
            return this;
        }

        public Entry detail(String key, Object value) {
            this.details.put(key, value);
            return this;
        }

        public Entry failure() {
            this.outcome = "FAILURE";
            return this;
        }

        public void save() {
            joining.executeWithoutResult(status -> insert(this));
        }

        public void saveIndependent() {
            separate.executeWithoutResult(status -> insert(this));
        }
    }

    private void insert(Entry e) {
        ClientInfo client = ClientInfo.current();
        jdbc.sql(INSERT)
                .param("org", e.org)
                .param("actor", e.actor)
                .param("action", e.action)
                .param("entityType", e.entityType)
                .param("entityId", e.entityId)
                .param("outcome", e.outcome)
                .param("ip", client.ip())
                .param("ua", client.userAgent())
                .param("details", json.writeValueAsString(e.details))
                .update();
    }
}
