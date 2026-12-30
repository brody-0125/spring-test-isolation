#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp="$(mktemp -d)"
container=
mysql_container=
cleanup() {
  local result=$? home
  # Gradle daemons can still write into the fixture caches after the client exits.
  for home in "$tmp/full-gradle-home" "$tmp/postgres-only-gradle-home" "$tmp/consumer-gradle-home" "$tmp/multi-gradle-home"; do
    if [[ -d "$home/daemon" ]]; then
      "$root/gradlew" -g "$home" --stop >/dev/null || result=1
    fi
  done
  if [[ -n "$mysql_container" ]]; then docker rm -f "$mysql_container" >/dev/null || result=1; fi
  if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null || result=1; fi
  rm -rf "$tmp" || result=1
  exit "$result"
}
trap cleanup EXIT

mkdir -p "$tmp/producer"
git -C "$root" archive HEAD | tar -x -C "$tmp/producer"
sed -i 's/^version=.*/version=0.0.0-fixture/' "$tmp/producer/gradle.properties"
export STI_FIXTURE_REPO="$tmp/staging"
(
  cd "$tmp/producer"
  ./gradlew --no-daemon "-Dmaven.repo.local=$STI_FIXTURE_REPO" \
    :descriptor:publishToMavenLocal :runtime:publishToMavenLocal
  ./gradlew --no-daemon "-Dmaven.repo.local=$STI_FIXTURE_REPO" -p plugin publishToMavenLocal
)

python3 - <<'PY'
import os
from pathlib import Path
from xml.etree import ElementTree as ET

stage = Path(os.environ["STI_FIXTURE_REPO"])
group = "io.github.brody-0125"
plugin_id = group + ".spring-test-isolation"
version = "0.0.0-fixture"
ns = {"m": "http://maven.apache.org/POM/4.0.0"}

def pom(g, artifact):
    path = stage / g.replace(".", "/") / artifact / version / f"{artifact}-{version}.pom"
    root = ET.parse(path).getroot()
    assert root.findtext("m:version", namespaces=ns) == version, path
    return root

def matching_dep(root, group_id, artifact):
    for dep in root.findall("m:dependencies/m:dependency", ns):
        if (dep.findtext("m:groupId", namespaces=ns) == group_id and
            dep.findtext("m:artifactId", namespaces=ns) == artifact and
            dep.findtext("m:version", namespaces=ns) == version):
            return
    raise AssertionError(f"Missing matching dependency on {group_id}:{artifact}:{version}")

marker = pom(plugin_id, plugin_id + ".gradle.plugin")
thin_plugin_id = plugin_id + "-postgresql"
thin_marker = pom(thin_plugin_id, thin_plugin_id + ".gradle.plugin")
pom(group, "spring-test-isolation-gradle-plugin")
runtime = pom(group, "spring-test-isolation-runtime")
pom(group, "spring-test-isolation-descriptor")
matching_dep(marker, group, "spring-test-isolation-gradle-plugin")
matching_dep(thin_marker, group, "spring-test-isolation-gradle-plugin")
assert not marker.findall("m:dependencies/m:dependency/m:exclusions", ns)
thin_exclusions = thin_marker.findall("m:dependencies/m:dependency/m:exclusions/m:exclusion", ns)
assert {(e.findtext("m:groupId", namespaces=ns), e.findtext("m:artifactId", namespaces=ns))
        for e in thin_exclusions} == {
    ("org.testcontainers", "*"), ("com.mysql", "*"), ("com.oracle.database.jdbc", "*")
}
matching_dep(runtime, group, "spring-test-isolation-descriptor")
PY

container="$(docker run -d --rm -e POSTGRES_PASSWORD=fixture -p 127.0.0.1::5432 postgres:16.9-alpine)"
for _ in {1..45}; do
  if docker exec "$container" pg_isready -h 127.0.0.1 -U postgres >/dev/null 2>&1; then break; fi
  sleep 1
