package com.stressguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stressguard.support.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The privacy of ONE PERSON's data, checked in the database itself, as the restricted application role and without
 * the application in between. Two people of the SAME organisation must not see each other's rows, and neither may the
 * organisation as a whole, a Super Admin or the platform scope. Also: the constraints that keep measured, simulated and
 * typed-in data apart, and the append-only and job-only rules.
 */
class PersonalDataSecurityTest {

    private static final String PRIVILEGE = "42501";
    private static final String CHECK = "23514";
    private static final String UNIQUE = "23505";
    private static final String FK = "23503";

    private static final List<String> PERSONAL_TABLES = List.of("devices", "consent_records", "biometric_records",
            "biometric_daily_summaries", "stress_predictions", "user_baselines", "wellness_recommendations", "notifications");

    @BeforeAll
    static void migrate() {
        Database.migrate();
    }

    // ---------------------------------------------------------------------------------------- seeding (as owner)

    private record Person(UUID org, UUID id) {
    }

    private static UUID org() {
        UUID id = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO organizations (id, name, slug, type) VALUES (?, 'Personal Data Co', ?, 'COMPANY')",
                id, "pd-" + id.toString().substring(0, 12));
        return id;
    }

    private static Person person(UUID org) {
        UUID id = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO users (id, org_id, email, display_name, role_code, status) VALUES (?, ?, ?, 'P', 'EMPLOYEE', 'INVITED')",
                id, org, "pd-" + id + "@example.test");
        return new Person(org, id);
    }

    private static UUID device(Person p, String type) {
        UUID id = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO devices (id, org_id, user_id, name, device_type) VALUES (?, ?, ?, ?, ?)",
                id, p.org(), p.id(), "dev-" + id, type);
        return id;
    }

    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 3, 1, 10, 0, 0, 0, ZoneOffset.UTC);

    private static void record(Person p, UUID device, String source, OffsetDateTime at, Integer hr, Double quality) {
        Database.ownerUpdate("INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, heart_rate_bpm, quality_score) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", p.org(), p.id(), device, source, at, hr, quality);
    }

    private static UUID model() {
        UUID id = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO model_versions (id, name, version, algorithm, intended_use, training_data, limitations) "
                + "VALUES (?, ?, '1', 'TEST', 'test', 'test', 'test')", id, "m-" + id);
        return id;
    }

    /** One row of everything for this person, so that every personal table has something to hide. */
    private static void everything(Person p, UUID model) {
        UUID dev = device(p, "BLE_HEART_RATE_BAND");
        Database.ownerUpdate("INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version) VALUES (?, ?, 'BIOMETRIC_PROCESSING', true, '1')", p.org(), p.id());
        record(p, dev, "MEASURED", T0, 70, 0.9);
        Database.ownerUpdate("INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count) VALUES (?, ?, DATE '2026-01-01', 'MEASURED', 5)", p.org(), p.id());
        UUID prediction = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO stress_predictions (id, org_id, user_id, model_version_id, window_start, window_end, stress_index, level, confidence, data_basis, input_record_count) "
                + "VALUES (?, ?, ?, ?, ?, ?, 40, 'MODERATE', 0.5, 'MEASURED', 3)", prediction, p.org(), p.id(), model, T0, T0.plusMinutes(5));
        Database.ownerUpdate("INSERT INTO user_baselines (org_id, user_id, metric, mean_value, std_dev, sample_count, window_days) VALUES (?, ?, 'HEART_RATE', 65, 5, 100, 14)", p.org(), p.id());
        Database.ownerUpdate("INSERT INTO wellness_recommendations (org_id, user_id, prediction_id, category, title, body, origin) VALUES (?, ?, ?, 'BREAK', 't', 'b', 'MANUAL')", p.org(), p.id(), prediction);
        Database.ownerUpdate("INSERT INTO notifications (org_id, user_id, type, title, body) VALUES (?, ?, 'TEST', 't', 'b')", p.org(), p.id());
        Database.ownerUpdate("INSERT INTO reports (org_id, requested_by, report_type, period_start, period_end) VALUES (?, ?, 'PERSONAL_SUMMARY', DATE '2026-01-01', DATE '2026-01-31')", p.org(), p.id());
    }

    // ---------------------------------------------------------------------------------------- connections

    private static Connection as(Person p) throws SQLException {
        Connection c = Database.app();
        Database.asContext(c, Map.of("org", p.org().toString(), "user", p.id().toString()));
        return c;
    }

    private static Connection asOrgOnly(UUID org) throws SQLException {
        Connection c = Database.app();
        Database.asContext(c, Map.of("org", org.toString()));
        return c;
    }

    private static Connection asJob() throws SQLException {
        Connection c = Database.app();
        Database.asContext(c, Map.of("job", "RETENTION"));
        return c;
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            return ps.executeUpdate();
        }
    }

    private static void assertSqlState(Throwable t, String expected) {
        Throwable root = t;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root).isInstanceOf(SQLException.class);
        assertThat(((SQLException) root).getSQLState()).as(root.getMessage()).isEqualTo(expected);
    }

    // ---------------------------------------------------------------------------------------- who sees what

    @Test
    void aPersonSeesTheirOwnRowsAndNobodyElsesInEveryPersonalTable() throws Exception {
        UUID orgA = org();
        UUID orgB = org();
        UUID model = model();
        Person ann = person(orgA);
        Person ben = person(orgA);   // same organisation as Ann
        Person eve = person(orgB);   // another organisation
        everything(ann, model);
        everything(ben, model);
        everything(eve, model);

        try (Connection c = as(ann)) {
            for (String table : PERSONAL_TABLES) {
                assertThat(Database.count(c, "SELECT count(*) FROM " + table)).as(table + ": only Ann's own row").isEqualTo(1);
                assertThat(Database.count(c, "SELECT count(*) FROM " + table + " WHERE user_id = ?", ann.id())).as(table).isEqualTo(1);
                assertThat(Database.count(c, "SELECT count(*) FROM " + table + " WHERE user_id = ?", ben.id())).as(table + " Ben").isZero();
                assertThat(Database.count(c, "SELECT count(*) FROM " + table + " WHERE user_id = ?", eve.id())).as(table + " Eve").isZero();
            }
            assertThat(Database.count(c, "SELECT count(*) FROM reports")).isEqualTo(1);
            assertThat(Database.count(c, "SELECT count(*) FROM reports WHERE requested_by <> ?", ann.id())).isZero();
        }
    }

    @Test
    void theOrganisationAsAWholeAndThePlatformScopeSeeNoPersonalRowsAtAll() throws Exception {
        UUID org = org();
        Person ann = person(org);
        everything(ann, model());

        try (Connection c = asOrgOnly(org)) { // what an Org Admin's request looks like to the database, minus the person
            for (String table : PERSONAL_TABLES) {
                assertThat(Database.count(c, "SELECT count(*) FROM " + table)).as(table + " for the organisation").isZero();
            }
            assertThat(Database.count(c, "SELECT count(*) FROM reports")).isZero();
        }
        try (Connection c = Database.app()) {
            Database.asContext(c, Map.of("org", org.toString(), "platform", "on"));
            for (String table : PERSONAL_TABLES) {
                assertThat(Database.count(c, "SELECT count(*) FROM " + table)).as(table + " for the platform scope").isZero();
            }
        }
        try (Connection c = asJob()) { // the retention job reads exactly two tables
            assertThat(Database.count(c, "SELECT count(*) FROM devices")).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM consent_records")).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM stress_predictions")).isZero();
            assertThat(Database.count(c, "SELECT count(*) FROM biometric_records")).as("the job may read raw summaries").isGreaterThanOrEqualTo(1);
        }
    }

    @Test
    void aPersonCannotWriteRowsForAnotherPersonOfTheSameOrganisationOrAnyOtherOrganisation() throws Exception {
        UUID orgA = org();
        UUID orgB = org();
        Person ann = person(orgA);
        Person ben = person(orgA);
        Person eve = person(orgB);
        UUID annsDevice = device(ann, "BLE_HEART_RATE_BAND");
        try (Connection c = as(ann)) {
            assertThatThrownBy(() -> update(c, "INSERT INTO devices (org_id, user_id, name, device_type) VALUES (?, ?, 'x', 'SMARTWATCH')", orgA, ben.id()))
                    .satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThatThrownBy(() -> update(c, "INSERT INTO devices (org_id, user_id, name, device_type) VALUES (?, ?, 'x', 'SMARTWATCH')", orgB, eve.id()))
                    .satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThatThrownBy(() -> update(c, "INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version) VALUES (?, ?, 'BIOMETRIC_PROCESSING', true, '1')",
                    orgA, ben.id())).satisfies(t -> assertSqlState(t, PRIVILEGE));
            // typed-in data has no device, so only the row-level policy can stop this one
            assertThatThrownBy(() -> update(c, "INSERT INTO biometric_records (org_id, user_id, source, recorded_at, heart_rate_bpm) "
                    + "VALUES (?, ?, 'USER_ENTERED', ?, 70)", orgA, ben.id(), T0)).satisfies(t -> assertSqlState(t, PRIVILEGE));
            // with a device, the source/device trigger looks first and refuses (the device is not Ben's): still refused
            assertThatThrownBy(() -> update(c, "INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, heart_rate_bpm, quality_score) "
                    + "VALUES (?, ?, ?, 'MEASURED', ?, 70, 0.9)", orgA, ben.id(), annsDevice, T0)).satisfies(t -> assertSqlState(t, CHECK));
            // and a row for herself works, so the refusals above are not caused by a broken statement
            assertThat(update(c, "INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, heart_rate_bpm, quality_score) "
                    + "VALUES (?, ?, ?, 'MEASURED', ?, 70, 0.9)", orgA, ann.id(), annsDevice, T0)).isEqualTo(1);
            assertThat(update(c, "UPDATE devices SET name = 'hacked' WHERE user_id = ?", ben.id())).as("nothing visible to change").isZero();
        }
    }

    @Test
    void aDeviceOfAnotherPersonCannotBeUsedEvenWhenTheDatabaseIsAskedAsOwner() {
        UUID org = org();
        Person ann = person(org);
        Person ben = person(org);
        UUID bensDevice = device(ben, "BLE_HEART_RATE_BAND");
        // a gap row skips the source rules, so this one is stopped by the composite foreign key itself
        assertThatThrownBy(() -> record(ann, bensDevice, "UNAVAILABLE", T0, null, null)).satisfies(t -> assertSqlState(t, FK));
        // a measured row is stopped even earlier, by the source/device rule, which looks only at the person's own devices
        assertThatThrownBy(() -> record(ann, bensDevice, "MEASURED", T0, 70, 0.9)).satisfies(t -> assertSqlState(t, CHECK));
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", ann.id())).isZero();
    }

    // ---------------------------------------------------------------------------------------- what a record may say

    @Test
    void measuredAndSimulatedDataCannotBeMixedUpWhateverTheApplicationDoes() {
        UUID org = org();
        Person p = person(org);
        UUID band = device(p, "BLE_HEART_RATE_BAND");
        UUID sim = device(p, "SIMULATOR");

        // the two correct pairs work
        record(p, band, "MEASURED", T0, 70, 0.9);
        record(p, sim, "SIMULATED", T0, 71, 0.9);
        // a simulator can never pass its data off as a measurement, and a real device can never be called simulated
        assertThatThrownBy(() -> record(p, sim, "MEASURED", T0.plusMinutes(1), 70, 0.9)).satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> record(p, band, "SIMULATED", T0.plusMinutes(1), 70, 0.9)).satisfies(t -> assertSqlState(t, CHECK));
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ? AND source = 'MEASURED' AND device_id = ?", p.id(), sim)).isZero();
    }

    @Test
    void everySourceHasItsOwnRules() {
        UUID org = org();
        Person p = person(org);
        UUID band = device(p, "BLE_HEART_RATE_BAND");

        assertThatThrownBy(() -> record(p, null, "MEASURED", T0, 70, 0.9)).as("measured needs a device").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> record(p, null, "SIMULATED", T0, 70, 0.9)).as("simulated needs a device").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> record(p, band, "USER_ENTERED", T0, 70, null)).as("typed-in data has no device").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> record(p, band, "MEASURED", T0, 70, null)).as("a device reading says how good it is").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> record(p, band, "MEASURED", T0, null, 0.9)).as("a reading without any value").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> record(p, band, "UNAVAILABLE", T0, 70, null)).as("a gap carries no value").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> record(p, band, "GUESSED", T0, 70, 0.9)).as("unknown source").satisfies(t -> assertSqlState(t, CHECK));

        record(p, null, "USER_ENTERED", T0, 80, null);
        record(p, band, "UNAVAILABLE", T0.plusMinutes(1), null, null);
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", p.id())).isEqualTo(2);
    }

    @Test
    void valuesOutsideThePossibleRangeAreRefusedByTheDatabase() {
        UUID org = org();
        Person p = person(org);
        UUID band = device(p, "BLE_HEART_RATE_BAND");
        String insert = "INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, %s, quality_score) VALUES (?, ?, ?, 'MEASURED', ?, ?, 0.9)";
        for (Object[] bad : new Object[][] {{"heart_rate_bpm", 300}, {"heart_rate_bpm", 5}, {"hrv_rmssd_ms", -1}, {"hrv_rmssd_ms", 900},
                {"respiration_rate_bpm", 100}, {"skin_temperature_c", 50}, {"skin_temperature_c", 10}, {"eda_microsiemens", 500}, {"steps", -3}}) {
            assertThatThrownBy(() -> Database.ownerUpdate(insert.formatted(bad[0]), p.org(), p.id(), band, T0, bad[1]))
                    .as(bad[0] + " = " + bad[1]).satisfies(t -> assertSqlState(t, CHECK));
        }
        assertThatThrownBy(() -> Database.ownerUpdate("INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, heart_rate_bpm, quality_score) "
                + "VALUES (?, ?, ?, 'MEASURED', ?, 70, 1.5)", p.org(), p.id(), band, T0)).as("quality above 1").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> Database.ownerUpdate("INSERT INTO biometric_records (org_id, user_id, device_id, source, recorded_at, window_seconds, heart_rate_bpm, quality_score) "
                + "VALUES (?, ?, ?, 'MEASURED', ?, 0, 70, 0.9)", p.org(), p.id(), band, T0)).as("empty window").satisfies(t -> assertSqlState(t, CHECK));
    }

    @Test
    void theSameWindowOfTheSameDeviceCanOnlyBeStoredOnce() {
        UUID org = org();
        Person p = person(org);
        UUID band = device(p, "BLE_HEART_RATE_BAND");
        record(p, band, "MEASURED", T0, 70, 0.9);
        assertThatThrownBy(() -> record(p, band, "MEASURED", T0, 99, 0.9)).satisfies(t -> assertSqlState(t, UNIQUE));
        record(p, band, "MEASURED", T0.plusMinutes(1), 70, 0.9);   // another minute is fine

        // typed-in data has no device (NULL): two of them in the same minute are still duplicates
        record(p, null, "USER_ENTERED", T0, 80, null);
        assertThatThrownBy(() -> record(p, null, "USER_ENTERED", T0, 81, null)).satisfies(t -> assertSqlState(t, UNIQUE));
    }

    // ---------------------------------------------------------------------------------------- append only, job only

    @Test
    void consentIsAppendOnlyForThePersonAndEvenForTheOwner() throws Exception {
        UUID org = org();
        Person p = person(org);
        try (Connection c = as(p)) {
            assertThat(update(c, "INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version) VALUES (?, ?, 'BIOMETRIC_PROCESSING', true, '1')", org, p.id())).isEqualTo(1);
            assertThat(update(c, "INSERT INTO consent_records (org_id, user_id, purpose, granted, policy_version) VALUES (?, ?, 'BIOMETRIC_PROCESSING', false, '1')", org, p.id())).isEqualTo(1);
        }
        try (Connection c = as(p)) {
            assertThatThrownBy(() -> update(c, "UPDATE consent_records SET granted = true")).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = as(p)) {
            assertThatThrownBy(() -> update(c, "DELETE FROM consent_records")).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        for (String sql : List.of("UPDATE consent_records SET granted = true", "DELETE FROM consent_records", "TRUNCATE consent_records")) {
            assertThatThrownBy(() -> Database.ownerUpdate(sql)).as("even the owner: " + sql)
                    .satisfies(t -> assertThat(rootMessage(t)).contains("append-only"));
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM consent_records WHERE user_id = ?", p.id())).isEqualTo(2);
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return String.valueOf(t.getMessage());
    }

    @Test
    void aRawSummaryCanNeverBeEditedAndOnlyTheRetentionJobCanDeleteIt() throws Exception {
        UUID org = org();
        Person p = person(org);
        UUID band = device(p, "BLE_HEART_RATE_BAND");
        record(p, band, "MEASURED", T0, 70, 0.9);

        try (Connection c = as(p)) {
            assertThatThrownBy(() -> update(c, "UPDATE biometric_records SET heart_rate_bpm = 60")).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = as(p)) {
            assertThat(update(c, "DELETE FROM biometric_records")).as("the person cannot delete their own summaries through the database").isZero();
        }
        try (Connection c = asOrgOnly(org)) {
            assertThat(update(c, "DELETE FROM biometric_records")).isZero();
        }
        try (Connection c = Database.app()) { // no context at all
            assertThat(update(c, "DELETE FROM biometric_records")).isZero();
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", p.id())).isEqualTo(1);

        try (Connection c = asJob()) {
            assertThatThrownBy(() -> update(c, "INSERT INTO biometric_records (org_id, user_id, source, recorded_at, heart_rate_bpm) VALUES (?, ?, 'USER_ENTERED', ?, 70)",
                    org, p.id(), T0.plusDays(1))).as("the job cannot create raw summaries").satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThatThrownBy(() -> update(c, "UPDATE biometric_records SET heart_rate_bpm = 60")).as("the job cannot edit them").satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThat(update(c, "DELETE FROM biometric_records WHERE user_id = ?", p.id())).isEqualTo(1);
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM biometric_records WHERE user_id = ?", p.id())).isZero();
    }

    @Test
    void dailySummariesAreWrittenAndExpiredOnlyByTheRetentionJob() throws Exception {
        UUID org = org();
        Person p = person(org);
        try (Connection c = as(p)) {
            assertThatThrownBy(() -> update(c, "INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count) VALUES (?, ?, DATE '2026-01-01', 'MEASURED', 5)",
                    org, p.id())).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = asJob()) {
            assertThat(update(c, "INSERT INTO biometric_daily_summaries (org_id, user_id, day, source, sample_count) VALUES (?, ?, DATE '2026-01-01', 'MEASURED', 5)",
                    org, p.id())).isEqualTo(1);
            assertThatThrownBy(() -> update(c, "UPDATE biometric_daily_summaries SET sample_count = 1")).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        try (Connection c = as(p)) {
            assertThat(Database.count(c, "SELECT count(*) FROM biometric_daily_summaries")).isEqualTo(1);
            assertThat(update(c, "DELETE FROM biometric_daily_summaries")).as("the person cannot delete them").isZero();
        }
        try (Connection c = asJob()) {
            assertThat(update(c, "DELETE FROM biometric_daily_summaries WHERE user_id = ?", p.id())).isEqualTo(1);
        }
    }

    @Test
    void tablesThatNothingWritesYetAreReadOnlyForTheApplicationRole() throws Exception {
        UUID org = org();
        Person p = person(org);
        for (String sql : List.of(
                "INSERT INTO user_baselines (org_id, user_id, metric, mean_value, std_dev, sample_count, window_days) VALUES ('%1$s', '%2$s', 'HEART_RATE', 60, 5, 10, 7)",
                "INSERT INTO wellness_recommendations (org_id, user_id, category, title, body, origin) VALUES ('%1$s', '%2$s', 'BREAK', 't', 'b', 'MANUAL')",
                "INSERT INTO notifications (org_id, user_id, type, title, body) VALUES ('%1$s', '%2$s', 'T', 't', 'b')",
                "INSERT INTO reports (org_id, requested_by, report_type, period_start, period_end) VALUES ('%1$s', '%2$s', 'PERSONAL_SUMMARY', DATE '2026-01-01', DATE '2026-01-02')",
                "INSERT INTO model_versions (name, version, algorithm, intended_use, training_data, limitations) VALUES ('n', 'v', 'a', 'i', 't', 'l')")) {
            try (Connection c = as(p)) {
                assertThatThrownBy(() -> update(c, sql.formatted(org, p.id()))).as(sql).satisfies(t -> assertSqlState(t, PRIVILEGE));
            }
        }
    }

    /**
     * V7: the analysis stores a result for the signed-in person. The database allows exactly that: add a row for yourself,
     * read your own, delete your own. Not a row for someone else, not an edit (a result is what was said at that moment), not
     * for an organisation without a person, not for a background job, and nobody else sees or deletes it.
     */
    @Test
    void aStoredResultCanBeAddedAndDeletedByItsPersonOnlyAndNeverEdited() throws Exception {
        UUID org = org();
        Person ann = person(org);
        Person ben = person(org);
        UUID model = model();
        String insert = "INSERT INTO stress_predictions (org_id, user_id, model_version_id, window_start, window_end, stress_index, level, confidence, data_basis, input_record_count) "
                + "VALUES (?, ?, ?, ?, ?, 40, 'LOW', 0.5, 'MEASURED', 1)";

        try (Connection c = as(ann)) {
            assertThat(update(c, insert, org, ann.id(), model, T0, T0.plusMinutes(5))).as("their own result").isEqualTo(1);
            assertThatThrownBy(() -> update(c, insert, org, ben.id(), model, T0, T0.plusMinutes(5))).as("a result for a colleague")
                    .satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThatThrownBy(() -> update(c, "UPDATE stress_predictions SET stress_index = 1")).as("a result is never edited")
                    .satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThat(Database.count(c, "SELECT count(*) FROM stress_predictions")).isEqualTo(1);
        }
        try (Connection c = as(ben)) {
            assertThat(Database.count(c, "SELECT count(*) FROM stress_predictions")).as("a colleague sees nothing").isZero();
            assertThat(update(c, "DELETE FROM stress_predictions")).as("and deletes nothing").isZero();
        }
        try (Connection c = asOrgOnly(org)) {
            assertThat(Database.count(c, "SELECT count(*) FROM stress_predictions")).as("the organisation as such sees nothing").isZero();
            assertThatThrownBy(() -> update(c, insert, org, ann.id(), model, T0, T0.plusMinutes(5))).satisfies(t -> assertSqlState(t, PRIVILEGE));
            assertThat(update(c, "DELETE FROM stress_predictions")).isZero();
        }
        try (Connection c = asJob()) {
            assertThat(Database.count(c, "SELECT count(*) FROM stress_predictions")).as("not even the retention job").isZero();
            assertThat(update(c, "DELETE FROM stress_predictions")).isZero();
        }
        try (Connection c = Database.app()) { // no context at all
            assertThat(Database.count(c, "SELECT count(*) FROM stress_predictions")).isZero();
            assertThatThrownBy(() -> update(c, insert, org, ann.id(), model, T0, T0.plusMinutes(5))).satisfies(t -> assertSqlState(t, PRIVILEGE));
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM stress_predictions WHERE user_id = ?", ann.id())).isEqualTo(1);
        try (Connection c = as(ann)) {
            assertThat(update(c, "DELETE FROM stress_predictions")).as("they may delete their own").isEqualTo(1);
        }
        assertThat(Database.ownerCount("SELECT count(*) FROM stress_predictions WHERE user_id = ?", ann.id())).isZero();
    }

    @Test
    void modelCardsCannotMakeAClinicalClaimWithoutAReference() {
        String base = "INSERT INTO model_versions (name, version, algorithm, status, activated_at, intended_use, training_data, limitations, clinically_validated, validation_reference) "
                + "VALUES (?, '1', 'X', ?, ?, 'i', 't', 'l', ?, ?)";
        String name = "card-" + UUID.randomUUID();
        assertThatThrownBy(() -> Database.ownerUpdate(base, name, "CANDIDATE", null, true, null)).as("clinical claim without reference").satisfies(t -> assertSqlState(t, CHECK));
        assertThatThrownBy(() -> Database.ownerUpdate(base, name, "ACTIVE", null, false, null)).as("active without activation time").satisfies(t -> assertSqlState(t, CHECK));
        Database.ownerUpdate(base, name, "ACTIVE", T0, false, null);
        assertThatThrownBy(() -> Database.ownerUpdate(base.replace("'1'", "'2'"), name, "ACTIVE", T0, false, null)).as("two active versions of one model").satisfies(t -> assertSqlState(t, UNIQUE));
    }

    @Test
    void aWellnessRecommendationCanOnlyPointAtAPredictionOfTheSamePerson() {
        UUID org = org();
        Person ann = person(org);
        Person ben = person(org);
        UUID model = model();
        UUID prediction = UUID.randomUUID();
        Database.ownerUpdate("INSERT INTO stress_predictions (id, org_id, user_id, model_version_id, window_start, window_end, stress_index, level, confidence, data_basis, input_record_count) "
                + "VALUES (?, ?, ?, ?, ?, ?, 40, 'LOW', 0.5, 'SIMULATED', 1)", prediction, org, ann.id(), model, T0, T0.plusMinutes(5));
        assertThatThrownBy(() -> Database.ownerUpdate("INSERT INTO wellness_recommendations (org_id, user_id, prediction_id, category, title, body, origin) VALUES (?, ?, ?, 'BREAK', 't', 'b', 'MODEL')",
                org, ben.id(), prediction)).satisfies(t -> assertSqlState(t, FK));
    }
}
