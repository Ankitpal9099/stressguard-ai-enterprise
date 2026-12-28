package com.stressguard.account;

import com.stressguard.account.AccountDtos.ErasureRequest;
import com.stressguard.account.AccountDtos.ErasureResponse;
import com.stressguard.audit.AuditService;
import com.stressguard.auth.AuthService;
import com.stressguard.shared.error.ApiException;
import com.stressguard.shared.security.AuthenticatedUser;
import com.stressguard.shared.security.CurrentUser;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The person's rights over their own data: to have it erased, and to download a copy.
 *
 * <p>Erasing runs one database function ({@code erase_person}, migration V8). The application role has no DELETE
 * right on any of these tables; the function checks in the database that the signed-in person IS the person
 * named, so nobody can erase anybody else, whatever their role. Downloading streams the rows to the caller so a
 * large history does not have to fit in memory.
 *
 * <p>Neither call writes a health value, a name or an e-mail into the audit log: only counts.
 */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    /** What an erasure cannot remove. Shown to the person after the erasure. */
    static final List<String> STILL_KEPT = List.of(
            "The security log is append-only and is not changed. It still holds the old internal id of the account, "
                    + "the times, IP addresses and browser texts of past actions, and a few texts you typed yourself "
                    + "(for example a device name). It holds no e-mail, no name, no reading and no result.",
            "Copies in backups of the hosting provider, if the provider keeps any, are outside this service and are "
                    + "removed only when the provider's own backup period ends.");

    private static final String ABOUT = "A copy of the personal data StressGuard stores about the person who asked for it. "
            + "Names are the database's own names. Times are UTC. 'source' tells where a reading came from: MEASURED "
            + "(a real sensor, as declared by the device type), USER_ENTERED (typed in), SIMULATED (made up for a demo). 'checkins' are the daily sleep and mood notes you typed in. "
            + "Not included: the password hash, the hashes of login sessions, and other people's data. 'accountEvents' "
            + "are the security-log entries about your own actions.";

    private static final int FETCH_SIZE = 1000;

    private final AuthService auth;
    private final JdbcClient jdbc;
    private final JdbcTemplate streaming;
    private final AuditService audit;
    private final JsonMapper json;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    public AccountService(AuthService auth, JdbcClient jdbc, DataSource dataSource, AuditService audit, JsonMapper json,
                          PlatformTransactionManager transactions) {
        this.auth = auth;
        this.jdbc = jdbc;
        this.streaming = new JdbcTemplate(dataSource);
        this.streaming.setFetchSize(FETCH_SIZE);
        this.audit = audit;
        this.json = json;
        this.writeTx = new TransactionTemplate(transactions);
        this.readTx = new TransactionTemplate(transactions);
        this.readTx.setReadOnly(true);
    }

    // ------------------------------------------------------------------------------------------ erasure

    public ErasureResponse erase(ErasureRequest request) {
        AuthenticatedUser me = CurrentUser.require();
        // not inside the transaction: slow hashing must not hold a connection, and a wrong password must be counted
        auth.requireCurrentPassword(request.password());
        try {
            Map<String, Object> removed = writeTx.execute(status -> {
                String counts = jdbc.sql("SELECT erase_person(:person)::text").param("person", me.userId()).query(String.class).single();
                Map<String, Object> parsed = parseCounts(counts);
                audit.event("ACCOUNT_ERASED").entity("USER", me.userId()).detail("removed", parsed).save();
                return parsed;
            });
            return new ErasureResponse(true, removed, STILL_KEPT);
        } catch (DataAccessException e) {
            throw refusal(e);
        }
    }

    private Map<String, Object> parseCounts(String text) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = json.readValue(text, LinkedHashMap.class);
            return map;
        } catch (RuntimeException e) {
            throw new IllegalStateException("erase_person answered something that is not JSON");
        }
    }

    /** Turns the database function's own refusals into the API's one error shape. Anything else is a bug and stays one. */
    static RuntimeException refusal(DataAccessException e) {
        Throwable root = e.getMostSpecificCause();
        String state = root instanceof SQLException sql ? sql.getSQLState() : null;
        String message = root.getMessage() == null ? "" : root.getMessage();
        if ("SG409".equals(state) && message.contains("LAST_ADMIN")) {
            return ApiException.conflict("LAST_ADMIN",
                    "You are the only administrator of an organisation that still has other people. "
                            + "Give another person the Org Admin role first, or ask the others to leave.");
        }
        if ("SG409".equals(state)) {
            return ApiException.conflict("PLATFORM_OPERATOR", "The platform operator account cannot be erased here");
        }
        if ("SG404".equals(state)) {
            return ApiException.unauthorized("Not signed in");
        }
        if ("42501".equals(state)) {
            return ApiException.forbidden("You can only erase your own account");
        }
        return e;
    }

    // ------------------------------------------------------------------------------------------ export

    /**
     * Writes one JSON document with everything the caller's own rows hold. Rows are read in chunks and written at
     * once; the database connection is held until the last byte is written, which is why the endpoint has its own
     * tight rate limit.
     */
    public void writeExport(OutputStream out) {
        AuthenticatedUser me = CurrentUser.require();
        Map<String, Long> counts = new LinkedHashMap<>();
        boolean complete = false;
        try {
            readTx.executeWithoutResult(status -> {
                try {
                    write(out, me, counts);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            complete = true;
        } finally {
            recordExport(me, counts, complete);
        }
    }

    private void recordExport(AuthenticatedUser me, Map<String, Long> counts, boolean complete) {
        try {
            audit.event("DATA_EXPORTED").entity("USER", me.userId()).detail("complete", complete).detail("rows", counts).saveIndependent();
        } catch (RuntimeException e) {
            log.warn("The export was written but its audit entry was not: {}", e.getClass().getSimpleName());
        }
    }

    private void write(OutputStream out, AuthenticatedUser me, Map<String, Long> counts) throws IOException {
        Writer w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8), 1 << 16);
        UUID person = me.userId();
        UUID org = me.orgId();
        w.write("{\"exportVersion\":1,\"generatedAt\":" + text(Instant.now().toString()) + ",\"about\":" + text(ABOUT));

        one(w, counts, "account", "SELECT (to_jsonb(u) - 'password_hash')::text FROM users u WHERE u.id = ?", person);
        one(w, counts, "organisation", "SELECT jsonb_build_object('id', o.id, 'name', o.name, 'type', o.type, 'status', o.status, "
                + "'createdAt', o.created_at)::text FROM organizations o WHERE o.id = ?", org);
        many(w, counts, "consents", "SELECT to_jsonb(t)::text FROM consent_records t WHERE t.user_id = ? ORDER BY t.id", person);
        many(w, counts, "devices", "SELECT to_jsonb(t)::text FROM devices t WHERE t.user_id = ? ORDER BY t.created_at, t.id", person);
        many(w, counts, "biometricRecords", "SELECT to_jsonb(t)::text FROM biometric_records t WHERE t.user_id = ? ORDER BY t.recorded_at, t.id", person);
        many(w, counts, "dailySummaries", "SELECT to_jsonb(t)::text FROM biometric_daily_summaries t WHERE t.user_id = ? ORDER BY t.day, t.id", person);
        many(w, counts, "checkins", "SELECT to_jsonb(t)::text FROM wellness_checkins t WHERE t.user_id = ? ORDER BY t.day, t.id", person);
        many(w, counts, "analysisResults", "SELECT to_jsonb(t)::text FROM stress_predictions t WHERE t.user_id = ? ORDER BY t.created_at, t.id", person);
        many(w, counts, "baselines", "SELECT to_jsonb(t)::text FROM user_baselines t WHERE t.user_id = ? ORDER BY t.id", person);
        many(w, counts, "recommendations", "SELECT to_jsonb(t)::text FROM wellness_recommendations t WHERE t.user_id = ? ORDER BY t.id", person);
        many(w, counts, "notifications", "SELECT to_jsonb(t)::text FROM notifications t WHERE t.user_id = ? ORDER BY t.id", person);
        many(w, counts, "reports", "SELECT to_jsonb(t)::text FROM reports t WHERE t.requested_by = ? ORDER BY t.id", person);
        many(w, counts, "accountEvents", "SELECT jsonb_build_object('id', a.id, 'time', a.created_at, 'action', a.action, "
                + "'outcome', a.outcome, 'entityType', a.entity_type, 'entityId', a.entity_id, 'ip', a.ip, "
                + "'userAgent', a.user_agent, 'details', a.details)::text FROM audit_logs a WHERE a.actor_user_id = ? ORDER BY a.id", person);

        w.write("}");
        w.flush();
    }

    /** {@code ,"name":{...}} or {@code ,"name":null}. */
    private void one(Writer w, Map<String, Long> counts, String name, String sql, UUID key) throws IOException {
        w.write("," + text(name) + ":");
        long[] n = {0};
        query(w, sql, key, row -> {
            writeRaw(w, row);
            n[0]++;
        });
        if (n[0] == 0) {
            w.write("null");
        }
        counts.put(name, n[0]);
    }

    /** {@code ,"name":[{...},{...}]}. */
    private void many(Writer w, Map<String, Long> counts, String name, String sql, UUID key) throws IOException {
        w.write("," + text(name) + ":[");
        long[] n = {0};
        query(w, sql, key, row -> {
            if (n[0]++ > 0) {
                writeRaw(w, ",");
            }
            writeRaw(w, row);
        });
        w.write("]");
        counts.put(name, n[0]);
    }

    private interface Row {
        void accept(String jsonText) throws IOException;
    }

    private void query(Writer w, String sql, UUID key, Row row) throws IOException {
        try {
            streaming.query(sql, ps -> ps.setObject(1, key), rs -> {
                try {
                    row.accept(rs.getString(1));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void writeRaw(Writer w, String text) throws IOException {
        w.write(text);
    }

    private String text(String value) {
        return json.writeValueAsString(value);
    }
}
