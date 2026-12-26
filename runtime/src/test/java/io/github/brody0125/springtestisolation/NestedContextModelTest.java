package io.github.brody0125.springtestisolation;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.*;

class NestedContextModelTest {
    @Configuration static class App {}

    @ContextConfiguration(classes = App.class)
    static class Outer {
        @Nested class Inherited {}

        @Nested
        @TestPropertySource(properties = "fixture.mode=nested")
        class OwnProperties {}

        @Nested
        @ActiveProfiles("fixture")
        class OwnProfiles {}

        @Nested class OwnDynamicProperty {
            @DynamicPropertySource
            static void properties(DynamicPropertyRegistry registry) {
                registry.add("fixture.mode", () -> "nested");
            }
        }

        @Nested
        @ContextConfiguration(classes = App.class)
        class ExplicitContext {}
    }

    @Test void inheritedEffectiveConfigurationIsAccepted() {
        assertEquals(merged(Outer.class), merged(Outer.Inherited.class));
        assertDoesNotThrow(() -> BeforeBoundaryListener.rejectUnsupportedTestModel(Outer.Inherited.class));
    }

    @Test void changedTestPropertySourceIsRejected() {
        assertDistinctContextRejected(Outer.OwnProperties.class);
    }

    @Test void changedActiveProfilesAreRejected() {
        assertDistinctContextRejected(Outer.OwnProfiles.class);
    }

    @Test void changedContextCustomizerIsRejected() {
        assertDistinctContextRejected(Outer.OwnDynamicProperty.class);
    }

    @Test void explicitNestedContextDeclarationRemainsRejected() {
        assertThrows(IllegalStateException.class,
                () -> BeforeBoundaryListener.rejectUnsupportedTestModel(Outer.ExplicitContext.class));
    }

    private static void assertDistinctContextRejected(Class<?> nested) {
        assertNotEquals(merged(Outer.class), merged(nested));
        var error = assertThrows(IllegalStateException.class,
                () -> BeforeBoundaryListener.rejectUnsupportedTestModel(nested));
        assertTrue(error.getMessage().contains("@Nested test classes must inherit the enclosing class context"));
    }

    private static Object merged(Class<?> type) {
        return BootstrapUtils.resolveTestContextBootstrapper(type).buildMergedContextConfiguration();
    }
}
