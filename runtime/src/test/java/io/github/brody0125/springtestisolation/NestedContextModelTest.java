package io.github.brody0125.springtestisolation;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.BootstrapUtils;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.MergedContextConfiguration;

import java.util.List;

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

    @ContextConfiguration(classes = App.class)
    static class StaticMember {}

    @Test void listenerRejectsStaticMemberBeforeLoadingTheContext() {
        var test = BootstrapUtils.resolveTestContextBootstrapper(StaticMember.class).buildTestContext();
        var error = assertThrows(IllegalStateException.class,
                () -> new BeforeBoundaryListener().beforeTestClass(test));
        assertTrue(error.getMessage().contains("Static member test classes"));
        assertTrue(error.getMessage().contains("top-level class"));
        assertFalse(test.hasApplicationContext());
    }

    @Test void earlyCustomizerReportsTheSameStaticMemberRestriction() {
        try (var context = new GenericApplicationContext()) {
            var customizer = new IsolationCustomizerFactory().createContextCustomizer(StaticMember.class, List.of());
            var error = assertThrows(IllegalStateException.class,
                    () -> customizer.customizeContext(context, merged(StaticMember.class)));
            assertTrue(error.getMessage().contains("Static member test classes"));
            assertTrue(error.getMessage().contains("top-level class"));
            assertFalse(context.isActive());
        }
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

    @Test void distinctContextCustomizerRejectsBeforeInfrastructureAttachment() {
        try (var context = new GenericApplicationContext()) {
            var type = Outer.OwnProperties.class;
            var customizer = new IsolationCustomizerFactory().createContextCustomizer(type, List.of());
            var error = assertThrows(IllegalStateException.class,
                    () -> customizer.customizeContext(context, merged(type)));
            // No JDBC URL is configured: this checks the model before attachOverlay.
            assertTrue(error.getMessage().contains("@Nested test classes must inherit the enclosing class context"));
            assertFalse(context.isActive());
        }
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

    private static MergedContextConfiguration merged(Class<?> type) {
        return BootstrapUtils.resolveTestContextBootstrapper(type).buildMergedContextConfiguration();
    }
}
