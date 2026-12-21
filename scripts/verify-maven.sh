#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="${VERSION:-$(grep '^version=' "$ROOT/gradle.properties" | cut -d= -f2)}"
cd "$ROOT"
repo_args=()
if [[ -n "${MAVEN_REPO_LOCAL:-}" ]]; then
  mkdir -p -- "$MAVEN_REPO_LOCAL"
  repo_args+=("-Dmaven.repo.local=$(cd -- "$MAVEN_REPO_LOCAL" && pwd -P)")
fi
./gradlew "${repo_args[@]}" :descriptor:publishToMavenLocal :runtime:publishToMavenLocal \
    :maven-plugin:publishToMavenLocal "-Pversion=$VERSION" --no-daemon
EVIDENCE="$ROOT/build/evidence/verify-maven"
mkdir -p "$EVIDENCE"
LOG="$EVIDENCE/mvn-test.log"
cd "$ROOT/verification-maven"
mvn -q "${repo_args[@]}" "-Dspring-test-isolation.version=$VERSION" \
    '-Dtest=MavenForkIsolationTestA,MavenForkIsolationTestB' -DfailIfNoTests=true test | tee "$LOG"
echo "Maven verification PASS (log: $LOG)"
