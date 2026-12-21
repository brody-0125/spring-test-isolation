package io.github.brody0125.springtestisolation.maven;

import io.github.brody0125.springtestisolation.InfrastructureDescriptor;
import io.github.brody0125.springtestisolation.WorkerDescriptorFiles;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

@Mojo(name = "configure", defaultPhase = LifecyclePhase.PROCESS_TEST_RESOURCES, threadSafe = true)
public class ConfigureMojo extends AbstractMojo {
    static final String POSTGRES_ONLY = "springtestisolation.maven.postgresOnly";
    private static final String RUN_DIRECTORY = "springtestisolation.maven.runDirectory";
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(property = "springtestisolation.jdbcBackend", defaultValue = InfrastructureDescriptor.DEFAULT_JDBC_BACKEND)
    private String jdbcBackend;

    @Parameter(property = "springtestisolation.cacheBackend", defaultValue = InfrastructureDescriptor.DEFAULT_CACHE_BACKEND)
    private String cacheBackend;

    @Parameter(property = "springtestisolation.maxCacheSlots", defaultValue = "255")
    private int maxCacheSlots;

    @Parameter(defaultValue = "false")
    private boolean postgresOnly;

    @Override
    public void execute() throws MojoExecutionException {
        if (postgresOnly != Boolean.TRUE.equals(project.getContextValue(POSTGRES_ONLY))) {
            throw new MojoExecutionException("Set postgresOnly in the plugin configuration, not in an individual execution");
        }
        if (postgresOnly && !InfrastructureDescriptor.DEFAULT_JDBC_BACKEND.equals(jdbcBackend)) {
            throw new MojoExecutionException("postgresOnly requires the postgresql JDBC backend");
        }
        Plugin surefire = SurefireIsolation.requireSurefire(project);
        int forks = SurefireIsolation.parseForkCount(SurefireIsolation.requireTestExecution(surefire));
        if (forks > maxCacheSlots) {
            throw new MojoExecutionException(
                    "forkCount (" + forks + ") cannot exceed springtestisolation.maxCacheSlots (" + maxCacheSlots + ")");
        }
        try {
            Path directory = descriptorDirectory(project);
            Path descriptor = WorkerDescriptorFiles.writeBase(directory, jdbcBackend, cacheBackend, maxCacheSlots);
            String descriptorPath = descriptor.toAbsolutePath().toString();
            getLog().info("spring-test-isolation descriptor at " + descriptorPath
                    + " for " + forks + " Surefire fork(s); containers are not started by this plugin");
        } catch (IllegalArgumentException | IOException e) {
            throw new MojoExecutionException(e.getMessage(), e);
        }
    }

    static Path reserveDescriptorDirectory(MavenProject project) throws MojoExecutionException {
        if (project.getContextValue(RUN_DIRECTORY) == null) {
            Path directory = Path.of(project.getBuild().getDirectory(), "spring-test-isolation", "worker",
                    UUID.randomUUID().toString()).toAbsolutePath();
            project.setContextValue(RUN_DIRECTORY, directory.toString());
        }
        return descriptorDirectory(project);
    }

    static Path descriptorDirectory(MavenProject project) throws MojoExecutionException {
        Object path = project.getContextValue(RUN_DIRECTORY);
        if (!(path instanceof String directory)) {
            throw new MojoExecutionException("Enable extensions on spring-test-isolation-maven-plugin and bind configure to the lifecycle");
        }
        return Path.of(directory);
    }

    static String taskName(MavenProject project) {
        return project.getGroupId() + ":" + project.getArtifactId();
    }
}
