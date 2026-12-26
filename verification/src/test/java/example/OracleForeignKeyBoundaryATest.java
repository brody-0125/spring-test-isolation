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
        jdbc.execute("CREATE TABLE boundary_parent (id NUMBER PRIMARY KEY)");
        jdbc.execute("CREATE TABLE boundary_child (id NUMBER PRIMARY KEY, parent_id NUMBER, "
                + "CONSTRAINT boundary_fk FOREIGN KEY (parent_id) REFERENCES boundary_parent(id))");
        jdbc.update("INSERT INTO boundary_parent VALUES (1)");
        jdbc.update("INSERT INTO boundary_child VALUES (1, 1)");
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
