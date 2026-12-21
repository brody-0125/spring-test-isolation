package example;

import io.github.brody0125.springtestisolation.WorkerStore;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

abstract class MavenConsumerInfrastructure {
    protected void assertPrimaryKeyOneIsolated(String label, JdbcTemplate jdbc, WorkerStore store) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS records (id integer primary key, value text)");
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM records", Integer.class));
        jdbc.update("INSERT INTO records VALUES (1, ?)", store.namespace);
        assertEquals(store.namespace, jdbc.queryForObject("SELECT value FROM records WHERE id=1", String.class));
        System.out.println("MAVEN_EVIDENCE class=" + label + " pid=" + ProcessHandle.current().pid()
                + " namespace=" + store.namespace);
    }
}
