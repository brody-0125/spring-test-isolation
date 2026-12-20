package example;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = IsolationTest.App.class)
abstract class IsolationTest {
    @Configuration
    @EnableAutoConfiguration
    static class App {}

    @Autowired JdbcTemplate jdbc;

    @Test
    void storesTheSameKeyInItsOwnDatabase() {
        String database = jdbc.queryForObject("select current_database()", String.class);
        assertTrue(database != null && database.startsWith("ptk_"), "Expected a worker database");
        String marker = getClass().getSimpleName();
        jdbc.execute("create table if not exists isolation_probe (id integer primary key, marker text)");
        jdbc.update("insert into isolation_probe values (1, ?)", marker);
        assertEquals(marker, jdbc.queryForObject("select marker from isolation_probe where id = 1", String.class));
        System.out.println("STI_FIXTURE " + System.getProperty("org.gradle.test.worker") + " " + database + " " + marker);
    }
}

class FirstIsolationTest extends IsolationTest {}
class SecondIsolationTest extends IsolationTest {}
