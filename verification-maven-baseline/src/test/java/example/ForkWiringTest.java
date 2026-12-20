package example;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForkWiringTest {
    @Test void itGetsTheIsolationRuntimeAndPreservesConsumerProperties() throws ClassNotFoundException {
        Class.forName("io.github.brody0125.springtestisolation.WorkerStore", false, getClass().getClassLoader());
        assertEquals(42, CoverageProbe.increment(41));
        assertEquals("preserved", System.getProperty("fixture.consumerFlag"));
        assertEquals("preserved", System.getProperty("fixture.consumerProperty"));
        String descriptor = System.getProperty("springtestisolation.descriptor");
        assertNotNull(descriptor, "Surefire fork did not receive the isolation descriptor");
        assertTrue(Files.isRegularFile(Path.of(descriptor)), "Fork descriptor does not exist");
        assertEquals("example:" + System.getProperty("fixture.module"),
                System.getProperty("springtestisolation.task"));
        assertTrue(Path.of(descriptor).normalize().startsWith(
                Path.of(System.getProperty("fixture.buildDirectory"), "spring-test-isolation").normalize()),
                "Descriptor does not belong to this module");
    }
}
