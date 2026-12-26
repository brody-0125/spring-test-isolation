#!/usr/bin/env bash
set -euo pipefail
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/verify-common.sh"
cd "$(get_repo_root)"
evidence=build/evidence/nested-context
mkdir -p "$evidence"
publish_runtime_to_maven_local "$PWD"

if ! ./gradlew :verification:test --tests example.NestedInheritTest --tests example.NestedPerClassInheritTest \
    -Pworkers=1 --rerun-tasks --console=plain >"$evidence/inherited.log" 2>&1; then
    tail -n 120 "$evidence/inherited.log" >&2
    exit 1
fi
cp verification/build/test-results/test/TEST-example.Nested*Test*.xml "$evidence/" 2>/dev/null || true
if ! grep -F 'NESTED_PER_CLASS_INHERITED same_context=true' "$evidence/inherited.log" \
    || ! grep -F 'inheritedContextRuns() PASSED' "$evidence/inherited.log" \
    || ! grep -F 'inheritedPerClassContextRuns() PASSED' "$evidence/inherited.log" \
    || [[ "$(match_count 'PTK infrastructure-closed' "$evidence/inherited.log")" -ne 1 ]]; then
    tail -n 120 "$evidence/inherited.log" >&2
    exit 1
fi

set +e
./gradlew :verification:nestedPropertyGuardTest -Pworkers=1 --rerun-tasks --console=plain >"$evidence/distinct.log" 2>&1
status=$?
set -e
cp verification/build/test-results/nestedPropertyGuardTest/*.xml "$evidence/" 2>/dev/null || true
# Failure is not sufficient: the bean and body must both be absent, and
# teardown must complete, with an explicit isolation error.
if [[ "$status" -eq 0 ]] \
    || ! grep -Fq '@Nested test classes must inherit the enclosing class context' "$evidence/distinct.log" \
    || ! grep -Fq 'NESTED_GUARD_CONTEXT outer' "$evidence/distinct.log" \
    || grep -Fq 'NESTED_GUARD_CONTEXT distinct' "$evidence/distinct.log" \
    || grep -Fq 'NESTED_GUARD_FORBIDDEN_BODY' "$evidence/distinct.log" \
    || [[ "$(match_count 'PTK infrastructure-closed' "$evidence/distinct.log")" -ne 1 ]]; then
    tail -n 150 "$evidence/distinct.log" >&2
    echo 'Nested context boundary did not reject before distinct context refresh/body.' >&2
    exit 1
fi
python3 - <<'PY'
from pathlib import Path
from xml.etree import ElementTree as ET
files = list(Path("verification/build/test-results/nestedPropertyGuardTest").glob("TEST-*.xml"))
assert files
cases = [test for path in files for test in ET.parse(path).getroot().iter("testcase")]
assert any("DistinctContext" in test.attrib.get("classname", "")
           and test.find("failure") is not None
           and "@Nested test classes must inherit the enclosing class context" in
           (test.find("failure").text or "") for test in cases)
PY
echo 'PASS: inherited default/PER_CLASS context and distinct PER_CLASS pre-refresh rejection.'
