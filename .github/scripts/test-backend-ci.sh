#!/usr/bin/env bash
set -euo pipefail
umask 077

export JAVA_HOME="${JAVA_HOME_17_X64:?The Ubuntu runner must provide Java 17}"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
mvn -version
log=$(mktemp "${RUNNER_TEMP:?}/gapmap-maven.XXXXXX")
trap 'rm -f -- "$log"' EXIT

run_suite() {
  local expected=$1 status=0
  shift
  # Pass no inherited Spring, database, email, or Testcontainers Docker-host settings.
  env -i "HOME=$HOME" "PATH=$PATH" "JAVA_HOME=$JAVA_HOME" CI=true \
    TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1 \
    mvn -B -ntp "$@" clean test >"$log" 2>&1 || status=$?
  python3 - "$expected" "$status" <<'PY'
import glob
import sys
import xml.etree.ElementTree as ET

expected, status = map(int, sys.argv[1:])
counts = dict.fromkeys(('tests', 'failures', 'errors', 'skipped'), 0)
postgres_tests = 0
for filename in sorted(glob.glob('target/surefire-reports/TEST-*.xml')):
    suite = ET.parse(filename).getroot()
    name = suite.attrib['name'].rsplit('.', 1)[-1]
    totals = {key: int(suite.attrib[key]) for key in counts}
    for key, value in totals.items():
        counts[key] += value
    if name == 'PostgreSqlWorkflowTest':
        postgres_tests = totals['tests']
    print(name, totals)
    for case in suite.findall('testcase'):
        if case.find('failure') is not None or case.find('error') is not None:
            print(f"  Failed: {case.attrib['name']}")
print('Totals:', counts)
if status:
    print(f'Maven exited with status {status}. Raw test output is kept out of the public log.')
if (status or counts != dict(tests=expected, failures=0, errors=0, skipped=0)
        or postgres_tests != (37 if expected == 98 else 0)):
    sys.exit(1)
PY
}

run_suite 61
run_suite 98 -Ppostgres-tests
