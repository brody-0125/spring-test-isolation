#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
stage="$(mktemp -d)"
container=
cleanup() {
  if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null || true; fi
  rm -rf "$stage"
}
trap cleanup EXIT
version=0.0.0-fixture
repo="$stage/repository"
"$root/gradlew" -p "$root" --no-daemon "-Dmaven.repo.local=$repo" "-Pversion=$version" \
    :descriptor:publishToMavenLocal :runtime:publishToMavenLocal :maven-plugin:publishToMavenLocal
python3 - "$repo" "$version" <<'PY'
import sys
from pathlib import Path
from xml.etree import ElementTree as ET
from zipfile import ZipFile

repository, version = sys.argv[1:]
artifact = "spring-test-isolation-maven-plugin"
jar = Path(repository) / "io/github/brody-0125" / artifact / version / f"{artifact}-{version}.jar"
with ZipFile(jar) as archive:
    descriptor = ET.fromstring(archive.read("META-INF/maven/plugin.xml"))
    participant = ET.fromstring(archive.read("META-INF/plexus/components.xml")).find("./components/component")
assert participant.findtext("role") == "org.apache.maven.AbstractMavenLifecycleParticipant"
assert participant.findtext("implementation").endswith(".IsolationLifecycleParticipant")
goal = next(mojo for mojo in descriptor.findall("./mojos/mojo") if mojo.findtext("goal") == "configure")
for element, expected in {"groupId": "io.github.brody-0125", "artifactId": artifact, "version": version}.items():
    assert descriptor.findtext(element) == expected, f"Unexpected packaged plugin {element}"
assert goal.findtext("description", "").strip(), "Missing configure goal description"
assert goal.findtext("instantiationStrategy") == "per-lookup", "Unexpected configure instantiation strategy"
expected_parameters = {"project", "jdbcBackend", "cacheBackend", "maxCacheSlots", "postgresOnly"}
parameters = {p.findtext("name") for p in goal.findall("./parameters/parameter")}
assert parameters == expected_parameters, f"Unexpected packaged configure parameters: {parameters}"
assert goal.find("./configuration/project").get("default-value") == "${project}"
print("Packaged configure parameters:", sorted(parameters))
PY
cp -R "$root/verification-maven-baseline" "$stage/consumer"
worker_dir="$stage/consumer/target/spring-test-isolation/worker"
mvn -B -V -f "$stage/consumer/pom.xml" "-Dmaven.repo.local=$repo" test
mapfile -t initial < <(find "$worker_dir" -mindepth 2 -maxdepth 2 -name connection.properties -type f)
test "${#initial[@]}" -eq 1
touch "$(dirname "${initial[0]}")/slot-1"
mvn -B -V -f "$stage/consumer/pom.xml" "-Dmaven.repo.local=$repo" package jacoco:report \
    org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath \
    -DincludeScope=runtime "-Dmdep.outputFile=$stage/runtime-classpath"
mvn -B -V -f "$stage/consumer/pom.xml" "-Dmaven.repo.local=$repo" \
    org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath \
    -DincludeScope=test "-Dmdep.outputFile=$stage/test-classpath"
python3 - "$stage" <<'PY_CHECK'
import os
import sys
from pathlib import Path
from xml.etree import ElementTree as ET
from zipfile import ZipFile

stage = Path(sys.argv[1])
target = stage / "consumer/target"
report = ET.parse(target / "site/jacoco/jacoco.xml")
probe = report.find(".//class[@name='example/CoverageProbe']")
assert probe is not None
assert int(probe.find("counter[@type='LINE']").get("covered")) > 0
assert (target / "jacoco.exec").stat().st_size > 0
runtime = "spring-test-isolation-runtime-0.0.0-fixture.jar"
test_classpath = (stage / "test-classpath").read_text().strip().split(os.pathsep)
main_classpath = (stage / "runtime-classpath").read_text().strip().split(os.pathsep)
assert [Path(path).name for path in test_classpath].count(runtime) == 1
assert not any("spring-test-isolation-" in Path(path).name for path in main_classpath)
with ZipFile(target / "isolation-maven-baseline-0.0.0-SNAPSHOT.jar") as jar:
    entries = jar.namelist()
assert "example/CoverageProbe.class" in entries
assert not any("springtestisolation" in entry or entry.endswith(".jar") for entry in entries)
print("JaCoCo recorded the consumer probe; isolation stayed out of the production classpath and JAR")
PY_CHECK
mapfile -t after < <(find "$worker_dir" -mindepth 2 -maxdepth 2 -name connection.properties -type f)
test "${#after[@]}" -eq 2
test -f "$(dirname "${initial[0]}")/slot-1"
echo "Unclean Maven rerun used a fresh worker descriptor directory"

