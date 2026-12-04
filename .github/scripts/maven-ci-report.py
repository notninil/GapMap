"""Print structured Maven and Surefire diagnostics without copying raw output."""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


COUNTERS = ("tests", "failures", "errors", "skipped")
PACKAGE = "com.csit321g1.thebackburners.gapmap."
JAVA_NAME = re.compile(r"[A-Za-z][A-Za-z0-9]{0,99}")
ANSI = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")
GOAL = re.compile(r"^\[INFO\]\s+--- ([a-z-]+):[^:\s]+:([A-Za-z-]+)\s")
STAGES = {
    ("clean", "clean"): "clean",
    ("resources", "resources"): "main resources",
    ("compiler", "compile"): "main compilation",
    ("build-helper", "add-test-source"): "PostgreSQL test source registration",
    ("resources", "testResources"): "test resources",
    ("compiler", "testCompile"): "test compilation",
    ("surefire", "test"): "Surefire test execution",
}
ERROR_TYPES = re.compile(
    r"(?:java\.|javax\.|jakarta\.|org\.(?:apache\.maven|springframework|"
    r"eclipse\.aether|junit|testcontainers|hibernate|flywaydb|postgresql)\.)"
    r"(?:[a-z][a-z0-9]*\.)*(?:[A-Z][A-Za-z0-9$]*)?(?:Exception|Error|Failure)"
)
CAUSE = re.compile(r"^(?:\[ERROR\]\s+)?Caused by:\s+([A-Za-z0-9.$]+)(?=[:\s]|$)")
TRANSFER_FAILURES = {
    "artifact not found": r"could not find artifact|was not found in",
    "repository request timed out": r"(?:connect|read|connection) timed out|read timeout",
    "repository hostname resolution failed": r"unknownhostexception|unknown host|name or service not known",
    "repository TLS certificate validation failed": r"pkix path|sslhandshakeexception",
}
HTTP_STATUS = re.compile(r"\b(?:status code|http status)\s*[:=]?\s*([45]\d\d)\b", re.I)
PUBLIC_ARTIFACT = re.compile(
    r"\b(?:org\.springframework\.boot:spring-boot(?:-[a-z-]+)?|"
    r"org\.apache\.maven\.plugins:maven-[a-z-]+-plugin|"
    r"org\.flywaydb:flyway-[a-z-]+|org\.postgresql:postgresql|"
    r"org\.testcontainers:testcontainers(?:-[a-z-]+)?)"
    r":(?:(?:jar|pom):)?\d{1,4}(?:\.\d{1,4}){1,3}\b"
)
SOURCE_LOCATION = re.compile(
    r"(src/(?:main|test|postgres-test)/java/com/csit321g1/thebackburners/gapmap/"
    r"(?:[A-Za-z0-9]+/)*[A-Za-z0-9]+\.java):\[(\d{1,6}),(\d{1,4})\]"
)
FAILURES = {
    "project model or POM validation": r"non-resolvable parent pom|building the effective model|"
    r"problems were encountered while processing the poms|projectbuildingexception|modelparseexception",
    "dependency or repository resolution": r"could not resolve dependencies|"
    r"failed to (?:collect dependencies|read artifact descriptor)|"
    r"could not (find|transfer) artifact|dependencyresolutionexception",
    "plugin resolution": r"plugin.{0,100}(could not be resolved|resolutionexception)|"
    r"no plugin found|pluginresolutionexception",
    "compilation": r"compilation (error|failure)|fatal error compiling|compiler.{0,40}:compile",
    "test initialization or fork startup": r"failed to load applicationcontext|"
    r"error creating bean|failed to start|forked (vm|process)|testengine.{0,60}(discover|fail)|"
    r"could not find a valid docker environment",
}
COMPILER_MESSAGES = {
    "missing symbol": "cannot find symbol",
    "missing package": "does not exist",
    "incompatible types": "incompatible types",
    "class file mismatch": "bad class file",
}


