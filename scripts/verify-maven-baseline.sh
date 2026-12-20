#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT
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
expected_parameters = {"project", "jdbcBackend", "cacheBackend", "maxCacheSlots"}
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
mvn -B -V -f "$stage/consumer/pom.xml" "-Dmaven.repo.local=$repo" test
mapfile -t after < <(find "$worker_dir" -mindepth 2 -maxdepth 2 -name connection.properties -type f)
test "${#after[@]}" -eq 2
test -f "$(dirname "${initial[0]}")/slot-1"
echo "Unclean Maven rerun used a fresh worker descriptor directory"
