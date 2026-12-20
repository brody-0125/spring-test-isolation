package io.github.brody0125.springtestisolation.maven;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;

import java.util.logging.Logger;

public final class IsolationLifecycleParticipant extends AbstractMavenLifecycleParticipant {
    private static final Logger LOG = Logger.getLogger(IsolationLifecycleParticipant.class.getName());
    private static final String ISOLATION_GROUP = "io.github.brody-0125";
    private static final String ISOLATION_PLUGIN = ISOLATION_GROUP + ":spring-test-isolation-maven-plugin";
    private static final String ISOLATION_RUNTIME = "spring-test-isolation-runtime";

    @Override
    public void afterProjectsRead(MavenSession session) throws MavenExecutionException {
        LOG.fine("Spring Test Isolation lifecycle participant discovered");
        for (MavenProject project : session.getProjects()) {
            Plugin isolation = project.getPlugin(ISOLATION_PLUGIN);
            if (isolation == null || !isolation.isExtensions()
                    || isolation.getExecutions().stream().noneMatch(execution -> execution.getGoals().contains("configure"))) {
                continue;
            }

            try {
                // Maven has already copied plugin defaults into its individual executions.
                Plugin surefire = SurefireIsolation.requireSurefire(project);
                PluginExecution test = surefire.getExecutions().stream()
                        .filter(execution -> "default-test".equals(execution.getId())
                                && execution.getGoals().contains("test"))
                        .findFirst()
                        .orElseThrow(() -> new MojoExecutionException("Could not find Surefire's default-test execution"));
                SurefireIsolation.apply(test,
                        ConfigureMojo.reserveDescriptorDirectory(project).resolve("connection.properties").toString(),
                        ConfigureMojo.taskName(project));
                wireRuntime(project, isolation.getVersion());
                LOG.info(() -> "Configured Surefire execution " + test.getId() + " in " + project.getId());
            } catch (MojoExecutionException e) {
                throw new MavenExecutionException(project.getId() + ": " + e.getMessage(), e);
            }
        }
    }

    private static void wireRuntime(MavenProject project, String version) throws MojoExecutionException {
        if (version == null || version.isBlank()) {
            throw new MojoExecutionException("Declare a version for spring-test-isolation-maven-plugin");
        }
        for (Dependency dependency : project.getDependencies()) {
            if (isRuntimeJar(dependency)) {
                requireMatchingVersion(dependency, version);
                return;
            }
        }

        Dependency runtime = new Dependency();
        if (project.getDependencyManagement() != null) {
            for (Dependency dependency : project.getDependencyManagement().getDependencies()) {
                if (isRuntimeJar(dependency)) {
                    requireMatchingVersion(dependency, version);
                    runtime = dependency.clone();
                    break;
                }
            }
        }
        runtime.setGroupId(ISOLATION_GROUP);
        runtime.setArtifactId(ISOLATION_RUNTIME);
        runtime.setVersion(version);
        runtime.setScope("test");
        project.getModel().addDependency(runtime);
    }

    private static boolean isRuntimeJar(Dependency dependency) {
        return ISOLATION_GROUP.equals(dependency.getGroupId())
                && ISOLATION_RUNTIME.equals(dependency.getArtifactId())
                && (dependency.getType() == null || "jar".equals(dependency.getType()))
                && (dependency.getClassifier() == null || dependency.getClassifier().isBlank());
    }

    private static void requireMatchingVersion(Dependency runtime, String version) throws MojoExecutionException {
        if (!version.equals(runtime.getVersion())) {
            throw new MojoExecutionException(ISOLATION_RUNTIME + " version " + runtime.getVersion()
                    + " does not match spring-test-isolation-maven-plugin " + version);
        }
    }
}
