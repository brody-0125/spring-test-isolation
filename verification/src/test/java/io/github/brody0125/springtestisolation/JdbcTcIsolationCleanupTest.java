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
