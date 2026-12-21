package com.hospital.management;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SafeStartupTest {
    @Test
    void safeProfileExcludesAllWritingRunnersAndPinsSchemaSettings() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles("safe-startup");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("unsafeOverrides", Map.of(
                    "spring.jpa.hibernate.ddl-auto", "update", "spring.sql.init.mode", "always")));
            new SafeStartupInitializer().initialize(context);
            context.register(ActiveAppointmentSlotMigration.class, DoctorApprovalMigration.class, AdminBootstrapRunner.class);
            context.refresh();
            assertTrue(context.getBeansOfType(ActiveAppointmentSlotMigration.class).isEmpty());
            assertTrue(context.getBeansOfType(DoctorApprovalMigration.class).isEmpty());
            assertTrue(context.getBeansOfType(AdminBootstrapRunner.class).isEmpty());
            assertEquals("validate", context.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto"));
            assertEquals("never", context.getEnvironment().getProperty("spring.sql.init.mode"));
            assertEquals("false", context.getEnvironment().getProperty("spring.flyway.enabled"));
        }
    }

    @Test
    void schemaVerifierReadsExistingStructureAndRejectsMissingConstraint() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:safe-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE appointments (doctor_id BIGINT, appointment_time TIMESTAMP, status VARCHAR(30), " +
                "active_doctor_id BIGINT GENERATED ALWAYS AS (CASE WHEN status = 'CANCELLED' THEN NULL ELSE doctor_id END))");
        var verifier = new SafeSchemaVerifier(source);
        assertThrows(IllegalStateException.class, () -> verifier.run(null));
        jdbc.execute("CREATE UNIQUE INDEX uq_active ON appointments(active_doctor_id, appointment_time)");
        jdbc.update("INSERT INTO appointments(doctor_id, appointment_time, status) VALUES (1, CURRENT_TIMESTAMP, 'CANCELLED')");
        verifier.run(null);
        verifier.run(null);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM appointments", Integer.class));
    }
}
