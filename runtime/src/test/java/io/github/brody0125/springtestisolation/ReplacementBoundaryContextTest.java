package io.github.brody0125.springtestisolation;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import static org.junit.jupiter.api.Assertions.*;

class ReplacementBoundaryContextTest {
    private static final class Hook implements ClassBoundary {
        int resumes, quiesces, resets;
        @Override public void resume() { resumes++; }
        @Override public void quiesce() { quiesces++; }
        @Override public void reset() { resets++; }
    }

    private static GenericApplicationContext context(Hook hook) {
        var context = new GenericApplicationContext();
        context.registerBean("hook", ClassBoundary.class, () -> hook);
        context.refresh();
        return context;
    }

    @Test void adoptsReplacementOnceWithoutResumingUnrelatedContextAgain() throws Exception {
        Hook unrelated = new Hook(), original = new Hook(), replacement = new Hook();
        try (var cached = context(unrelated); var old = context(original); var current = context(replacement)) {
            BoundaryState.contexts.add(cached);
            BoundaryState.contexts.add(old);
            BoundaryCalls.invoke(BoundaryCalls.Phase.RESUME);
            old.close();

            BoundaryState.adoptReplacement(current);
            BoundaryState.adoptReplacement(current);
            BoundaryState.adoptReplacement(cached);
            assertEquals(1, original.resumes);
            assertEquals(1, unrelated.resumes);
            assertEquals(1, replacement.resumes);

            BoundaryCalls.invoke(BoundaryCalls.Phase.QUIESCE);
            BoundaryCalls.invoke(BoundaryCalls.Phase.RESET);
            assertEquals(0, original.quiesces);
            assertEquals(0, original.resets);
            assertEquals(1, unrelated.quiesces);
            assertEquals(1, unrelated.resets);
            assertEquals(1, replacement.quiesces);
            assertEquals(1, replacement.resets);
            assertFalse(BoundaryState.contexts.contains(old));
        } finally {
            BoundaryState.contexts.clear();
        }
    }
}