# Report project test dependencies separately from the Maven extension realm.
echo "Maven consumer project test dependencies"
mvn -B -V -f "$stage/consumer/pom.xml" "-Dmaven.repo.local=$repo" \
    org.apache.maven.plugins:maven-dependency-plugin:3.8.1:tree \
    -Dscope=test -Dverbose=true | tee "$stage/maven-test-dependencies.txt"
grep -Fq "io.github.brody-0125:spring-test-isolation-runtime:jar:$version:test" \
    "$stage/maven-test-dependencies.txt"
mvn -B -X -f "$stage/consumer/pom.xml" "-Dmaven.repo.local=$repo" validate \
    >"$stage/maven-realm-debug.log" 2>&1
echo "Maven build extension realm"
awk '
  /Populating class realm / {
    active = index($0, "extension>io.github.brody-0125:spring-test-isolation-maven-plugin:") > 0
    if (active) print
    next
  }
  active && /Included:/ { print }
' "$stage/maven-realm-debug.log" | tee "$stage/maven-extension-dependencies.txt"
grep -Fq "extension>io.github.brody-0125:spring-test-isolation-maven-plugin:$version" \
    "$stage/maven-extension-dependencies.txt"
grep -Fq "Included: io.github.brody-0125:spring-test-isolation-descriptor:jar:$version" \
    "$stage/maven-extension-dependencies.txt"
if grep -Eq 'Included: (io.github.brody-0125:spring-test-isolation-runtime:|redis.clients:|org.testcontainers:|org.springframework.data:spring-data-redis:|org.postgresql:)' \
    "$stage/maven-extension-dependencies.txt"; then
    echo "The Maven build extension unexpectedly resolved a worker dependency" >&2
    exit 1
fi

# An existing consumer can still declare the matching test runtime explicitly.
cp -R "$root/verification-maven-baseline" "$stage/explicit"
python3 - "$stage/explicit/pom.xml" <<'PY_EXPLICIT'
import sys
from xml.etree import ElementTree as ET

ns = "http://maven.apache.org/POM/4.0.0"
ET.register_namespace("", ns)
pom = ET.parse(sys.argv[1])
dependencies = pom.getroot().find(f"{{{ns}}}dependencies")
dependency = ET.SubElement(dependencies, f"{{{ns}}}dependency")
for name, value in {
    "groupId": "io.github.brody-0125",
    "artifactId": "spring-test-isolation-runtime",
    "version": "${fixture.runtime.version}",
    "scope": "test",
}.items():
    ET.SubElement(dependency, f"{{{ns}}}{name}").text = value
pom.write(sys.argv[1], encoding="UTF-8", xml_declaration=True)
PY_EXPLICIT
mvn -B -V -f "$stage/explicit/pom.xml" "-Dmaven.repo.local=$repo" \
    "-Dfixture.runtime.version=$version" test \
    org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath \
    -DincludeScope=test "-Dmdep.outputFile=$stage/explicit-classpath"
test -f "$stage/explicit/target/surefire-reports/TEST-example.ForkWiringTest.xml"
python3 - "$stage/explicit-classpath" "$version" <<'PY_EXPLICIT_CP'
import os
import sys
from pathlib import Path

entries = Path(sys.argv[1]).read_text().strip().split(os.pathsep)
expected = f"spring-test-isolation-runtime-{sys.argv[2]}.jar"
assert [Path(entry).name for entry in entries].count(expected) == 1
PY_EXPLICIT_CP
echo "Maven explicit matching runtime: Surefire passed with exactly one runtime JAR"

mkdir "$stage/mismatch"
cp "$stage/explicit/pom.xml" "$stage/mismatch/pom.xml"
if mvn -B -V -f "$stage/mismatch/pom.xml" "-Dmaven.repo.local=$repo" \
    -Dfixture.runtime.version=0.0.0-mismatch test >"$stage/mismatch.log" 2>&1; then
    cat "$stage/mismatch.log" >&2
    echo "Mismatched isolation runtime was unexpectedly accepted" >&2
    exit 1
fi
grep -F "spring-test-isolation-runtime version 0.0.0-mismatch does not match spring-test-isolation-maven-plugin $version" \
    "$stage/mismatch.log" || { cat "$stage/mismatch.log" >&2; exit 1; }
test ! -e "$stage/mismatch/target/spring-test-isolation"
echo "Maven explicit mismatched runtime: rejected before writing a worker descriptor"

# A parallel reactor has two opted-in consumers and one deliberately plain sibling.
cp -R "$root/verification-maven-reactor" "$stage/reactor"
python3 - "$root/verification-maven-baseline" "$stage/reactor" <<'PY_REACTOR'
import shutil
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

consumer, reactor = map(Path, sys.argv[1:])
namespace = "http://maven.apache.org/POM/4.0.0"
ET.register_namespace("", namespace)
ns = {"m": namespace}
def child(parent, tag, text=None):
    element = ET.SubElement(parent, f"{{{namespace}}}{tag}")
    element.text = text
    return element

