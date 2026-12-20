package io.github.brody0125.springtestisolation.maven;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;

import java.util.logging.Logger;

public final class IsolationLifecycleParticipant extends AbstractMavenLifecycleParticipant {
    private static final Logger LOG = Logger.getLogger(IsolationLifecycleParticipant.class.getName());
    private static final String ISOLATION_PLUGIN = "io.github.brody-0125:spring-test-isolation-maven-plugin";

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
                        ConfigureMojo.descriptorDirectory(project).resolve("connection.properties").toString(),
                        ConfigureMojo.taskName(project));
                LOG.info(() -> "Configured Surefire execution " + test.getId() + " in " + project.getId());
            } catch (MojoExecutionException e) {
                throw new MavenExecutionException(project.getId() + ": " + e.getMessage(), e);
            }
        }
    }
}
