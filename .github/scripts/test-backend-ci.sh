#!/usr/bin/env bash
set -euo pipefail
umask 077

export JAVA_HOME="${JAVA_HOME_17_X64:?The Ubuntu runner must provide Java 17}"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
mvn -version
log=$(mktemp "${RUNNER_TEMP:?}/gapmap-maven.XXXXXX")
trap 'rm -f -- "$log"' EXIT
reporter=$(dirname -- "${BASH_SOURCE[0]}")/maven-ci-report.py

run_suite() {
  local suite=$1 expected=$2 postgres_tests=$3 status=0
  shift 3
  printf 'Running %s (%s expected tests)\n' "$suite" "$expected"
  # A launch or model failure can occur before Maven's clean goal runs.
  rm -f -- target/surefire-reports/TEST-*.xml
  # Pass no inherited Spring, database, email, or Testcontainers Docker-host settings.
  env -i "HOME=$HOME" "PATH=$PATH" "JAVA_HOME=$JAVA_HOME" CI=true \
    TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1 \
    mvn -B -ntp -e -Dstyle.color=never "$@" clean test >"$log" 2>&1 || status=$?
  python3 "$reporter" "$log" "$status" "$expected" "$postgres_tests"
}

run_suite standard 80 0
run_suite postgres-tests 136 56 -Ppostgres-tests
