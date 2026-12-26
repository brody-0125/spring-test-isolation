package example;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = TestApplication.class)
class NestedPerClassInheritTest {
    @Autowired ApplicationContext enclosing;

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class Inherited {
        @Autowired ApplicationContext nested;
        @Autowired JdbcTemplate jdbc;

        @Test void inheritedPerClassContextRuns() {
            assertSame(enclosing, nested);
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM records", Integer.class));
            System.out.println("NESTED_PER_CLASS_INHERITED same_context=true");
        }
    }
}
