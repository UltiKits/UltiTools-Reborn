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
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            names = ["AlphaTest", "BetaTest", "GammaTest", "FourthTest", "IsolatedTest"]
            for i, name in enumerate(names[:3], 1):
                folder = base / f"unit-{i}"
                folder.mkdir()
                (folder / "expected.json").write_text(json.dumps(names))
                (folder / "jacoco.exec").write_bytes(b"example")
                (folder / "regular-surefire-reports").mkdir()
                (folder / "regular-surefire-reports" / f"TEST-{name}.xml").write_text(
                    f'<testsuite name="{name}" tests="1" errors="0" failures="0" skipped="0" time="1"/>')
            (base / "unit-1/regular-surefire-reports/TEST-FourthTest.xml").write_text(
                '<testsuite name="FourthTest" tests="2" errors="0" failures="0" skipped="1" time="1"/>')
            isolated = base / "unit-2/surefire-reports"
            isolated.mkdir()
            report = isolated / "TEST-IsolatedTest.xml"
            report.write_text('<testsuite name="IsolatedTest" tests="1" errors="0" failures="0" skipped="0" time="1"/>')
            verify = self.script["verify"]
            verify("unit", base)
            extra = base / "unit-1/regular-surefire-reports/TEST-IsolatedTest.xml"
            extra.write_bytes(report.read_bytes())
            with self.assertRaisesRegex(ValueError, "IsolatedTest"):
                verify("unit", base)
            extra.unlink()
            report.rename(isolated / "moved.xml")
            with self.assertRaisesRegex(ValueError, "isolated"):
                verify("unit", base)
            (isolated / "moved.xml").rename(report)
            first = base / "unit-1/regular-surefire-reports/TEST-AlphaTest.xml"
            duplicate = base / "unit-2/regular-surefire-reports/TEST-AlphaTest.xml"
            duplicate.write_bytes(first.read_bytes())
            with self.assertRaisesRegex(ValueError, "AlphaTest"):
                verify("unit", base)
            duplicate.unlink()
            original = first.read_bytes()
            first.unlink()
            with self.assertRaisesRegex(ValueError, "AlphaTest"):
                verify("unit", base)
            first.write_bytes(original)
            (base / "unit-1").rename(base / "missing")
            with self.assertRaises((ValueError, FileNotFoundError)):
                verify("unit", base)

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
            self.assertEqual(job["needs"], ["queue", *parts])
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

    def test_paper_report_directory_is_part_of_identity(self):
        executions = self.script["executions"]()
        needs = {}
        for i in (1, 2):
            names = ["/".join(executions[key]) for key in self.script["paper_keys"](i)]
            if i == 1:
                names.extend(self.script["demo_suites"]())
            needs[f"paper-{i}"] = {"outputs": {"record": json.dumps([(name, 1, 0) for name in names])}}
        servers = [(name, 1, 0) for name in self.script["SERVERS"]["expected"]()]
        needs["paper-3"] = {"outputs": {"record": json.dumps(servers)}}
        check = self.script["verify_paper"]
        check(needs)
        needs["paper-3"]["outputs"]["record"] = json.dumps(servers[:-1])
        with self.assertRaisesRegex(ValueError, "SmokeServerIT"):
            check(needs)
        needs["paper-3"]["outputs"]["record"] = json.dumps(servers)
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
