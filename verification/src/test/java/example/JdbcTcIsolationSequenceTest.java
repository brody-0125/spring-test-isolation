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
class JdbcTcIsolationSequenceTest {
    @Configuration(proxyBeanMethods = false)
    static class Config {}

    @Test void workerResetRestartsOnlyOwnedSequences(@Autowired WorkerStore store) throws Exception {
        // Each statement uses a fresh connection to the same worker database.
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                store.jdbcUrl, store.username(), store.password()));
        assertEquals(store.database, jdbc.queryForObject("SELECT current_database()", String.class));

        jdbc.execute("CREATE SCHEMA sequence_fixture");
        try {
            jdbc.execute("CREATE SEQUENCE sequence_fixture.standalone START WITH 41");
            jdbc.execute("CREATE SEQUENCE sequence_fixture.attached START WITH 41");
            jdbc.execute("""
                    CREATE TABLE sequence_fixture.orders (
                        id bigint DEFAULT nextval('sequence_fixture.standalone'),
                        audit_id bigint DEFAULT nextval('sequence_fixture.attached')
                    )
                    """);
            jdbc.execute("ALTER SEQUENCE sequence_fixture.attached OWNED BY sequence_fixture.orders.audit_id");
            assertEquals(List.of(41L, 41L), insert(jdbc));

            store.reset();

            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM sequence_fixture.orders", Integer.class));
            assertEquals(List.of(42L, 41L), insert(jdbc));
        } finally {
            jdbc.execute("DROP SCHEMA sequence_fixture CASCADE");
        }
    }

    private static List<Long> insert(JdbcTemplate jdbc) {
        return jdbc.queryForObject("INSERT INTO sequence_fixture.orders DEFAULT VALUES RETURNING id, audit_id",
                (rs, row) -> List.of(rs.getLong(1), rs.getLong(2)));
    }
}
