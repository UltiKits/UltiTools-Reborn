"""Negative controls for the three required aggregate checks."""
import contextlib
import io
import json
import os
import runpy
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from test_publish_workflows import SCRIPTS, WORKFLOWS, load_workflow, step_named


class Shards(unittest.TestCase):
    def setUp(self):
        self.script = runpy.run_path(str(SCRIPTS / "ci_shards.py"))

    def test_every_shard_result_required_even_on_docs(self):
        for group, count in self.script["SIZES"].items():
            needs = {f"{group}-{i}": {"result": "success"} for i in range(1, count + 1)}
            self.script["results"](group, needs)
            for job in needs:
                for status in ("failure", "skipped", "cancelled", None):
                    with self.subTest(job=job, status=status), self.assertRaises(ValueError):
                        self.script["results"](group, {**needs, job: {"result": status}})

    def test_missing_duplicate_and_absent_reports(self):
        for group in ("unit", "oldest"):
            with self.subTest(group=group):
                self.check_reports(group)

    def check_reports(self, group):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            names = ["AlphaTest", "BetaTest", "GammaTest", "FourthTest", "IsolatedTest"]
            for i, name in enumerate(names[:3], 1):
                folder = base / f"{group}-{i}"
                folder.mkdir()
                (folder / "expected.json").write_text(json.dumps(names))
                if group == "unit":
                    (folder / "jacoco.exec").write_bytes(b"example")
                (folder / "regular-surefire-reports").mkdir()
                (folder / "regular-surefire-reports" / f"TEST-{name}.xml").write_text(
                    f'<testsuite name="{name}" tests="1" errors="0" failures="0" skipped="0" time="1"/>')
            (base / f"{group}-1/regular-surefire-reports/TEST-FourthTest.xml").write_text(
                '<testsuite name="FourthTest" tests="2" errors="0" failures="0" skipped="1" time="1"/>')
            isolated = base / f"{group}-2/surefire-reports"
            isolated.mkdir()
            report = isolated / "TEST-IsolatedTest.xml"
            report.write_text('<testsuite name="IsolatedTest" tests="1" errors="0" failures="0" skipped="0" time="1"/>')
            verify = self.script["verify"]
            verify(group, base)
            extra = base / f"{group}-1/regular-surefire-reports/TEST-IsolatedTest.xml"
            extra.write_bytes(report.read_bytes())
            with self.assertRaisesRegex(ValueError, "IsolatedTest"):
                verify(group, base)
            extra.unlink()
            report.rename(isolated / "moved.xml")
            with self.assertRaisesRegex(ValueError, "isolated"):
                verify(group, base)
            (isolated / "moved.xml").rename(report)
            first = base / f"{group}-1/regular-surefire-reports/TEST-AlphaTest.xml"
            duplicate = base / f"{group}-2/regular-surefire-reports/TEST-AlphaTest.xml"
            duplicate.write_bytes(first.read_bytes())
            with self.assertRaisesRegex(ValueError, "AlphaTest"):
                verify(group, base)
            duplicate.unlink()
            original = first.read_bytes()
            first.unlink()
            with self.assertRaisesRegex(ValueError, "AlphaTest"):
                verify(group, base)
            first.write_bytes(original)
            (base / f"{group}-1").rename(base / "missing")
            with self.assertRaises((ValueError, FileNotFoundError)):
                verify(group, base)

    def test_deterministic_partition_uses_inventory_not_history(self):
        split = self.script["split"]
        items = list("abcdef")
        weights = {"a": 3, "gone": 500}
        groups = split(items, 3, weights)
        self.assertEqual(groups, split(reversed(items), 3, {"a": 3}))
        self.assertCountEqual([name for group in groups for name in group], items)
        self.assertTrue(all(groups))
        self.assertEqual(split(items, 3, {}, first_overhead=2), [["e"], list("acf"), list("bd")])

    def test_junit_launcher_follows_the_engine(self):
        pom = b"""<project><dependencies><dependency>
            <artifactId>junit-jupiter-engine</artifactId><version>6.9.7</version>
            </dependency></dependencies></project>"""
        with patch.object(Path, "read_bytes", return_value=pom):
            self.assertEqual(self.script["launcher_version"](), "6.9.7")
        jobs = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]
        build = step_named(jobs["unit-1"], "🧪 Build & Test with Coverage")["run"]
        self.assertIn("junit=$(python3 -I .github/scripts/ci_shards.py launcher-version)", build)
        self.assertIn('org.junit.platform:junit-platform-launcher:"$junit"', build)
        probe = step_named(jobs["unit-2"], "Check discovery rejects missing dependencies")
        self.assertEqual(probe["run"], "python3 -I .github/scripts/tests/discovery_probe.py")
        self.assertEqual(probe["if"], "steps.changes.outputs.build == 'true' && env.PART == '2'")

    def test_three_aggregates_fail_closed(self):
        jobs = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]
        for name, group in (("test", "unit"), ("demo-server", "paper"), ("release-tooling", "tooling")):
            job = jobs[name]
            parts = [f"{group}-{i}" for i in range(1, self.script["SIZES"][group] + 1)]
            others = [f"oldest-{i}" for i in range(1, self.script["SIZES"]["oldest"] + 1)] if group == "unit" else []
            self.assertEqual(job["needs"], ["queue", *parts, *others])
            self.assertIn("always() && !cancelled()", job["if"])
            check = step_named(job, "Require successful shards")
            self.assertEqual(check["env"], {"NEEDS": "${{ toJSON(needs) }}"})
            self.assertEqual(check["run"], f"python3 -I .github/scripts/ci_shards.py results {group}")
            self.assertNotIn("if", check)
            verify, = [step for step in job["steps"]
                       if step.get("run") == f"python3 -I .github/scripts/ci_shards.py verify {group}"]
            flag = "tooling" if group == "tooling" else "build"
            self.assertEqual(verify["if"], f"steps.changes.outputs.{flag} == 'true'")
            if group == "paper":
                self.assertEqual(verify["env"], check["env"])
            for i, part in enumerate(parts, 1):
                self.assertEqual(jobs[part]["env"], {"PART": str(i)})
                self.assertEqual(jobs[part]["steps"], jobs[parts[0]]["steps"])
                self.assertEqual(jobs[part]["if"], jobs["testkit"]["if"])
                self.assertEqual(jobs[part]["needs"], "queue")
                self.assertFalse(any("continue-on-error" in s for s in jobs[part]["steps"] + job["steps"]))

    def test_unit_tests_run_on_the_oldest_paper_with_java_21(self):
        jobs = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]
        for name, run in (("Require successful shards on the oldest Paper", "results oldest"),
                          ("Reconcile unit reports of the oldest Paper", "verify oldest")):
            self.assertEqual(step_named(jobs["test"], name)["run"], "python3 -I .github/scripts/ci_shards.py " + run)
        self.assertNotIn("if", step_named(jobs["test"], "Require successful shards on the oldest Paper"))
        for part in range(1, self.script["SIZES"]["oldest"] + 1):
            job = jobs[f"oldest-{part}"]
            self.assertEqual((job["env"], job["steps"]), ({"PART": str(part)}, jobs["oldest-1"]["steps"]))
            self.assertEqual(step_named(job, "Set up JDK 21")["with"]["java-version"], "21")
            builds = [line for step in job["steps"] for line in step.get("run", "").splitlines() if line.startswith("mvn ")]
            self.assertEqual(len(builds), 3)
            for line in builds:
                self.assertTrue(line.startswith("mvn -B -Pminimum-paper "), line)

    def test_every_supported_server_runs_and_old_ones_use_java_21(self):
        servers = self.script["SERVERS"]
        supported = list(servers["supported"]())
        self.assertEqual([name for name in servers["smoke_servers"]() if name not in servers["pinned"]()],
                         ["paper-" + game for game in supported[1:-1]])
        for server in servers["pinned"]().values():
            self.assertRegex(server, r"^https://[^#]+#sha256=[0-9a-f]{64}$")
        with patch.dict(os.environ, JAVA_HOME="new", JAVA_HOME_21_X64="old"):
            homes = {name: servers["java_home"](name) for name in ("paper-1.21.8", "paper-26.1.2", "leaf-26.3")}
        self.assertEqual(homes, {"paper-1.21.8": "old", "paper-26.1.2": "new", "leaf-26.3": "new"})

    def test_only_the_workers_of_the_oldest_server_change_the_server(self):
        with patch.dict(os.environ, JAVA_HOME="new", JAVA_HOME_21_X64="old"):
            chosen = {part: self.script["paper_options"](part) for part in range(1, 8)}
        game = next(iter(self.script["SERVERS"]["supported"]()))
        wanted = ["-Dultitools.test.paperServer=" + game, "-Dultitools.test.paperJava=old"]
        self.assertEqual(chosen, {1: [], 2: [], 3: wanted, 4: wanted, 5: wanted, 6: [], 7: []})

    def test_a_server_of_another_version_or_java_fails(self):
        check = self.script["SERVERS"]["check_version"]
        with tempfile.TemporaryDirectory() as temp:
            project = Path(temp)
            with self.assertRaisesRegex(ValueError, "0 server logs"):
                check("paper-1.21.1", project)
            log = project / "target/ultitools-server/SampleIT/run-1/console.log"
            log.parent.mkdir(parents=True)
            lines = ("[07:00:00 INFO]: [bootstrap] Running Java {} (OpenJDK 64-Bit Server VM)\n"
                     "[07:00:00 INFO]: Starting minecraft server version {}\n")
            log.write_text(lines.format(21, "1.21.1"))
            check("paper-1.21.1", project)
            # Another game version, the Java of the tests, and a log that names no Java.
            for text in (lines.format(21, "1.21.11"), lines.format(25, "1.21.1"), lines.format(21, "1.21.1").split("\n", 1)[1]):
                log.write_text(text)
                with self.assertRaisesRegex(ValueError, "console.log"):
                    check("paper-1.21.1", project)
            log.write_text(lines.format(25, "26.3"))
            check("leaf-26.3", project)

    def test_paper_report_directory_is_part_of_identity(self):
        executions = self.script["executions"]()
        needs = {}
        for i in range(1, 6):
            names = ["/".join(executions[key]) for key in self.script["paper_keys"](i)]
            if i in (1, 3):
                names.extend(self.script["demo_suites"]()[:None if i == 1 else -1])
            prefix = "" if i < 3 else self.script["SERVERS"]["oldest"]() + "/"
            needs[f"paper-{i}"] = {"outputs": {"record": json.dumps([(prefix + name, 1, 0) for name in names])}}
        rows = {}
        last = self.script["SIZES"]["paper"]
        for i in range(6, last + 1):
            names = self.script["SERVERS"]["expected"](self.script["SERVERS"]["smoke_servers"](i - 6))
            rows[i] = [(name, 1, 0) for name in names]
            needs[f"paper-{i}"] = {"outputs": {"record": json.dumps(rows[i])}}
        check = self.script["verify_paper"]
        check(needs)
        needs[f"paper-{last}"]["outputs"]["record"] = json.dumps(rows[last][:-1])
        with self.assertRaisesRegex(ValueError, "SmokeServerIT"):
            check(needs)
        needs[f"paper-{last}"]["outputs"]["record"] = json.dumps(rows[last])
        # Reports of the newest server do not stand in for the oldest one.
        oldest = needs["paper-4"]["outputs"]["record"]
        needs["paper-4"]["outputs"]["record"] = needs["paper-2"]["outputs"]["record"]
        with self.assertRaisesRegex(ValueError, self.script["SERVERS"]["oldest"]()):
            check(needs)
        needs["paper-4"]["outputs"]["record"] = oldest
        for job in needs.values():
            record = job["outputs"]["record"]
            job["outputs"]["record"] = record.replace("paper/", "bukkit/")
        with self.assertRaisesRegex(ValueError, "ExternalPluginServerIT"):
            check(needs)

    def test_tooling_reconciles_actual_test_ids_across_workers(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            names = ["a.first", "a.second", "b.third"]
            for i, selected in enumerate((names[:2], names[2:]), 1):
                folder = base / f"tooling-{i}"
                folder.mkdir()
                (folder / "tooling.json").write_text(json.dumps(dict(expected=names, actual=[(name, 1, 0) for name in selected])))
            verify = self.script["verify"]
            verify("tooling", base)
            path = base / "tooling-2/tooling.json"
            path.write_text(json.dumps(dict(expected=names, actual=[("a.first", 1, 0)])))
            with self.assertRaisesRegex(ValueError, "b.third"):
                verify("tooling", base)

    def test_tooling_records_cases_started_and_skips(self):
        class Sample(unittest.TestCase):
            def test_ok(self):
                self.assertTrue(self.id().endswith("test_ok"))

            @unittest.skip("fixture")
            def test_skipped(self):
                self.fail("must skip")

        suite = unittest.defaultTestLoader.loadTestsFromTestCase(Sample)
        with patch.object(unittest.defaultTestLoader, "discover", return_value=suite) as discover, \
                patch.object(Path, "write_text") as write, patch.object(Path, "mkdir"), contextlib.redirect_stderr(io.StringIO()):
            self.script["tooling"](1)
        discover.assert_called_once_with(".github/scripts/tests", pattern="test_*.py")
        record = json.loads(write.call_args.args[0])
        self.assertEqual(record["expected"], [row[0] for row in record["actual"]])
        self.assertEqual([row[1:] for row in record["actual"]], [[1, 0], [1, 1]])
