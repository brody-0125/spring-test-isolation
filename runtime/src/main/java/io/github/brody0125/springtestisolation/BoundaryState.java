package io.github.brody0125.springtestisolation;

import org.springframework.context.ConfigurableApplicationContext;
import java.util.*;

final class BoundaryState {
    static final Set<ConfigurableApplicationContext> contexts = Collections.newSetFromMap(new IdentityHashMap<>());
    static Class<?> running;
    // A method-level context refresh may replace the context registered at class start.
    // Only resume the newly adopted context; other cached contexts were already resumed.
    static void adoptReplacement(ConfigurableApplicationContext context) throws Exception {
        if (contexts.add(context)) {
            BoundaryCalls.invoke(BoundaryCalls.Phase.RESUME, context.getBeansOfType(ClassBoundary.class).values());
        }
    }
    static List<ClassBoundary> hooks() {
        contexts.removeIf(c -> !c.isActive());
        return contexts.stream().flatMap(c -> c.getBeansOfType(ClassBoundary.class).values().stream()).toList();
    }
    private BoundaryState() {}
}