for artifact in ("isolated-a", "plain", "isolated-b"):
    module = reactor / artifact
    shutil.copytree(consumer, module)
    pom = ET.parse(module / "pom.xml")
    pom.find("m:artifactId", ns).text = artifact
    plugins = pom.find("./m:build/m:plugins", ns)
    isolation = next(plugin for plugin in plugins
                     if plugin.findtext("m:artifactId", namespaces=ns) == "spring-test-isolation-maven-plugin")
    if artifact == "isolated-b":
        # Plugin-level forkCount is 2. The named execution must override it to 1.
        child(child(isolation, "configuration"), "maxCacheSlots", "1")
        surefire = next(plugin for plugin in plugins
                        if plugin.findtext("m:artifactId", namespaces=ns) == "maven-surefire-plugin")
        executions = child(surefire, "executions")
        default = child(executions, "execution")
        child(default, "id", "default-test")
        child(default, "phase", "none")
        selected = child(executions, "execution")
        child(selected, "id", "isolated-unit")
        child(selected, "phase", "test")
        child(child(selected, "goals"), "goal", "test")
        config = child(selected, "configuration")
        child(config, "forkCount", "1")
        child(config, "reportsDirectory", "${project.build.directory}/isolated-reports")
    if artifact == "plain":
        plugins.remove(isolation)
        tests = module / "src/test/java/example"
        (tests / "ForkWiringTest.java").unlink()
        shutil.copy(reactor / "PlainSiblingTest.java", tests)
    pom.write(module / "pom.xml", encoding="UTF-8", xml_declaration=True)
PY_REACTOR
mvn -B -V -T 2 -f "$stage/reactor/pom.xml" "-Dmaven.repo.local=$repo" \
    -Dsurefire.failIfNoSpecifiedTests=true test
test -f "$stage/reactor/isolated-a/target/surefire-reports/TEST-example.ForkWiringTest.xml"
test -f "$stage/reactor/isolated-b/target/isolated-reports/TEST-example.ForkWiringTest.xml"
test ! -e "$stage/reactor/isolated-b/target/surefire-reports/TEST-example.ForkWiringTest.xml"
for module in isolated-a isolated-b; do
  mapfile -t descriptors < <(find "$stage/reactor/$module/target/spring-test-isolation/worker" \
    -mindepth 2 -maxdepth 2 -name connection.properties -type f)
  test "${#descriptors[@]}" -eq 1
done
test -f "$stage/reactor/plain/target/surefire-reports/TEST-example.PlainSiblingTest.xml"
test ! -e "$stage/reactor/plain/target/spring-test-isolation"
echo "Parallel Maven reactor: default and named Surefire executions isolated; plain sibling unchanged"

# Use the same ordinary Spring/JDBC tests as the standalone Gradle consumer.
cp "$root/verification-gradle-consumer/src/test/java/example/IsolationTest.java" \
    "$stage/consumer/src/test/java/example/"
container="$(docker run -d --rm -e POSTGRES_PASSWORD=fixture -p 127.0.0.1::5432 postgres:16.9-alpine)"
for _ in {1..45}; do
  if docker exec "$container" pg_isready -h 127.0.0.1 -U postgres >/dev/null 2>&1; then break; fi
  sleep 1