def failure_diagnostics(log):
    stage = "before a recognized Maven lifecycle goal (launcher, project model, or resolution)"
    categories, transfers, artifacts, exceptions, locations = set(), set(), set(), set(), set()
    try:
        with log.open(encoding="utf-8", errors="replace") as stream:
            for line in stream:
                line = ANSI.sub("", line)
                goal = GOAL.match(line)
                if goal:
                    stage = STAGES.get(goal.groups(), "another Maven lifecycle goal")
                line = line.lstrip()
                if not line.startswith(("[ERROR]", "Caused by:")):
                    continue
                detail = line.lower()
                categories.update(label for label, pattern in FAILURES.items() if re.search(pattern, detail))
                transfers.update(label for label, pattern in TRANSFER_FAILURES.items() if re.search(pattern, detail))
                if "artifact" in detail or "plugin" in detail:
                    artifacts.update(PUBLIC_ARTIFACT.findall(line))
                if status := HTTP_STATUS.search(line):
                    transfers.add(f"repository HTTP status {status.group(1)}")
                if (cause := CAUSE.match(line)) and ERROR_TYPES.fullmatch(cause.group(1)):
                    exceptions.add(cause.group(1))
                location = SOURCE_LOCATION.search(line.replace("\\", "/"))
                if location and len(locations) < 10:
                    path, row, column = location.groups()
                    kind = next((label for label, text in COMPILER_MESSAGES.items() if text in detail),
                                "compiler diagnostic")
                    locations.add((path, int(row), int(column), kind))
    except OSError:
        print("Maven diagnostic log is unavailable.")
    print(f"Last Maven stage: {stage}")
    for category in sorted(categories):
        print(f"Failure category: {category}")
    for transfer in sorted(transfers)[:10]:
        print(f"Resolution detail: {transfer}")
    for artifact in sorted(artifacts)[:10]:
        print(f"Public build dependency or plugin: {artifact}")
    for exception in sorted(exceptions)[:10]:
        print(f"Exception type: {exception}")
    for path, row, column, kind in sorted(locations):
        print(f"{path}:{row}:{column}: {kind}")
    print("Raw Maven output, exception messages, and credentials are excluded.")


def test_report(report_dir, expected, expected_postgres):
    counts = dict.fromkeys(COUNTERS, 0)
    postgres_tests = 0
    reports = sorted(report_dir.glob("TEST-*.xml"))
    valid = bool(reports)
    seen = set()
    if not reports:
        print("Missing Surefire XML reports in target/surefire-reports.")
    for index, path in enumerate(reports, 1):
        try:
            suite = ET.parse(path).getroot()
            name = suite.attrib["name"]
            cases = suite.findall("testcase")
            totals = {key: int(suite.attrib[key]) for key in COUNTERS}
            outcomes = {key: sum(case.find(tag) is not None for case in cases)
                        for key, tag in (("errors", "error"), ("failures", "failure"), ("skipped", "skipped"))}
            if (suite.tag != "testsuite" or name in seen or not name.startswith(PACKAGE)
                    or not all(JAVA_NAME.fullmatch(part) for part in name[len(PACKAGE):].split("."))
                    or totals != dict(tests=len(cases), **outcomes)):
                raise ValueError("unexpected Surefire XML structure")
        except (ET.ParseError, KeyError, ValueError, OSError):
            valid = False
            print(f"Malformed Surefire XML report #{index}.")
            continue
        seen.add(name)
        name = name.rsplit(".", 1)[-1]
        for key, value in totals.items():
            counts[key] += value
        if name == "PostgreSqlWorkflowTest":
            postgres_tests += totals["tests"]
        print(name, totals)
        for number, case in enumerate(cases, 1):
            for outcome in (*case.findall("failure"), *case.findall("error")):
                test = case.attrib.get("name", "")
                print(f"  Failed: {test if JAVA_NAME.fullmatch(test) else f'test case #{number}'}")
                exception = outcome.attrib.get("type", "")
                if ERROR_TYPES.fullmatch(exception):
                    print(f"    Exception type: {exception}")
    print("Totals:", counts)
    if postgres_tests != expected_postgres:
        print(f"Expected {expected_postgres} PostgreSQL tests, found {postgres_tests}.")
    return (valid and counts == dict(tests=expected, failures=0, errors=0, skipped=0)
            and postgres_tests == expected_postgres)


def main():
    log = Path(sys.argv[1])
    status, expected, expected_postgres = map(int, sys.argv[2:])
    passed = test_report(Path("target/surefire-reports"), expected, expected_postgres)
    if status or not passed:
        print(f"Maven exit status: {status}. Expected {expected} passing tests.")
        failure_diagnostics(log)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
