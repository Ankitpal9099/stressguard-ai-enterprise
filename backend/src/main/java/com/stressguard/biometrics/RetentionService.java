package com.stressguard.biometrics;

import com.stressguard.audit.AuditService;
import com.stressguard.shared.config.StressGuardProperties;
import com.stressguard.shared.tenant.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention rules for personal wellness data, applied for everybody at once:
 * <ol>
 *   <li>Raw summaries older than {@code retention.raw-days} (counted in whole UTC days) are turned into one daily
 *       summary per person, day and source, and deleted. This is ONE statement: the rows are deleted and
 *       summarised together, so a failure loses nothing and double-counts nothing.</li>
 *   <li>Daily summaries older than {@code retention.daily-summary-days} are deleted.</li>
 * </ol>
 * The job has no signed-in person. It runs under the named job context RETENTION, which the database policies of V5
 * trust for exactly these tables and nothing else. Only this class may create that context (an architecture test
 * checks it). It is safe to run twice, and safe to run on several servers at once: a second run finds nothing to do.
 */
@Service
public class RetentionService {

    static final String JOB = "RETENTION";
    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);

    /** What one run did. {@code rawRecordsRolledUp} counts all deleted raw rows, gaps included. */
    public record Result(Instant rawCutoff, LocalDate dailyCutoff, long rawRecordsRolledUp, long dailySummariesWritten,
                         long dailySummariesExpired) {
    }

    private static final String ROLL_UP = """
            WITH moved AS (
                DELETE FROM biometric_records WHERE recorded_at < :cutoff
                RETURNING org_id, user_id, source, recorded_at, heart_rate_bpm, hrv_rmssd_ms, respiration_rate_bpm,
                          skin_temperature_c, eda_microsiemens, steps, quality_score
            ), written AS (
                INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count, heart_rate_avg, heart_rate_min,
                    heart_rate_max, hrv_rmssd_avg_ms, respiration_rate_avg, skin_temperature_avg_c, eda_avg_microsiemens,
                    steps_total, quality_avg)
                SELECT org_id, user_id, (recorded_at AT TIME ZONE 'UTC')::date, source, count(*),
                       round(avg(heart_rate_bpm), 1), min(heart_rate_bpm), max(heart_rate_bpm), round(avg(hrv_rmssd_ms), 1),
                       round(avg(respiration_rate_bpm), 1), round(avg(skin_temperature_c), 1), round(avg(eda_microsiemens), 2),
                       sum(steps), round(avg(quality_score), 2)
                FROM moved WHERE source <> 'UNAVAILABLE'
                GROUP BY org_id, user_id, (recorded_at AT TIME ZONE 'UTC')::date, source
                RETURNING 1
            )
            SELECT (SELECT count(*) FROM moved) AS deleted, (SELECT count(*) FROM written) AS written
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final AuditService audit;
    private final StressGuardProperties properties;
    private final Clock clock;

    public RetentionService(JdbcClient jdbc, PlatformTransactionManager transactions, AuditService audit,
                            StressGuardProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    public Result run() {
        return run(clock.instant());
    }

    /** {@code now} is a parameter so that tests can run the job "in the future" without waiting. */
    public Result run(Instant now) {
        Instant rawCutoff = now.minus(Duration.ofDays(properties.retention().rawDays()))
                .atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
        LocalDate dailyCutoff = now.atZone(ZoneOffset.UTC).toLocalDate().minusDays(properties.retention().dailySummaryDays());
        try {
            // the context is set first: the transaction takes its connection (and so its settings) when it begins
            Result result = TenantContext.callAs(TenantContext.systemJob(JOB), () -> transaction.execute(status -> {
                var counts = jdbc.sql(ROLL_UP).param("cutoff", java.time.OffsetDateTime.ofInstant(rawCutoff, ZoneOffset.UTC))
                        .query((rs, n) -> new long[] {rs.getLong("deleted"), rs.getLong("written")}).single();
                long expired = jdbc.sql("DELETE FROM biometric_daily_summaries WHERE day < :cutoff")
                        .param("cutoff", dailyCutoff).update();
                // counts only: the audit log never holds personal data
                audit.event("RETENTION_RUN").detail("rawCutoff", rawCutoff.toString())
                        .detail("rawRecordsRolledUp", counts[0]).detail("dailySummariesWritten", counts[1])
                        .detail("dailySummariesExpired", expired).save();
                return new Result(rawCutoff, dailyCutoff, counts[0], counts[1], expired);
            }));
            log.info("Retention run: {} raw records rolled up into {} daily summaries, {} daily summaries expired",
                    result.rawRecordsRolledUp(), result.dailySummariesWritten(), result.dailySummariesExpired());
            return result;
        } catch (RuntimeException e) {
            // nothing was changed (one transaction). Log the type only: the message may name a person's row.
            log.error("Retention run failed and was rolled back: {}", e.getClass().getName());
            TenantContext.runAs(TenantContext.systemJob(JOB), () -> audit.event("RETENTION_FAILED").failure()
                    .detail("error", e.getClass().getSimpleName()).saveIndependent());
            throw e;
        }
    }
}
