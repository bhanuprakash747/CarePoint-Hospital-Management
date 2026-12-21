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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Read-only verification of the already migrated V3 test database. */
@EnabledIfSystemProperty(named = "carepoint.mysql.verify", matches = "true")
@ActiveProfiles("migration-test")
@SpringBootTest(classes = CarePointMySqlMigrationVerificationIT.VerificationConfiguration.class,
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
                "spring.flyway.locations=classpath:db/migration",
                "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never",
                "spring.data.jpa.repositories.enabled=false"
        })
class CarePointMySqlMigrationVerificationIT {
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

    // No application component scan. Override Boot's migration initializer with validation only.
    @Configuration(proxyBeanMethods = false)
    @Profile("migration-test")
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = User.class)
    static class VerificationConfiguration {
        @Bean
        FlywayMigrationStrategy validateExistingSchema(DataSource applicationDataSource) {
            return flyway -> {
                verifyTarget(flyway.getConfiguration().getDataSource());
                verifyTarget(applicationDataSource);
                require(Arrays.equals(new String[]{DATABASE}, flyway.getConfiguration().getSchemas())
                                && DATABASE.equals(flyway.getConfiguration().getDefaultSchema()),
                        "Unexpected Flyway schema configuration.");
                flyway.validate();
                verifyMigrationStates(flyway);
            };
        }
    }

    @Autowired Flyway flyway;
    @Autowired EntityManagerFactory entityManagerFactory;

    @Test
    void verifyExistingV3SchemaAndData() {
        JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        assertEquals(6, entityManagerFactory.getMetamodel().getEntities().size());
        verifyMigrationStates(flyway);
        assertEquals(List.of("1", "2", "3"), jdbc.queryForList(
                "SELECT version FROM flyway_schema_history ORDER BY installed_rank", String.class));
        assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM flyway_schema_history WHERE success <> 1 OR checksum IS NULL"));

        Set<String> tables = Set.copyOf(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' AND table_name <> 'flyway_schema_history'
                """, String.class));
        assertEquals(TABLES, tables);
        List<String> foreignKeys = jdbc.query("""
                SELECT table_name, column_name, referenced_table_schema, referenced_table_name, referenced_column_name
                FROM information_schema.key_column_usage
                WHERE table_schema = DATABASE() AND referenced_table_name IS NOT NULL
                """, (rs, row) -> {
            assertEquals(DATABASE, rs.getString("referenced_table_schema"));
            return rs.getString("table_name") + "." + rs.getString("column_name") + "->"
                    + rs.getString("referenced_table_name") + "." + rs.getString("referenced_column_name");
        });
        assertEquals(10, foreignKeys.size());
        assertEquals(FOREIGN_KEYS, Set.copyOf(foreignKeys));

        var column = jdbc.queryForMap("""
                SELECT extra, generation_expression FROM information_schema.columns
                WHERE table_schema = DATABASE() AND table_name = 'appointments' AND column_name = 'active_doctor_id'
                """);
        assertTrue(column.get("extra").toString().toUpperCase(Locale.ROOT).contains("STORED GENERATED"));
        String expression = column.get("generation_expression").toString().toLowerCase(Locale.ROOT)
                .replace("`", "").replace("\\", "").replaceAll("\\s+", "");
        assertTrue(expression.contains("status") && expression.contains("'cancelled'")
                && expression.contains("thennullelse") && expression.contains("doctor_id"),
                "Unexpected active_doctor_id generation expression.");
        List<String> indexColumns = jdbc.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'appointments'
                  AND index_name = 'uq_appointments_active_slot' AND non_unique = 0
                ORDER BY seq_in_index
                """, String.class);
        assertEquals(List.of("active_doctor_id", "appointment_time"), indexColumns);
        assertEquals(0L, count(jdbc, """
                SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()
                  AND table_name = 'appointments' AND index_name = 'uq_appointments_doctor_time'
                """));
        assertEquals(0L, count(jdbc, "SELECT COUNT(*) FROM users WHERE role = 'DOCTOR' AND doctor_approval_status IS NULL"));
        assertEquals(0L, count(jdbc, """
                SELECT COUNT(*) FROM appointments WHERE
                  (status = 'CANCELLED' AND active_doctor_id IS NOT NULL) OR
                  ((status IS NULL OR status <> 'CANCELLED') AND NOT (active_doctor_id <=> doctor_id))
                """));
        assertEquals(0L, count(jdbc, """
                SELECT COUNT(*) FROM (
                  SELECT active_doctor_id, appointment_time FROM appointments WHERE active_doctor_id IS NOT NULL
                  GROUP BY active_doctor_id, appointment_time HAVING COUNT(*) > 1
                ) duplicates
                """));
        // Paired rows are evidence of rebooking, not proof of the historical operations.
        assertTrue(count(jdbc, """
                SELECT COUNT(*) FROM appointments WHERE status = 'CANCELLED' AND active_doctor_id IS NULL
                """) > 0, "No cancelled appointment history found.");
        assertTrue(count(jdbc, """
                SELECT COUNT(*) FROM appointments cancelled JOIN appointments active
                  ON active.doctor_id = cancelled.doctor_id AND active.patient_id = cancelled.patient_id
                  AND active.appointment_time = cancelled.appointment_time AND active.id <> cancelled.id
                WHERE cancelled.status = 'CANCELLED' AND cancelled.active_doctor_id IS NULL
                  AND active.status IN ('BOOKED', 'CONFIRMED', 'COMPLETED')
                  AND active.active_doctor_id = active.doctor_id
                """) > 0, "No matching cancelled and active appointment pair found.");
    }

    private static void verifyTarget(DataSource dataSource) {
        require(dataSource != null, "Missing migration datasource.");
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT DATABASE(), CURRENT_USER(), VERSION()")) {
            require(result.next() && DATABASE.equals(result.getString(1))
                            && "carepoint_test@127.0.0.1".equals(result.getString(2))
                            && "8.0.46".equals(result.getString(3)),
                    "Unexpected database identity or MySQL version.");
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not verify migration datasource identity.");
        }
    }

    private static void verifyMigrationStates(Flyway flyway) {
        List<String> states = Arrays.stream(flyway.info().all()).map(info ->
                (info.getVersion() == null ? "unversioned" : info.getVersion().toString()) + ":" + info.getState().name())
                .collect(Collectors.toList());
        require(states.equals(List.of("1:SUCCESS", "2:SUCCESS", "3:SUCCESS")),
                "Expected [1:SUCCESS, 2:SUCCESS, 3:SUCCESS], actual " + states);
        require(flyway.info().pending().length == 0, "Unexpected pending migrations.");
    }

    private static long count(JdbcTemplate jdbc, String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
