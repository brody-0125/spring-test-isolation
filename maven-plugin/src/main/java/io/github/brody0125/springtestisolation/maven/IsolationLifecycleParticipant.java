package io.github.brody0125.springtestisolation.maven;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Exclusion;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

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
                PluginExecution test = SurefireIsolation.requireTestExecution(surefire);
                SurefireIsolation.apply(test,
                        ConfigureMojo.reserveDescriptorDirectory(project).resolve("connection.properties").toString(),
                        ConfigureMojo.taskName(project));
                boolean postgresOnly = postgresOnly(isolation);
                wireRuntime(project, isolation.getVersion(), postgresOnly);
                project.setContextValue(ConfigureMojo.POSTGRES_ONLY, postgresOnly);
                LOG.info(() -> "Configured Surefire execution " + test.getId() + " in " + project.getId());
            } catch (MojoExecutionException e) {
                throw new MavenExecutionException(project.getId() + ": " + e.getMessage(), e);
            }
        }
    }

    private static boolean postgresOnly(Plugin isolation) throws MojoExecutionException {
        Xpp3Dom config = (Xpp3Dom) isolation.getConfiguration();
        Xpp3Dom entry = config == null ? null : config.getChild("postgresOnly");
        if (entry == null || "false".equals(entry.getValue())) return false;
        if ("true".equals(entry.getValue())) return true;
        throw new MojoExecutionException("postgresOnly must be true or false in the isolation plugin configuration");
    }

    private static void wireRuntime(MavenProject project, String version, boolean postgresOnly)
            throws MojoExecutionException {
        if (version == null || version.isBlank()) {
            throw new MojoExecutionException("Declare a version for spring-test-isolation-maven-plugin");
        }
        for (Dependency dependency : project.getDependencies()) {
            if (isRuntimeJar(dependency)) {
                requireMatchingVersion(dependency, version);
                if (postgresOnly) {
                    throw new MojoExecutionException("postgresOnly requires the isolation plugin to manage the test runtime; "
                            + "remove the explicit spring-test-isolation-runtime dependency or disable postgresOnly");
                }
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
        if (postgresOnly) {
            exclude(runtime, "org.testcontainers", "*");
            exclude(runtime, "redis.clients", "*");
            exclude(runtime, "io.lettuce", "*");
            exclude(runtime, "org.springframework.data", "spring-data-redis");
            exclude(runtime, "com.mysql", "*");
            exclude(runtime, "com.oracle.database.jdbc", "*");
        }
        project.getModel().addDependency(runtime);
    }

    private static void exclude(Dependency dependency, String groupId, String artifactId) {
        if (dependency.getExclusions().stream().anyMatch(e ->
                groupId.equals(e.getGroupId()) && artifactId.equals(e.getArtifactId()))) return;
        Exclusion exclusion = new Exclusion();
        exclusion.setGroupId(groupId);
        exclusion.setArtifactId(artifactId);
        dependency.addExclusion(exclusion);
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
