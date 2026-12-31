package example;

import io.github.brody0125.springtestisolation.WorkerStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfSystemProperty(named = "jdbc.backend", matches = "postgresql")
class JdbcTcIsolationMaterializedViewTest {
    @Test void workerResetDoesNotRefreshMaterializedViews() throws Exception {
        var store = WorkerStore.get();
        // Each operation opens a new connection to the same worker database.
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                store.jdbcUrl, store.username(), store.password()));
        assertEquals(store.database, jdbc.queryForObject("SELECT current_database()", String.class));

        jdbc.execute("CREATE TABLE report_marker (worker text NOT NULL)");
        try {
            jdbc.update("INSERT INTO report_marker VALUES (?)", store.namespace);
            jdbc.execute("CREATE VIEW live_report AS SELECT worker FROM report_marker");
            jdbc.execute("CREATE MATERIALIZED VIEW saved_report AS SELECT worker FROM report_marker");
            assertEquals(store.namespace, jdbc.queryForObject("SELECT worker FROM live_report", String.class));
            assertEquals(store.namespace, jdbc.queryForObject("SELECT worker FROM saved_report", String.class));

            store.reset();

            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM report_marker", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_report", Integer.class));
            assertEquals(store.namespace, jdbc.queryForObject("SELECT worker FROM saved_report", String.class));

            jdbc.execute("REFRESH MATERIALIZED VIEW saved_report");
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM saved_report", Integer.class));
        } finally {
            // Drop the fixture table and its two dependent views.
            jdbc.execute("DROP TABLE report_marker CASCADE");
        }
    }
}
