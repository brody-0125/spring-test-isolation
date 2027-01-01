# Spring Test Isolation

Gradle and Maven plugins with a runtime for parallel Spring tests across worker JVMs with **per-worker** storage isolation.

Starting with 2.0.0, the Gradle plugin does not start containers. With an ordinary
`jdbc:postgresql:` URL, workers share a PostgreSQL server you run. With
[Testcontainers JDBC](#testcontainers-jdbc-jdbctc), the JDBC driver starts a PostgreSQL
container in each test JVM. Redis attaches only when `spring.data.redis.host` or
`spring.data.redis.url` is set.

| | |
|---|---|
| **License** | [MIT](LICENSE.md) — Copyright © 2026 Seokhyeon Kim |
| **JDK** | 17 |
| **Contributing** | [CONTRIBUTING.md](CONTRIBUTING.md) |

## Released and development versions

This README describes the current `main` branch, including changes that have not been released.
For an installation from Maven Central, follow the [2.0.0 README](https://github.com/brody-0125/spring-test-isolation/blob/v2.0.0/README.md#quick-start-for-200).
See the [Unreleased changelog](CHANGELOG.md#unreleased) for changes after that version.

## What it does

- Runs test **classes** in parallel across Gradle workers; keeps classes and methods **sequential** inside each worker.
- Gives each worker its own PostgreSQL database. With an external PostgreSQL server, workers
  share that server, not the database. If Redis is attached, each worker gets a Redis DB index,
  ACL user, and Pub/Sub namespace. The Gradle Build Service owns the descriptor for allocation,
  poison, and cleanup, not the container lifecycle.
- Reuses Spring contexts via TestContext when the same configuration stays open across classes; [spring-test-smart-context](https://github.com/seregamorph/spring-test-smart-context) orders classes and closes contexts after the last class in a configuration group. Suites that apply `@DirtiesContext` on every class (for example `AFTER_CLASS` on a shared base) should not expect context-reuse savings; per-worker storage isolation and class-boundary reset still apply.
- Truncates ordinary worker tables and clears the attached Redis DB between classes, runs application `ClassBoundary` hooks, and **poisons** the worker on cleanup or policy failures.

Unsupported: `@Nested` with its own context, `@ContextHierarchy`, Redis Cluster/Sentinel (wontfix for test isolation — [decision note](docs/redis-cluster-sentinel-decision.md)). `@Nested` that inherits the enclosing class context is supported; nested classes share worker storage until the enclosing class ends. Supported runners: JUnit Jupiter (default), TestNG (`useTestNG()`), Kotest on JUnit Platform (`kotest-runner-junit5`). TestNG parallel data providers (`@DataProvider(parallel = true)`) are rejected before the provider runs. The standalone Kotest Gradle plugin is unsupported.

Worker isolation does not support static member classes as test classes, even if the runner selects them directly. Move an independent test to a top-level class. You can still use a static member class for Spring configuration.

For nested tests, isolation compares effective Spring TestContext cache keys, including test property sources, active profiles and context customizers. A different key is rejected rather than treated as an inherited context.

## Repository layout

| Module | Role |
|--------|------|
| `plugin` | `io.github.brody-0125.spring-test-isolation` Gradle plugin (descriptor Build Service; does not start containers) |
| `runtime` | Spring customizer, `WorkerStore`, listeners, guards |
| `maven-plugin` | `spring-test-isolation-maven-plugin` (Surefire fork wiring; no containers) |
| `verification` / `verification-peer` | Docker integration fixtures (not published) |
| `verification-maven` | Standalone Maven consumer smoke (`forkCount` ≥ 2) |

## Migrate from 1.1.x

Version 2.0.0 changes infrastructure ownership. The Gradle plugin no longer starts shared PostgreSQL or Redis containers. Before updating:

1. Provide a dedicated test PostgreSQL server and configure the admin JDBC URL, username, and password. Alternatively, use the default Gradle plugin with the supported PostgreSQL Testcontainers JDBC mode described below.
2. If your application uses Redis, start Redis separately and set `spring.data.redis.host` or `spring.data.redis.url`. Legacy `redis.connection.*` properties alone do not enable attachment.
3. Remove the old image and Redis capacity overrides (`postgresImage`, `mysqlImage`, `oracleImage`, `redisImage`, `redisLogicalDatabases`); these settings no longer provision infrastructure.
4. Use matching 2.0.0 plugin and runtime coordinates. The default Gradle plugin injects the test runtime; keep an explicit test dependency if the suite imports isolation APIs. For an external PostgreSQL-only suite, the dedicated marker provides a smaller dependency graph.
5. Run the suite with at least two workers and confirm cleanup before increasing parallelism. Keep the 1.1.x line if you still require plugin-managed containers; see its [quick start](https://github.com/brody-0125/spring-test-isolation/blob/v1.1.0/README.md#quick-start-consumer-project).

## Quick start for 2.0.0

The coordinates below are published on Maven Central. The version-specific guide linked above describes the released behavior; the source verification examples use the current checkout.

For Gradle, use JDK 17 or later with JUnit Platform (default, including Kotest) or TestNG
(`test { useTestNG() }`). Choose how to provide PostgreSQL:

- **Shared server:** Set `spring.datasource.url` to a reachable `jdbc:postgresql:` admin URL and
  provide `spring.datasource.username` and `spring.datasource.password`. Use Docker only if your
  own server setup requires it.
- **Per test JVM:** Use the default Gradle plugin and a PostgreSQL
  [Testcontainers JDBC URL](#testcontainers-jdbc-jdbctc). This mode requires Docker and
  `TC_DAEMON=true`. It does not work with the PostgreSQL-only plugin marker.

Redis is optional. The plugin does not provision a Redis server. The published 2.0.0 runtime still reserves a cache slot for a JDBC-only worker; see [unreleased source behavior](#unreleased-source-behavior) for the later change. The Maven plugin validates the configured concurrent fork count against the configured slot budget.

### Maven (Surefire)

Use the `io.github.brody-0125:spring-test-isolation-maven-plugin:2.0.0` coordinate from Maven Central. The plugin attaches to consumer-managed infrastructure; it does not start containers. The [Maven verification project](verification-maven/pom.xml) shows the plugin declaration and Surefire configuration. To verify a source checkout with local publication and a Docker-backed smoke run, use:

```bash
VERSION=2.0.0 bash scripts/verify-maven.sh
```

The runner publishes the descriptor, runtime, and Maven plugin at the same version, then runs both Surefire fixture classes. Set `MAVEN_REPO_LOCAL` to an empty directory to use a separate local repository. The fixture uses `reuseForks=false` to check per-fork storage isolation, not Spring context reuse across classes.

For the Maven plugin, set `<extensions>true</extensions>` on the plugin declaration and bind its `configure` goal. It adds the matching runtime as a test dependency when not already declared. Keep exactly one active Surefire `test` execution per opted-in module. To use a named execution, disable `default-test` with `<phase>none</phase>` and bind the replacement to `test`. Set its numeric `forkCount` in that execution. Multiple active Surefire test executions in the same opted-in module are not supported.

For a PostgreSQL-only consumer, add `<configuration><postgresOnly>true</postgresOnly></configuration>` to that same Maven plugin declaration. The plugin automatically omits Redis, Testcontainers and other database drivers from its injected test runtime dependency. Keep your PostgreSQL driver and use an ordinary `jdbc:postgresql:` URL. Leave this option off for Redis, `jdbc:tc:` or other database backends. Explicit runtime declarations are supported with the default dependency setup.

### Gradle

For a PostgreSQL-only suite, use the plugin ID
`io.github.brody-0125.spring-test-isolation-postgresql` **instead of** the default ID.
One plugin declaration adds isolation to the Java test runtime without bringing in Redis,
Testcontainers, or unrelated JDBC drivers. Keep the project's PostgreSQL driver and use a plain
`jdbc:postgresql:` URL. Do not declare the isolation runtime separately with this marker.
Use the default plugin for Redis, `jdbc:tc:`, other JDBC backends, or suites that import runtime APIs.
A different dependency path in the same build can still bring in optional libraries.

The automatic runtime dependency is scoped to the default Java `testRuntimeOnly`
configuration. A custom `Test` task using `sourceSets.test.runtimeClasspath`
shares it. An independent JVM test suite such as `integrationTest` has its
own dependency configurations: receiving the worker settings does not by itself
activate Spring isolation.

To opt an independent suite into the same runtime dependency policy, after
declaring the suite, share the default runtime-only configuration explicitly:

```groovy
configurations.integrationTestRuntimeOnly.extendsFrom(configurations.testRuntimeOnly)
```

This also shares other dependencies declared on `testRuntimeOnly`. Keep the
suite's own test implementation dependencies and PostgreSQL driver as needed.
Do not add an unrestricted runtime dependency to a PostgreSQL-only suite;
the exclusions are applied on the default plugin-injected dependency edge.
Check the resolved suite runtime classpath and actual worker database before
relying on isolation. The plugin does not automatically add its dependency to
every separate test suite.

To verify a source checkout, publish the descriptor, runtime, and Gradle plugin to Maven Local using the repository version:

```powershell
./gradlew :descriptor:publishToMavenLocal :runtime:publishToMavenLocal
./gradlew -p plugin publishToMavenLocal
```

Coordinates for 2.0.0 (available from Maven Central):

| | Value |
|---|---|
| Plugin ID | `io.github.brody-0125.spring-test-isolation` |
| Runtime | `io.github.brody-0125:spring-test-isolation-runtime:2.0.0` |
| Java package | `io.github.brody0125.springtestisolation` |
| Gradle extension | `isolatedTests` |

For a local build, add `mavenLocal()` before `mavenCentral()` in both repository blocks below.

`settings.gradle`:

```groovy
pluginManagement {
    repositories { mavenCentral() }
}
```

`build.gradle`:

```groovy
plugins {
    id 'java'
    id 'io.github.brody-0125.spring-test-isolation' version '2.0.0'
}
repositories { mavenCentral() }
dependencies {
    // Required only when the suite imports isolation runtime APIs.
    testImplementation 'io.github.brody-0125:spring-test-isolation-runtime:2.0.0'
    testImplementation platform('org.springframework.boot:spring-boot-dependencies:3.5.1')
    testImplementation 'org.springframework.boot:spring-boot-starter-test'
    testImplementation 'org.springframework.boot:spring-boot-starter-jdbc'
    testImplementation 'org.springframework.boot:spring-boot-starter-data-redis'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}
isolatedTests {
    workers = 2
    jdbcBackend = 'postgresql' // default
    cacheBackend = 'redis'     // default; Redis attaches only when the app enables it
    // maxCacheSlots = 255
    // postgresImage / mysqlImage / oracleImage / redisImage / redisLogicalDatabases are ignored
}
```

In a multi-project Gradle build, projects using the same isolation plugin marker share a build service. Use matching effective `jdbcBackend`, `cacheBackend`, and `maxCacheSlots` settings in 2.0.0; the published plugin does not reject all conflicting settings before tests start. The PostgreSQL-only marker uses its own service. The [unreleased source behavior](#unreleased-source-behavior) adds an explicit configuration check.

Point tests at a dedicated test server (application properties, `@SpringBootTest`, or JVM args). The runtime resets worker tables and the attached Redis DB between classes; do not use production data. Empty `spring.datasource.url` fails before test bodies run. `redis.connection.*` alone does not attach Redis.

```properties
spring.datasource.url=jdbc:postgresql://localhost:5432/postgres
spring.datasource.username=postgres
spring.datasource.password=secret
# Only if the application uses Spring Data Redis:
# spring.data.redis.host=localhost
# spring.data.redis.port=6379
```

This repository’s `verification/build.gradle` is a full example: it starts PostgreSQL and Redis with Testcontainers and injects those properties.

### Spring Boot JDBC test slices

With Spring Boot 3.5.1, `@JdbcTest` uses
[`Replace.NON_TEST`](https://docs.spring.io/spring-boot/3.5/api/java/org/springframework/boot/test/autoconfigure/jdbc/AutoConfigureTestDatabase.Replace.html#NON_TEST) by default.
For a plain external PostgreSQL URL and an embedded database such as H2 on the
test classpath, Boot can replace the worker DataSource with an embedded one.
Spring Test Isolation rejects that connection before the test body rather than
silently letting the test use a different database.

Keep Boot's DataSource replacement disabled for a slice intended to use an
isolated PostgreSQL worker:

```java
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class RepositoryTest {
    // Repository tests use the configured worker DataSource.
}
```

This applies to the ordinary PostgreSQL URL case verified with the
PostgreSQL-only Gradle plugin. It does not establish support for every Boot test
slice, `@ServiceConnection`, or Testcontainers JDBC URL. Do not disable the
isolation connection guard to work around an embedded DataSource replacement.

### Testcontainers JDBC (`jdbc:tc:`)

With the default Gradle plugin, a `jdbc:tc:postgresql:` URL requires Docker and must include
`TC_DAEMON=true`. In each test JVM the runtime
opens the Testcontainers admin URL, creates a database on that container, and connects the worker
directly to the mapped PostgreSQL endpoint. `TC_INITSCRIPT` runs on the admin database only.
If both `TC_INITSCRIPT` and `TC_INITFUNCTION` are set, Testcontainers runs the script before the
function on the admin database; isolation then invokes the function on each new worker database,
without replaying the script. To initialize worker schemas, use `TC_INITFUNCTION` that does not depend
on admin-only script objects, or run consumer-owned migrations against the worker URL. Worker reset
truncates ordinary user tables after allocation, so initialization seed rows are not guaranteed to survive.
The JDBC driver does not share its container across JVMs. To share one server across forks, start
PostgreSQL outside the test JVMs and pass a plain `jdbc:postgresql:` admin URL.
Set non-default container credentials with the PostgreSQL provider's `user` and `password` URL parameters.

Verification: `./gradlew :verification:jdbcTcTest`. The PostgreSQL integration test does not cover
Testcontainers JDBC for other database backends.


## Application responsibilities

Implement a `ClassBoundary` bean when you have background work or local state:

| Phase | Purpose |
|-------|---------|
| `quiesce` | Stop accepting work; wait for in-flight work (bounded) |
| `reset` | After runtime storage reset, restore caches/seed data |
| `resume` | Allow work when the next class starts |

Default hook timeout: 10s (`springtestisolation.boundaryTimeoutMillis`). Timeouts poison the worker.

Use `WorkerStore.channel(name)` and `WorkerStore.channelPattern(pattern)` for Pub/Sub. The runtime verifies **JDBC** beans and Spring Data Redis standalone **Lettuce** and **Jedis** connection factories when Redis is explicitly attached. Check other clients yourself.

Keep `@DirtiesContext` when hooks cannot undo context mutations. When a method-level context refresh replaces the active context, the runtime tracks and resumes the replacement before the next test method; the replacement also participates in the class-boundary quiesce and reset if still active. A final dirty method does not load a context solely for cleanup.

### Flyway migrations on PostgreSQL workers

The isolation customizer sets `spring.flyway.enabled=false` even when a test
requests `true`. It points `spring.flyway.url` at the worker database, but
[Spring Boot 3.5.1](https://github.com/spring-projects/spring-boot/blob/v3.5.1/spring-boot-project/spring-boot-autoconfigure/src/main/java/org/springframework/boot/autoconfigure/flyway/FlywayAutoConfiguration.java#L99-L105)
does not run Flyway automatically with that setting. A worker can therefore
have the correct JDBC URL and still lack the tables your application needs.

For an empty worker schema, add Flyway and its PostgreSQL module to the test
classpath. Use your existing `db/migration` scripts or put test-only migrations
in `src/test/resources/db/migration`. Add this configuration to your tests:

```java
@TestConfiguration(proxyBeanMethods = false)
class WorkerMigrations {
    @Bean
    Flyway workerFlyway(DataSource dataSource) {
        Flyway flyway = Flyway.configure().dataSource(dataSource).load();
        flyway.migrate();
        return flyway;
    }
}
```

Use the worker `DataSource`, never the admin connection. Add
`@Import(WorkerMigrations.class)` to the test and `@DependsOn("workerFlyway")`
to beans that read those tables during startup. If your test database
already contains tables, review its migration history before choosing a
baseline. The [PostgreSQL fixture](verification/src/test/java/example/JdbcTcIsolationFlywayTest.java)
uses baseline version 0 because its init function creates a marker table
before V1.

Use Flyway's default history table, `flyway_schema_history`, in PostgreSQL
worker tests. A reset preserves its migration records but removes ordinary
rows. Flyway therefore won't rerun an applied migration to reload seed data.
Restore those rows in a `ClassBoundary.reset()` hook or in your test setup.

If you [change the history table name](https://documentation.red-gate.com/flyway/reference/configuration/flyway-namespace/flyway-table-setting)
to `orders_history`, the worker truncates it like any other application table.
Flyway then lists V1 as pending even though the table it created still exists.
Running that migration again can fail with “relation already exists”.

The [history fixture](verification/src/test/java/example/JdbcTcIsolationFlywayHistoryTest.java)
compares both names in separate schemas after the same reset. To run it with Docker:
`./gradlew :verification:jdbcTcTest --tests example.JdbcTcIsolationFlywayHistoryTest`.

### PostgreSQL sequences

An empty table does not guarantee that the next insert will get the same ID.
The worker uses [`TRUNCATE ... RESTART IDENTITY`](https://www.postgresql.org/docs/16/sql-truncate.html).
PostgreSQL restarts sequences owned by columns of the truncated tables.
A column default that calls `nextval` does not by itself establish
[ownership](https://www.postgresql.org/docs/16/sql-createsequence.html).

The [sequence fixture](verification/src/test/java/example/JdbcTcIsolationSequenceTest.java)
starts two sequences at 41. The first insert returns 41 for both columns.
After reset the table is empty, but the next insert returns 42 from the
standalone sequence and 41 from the column-owned sequence.

Use the ID returned by the insert instead of assuming a fixed starting ID.
Do not change ownership just to reset a sequence shared by several tables.
To run the fixture with Docker:
`./gradlew :verification:jdbcTcTest --tests example.JdbcTcIsolationSequenceTest`.

### PostgreSQL audit triggers

A successful reset can leave a **new** row in an audit table. PostgreSQL
runs [`AFTER TRUNCATE` triggers](https://www.postgresql.org/docs/16/sql-truncate.html#SQL-TRUNCATE-NOTES)
after it truncates all the tables in the statement. A trigger on `orders`
can therefore write to `audit_log` even when the reset truncates both tables.

The [trigger fixture](verification/src/test/java/example/JdbcTcIsolationTruncateTriggerTest.java)
seeds the audit log with `before`. After the reset, a fresh connection sees
only `reset`, the marker written by the trigger. Without the trigger, the
same reset leaves the log empty.

If your test expects one reset marker, assert that exact result rather
than counting rows. For example, with the fixture's worker `JdbcTemplate`:

```java
assertEquals(List.of("reset"), jdbc.queryForList("SELECT msg FROM trigger_fixture.audit_log", String.class));
```

This check catches unexpected events without deleting them. To run the
fixture with Docker:
`./gradlew :verification:jdbcTcTest --tests example.JdbcTcIsolationTruncateTriggerTest`.

### PostgreSQL materialized views

A successful reset does not refresh [materialized views](https://www.postgresql.org/docs/16/rules-materializedviews.html).
An ordinary view reads the cleared table. A materialized view can still
return the previous class’s rows, even over a new connection to the same
worker database.

If a test reads a materialized view, refresh it on the worker connection
after resetting and reseeding its source tables, before the next read.
For example, run `REFRESH MATERIALIZED VIEW saved_report` in the next
test’s setup. If you use a `ClassBoundary.reset()` hook, restore the seed
data before refreshing the view in that hook. The application chooses
which views to refresh and in what order.

The [PostgreSQL fixture](verification/src/test/java/example/JdbcTcIsolationMaterializedViewTest.java)
compares the table and both views before and after reset, then refreshes
the materialized view. Run it with
`./gradlew :verification:jdbcTcTest --tests example.JdbcTcIsolationMaterializedViewTest`.

### PostgreSQL temporary tables

PostgreSQL ties a temporary table to the physical connection that created it.
Returning a connection to a pool can leave the table in place. Before the
class ends, drop the table on its owning connection or use
[`ON COMMIT DROP`](https://www.postgresql.org/docs/16/sql-createtable.html)
inside an explicit transaction and commit it. With autocommit, the table
would disappear as soon as the `CREATE TABLE` statement finishes.

The runtime resets storage on a separate connection. The unreleased
runtime reports the name of any blocking temporary table and stops before
truncating ordinary tables. This check also applies to a temporary table
named after a migration history table. The class boundary poisons the
worker so the next test cannot reuse that session's state.

### Oracle storage reset limitation

The Oracle backend truncates ordinary worker tables individually. Oracle 21c
[restricts truncating a parent table referenced by an enabled foreign key](https://docs.oracle.com/en/database/oracle/oracle-database/21/sqlrf/TRUNCATE-TABLE.html).
The backend does not derive a dependency order, so it cannot guarantee a
successful reset for schemas with enabled foreign-key references, especially
populated cycles. A successful reset with an empty child table does not
establish support for other schema states. A failure at a class boundary
poisons the worker rather than continuing with partially reset data. Oracle DDL
commits independently; a failed reset does not roll back earlier truncations.
The runtime does not disable or recreate foreign-key constraints.

Run `bash scripts/verify-oracle-foreign-keys.sh` against the repository's Oracle
21c XE fixture. The check records the outcomes for populated and emptied
child tables, verifies the failure of a populated cycle without disabling
constraints, checks worker user teardown, and tests rejection of the next
class after a failed boundary. This targeted check requires Docker and Bash.

## Unreleased source behavior

The following fixes are present on `main` but not in the published 2.0.0 artifacts:

- JDBC-only workers with no attached cache backend no longer reserve Redis cache slots. `WorkerStore.redisDatabase` is `-1` for such a worker. Redis-backed workers still reserve distinct slots for the full build and never reuse them.
- Gradle subprojects sharing an isolation service must agree on the effective `jdbcBackend`, `cacheBackend`, and `maxCacheSlots`. Conflicting settings fail during build configuration and identify the projects before test workers start. Different `workers` counts are allowed; the PostgreSQL-only marker uses its own service.

See [Unreleased](CHANGELOG.md#unreleased). For published 2.0.0 behavior, use the [tagged documentation](https://github.com/brody-0125/spring-test-isolation/blob/v2.0.0/README.md).

## Develop in this repository

```powershell
./gradlew :runtime:test :verification:test
```

**Evidence scripts (Docker required):** same checks in `scripts/` as PowerShell (`.ps1`) or Bash (`.sh`). On Linux or macOS, run `chmod +x scripts/*.sh` once if needed.

```bash
./scripts/verify.sh -Workers 2
./scripts/verify-failures.sh
./scripts/verify-multimodule.sh
./scripts/verify-workflow.sh -Workers 2 -Runs 3
./scripts/verify-spring-session.sh -Workers 2
./scripts/verify-config-cache.sh -Workers 2
./scripts/verify-oracle.sh -Workers 2
```

```powershell
./scripts/verify.ps1 -Workers 2
./scripts/verify-failures.ps1
./scripts/verify-multimodule.ps1
./scripts/verify-workflow.ps1 -Workers 2 -Runs 3
./scripts/verify-spring-session.ps1 -Workers 2
./scripts/verify-config-cache.ps1 -Workers 2
./scripts/verify-oracle.ps1 -Workers 2
```

`verify-failures` expects deliberate Gradle failures; the default `test` task excludes `negative` and `guard` tags.

## Documentation

| Document | Contents |
|----------|----------|
| [CHANGELOG.md](CHANGELOG.md) | Release history |
| [PUBLISHING.md](PUBLISHING.md) | Maven Central publication |
| [RELEASING.md](RELEASING.md) | Tagging and GitHub Release steps |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Branches, commits, PRs |

## Compatibility summary

1. Parallel workers; sequential execution within each worker.  
2. Fixed worker database and Redis DB for the JVM lifetime.  
3. Stable configuration (no per-class random cache keys) can reuse one context across classes until Smart Context closes it after the group's last class; per-class `@DirtiesContext` removes that reuse benefit — storage reset still runs.  
4. Smart Context ordering and listeners required.  
5. Worker storage survives context closure; consumer infrastructure survives workers.  
6. Cleanup failure or policy conflict poisons the worker.  
7. Claims require executed tests — not documentation alone.

## License

Released under the [MIT License](LICENSE.md).
