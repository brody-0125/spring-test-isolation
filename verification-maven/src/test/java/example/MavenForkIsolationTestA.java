package example;

import io.github.brody0125.springtestisolation.WorkerStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(classes = MavenStorageApp.class)
class MavenForkIsolationTestA extends MavenConsumerInfrastructure {
    @Autowired JdbcTemplate jdbc;
    @Autowired WorkerStore store;

    @Test
    void insertsPrimaryKeyOneInWorkerDatabase() {
        assertPrimaryKeyOneIsolated("A", jdbc, store);
    }
}
