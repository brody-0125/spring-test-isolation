package example;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

abstract class JdbcSliceProbe {
    @Configuration
    @EnableAutoConfiguration
    static class App {}

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;

    @Test
    @Timeout(60)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void commitsInItsOwnWorkerDatabase() throws Exception {
        String marker = getClass().getSimpleName();
        Path peerDir = Path.of(System.getProperty("sti.fixture.slicePeerDir"));
        Files.writeString(peerDir.resolve(marker + ".entered"), "entered");
        try (Connection connection = dataSource.getConnection()) {
            assertEquals("PostgreSQL", connection.getMetaData().getDatabaseProductName());
            assertTrue(connection.getAutoCommit(), "Expected a committed insert");
        }
        String database = jdbc.queryForObject("select current_database()", String.class);
        assertTrue(database != null && database.startsWith("ptk_"), "Expected a worker database");
        jdbc.execute("create table isolation_probe (id integer primary key, marker text)");
        jdbc.update("insert into isolation_probe values (1, ?)", marker);

        Path pending = Files.writeString(peerDir.resolve(marker + ".pending"), database);
        Files.move(pending, peerDir.resolve(marker + ".committed"), StandardCopyOption.ATOMIC_MOVE);
        String peer = marker.startsWith("First") ? marker.replace("First", "Second")
                : marker.replace("Second", "First");
        Path peerCommit = peerDir.resolve(peer + ".committed");
        // Wait for the other JVM's committed insert before checking visibility.
        while (!Files.exists(peerCommit)) {
            Thread.sleep(50);
        }
        assertTrue(!database.equals(Files.readString(peerCommit)), "Workers share a database");
        assertEquals(marker, jdbc.queryForObject("select marker from isolation_probe where id = 1", String.class));
        assertEquals(0, jdbc.queryForObject("select count(*) from isolation_probe where marker = ?", Integer.class, peer));
        System.out.println("STI_JDBC_SLICE " + ProcessHandle.current().pid() + " " + database + " " + marker);
    }
}

@JdbcTest
@ContextConfiguration(classes = JdbcSliceProbe.App.class)
abstract class DefaultJdbcSliceProbe extends JdbcSliceProbe {}
class FirstDefaultJdbcSliceTest extends DefaultJdbcSliceProbe {}
class SecondDefaultJdbcSliceTest extends DefaultJdbcSliceProbe {}

@JdbcTest
@ContextConfiguration(classes = JdbcSliceProbe.App.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
abstract class ExternalJdbcSliceProbe extends JdbcSliceProbe {}
class FirstExternalJdbcSliceTest extends ExternalJdbcSliceProbe {}
class SecondExternalJdbcSliceTest extends ExternalJdbcSliceProbe {}

@SpringBootTest(classes = JdbcSliceProbe.App.class)
abstract class FullContextProbe extends JdbcSliceProbe {}
class FirstFullContextTest extends FullContextProbe {}
class SecondFullContextTest extends FullContextProbe {}
