#!/usr/bin/env python3
"""Check the demo's Failsafe report from the repository root without logging its contents."""

import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as element_tree


CLASS = "org.example.ultitools.demo.DemoServerIT"
TARGET = Path("examples/demo-module/target")
BOOT_CLASS = "org.example.ultitools.demo.BootChecklistIT"
RUNS = TARGET / "ultitools-server" / CLASS
# The first line of ServerDiagnostic.EULA as used by UltiToolsServerExtension.
EULA = ("[ULTI-TEST-SERVER-001] What happened: Mojang EULA has not been "
        "explicitly accepted; skipping this class.")


def read_cases(class_name):
    report = TARGET / "failsafe-reports" / f"TEST-{class_name}.xml"
    # The report is a local file that this job's Maven run has just written.
    parser = element_tree.XMLParser()  # nosemgrep
    suite = element_tree.parse(report, parser=parser).getroot()  # nosemgrep
    cases = suite.findall("testcase")
    if (suite.tag != "testsuite" or suite.get("name") != class_name
            or any(case.get("classname") != class_name for case in cases)):
        raise ValueError

    counts = {"tests": len(cases), "failures": 0, "errors": 0, "skipped": 0}
    outcomes = []
    outcome_tags = {"failure": "failures", "error": "errors", "skipped": "skipped"}
    for case in cases:
        results = [child for child in case if child.tag in outcome_tags]
        if len(results) > 1:
            raise ValueError
        outcome = results[0] if results else None
        outcomes.append(outcome)
        if outcome is not None:
            counts[outcome_tags[outcome.tag]] += 1

    for key, expected in counts.items():
        raw = suite.get(key, "")
        if not re.fullmatch(r"[0-9]+", raw) or int(raw) != expected:
            raise ValueError
    return outcomes


def is_eula_skip(outcome):
    if outcome is None or outcome.tag != "skipped":
        return False
    # Failsafe 3.6.1 wraps the diagnostic in the exception text, not a message attribute.
    reason = outcome.get("message") or outcome.text or ""
    reason = reason.lstrip().removeprefix("org.opentest4j.TestAbortedException:")
    lines = reason.strip().splitlines()
    return bool(lines) and lines[0] == EULA


def read_timings():
    # The test kit creates a fresh run directory per class invocation. Require
    # a clean run rather than guessing which directory belongs to this report.
    runs = [entry for entry in RUNS.iterdir() if entry.name.startswith("run-") and entry.is_dir()]
    if len(runs) != 1:
        raise ValueError
    with (runs[0] / "results.jsonl").open(encoding="utf-8") as results:
        lifecycle = []
        for line in results:
            row = json.loads(line)
            if not isinstance(row, dict):
                raise ValueError
            if row.get("type") == "lifecycle":
                lifecycle.append(row)
    if len(lifecycle) != 1 or lifecycle[0].get("status") != "stopped":
        raise ValueError
    values = tuple(lifecycle[0].get(key) for key in ("startupMillis", "shutdownMillis"))
    if any(isinstance(value, bool) or not isinstance(value, int) or not 0 <= value < 2**63 for value in values):
        raise ValueError
    return values


def fail(message):
    print(f"DemoServerIT: {message}", file=sys.stderr)
    return 1


def main(args):
    if args not in (["ran"], ["skipped"]):
        return fail("Expected ran or skipped mode.")
    try:
        outcomes = read_cases(CLASS)
        if args == ["ran"] and read_cases(BOOT_CLASS) != [None, None, None]:
            return fail("Expected three passing BootChecklistIT tests without skips.")
    except (OSError, ValueError, element_tree.ParseError, LookupError, RecursionError):
        return fail("Missing, unreadable or invalid Failsafe report.")
    if not outcomes:
        return fail("No test cases in Failsafe report.")

    if args == ["skipped"]:
        if not all(is_eula_skip(outcome) for outcome in outcomes):
            return fail("Expected all tests to be skipped for missing EULA consent.")
        return 0
    if any(outcome is not None for outcome in outcomes):
        return fail("Expected all tests to pass without skips.")
    try:
        startup, shutdown = read_timings()
    except (OSError, ValueError, RecursionError):
        return fail("Missing, unreadable, ambiguous or invalid test kit timings.")
    print(startup, shutdown, sep="\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
