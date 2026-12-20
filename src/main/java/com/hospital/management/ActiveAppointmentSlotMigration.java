package com.hospital.management;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Keeps the per-doctor slot unique while allowing a cancelled slot to be booked again. */
@Component
@Order(1)
class ActiveAppointmentSlotMigration implements ApplicationRunner {
    private static final Set<String> OLD_SLOT_COLUMNS = Set.of("doctor_id", "appointment_time");
    private static final Set<String> ACTIVE_SLOT_COLUMNS = Set.of("active_doctor_id", "appointment_time");

    private final DataSource dataSource;

    ActiveAppointmentSlotMigration(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            if (!"MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) return;
            String catalog = connection.getCatalog();
            if (!hasColumn(connection.getMetaData(), catalog, "active_doctor_id")) {
                statement.executeUpdate("ALTER TABLE appointments ADD COLUMN active_doctor_id BIGINT " +
                        "GENERATED ALWAYS AS (CASE WHEN status = 'CANCELLED' THEN NULL ELSE doctor_id END) STORED");
            }

            Map<String, IndexInfo> indexes = indexes(connection.getMetaData(), catalog);
            Set<String> oldSlotIndexes = new HashSet<>();
            for (Map.Entry<String, IndexInfo> entry : indexes.entrySet()) {
                if (entry.getValue().unique && entry.getValue().columns().equals(OLD_SLOT_COLUMNS)) {
                    oldSlotIndexes.add(entry.getKey());
                }
            }

            boolean doctorForeignKeyIndexExists = indexes.entrySet().stream()
                    .anyMatch(entry -> !oldSlotIndexes.contains(entry.getKey()) &&
                            "doctor_id".equals(entry.getValue().firstColumn()));
            if (!doctorForeignKeyIndexExists) {
                statement.executeUpdate("CREATE INDEX ix_appointments_doctor_fk ON appointments(doctor_id)");
            }
            for (String indexName : oldSlotIndexes) {
                if (!indexName.matches("[A-Za-z0-9_$]+")) {
                    throw new IllegalStateException("Unexpected appointment index name");
                }
                statement.executeUpdate("ALTER TABLE appointments DROP INDEX `" + indexName + "`");
            }

            indexes = indexes(connection.getMetaData(), catalog);
            boolean activeSlotIndexExists = indexes.values().stream()
                    .anyMatch(index -> index.unique && index.columns().equals(ACTIVE_SLOT_COLUMNS));
            if (!activeSlotIndexExists) {
                statement.executeUpdate("CREATE UNIQUE INDEX uq_appointments_active_slot " +
                        "ON appointments(active_doctor_id, appointment_time)");
            }
        }
    }

    private boolean hasColumn(DatabaseMetaData metadata, String catalog, String column) throws Exception {
        try (ResultSet rows = metadata.getColumns(catalog, null, "appointments", null)) {
            while (rows.next()) {
                if (column.equalsIgnoreCase(rows.getString("COLUMN_NAME"))) return true;
            }
        }
        return false;
    }

    private Map<String, IndexInfo> indexes(DatabaseMetaData metadata, String catalog) throws Exception {
        Map<String, IndexInfo> result = new HashMap<>();
        try (ResultSet rows = metadata.getIndexInfo(catalog, null, "appointments", false, false)) {
            while (rows.next()) {
                String name = rows.getString("INDEX_NAME");
                String column = rows.getString("COLUMN_NAME");
                if (name == null || column == null) continue;
                boolean unique = !rows.getBoolean("NON_UNIQUE");
                IndexInfo index = result.computeIfAbsent(name, ignored -> new IndexInfo(unique));
                index.orderedColumns.put(rows.getShort("ORDINAL_POSITION"), column.toLowerCase(Locale.ROOT));
            }
        }
        return result;
    }

    private static final class IndexInfo {
        private final boolean unique;
        private final Map<Short, String> orderedColumns = new TreeMap<>();

        private IndexInfo(boolean unique) {
            this.unique = unique;
        }

        private Set<String> columns() {
            return new HashSet<>(orderedColumns.values());
        }

        private String firstColumn() {
            return orderedColumns.isEmpty() ? null : orderedColumns.values().iterator().next();
        }
    }
}
