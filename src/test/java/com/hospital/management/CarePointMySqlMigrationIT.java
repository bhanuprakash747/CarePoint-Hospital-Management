package com.hospital.management;

import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Requires explicit opt-in and an empty, separately provisioned test schema. */
@EnabledIfSystemProperty(named = "carepoint.mysql.migration", matches = "true")
@ActiveProfiles("migration-test")
@SpringBootTest(classes = CarePointMySqlMigrationIT.MigrationConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.datasource.url=jdbc:mysql://127.0.0.1:3306/carepoint_migration_test",
                "spring.datasource.username=carepoint_test",
                "spring.datasource.password=${CAREPOINT_MIGRATION_TEST_PASSWORD}",
                "spring.flyway.url=jdbc:mysql://127.0.0.1:3306/carepoint_migration_test",
                "spring.flyway.user=carepoint_test",
                "spring.flyway.password=${CAREPOINT_MIGRATION_TEST_PASSWORD}",
                "spring.flyway.enabled=true", "spring.flyway.target=2",
                "spring.flyway.schemas=carepoint_migration_test",
                "spring.flyway.default-schema=carepoint_migration_test",
                "spring.flyway.create-schemas=false", "spring.flyway.baseline-on-migrate=false",
                "spring.flyway.clean-disabled=true", "spring.flyway.validate-on-migrate=true",
                "spring.flyway.locations=classpath:db/migration",
                "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never"
        })
