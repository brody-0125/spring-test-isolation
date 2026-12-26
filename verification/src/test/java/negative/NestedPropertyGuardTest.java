package negative;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.test.context.TestPropertySource;

@Tag("guard")
@SpringBootTest(classes = NestedPropertyGuardTest.App.class)
class NestedPropertyGuardTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {
        @Bean Object nestedGuardSentinel(Environment environment) {
            System.out.println("NESTED_GUARD_CONTEXT " + environment.getProperty("fixture.mode", "outer"));
            return new Object();
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @TestPropertySource(properties = "fixture.mode=distinct")
    class DistinctContext {
        @Autowired Environment environment;

        @Test void forbiddenBody() {
            System.out.println("NESTED_GUARD_FORBIDDEN_BODY " + environment.getProperty("fixture.mode"));
        }
    }
}
