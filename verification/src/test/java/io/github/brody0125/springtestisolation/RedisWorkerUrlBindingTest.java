package io.github.brody0125.springtestisolation;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

class RedisWorkerUrlBindingTest {
    @Test void bootResolvesTheAssignedWorkerFromTheConfiguredUrl() throws Exception {
        var env = environment().withProperty("spring.data.redis.url", "redis://fixture.invalid:6380/7");
        var attached = IsolationCustomizerFactory.attachOverlay(env);
        assertEquals("fixture.invalid", attached.getProperty(InfrastructureDescriptor.REDIS_HOST));
        assertEquals("6380", attached.getProperty(InfrastructureDescriptor.REDIS_PORT));

        applyWorkerSettings(env, "fixture.invalid", 6380);
        var details = bootDetails(env);
        assertEquals("fixture.invalid", details.getStandalone().getHost());
        assertEquals(6380, details.getStandalone().getPort());
        assertEquals(1, details.getStandalone().getDatabase());
        assertEquals("ptk_worker", details.getUsername());
        assertEquals("fixture-worker-password", details.getPassword());
    }

    @Test void workerUrlRetainsTransportIpv6AndRawOptions() throws Exception {
        var env = environment().withProperty("spring.data.redis.url", "rediss://[::1]:6380/7?probe=a%2Fb#note");
        applyWorkerSettings(env, "[::1]", 6380);
        var url = URI.create(env.getRequiredProperty("spring.data.redis.url"));
        assertEquals("rediss", url.getScheme());
        assertEquals("[::1]", url.getHost());
        assertEquals("probe=a%2Fb", url.getRawQuery());
        assertEquals("note", url.getRawFragment());
        assertEquals("/1", url.getPath());
        assertEquals("ptk_worker", bootDetails(env).getUsername());
    }

    @Test void explicitHostAndPortDoNotAcquireAUrl() throws Exception {
        var env = environment().withProperty("spring.data.redis.host", "fixture.invalid")
                .withProperty("spring.data.redis.port", "6380");
        applyWorkerSettings(env, "fixture.invalid", 6380);
        assertNull(env.getProperty("spring.data.redis.url"));
        var details = bootDetails(env);
        assertEquals(1, details.getStandalone().getDatabase());
        assertEquals("ptk_worker", details.getUsername());
    }

    private static MockEnvironment environment() {
        return new MockEnvironment().withProperty("spring.datasource.url", "jdbc:postgresql:fixture");
    }

    private static void applyWorkerSettings(MockEnvironment env, String host, int port) {
        var properties = IsolationCustomizerFactory.redisWorkerProperties(
                env, host, port, 1, "ptk_worker", "fixture-worker-password");
        env.getPropertySources().addFirst(new MapPropertySource("fixture-worker", properties));
    }

    private static RedisConnectionDetails bootDetails(MockEnvironment env) throws Exception {
        var properties = Binder.get(env).bind("spring.data.redis", RedisProperties.class).get();
        var resolver = Class.forName("org.springframework.boot.autoconfigure.data.redis.PropertiesRedisConnectionDetails")
                .getDeclaredConstructor(RedisProperties.class, SslBundles.class);
        resolver.setAccessible(true);
        return (RedisConnectionDetails) resolver.newInstance(properties, null);
    }
}
