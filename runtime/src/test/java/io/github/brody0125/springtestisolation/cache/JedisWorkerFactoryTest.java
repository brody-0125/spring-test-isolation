package io.github.brody0125.springtestisolation.cache;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JedisWorkerFactoryTest {
    private static JedisConnectionFactory factory(String host, int port, int database, String username) {
        var configuration = new RedisStandaloneConfiguration(host, port);
        configuration.setDatabase(database);
        configuration.setUsername(username);
        return new JedisConnectionFactory(configuration);
    }

    @Test void acceptsMatchingWorkerCoordinates() {
        assertDoesNotThrow(() -> RedisCacheWorkerBackend.verifyStandaloneFactory(
                factory("127.0.0.1", 6379, 7, "worker"), "127.0.0.1", 6379, 7, "worker"));
    }

    @Test void rejectsAnyMismatch() {
        for (var factory : new JedisConnectionFactory[]{
                factory("wrong.example", 6379, 7, "worker"),
                factory("127.0.0.1", 6380, 7, "worker"),
                factory("127.0.0.1", 6379, 0, "worker"),
                factory("127.0.0.1", 6379, 7, "another-worker")}) {
            assertThrows(IllegalStateException.class, () -> RedisCacheWorkerBackend.verifyStandaloneFactory(
                    factory, "127.0.0.1", 6379, 7, "worker"));
        }
    }
}
