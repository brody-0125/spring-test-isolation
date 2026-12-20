package io.github.brody0125.springtestisolation.maven;

import io.github.brody0125.springtestisolation.WorkerFrameworkSettings;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

final class SurefireIsolation {
    static final String SUREFIRE_COORDINATE = "org.apache.maven.plugins:maven-surefire-plugin";

    private SurefireIsolation() {}

    static Plugin requireSurefire(MavenProject project) throws MojoExecutionException {
        Plugin plugin = project.getPlugin(SUREFIRE_COORDINATE);
        if (plugin == null) {
            throw new MojoExecutionException(
                    "maven-surefire-plugin is required; spring-test-isolation maps each Surefire fork to a worker");
        }
        return plugin;
    }

    static PluginExecution requireTestExecution(Plugin surefire) throws MojoExecutionException {
        var executions = surefire.getExecutions().stream()
                .filter(execution -> execution.getGoals().contains("test") && !"none".equals(execution.getPhase()))
                .toList();
        if (executions.size() != 1) {
            throw new MojoExecutionException(
                    "Spring Test Isolation requires exactly one active Surefire test execution (found "
                            + executions.stream().map(PluginExecution::getId).toList()
                            + "); set phase to none on unused executions");
        }
        return executions.get(0);
    }

    static int parseForkCount(PluginExecution execution) throws MojoExecutionException {
        Xpp3Dom config = (Xpp3Dom) execution.getConfiguration();
        Xpp3Dom forkCount = config == null ? null : config.getChild("forkCount");
        String raw = forkCount != null ? forkCount.getValue() : null;
        if (raw == null || raw.isBlank()) return 1;
        if (!raw.chars().allMatch(Character::isDigit)) {
            throw new MojoExecutionException(
                    "forkCount must be a plain integer between 1 and 255 for worker isolation (got \""
                            + raw + "\"; per-core forms like 2C are unsupported)");
        }
        int forks;
        try {
            forks = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new MojoExecutionException("forkCount must be between 1 and 255 (got " + raw + ")", e);
        }
        if (forks < 1 || forks > 255) {
            throw new MojoExecutionException("forkCount must be between 1 and 255 (got " + forks + ")");
        }
        return forks;
    }

    static void apply(PluginExecution execution, String descriptorPath, String taskName) {
        Xpp3Dom config = (Xpp3Dom) execution.getConfiguration();
        if (config == null) config = new Xpp3Dom("configuration");
        setChildValue(config, "parallel", "none");
        setChildValue(config, "threadCount", "1");
        setChildValue(config, "perCoreThreadCount", "false");
        Xpp3Dom systemProperties = config.getChild("systemPropertyVariables");
        if (systemProperties == null) {
            systemProperties = new Xpp3Dom("systemPropertyVariables");
            config.addChild(systemProperties);
        }
        final Xpp3Dom properties = systemProperties;
        setChildValue(properties, "springtestisolation.descriptor", descriptorPath);
        setChildValue(properties, "springtestisolation.task", taskName);
        WorkerFrameworkSettings.junitPlatformSystemProperties()
                .forEach((key, value) -> setChildValue(properties, key, value));
        execution.setConfiguration(config);
    }

    private static void setChildValue(Xpp3Dom parent, String name, String value) {
        Xpp3Dom child = parent.getChild(name);
        if (child == null) {
            child = new Xpp3Dom(name);
            parent.addChild(child);
        }
        child.setValue(value);
    }
}
