package com.stressguard.wellness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stressguard.biometrics.RetentionService;
import com.stressguard.support.Api;
import com.stressguard.support.Database;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;

/**
 * The retention rules, run against real rows. The job is run "at" a fixed date in the past: only the rows this test
 * inserts are old enough to be touched, so no other test class is disturbed. With the default settings (raw 90 days,
 * daily 730 days) the job run at 2026-02-15 12:00 UTC keeps raw rows from 2025-11-17 00:00 UTC on and daily summaries
 * from 2024-02-16 on.
 */
class RetentionTest extends WellnessTestBase {

    private static final Instant NOW = Instant.parse("2026-02-15T12:00:00Z");
    private static final Instant RAW_CUTOFF = Instant.parse("2025-11-17T00:00:00Z");

    @Autowired
    private RetentionService retention;
    @Autowired
    private ScheduledAnnotationBeanPostProcessor scheduling;

    private void raw(Account who, UUID device, String source, String at, Integer hr, Double hrv, Integer steps, Double quality) {
        Database.ownerUpdate("INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, heart_rate_bpm, hrv_rmssd_ms, steps, quality_score) "
                + "VALUES (?, ?, ?, ?, CAST(? AS timestamptz), ?, ?, ?, ?)", who.orgId(), who.userId(), device, source, at, hr, hrv, steps, quality);
    }

    private long rawCount(Account who) {
        return Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", who.userId());
    }

    private long dailyCount(Account who) {
        return Database.ownerCount("SELECT count(*) FROM biometric_daily_summaries WHERE user_id = ?", who.userId());
    }

    @Test
    void oldRawSummariesBecomeOneDailySummaryPerDayAndSourceAndAreDeleted() {
        Account ann = registerIndividual("Retention Ann");
        Account ben = addPerson(adminA, com.stressguard.shared.security.Role.EMPLOYEE, null, null);
        UUID band = registerDevice(ann, "Band", "BLE_HEART_RATE_BAND");
        UUID sim = registerDevice(ann, "Sim", "SIMULATOR");
        UUID bensBand = registerDevice(ben, "Band", "BLE_HEART_RATE_BAND");

        // 10 November 2025: two measured, one simulated, one typed in, one gap
        raw(ann, band, "MEASURED", "2025-11-10T08:00:00Z", 60, 40.0, 100, 0.8);
        raw(ann, band, "MEASURED", "2025-11-10T08:01:00Z", 80, 50.0, 200, 1.0);
        raw(ann, sim, "SIMULATED", "2025-11-10T08:00:00Z", 100, null, null, 0.5);
        raw(ann, null, "USER_ENTERED", "2025-11-10T20:00:00Z", 90, null, null, null);
        raw(ann, band, "UNAVAILABLE", "2025-11-10T08:02:00Z", null, null, null, null);
        // other days: the end of the 11th, and the last minute before the cut-off
        raw(ann, band, "MEASURED", "2025-11-11T23:59:59Z", 70, null, null, 0.9);
        raw(ann, band, "MEASURED", "2025-11-16T23:59:00Z", 65, null, null, 0.9);
        // exactly at the cut-off and later: must stay raw
        raw(ann, band, "MEASURED", "2025-11-17T00:00:00Z", 66, null, null, 0.9);
        raw(ann, band, "MEASURED", "2025-12-01T10:00:00Z", 67, null, null, 0.9);
        // another person, the same day: summarised separately, never mixed with Ann's
        raw(ben, bensBand, "MEASURED", "2025-11-10T09:00:00Z", 55, null, null, 0.7);

        RetentionService.Result result = retention.run(NOW);

        assertThat(result.rawCutoff()).isEqualTo(RAW_CUTOFF);
        assertThat(result.dailyCutoff()).isEqualTo(LocalDate.parse("2024-02-16"));
        assertThat(result.rawRecordsRolledUp()).as("7 of Ann's, 1 of Ben's, at least (other tests' old rows would add more)").isGreaterThanOrEqualTo(8);

        assertThat(rawCount(ann)).as("only the two rows at and after the cut-off remain").isEqualTo(2);
        assertThat(Database.ownerQuery("SELECT heart_rate_bpm::text FROM biometric_records WHERE user_id = ? ORDER BY recorded_at", ann.userId())).containsExactly("66", "67");
        assertThat(rawCount(ben)).isZero();

        // Ann: Nov 10 measured / simulated / typed-in, Nov 11 measured, Nov 16 measured. The gap is not counted anywhere.
        assertThat(dailyCount(ann)).isEqualTo(5);
        assertThat(Database.ownerQuery("SELECT sample_count || '|' || heart_rate_avg || '|' || heart_rate_min || '|' || heart_rate_max || '|' || hrv_rmssd_avg_ms || '|' || steps_total || '|' || quality_avg "
                + "FROM biometric_daily_summaries WHERE user_id = ? AND day = DATE '2025-11-10' AND source = 'MEASURED'", ann.userId()))
                .containsExactly("2|70.0|60|80|45.0|300|0.90");
        assertThat(Database.ownerQuery("SELECT sample_count || '|' || heart_rate_avg FROM biometric_daily_summaries WHERE user_id = ? AND day = DATE '2025-11-10' AND source = 'SIMULATED'", ann.userId()))
                .as("simulated data stays simulated").containsExactly("1|100.0");
        assertThat(Database.ownerQuery("SELECT sample_count || '|' || heart_rate_avg FROM biometric_daily_summaries WHERE user_id = ? AND day = DATE '2025-11-10' AND source = 'USER_ENTERED'", ann.userId()))
                .containsExactly("1|90.0");
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_daily_summaries WHERE user_id = ? AND source = 'UNAVAILABLE'", ann.userId())).isZero();
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_daily_summaries WHERE user_id = ? AND day = DATE '2025-11-11'", ann.userId())).as("23:59:59 UTC belongs to the 11th").isEqualTo(1);
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_daily_summaries WHERE user_id = ? AND day = DATE '2025-11-16'", ann.userId())).isEqualTo(1);
        assertThat(Database.ownerQuery("SELECT sample_count || '|' || heart_rate_avg FROM biometric_daily_summaries WHERE user_id = ?", ben.userId()))
                .as("Ben's summary has only Ben's row").containsExactly("1|55.0");

        // the person reads their own summaries through the API, newest day first
        Api.Res daily = api.get(BASE + "/biometrics/daily?size=100", ann.access());
        assertThat(daily.status()).isEqualTo(200);
        assertThat(daily.json().path("totalItems").asInt()).isEqualTo(5);
        assertThat(daily.json().path("items").get(0).path("day").asString()).isEqualTo("2025-11-16");
        var measuredTenth = java.util.stream.StreamSupport.stream(daily.json().path("items").spliterator(), false)
                .filter(i -> "2025-11-10".equals(i.path("day").asString()) && "MEASURED".equals(i.path("source").asString())).findFirst().orElseThrow();
        assertThat(measuredTenth.path("sampleCount").asInt()).isEqualTo(2);
        assertThat(measuredTenth.path("heartRateAvg").decimalValue()).isEqualByComparingTo("70.0");
        assertThat(measuredTenth.path("heartRateMin").asInt()).isEqualTo(60);
        assertThat(measuredTenth.path("heartRateMax").asInt()).isEqualTo(80);
        assertThat(measuredTenth.path("stepsTotal").asLong()).isEqualTo(300);
        assertThat(api.get(BASE + "/biometrics/daily?source=SIMULATED", ann.access()).json().path("totalItems").asInt()).isEqualTo(1);
        assertThat(api.get(BASE + "/biometrics/daily?from=2025-11-11&to=2025-11-16", ann.access()).json().path("totalItems").asInt()).isEqualTo(2);
        // and nobody else does, administrators included
        for (Account snooper : new Account[] {adminA, hrA, ben, adminB}) {
            assertThat(api.get(BASE + "/biometrics/daily?size=100", snooper.access()).raw()).doesNotContain("2025-11-16").doesNotContain("2025-11-11");
        }
    }

