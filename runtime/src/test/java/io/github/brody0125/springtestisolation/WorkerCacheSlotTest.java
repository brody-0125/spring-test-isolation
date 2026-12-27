package io.github.brody0125.springtestisolation;

import io.github.brody0125.springtestisolation.cache.CacheWorkerBackend;
import io.github.brody0125.springtestisolation.cache.CacheWorkerBackends;
import io.github.brody0125.springtestisolation.jdbc.JdbcWorkerBackend;
import io.github.brody0125.springtestisolation.jdbc.JdbcWorkerBackends;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import static org.junit.jupiter.api.Assertions.*;

class WorkerCacheSlotTest {
    @TempDir Path directory;

    @Test void sequentialJdbcOnlyAllocationsDoNotConsumeCacheSlots() throws Exception {
        var jdbc = new RecordingJdbc();
        JdbcWorkerBackends.register(jdbc);
        Path file = descriptor(jdbc.id(), InfrastructureDescriptor.NONE_CACHE_BACKEND);
        String firstDatabase;
        try (var first = new WorkerStore(file, new Properties())) {
            firstDatabase = first.database;
            assertEquals(-1, first.redisDatabase);
            assertTrue(jdbc.databases.contains(firstDatabase));
        }
        try (var second = new WorkerStore(file, new Properties())) {
            assertNotEquals(firstDatabase, second.database);
            assertEquals(-1, second.redisDatabase);
            assertTrue(jdbc.databases.contains(second.database));
        }
        assertTrue(jdbc.databases.isEmpty());
        assertFalse(Files.exists(directory.resolve("slot-1")));
    }

    @Test void cacheSlotRemainsReservedAfterCleanTeardown() throws Exception {
        var jdbc = new RecordingJdbc();
        var cache = new RecordingCache();
        JdbcWorkerBackends.register(jdbc);
        CacheWorkerBackends.register(cache);
        Path file = descriptor(jdbc.id(), cache.id());
        try (var first = new WorkerStore(file, new Properties())) {
            assertEquals(1, first.redisDatabase);
            assertEquals(1, cache.provisioned);
        }
        assertTrue(jdbc.databases.isEmpty());
        assertEquals(1, cache.tornDown);
        var error = assertThrows(IllegalStateException.class, () -> new WorkerStore(file, new Properties()));
        assertTrue(error.getMessage().contains("No unused cache slots"));
        assertTrue(Files.exists(directory.resolve("slot-1")));
        assertEquals(1, jdbc.created);
        assertEquals(1, cache.provisioned);
    }

    private Path descriptor(String jdbc, String cache) throws Exception {
        var properties = WorkerDescriptorFiles.baseProperties(jdbc, cache, 1);
        properties.setProperty(InfrastructureDescriptor.JDBC_URL, "jdbc:postgresql:fixture");
        return WorkerDescriptorFiles.write(directory, properties);
    }

    private static final class RecordingJdbc implements JdbcWorkerBackend {
        final Set<String> databases = new HashSet<>();
        int created;

        @Override public String id() { return "slot-test-jdbc"; }
        @Override public String buildWorkerJdbcUrl(WorkerStore store, String name) {
            return "jdbc:postgresql:" + name;
        }
        @Override public void createWorkerDatabase(WorkerStore store, String name) {
            assertTrue(databases.add(name));
            created++;
        }
        @Override public void resetWorkerData(WorkerStore store) { assertTrue(databases.contains(store.database)); }
        @Override public void dropWorkerDatabase(WorkerStore store, String name) { assertTrue(databases.remove(name)); }
        @Override public void verifyDataSource(DataSource source, WorkerStore store) {}
    }

    private static final class RecordingCache implements CacheWorkerBackend {
        int provisioned;
        int tornDown;

        @Override public String id() { return "slot-test-cache"; }
        @Override public void provisionWorker(WorkerStore store, int slot, String user, String password) {
            assertEquals(1, slot);
            provisioned++;
        }
        @Override public void resetWorkerData(WorkerStore store) {}
        @Override public void teardownWorker(WorkerStore store, int slot, String user) {
            assertEquals(1, slot);
            tornDown++;
        }
        @Override public void grantChannelPattern(WorkerStore store, String pattern) {}
        @Override public void verifyConnectionFactory(RedisConnectionFactory source, WorkerStore store) {}
    }
}
