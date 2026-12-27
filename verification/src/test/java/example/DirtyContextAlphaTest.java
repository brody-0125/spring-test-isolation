package example;

import org.junit.jupiter.api.*;
import org.springframework.test.annotation.DirtiesContext;
import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DirtyContextAlphaTest extends DirtyContextFixture {
    private static Hook original;

    @Test @Order(1) @DirtiesContext
    void dirtyFirstContext() {
        original = hook;
        assertEquals(1, hook.id);
        assertEquals(0, hook.marker());
        assertEquals(1, hook.resumes);
    }

    @Test @Order(2)
    void replacementRuns() {
        assertNotSame(original, hook);
        assertEquals(2, hook.id);
        replacement = hook;
        assertEquals(0, hook.marker());
        jdbc.update("INSERT INTO dirty_hook_marker VALUES (1)");
        assertEquals(1, hook.marker());
        System.out.println("DIRTY_HOOK_REPLACEMENT id=" + hook.id + " resumes=" + hook.resumes + " marker=1");
    }
}