    @Test
    void runningTheJobAgainChangesNothing() {
        Account ann = registerIndividual("Retention Twice");
        UUID band = registerDevice(ann, "Band", "BLE_HEART_RATE_BAND");
        raw(ann, band, "MEASURED", "2025-10-01T08:00:00Z", 60, null, null, 0.8);
        raw(ann, band, "MEASURED", "2025-10-01T08:01:00Z", 80, null, null, 0.8);

        RetentionService.Result first = retention.run(NOW);
        assertThat(first.rawRecordsRolledUp()).isGreaterThanOrEqualTo(2);
        List<String> before = Database.ownerQuery("SELECT sample_count || '|' || heart_rate_avg FROM biometric_daily_summaries WHERE user_id = ?", ann.userId());
        assertThat(before).containsExactly("2|70.0");

        RetentionService.Result second = retention.run(NOW);
        assertThat(second.rawRecordsRolledUp()).as("nothing is left to roll up").isZero();
        assertThat(second.dailySummariesWritten()).isZero();
        assertThat(second.dailySummariesExpired()).isZero();
        assertThat(Database.ownerQuery("SELECT sample_count || '|' || heart_rate_avg FROM biometric_daily_summaries WHERE user_id = ?", ann.userId()))
                .as("the summary was not doubled").isEqualTo(before);
    }

    @Test
    void dailySummariesExpireAfterTheirOwnLongerPeriod() {
        Account ann = registerIndividual("Retention Expiry");
        for (String day : new String[] {"2024-01-01", "2024-02-15", "2024-02-16", "2025-06-01"}) {
            Database.ownerUpdate("INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count) VALUES (?, ?, CAST(? AS date), 'MEASURED', 3)",
                    ann.orgId(), ann.userId(), day);
        }
        RetentionService.Result result = retention.run(NOW);

        assertThat(result.dailySummariesExpired()).isGreaterThanOrEqualTo(2);
        assertThat(Database.ownerQuery("SELECT day::text FROM biometric_daily_summaries WHERE user_id = ? ORDER BY day", ann.userId()))
                .as("older than 730 days is gone; the cut-off day itself stays").containsExactly("2024-02-16", "2025-06-01");
    }

