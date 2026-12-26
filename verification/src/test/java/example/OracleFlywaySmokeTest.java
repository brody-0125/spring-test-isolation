package example;

import io.github.brody0125.springtestisolation.WorkerStore;
import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "jdbc.backend", matches = "oracle")
@SpringBootTest(classes = OracleTestApplication.class)
class OracleFlywaySmokeTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkerStore store;

    @Test void flywayMigratesWorkerDatabase() throws Exception {
        var flyway = Flyway.configure().dataSource(store.jdbcUrl, store.username(), store.password())
                .locations("classpath:db/migration").baselineOnMigrate(true).baselineVersion("0").load();
        assertEquals("flyway_schema_history", flyway.getConfiguration().getTable());
        System.out.println("ORACLE_FLYWAY_ARTIFACT "
                + Path.of(Flyway.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getFileName());
        assertEquals(1, flyway.migrate().migrationsExecuted);
        assertEquals(1, count("flyway_smoke"));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_tables WHERE table_name = 'flyway_schema_history'", Integer.class));
        String history = "SELECT \"installed_rank\", \"version\", \"script\", \"checksum\", \"success\" "
                + "FROM \"flyway_schema_history\" ORDER BY \"installed_rank\"";
        var before = jdbc.queryForList(history);
        assertFalse(before.isEmpty());
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"flyway_schema_history\" WHERE \"version\" = '1' AND \"success\" = 1",
                Integer.class));

        // Oracle permits these uppercase names to coexist with the quoted lowercase history.
        for (String table : new String[]{"FLYWAY_SCHEMA_HISTORY", "DATABASECHANGELOG", "DATABASECHANGELOGLOCK",
                "\"ordinary_lowercase\""}) {
            jdbc.execute("CREATE TABLE " + table + " (id NUMBER PRIMARY KEY)");
            jdbc.update("INSERT INTO " + table + " VALUES (1)");
        }

        store.reset();
        var after = jdbc.queryForList(history);
        int app = count("flyway_smoke");
        int lower = count("\"ordinary_lowercase\"");
        int upper = count("FLYWAY_SCHEMA_HISTORY");
        System.out.println("ORACLE_FLYWAY_RESET_OBSERVATION before=" + before.size() + " after=" + after.size()
                + " app=" + app + " lower=" + lower + " upper=" + upper);
        assertEquals(0, app);
        assertEquals(0, lower);
        assertEquals(1, upper);
        assertEquals(1, count("DATABASECHANGELOG"));
        assertEquals(1, count("DATABASECHANGELOGLOCK"));
        assertEquals(before, after, "Flyway history must survive worker reset");
        assertEquals(0, flyway.migrate().migrationsExecuted, "V1 must not run a second time");
        assertEquals(before, jdbc.queryForList(history));
        assertEquals(0, count("flyway_smoke"));
        System.out.println("ORACLE_FLYWAY_RESET_EVIDENCE retained=true reapplied=0 controls=passed");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
