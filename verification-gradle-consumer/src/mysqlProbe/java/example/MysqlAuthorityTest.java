package example;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = MysqlAuthorityTest.App.class)
abstract class MysqlAuthorityTest {
    @Configuration
    @EnableAutoConfiguration
    static class App {}

    @Autowired JdbcTemplate jdbc;

    @Test
    void selectsCreatedWorkerDatabaseFromPathlessAdminUrl() {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        assertNotNull(database);
        assertTrue(database.startsWith("ptk_"), "Expected the worker database");
        jdbc.execute("CREATE TABLE IF NOT EXISTS authority_probe (id INT PRIMARY KEY)");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM authority_probe", Integer.class));
        jdbc.update("INSERT INTO authority_probe VALUES (1)");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM authority_probe", Integer.class));
        System.out.println("STI_MYSQL_AUTHORITY " + ProcessHandle.current().pid()
                + " " + database + " " + getClass().getSimpleName());
    }
}

class FirstMysqlAuthorityTest extends MysqlAuthorityTest {}
class SecondMysqlAuthorityTest extends MysqlAuthorityTest {}
