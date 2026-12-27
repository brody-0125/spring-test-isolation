package io.github.brody0125.springtestisolation;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.jdbc.ContainerDatabaseDriver;

import static org.junit.jupiter.api.Assertions.*;

public class MysqlWorkerProvisioningTest {
    @TempDir Path directory;

    @Test void adminCloseFailureDropsConfirmedDatabase() throws Exception {
        var jdbc = new Fixture("ADMIN_CLOSE");
        withDriver(jdbc, descriptor -> {
            assertSame(jdbc.primary, assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties())));
            assertEquals(List.of("CREATE", "DROP"), jdbc.events);
            assertFalse(jdbc.present);
            assertFalse(Files.exists(directory.resolve("slot-1")));
        });
    }

    @Test void initFailureDropsConfirmedDatabase() throws Exception {
        var jdbc = new Fixture("INIT");
        withDriver(jdbc, descriptor -> {
            var failure = assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties()));
            assertTrue(failure.getMessage().startsWith("Failed to run TC_INITFUNCTION"));
            assertEquals("fixture init failure", failure.getCause().getCause().getMessage());
            assertEquals(List.of("CREATE", "WORKER_OPEN", "DROP"), jdbc.events);
            assertFalse(jdbc.present);
            assertFalse(Files.exists(directory.resolve("slot-1")));
        });
    }

    public static void failInit(Connection connection) throws SQLException {
        throw new SQLException("fixture init failure");
    }

    @Test void cleanupFailureIsSuppressedOnOriginalFailure() throws Exception {
        var jdbc = new Fixture("ADMIN_CLOSE");
        jdbc.failDrop = true;
        withDriver(jdbc, descriptor -> {
            var failure = assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties()));
            assertSame(jdbc.primary, failure);
            assertArrayEquals(new Throwable[]{jdbc.cleanup}, failure.getSuppressed());
            assertEquals(List.of("CREATE", "DROP"), jdbc.events);
            assertTrue(jdbc.present);
        });
    }

    @Test void unconfirmedCreateDoesNotTriggerDrop() throws Exception {
        var jdbc = new Fixture("CREATE");
        withDriver(jdbc, descriptor -> {
            assertSame(jdbc.primary, assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties())));
            assertEquals(List.of("CREATE"), jdbc.events);
            assertFalse(jdbc.present);
        });
    }

    @Test void resetFailureUsesExistingOuterTeardown() throws Exception {
        var jdbc = new Fixture("RESET");
        withDriver(jdbc, descriptor -> {
            assertSame(jdbc.primary, assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties())));
            assertEquals(List.of("CREATE", "WORKER_OPEN", "RESET", "DROP"), jdbc.events);
            assertFalse(jdbc.present);
        });
    }

    @Test void successfulAllocationDoesNotDropUntilClosed() throws Exception {
        var jdbc = new Fixture("");
        withDriver(jdbc, descriptor -> {
            try (var store = new WorkerStore(descriptor, new Properties())) {
                assertEquals(List.of("CREATE", "WORKER_OPEN", "RESET"), jdbc.events);
                assertTrue(jdbc.present);
                assertEquals(store.database, jdbc.created);
            }
            assertEquals(List.of("CREATE", "WORKER_OPEN", "RESET", "DROP"), jdbc.events);
            assertFalse(jdbc.present);
        });
    }

    private void withDriver(Fixture jdbc, Scenario test) throws Exception {
        Path descriptor = directory.resolve("descriptor.properties");
        Files.writeString(descriptor, "jdbc=" + jdbc.url + "\njdbc.backend=mysql\ncache.backend=none\n"
                + "user=fixture-admin\npassword=fixture\nslots=1\nrun=mysql-setup-test\n");
        // The synthetic TC URL exercises the real parser and callback; do not let
        // the actual TC driver claim that URL or start a container in a unit test.
        var tcDrivers = DriverManager.drivers().filter(ContainerDatabaseDriver.class::isInstance).toList();
        for (Driver driver : tcDrivers) DriverManager.deregisterDriver(driver);
        DriverManager.registerDriver(jdbc);
        try {
            test.run(descriptor);
        } finally {
            DriverManager.deregisterDriver(jdbc);
            for (Driver driver : tcDrivers) DriverManager.registerDriver(driver);
        }
    }

    private interface Scenario {
        void run(Path descriptor) throws Exception;
    }

    private static final class Fixture implements Driver {
        final String prefix;
        final String url;
        final String mode;
        final SQLException primary = new SQLException("simulated provisioning failure");
        final SQLException cleanup = new SQLException("simulated drop failure");
        final List<String> events = new ArrayList<>();
        boolean failDrop;
        boolean present;
        int adminConnections;
        String created;

        Fixture(String mode) {
            this.mode = mode;
            String token = UUID.randomUUID().toString().replace("-", "");
            prefix = mode.equals("INIT") ? "jdbc:tc:fixturemysql:8.4.5://" + token + "/"
                    : "jdbc:mysql://" + token + "/";
            url = prefix + "admin" + (mode.equals("INIT")
                    ? "?TC_DAEMON=true&TC_INITFUNCTION=" + MysqlWorkerProvisioningTest.class.getName() + "::failInit"
                    : "");
        }

        @Override public Connection connect(String url, Properties info) {
            if (!acceptsURL(url)) return null;
            boolean admin = this.url.equals(url);
            int index = admin ? ++adminConnections : 0;
            if (!admin) {
                assertTrue(present);
                assertTrue(url.startsWith(prefix + created));
                events.add("WORKER_OPEN");
            }
            return proxy(Connection.class, (object, method, args) -> switch (method.getName()) {
                case "createStatement" -> statement(admin);
                case "close" -> {
                    if (index == 1 && mode.equals("ADMIN_CLOSE")) throw primary;
                    yield null;
                }
                default -> throw new AssertionError("Unexpected connection operation: " + method.getName());
            });
        }

        private Statement statement(boolean admin) {
            return proxy(Statement.class, (object, method, args) -> switch (method.getName()) {
                case "execute" -> {
                    assertTrue(admin);
                    String sql = (String) args[0];
                    if (sql.startsWith("CREATE DATABASE `ptk_")) {
                        record("CREATE");
                        created = sql.substring("CREATE DATABASE `".length(), sql.length() - 1);
                        present = true;
                    } else {
                        assertEquals("DROP DATABASE IF EXISTS `" + created + "`", sql);
                        events.add("DROP");
                        if (failDrop) throw cleanup;
                        present = false;
                    }
                    yield false;
                }
                case "executeQuery" -> {
                    assertFalse(admin);
                    assertTrue(((String) args[0]).contains("information_schema.tables"));
                    record("RESET");
                    yield proxy(ResultSet.class, (row, call, values) -> switch (call.getName()) {
                        case "next" -> false;
                        case "close" -> null;
                        default -> throw new AssertionError("Unexpected result operation: " + call.getName());
                    });
                }
                case "close" -> null;
                default -> throw new AssertionError("Unexpected statement operation: " + method.getName());
            });
        }

        private void record(String step) throws SQLException {
            events.add(step);
            if (step.equals(mode)) throw primary;
        }

        private static <T> T proxy(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
        }

        @Override public boolean acceptsURL(String url) { return url.startsWith(prefix); }
        @Override public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
        @Override public int getMajorVersion() { return 1; }
        @Override public int getMinorVersion() { return 0; }
        @Override public boolean jdbcCompliant() { return false; }
        @Override public Logger getParentLogger() { return Logger.getGlobal(); }
    }
}
