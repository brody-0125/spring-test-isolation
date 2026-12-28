package io.github.brody0125.springtestisolation.gradle;

import io.github.brody0125.springtestisolation.InfrastructureDescriptor;
import io.github.brody0125.springtestisolation.WorkerDescriptorFiles;
import io.github.brody0125.springtestisolation.WorkerFrameworkSettings;
import org.gradle.api.*;
import org.gradle.api.provider.*;
import org.gradle.api.artifacts.ExternalModuleDependency;
import org.gradle.api.artifacts.ProjectDependency;
import org.gradle.api.plugins.JavaPlugin;
import io.github.brody0125.springtestisolation.gradle.infrastructure.InfrastructureVersions;
import org.gradle.api.tasks.*;
import org.gradle.api.tasks.testing.Test;
import org.gradle.api.tasks.testing.junitplatform.JUnitPlatformOptions;
import org.gradle.api.tasks.testing.testng.TestNGOptions;
import org.gradle.process.CommandLineArgumentProvider;
import io.github.brody0125.springtestisolation.gradle.infrastructure.InfrastructureProviders;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class IsolatedTestsPlugin implements Plugin<Project> {
    public static class ValidateSettings implements Action<Task> {
        @Override public void execute(Task task) {
            validateFramework((Test) task);
        }
    }
    static void applyFramework(Test test) {
        if (test.getOptions() instanceof TestNGOptions testng) {
            configureTestNG(testng);
            return;
        }
        if (!(test.getOptions() instanceof JUnitPlatformOptions)) test.useJUnitPlatform();
        WorkerFrameworkSettings.junitPlatformSystemProperties().forEach(test::systemProperty);
    }
    static void configureTestNG(TestNGOptions options) {
        validateTestNG(options);
        options.setParallel("none");
        options.setThreadCount(1);
    }
    static void validateFramework(Test test) {
        if (test.getOptions() instanceof TestNGOptions testng) {
            validateTestNG(testng);
            return;
        }
        if (!(test.getOptions() instanceof JUnitPlatformOptions))
            throw new GradleException("Only JUnit Platform and TestNG are supported with worker isolation");
        Map<String, String> required = WorkerFrameworkSettings.junitPlatformSystemProperties();
        required.forEach((key, value) -> {
            if (!value.equals(String.valueOf(test.getSystemProperties().get(key))))
                throw new GradleException("Incompatible test setting: " + key + " must be " + value);
            for (String argument : test.getJvmArgs()) {
                if (argument.startsWith("-D" + key + "=") && !argument.equals("-D" + key + "=" + value))
                    throw new GradleException("Incompatible JVM argument: " + argument);
            }
        });
    }
    static void validateTestNG(TestNGOptions options) {
        String parallel = options.getParallel();
        if (parallel != null && !parallel.isBlank() && !"none".equalsIgnoreCase(parallel)
                && !"false".equalsIgnoreCase(parallel))
            throw new GradleException("TestNG parallel execution must be disabled inside each Gradle worker");
        if (options.getThreadCount() > 1)
            throw new GradleException("TestNG threadCount must be 1 inside each Gradle worker");
        if (!options.getSuiteXmlFiles().isEmpty())
            throw new GradleException("TestNG suite XML is unsupported with worker isolation");
    }
    static void validateSlots(Integer slots) {
        if (slots == null) return;
        try {
            WorkerDescriptorFiles.baseProperties(
                    InfrastructureDescriptor.DEFAULT_JDBC_BACKEND,
                    InfrastructureDescriptor.DEFAULT_CACHE_BACKEND,
                    slots);
        } catch (IllegalArgumentException e) {
            throw new GradleException(e.getMessage(), e);
        }
    }
    public abstract static class Options {
        public abstract Property<Integer> getWorkers();
        public abstract Property<String> getJdbcBackend();
        public abstract Property<String> getCacheBackend();
        public abstract Property<String> getPostgresImage();
        public abstract Property<String> getMysqlImage();
        public abstract Property<String> getOracleImage();
        public abstract Property<String> getRedisImage();
        public abstract Property<Integer> getRedisLogicalDatabases();
        public abstract Property<Integer> getMaxCacheSlots();
    }
    public static class ConnectionArguments implements CommandLineArgumentProvider {
        private final Provider<Containers> service;
        public ConnectionArguments(Provider<Containers> service) { this.service = service; }
        @Internal public Provider<Containers> getService() { return service; }
        @Override public Iterable<String> asArguments() {
            return List.of("-Dspringtestisolation.descriptor=" + service.get().descriptor());
        }
    }
    static void addDefaultTestRuntime(Project project) {
        addDefaultTestRuntime(project, false);
    }
    private static void addDefaultTestRuntime(Project project, boolean postgresOnly) {
        String group = InfrastructureVersions.PUBLICATION_GROUP;
        String version = InfrastructureVersions.PUBLICATION_VERSION;
        String artifact = "spring-test-isolation-runtime";
        var configurations = project.getConfigurations();
        var implementation = configurations.getByName(JavaPlugin.TEST_IMPLEMENTATION_CONFIGURATION_NAME);
        var runtimeOnly = configurations.getByName(JavaPlugin.TEST_RUNTIME_ONLY_CONFIGURATION_NAME);
        String coordinates = group + ":" + artifact + ":" + version;
        var defaultRuntime = (ExternalModuleDependency) project.getDependencies().create(coordinates);
        if (postgresOnly) {
            // Exclude only this plugin's edge; consumer-owned dependencies remain intact.
            for (String optionalGroup : List.of("org.testcontainers", "redis.clients", "io.lettuce",
                    "com.mysql", "com.oracle.database.jdbc", "org.postgresql")) {
                defaultRuntime.exclude(Map.of("group", optionalGroup));
            }
            defaultRuntime.exclude(Map.of("group", "org.springframework.data", "module", "spring-data-redis"));
        }
        project.getDependencies().getConstraints().add(runtimeOnly.getName(), coordinates,
                constraint -> constraint.version(v -> v.strictly(version)));
        runtimeOnly.withDependencies(dependencies -> {
            var declared = new ArrayList<>(dependencies);
            declared.addAll(implementation.getAllDependencies());
            boolean localRuntime = false;
            boolean matchingRuntime = false;
            for (var dependency : declared) {
                if (!group.equals(dependency.getGroup())) continue;
                if (dependency instanceof ProjectDependency local && ":runtime".equals(local.getPath())) {
                    rejectExplicitRuntimeInPostgresOnly(postgresOnly);
                    localRuntime = true;
                }
                if (dependency instanceof ExternalModuleDependency external && artifact.equals(external.getName())) {
                    rejectExplicitRuntimeInPostgresOnly(postgresOnly);
                    var constraint = external.getVersionConstraint();
                    for (String requested : List.of(constraint.getRequiredVersion(),
                            constraint.getStrictVersion(), constraint.getPreferredVersion())) {
                        if (!requested.isEmpty() && !version.equals(requested)) {
                            throw new GradleException("Spring Test Isolation plugin version " + version
                                    + " does not match declared " + artifact + " version " + requested);
                        }
                    }
                    matchingRuntime |= version.equals(external.getVersion());
                }
            }
            if (!localRuntime && !matchingRuntime) dependencies.add(defaultRuntime);
        });
    }
    private static void rejectExplicitRuntimeInPostgresOnly(boolean postgresOnly) {
        if (postgresOnly)
            throw new GradleException("PostgreSQL-only isolation injects its own test runtime; "
                    + "remove the explicit spring-test-isolation-runtime dependency or use the default plugin");
    }
    static void validateSharedSetting(String owner, String project, String name, Object first, Object current) {
        if (!first.equals(current)) {
            throw new GradleException("Conflicting Spring Test Isolation settings: "
                    + owner + " declares " + name + "=" + first + ", but "
                    + project + " declares " + name + "=" + current
                    + ". Projects sharing an isolation service must use the same effective settings.");
        }
    }

    protected boolean postgresOnly() { return false; }

    @Override public void apply(Project project) {
        boolean postgresOnly = postgresOnly();
        Options options = project.getExtensions().create("isolatedTests", Options.class);
        options.getWorkers().convention(2);
        options.getJdbcBackend().convention(InfrastructureDescriptor.DEFAULT_JDBC_BACKEND);
        options.getCacheBackend().convention(postgresOnly
                ? InfrastructureDescriptor.NONE_CACHE_BACKEND : InfrastructureDescriptor.DEFAULT_CACHE_BACKEND);
        // Only Redis-capable projects use the existing shared allocator. The PostgreSQL-only
        // service never allocates Redis slots and cannot replace the default service's parameters.
        String serviceName = postgresOnly
                ? "spring-test-isolation-postgresql-only" : "spring-test-isolation-containers";
        String settingsKey = serviceName + ".settings";
        var sharedSettings = project.getGradle().getExtensions().getExtraProperties();
        Provider<Containers> service;
        CommandLineArgumentProvider connectionArguments;
        synchronized (sharedSettings) {
            service = project.getGradle().getSharedServices()
                    .registerIfAbsent(serviceName, Containers.class, spec -> {
                        var parameters = spec.getParameters();
                        parameters.getJdbcBackend().set(options.getJdbcBackend());
                        parameters.getCacheBackend().set(options.getCacheBackend());
                        parameters.getMaxCacheSlots().set(options.getMaxCacheSlots());
                        // The first registration owns the settings. Keep only JDK and Gradle
                        // API types here because subprojects can load the plugin in different
                        // classloaders (for example, one also applies the Kotlin plugin).
                        sharedSettings.set(settingsKey, Map.of(
                                "owner", project.getPath(),
                                "jdbcBackend", parameters.getJdbcBackend(),
                                "cacheBackend", parameters.getCacheBackend(),
                                "maxCacheSlots", parameters.getMaxCacheSlots()));
                    });
            String argumentKey = serviceName + ".connectionArguments";
            // Share the owner's argument provider as well as its parameters. Its
            // implementation can access the service in the classloader that registered it.
            if (!sharedSettings.has(argumentKey)) {
                sharedSettings.set(argumentKey, new ConnectionArguments(service));
            }
            connectionArguments = (CommandLineArgumentProvider) sharedSettings.get(argumentKey);
        }
        // Compare effective options after all projects have configured their extensions.
        // This does not create the build service or its descriptor.
        project.getGradle().projectsEvaluated(gradle -> {
            Map<?, ?> registered = (Map<?, ?>) sharedSettings.get(settingsKey);
            String owner = (String) registered.get("owner");
            if (owner.equals(project.getPath())) return;
            validateSharedSetting(owner, project.getPath(), "jdbcBackend",
                    ((Provider<?>) registered.get("jdbcBackend")).get(), options.getJdbcBackend().get());
            validateSharedSetting(owner, project.getPath(), "cacheBackend",
                    ((Provider<?>) registered.get("cacheBackend")).get(), options.getCacheBackend().get());
            int defaultSlots = Integer.parseInt(InfrastructureVersions.MAX_WORKER_SLOTS);
            Object registeredSlots = ((Provider<?>) registered.get("maxCacheSlots")).getOrNull();
            validateSharedSetting(owner, project.getPath(), "maxCacheSlots",
                    registeredSlots == null ? defaultSlots : registeredSlots,
                    options.getMaxCacheSlots().getOrElse(defaultSlots));
        });
        project.getTasks().withType(Test.class).configureEach(test -> {
            test.useJUnitPlatform();
            test.systemProperty("springtestisolation.task", test.getPath());
            if (postgresOnly) test.systemProperty("springtestisolation.postgresqlOnly", "true");
            test.usesService(service);
            test.getJvmArgumentProviders().add(connectionArguments);
            applyFramework(test);
            test.setForkEvery(0);
            test.doFirst(new ValidateSettings());
        });
        project.getPlugins().withType(JavaPlugin.class, ignored -> addDefaultTestRuntime(project, postgresOnly));
        project.afterEvaluate(p -> {
            int workers = options.getWorkers().get();
            if (workers < 1 || workers > 255) throw new GradleException("workers must be between 1 and 255");
            try {
                if (postgresOnly) {
                    if (!InfrastructureDescriptor.DEFAULT_JDBC_BACKEND.equals(options.getJdbcBackend().get())
                            || !InfrastructureDescriptor.NONE_CACHE_BACKEND.equals(options.getCacheBackend().get())) {
                        throw new IllegalArgumentException(
                                "PostgreSQL-only isolation requires jdbcBackend=postgresql and cacheBackend=none; "
                                        + "use the default plugin for other backends");
                    }
                } else {
                    InfrastructureProviders.jdbc(options.getJdbcBackend().get());
                    InfrastructureProviders.cache(options.getCacheBackend().get());
                }
                validateSlots(options.getMaxCacheSlots().getOrNull());
            } catch (IllegalArgumentException e) {
                throw new GradleException(e.getMessage(), e);
            }
            p.getTasks().withType(Test.class).configureEach(test -> {
                test.setMaxParallelForks(workers);
                applyFramework(test);
            });
        });
    }
}
