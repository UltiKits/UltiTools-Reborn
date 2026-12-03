#!/usr/bin/env python3
"""Fail when a root project or test kit integration test class did not run as required.

Expected classes come only from the source tree: every ``*IT.java`` file below
``--source``.  Results come only from the Failsafe XML reports below
``--reports``.  A class not ending with ``ServerIT`` must run in at least one
report with tests > 0 and no failures, errors or skips.  A class ending with
``ServerIT`` starts a real server: it must run in at least one report under its
own execution subdirectory with tests > 0 and no failures or errors, and it may
be skipped only as a whole (``skipped`` is 0 or equal to ``tests``).

With ``--require-executed``, check only the named report directory/class pairs.
Each pair must have at least one executed test and no failures or errors.

Name every integration test ``*IT``, or ``*ServerIT`` if it starts a real server.
Do not use that ending for abstract classes or helpers. Other names are not tracked.
Run this check after ``mvn clean verify``; reports left by an earlier build are read as current.
"""
import argparse
import sys
import xml.etree.ElementTree as element_tree
from pathlib import Path

SERVER_SUFFIX = "ServerIT"


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.ArgumentDefaultsHelpFormatter)
    parser.add_argument("--source", default="testkit/src/test/java",
                        help="integration test source root (use src/test/java for the root project)")
    parser.add_argument("--reports", default="testkit/target/failsafe-reports",
                        help="Failsafe XML report root (use target/failsafe-reports for the root project)")
    parser.add_argument("--require-executed", action="append", nargs=2, metavar=("SUBDIR", "CLASS"),
                        help="require a non-skipped test for CLASS in this report subdirectory; ignores --source")
    return parser.parse_args(argv)


def local_name(element):
    return element.tag.rsplit("}", 1)[-1]


def expected_classes(source):
    classes = []
    if source.is_dir():
        for path in sorted(source.rglob("*.java")):
            if path.name.endswith("IT.java"):
                classes.append(path.relative_to(source).with_suffix("").as_posix().replace("/", "."))
    return classes


def read_counts(element):
    counts = {}
    for name in ("tests", "failures", "errors", "skipped"):
        raw = element.get(name)
        if raw is None:
            raise ValueError("testsuite has no %s attribute" % name)
        try:
            counts[name] = int(raw)
        except ValueError:
            raise ValueError("testsuite %s attribute is not an integer: %r" % (name, raw))
    return counts


def load_reports(reports, problems):
    entries = []
    if not reports.is_dir():
        problems.append("reports: directory not found: %s" % reports)
        return entries
    for path in sorted(reports.rglob("TEST-*.xml")):
        relative = path.parent.relative_to(reports).as_posix() or "."
        try:
            data = path.read_bytes()
            if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
                raise element_tree.ParseError("DOCTYPE and ENTITY declarations are not Failsafe reports")
            # Failsafe wrote these reports in the same job.
            parser = element_tree.XMLParser()  # nosemgrep
            parser.feed(data)
            root = parser.close()
        except element_tree.ParseError as error:
            problems.append("%s: cannot parse the report (%s)" % (path, error))
            continue
        except OSError as error:
            problems.append("%s: cannot read the report (%s)" % (path, error))
            continue
        if local_name(root) != "testsuite":
            problems.append("%s: root element is <%s>, not <testsuite>" % (path, local_name(root)))
            continue
        name = root.get("name")
        if not name:
            problems.append("%s: testsuite has no name attribute" % path)
            continue
        try:
            counts = read_counts(root)
        except ValueError as error:
            problems.append("%s (%s): %s" % (path, name, error))
            continue
        entries.append((name, relative, counts, root.get("time", "unknown")))
    return entries


def check_report(name, subdir, counts, time, problems):
    print("%s tests=%d failures=%d errors=%d skipped=%d reports=%s time=%ss"
          % (name, counts["tests"], counts["failures"], counts["errors"],
             counts["skipped"], subdir, time))
    if counts["failures"] or counts["errors"]:
        problems.append("%s: report %s has failures=%d errors=%d"
                        % (name, subdir, counts["failures"], counts["errors"]))


def check_required_executions(required, entries, problems):
    for subdir, name in required:
        matches = [(counts, time) for suite, relative, counts, time in entries
                   if suite == name and relative == subdir]
        if not matches:
            problems.append("%s: no Failsafe report found in %s" % (name, subdir))
        for counts, time in matches:
            check_report(name, subdir, counts, time, problems)
            if not 0 <= counts["skipped"] < counts["tests"]:
                problems.append("%s: report %s has no executed tests" % (name, subdir))


def check_all_classes(source, entries, problems):
    expected = expected_classes(source)
    if not any(not name.endswith(SERVER_SUFFIX) for name in expected):
        problems.append("source: no integration test class not ending with %s was found under %s"
                        % (SERVER_SUFFIX, source))

    by_class = {name: [] for name in expected}
    for name, relative, counts, time in entries:
        if name in by_class:
            by_class[name].append((relative, counts, time))
        else:
            problems.append("%s: unexpected report: no matching *IT.java file under the source root" % name)

    for name in expected:
        is_server = name.endswith(SERVER_SUFFIX)
        class_entries = by_class[name]
        if not class_entries:
            print("%s no report" % name)
            problems.append("%s: no Failsafe report found" % name)
            continue
        for relative, counts, time in class_entries:
            check_report(name, relative, counts, time, problems)
            if counts["tests"] <= 0:
                problems.append("%s: report %s has no tests" % (name, relative))
            if is_server:
                if relative == ".":
                    problems.append("%s: report is directly in the reports directory; "
                                    "a real-server test must run in its own execution subdirectory" % name)
                if counts["skipped"] not in (0, counts["tests"]):
                    problems.append("%s: report %s is partly skipped (skipped=%d of tests=%d)"
                                    % (name, relative, counts["skipped"], counts["tests"]))
            elif counts["skipped"]:
                problems.append("%s: report %s skipped %d test(s)"
                                % (name, relative, counts["skipped"]))


def main(argv=None):
    args = parse_args(argv)
    problems = []
    entries = load_reports(Path(args.reports), problems)
    if args.require_executed:
        check_required_executions(args.require_executed, entries, problems)
    else:
        check_all_classes(Path(args.source), entries, problems)
    for problem in problems:
        print("PROBLEM %s" % problem)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
