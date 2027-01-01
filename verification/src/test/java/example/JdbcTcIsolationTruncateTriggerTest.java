package example;

import io.github.brody0125.springtestisolation.WorkerStore;
import java.util.List;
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
class JdbcTcIsolationTruncateTriggerTest {
    @Configuration(proxyBeanMethods = false)
    static class Config {}

    @Test void resetClearsOldRowsButCanWriteANewAuditEntry(@Autowired WorkerStore store) throws Exception {
        // Each operation opens a fresh connection to the same worker database.
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                store.jdbcUrl, store.username(), store.password()));
        assertEquals(store.database, jdbc.queryForObject("SELECT current_database()", String.class));

        jdbc.execute("CREATE SCHEMA trigger_fixture");
        try {
            jdbc.execute("CREATE TABLE trigger_fixture.orders (id integer PRIMARY KEY)");
            jdbc.execute("CREATE TABLE trigger_fixture.audit_log (msg text NOT NULL)");
            jdbc.execute("""
                    CREATE FUNCTION trigger_fixture.record_reset() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        INSERT INTO trigger_fixture.audit_log VALUES ('reset');
                        RETURN NULL;
                    END $$
                    """);
            jdbc.execute("""
                    CREATE TRIGGER audit_reset AFTER TRUNCATE ON trigger_fixture.orders
                    FOR EACH STATEMENT EXECUTE FUNCTION trigger_fixture.record_reset()
                    """);
            assertEquals(List.of("reset"), resetAndReadAudit(store, jdbc));

            jdbc.execute("DROP TRIGGER audit_reset ON trigger_fixture.orders");
            assertEquals(List.of(), resetAndReadAudit(store, jdbc));
        } finally {
            jdbc.execute("DROP SCHEMA trigger_fixture CASCADE");
        }
    }

    private static List<String> resetAndReadAudit(WorkerStore store, JdbcTemplate jdbc) throws Exception {
        jdbc.update("INSERT INTO trigger_fixture.orders VALUES (1)");
        jdbc.update("INSERT INTO trigger_fixture.audit_log VALUES ('before')");
        store.reset();
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM trigger_fixture.orders", Integer.class));
        return jdbc.queryForList("SELECT msg FROM trigger_fixture.audit_log", String.class);
    }
}
