package io.github.brody0125.springtestisolation.jdbc;

import org.junit.jupiter.api.Test;
import org.postgresql.Driver;
import java.util.Properties;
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
            if (!"jdbc:postgresql:ptk_worker".equals(
                    JdbcWorkerUrls.withDatabaseName("jdbc:postgresql:admin_db", "ptk_worker"))) {
                throw new AssertionError("Short PostgreSQL JDBC URL must work without Testcontainers");
            }
        }
    }

    @Test void postgresShortUrlRetainsTheDriverPrefix() throws Exception {
        String worker = JdbcWorkerUrls.withDatabaseName("jdbc:postgresql:admin_db", "ptk_worker");
        assertEquals("jdbc:postgresql:ptk_worker", worker);
        assertPostgresEndpoint(worker, "localhost", "5432");
    }

    @Test void postgresShortUrlPreservesQueryOptions() throws Exception {
        String query = "?sslmode=disable&connectTimeout=5";
        String worker = JdbcWorkerUrls.withDatabaseName("jdbc:postgresql:admin_db" + query, "ptk_worker");
        assertEquals("jdbc:postgresql:ptk_worker" + query, worker);
        var parsed = assertPostgresEndpoint(worker, "localhost", "5432");
        assertEquals("disable", parsed.getProperty("sslmode"));
        assertEquals("5", parsed.getProperty("connectTimeout"));
    }

    @Test void postgresDefaultHostUrlSelectsWorkerDatabase() throws Exception {
        assertDefaultHostWorker("", null);
    }

    @Test void postgresDefaultHostUrlPreservesQueryOptions() throws Exception {
        assertDefaultHostWorker("?connectTimeout=5", "5");
    }

    private static void assertDefaultHostWorker(String query, String timeout) throws Exception {
        String admin = "jdbc:postgresql://" + query;
        var defaults = new Properties();
        defaults.setProperty("user", "fixture");
        var adminProperties = Driver.parseURL(admin, defaults);
        assertNotNull(adminProperties);
        assertEquals("fixture", adminProperties.getProperty("PGDBNAME"));

        String worker = JdbcWorkerUrls.withDatabaseName(admin, "ptk_worker");
        var parsed = assertPostgresEndpoint(worker, adminProperties.getProperty("PGHOST"),
                adminProperties.getProperty("PGPORT"));
        assertEquals("jdbc:postgresql:ptk_worker" + query, worker);
        if (timeout != null) {
            assertEquals(timeout, parsed.getProperty("connectTimeout"));
        }
    }

    @Test void postgresExplicitHostWithoutDatabaseRetainsAuthority() throws Exception {
        String worker = JdbcWorkerUrls.withDatabaseName(
                "jdbc:postgresql://localhost:5432/?connectTimeout=5", "ptk_worker");
        assertEquals("jdbc:postgresql://localhost:5432/ptk_worker?connectTimeout=5", worker);
        assertEquals("5", assertPostgresEndpoint(worker, "localhost", "5432").getProperty("connectTimeout"));
    }

    @Test void postgresUrlSwapsDatabaseSegment() throws Exception {
        String admin = "jdbc:postgresql://fixture.invalid:5433/admin_db?sslmode=disable";
        String worker = JdbcWorkerUrls.withDatabaseName(admin, "ptk_worker");
        assertEquals("jdbc:postgresql://fixture.invalid:5433/ptk_worker?sslmode=disable", worker);
        assertEquals("disable", assertPostgresEndpoint(worker, "fixture.invalid", "5433").getProperty("sslmode"));
    }

    private static Properties assertPostgresEndpoint(String worker, String host, String port) throws Exception {
        assertTrue(new Driver().acceptsURL(worker), "pgJDBC must accept the rewritten worker URL");
        var parsed = Driver.parseURL(worker, new Properties());
        assertNotNull(parsed);
        assertEquals("ptk_worker", parsed.getProperty("PGDBNAME"));
        assertEquals(host, parsed.getProperty("PGHOST"));
        assertEquals(port, parsed.getProperty("PGPORT"));
        return parsed;
    }

    @Test void nonPostgresAuthorityUrlKeepsItsExistingRewrite() {
        String admin = "jdbc:mysql://fixture.invalid:3307/admin_db?useSSL=false";
        assertEquals("jdbc:mysql://fixture.invalid:3307/ptk_worker?useSSL=false",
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
