package io.github.brody0125.springtestisolation.maven;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;

public final class IsolationLifecycleParticipant extends AbstractMavenLifecycleParticipant {
    private static final String ISOLATION_PLUGIN = "io.github.brody-0125:spring-test-isolation-maven-plugin";

    @Override
    public void afterProjectsRead(MavenSession session) throws MavenExecutionException {
        for (MavenProject project : session.getProjects()) {
            Plugin isolation = project.getPlugin(ISOLATION_PLUGIN);
            if (isolation == null || !isolation.isExtensions()
                    || isolation.getExecutions().stream().noneMatch(execution -> execution.getGoals().contains("configure"))) {
                continue;
            }

            try {
                // Maven snapshots Surefire's configuration when it builds the execution plan.
                SurefireIsolation.apply(SurefireIsolation.requireSurefire(project),
                        ConfigureMojo.descriptorDirectory(project).resolve("connection.properties").toString(),
                        ConfigureMojo.taskName(project));
            } catch (MojoExecutionException e) {
                throw new MavenExecutionException(project.getId() + ": " + e.getMessage(), e);
            }
        }
    }
}
