package io.github.brody0125.springtestisolation;

import org.springframework.test.context.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;

public final class IsolationCustomizerFactory implements ContextCustomizerFactory {
    @Override public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> config) {
        // Discovery must be pure: do not allocate a store or capture a random/class identity here.
        return new IsolationCustomizer();
    }

    static Properties attachOverlay(Environment env) {
        String url = env.getProperty("spring.datasource.url");
        if (url == null || url.isBlank()) {
            throw new IllegalStateException(
                    "spring.datasource.url is required; spring-test-isolation attaches to consumer JDBC and does not start a database");
        }
        Properties overlay = new Properties();
        overlay.setProperty(InfrastructureDescriptor.JDBC_URL, url);
        String user = env.getProperty("spring.datasource.username");
        if (user != null) overlay.setProperty(InfrastructureDescriptor.JDBC_USER, user);
        String password = env.getProperty("spring.datasource.password");
        if (password != null) overlay.setProperty(InfrastructureDescriptor.JDBC_PASSWORD, password);
        String redisUrl = env.getProperty("spring.data.redis.url");
        String redisHost = env.getProperty("spring.data.redis.host");
        if ((redisUrl == null || redisUrl.isBlank()) && (redisHost == null || redisHost.isBlank())) {
            overlay.setProperty(InfrastructureDescriptor.CACHE_BACKEND, InfrastructureDescriptor.NONE_CACHE_BACKEND);
            return overlay;
        }
        if (WorkerStore.postgresqlOnly()) throw WorkerStore.unsupportedRedisInPostgresOnly();
        ConnectionVerifier.requireRedisSupport();
        overlay.setProperty(InfrastructureDescriptor.CACHE_BACKEND, InfrastructureDescriptor.DEFAULT_CACHE_BACKEND);
        String host;
        String port;
        if (redisUrl != null && !redisUrl.isBlank()) {
            URI uri = URI.create(redisUrl);
            host = uri.getHost();
            int parsed = uri.getPort();
            port = parsed > 0 ? Integer.toString(parsed) : env.getProperty("spring.data.redis.port", "6379");
        } else {
            host = redisHost;
            port = env.getProperty("spring.data.redis.port", "6379");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalStateException("spring.data.redis.host or a host in spring.data.redis.url is required to attach Redis");
        }
        String legacyHost = env.getProperty("redis.connection.host");
        String legacyPort = env.getProperty("redis.connection.port");
        if ((legacyHost != null && !legacyHost.isBlank() && !host.equalsIgnoreCase(legacyHost))
                || (legacyPort != null && !legacyPort.isBlank() && !port.equals(legacyPort))) {
            throw new IllegalStateException("Spring Redis and redis.connection.* settings refer to different hosts or ports");
        }
        overlay.setProperty(InfrastructureDescriptor.REDIS_HOST, host);
        overlay.setProperty(InfrastructureDescriptor.REDIS_PORT, port);
        return overlay;
    }

    static Map<String, Object> redisWorkerProperties(Environment env, String host, int port, int database,
                                                      String username, String password) {
        Map<String, Object> values = new HashMap<>();
        values.put("spring.data.redis.host", host);
        values.put("spring.data.redis.port", port);
        values.put("spring.data.redis.database", database);
        values.put("spring.data.redis.username", username);
        values.put("spring.data.redis.password", password);
        values.put("redis.connection.host", host);
        values.put("redis.connection.port", port);
        values.put("redis.connection.db", database);
        values.put("redis.connection.username", username);
        values.put("redis.connection.password", password);
        String originalUrl = env.getProperty("spring.data.redis.url");
        if (originalUrl != null && !originalUrl.isBlank()) {
            URI original = URI.create(originalUrl);
            try {
                // Boot gives the URL precedence; keep its transport and options but use the worker DB and ACL account.
                URI worker = new URI(original.getScheme(), username + ":" + password, host, port,
                        "/" + database, null, null);
                String query = original.getRawQuery() == null ? "" : "?" + original.getRawQuery();
                String fragment = original.getRawFragment() == null ? "" : "#" + original.getRawFragment();
                values.put("spring.data.redis.url", worker.toASCIIString() + query + fragment);
            } catch (URISyntaxException e) {
                throw new IllegalStateException("Cannot construct worker Redis URL");
            }
        }
        return values;
    }

    static final class IsolationCustomizer implements ContextCustomizer {
        @Override public void customizeContext(org.springframework.context.ConfigurableApplicationContext context,
                                               MergedContextConfiguration merged) {
            // PER_CLASS injection can start a context before beforeTestClass.
            // A customizer runs before refresh; factory discovery itself must stay pure.
            if (merged.getTestClass().isMemberClass()) {
                BeforeBoundaryListener.rejectUnsupportedTestModel(merged.getTestClass(), merged);
            }
            Properties overlay = attachOverlay(context.getEnvironment());
            WorkerStore store = WorkerStore.get(overlay);
            Map<String, Object> values = new HashMap<>();
            values.put("spring.datasource.url", store.jdbcUrl);
            values.put("spring.datasource.username", store.username());
            values.put("spring.datasource.password", store.password());
            values.put("spring.flyway.enabled", "false");
            values.put("spring.flyway.url", store.jdbcUrl);
            values.put("spring.flyway.user", store.username());
            values.put("spring.flyway.password", store.password());
            values.put("spring.liquibase.url", store.jdbcUrl);
            values.put("spring.liquibase.user", store.username());
            values.put("spring.liquibase.password", store.password());
            values.put("spring.datasource.hikari.maximum-pool-size", 3);
            values.put("spring.datasource.hikari.minimum-idle", 0);
            if (!InfrastructureDescriptor.NONE_CACHE_BACKEND.equals(store.cacheBackend.id())) {
                values.putAll(redisWorkerProperties(context.getEnvironment(), store.redisHost(), store.redisPort(),
                        store.redisDatabase, store.redisUsername(), store.redisPassword()));
            }
            values.put("springtestisolation.namespace", store.namespace);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("spring-test-isolation", values));
            context.getBeanFactory().registerSingleton("springTestIsolationWorkerStore", store);
            context.getBeanFactory().addBeanPostProcessor(new ConnectionVerifier(store));
            // registerSingleton does not register an inferred destroy method: Context never owns this store.
        }
        @Override public boolean equals(Object other) { return other instanceof IsolationCustomizer; }
        @Override public int hashCode() { return IsolationCustomizer.class.hashCode(); }
    }
}
