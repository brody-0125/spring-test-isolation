package io.github.brody0125.springtestisolation.jdbc;

import org.junit.jupiter.api.Test;
import java.net.URL;
import java.net.URLClassLoader;
import static org.junit.jupiter.api.Assertions.*;

class JdbcWorkerUrlsTest {
    @Test void plainJdbcDoesNotRequireTestcontainersOnTheClasspath() throws Exception {
        var urls = new URL[] {
                JdbcWorkerUrls.class.getProtectionDomain().getCodeSource().getLocation(),
                PlainJdbcProbe.class.getProtectionDomain().getCodeSource().getLocation()
        };
        try (var isolated = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader())) {
            assertThrows(ClassNotFoundException.class,
                    () -> isolated.loadClass("org.testcontainers.jdbc.ConnectionUrl"));
            Runnable probe = (Runnable) isolated.loadClass(PlainJdbcProbe.class.getName())
                    .getConstructor().newInstance();
            probe.run();
        }
    }

    public static final class PlainJdbcProbe implements Runnable {
        @Override public void run() {
            String admin = "jdbc:postgresql://localhost:5432/admin_db?sslmode=disable";
            JdbcWorkerUrls.validateAdminUrl(admin);
            if (JdbcWorkerUrls.hasInitFunction(admin)
                    || !"jdbc:postgresql://localhost:5432/ptk_worker?sslmode=disable"
                        .equals(JdbcWorkerUrls.withDatabaseName(admin, "ptk_worker"))) {
                throw new AssertionError("Plain JDBC URL must work without Testcontainers");
            }
        }
    }

    @Test void postgresUrlSwapsDatabaseSegment() {
        String admin = "jdbc:postgresql://localhost:5432/admin_db?sslmode=disable";
        assertEquals("jdbc:postgresql://localhost:5432/ptk_worker?sslmode=disable",
                JdbcWorkerUrls.withDatabaseName(admin, "ptk_worker"));
    }

    @Test void postgresWorkerUrlDropsCredentialsButPreservesOrdinaryOptions() {
        assertEquals("jdbc:postgresql://localhost/db?sslmode=disable&connectTimeout=5",
                JdbcWorkerUrls.withoutCredentials(
                        "jdbc:postgresql://localhost/db?sslmode=disable&user=fixture&%70assword=fixture&connectTimeout=5"));
        assertEquals("jdbc:postgresql://localhost/db",
                JdbcWorkerUrls.withoutCredentials("jdbc:postgresql://localhost/db?password=fixture&user=fixture"));
    }

    @Test void testcontainersUrlRequiresDaemonMode() {
        String url = "jdbc:tc:postgresql:16-alpine:///admin?TC_INITFUNCTION=com.example.Init::run";
        var error = assertThrows(IllegalStateException.class, () -> JdbcWorkerUrls.validateAdminUrl(url));
        assertTrue(error.getMessage().contains("TC_DAEMON"));
    }

    @Test void testcontainersUrlSwapsDatabaseAndKeepsInitFunction() {
        String admin = "jdbc:tc:postgresql:16-alpine:///admin?TC_DAEMON=true&TC_INITFUNCTION=com.example.Init::run";
        JdbcWorkerUrls.validateAdminUrl(admin);
        String worker = JdbcWorkerUrls.withDatabaseName(admin, "ptk_worker");
        assertTrue(worker.contains("ptk_worker"));
        assertTrue(worker.contains("TC_INITFUNCTION=com.example.Init::run"));
        assertFalse(worker.contains("/admin"));
    }

    @Test void detectsInitFunction() {
        assertTrue(JdbcWorkerUrls.hasInitFunction(
                "jdbc:tc:mysql:8.4.5:///db?TC_DAEMON=true&TC_INITFUNCTION=com.example.Init::run"));
        assertFalse(JdbcWorkerUrls.hasInitFunction("jdbc:postgresql://localhost/db"));
    }
}
