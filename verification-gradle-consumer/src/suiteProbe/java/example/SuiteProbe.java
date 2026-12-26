package example;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = SuiteProbe.App.class)
abstract class SuiteProbe {
    @Configuration
    @EnableAutoConfiguration
    static class App {}

    @Autowired JdbcTemplate jdbc;

    @Test
    void verifiesSuiteBoundary() {
        boolean isolated = Boolean.getBoolean("sti.fixture.expectIsolation");
        boolean inherited = getClass().getClassLoader()
                .getResource("sti-runtime-only-sentinel.txt") != null;
        assertEquals(isolated, inherited, "Default-runtime-only sentinel");
        String database = jdbc.queryForObject("select current_database()", String.class);
        assertNotNull(database);
        if (isolated) {
            assertTrue(database.startsWith("ptk_"), "Spring customizer must use the worker database");
            jdbc.execute("create table if not exists suite_probe (id integer primary key)");
            assertEquals(0, jdbc.queryForObject("select count(*) from suite_probe", Integer.class));
            jdbc.update("insert into suite_probe values (1)");
        } else {
            // Read-only control: never write to the fixture administrator database.
            assertEquals("postgres", database);
        }
        System.out.println("STI_SUITE " + getClass().getSimpleName()
                + " isolated=" + isolated + " database=" + database
                + " inherited=" + inherited);
    }
}

class FirstSuiteProbe extends SuiteProbe {}
class SecondSuiteProbe extends SuiteProbe {}
