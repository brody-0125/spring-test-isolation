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

import static org.junit.jupiter.api.Assertions.*;

class OracleWorkerProvisioningTest {
    @TempDir Path directory;

    @Test void grantFailureDropsOnlyTheWorkerUserWithoutAllocatingCacheSlot() throws Exception {
        var jdbc = new Fixture();
        jdbc.fail = "GRANT";
        withDriver(jdbc, descriptor -> {
            assertSame(jdbc.primary, assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties())));
            assertEquals(List.of("CREATE", "GRANT", "DROP"), jdbc.events);
            assertEquals(2, jdbc.adminConnections);
            assertFalse(jdbc.userPresent);
            assertFalse(Files.exists(directory.resolve("slot-1")));
        });
    }

    @Test void cleanupFailureIsSuppressedOnOriginalProvisioningFailure() throws Exception {
        var jdbc = new Fixture();
        jdbc.fail = "GRANT";
        jdbc.failDrop = true;
        withDriver(jdbc, descriptor -> {
            var failure = assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties()));
            assertSame(jdbc.primary, failure);
            assertArrayEquals(new Throwable[] {jdbc.cleanup}, failure.getSuppressed());
            assertEquals(List.of("CREATE", "GRANT", "DROP"), jdbc.events);
            assertTrue(jdbc.userPresent);
        });
    }

    @Test void unconfirmedCreateDoesNotTriggerDrop() throws Exception {
        var jdbc = new Fixture();
        jdbc.fail = "CREATE";
        withDriver(jdbc, descriptor -> {
            assertSame(jdbc.primary, assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties())));
            assertEquals(List.of("CREATE"), jdbc.events);
            assertEquals(1, jdbc.adminConnections);
        });
    }

    @Test void administrativeConnectionCloseFailureAfterGrantAlsoTriggersCleanup() throws Exception {
        var jdbc = new Fixture();
        jdbc.fail = "ADMIN_CLOSE";
        withDriver(jdbc, descriptor -> {
            assertSame(jdbc.primary, assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties())));
            assertEquals(List.of("CREATE", "GRANT", "DROP"), jdbc.events);
            assertFalse(jdbc.userPresent);
        });
    }

    @Test void resetFailureUsesExistingOuterTeardown() throws Exception {
        var jdbc = new Fixture();
        jdbc.fail = "RESET";
        withDriver(jdbc, descriptor -> {
            assertSame(jdbc.primary, assertThrows(SQLException.class, () -> new WorkerStore(descriptor, new Properties())));
            assertEquals(List.of("CREATE", "GRANT", "RESET", "SESSIONS", "DROP"), jdbc.events);
            assertFalse(jdbc.userPresent);
        });
    }

    @Test void successfulAllocationDoesNotDropUntilClosed() throws Exception {
        var jdbc = new Fixture();
        withDriver(jdbc, descriptor -> {
            try (var store = new WorkerStore(descriptor, new Properties())) {
                assertEquals(List.of("CREATE", "GRANT", "RESET"), jdbc.events);
                assertTrue(jdbc.userPresent);
                assertEquals(store.database, jdbc.createdUser);
            }
            assertEquals(List.of("CREATE", "GRANT", "RESET", "SESSIONS", "DROP"), jdbc.events);
            assertFalse(jdbc.userPresent);
        });
    }

    private void withDriver(Fixture jdbc, Scenario test) throws Exception {
        Path descriptor = directory.resolve("descriptor.properties");
        Files.writeString(descriptor, "jdbc=" + jdbc.url + "\njdbc.backend=oracle\ncache.backend=none\n"
                + "user=fixture-admin\npassword=fixture\nslots=1\nrun=oracle-setup-test\n");
        DriverManager.registerDriver(jdbc);
        try {
            test.run(descriptor);
        } finally {
            DriverManager.deregisterDriver(jdbc);
        }
    }

    private interface Scenario {
        void run(Path descriptor) throws Exception;
    }

    // No Oracle driver or server: track only calls made by the production JDBC code.
    private static final class Fixture implements Driver {
        final String url = "jdbc:sti-oracle-fixture:" + UUID.randomUUID();
        final SQLException primary = new SQLException("simulated provisioning failure");
        final SQLException cleanup = new SQLException("simulated drop failure");
        final List<String> events = new ArrayList<>();
        String fail;
        boolean failDrop;
        boolean userPresent;
        int adminConnections;
        String createdUser;

        @Override public Connection connect(String url, Properties info) {
            if (!acceptsURL(url)) return null;
            boolean admin = "fixture-admin".equals(info.getProperty("user"));
            int adminIndex = admin ? ++adminConnections : 0;
            return proxy(Connection.class, (object, method, args) -> switch (method.getName()) {
                case "createStatement" -> statement(admin);
                case "close" -> {
                    if (adminIndex == 1 && "ADMIN_CLOSE".equals(fail)) throw primary;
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
                    if (sql.startsWith("CREATE USER ")) {
                        record("CREATE");
                        createdUser = sql.split(" ")[2];
                        userPresent = true;
                    } else if (sql.startsWith("GRANT ")) {
                        assertTrue(sql.endsWith(" TO " + createdUser));
                        record("GRANT");
                    } else {
                        assertEquals("DROP USER " + createdUser + " CASCADE", sql);
                        events.add("DROP");
                        if (failDrop) throw cleanup;
                        userPresent = false;
                    }
                    yield false;
                }
                case "executeQuery" -> {
                    String sql = (String) args[0];
                    if (sql.contains("FROM v$session")) {
                        assertTrue(admin);
                        record("SESSIONS");
                    } else {
                        assertFalse(admin);
                        assertTrue(sql.contains("FROM user_tables"));
                        record("RESET");
                    }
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
            if (step.equals(fail)) throw primary;
        }

        private static <T> T proxy(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
        }

        @Override public boolean acceptsURL(String url) { return this.url.equals(url); }
        @Override public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
        @Override public int getMajorVersion() { return 1; }
        @Override public int getMinorVersion() { return 0; }
        @Override public boolean jdbcCompliant() { return false; }
        @Override public Logger getParentLogger() { return Logger.getGlobal(); }
    }
}
