package io.github.brody0125.springtestisolation;

import io.github.brody0125.springtestisolation.jdbc.JdbcWorkerUrls;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.Properties;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.jdbc.ConnectionUrl;
import org.testcontainers.jdbc.ContainerDatabaseDriver;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jdbc.backend", matches = "mysql")
public class MysqlWorkerProvisioningSmokeTest {
    @TempDir Path directory;
    private static String failedDatabase;

    @Test void failedWorkerInitLeavesNoDatabase() throws Exception {
        String adminUrl = System.getProperty("spring.datasource.url");
        String user = System.getProperty("spring.datasource.username");
        String password = System.getProperty("spring.datasource.password");
        assertTrue(adminUrl.startsWith("jdbc:mysql://"));
        try (var admin = DriverManager.getConnection(adminUrl, user, password)) {
            String adminDatabase = admin.getCatalog();
            assertNotNull(adminDatabase);
            assertFalse(adminDatabase.startsWith("ptk_"));
            assertEquals(8, admin.getMetaData().getDatabaseMajorVersion());
            System.out.println("MYSQL_PROVISIONING_VERSION server=" + admin.getMetaData().getDatabaseProductVersion()
                    + " driver=" + admin.getMetaData().getDriverVersion());
            failedDatabase = null;
            failWorkerInit(admin); // The callback accepts the preexisting admin catalog.
            assertNull(failedDatabase);

            // Route only the synthetic Testcontainers-style fixture URLs to the
            // already running real MySQL server. This exercises the actual
            // WorkerStore/ConnectionUrl/reflective initializer path, not
            // ContainerDatabaseDriver's separate container lifecycle.
            var adapter = new InitFixtureDriver(adminUrl);
            var tcDrivers = DriverManager.drivers().filter(ContainerDatabaseDriver.class::isInstance).toList();
            for (Driver driver : tcDrivers) DriverManager.deregisterDriver(driver);
            DriverManager.registerDriver(adapter);
            try {
                String fixtureUrl = adapter.prefix + adminDatabase + "?TC_DAEMON=true&TC_INITFUNCTION="
                        + MysqlWorkerProvisioningSmokeTest.class.getName() + "::failWorkerInit";
                var failure = assertThrows(SQLException.class, () -> new WorkerStore(
                        descriptor("negative", fixtureUrl, user, password), new Properties()));
                assertTrue(failure.getMessage().startsWith("Failed to run TC_INITFUNCTION"));
                assertEquals("fixture worker init failure", failure.getCause().getCause().getMessage());
                assertNotNull(failedDatabase);
                assertTrue(failedDatabase.matches("ptk_[0-9a-f]{32}"));
                long remaining = schemaCount(admin, failedDatabase);
                long administrator = schemaCount(admin, adminDatabase);
                System.out.println("MYSQL_PROVISIONING_OBSERVATION worker_present=" + remaining
                        + " admin_present=" + administrator);
                assertEquals(0, remaining, "Confirmed worker database must be removed after init failure");
                assertEquals(1, administrator);
            } finally {
                DriverManager.deregisterDriver(adapter);
                for (Driver driver : tcDrivers) DriverManager.registerDriver(driver);
                // Remove only this test's exact leaked fixture in an unchanged
                // baseline run, after observing the failure.
                if (failedDatabase != null && failedDatabase.matches("ptk_[0-9a-f]{32}")) {
                    try (var statement = admin.createStatement()) {
                        statement.execute("DROP DATABASE IF EXISTS `" + failedDatabase + "`");
                    }
                }
            }

            String control;
            try (var worker = new WorkerStore(descriptor("positive", adminUrl, user, password), new Properties())) {
                control = worker.database;
                assertEquals(1, schemaCount(admin, control));
                try (var connection = worker.openWorkerJdbc(); var statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE provisioning_control (id INT PRIMARY KEY)");
                    statement.executeUpdate("INSERT INTO provisioning_control VALUES (1)");
                    worker.reset();
                    try (var rows = statement.executeQuery("SELECT COUNT(*) FROM provisioning_control")) {
                        assertTrue(rows.next());
                        assertEquals(0, rows.getInt(1));
                    }
                }
            }
            assertEquals(0, schemaCount(admin, control));
            assertEquals(1, schemaCount(admin, adminDatabase));
            System.out.println("MYSQL_PROVISIONING_EVIDENCE worker_absent=true admin_retained=true control=passed");
        }
    }

    public static void failWorkerInit(Connection connection) throws SQLException {
        String catalog = connection.getCatalog();
        if (catalog != null && catalog.matches("ptk_[0-9a-f]{32}")) {
            // The callback could not reach this point without a real worker
            // connection to the newly created schema.
            assertEquals(1, schemaCount(connection, catalog));
            failedDatabase = catalog;
            System.out.println("MYSQL_PROVISIONING_INIT worker_present=1");
            throw new SQLException("fixture worker init failure");
        }
    }

    private Path descriptor(String name, String url, String user, String password) throws Exception {
        Path folder = Files.createDirectory(directory.resolve(name)), file = folder.resolve("descriptor.properties");
        Properties p = new Properties();
        p.setProperty("jdbc", url);
        p.setProperty("user", user);
        p.setProperty("password", password);
        p.setProperty("jdbc.backend", "mysql");
        p.setProperty("cache.backend", "none");
        p.setProperty("slots", "1");
        p.setProperty("run", "mysql-provisioning-test");
        try (var output = Files.newOutputStream(file)) { p.store(output, null); }
        return file;
    }

    private static long schemaCount(Connection connection, String name) throws SQLException {
        try (var query = connection.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name = ?")) {
            query.setString(1, name);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                return rows.getLong(1);
            }
        }
    }

    private static final class InitFixtureDriver implements Driver {
        final String prefix = "jdbc:tc:fixturemysql:8.4.5:///"; // Only used in this test.
        final String adminUrl;

        InitFixtureDriver(String adminUrl) { this.adminUrl = adminUrl; }
        @Override public Connection connect(String url, Properties info) throws SQLException {
            if (!acceptsURL(url)) return null;
            String name = ConnectionUrl.newInstance(url).getDatabaseName().orElseThrow();
            return DriverManager.getConnection(JdbcWorkerUrls.withDatabaseName(adminUrl, name), info);
        }
        @Override public boolean acceptsURL(String url) { return url.startsWith(prefix); }
        @Override public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
        @Override public int getMajorVersion() { return 1; }
        @Override public int getMinorVersion() { return 0; }
        @Override public boolean jdbcCompliant() { return false; }
        @Override public Logger getParentLogger() { return Logger.getGlobal(); }
    }
}
