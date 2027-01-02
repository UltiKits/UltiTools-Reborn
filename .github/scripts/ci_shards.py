"""Balance current test inventories and reconcile independent execution evidence."""
import json
import os
import re
import runpy
import sys
import unittest
import xml.etree.ElementTree as element_tree
from collections import Counter
from pathlib import Path

# "oldest" runs the unit tests against the oldest supported Paper, with Java 21 and without coverage.
SIZES = {"unit": 3, "oldest": 3, "tooling": 2}
SCRIPTS = Path(__file__).resolve().parent
TIMES = SCRIPTS / "unit-times.json"
REPORTS = runpy.run_path(str(SCRIPTS / "check_testkit_integration_tests.py"))
SERVERS = runpy.run_path(str(SCRIPTS / "ci_servers.py"))
# Paper workers that share the full run on the newest server, and then on the oldest one, where every start takes longer.
# The rest test the others briefly.
NEWEST, OLDEST = 2, 3
FULL = NEWEST + OLDEST
# The first worker of each full run also tests the demo.
DEMO = (1, NEWEST + 1)
SIZES["paper"] = FULL + SERVERS["WORKERS"]
TARGET = Path("target")
SHARDS = TARGET / "shards"
PROBE = "com.ultikits.ultitools.ui.dialog.panel.PackListenerPaperProbe"


def split(items, count, weights, default=1, *, first_overhead=0):
    groups = [[] for _ in range(count)]
    totals = [first_overhead] + [0] * (count - 1)
    for item in sorted(items, key=lambda name: (-weights.get(name, default), name)):
        index = totals.index(min(totals))
        groups[index].append(item)
        totals[index] += weights.get(item, default)
    return groups


def results(group, needs):
    for part in range(1, SIZES[group] + 1):
        key = f"{group}-{part}"
        if needs.get(key, {}).get("result") != "success":
            raise ValueError(f"Missing or unsuccessful shard: {key}")


def reports(directory):
    problems = []
    entries = REPORTS["load_reports"](directory, problems)
    if problems:
        raise ValueError(problems)
    return entries


def refresh(directory):
    times = {name: float(seconds) for name, _, _, seconds in reports(directory)}
    slow = dict(sorted(times.items(), key=lambda pair: (-pair[1], pair[0]))[:100])
    rest = [seconds for name, seconds in times.items() if name not in slow]
    default = sum(rest) / len(rest) if rest else 1
    TIMES.write_text(json.dumps(dict(default=default, slow=slow), indent=2) + "\n")


def launcher_version():
    # JUnit 6 uses the same version for Jupiter and the Platform launcher.
    pom = element_tree.fromstring(Path("pom.xml").read_bytes(), parser=element_tree.XMLParser())  # nosemgrep
    version = pom.findtext("./{*}dependencies/{*}dependency[{*}artifactId='junit-jupiter-engine']/{*}version")
    if not version or not re.fullmatch(r"[0-9][a-zA-Z0-9.-]*", version):
        raise ValueError("Expected a literal JUnit engine version")
    return version


def select_unit(group_name, part):
    classes = json.loads((TARGET / "expected.json").read_text())
    history = json.loads(TIMES.read_text())
    # Worker 1 of the main run also spends about 35 seconds packaging and running verification checks.
    overhead = 35 if group_name == "unit" else 0
    group = split(classes, SIZES[group_name], history["slow"], history["default"], first_overhead=overhead)[part - 1]
    if not group:
        raise ValueError("Empty unit shard")
    print(",".join(group))


def cases(suite):
    if isinstance(suite, unittest.TestSuite):
        for child in suite:
            yield from cases(child)
    else:
        yield suite


class RecordingResult(unittest.TextTestResult):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.started = []

    def startTest(self, test):
        self.started.append(test.id())
        super().startTest(test)


