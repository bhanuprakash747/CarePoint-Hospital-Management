package com.hospital.management;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.DatabaseMetaData;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Read-only checks for the appointment constraint that Hibernate's entity validation does not cover. */
@Component
@Profile("safe-startup")
class SafeSchemaVerifier implements ApplicationRunner {
    private final DataSource dataSource;

    SafeSchemaVerifier(DataSource dataSource) { this.dataSource = dataSource; }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (var connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            if ("MySQL".equalsIgnoreCase(metadata.getDatabaseProductName())) {
                ActiveAppointmentSlotMigration.verifyGeneratedColumn(connection, connection.getCatalog());
            }
            boolean upper = metadata.storesUpperCaseIdentifiers();
            String table = upper ? "APPOINTMENTS" : "appointments";
            String column = upper ? "ACTIVE_DOCTOR_ID" : "active_doctor_id";
            try (var columns = metadata.getColumns(connection.getCatalog(), null, table, column)) {
                if (!columns.next() || !"YES".equalsIgnoreCase(columns.getString("IS_GENERATEDCOLUMN"))) {
                    throw new IllegalStateException("Safe startup requires the generated appointments.active_doctor_id column.");
                }
            }
            Map<String, Map<Short, String>> uniqueIndexes = new TreeMap<>();
            try (var indexes = metadata.getIndexInfo(connection.getCatalog(), null, table, true, false)) {
                while (indexes.next()) {
                    String name = indexes.getString("INDEX_NAME");
                    String field = indexes.getString("COLUMN_NAME");
                    if (name != null && field != null && !indexes.getBoolean("NON_UNIQUE")) {
                        uniqueIndexes.computeIfAbsent(name, ignored -> new TreeMap<>())
                                .put(indexes.getShort("ORDINAL_POSITION"), field.toLowerCase(Locale.ROOT));
                    }
                }
            }
            if (uniqueIndexes.values().stream().noneMatch(index -> List.copyOf(index.values())
                    .equals(List.of("active_doctor_id", "appointment_time")))) {
                throw new IllegalStateException("Safe startup requires the cancellation-aware appointment unique index.");
            }
        }
    }
}
