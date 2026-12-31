package example;

import io.github.brody0125.springtestisolation.IsolationCustomizerFactory;
import io.github.brody0125.springtestisolation.WorkerStore;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.MergedContextConfiguration;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jdbc.backend", matches = "postgresql")
class JdbcTcIsolationFlywayTest {
    @Test void workerUrlDoesNotEnableBootMigrations() throws Exception {
        for (String requested : new String[]{null, "true", "false"}) {
            try (var context = new AnnotationConfigApplicationContext()) {
                var env = context.getEnvironment();
                if (requested != null) {
                    env.getPropertySources().addFirst(new MapPropertySource("consumer",
                            Map.of("spring.flyway.enabled", requested)));
                }
                var merged = new MergedContextConfiguration(getClass(), null, null, null, null);
                new IsolationCustomizerFactory().createContextCustomizer(getClass(), List.of())
                        .customizeContext(context, merged);
                var store = WorkerStore.get();
                assertEquals(store.jdbcUrl, env.getProperty("spring.flyway.url"));
                assertEquals("false", env.getProperty("spring.flyway.enabled"));
                context.registerBean("dataSource", DriverManagerDataSource.class, () ->
                        new DriverManagerDataSource(store.jdbcUrl, store.username(), store.password()));
                context.register(FlywayAutoConfiguration.class);
                context.refresh();
                assertTrue(context.getBeansOfType(Flyway.class).isEmpty());
            }
        }

        var store = WorkerStore.get();
        var source = new DriverManagerDataSource(store.jdbcUrl, store.username(), store.password());
        var jdbc = new JdbcTemplate(source);
        assertEquals(store.database, jdbc.queryForObject("SELECT current_database()", String.class));
        assertNull(jdbc.queryForObject("SELECT to_regclass('public.flyway_smoke')", String.class));

        // The Testcontainers init function already created a marker in this worker.
        var flyway = Flyway.configure().dataSource(source).baselineOnMigrate(true).baselineVersion("0").load();
        assertEquals(1, flyway.migrate().migrationsExecuted);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flyway_smoke", Integer.class));
        store.reset();
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flyway_smoke", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success", Integer.class));
        assertEquals(0, flyway.migrate().migrationsExecuted);
        // Positive control: the same worker and classpath support Boot's startup path.
        try (var control = new AnnotationConfigApplicationContext()) {
            control.getEnvironment().getPropertySources().addFirst(new MapPropertySource("consumer",
                    Map.of("spring.flyway.enabled", "true")));
            control.registerBean("dataSource", DriverManagerDataSource.class, () -> source);
            control.register(FlywayAutoConfiguration.class);
            control.refresh();
            assertEquals(1, control.getBeansOfType(Flyway.class).size());
        }
        try (var admin = store.openAdminJdbc(); var statement = admin.createStatement();
             var rows = statement.executeQuery("SELECT to_regclass('public.flyway_smoke')")) {
            assertTrue(rows.next());
            assertNull(rows.getString(1));
        }
    }
}
