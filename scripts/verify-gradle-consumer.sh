#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp="$(mktemp -d)"
container=
cleanup() {
  if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null || true; fi
  rm -rf "$tmp"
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
pom(group, "spring-test-isolation-gradle-plugin")
runtime = pom(group, "spring-test-isolation-runtime")
pom(group, "spring-test-isolation-descriptor")
matching_dep(marker, group, "spring-test-isolation-gradle-plugin")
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
for attempt in 1 2; do
  "$root/gradlew" -g "$tmp/consumer-gradle-home" -p "$tmp/consumer" \
    test --max-workers=2 --configuration-cache --rerun-tasks --console=plain | tee "$tmp/consumer-$attempt.log"
  marks="$(sed -n 's/^[[:space:]]*STI_FIXTURE /STI_FIXTURE /p' "$tmp/consumer-$attempt.log")"
  [[ "$(awk '{print $2}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
  [[ "$(awk '{print $3}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
  [[ "$(awk '{print $4}' <<< "$marks" | sort -u | wc -l)" -eq 2 ]]
  [[ "$(docker exec "$container" psql -U postgres -Atqc \
    "select count(*) from pg_database where left(datname, 4) = 'ptk_'")" = 0 ]]
done
grep -Fq 'Configuration cache entry reused.' "$tmp/consumer-2.log"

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
