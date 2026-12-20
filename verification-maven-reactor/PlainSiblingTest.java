package example;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PlainSiblingTest {
    @Test void doesNotReceiveIsolationFromOtherModules() {
        assertNull(System.getProperty("springtestisolation.descriptor"));
        assertNull(System.getProperty("springtestisolation.task"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName(
                "io.github.brody0125.springtestisolation.WorkerStore", false, getClass().getClassLoader()));
        assertEquals("preserved", System.getProperty("fixture.consumerFlag"));
        assertEquals("preserved", System.getProperty("fixture.consumerProperty"));
    }
}
