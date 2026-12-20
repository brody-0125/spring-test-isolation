package io.github.brody0125.springtestisolation.gradle;

import io.github.brody0125.springtestisolation.gradle.infrastructure.InfrastructureVersions;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultTestRuntimeTest {
    private static final String MODULE = InfrastructureVersions.PUBLICATION_GROUP
            + ":spring-test-isolation-runtime:";
    private static final String VERSION = InfrastructureVersions.PUBLICATION_VERSION;

    private Project javaProject() {
        Project project = ProjectBuilder.builder().build();
        project.getPluginManager().apply("java");
        return project;
    }

    @Test void addsTheMatchingRuntimeOnlyToTheDefaultTestRuntime() {
        Project project = javaProject();
        IsolatedTestsPlugin.addDefaultTestRuntime(project);

        var runtime = project.getConfigurations().getByName("testRuntimeOnly").getDependencies();
        assertEquals(1, runtime.size());
        assertEquals(VERSION, runtime.iterator().next().getVersion());
        assertTrue(project.getConfigurations().getByName("testCompileClasspath").getAllDependencies().isEmpty());
        assertTrue(project.getConfigurations().getByName("runtimeClasspath").getAllDependencies().isEmpty());
    }

    @Test void doesNotDuplicateAnExistingMatchingCompileDependency() {
        Project project = javaProject();
        project.getDependencies().add("testImplementation", MODULE + VERSION);
        IsolatedTestsPlugin.addDefaultTestRuntime(project);
        assertTrue(project.getConfigurations().getByName("testRuntimeOnly").getDependencies().isEmpty());
        assertEquals(1, project.getConfigurations().getByName("testRuntimeClasspath").getAllDependencies().size());
    }

    @Test void rejectsAnExplicitDifferentRuntimeVersion() {
        Project project = javaProject();
        project.getDependencies().add("testImplementation", MODULE + "0.0.0-different");
        var error = assertThrows(GradleException.class, () -> IsolatedTestsPlugin.addDefaultTestRuntime(project));
        assertTrue(error.getMessage().contains("does not match"));
    }
}
