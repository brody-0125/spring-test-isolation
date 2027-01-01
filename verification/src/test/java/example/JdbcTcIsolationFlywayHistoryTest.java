package example;

import io.github.brody0125.springtestisolation.WorkerStore;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringJUnitConfig
@EnabledIfSystemProperty(named = "jdbc.backend", matches = "postgresql")
class JdbcTcIsolationFlywayHistoryTest {
    @Configuration(proxyBeanMethods = false)
    static class Config {}

    @Test void resetKeepsOnlyTheDefaultFlywayHistoryName(@Autowired WorkerStore store) throws Exception {
        var source = new DriverManagerDataSource(store.jdbcUrl, store.username(), store.password());
        var jdbc = new JdbcTemplate(source);
        assertEquals(store.database, jdbc.queryForObject("SELECT current_database()", String.class));

        // Keep both migrations separate from the Testcontainers marker in public.
        jdbc.execute("CREATE SCHEMA history_default; CREATE SCHEMA history_custom");
        try {
            var standard = Flyway.configure().dataSource(source).defaultSchema("history_default").load();
            var custom = Flyway.configure().dataSource(source).defaultSchema("history_custom")
                    .table("orders_history").load();
            assertEquals(1, standard.migrate().migrationsExecuted);
            assertEquals(1, custom.migrate().migrationsExecuted);
            assertEquals(1, appliedV1(jdbc, "history_default.flyway_schema_history"));
            assertEquals(1, appliedV1(jdbc, "history_custom.orders_history"));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM history_default.flyway_smoke", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM history_custom.flyway_smoke", Integer.class));

            store.reset();

            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM history_default.flyway_smoke", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM history_custom.flyway_smoke", Integer.class));
            assertEquals(1, appliedV1(jdbc, "history_default.flyway_schema_history"));
            assertEquals(0, appliedV1(jdbc, "history_custom.orders_history"));
            assertEquals(0, standard.info().pending().length);
            var pending = custom.info().pending();
            assertEquals(1, pending.length);
            assertEquals("1", pending[0].getVersion().getVersion());
        } finally {
            jdbc.execute("DROP SCHEMA history_default, history_custom CASCADE");
        }
    }

    private static int appliedV1(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE version = '1' AND success", Integer.class);
    }
}
