#!/usr/bin/env bash
set -euo pipefail
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/verify-common.sh"
cd "$(get_repo_root)"
evidence=build/evidence/dirty-context
mkdir -p "$evidence"
publish_runtime_to_maven_local "$PWD"
set +e
./gradlew :verification:dirtyContextTest -Pworkers=1 --rerun-tasks --console=plain >"$evidence/test.log" 2>&1
status=$?
set -e
cp verification/build/test-results/dirtyContextTest/TEST-*.xml "$evidence/" 2>/dev/null || true
if [[ "$status" -ne 0 ]]; then
    tail -n 160 "$evidence/test.log" >&2
    exit 1
fi
python3 - "$evidence" <<'PY'
from pathlib import Path
from xml.etree import ElementTree as ET
import sys

root = Path(sys.argv[1])
cases = [t for p in root.glob("TEST-*.xml") for t in ET.parse(p).getroot().iter("testcase")]
assert len(cases) == 3, f"Expected three real tests, found {len(cases)}"
assert all(not any(t.find(k) is not None for k in ("failure", "error", "skipped")) for t in cases)
log = (root / "test.log").read_text()
expected = [
    "DIRTY_HOOK_CREATED id=1",
    "DIRTY_HOOK_RESUME id=1 count=1",
    "DIRTY_HOOK_CREATED id=2",
    "DIRTY_HOOK_RESUME id=2 count=1",
    "DIRTY_HOOK_REPLACEMENT id=2 resumes=1 marker=1",
    "DIRTY_HOOK_QUIESCE id=2 marker=1",
    "DIRTY_HOOK_RESET id=2 marker=0",
    "DIRTY_HOOK_RESUME id=2 count=2",
    "DIRTY_HOOK_REUSED id=2 resumes=2 marker=0",
]
try:
    positions = [log.index(marker) for marker in expected]
    assert positions == sorted(positions), "Unexpected callback order"
    assert log.count("DIRTY_HOOK_CREATED id=") == 2, "Cleanup must not create a third context"
    assert log.count("DIRTY_HOOK_RESUME id=2 count=") == 2, "Replacement must not be resumed twice in one class"
    assert log.count("PTK infrastructure-closed") == 1
except (ValueError, AssertionError):
    print(log[-15000:])
    raise
print("PASS: replacement context resumed once, marker present at quiesce and absent at reset, retained context reused; no final refresh.")
PY
