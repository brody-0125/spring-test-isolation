package io.github.brody0125.springtestisolation;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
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
            try (var worker = store.openWorkerJdbc(); var statement = worker.createStatement();
                 var result = statement.executeQuery("SELECT count(*) FROM tc_init_marker")) {
                assertTrue(result.next(), "the worker init function must create its marker table");
                assertEquals(0, result.getInt(1));
            }
        }
        assertFalse(hasWorkerDatabase(store), "worker database must be gone while the admin container is still running");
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
