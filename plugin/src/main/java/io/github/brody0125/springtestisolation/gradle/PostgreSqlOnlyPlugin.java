package io.github.brody0125.springtestisolation.gradle;

/** Attach to external PostgreSQL without provisioning dependencies or a Redis allocator. */
public class PostgreSqlOnlyPlugin extends IsolatedTestsPlugin {
    @Override protected boolean postgresOnly() { return true; }
}