def tooling(part):
    tests = list(cases(unittest.defaultTestLoader.discover(".github/scripts/tests", pattern="test_*.py")))
    modules = {test.__class__.__module__ for test in tests}
    weights = {"test_release_handoff": 215, "test_publish_workflows": 108, "test_testkit_backfill": 16}
    selected = split(modules, SIZES["tooling"], weights)[part - 1]
    suite = unittest.TestSuite(test for test in tests if test.__class__.__module__ in selected)
    result = unittest.TextTestRunner(verbosity=2, resultclass=RecordingResult).run(suite)
    if not result.wasSuccessful() or not result.started:
        raise ValueError("Tooling tests failed or empty")
    skipped = {test.id() for test, _ in result.skipped}
    record = dict(expected=sorted(test.id() for test in tests), actual=[(name, 1, int(name in skipped)) for name in result.started])
    TARGET.mkdir(exist_ok=True)
    (TARGET / "tooling.json").write_text(json.dumps(record))


def executions():
    # Only the checked-out POM supplies execution IDs. Never take Maven options from an event.
    pom = element_tree.fromstring(Path("testkit/pom.xml").read_bytes(), parser=element_tree.XMLParser())  # nosemgrep
    entries = {}
    for execution in pom.findall(".//{*}plugin[{*}artifactId='maven-failsafe-plugin']/{*}executions/{*}execution"):
        key = execution.findtext("{*}id")
        if key == "default":
            continue
        if not re.fullmatch("[a-z0-9-]+", key):
            raise ValueError("Unexpected Failsafe execution")
        config = execution.find("{*}configuration")
        directory = Path(config.findtext("{*}reportsDirectory")).name
        suite = Path(config.findtext("{*}includes/{*}include")).stem
        entries[key] = (directory, "com.ultikits.ultitools.testkit.server." + suite)
    return entries


def paper_keys(part):
    if part > FULL:
        return []
    entries = executions()
    weights = {"restart-plugin": 134, "restart-module": 57, "player-holds": 59, "test-player": 36, "in-plugins": 75, "demo": 80}
    first, count = (1, NEWEST) if part <= NEWEST else (NEWEST + 1, OLDEST)
    groups = split([*entries, "demo"], count, weights, 23)
    groups.sort(key=lambda group: "demo" not in group)
    return [key for key in entries if key in groups[part - first]]


def paper_options(part):
    if part <= NEWEST or part > FULL:
        return []
    oldest = SERVERS["oldest"]()
    return SERVERS["options"](oldest, oldest.removeprefix("paper-"))


def paper_record(part):
    if part > FULL:
        servers = SERVERS["smoke_servers"](part - FULL - 1)
        publish(SERVERS["expected"](servers), [row for name in servers for row in SERVERS["rows"](name)])
        return
    entries = executions()
    required = [entries[key] for key in paper_keys(part)]
    actual = reports(Path("testkit/target/failsafe-reports"))
    problems = []
    REPORTS["check_required_executions"](required, actual, problems)
    if problems:
        raise ValueError(problems)
    record = [(folder + "/" + name, counts["tests"], counts["skipped"]) for name, folder, counts, _ in actual]
    expected = ["/".join(pair) for pair in required]
    demo = Path("examples/demo-module")
    if part in DEMO:
        # Only the newest server runs the listener probe.
        for directory in [demo / "target/failsafe-reports"] + [TARGET / "surefire-reports"] * (part == 1):
            record.extend((name, counts["tests"], counts["skipped"]) for name, _, counts, _ in reports(directory))
        expected.extend(demo_suites() if part == 1 else demo_suites()[:-1])
    if part > NEWEST:
        oldest = SERVERS["oldest"]()
        SERVERS["check_version"](oldest, Path("testkit"), *[demo] * (part in DEMO))
        expected = [f"{oldest}/{name}" for name in expected]
        record = [(f"{oldest}/{name}", tests, skipped) for name, tests, skipped in record]
    publish(expected, record)


