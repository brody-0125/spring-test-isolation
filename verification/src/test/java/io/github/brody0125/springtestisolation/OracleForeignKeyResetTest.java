package io.github.brody0125.springtestisolation;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jdbc.backend", matches = "oracle")
class OracleForeignKeyResetTest {
    @Test void enabledForeignKeyBlocksTruncateButWorkerUserCanBeDropped() throws Exception {
        var worker = new WorkerStore(
                Path.of(System.getProperty("springtestisolation.descriptor")), new Properties());
        try (worker) {
            try (var connection = worker.openWorkerJdbc(); var statement = connection.createStatement()) {
                assertEquals(21, connection.getMetaData().getDatabaseMajorVersion());
                connection.setAutoCommit(false);
                statement.execute("CREATE TABLE reset_control (id NUMBER PRIMARY KEY)");
                statement.executeUpdate("INSERT INTO reset_control VALUES (1)");
                connection.commit();
            }
            worker.reset();
            try (var connection = worker.openWorkerJdbc(); var statement = connection.createStatement()) {
                try (var rows = statement.executeQuery("SELECT COUNT(*) FROM reset_control")) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                }
                connection.setAutoCommit(false);
                statement.execute("CREATE TABLE reset_parent (id NUMBER PRIMARY KEY)");
                statement.execute("CREATE TABLE reset_child (id NUMBER PRIMARY KEY, parent_id NUMBER, "
                        + "CONSTRAINT reset_fk FOREIGN KEY (parent_id) REFERENCES reset_parent(id))");
                statement.executeUpdate("INSERT INTO reset_parent VALUES (1)");
                statement.executeUpdate("INSERT INTO reset_child VALUES (1, 1)");
                connection.commit();
            }

            SQLException failure = assertThrows(SQLException.class, worker::reset);
            assertEquals(2266, failure.getErrorCode(), failure.toString());
            try (var connection = worker.openWorkerJdbc(); var statement = connection.createStatement()) {
                connection.setAutoCommit(false);
                statement.executeUpdate("DELETE FROM reset_child");
                connection.commit();
            }
            // Emptying the child table does not make the parent's TRUNCATE legal.
            SQLException emptyChildFailure = assertThrows(SQLException.class, worker::reset);
            assertEquals(2266, emptyChildFailure.getErrorCode(), emptyChildFailure.toString());
            try (var connection = worker.openWorkerJdbc(); var statement = connection.createStatement()) {
                try (var rows = statement.executeQuery(
                        "SELECT status, validated FROM user_constraints WHERE constraint_name = 'RESET_FK'")) {
                    assertTrue(rows.next());
                    assertEquals("ENABLED", rows.getString(1));
                    assertEquals("VALIDATED", rows.getString(2));
                }
                try (var rows = statement.executeQuery("SELECT COUNT(*) FROM reset_parent")) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1));
                }
            }
            System.out.println("ORACLE_FK_RESET_EVIDENCE version=21 error=" + failure.getErrorCode()
                    + " constraint=ENABLED/VALIDATED control=empty");
        }
        // The administrator connection remains available after WorkerStore.close().
        try (var admin = worker.openAdminJdbc();
                var statement = admin.prepareStatement("SELECT COUNT(*) FROM all_users WHERE username = ?")) {
            statement.setString(1, worker.database.toUpperCase(Locale.ROOT));
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
        }
        System.out.println("ORACLE_FK_TEARDOWN_EVIDENCE absent=true");
    }
}