done
docker exec "$container" pg_isready -h 127.0.0.1 -U postgres
port="$(docker port "$container" 5432/tcp | cut -d: -f2)"
for attempt in 1 2; do
  mvn -B -V -f "$stage/consumer/pom.xml" "-Dmaven.repo.local=$repo" -Ppostgres-smoke \
    -Dtest=FirstIsolationTest,SecondIsolationTest -Dspringtestisolation.maxCacheSlots=2 \
    "-Dspring.datasource.url=jdbc:postgresql://127.0.0.1:$port/postgres" \
    -Dspring.datasource.username=postgres -Dspring.datasource.password=fixture \
    test | tee "$stage/postgres-$attempt.log"
  marks="$(sed -n 's/^[[:space:]]*STI_FIXTURE /STI_FIXTURE /p' "$stage/postgres-$attempt.log")"
  for column in 2 3 4; do
    [[ "$(awk -v field="$column" '{print $field}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
  done
  [[ "$(docker exec "$container" psql -U postgres -Atqc \
    "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
  echo "PostgreSQL attempt $attempt: two Maven fork PIDs, two databases, no databases left"
done


# Verify an ordinary consumer opting in through only its existing plugin declaration.
cp -R "$root/verification-maven-baseline" "$stage/postgres-only"
cp "$root/verification-gradle-consumer/src/test/java/example/IsolationTest.java" \
    "$stage/postgres-only/src/test/java/example/"
python3 - "$stage/postgres-only/pom.xml" <<'PY_POSTGRES_ONLY'
import sys
from xml.etree import ElementTree as ET

ns = "http://maven.apache.org/POM/4.0.0"
ET.register_namespace("", ns)
pom = ET.parse(sys.argv[1])
plugin = next(p for p in pom.findall(f"./{{{ns}}}build/{{{ns}}}plugins/{{{ns}}}plugin")
              if p.findtext(f"{{{ns}}}artifactId") == "spring-test-isolation-maven-plugin")
configuration = ET.SubElement(plugin, f"{{{ns}}}configuration")
ET.SubElement(configuration, f"{{{ns}}}postgresOnly").text = "true"
pom.write(sys.argv[1], encoding="UTF-8", xml_declaration=True)
PY_POSTGRES_ONLY
pg_only=(mvn -B -V -f "$stage/postgres-only/pom.xml" "-Dmaven.repo.local=$repo" -Ppostgres-smoke)
"${pg_only[@]}" org.apache.maven.plugins:maven-dependency-plugin:3.8.1:tree \
    -Dscope=test "-DoutputFile=$stage/postgres-only-dependencies.txt"
cat "$stage/postgres-only-dependencies.txt"
grep -Fq 'org.postgresql:postgresql:jar:' "$stage/postgres-only-dependencies.txt"
grep -Fq "io.github.brody-0125:spring-test-isolation-runtime:jar:$version:test" "$stage/postgres-only-dependencies.txt"
if grep -Eq 'org.testcontainers:|redis.clients:|io.lettuce:|org.springframework.data:spring-data-redis:|com.mysql:|com.oracle.database.jdbc:' \
    "$stage/postgres-only-dependencies.txt"; then
    echo "PostgreSQL-only fixture resolved optional infrastructure" >&2
    exit 1
fi
"${pg_only[@]}" -Dtest=FirstIsolationTest,SecondIsolationTest -Dspringtestisolation.maxCacheSlots=2 \
    "-Dspring.datasource.url=jdbc:postgresql://127.0.0.1:$port/postgres" \
    -Dspring.datasource.username=postgres -Dspring.datasource.password=fixture \
    test | tee "$stage/postgres-only.log"
pg_only_marks="$(sed -n 's/^[[:space:]]*STI_FIXTURE /STI_FIXTURE /p' "$stage/postgres-only.log")"
for column in 2 3 4; do
  [[ "$(awk -v field="$column" '{print $field}' <<< "$pg_only_marks" | sort -u | wc -l)" -eq 2 ]]
done
[[ "$(docker exec "$container" psql -U postgres -Atqc \
  "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
echo "PostgreSQL-only Maven: two isolated forks, no optional infrastructure dependencies or database leaks"

# Preserve the parallel cases above and add the sequential fresh-JVM condition
# separately. Surefire forkCount caps concurrency, not lifetime JVM count.
for fixture in consumer postgres-only; do
  python3 - "$stage/$fixture/pom.xml" <<'PY_SEQUENTIAL_FORKS'
import sys
from xml.etree import ElementTree as ET

ns = {"m": "http://maven.apache.org/POM/4.0.0"}
ET.register_namespace("", ns["m"])
pom = ET.parse(sys.argv[1])
surefire = next(p for p in pom.findall("./m:build/m:plugins/m:plugin", ns)
                if p.findtext("m:artifactId", namespaces=ns) == "maven-surefire-plugin")
surefire.find("m:configuration/m:forkCount", ns).text = "1"
assert surefire.findtext("m:configuration/m:reuseForks", namespaces=ns) == "false"
pom.write(sys.argv[1], encoding="UTF-8", xml_declaration=True)
PY_SEQUENTIAL_FORKS
  mvn -B -V -f "$stage/$fixture/pom.xml" "-Dmaven.repo.local=$repo" -Ppostgres-smoke \
    -Dtest=FirstIsolationTest,SecondIsolationTest -Dspringtestisolation.maxCacheSlots=1 \
    "-Dspring.datasource.url=jdbc:postgresql://127.0.0.1:$port/postgres" \
    -Dspring.datasource.username=postgres -Dspring.datasource.password=fixture \
    clean test | tee "$stage/$fixture-sequential.log"
  marks="$(sed -n 's/^[[:space:]]*STI_FIXTURE /STI_FIXTURE /p' "$stage/$fixture-sequential.log")"
  for column in 2 3 4; do
    [[ "$(awk -v field="$column" '{print $field}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
  done
  [[ "$(docker exec "$container" psql -U postgres -Atqc \
    "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
  if find "$stage/$fixture/target/spring-test-isolation/worker" -name 'slot-*' -type f | grep -q .; then
    echo "$fixture unexpectedly reserved cache slots without Redis" >&2
    exit 1
  fi
  echo "$fixture sequential Maven: two isolated fresh JVMs, no cache slots or database leaks"
done
