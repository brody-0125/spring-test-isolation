# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Changed

- Document and test why a PostgreSQL worker reset preserves Flyway's default history table but can leave migrations pending with a custom table name.

- Document and test how a PostgreSQL `AFTER TRUNCATE` trigger can write a new audit row during worker cleanup.

- Document and test why PostgreSQL restarts column-owned sequences during a worker reset but leaves standalone sequences running.

- Clarify that PostgreSQL worker resets do not refresh materialized views. Add a fixture that verifies when the previous class’s rows disappear.

- Explain why setting `spring.flyway.enabled=true` does not run migrations on isolated PostgreSQL workers and how to migrate the worker database explicitly.

- Document and verify the explicit DataSource replacement opt-out for Spring Boot 3.5.1 JDBC slices using an ordinary PostgreSQL worker URL.

- Document the Oracle storage reset limitation for enabled foreign keys and add targeted Oracle 21c XE verification.

- Document the Gradle suite runtime dependency boundary and verify explicit runtime-only inheritance for independent test suites.

- Document and verify the admin-only scope of PostgreSQL Testcontainers JDBC `TC_INITSCRIPT` and the existing per-worker `TC_INITFUNCTION` behavior.

### Fixed

- Report the PostgreSQL temporary table that blocks worker reset and explain how to drop it before cleanup. Temporary tables no longer bypass this check when their names match migration tables.

- Explain why worker isolation rejects static member test classes instead of suggesting that they inherit a JUnit `@Nested` context.

- Reset PostgreSQL tables in user schemas such as `pg1toast_events`. The previous filter treated the underscore in `pg_toast` as a wildcard and left rows and identity counters behind between test classes.

- Preserve the pgJDBC prefix and connection options when deriving a worker URL from a short PostgreSQL URL with no database name (for example, `jdbc:postgresql:?connectTimeout=5`).

- Reject incompatible JDBC backend, cache backend, and cache slot settings across Gradle subprojects that share an isolation service, before starting test workers. Share the descriptor argument provider across plugin classloaders.

- Avoid reserving Redis cache slots for workers with no attached cache backend, so sequential JDBC-only JVMs do not exhaust the cache slot budget.

- Track and resume active replacement Spring contexts before test methods after method-level `@DirtiesContext`, so their hooks participate in class-boundary cleanup without resuming unrelated cached contexts again.

- Reject nested tests with a distinct effective Spring context before its refresh, including property, profile and context customizer changes. Preserve inherited nested contexts.

- Remove a confirmed MySQL worker database if initialization or administrator connection cleanup fails after creation. Preserve the original failure and retain any allocated cache slot.

- Preserve Flyway's default quoted lowercase schema history table during Oracle worker reset.

- Preserve the MySQL host, port and query options when deriving worker database URLs from ordinary administrator URLs without a database path.

- Reject TestNG parallel data providers before invoking the provider, preventing in-worker method concurrency and reporting an explicit test failure.
- Preserve the default PostgreSQL host and port when deriving worker database URLs from `jdbc:postgresql://`, including query options.

## [2.0.0] - 2026-12-23

### Added

- Accept standalone Jedis factories for explicitly configured Redis isolation and expose the worker settings through the legacy Redis connection property aliases.
- The PostgreSQL-only Gradle plugin marker omits provisioning libraries from the build classpath and injects a lean test runtime without Redis, Testcontainers, or JDBC drivers. The consumer supplies its PostgreSQL driver.

- Maven PostgreSQL-only consumers can opt into a smaller test runtime graph in the isolation plugin declaration without adding a separate runtime dependency.

- The Gradle plugin adds its matching isolation runtime to the default Java test runtime classpath. An explicit test dependency is still needed to import isolation APIs.

- PostgreSQL Testcontainers JDBC workers now use the ordinary JDBC endpoint of their admin container, with a separate catalog and per-worker `TC_INITFUNCTION`. `TC_DAEMON=true` keeps the container alive inside each JVM; it does not share the container across forks.

- An opted-in Maven module can use the default Surefire test execution or a single active named test execution. The plugin preserves execution-specific fork settings and adds its matching runtime only to the test classpath when not already declared.

- Maven plugin `spring-test-isolation-maven-plugin` with `configure` goal: writes a build-owned worker descriptor, maps each Surefire `forkCount` JVM to a worker slot, and forces sequential JUnit execution inside a fork. Does not start PostgreSQL or Redis. See `verification-maven/` and `scripts/verify-maven.*`.

### Changed

- The Maven build extension no longer resolves the worker runtime or its database and cache dependencies in the build realm. The configured Surefire test classpath is unchanged.

