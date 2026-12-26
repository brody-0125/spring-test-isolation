package example;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("negative")
@EnabledIfSystemProperty(named = "jdbc.backend", matches = "oracle")
@SpringBootTest(classes = OracleTestApplication.class)
class OracleForeignKeyBoundaryATest {
    @Autowired JdbcTemplate jdbc;

    @Test void leavesEnabledForeignKeyForClassBoundary() {
        jdbc.execute("CREATE TABLE boundary_parent (id NUMBER PRIMARY KEY, child_id NUMBER)");
        jdbc.execute("CREATE TABLE boundary_child (id NUMBER PRIMARY KEY, parent_id NUMBER, "
                + "CONSTRAINT boundary_child_fk FOREIGN KEY (parent_id) REFERENCES boundary_parent(id))");
        jdbc.execute("ALTER TABLE boundary_parent ADD CONSTRAINT boundary_parent_fk "
                + "FOREIGN KEY (child_id) REFERENCES boundary_child(id)");
        jdbc.update("INSERT INTO boundary_parent VALUES (1, NULL)");
        jdbc.update("INSERT INTO boundary_child VALUES (1, 1)");
        jdbc.update("UPDATE boundary_parent SET child_id = 1 WHERE id = 1");
        System.out.println("ORACLE_FK_FIRST_BODY");
    }
}

@Tag("negative")
@EnabledIfSystemProperty(named = "jdbc.backend", matches = "oracle")
@SpringBootTest(classes = OracleTestApplication.class)
class OracleForeignKeyBoundaryBTest {
    @Test void mustNotRunAfterResetFailure() {
        System.out.println("ORACLE_FK_FORBIDDEN_BODY");
        throw new AssertionError("A poisoned worker executed the next class");
    }
}
