package com.hospital.management;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AppointmentMigrationOrderTest {
    @Test void replacementIsCreatedBeforeLegacyRemovalAndRepeatIsQuiet() throws Exception {
        var fixture = new Fixture();
        var migration = new ActiveAppointmentSlotMigration(fixture.source);
        migration.run(null);
        assertEquals(2, fixture.commands.size(), fixture.commands.toString());
        assertTrue(fixture.commands.get(0).startsWith("CREATE UNIQUE INDEX"));
        assertTrue(fixture.commands.get(1).contains("DROP INDEX"));
        migration.run(null);
        assertEquals(2, fixture.commands.size());
    }

    @Test void failedReplacementLeavesLegacyIndexInPlace() throws Exception {
        var fixture = new Fixture();
        fixture.failCreate = true;
        assertThrows(SQLException.class, () -> new ActiveAppointmentSlotMigration(fixture.source).run(null));
        assertTrue(fixture.legacy);
        assertTrue(fixture.commands.stream().noneMatch(sql -> sql.contains("DROP INDEX")));
    }

    private static class Fixture {
        final DataSource source = mock(DataSource.class);
        final List<String> commands = new ArrayList<>();
        boolean legacy = true, replacement, failCreate;

        Fixture() throws Exception {
            Connection connection = mock(Connection.class);
            DatabaseMetaData metadata = mock(DatabaseMetaData.class);
            Statement statement = mock(Statement.class);
            PreparedStatement query = mock(PreparedStatement.class);
            when(source.getConnection()).thenReturn(connection);
            when(connection.getMetaData()).thenReturn(metadata);
            when(connection.getCatalog()).thenReturn("test");
            when(connection.createStatement()).thenReturn(statement);
            when(metadata.getDatabaseProductName()).thenReturn("MySQL");
            when(metadata.getColumns(anyString(), any(), anyString(), nullable(String.class)))
                    .thenAnswer(call -> rows(List.of(Map.of("IS_GENERATEDCOLUMN", "YES", "COLUMN_NAME", "active_doctor_id"))));
            when(connection.prepareStatement(anyString())).thenReturn(query);
            when(query.executeQuery()).thenAnswer(call -> rows(List.of(Map.of("1",
                    "case when (`status` = _utf8mb4'cancelled') then NULL else `doctor_id` end"))));
            when(metadata.getIndexInfo(anyString(), any(), anyString(), anyBoolean(), anyBoolean())).thenAnswer(call -> {
                List<Map<String, String>> indexes = new ArrayList<>();
                indexes.add(index("doctor", "doctor_id", "1", "false"));
                if (legacy) {
                    indexes.add(index("legacy", "doctor_id", "1", "false"));
                    indexes.add(index("legacy", "appointment_time", "2", "false"));
                }
                if (replacement) {
                    indexes.add(index("active", "active_doctor_id", "1", "false"));
                    indexes.add(index("active", "appointment_time", "2", "false"));
                }
                return rows(indexes);
            });
            when(statement.executeUpdate(anyString())).thenAnswer(call -> {
                String sql = call.getArgument(0);
                commands.add(sql);
                if (sql.startsWith("CREATE UNIQUE")) {
                    if (failCreate) throw new SQLException("simulated DDL failure");
                    replacement = true;
                }
                if (sql.contains("DROP INDEX")) legacy = false;
                return 0;
            });
        }

        private Map<String, String> index(String name, String column, String position, String nonUnique) {
            return Map.of("INDEX_NAME", name, "COLUMN_NAME", column, "ORDINAL_POSITION", position, "NON_UNIQUE", nonUnique);
        }

        private ResultSet rows(List<Map<String, String>> values) throws Exception {
            ResultSet result = mock(ResultSet.class);
            int[] cursor = {-1};
            when(result.next()).thenAnswer(call -> ++cursor[0] < values.size());
            when(result.getString(anyString())).thenAnswer(call -> values.get(cursor[0]).get(call.getArgument(0)));
            when(result.getString(1)).thenAnswer(call -> values.get(cursor[0]).get("1"));
            when(result.getShort("ORDINAL_POSITION")).thenAnswer(call -> Short.parseShort(values.get(cursor[0]).get("ORDINAL_POSITION")));
            return result;
        }
    }
}
