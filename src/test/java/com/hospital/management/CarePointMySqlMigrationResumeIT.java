package com.hospital.management;

import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Resume only the verified, empty V2 test schema. Never reset or repair it. */
@EnabledIfSystemProperty(named = "carepoint.mysql.resume", matches = "true")
@ActiveProfiles("migration-test")
@SpringBootTest(classes = CarePointMySqlMigrationResumeIT.ResumeConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/carepoint_migration_test",
                "spring.datasource.username=carepoint_test",
                "spring.datasource.password=${CAREPOINT_MIGRATION_TEST_PASSWORD}",
                "spring.flyway.url=jdbc:mysql://127.0.0.1:3306/carepoint_migration_test",
                "spring.flyway.user=carepoint_test",
                "spring.flyway.password=${CAREPOINT_MIGRATION_TEST_PASSWORD}",
                "spring.flyway.enabled=true", "spring.flyway.target=3",
                "spring.flyway.schemas=carepoint_migration_test",
                "spring.flyway.default-schema=carepoint_migration_test",
                "spring.flyway.create-schemas=false", "spring.flyway.baseline-on-migrate=false",
                "spring.flyway.clean-disabled=true", "spring.flyway.validate-on-migrate=true",
                "spring.flyway.ignore-migration-patterns=*:pending",
                "spring.flyway.locations=classpath:db/migration",
                "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never"
        })
class CarePointMySqlMigrationResumeIT {
    private static final String DATABASE = "carepoint_migration_test";
    private static final Set<String> TABLES = Set.of("users", "doctor_availability_slots", "appointments",
            "medical_record", "medical_record_audits", "invoice");
    private static final Set<String> FOREIGN_KEYS = Set.of(
            "doctor_availability_slots.doctor_id->users.id",
            "appointments.patient_id->users.id", "appointments.doctor_id->users.id",
            "appointments.availability_slot_id->doctor_availability_slots.id",
            "medical_record.patient_id->users.id", "medical_record.doctor_id->users.id",
            "medical_record.appointment_id->appointments.id",
            "medical_record_audits.record_id->medical_record.id", "medical_record_audits.changed_by_id->users.id",
            "invoice.appointment_id->appointments.id");