def publish(expected, record):
    reconcile(expected, record)
    print(json.dumps(record))
    with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
        print("record=" + json.dumps(record), file=output)


def reconcile(expected, actual):
    wanted = Counter(expected)
    found = Counter(name for name, _, _ in actual)
    if not wanted or max(wanted.values()) != 1 or found != wanted:
        raise ValueError(f"Missing: {wanted - found}, extra: {found - wanted}, duplicate inventory: {wanted - Counter(set(wanted))}")
    for name, tests, skipped in actual:
        if not 0 <= skipped <= tests or not tests:
            raise ValueError(f"Invalid totals for {name}")
    print(f"Suites: {len(found)}, tests: {sum(row[1] for row in actual)}, skipped: {sum(row[2] for row in actual)}")


def verify(group, base=SHARDS):
    expected = None
    actual = []
    for part in range(1, SIZES[group] + 1):
        folder = base / f"{group}-{part}"
        if group != "tooling":
            inventory = json.loads((folder / "expected.json").read_text())
            if group == "unit" and not (folder / "jacoco.exec").stat().st_size:
                raise ValueError(f"No coverage for {folder}")
            rows = unit_rows(folder / "regular-surefire-reports")
        else:
            record = json.loads((folder / "tooling.json").read_text())
            inventory, rows = record["expected"], record["actual"]
        if not rows or (expected is not None and inventory != expected):
            raise ValueError(f"Empty reports or inconsistent inventory: {folder}")
        expected = inventory
        actual.extend(rows)
    if group != "tooling":
        isolated = unit_rows(base / f"{group}-2/surefire-reports")
        if not isolated:
            raise ValueError("Empty isolated reports")
        actual.extend(isolated)
    reconcile(expected, actual)


def unit_rows(directory):
    rows = []
    for name, _, counts, _ in reports(directory):
        if counts["errors"] or counts["failures"]:
            raise ValueError(f"Failed suite: {name}")
        rows.append((name, counts["tests"], counts["skipped"]))
    return rows


def demo_suites():
    return [*REPORTS["expected_classes"](Path("examples/demo-module/src/test/java")), PROBE]


def verify_paper(needs):
    expected = ["/".join(pair) for pair in executions().values()]
    expected.extend(demo_suites()[:-1])
    expected.extend([SERVERS["oldest"]() + "/" + name for name in expected])
    expected.append(PROBE)
    expected.extend(SERVERS["expected"]())
    actual = []
    for part in range(1, SIZES["paper"] + 1):
        rows = json.loads(needs[f"paper-{part}"]["outputs"]["record"])
        if not rows:
            raise ValueError("Missing Paper reports")
        actual.extend(rows)
    reconcile(expected, actual)


def main(args):
    part = int(os.environ.get("PART", "0"))
    if args[0] == "results":
        results(args[1], json.loads(os.environ["NEEDS"]))
    elif args[0] == "refresh":
        refresh(Path(args[1]))
    elif args == ["launcher-version"]:
        print(launcher_version())
    elif args[0] in ("unit", "oldest"):
        select_unit(args[0], part)
    elif args[0] == "tooling":
        tooling(part)
    elif args[0] == "goals":
        print(" ".join(f"failsafe:{goal}@{key}" for key in paper_keys(part) for goal in ("integration-test", "verify")))
    elif args[0] == "smoke":
        sys.exit(SERVERS["run"](args[1], part - FULL - 1))
    elif args == ["options"]:
        print(" ".join(paper_options(part)))
    elif args[0] == "paper":
        paper_record(part)
    elif args == ["verify", "paper"]:
        verify_paper(json.loads(os.environ["NEEDS"]))
    elif args in (["verify", "unit"], ["verify", "oldest"]):
        verify(args[1])
    elif args == ["verify", "tooling"]:
        verify("tooling")
    else:
        raise ValueError(args)


if __name__ == "__main__":
    main(sys.argv[1:])
