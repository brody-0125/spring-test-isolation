package io.github.brody0125.springtestisolation.maven;

import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SurefireIsolationTest {
    @Test
    void rejectsPerCoreForkCount() {
        PluginExecution execution = new PluginExecution();
        Xpp3Dom config = new Xpp3Dom("configuration");
        Xpp3Dom forkCount = new Xpp3Dom("forkCount");
        forkCount.setValue("2C");
        config.addChild(forkCount);
        execution.setConfiguration(config);
        assertThrows(MojoExecutionException.class, () -> SurefireIsolation.parseForkCount(execution));
    }

    @Test
    void defaultsForkCountToOne() throws MojoExecutionException {
        PluginExecution execution = new PluginExecution();
        execution.setConfiguration(new Xpp3Dom("configuration"));
        assertEquals(1, SurefireIsolation.parseForkCount(execution));
    }

    @Test
    void selectsOnlyTheActiveTestGoal() throws MojoExecutionException {
        Plugin plugin = new Plugin();
        plugin.addExecution(execution("default-test", "none", "test"));
        PluginExecution selected = execution("isolated-unit", "test", "test");
        plugin.addExecution(selected);
        plugin.addExecution(execution("report", "test", "help"));

        assertEquals(selected, SurefireIsolation.requireTestExecution(plugin));
    }

    @Test
    void rejectsMissingOrAmbiguousTestExecutions() {
        Plugin plugin = new Plugin();
        assertThrows(MojoExecutionException.class, () -> SurefireIsolation.requireTestExecution(plugin));
        plugin.addExecution(execution("default-test", "test", "test"));
        plugin.addExecution(execution("additional-tests", null, "test"));
        assertThrows(MojoExecutionException.class, () -> SurefireIsolation.requireTestExecution(plugin));
    }

    private static PluginExecution execution(String id, String phase, String goal) {
        PluginExecution execution = new PluginExecution();
        execution.setId(id);
        execution.setPhase(phase);
        execution.addGoal(goal);
        return execution;
    }
}
