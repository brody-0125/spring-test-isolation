package example;

import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import static org.junit.jupiter.api.Assertions.*;

class DirtyContextBetaTest extends DirtyContextFixture {
    @Test @DirtiesContext
    void reuseReplacementThenDirtyLastMethod() {
        assertSame(replacement, hook, "Smart Context must retain the replacement until this class");
        assertEquals(0, hook.marker());
        assertEquals(2, created.get());
        System.out.println("DIRTY_HOOK_REUSED id=" + hook.id + " resumes=" + hook.resumes + " marker=0");
    }
}