class CarePointMySqlMigrationIT {
    // No application component scan. Startup migration and bootstrap runners are not registered.
    // A regular explicit configuration prevents SpringBootTest from also finding
    // HospitalApplication. The profile keeps it out of ordinary component scans.
    @Configuration(proxyBeanMethods = false)
    @Profile("migration-test")
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = User.class)
    static class MigrationConfiguration {
        @Bean
        FlywayMigrationStrategy freshSchemaOnly() {
            return flyway -> {
                DataSource verifiedDataSource = verifyMigrationTarget(flyway);
                // Refuse existing or partially migrated schemas. Never clean or repair them.
                JdbcTemplate migrationJdbc = new JdbcTemplate(verifiedDataSource);
                Long tables = migrationJdbc.queryForObject(
                        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()", Long.class);
                if (tables == null || tables != 0) {
                    throw new IllegalStateException("Migration test requires an empty test schema; no recovery was attempted.");
                }
                flyway.migrate();
            };
        }
    }

    private static DataSource verifyMigrationTarget(Flyway flyway) {
        DataSource dataSource = flyway.getConfiguration().getDataSource();
        if (dataSource == null) throw new IllegalStateException("Flyway target verification failed.");

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT DATABASE(), CURRENT_USER(), VERSION()")) {
            if (!result.next() || !"carepoint_migration_test".equals(result.getString(1))
                    || !"carepoint_test@127.0.0.1".equals(result.getString(2))
                    || !"8.0.46".equals(result.getString(3)) || result.next()) {
                throw new IllegalStateException("Flyway target verification failed.");
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Flyway target verification failed.");
        }

        if (!Arrays.equals(new String[]{"carepoint_migration_test"}, flyway.getConfiguration().getSchemas())
                || !"carepoint_migration_test".equals(flyway.getConfiguration().getDefaultSchema())) {
            throw new IllegalStateException("Flyway schema configuration verification failed.");
        }
        return dataSource;
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired Flyway initialFlyway;

    @Test
    void migrationsAndBackfillPreserveAppointmentHistory() {
        assertEquals("carepoint_migration_test", jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals("8.0.46", jdbc.queryForObject("SELECT VERSION()", String.class));
        // JPA has already started with ddl-auto=validate after Flyway reached V2.
        assertEquals(6, entityManagerFactory.getMetamodel().getEntities().size());
        assertEquals(List.of("1", "2"), versions());

        Set<String> tables = new HashSet<>(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, String.class));
        assertEquals(Set.of("users", "doctor_availability_slots", "appointments", "medical_record",
                "medical_record_audits", "invoice"), tables);

        Set<String> foreignKeys = new HashSet<>(jdbc.queryForList("""
                SELECT CONCAT(table_name, '.', column_name, '->', referenced_table_name, '.', referenced_column_name)
                FROM information_schema.key_column_usage
                WHERE table_schema = DATABASE() AND referenced_table_schema = DATABASE()
                  AND referenced_table_name IS NOT NULL
                """, String.class));
        assertEquals(Set.of(
                "doctor_availability_slots.doctor_id->users.id",
                "appointments.patient_id->users.id", "appointments.doctor_id->users.id",
                "appointments.availability_slot_id->doctor_availability_slots.id",
                "medical_record.patient_id->users.id", "medical_record.doctor_id->users.id",
                "medical_record.appointment_id->appointments.id",
                "medical_record_audits.record_id->medical_record.id", "medical_record_audits.changed_by_id->users.id",
                "invoice.appointment_id->appointments.id"), foreignKeys);

        String extra = jdbc.queryForObject("""
                SELECT extra FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'appointments' AND column_name = 'active_doctor_id'
                """, String.class);
        String expression = jdbc.queryForObject("""
                SELECT generation_expression FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'appointments' AND column_name = 'active_doctor_id'
                """, String.class);
        assertNotNull(extra);
        assertTrue(extra.toUpperCase().contains("STORED GENERATED"));
        assertNotNull(expression);
        assertTrue(expression.toLowerCase().contains("cancelled"));
        assertTrue(expression.toLowerCase().contains("doctor_id"));
        assertEquals(List.of("active_doctor_id", "appointment_time"), jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'appointments'
                  AND index_name = 'uq_appointments_active_slot' AND non_unique = 0
                ORDER BY seq_in_index
                """, String.class));
        assertEquals(0L, count("""
                SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'appointments'
                  AND index_name = 'uq_appointments_doctor_time'
                """));

        // Synthetic fixtures are inserted only after V2 and before V3.
        assertEquals(0L, count("SELECT COUNT(*) FROM users"));
        long patient = insertUser("patient", "PATIENT", null);
        long doctor = insertUser("doctor-null", "DOCTOR", null);
        insertUser("doctor-approved", "DOCTOR", "APPROVED");
        insertUser("doctor-rejected", "DOCTOR", "REJECTED");
        insertUser("doctor-pending", "DOCTOR", "PENDING");

        Flyway throughV3 = Flyway.configure()
                .dataSource(initialFlyway.getConfiguration().getDataSource())
                .locations("classpath:db/migration")
                .schemas("carepoint_migration_test").defaultSchema("carepoint_migration_test")
                .createSchemas(false).baselineOnMigrate(false).cleanDisabled(true)
                .validateOnMigrate(true).target("3").load();
        assertEquals(1, throughV3.migrate().migrationsExecuted);
        assertEquals("PENDING", approval("doctor-null"));
        assertEquals("APPROVED", approval("doctor-approved"));
        assertEquals("REJECTED", approval("doctor-rejected"));
        assertEquals("PENDING", approval("doctor-pending"));
        assertNull(approval("patient"));

        Timestamp start = Timestamp.valueOf(LocalDateTime.of(2035, 1, 15, 10, 0));
        Timestamp end = Timestamp.valueOf(LocalDateTime.of(2035, 1, 15, 10, 30));
        jdbc.update("INSERT INTO doctor_availability_slots (doctor_id, start_time, end_time) VALUES (?, ?, ?)", doctor, start, end);
        long slot = jdbc.queryForObject("SELECT id FROM doctor_availability_slots WHERE doctor_id = ?", Long.class, doctor);
        insertAppointment(patient, doctor, slot, start);
        assertThrows(DuplicateKeyException.class, () -> insertAppointment(patient, doctor, slot, start));
        long original = jdbc.queryForObject("SELECT id FROM appointments WHERE doctor_id = ? AND status = 'BOOKED'", Long.class, doctor);
        assertEquals(1, jdbc.update("""
                UPDATE appointments SET status = 'CANCELLED', availability_slot_id = NULL
                WHERE id = ? AND status = 'BOOKED'
                """, original));
        insertAppointment(patient, doctor, slot, start);
        assertEquals(1L, count("SELECT COUNT(*) FROM appointments WHERE id = ? AND status = 'CANCELLED' AND active_doctor_id IS NULL", original));
        assertEquals(1L, count("SELECT COUNT(*) FROM appointments WHERE doctor_id = ? AND status = 'BOOKED' AND active_doctor_id = ?", doctor, doctor));
        assertEquals(2L, count("SELECT COUNT(*) FROM appointments WHERE doctor_id = ?", doctor));
        assertThrows(DuplicateKeyException.class, () -> insertAppointment(patient, doctor, slot, start));

        assertEquals(List.of("1", "2", "3"), versions());
        throughV3.validate();
        assertEquals(0, throughV3.migrate().migrationsExecuted);
        assertEquals(List.of("1", "2", "3"), versions());
    }

    private List<String> versions() {
        return jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success = 1 AND version IS NOT NULL ORDER BY installed_rank", String.class);
    }

    private long count(String sql, Object... args) {
        Long result = jdbc.queryForObject(sql, Long.class, args);
        assertNotNull(result);
        return result;
    }

    private long insertUser(String fixture, String role, String approval) {
        String email = fixture + "@migration-test.invalid";
        jdbc.update("""
                INSERT INTO users (name, email, password, role, doctor_approval_status, enabled)
                VALUES (?, ?, 'fixture-only-no-login', ?, ?, 1)
                """, "Migration fixture " + fixture, email, role, approval);
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private String approval(String fixture) {
        return jdbc.queryForObject("SELECT doctor_approval_status FROM users WHERE email = ?", String.class,
                fixture + "@migration-test.invalid");
    }

    private void insertAppointment(long patient, long doctor, long slot, Timestamp start) {
        jdbc.update("""
                INSERT INTO appointments (patient_id, doctor_id, availability_slot_id, appointment_time, status, reason)
                VALUES (?, ?, ?, ?, 'BOOKED', 'Migration fixture')
                """, patient, doctor, slot, start);
    }
}