done
docker exec "$container" pg_isready -h 127.0.0.1 -U postgres
port="$(docker port "$container" 5432/tcp | cut -d: -f2)"
export STI_FIXTURE_JDBC="jdbc:postgresql://127.0.0.1:$port/postgres"
cp -R "$root/verification-gradle-consumer" "$tmp/consumer"
verify_consumer() {
  local consumer="$1" log_prefix="$2" attempt marks
  for attempt in 1 2; do
    "$root/gradlew" -g "$tmp/$log_prefix-gradle-home" -p "$consumer" \
      test --max-workers=2 --configuration-cache --rerun-tasks --console=plain | tee "$tmp/$log_prefix-$attempt.log"
    marks="$(sed -n 's/^[[:space:]]*STI_FIXTURE /STI_FIXTURE /p' "$tmp/$log_prefix-$attempt.log")"
    [[ "$(awk '{print $2}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
    [[ "$(awk '{print $3}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
    [[ "$(awk '{print $4}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
    [[ "$(docker exec "$container" psql -U postgres -Atqc \
      "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
  done
  grep -Fq 'Configuration cache entry reused.' "$tmp/$log_prefix-2.log"
}

verify_consumer "$tmp/consumer" full
# Exercise the actual staged marker in a multi-project consumer. A conflict
# must prevent both selected test tasks from entering their test bodies.
multi="$tmp/multi"
mkdir -p "$multi"
cp "$root/verification-gradle-consumer/settings.gradle" "$multi/settings.gradle"
printf "\ninclude 'a', 'b'\n" >> "$multi/settings.gradle"
for project in a b; do
  cp -R "$root/verification-gradle-consumer" "$multi/$project"
  rm "$multi/$project/settings.gradle"
  # These fixtures use real JDBC and no mocks; avoid requiring dynamic agent attachment.
  mkdir -p "$multi/$project/src/test/resources/mockito-extensions"
  printf 'mock-maker-subclass\n' > "$multi/$project/src/test/resources/mockito-extensions/org.mockito.plugins.MockMaker"
  cat >> "$multi/$project/build.gradle" <<'GRADLE'

def conflict = providers.gradleProperty('stiFixtureConflict').getOrElse('')
isolatedTests {
    workers = project.name == 'a' ? 1 : 2
    if (project.name == 'b') {
        jdbcBackend = 'postgresql'
        maxCacheSlots = 255
    }
    if ((project.name == 'b' && conflict == 'jdbc') ||
            (project.name == 'a' && conflict == 'jdbcReverse')) {
        jdbcBackend = 'mysql'
    }
    if (project.name == 'b' && conflict == 'slots') {
        maxCacheSlots = 2
    }
}
tasks.named('test') {
    systemProperty 'sti.fixture.entryCanary', project.layout.projectDirectory.file('entry-canary').asFile.absolutePath
}
GRADLE
done
# A distinct buildscript classpath forces separate plugin classloaders, as in
# a mixed Java/Kotlin multi-project build. The canary jar has no executable code.
mkdir -p "$multi/b/classloader-canary"
printf 'fixture\n' > "$multi/b/classloader-canary/marker.txt"
jar cf "$multi/b/classloader-canary.jar" -C "$multi/b/classloader-canary" marker.txt
sed -i "1i buildscript { dependencies { classpath files('classloader-canary.jar') } }" "$multi/b/build.gradle"
multi_gradle=( "$root/gradlew" -g "$tmp/multi-gradle-home" -p "$multi" :a:test :b:test
  --max-workers=2 --configuration-cache --rerun-tasks --console=plain )
for conflict in jdbc jdbcReverse slots; do
  rm -f "$multi/a/entry-canary" "$multi/b/entry-canary"
  if "${multi_gradle[@]}" "-PstiFixtureConflict=$conflict" >"$tmp/multi-$conflict.log" 2>&1; then
    echo "Expected conflicting multi-project configuration to fail: $conflict" >&2
    exit 1
  fi
  grep -F 'Conflicting Spring Test Isolation settings: :a declares' "$tmp/multi-$conflict.log"
  grep -F 'but :b declares' "$tmp/multi-$conflict.log"
  [[ ! -e "$multi/a/entry-canary" && ! -e "$multi/b/entry-canary" ]]
  if grep -Eq '^> Task :[ab]:test( |$)' "$tmp/multi-$conflict.log"; then
    echo "A test task started before rejecting a conflicting shared service configuration" >&2
    exit 1
  fi
done
for attempt in 1 2; do
  rm -f "$multi/a/entry-canary" "$multi/b/entry-canary"
  "${multi_gradle[@]}" | tee "$tmp/multi-valid-$attempt.log"
  [[ -f "$multi/a/entry-canary" && -f "$multi/b/entry-canary" ]]
  [[ "$(docker exec "$container" psql -U postgres -Atqc \
    "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
done
grep -F 'Configuration cache entry reused.' "$tmp/multi-valid-2.log"
# The PostgreSQL-only marker owns a separate service, so different slot
# settings between markers must not be treated as a shared-service conflict.
sed -i "s/spring-test-isolation' version/spring-test-isolation-postgresql' version/" "$multi/b/build.gradle"
rm -f "$multi/a/entry-canary" "$multi/b/entry-canary"
"${multi_gradle[@]}" -PstiFixtureConflict=slots | tee "$tmp/multi-separate-markers.log"
[[ -f "$multi/a/entry-canary" && -f "$multi/b/entry-canary" ]]
[[ "$(docker exec "$container" psql -U postgres -Atqc \
  "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
echo 'Multi-project Gradle: conflicts rejected before test entry; equivalent defaults, distinct worker counts and separate plugin markers passed'

# Record the consumer's resolved graphs separately from the producer's project dependencies.
gradle_report=( "$root/gradlew" -g "$tmp/consumer-gradle-home" -p "$tmp/consumer"
  --no-configuration-cache --console=plain )
echo "Gradle consumer plugin classpath"
"${gradle_report[@]}" buildEnvironment | tee "$tmp/gradle-plugin-dependencies.txt"
grep -Fq 'io.github.brody-0125:spring-test-isolation-gradle-plugin' "$tmp/gradle-plugin-dependencies.txt"
echo "Gradle consumer test worker runtime"
"${gradle_report[@]}" dependencies --configuration testRuntimeClasspath |
  tee "$tmp/gradle-test-dependencies.txt"
grep -Fq 'io.github.brody-0125:spring-test-isolation-runtime' "$tmp/gradle-test-dependencies.txt"

# Run these independently so eager resolution cannot turn the cache smoke into a false positive.
probe=( "$root/gradlew" -g "$tmp/consumer-gradle-home" -p "$tmp/consumer"
  --no-configuration-cache --console=plain -PstiFixtureEarlyResolution=true help )
"${probe[@]}"
"${probe[@]}" -PstiFixtureExplicitVersion=0.0.0-fixture
for version in 0.0.0-alpha 9.0.0; do
  if "${probe[@]}" "-PstiFixtureExplicitVersion=$version" >"$tmp/mismatch.log" 2>&1; then
    echo "Expected an explicit runtime version mismatch: $version" >&2
    exit 1
  fi
  grep -F "does not match declared spring-test-isolation-runtime version $version" "$tmp/mismatch.log"
done

# Exercise the PostgreSQL-only marker through the actual published POM, not a composite build.
cp -R "$root/verification-gradle-consumer" "$tmp/postgres-only"
sed -i "s/spring-test-isolation' version/spring-test-isolation-postgresql' version/" "$tmp/postgres-only/build.gradle"
verify_consumer "$tmp/postgres-only" postgres-only

thin_report=( "$root/gradlew" -g "$tmp/consumer-gradle-home" -p "$tmp/postgres-only"
  --no-configuration-cache --console=plain )
"${thin_report[@]}" buildEnvironment | tee "$tmp/postgres-only-build-dependencies.txt"
"${thin_report[@]}" dependencies --configuration testRuntimeClasspath |
  tee "$tmp/postgres-only-test-dependencies.txt"
grep -Fq 'io.github.brody-0125:spring-test-isolation-gradle-plugin' "$tmp/postgres-only-build-dependencies.txt"
grep -Fq 'io.github.brody-0125:spring-test-isolation-runtime' "$tmp/postgres-only-test-dependencies.txt"
grep -Fq 'org.postgresql:postgresql' "$tmp/postgres-only-test-dependencies.txt"
if grep -E 'org\.testcontainers:|redis\.clients:|io\.lettuce:|spring-data-redis:|com\.mysql:|com\.oracle\.database\.jdbc:' \
    "$tmp/postgres-only-build-dependencies.txt" "$tmp/postgres-only-test-dependencies.txt"; then
  echo "Unexpected optional infrastructure dependency in PostgreSQL-only isolation" >&2
  exit 1
fi

if "${thin_report[@]}" -PstiFixtureRedis=true help >"$tmp/postgres-only-rejection.log" 2>&1; then
  echo "PostgreSQL-only isolation accepted Redis as the cache backend" >&2
  exit 1
fi
grep -Fq 'PostgreSQL-only isolation requires jdbcBackend=postgresql and cacheBackend=none' \
  "$tmp/postgres-only-rejection.log"
if "${thin_report[@]}" -PstiFixtureEarlyResolution=true -PstiFixtureExplicitVersion=0.0.0-fixture help \
    >"$tmp/postgres-only-explicit.log" 2>&1; then
  echo "PostgreSQL-only isolation accepted a competing explicit runtime dependency" >&2
  exit 1
fi
grep -Fq 'PostgreSQL-only isolation injects its own test runtime' "$tmp/postgres-only-explicit.log"
if "$root/gradlew" -g "$tmp/consumer-gradle-home" -p "$tmp/postgres-only" test \
    --no-configuration-cache --rerun-tasks --console=plain -PstiFixtureRuntimeRedis=true \
    >"$tmp/postgres-only-runtime-redis.log" 2>&1; then
  echo "PostgreSQL-only isolation accepted a Redis endpoint from Spring settings" >&2
  exit 1
fi
grep -RFq 'PostgreSQL-only isolation cannot attach Redis' "$tmp/postgres-only/build/test-results/test"
[[ "$(docker exec "$container" psql -U postgres -Atqc \
  "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
echo 'PostgreSQL-only Gradle: lean build and worker classpaths, two isolated workers, cleanup and cache reuse'

# Boot 3.5.1's default JDBC slice replaces an ordinary external DataSource with
# an embedded H2 database. Keep the isolation guard and test the explicit opt-out.
slice_gradle=( "$root/gradlew" -g "$tmp/postgres-only-gradle-home" -p "$tmp/postgres-only"
  test --max-workers=2 --rerun-tasks --console=plain )
export STI_FIXTURE_SLICE_PEER_DIR="$tmp/slice-default"
mkdir "$STI_FIXTURE_SLICE_PEER_DIR"
if "${slice_gradle[@]}" -PstiFixtureJdbcSlice=DefaultJdbcSlice >"$tmp/slice-default.log" 2>&1; then
  echo 'Default JDBC slice unexpectedly bypassed the isolation guard' >&2
  exit 1
fi
for class in FirstDefaultJdbcSliceTest SecondDefaultJdbcSliceTest; do
  result="$tmp/postgres-only/build/test-results/test/TEST-example.$class.xml"
  grep -Fq 'Connection bean violates worker isolation: dataSource' "$result"
  grep -Fq 'DataSource bypasses worker database' "$result"
  [[ ! -e "$STI_FIXTURE_SLICE_PEER_DIR/$class.entered" ]]
done
# Both failures must originate in independent worker JVMs, rather than a poisoned successor.
[[ "$(sed -n 's/.*PTK allocated .* pid=\([0-9]*\).*/\1/p' "$tmp/slice-default.log" | sort -u | wc -l)" -eq 2 ]]
[[ "$(docker exec "$container" psql -U postgres -Atqc \
  "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
for variant in ExternalJdbcSlice FullContext; do
  export STI_FIXTURE_SLICE_PEER_DIR="$tmp/slice-$variant"
  mkdir "$STI_FIXTURE_SLICE_PEER_DIR"
  "${slice_gradle[@]}" "-PstiFixtureJdbcSlice=$variant" | tee "$tmp/slice-$variant.log"
  slice_marks="$(sed -n 's/^[[:space:]]*STI_JDBC_SLICE /STI_JDBC_SLICE /p' "$tmp/slice-$variant.log")"
  for field in 2 3 4; do
    [[ "$(awk -v f="$field" '{print $f}' <<< "$slice_marks" | sort -u | wc -l)" -eq 2 ]]
  done
  [[ "$(docker exec "$container" psql -U postgres -Atqc \
    "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
done
echo 'Boot JDBC slice: default replacement rejected before both test bodies; opt-out and full context isolate committed rows'

# The separate JVM suite does not implicitly inherit the default runtime.
# Run it first in each mode, without resolving the default test task.
verify_suite_boundary() {
  local consumer="$1" prefix="$2" mode="$3" task="$4" expected="$5" log
  log="$tmp/$prefix-$mode-$task.log"
  "$root/gradlew" -g "$tmp/consumer-gradle-home" -p "$consumer" "$task" \
    --configuration-cache --rerun-tasks --console=plain "-PstiFixtureSuiteProbe=$mode" | tee "$log"
  for class in FirstSuiteProbe SecondSuiteProbe; do
    grep -F "STI_SUITE $class isolated=$expected" "$log"
    if [[ "$expected" = true ]]; then
      grep -F "PTK class-start" "$log" | grep -F "class=example.$class"
      grep -F "PTK class-clean" "$log" | grep -F "class=example.$class"
    fi
  done
  if [[ "$expected" = false ]] && grep -E 'PTK class-(start|clean)' "$log"; then
    echo "Independent baseline unexpectedly ran isolation listeners" >&2
    exit 1
  fi
  [[ "$(docker exec "$container" psql -U postgres -Atqc \
    "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
}
for profile in full postgres-only; do
  consumer="$tmp/consumer"
  [[ "$profile" != postgres-only ]] || consumer="$tmp/postgres-only"
  verify_suite_boundary "$consumer" "$profile" baseline integrationTest false
  verify_suite_boundary "$consumer" "$profile" inherit integrationTest true
  verify_suite_boundary "$consumer" "$profile" inherit integrationTest true
  grep -F 'Configuration cache entry reused.' "$tmp/$profile-inherit-integrationTest.log"
  verify_suite_boundary "$consumer" "$profile" baseline test true
  verify_suite_boundary "$consumer" "$profile" baseline sharedClasspathTest true
  # A conflicting version must not select a different runtime in the inherited suite.
  if "$root/gradlew" -g "$tmp/consumer-gradle-home" -p "$consumer" verifySuiteClasspath \
      --no-configuration-cache --console=plain -PstiFixtureSuiteProbe=inherit \
      -PstiFixtureSuiteMismatch=true >"$tmp/$profile-suite-mismatch.log" 2>&1; then
    echo "Independent suite accepted a conflicting runtime version" >&2
    exit 1
  fi
  grep -F 'spring-test-isolation-runtime' "$tmp/$profile-suite-mismatch.log"
  grep -F '9.0.0' "$tmp/$profile-suite-mismatch.log"
  grep -F 'strictly 0.0.0-fixture' "$tmp/$profile-suite-mismatch.log"
done
echo 'Gradle suite boundary: independent baseline, explicit inheritance, shared classpath and version checks'

# Exercise the same published-form consumer with a dedicated MySQL server, a
# random loopback host port and an admin URL without a database path or slash.
mysql_container="$(docker run -d --rm -e MYSQL_ROOT_PASSWORD=fixture \
  -e MYSQL_ROOT_HOST=% -p 127.0.0.1::3306 mysql:8.4.5)"
for _ in {1..60}; do
  if docker exec "$mysql_container" mysql --protocol=TCP -h 127.0.0.1 -uroot -pfixture \
      -Nse 'SELECT 1' >/dev/null 2>&1; then break; fi
  sleep 2
done
docker exec "$mysql_container" mysql --protocol=TCP -h 127.0.0.1 -uroot -pfixture -Nse 'SELECT 1'
mysql_port="$(docker port "$mysql_container" 3306/tcp | cut -d: -f2)"
[[ "$mysql_port" != 3306 ]]
export STI_FIXTURE_JDBC="jdbc:mysql://127.0.0.1:$mysql_port?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=5000"
"$root/gradlew" -g "$tmp/full-gradle-home" -p "$tmp/consumer" test \
  --max-workers=2 --rerun-tasks --console=plain -PstiFixtureMysqlAuthority=true |
  tee "$tmp/mysql-authority.log"
mysql_marks="$(sed -n 's/^[[:space:]]*STI_MYSQL_AUTHORITY /STI_MYSQL_AUTHORITY /p' "$tmp/mysql-authority.log")"
[[ "$(awk '{print $2}' <<< "$mysql_marks" | sort -u | wc -l)" -eq 2 ]]
[[ "$(awk '{print $3}' <<< "$mysql_marks" | sort -u | wc -l)" -eq 2 ]]
[[ "$(awk '{print $4}' <<< "$mysql_marks" | sort -u | wc -l)" -eq 2 ]]
[[ "$(docker exec "$mysql_container" mysql --protocol=TCP -h 127.0.0.1 -uroot -pfixture -Nse \
  "SELECT COUNT(*) FROM information_schema.schemata WHERE LEFT(schema_name,4)='ptk_'")" = 0 ]]
echo 'MySQL authority-only admin URL: two actual worker catalogs, data isolation and cleanup verified'
