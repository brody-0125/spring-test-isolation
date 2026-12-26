package io.github.brody0125.springtestisolation;

import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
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
        try (worker; var connection = worker.openWorkerJdbc(); var statement = connection.createStatement()) {
            assertEquals(21, connection.getMetaData().getDatabaseMajorVersion());
            System.out.println("ORACLE_VERSION " + connection.getMetaData().getDatabaseProductVersion());
            connection.setAutoCommit(false);
            statement.execute("CREATE TABLE reset_control (id NUMBER PRIMARY KEY)");
            statement.executeUpdate("INSERT INTO reset_control VALUES (1)");
            connection.commit();
            worker.reset();
            assertRows(statement, "reset_control", 0);

            statement.execute("CREATE TABLE reset_parent (id NUMBER PRIMARY KEY)");
            statement.execute("CREATE TABLE reset_child (id NUMBER PRIMARY KEY, parent_id NUMBER, "
                    + "CONSTRAINT reset_fk FOREIGN KEY (parent_id) REFERENCES reset_parent(id))");
            statement.executeUpdate("INSERT INTO reset_parent VALUES (1)");
            statement.executeUpdate("INSERT INTO reset_child VALUES (1, 1)");
            connection.commit();

            int directPopulated = resetOutcome(() -> statement.execute("TRUNCATE TABLE reset_parent"));
            assertEquals(2266, directPopulated);
            assertEnabled(statement, "RESET_FK");
            assertRows(statement, "reset_parent", 1);

            // The backend visits USER_TABLES in an unspecified order. Record
            // the result rather than assuming it always reaches the parent first.
            int populated = resetOutcome(worker::reset);
            assertEnabled(statement, "RESET_FK");
            assertRows(statement, "reset_parent", populated == 0 ? 0 : 1);
            if (populated == 0) assertRows(statement, "reset_child", 0);

            statement.executeUpdate("DELETE FROM reset_child");
            if (populated == 0) statement.executeUpdate("INSERT INTO reset_parent VALUES (1)");
            connection.commit();
            assertRows(statement, "reset_child", 0);
            int emptyChild = resetOutcome(worker::reset);
            assertEnabled(statement, "RESET_FK");
            assertRows(statement, "reset_parent", emptyChild == 0 ? 0 : 1);
            assertRows(statement, "reset_child", 0);
            if (emptyChild == 0) {
                statement.executeUpdate("INSERT INTO reset_parent VALUES (1)");
                connection.commit();
            }
            int directEmpty = resetOutcome(() -> statement.execute("TRUNCATE TABLE reset_parent"));
            assertEnabled(statement, "RESET_FK");
            assertRows(statement, "reset_parent", directEmpty == 0 ? 0 : 1);
            System.out.println("ORACLE_FK_OBSERVATIONS direct_populated=" + directPopulated
                    + " worker_populated=" + populated + " worker_empty=" + emptyChild
                    + " direct_empty=" + directEmpty + " constraint=ENABLED/VALIDATED");
            statement.execute("DROP TABLE reset_child");
            statement.execute("DROP TABLE reset_parent");

            // A populated cycle has no safe first table. This exercises the
            // actual worker failure irrespective of table enumeration order.
            statement.execute("CREATE TABLE cycle_left (id NUMBER PRIMARY KEY, right_id NUMBER)");
            statement.execute("CREATE TABLE cycle_right (id NUMBER PRIMARY KEY, left_id NUMBER, "
                    + "CONSTRAINT cycle_right_fk FOREIGN KEY (left_id) REFERENCES cycle_left(id))");
            statement.execute("ALTER TABLE cycle_left ADD CONSTRAINT cycle_left_fk "
                    + "FOREIGN KEY (right_id) REFERENCES cycle_right(id)");
            statement.executeUpdate("INSERT INTO cycle_left VALUES (1, NULL)");
            statement.executeUpdate("INSERT INTO cycle_right VALUES (1, 1)");
            statement.executeUpdate("UPDATE cycle_left SET right_id = 1 WHERE id = 1");
            connection.commit();

            assertEquals(2266, resetOutcome(worker::reset));
            assertEnabled(statement, "CYCLE_LEFT_FK");
            assertEnabled(statement, "CYCLE_RIGHT_FK");
            assertRows(statement, "cycle_left", 1);
            assertRows(statement, "cycle_right", 1);
            System.out.println("ORACLE_FK_RESET_EVIDENCE version=21 cycle_error=2266"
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

    @FunctionalInterface
    private interface ResetAction {
        void run() throws Exception;
    }

    private static int resetOutcome(ResetAction action) throws Exception {
        try {
            action.run();
            return 0;
        } catch (SQLException failure) {
            assertEquals(2266, failure.getErrorCode(), failure.toString());
            return failure.getErrorCode();
        }
    }

    private static void assertRows(Statement statement, String table, int expected) throws SQLException {
        try (var rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            assertTrue(rows.next());
            assertEquals(expected, rows.getInt(1), table);
        }
    }

    private static void assertEnabled(Statement statement, String constraint) throws SQLException {
        try (var rows = statement.executeQuery("SELECT status, validated FROM user_constraints "
                + "WHERE constraint_name = '" + constraint + "'")) {
            assertTrue(rows.next(), constraint);
            assertEquals("ENABLED", rows.getString(1), constraint);
            assertEquals("VALIDATED", rows.getString(2), constraint);
        }
    }
}
