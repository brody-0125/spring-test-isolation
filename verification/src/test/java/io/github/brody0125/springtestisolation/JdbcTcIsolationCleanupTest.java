package io.github.brody0125.springtestisolation;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class JdbcTcIsolationCleanupTest {
    @Test void createsAndDropsWorkerCatalogInTheDaemonAdminContainer() throws Exception {
        assumeTrue(System.getProperty("spring.datasource.url", "").startsWith("jdbc:tc:postgresql:"));
        var descriptor = Path.of(System.getProperty("springtestisolation.descriptor"));
        var overlay = new Properties();
        overlay.setProperty(InfrastructureDescriptor.CACHE_BACKEND, InfrastructureDescriptor.NONE_CACHE_BACKEND);
        var store = new WorkerStore(descriptor, overlay);
        try (store) {
            assertTrue(hasWorkerDatabase(store), "admin connection must see the worker database on its server");
            assertInitScope(store, true);
            try (var worker = store.openWorkerJdbc(); var statement = worker.createStatement();
                 var result = statement.executeQuery("SELECT count(*) FROM tc_init_marker")) {
                assertTrue(result.next(), "the worker init function must create its marker table");
                assertEquals(0, result.getInt(1));
            }
        }
        assertFalse(hasWorkerDatabase(store), "worker database must be gone while the admin container is still running");
    }

    @Test void scriptOnlyInitializesTheAdminDatabase() throws Exception {
        String combinedUrl = System.getProperty("spring.datasource.url", "");
        assumeTrue(combinedUrl.startsWith("jdbc:tc:postgresql:"));
        String callback = "&TC_INITFUNCTION=example.JdbcTcInit::schemaAfterScript";
        assertTrue(combinedUrl.contains(callback), "the combined fixture must declare the init function");
        var descriptor = Path.of(System.getProperty("springtestisolation.descriptor"));
        var overlay = new Properties();
        overlay.setProperty(InfrastructureDescriptor.CACHE_BACKEND, InfrastructureDescriptor.NONE_CACHE_BACKEND);
        overlay.setProperty(InfrastructureDescriptor.JDBC_URL, combinedUrl.replace(callback, ""));
        var store = new WorkerStore(descriptor, overlay);
        try (store) {
            assertInitScope(store, false);
        }
        assertFalse(hasWorkerDatabase(store), "the script-only worker database must also be dropped");
    }

    @Test void refusesRetainedPostgresTempTablesBeforeTruncatingWorkerData() throws Exception {
        String url = System.getProperty("spring.datasource.url", "");
        assumeTrue(url.startsWith("jdbc:tc:postgresql:") || url.startsWith("jdbc:postgresql:"));
        var descriptor = Path.of(System.getProperty("springtestisolation.descriptor"));
        var overlay = new Properties();
        overlay.setProperty(InfrastructureDescriptor.CACHE_BACKEND, InfrastructureDescriptor.NONE_CACHE_BACKEND);
        var store = new WorkerStore(descriptor, overlay);
        try (store) {
            try (var owner = store.openWorkerJdbc(); var sql = owner.createStatement()) {
                sql.execute("CREATE SCHEMA pg1toast_events");
                sql.execute("CREATE TABLE pg1toast_events.probe (id int GENERATED ALWAYS AS IDENTITY)");
                sql.execute("INSERT INTO pg1toast_events.probe DEFAULT VALUES");
                sql.execute("CREATE TABLE public.flyway_schema_history (id int)");
                sql.execute("INSERT INTO public.flyway_schema_history VALUES (1)");
                sql.execute("CREATE TEMP TABLE scratch (id int) ON COMMIT PRESERVE ROWS");
                sql.execute("INSERT INTO scratch VALUES (1)");

                var failure = assertThrows(SQLException.class, store::reset);
                assertEquals("0A000", failure.getSQLState());
                assertTrue(failure.getMessage().contains("scratch"), failure::getMessage);
                assertTrue(failure.getMessage().contains("ON COMMIT DROP"));
                try (var rows = sql.executeQuery("SELECT (SELECT count(*) FROM pg1toast_events.probe), "
                        + "(SELECT count(*) FROM scratch)")) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1));
                    assertEquals(1, rows.getInt(2));
                }
                sql.execute("DROP TABLE scratch");
                sql.execute("CREATE TEMP TABLE flyway_schema_history (id int)");
                var shadow = assertThrows(SQLException.class, store::reset);
                assertTrue(shadow.getMessage().contains("flyway_schema_history"), shadow::getMessage);
            }
            // Exercise the store directly, not a runner that has already been poisoned.
            store.reset();
            try (var owner = store.openWorkerJdbc(); var sql = owner.createStatement()) {
                owner.setAutoCommit(false);
                sql.execute("CREATE TEMP TABLE scratch (id int) ON COMMIT DROP");
                sql.execute("INSERT INTO scratch VALUES (1)");
                owner.commit();
                owner.setAutoCommit(true);
                store.reset();
                try (var rows = sql.executeQuery("SELECT (SELECT count(*) FROM pg1toast_events.probe), "
                        + "(SELECT count(*) FROM public.flyway_schema_history)")) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                    assertEquals(1, rows.getInt(2));
                }
                try (var rows = sql.executeQuery("INSERT INTO pg1toast_events.probe DEFAULT VALUES RETURNING id")) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1));
                }
            }
        }
        assertFalse(hasWorkerDatabase(store));
    }

    private void assertInitScope(WorkerStore store, boolean callback) throws SQLException {
        try (var admin = store.openAdminJdbc(); var worker = store.openWorkerJdbc()) {
            assertCatalogAndMarkers(admin, "ptk_tc_admin", true, callback);
            assertCatalogAndMarkers(worker, store.database, false, callback);
            assertNotEquals("ptk_tc_admin", store.database);
        }
    }

    private void assertCatalogAndMarkers(Connection connection, String database, boolean script, boolean callback)
            throws SQLException {
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT current_database(), " +
                     "to_regclass('public.tc_script_marker') IS NOT NULL, " +
                     "to_regclass('public.tc_init_marker') IS NOT NULL")) {
            assertTrue(result.next());
            assertEquals(database, result.getString(1));
            assertEquals(script, result.getBoolean(2), "init script marker in " + database);
            assertEquals(callback, result.getBoolean(3), "init function marker in " + database);
        }
    }

    private boolean hasWorkerDatabase(WorkerStore store) throws SQLException {
        try (var admin = store.openAdminJdbc();
             var query = admin.prepareStatement("SELECT 1 FROM pg_database WHERE datname = ?")) {
            query.setString(1, store.database);
            try (var rows = query.executeQuery()) {
                return rows.next();
            }
        }
    }
}
