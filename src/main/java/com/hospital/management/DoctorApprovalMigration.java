package com.hospital.management;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Existing doctors require an explicit approval after the approval workflow is introduced. */
@Component
@Profile("!safe-startup")
@Order(2)
class DoctorApprovalMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;

    DoctorApprovalMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        jdbc.update("UPDATE users SET doctor_approval_status = 'PENDING' " +
                "WHERE role = 'DOCTOR' AND doctor_approval_status IS NULL");
    }
}
