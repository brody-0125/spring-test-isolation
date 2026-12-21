package io.github.brody0125.springtestisolation;

import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.util.ClassUtils;

/** Validate connection beans before downstream SQL initializers can use them. */
final class ConnectionVerifier implements BeanPostProcessor {
    private static final ClassLoader LOADER = ConnectionVerifier.class.getClassLoader();
    private static final boolean REDIS_AVAILABLE = ClassUtils.isPresent(
            "org.springframework.data.redis.connection.RedisConnectionFactory", LOADER);

    private final WorkerStore store;
    ConnectionVerifier(WorkerStore store) { this.store = store; }
    @Override public Object postProcessAfterInitialization(Object bean, String name) {
        try {
            verify(bean, store);
            return bean;
        } catch (Exception e) {
            WorkerStore.poison(e);
            throw new IllegalStateException("Connection bean violates worker isolation: " + name, e);
        }
    }
    static void verify(Object bean, WorkerStore store) throws Exception {
        if (bean instanceof DataSource source) store.jdbcBackend.verifyDataSource(source, store);
        if (REDIS_AVAILABLE) Redis.verify(bean, store);
    }

    static void verifyRedisFactories(ConfigurableApplicationContext context, WorkerStore store) {
        if (REDIS_AVAILABLE) Redis.verifyFactories(context, store);
    }

    static void requireRedisSupport() {
        if (!REDIS_AVAILABLE || !ClassUtils.isPresent("redis.clients.jedis.Jedis", LOADER)) {
            throw new IllegalStateException("Redis is configured for worker isolation but Spring Data Redis or Jedis is missing");
        }
    }

    // Only this helper links Redis types. JDBC checks remain active without those types.
    private static final class Redis {
        static void verify(Object bean, WorkerStore store) {
            if (bean instanceof RedisConnectionFactory source) verifyFactory(source, store);
        }

        static void verifyFactories(ConfigurableApplicationContext context, WorkerStore store) {
            for (RedisConnectionFactory source : context.getBeansOfType(RedisConnectionFactory.class).values()) {
                verifyFactory(source, store);
            }
        }

        private static void verifyFactory(RedisConnectionFactory source, WorkerStore store) {
            if (WorkerStore.postgresqlOnly()) throw WorkerStore.unsupportedRedisInPostgresOnly();
            store.cacheBackend.verifyConnectionFactory(source, store);
        }
    }
}
