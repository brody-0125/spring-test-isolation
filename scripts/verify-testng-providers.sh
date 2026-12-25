#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/evidence
log=build/evidence/testng-provider-guard.log
if ./gradlew :runtime:testngProviderGuard --rerun-tasks --console=plain >"$log" 2>&1; then
  echo "Parallel data provider unexpectedly passed; inspect $log" >&2
  exit 1
fi
python3 - <<'PY'
from pathlib import Path
import xml.etree.ElementTree as ET

path = Path('runtime/build/test-results/testngProviderGuard/TEST-io.github.brody0125.springtestisolation.TestNgProviderGuardFixture.xml')
root = ET.parse(path).getroot()
cases = root.findall('testcase')
assert len(cases) == 5, 'Expected a sentinel, three sequential rows and one rejected provider'
assert not any(case.find('skipped') is not None for case in cases), 'A skip must not be mistaken for rejection'
failed = [case for case in cases if case.find('failure') is not None]
assert len(failed) == 1 and failed[0].get('name', '').startswith('parallelRow'), 'Only the parallel provider should fail'
failure = failed[0].find('failure')
assert 'TestNG parallel data providers must be disabled inside each Gradle worker' in (failure.get('message', '') + (failure.text or ''))
assert any(case.get('name') == 'sentinel' for case in cases)
assert sum(case.get('name', '').startswith('sequentialRow') for case in cases) == 3
log = Path('build/evidence/testng-provider-guard.log').read_text()
assert 'PROVIDER_GUARD sentinel' in log
assert all(f'PROVIDER_GUARD sequential={row}' in log for row in range(3))
assert 'PROVIDER_GUARD sequential-mask=7' in log
assert 'PROVIDER_GUARD rows=0 peak=0' in log
assert 'PROVIDER_GUARD parallel-provider' not in log
assert 'PROVIDER_GUARD parallel-body=' not in log
print('PASS: parallel provider rejected before invocation; all sequential rows and sentinel passed')
PY
