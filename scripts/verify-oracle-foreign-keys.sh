#!/usr/bin/env bash
set -euo pipefail

source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/verify-common.sh"
RepoRoot="$(get_repo_root)"
cd "$RepoRoot"
gradlew="$(resolve_gradlew "$RepoRoot")"
mkdir -p build/evidence
publish_runtime_to_maven_local "$RepoRoot"

resetLog="build/evidence/oracle-foreign-key-reset.log"
boundaryLog="build/evidence/oracle-foreign-key-boundary.log"
if ! "$gradlew" :verification:test \
    --tests 'example.OracleFlywaySmokeTest' \
    --tests 'example.OracleStorageSmokeTest' \
    --tests 'io.github.brody0125.springtestisolation.OracleForeignKeyResetTest' \
    -PjdbcBackend=oracle -Pworkers=1 --rerun-tasks --console=plain >"$resetLog" 2>&1; then
    tail -n 150 "$resetLog" >&2
    exit 1
fi
if ! grep -F 'ORACLE_FK_RESET_EVIDENCE version=21 cycle_error=2266 constraint=ENABLED/VALIDATED control=empty' "$resetLog" \
    || ! grep -Eq 'ORACLE_FK_OBSERVATIONS direct_populated=2266 worker_populated=(0|2266) worker_empty=(0|2266) direct_empty=(0|2266) constraint=ENABLED/VALIDATED' "$resetLog" \
    || ! grep -F 'ORACLE_FK_TEARDOWN_EVIDENCE absent=true' "$resetLog" \
    || ! grep -F 'ORACLE_FLYWAY_RESET_EVIDENCE retained=true reapplied=0 controls=passed' "$resetLog" \
    || ! grep -Fq 'OracleFlywaySmokeTest > flywayMigratesWorkerDatabase() PASSED' "$resetLog" \
    || ! grep -Fq 'OracleStorageSmokeTest > resetClearsWorkerTables() PASSED' "$resetLog"; then
    tail -n 100 "$resetLog" >&2
    echo "Oracle reset controls did not execute successfully" >&2
    exit 1
fi

grep -F "ORACLE_FK_OBSERVATIONS " "$resetLog"
grep -F "ORACLE_FLYWAY_ARTIFACT " "$resetLog"
grep -F "ORACLE_FLYWAY_RESET_OBSERVATION " "$resetLog"

set +e
"$gradlew" :verification:oracleForeignKeyBoundaryTest \
    -PjdbcBackend=oracle -Pworkers=1 --rerun-tasks --console=plain >"$boundaryLog" 2>&1
code=$?
set -e
if [[ "$code" -eq 0 ]] \
    || ! grep -q 'ORACLE_FK_FIRST_BODY' "$boundaryLog" \
    || ! grep -q 'ORA-02266' "$boundaryLog" \
    || ! grep -q 'Worker poisoned: subsequent tests must not execute' "$boundaryLog" \
    || grep -q 'ORACLE_FK_FORBIDDEN_BODY' "$boundaryLog" \
    || grep -q 'Worker storage cleanup failed' "$boundaryLog" \
    || [[ "$(match_count 'PTK infrastructure-start ' "$boundaryLog")" -ne 1 ]] \
    || [[ "$(match_count 'PTK infrastructure-closed' "$boundaryLog")" -ne 1 ]]; then
    tail -n 150 "$boundaryLog" >&2
    echo "Oracle foreign-key boundary contract failed" >&2
    exit 1
fi
# An expected nonzero exit alone is insufficient: both classes must be discovered,
# with a real failure (rather than a skip) reported for each.
python3 - <<'PY'
from pathlib import Path
import xml.etree.ElementTree as ET

reports = Path("verification/build/test-results/oracleForeignKeyBoundaryTest")
for name in ("OracleForeignKeyBoundaryATest", "OracleForeignKeyBoundaryBTest"):
    root = ET.parse(reports / f"TEST-example.{name}.xml").getroot()
    assert int(root.attrib["failures"]) > 0, name
    assert any(case.find("failure") is not None for case in root.iter("testcase")), name
PY
echo 'PASS: Oracle 21c foreign-key reset failure, retained constraint, worker user teardown and poisoned boundary.'