- **BREAKING:** The Gradle plugin no longer starts PostgreSQL or Redis. It attaches to consumer `spring.datasource.url` / `username` / `password` (required) and to Redis only when `spring.data.redis.host` or `spring.data.redis.url` is set. `redis.connection.*` does not attach Redis. Image override DSL (`postgresImage`, `mysqlImage`, `oracleImage`, `redisImage`, `redisLogicalDatabases`) is ignored. Use the 1.1.x line if you need plugin-managed containers. See the [migration guide](README.md#migrate-from-11x).

### Fixed

- Correct the Gradle plugin marker coordinates in the publishing guide and document the development-only PostgreSQL marker.

- Apply the assigned worker database and credentials when Redis attaches through `spring.data.redis.url`.

- Preserve the JDBC prefix and query options when assigning a worker database from a short PostgreSQL URL.
- Clean up an Oracle worker user if provisioning fails after user creation succeeds. Preserve the original failure if cleanup also fails.
- Clarify development PostgreSQL setup and include the descriptor in local publication commands.
- Make the local Maven verification scripts publish the descriptor and run both Surefire isolation fixtures.

## [1.1.0] - 2026-09-19

Minor release after **1.0.0**. Default `postgresql` + `redis` behavior is unchanged unless you opt into new backends or DSL overrides.

### Added

- Pluggable JDBC and cache backend SPI with `jdbcBackend` / `cacheBackend` on the `isolatedTests` extension; MySQL and Oracle JDBC backends alongside PostgreSQL; Redis cache backend.
- Consumer DSL overrides for infrastructure images and Redis capacity (`postgresImage`, `mysqlImage`, `oracleImage`, `redisImage`, `redisLogicalDatabases`, `maxCacheSlots`).
- Oracle JDBC worker backend with schema/user isolation and `scripts/verify-oracle`.
- `@Nested` tests that inherit the enclosing class Spring context. Storage reset still runs at the enclosing class. `@Nested` classes that declare their own context and `@ContextHierarchy` stay rejected.
- Native TestNG (`useTestNG()`) worker isolation: Smart Context suite ordering, sequential classes inside each worker, and a storage smoke fixture.
- Kotest on JUnit Platform (`kotest-runner-junit5`): specs covering worker storage, Smart Context eager close, and sequential execution inside each worker.
- Spring Session Redis keyevent ACL verification fixtures and `verify-spring-session` scripts.
- Bash verification scripts under `scripts/`; CI runs Docker verification on Linux. Job `config-cache` runs `scripts/verify-config-cache.sh -Workers 2`.

### Changed

- Plugin fails fast when `jdbcBackend` or `cacheBackend` is unknown.
- Gradle configuration fails when a TestNG task enables `parallel`, `threadCount` > 1, or suite XML.
- JUnit Platform tasks set `kotest.framework.parallelism=1`.

### Documentation

- Backend registration, descriptor properties, and override boundaries.
- Recorded configuration-cache PASS for `:runtime:test` and `:verification:test` with workers 1 and 2. The `plugin` included build is not claimed.
- Test framework compatibility matrix for JUnit, TestNG, and Kotest (closes spike in issue #11).
- Wontfix decision for Redis Cluster and Sentinel in test isolation ([docs/redis-cluster-sentinel-decision.md](docs/redis-cluster-sentinel-decision.md)).

## [1.0.0] - 2026-09-17

First stable release of Spring Test Isolation.

### Added

- Gradle plugin `io.github.brody-0125.spring-test-isolation` with shared Testcontainers Build Service (PostgreSQL and Redis).
- Runtime library for per-worker PostgreSQL databases, Redis logical databases, ACL accounts, and Pub/Sub namespace helpers.
- Spring `ContextCustomizerFactory`, connection verification for JDBC and Lettuce, and `ClassBoundary` hooks with timeout and worker poison semantics.
- Integration with [spring-test-smart-context 1.0](https://github.com/seregamorph/spring-test-smart-context) for class ordering and eager context closure.
- Verification module, PowerShell verification scripts (`verify.ps1`, `verify-failures.ps1`, `verify-workflow.ps1`, `verify-multimodule.ps1`, `verify-config-cache.ps1`), and multimodule `verification-peer` fixtures.
- Negative guards for concurrent JUnit execution, missing listeners, wrong connections, initialization failures, cleanup failures, `@Nested`, `@ContextHierarchy`, and `@Lazy` bypass DataSources.
- Flyway smoke fixture on worker databases; worker recovery and partial-allocation rollback probes.
- [CONTRIBUTING.md](CONTRIBUTING.md) contribution guide.

### Changed

- `WorkerStore.close()` and `Containers.close()` keep the first cleanup failure primary and attach later failures with `addSuppressed`.
- `BeforeBoundaryListener` rejects unsupported `@Nested` and `@ContextHierarchy` tests and re-verifies connections before each test method.
- Windows verification scripts tolerate Gradle JVM warnings on stderr; multimodule test counts updated for expanded fixtures.

### Documentation

- README restructured for 1.0.0 consumption, publication coordinates, and evidence boundaries.
- [RELEASING.md](RELEASING.md) documents the release and publication workflow.
- [PUBLISHING.md](PUBLISHING.md) and Maven Central Gradle configuration (Vanniktech Maven Publish; plugin marker + runtime).

[Unreleased]: https://github.com/brody-0125/spring-test-isolation/compare/v2.0.0...HEAD
[2.0.0]: https://github.com/brody-0125/spring-test-isolation/compare/v1.1.0...v2.0.0
[1.1.0]: https://github.com/brody-0125/spring-test-isolation/releases/tag/v1.1.0
[1.0.0]: https://github.com/brody-0125/spring-test-isolation/releases/tag/v1.0.0