    // Explicit configuration only. No application component scan or startup runners.
    @Configuration(proxyBeanMethods = false)
    @Profile("migration-test")
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = User.class)
    static class ResumeConfiguration {
        @Bean
        FlywayMigrationStrategy validateV2WithoutMigrating(DataSource applicationDataSource) {
            return flyway -> {
                DataSource migrationDataSource = flyway.getConfiguration().getDataSource();
                verifyTarget(migrationDataSource);
                verifyTarget(applicationDataSource);
                require(Arrays.equals(new String[]{DATABASE}, flyway.getConfiguration().getSchemas())
                                && DATABASE.equals(flyway.getConfiguration().getDefaultSchema()),
                        "Unexpected Flyway schema configuration.");
                JdbcTemplate jdbc = new JdbcTemplate(migrationDataSource);
                verifyV2History(jdbc, flyway);
                verifyV2Structure(jdbc);
                verifyEmptyTables(jdbc);
                // Do not migrate here. Hibernate validates the existing V2 schema next.
            };
        }
    }

    @Autowired Flyway flyway;
    @Autowired EntityManagerFactory entityManagerFactory;

    @Test
    void resumeFromV2AndVerifyBackfillAndBookingHistory() {
        JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        assertEquals(6, entityManagerFactory.getMetamodel().getEntities().size());
        // Recheck immediately before writing fixtures. Leave all data in place on failure.
        verifyV2History(jdbc, flyway);
        verifyEmptyTables(jdbc);
        long patient = insertUser(jdbc, "resume-patient", "PATIENT", null);
        insertUser(jdbc, "resume-patient-status", "PATIENT", "REJECTED");
        long doctor = insertUser(jdbc, "resume-doctor-null", "DOCTOR", null);
        insertUser(jdbc, "resume-doctor-approved", "DOCTOR", "APPROVED");
        insertUser(jdbc, "resume-doctor-rejected", "DOCTOR", "REJECTED");
        insertUser(jdbc, "resume-doctor-pending", "DOCTOR", "PENDING");

        assertEquals(1, flyway.migrate().migrationsExecuted);
        assertEquals("PENDING", approval(jdbc, "resume-doctor-null"));
        assertEquals("APPROVED", approval(jdbc, "resume-doctor-approved"));
        assertEquals("REJECTED", approval(jdbc, "resume-doctor-rejected"));
        assertEquals("PENDING", approval(jdbc, "resume-doctor-pending"));
        assertNull(approval(jdbc, "resume-patient"));
        assertEquals("REJECTED", approval(jdbc, "resume-patient-status"));

        Timestamp start = Timestamp.valueOf(LocalDateTime.of(2035, 1, 15, 10, 0));
        Timestamp end = Timestamp.valueOf(LocalDateTime.of(2035, 1, 15, 10, 30));
        jdbc.update("INSERT INTO doctor_availability_slots (doctor_id, start_time, end_time) VALUES (?, ?, ?)", doctor, start, end);
        long slot = jdbc.queryForObject("SELECT id FROM doctor_availability_slots WHERE doctor_id = ?", Long.class, doctor);
        insertAppointment(jdbc, patient, doctor, slot, start);
        assertThrows(DuplicateKeyException.class, () -> insertAppointment(jdbc, patient, doctor, slot, start));
        long original = jdbc.queryForObject("SELECT id FROM appointments WHERE doctor_id = ? AND status = 'BOOKED'", Long.class, doctor);
        assertEquals(1, jdbc.update("UPDATE appointments SET status = 'CANCELLED', availability_slot_id = NULL WHERE id = ? AND status = 'BOOKED'", original));
        insertAppointment(jdbc, patient, doctor, slot, start);
        assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM appointments WHERE id = ? AND status = 'CANCELLED' AND active_doctor_id IS NULL", original));
        assertEquals(1L, count(jdbc, "SELECT COUNT(*) FROM appointments WHERE doctor_id = ? AND status = 'BOOKED' AND active_doctor_id = ?", doctor, doctor));
        assertEquals(2L, count(jdbc, "SELECT COUNT(*) FROM appointments WHERE doctor_id = ?", doctor));
        assertThrows(DuplicateKeyException.class, () -> insertAppointment(jdbc, patient, doctor, slot, start));

        assertEquals(List.of("1", "2", "3"), versions(jdbc));
        assertEquals(3L, count(jdbc, "SELECT COUNT(*) FROM flyway_schema_history"));
        assertEquals(3L, count(jdbc, "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1 AND type = 'SQL' AND checksum IS NOT NULL"));
        flyway.validate();
        assertEquals(0, flyway.migrate().migrationsExecuted);
        assertEquals(List.of("1", "2", "3"), versions(jdbc));
    }

    private static void verifyTarget(DataSource dataSource) {
        require(dataSource != null, "Missing migration datasource.");
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT DATABASE(), CURRENT_USER(), VERSION()")) {
            require(result.next() && DATABASE.equals(result.getString(1))
                            && "carepoint_test@127.0.0.1".equals(result.getString(2))
                            && "8.0.46".equals(result.getString(3)) && !result.next(),
                    "Migration target verification failed.");
        } catch (SQLException failure) {
            throw new IllegalStateException("Migration target verification failed.");
        }
    }

    private record HistoryEntry(String version, String type, boolean success, Integer checksum) {}
    private record MigrationState(String version, String state) {}

    private static void verifyV2History(JdbcTemplate jdbc, Flyway flyway) {
        List<HistoryEntry> applied = jdbc.query("""
                SELECT version, type, success, checksum FROM flyway_schema_history ORDER BY installed_rank
                """, (rs, row) -> new HistoryEntry(rs.getString("version"), rs.getString("type"),
                rs.getBoolean("success"), rs.getObject("checksum", Integer.class)));
        List<MigrationState> resolved = Arrays.stream(flyway.info().all())
                .map(info -> new MigrationState(info.getVersion() == null ? "unversioned" : info.getVersion().getVersion(),
                        info.getState().name()))
                .toList();
        String diagnostic = " Applied history: " + applied + "; Flyway states: " + resolved + ".";
        require(applied.size() == 2 && "1".equals(applied.get(0).version()) && "2".equals(applied.get(1).version())
                        && applied.stream().allMatch(entry -> entry.success() && "SQL".equals(entry.type())
                        && entry.checksum() != null),
                "Expected exactly successful SQL migrations V1 and V2 with checksums; V3 must be unapplied." + diagnostic);
        require(resolved.equals(List.of(new MigrationState("1", "SUCCESS"), new MigrationState("2", "SUCCESS"),
                        new MigrationState("3", "PENDING"))),
                "Expected Flyway states V1=SUCCESS, V2=SUCCESS, V3=PENDING." + diagnostic);
        // Pending V3 is permitted by configuration; validate compares applied checksums to the files.
        flyway.validate();
    }

    private static void verifyV2Structure(JdbcTemplate jdbc) {
        Set<String> tables = new HashSet<>(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, String.class));
        require(tables.equals(TABLES), "Unexpected application tables.");
        Set<String> keys = new HashSet<>(jdbc.queryForList("""
                SELECT CONCAT(table_name, '.', column_name, '->', referenced_table_name, '.', referenced_column_name)
                FROM information_schema.key_column_usage
                WHERE table_schema = DATABASE() AND referenced_table_schema = DATABASE()
                  AND referenced_table_name IS NOT NULL
                """, String.class));
        require(keys.equals(FOREIGN_KEYS), "Unexpected foreign keys.");
        require(count(jdbc, """
                SELECT COUNT(*) FROM information_schema.key_column_usage
                WHERE table_schema = DATABASE() AND referenced_table_name IS NOT NULL
                  AND referenced_table_schema <> DATABASE()
                """) == 0, "Unexpected cross-schema foreign key.");
        String extra = jdbc.queryForObject("""
                SELECT extra FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'appointments' AND column_name = 'active_doctor_id'
                """, String.class);
        String expression = jdbc.queryForObject("""
                SELECT generation_expression FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'appointments' AND column_name = 'active_doctor_id'
                """, String.class);
        require(extra != null && extra.toUpperCase(Locale.ROOT).contains("STORED GENERATED")
                        && expression != null && expression.toLowerCase(Locale.ROOT).contains("cancelled")
                        && expression.toLowerCase(Locale.ROOT).contains("doctor_id"),
                "Unexpected generated column.");
        List<String> index = jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'appointments'
                  AND index_name = 'uq_appointments_active_slot' AND non_unique = 0 ORDER BY seq_in_index
                """, String.class);
        require(index.equals(List.of("active_doctor_id", "appointment_time")), "Unexpected active index.");
        require(count(jdbc, """
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'appointments' AND index_name = 'uq_appointments_doctor_time'
                """) == 0, "Legacy index remains present.");
    }

    private static void verifyEmptyTables(JdbcTemplate jdbc) {
        for (String table : TABLES) {
            require(count(jdbc, "SELECT COUNT(*) FROM `" + table + "`") == 0, "Application tables must be empty.");
        }
    }

    private static List<String> versions(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success = 1 AND version IS NOT NULL ORDER BY installed_rank", String.class);
    }

    private static long count(JdbcTemplate jdbc, String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        if (value == null) throw new IllegalStateException("Missing count.");
        return value;
    }

    private static long insertUser(JdbcTemplate jdbc, String fixture, String role, String approval) {
        String email = fixture + "@migration-test.invalid";
        jdbc.update("""
                INSERT INTO users (name, email, password, role, doctor_approval_status, enabled)
                VALUES (?, ?, 'fixture-only-no-login', ?, ?, 1)
                """, "Migration fixture " + fixture, email, role, approval);
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private static String approval(JdbcTemplate jdbc, String fixture) {
        return jdbc.queryForObject("SELECT doctor_approval_status FROM users WHERE email = ?", String.class,
                fixture + "@migration-test.invalid");
    }

    private static void insertAppointment(JdbcTemplate jdbc, long patient, long doctor, long slot, Timestamp start) {
        jdbc.update("""
                INSERT INTO appointments (patient_id, doctor_id, availability_slot_id, appointment_time, status, reason)
                VALUES (?, ?, ?, ?, 'BOOKED', 'Migration fixture')
                """, patient, doctor, slot, start);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
