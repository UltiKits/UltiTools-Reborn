"""Exercise the checker CLI with synthetic Failsafe and test-kit reports only."""

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as element_tree


SCRIPT = Path(__file__).resolve().parents[1] / "check_demo_server.py"
CLASS = "org.example.ultitools.demo.DemoServerIT"
BOOT = "org.example.ultitools.demo.BootChecklistIT"
EULA = ("[ULTI-TEST-SERVER-001] What happened: Mojang EULA has not been "
        "explicitly accepted; skipping this class.")
PRIVATE = "made-up-private-report-marker"


class CheckDemoServerTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        target = self.root / "examples/demo-module/target"
        self.report = target / "failsafe-reports" / f"TEST-{CLASS}.xml"
        self.report.parent.mkdir(parents=True)
        self.timing = target / "ultitools-server" / CLASS / "run-synthetic" / "results.jsonl"
        self.boot_report = self.report.with_name(f"TEST-{BOOT}.xml")
        self.write_boot(None, None, None)
        self.write_timing()

    def write_timing(self, **changes):
        row = dict(type="lifecycle", status="stopped", startupMillis=123, shutdownMillis=45,
                   id="[class:org.example.ultitools.demo.DemoServerIT]", displayName=PRIVATE)
        row.update(changes)
        self.timing.parent.mkdir(parents=True, exist_ok=True)
        self.timing.write_text(json.dumps(dict(type="test", status="passed", displayName=PRIVATE))
                               + "\n" + json.dumps(row) + "\n", encoding="utf-8")

    def write_report(self, *outcomes, suite_class=CLASS, case_class=CLASS, reason=EULA, path=None, **counts):
        attributes = dict(name=suite_class, tests=len(outcomes), failures=outcomes.count("failure"),
                          errors=outcomes.count("error"), skipped=outcomes.count("skipped"))
        attributes.update(counts)
        root = element_tree.Element("testsuite", {key: str(value) for key, value in attributes.items()})
        for index, outcome in enumerate(outcomes):
            case = element_tree.SubElement(root, "testcase", name=f"case{index}", classname=case_class)
            if outcome == "skipped":
                # Observed Failsafe 3.6.1 class-abort shape: full diagnostic in element text.
                element_tree.SubElement(case, outcome, type="org.opentest4j.TestAbortedException").text = (
                    f"org.opentest4j.TestAbortedException: \n{reason}\n"
                    "How to fix: use the test-kit instructions.\n\tat synthetic.Frame\n")
            elif outcome:
                element_tree.SubElement(case, outcome, message=PRIVATE).text = PRIVATE
            element_tree.SubElement(case, "system-out").text = PRIVATE
            element_tree.SubElement(case, "system-err").text = PRIVATE
        element_tree.ElementTree(root).write(path or self.report, encoding="utf-8", xml_declaration=True)

    def write_boot(self, *outcomes):
        self.write_report(*outcomes, suite_class=BOOT, case_class=BOOT, path=self.boot_report)

    def check(self, *args):
        return subprocess.run([sys.executable, "-I", str(SCRIPT), *args], cwd=self.root,
                              capture_output=True, text=True, check=False)

    def assert_rejected(self, *args):
        result = self.check(*args)
        self.assertEqual(result.returncode, 1, result)
        self.assertEqual(result.stdout, "")
        self.assertRegex(result.stderr, r"\ADemoServerIT: [A-Za-z ,.-]+\n\Z")
        self.assertNotIn(PRIVATE, result.stderr)

    def test_ran_accepts_all_passed_and_prints_only_milliseconds(self):
        self.write_report(None, None)
        result = self.check("ran")
        self.assertEqual((result.returncode, result.stdout, result.stderr), (0, "123\n45\n", ""))

    def test_skipped_accepts_eula_class_abort(self):
        self.write_report("skipped")
        self.timing.unlink()  # Skipped mode does not need the timing file.
        result = self.check("skipped")
        self.assertEqual((result.returncode, result.stdout, result.stderr), (0, "", ""))

    def test_missing_report_is_rejected(self):
        for mode in ("ran", "skipped"):
            with self.subTest(mode=mode):
                self.assert_rejected(mode)

    def test_broken_and_unreadable_reports_are_rejected(self):
        self.report.write_text(f"<testsuite {PRIVATE}", encoding="utf-8")
        self.assert_rejected("ran")
        self.report.unlink()
        self.report.mkdir()  # Cannot be read as an XML file, even under root.
        self.assert_rejected("ran")

    def test_no_tests_is_rejected(self):
        self.write_report()
        self.assert_rejected("ran")
        self.assert_rejected("skipped")

    def test_ran_rejects_skipped_test(self):
        self.write_report(None, "skipped")
        self.assert_rejected("ran")

    def test_ran_requires_three_passing_boot_checklist_cases(self):
        self.write_report(None)
        for outcomes in ((None, None, "skipped"), (None, None), (None, None, "failure")):
            with self.subTest(outcomes=outcomes):
                self.write_boot(*outcomes)
                self.assert_rejected("ran")
        self.boot_report.unlink()
        self.assert_rejected("ran")

    def test_ran_rejects_failure_without_echoing_report(self):
        self.write_report("failure")
        self.assert_rejected("ran")

    def test_ran_rejects_error(self):
        self.write_report("error")
        self.assert_rejected("ran")

    def test_wrong_class_is_rejected(self):
        for attributes in ({"suite_class": "other.DemoServerIT"}, {"case_class": "other.DemoServerIT"}):
            with self.subTest(attributes=attributes):
                self.write_report(None, **attributes)
                self.assert_rejected("ran")
        self.report.rename(self.report.with_name("TEST-other.DemoServerIT.xml"))
        self.assert_rejected("ran")

    def test_skipped_rejects_another_reason_even_with_eula_in_system_out(self):
        self.write_report("skipped", reason=f"JUnit disabled: {PRIVATE}")
        tree = element_tree.parse(self.report, parser=element_tree.XMLParser())  # nosemgrep
        tree.find("testcase/system-out").text = EULA
        tree.write(self.report, encoding="utf-8")
        self.assert_rejected("skipped")

    def test_skipped_rejects_a_test_that_ran(self):
        self.write_report(None)
        self.assert_rejected("skipped")
        self.write_report("skipped", None)
        self.assert_rejected("skipped")

    def test_inconsistent_or_invalid_counts_are_rejected(self):
        for counts in ({"skipped": 0}, {"tests": 2}, {"tests": PRIVATE}, {"failures": -1}):
            with self.subTest(counts=counts):
                self.write_report("skipped", **counts)
                self.assert_rejected("skipped")

    def test_ran_requires_timing_file(self):
        self.write_report(None)
        self.timing.unlink()
        self.assert_rejected("ran")

    def test_ran_rejects_ambiguous_timing_runs(self):
        self.write_report(None)
        other_run = self.timing.parent.with_name("run-other")
        other_run.mkdir()
        (other_run / self.timing.name).write_bytes(self.timing.read_bytes())
        self.assert_rejected("ran")

    def test_ran_rejects_invalid_timing(self):
        self.write_report(None)
        for changes in ({"shutdownMillis": None}, {"startupMillis": PRIVATE}, {"startupMillis": True},
                        {"startupMillis": -1}, {"status": "failed"}, {"type": "test"}):
            with self.subTest(changes=changes):
                self.write_timing(**changes)
                self.assert_rejected("ran")
        self.timing.write_text(f"{{{PRIVATE}", encoding="utf-8")
        self.assert_rejected("ran")

    def test_invalid_mode_is_not_echoed(self):
        self.assert_rejected(PRIVATE)
        self.assert_rejected()
        self.assert_rejected("ran", PRIVATE)


if __name__ == "__main__":
    unittest.main()