    @Test
    void theRunIsAuditedWithCountsOnly() {
        Account ann = registerIndividual("Retention Audit");
        UUID band = registerDevice(ann, "Band", "BLE_HEART_RATE_BAND");
        raw(ann, band, "MEASURED", "2025-09-01T08:00:00Z", 123, null, null, 0.8);
        long before = Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'RETENTION_RUN'");

        retention.run(NOW);

        assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'RETENTION_RUN'")).isEqualTo(before + 1);
        String details = Database.ownerQuery("SELECT details::text FROM audit_logs WHERE action = 'RETENTION_RUN' ORDER BY created_at DESC, id DESC LIMIT 1").get(0);
        assertThat(details).contains("rawRecordsRolledUp").contains("dailySummariesWritten").contains("dailySummariesExpired").contains("rawCutoff");
        assertThat(details).doesNotContain(ann.userId().toString()).doesNotContain("123").doesNotContain("heartRate");
        assertThat(Database.ownerQuery("SELECT coalesce(org_id::text, 'none') FROM audit_logs WHERE action = 'RETENTION_RUN' ORDER BY created_at DESC, id DESC LIMIT 1").get(0))
                .as("a job belongs to no organisation").isEqualTo("none");
    }

    @Test
    void aFailureRollsEverythingBackLosesNothingAndIsReportedLoudly() {
        Account ok = registerIndividual("Retention Innocent");
        Account clash = registerIndividual("Retention Clash");
        UUID okBand = registerDevice(ok, "Band", "BLE_HEART_RATE_BAND");
        UUID clashBand = registerDevice(clash, "Band", "BLE_HEART_RATE_BAND");
        raw(ok, okBand, "MEASURED", "2025-08-01T08:00:00Z", 61, null, null, 0.8);
        // a day that was summarised already AND has a late raw row: summing it again would double-count, so the run must stop
        Database.ownerUpdate("INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count, heart_rate_avg) VALUES (?, ?, DATE '2025-08-02', 'MEASURED', 5, 70.0)",
                clash.orgId(), clash.userId());
        raw(clash, clashBand, "MEASURED", "2025-08-02T08:00:00Z", 99, null, null, 0.8);
        long failuresBefore = Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'RETENTION_FAILED'");

        try {
            assertThatThrownBy(() -> retention.run(NOW)).isInstanceOf(RuntimeException.class);

            assertThat(rawCount(ok)).as("the innocent person's row was not rolled up either: it is one transaction").isEqualTo(1);
            assertThat(dailyCount(ok)).isZero();
            assertThat(rawCount(clash)).as("nothing was lost").isEqualTo(1);
            assertThat(Database.ownerQuery("SELECT sample_count || '|' || heart_rate_avg FROM biometric_daily_summaries WHERE user_id = ?", clash.userId()))
                    .as("the existing summary is untouched").containsExactly("5|70.0");
            assertThat(Database.ownerCount("SELECT count(*) FROM audit_logs WHERE action = 'RETENTION_FAILED'")).isEqualTo(failuresBefore + 1);
            String details = Database.ownerQuery("SELECT details::text FROM audit_logs WHERE action = 'RETENTION_FAILED' ORDER BY created_at DESC, id DESC LIMIT 1").get(0);
            assertThat(details).doesNotContain(clash.userId().toString()).doesNotContain(clash.email());
        } finally {
            // remove the poisoned row so that the next run in this database can succeed
            Database.ownerUpdate("DELETE FROM biometric_records WHERE user_id = ?", clash.userId());
        }
        retention.run(NOW);
        assertThat(rawCount(ok)).as("with the clash gone the run goes through").isZero();
        assertThat(dailyCount(ok)).isEqualTo(1);
    }

    @Test
    void theJobIsScheduledDailyAndNothingInTheApiCanStartIt() {
        List<CronTask> cron = scheduling.getScheduledTasks().stream().map(ScheduledTask::getTask)
                .filter(CronTask.class::isInstance).map(CronTask.class::cast)
                .filter(t -> t.getRunnable().toString().contains("RetentionJob")).toList();
        assertThat(cron).as("one scheduled retention task").hasSize(1);
        assertThat(cron.get(0).getExpression()).isEqualTo("0 30 3 * * *");

        for (String path : new String[] {"/api/v1/retention", "/api/v1/retention/run", "/api/v1/biometrics/retention", "/api/v1/admin/retention"}) {
            for (Account who : new Account[] {adminA, superAdmin}) {
                assertThat(api.post(path, null, who.access()).status()).as(path).isIn(403, 404, 405);
            }
        }
    }
}
