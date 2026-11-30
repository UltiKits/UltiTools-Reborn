"""Exercise check_testkit_integration_tests.py against temporary source trees and reports."""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "check_testkit_integration_tests.py"


def report_xml(class_name, tests, failures=0, errors=0, skipped=0):
    return (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        '<testsuite name="%s" tests="%d" failures="%d" errors="%d" skipped="%d" time="0.1">\n'
        "</testsuite>\n" % (class_name, tests, failures, errors, skipped)
    )


class CheckTestkitIntegrationTestsTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="testkit-its-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = self.root / "source"
        self.reports = self.root / "reports"
        self.source.mkdir()
        self.reports.mkdir()

    def add_source(self, class_name):
        path = self.source / (class_name.replace(".", "/") + ".java")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("class Placeholder {}\n", encoding="utf-8")

    def add_report(self, class_name, tests, failures=0, errors=0, skipped=0, subdir=None):
        directory = self.reports if subdir is None else self.reports / subdir
        directory.mkdir(parents=True, exist_ok=True)
        (directory / ("TEST-%s.xml" % class_name)).write_text(
            report_xml(class_name, tests, failures, errors, skipped), encoding="utf-8")

    def add_raw_report(self, name, text, subdir=None):
        directory = self.reports if subdir is None else self.reports / subdir
        directory.mkdir(parents=True, exist_ok=True)
        (directory / name).write_text(text, encoding="utf-8")

    def run_check(self, reports=None):
        return subprocess.run(
            [sys.executable, "-I", str(SCRIPT), "--source", str(self.source),
             "--reports", str(reports or self.reports)],
            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

    def assert_problem(self, result, *fragments):
        self.assertEqual(result.returncode, 1, result.stdout)
        for fragment in fragments:
            self.assertIn(fragment, result.stdout)

    def test_passing_example(self):
        self.add_source("com.example.SampleIT")
        self.add_source("com.example.FlagServerIT")
        self.add_report("com.example.SampleIT", tests=3)
        self.add_report("com.example.FlagServerIT", tests=2, skipped=2, subdir="bukkit")
        self.add_report("com.example.FlagServerIT", tests=2, skipped=2, subdir="paper")
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertIn("com.example.SampleIT tests=3 failures=0 errors=0 skipped=0 reports=.", result.stdout)

    def test_missing_non_server_class_report(self):
        self.add_source("com.example.SampleIT")
        self.add_source("com.example.OtherIT")
        self.add_report("com.example.OtherIT", tests=1)
        self.assert_problem(self.run_check(), "com.example.SampleIT", "no Failsafe report")

    def test_non_server_class_with_no_tests(self):
        self.add_source("com.example.SampleIT")
        self.add_report("com.example.SampleIT", tests=0)
        self.assert_problem(self.run_check(), "com.example.SampleIT", "no tests")

    def test_non_server_class_with_one_skipped(self):
        self.add_source("com.example.SampleIT")
        self.add_report("com.example.SampleIT", tests=2, skipped=1)
        self.assert_problem(self.run_check(), "com.example.SampleIT", "skipped 1 test")

    def test_non_server_class_with_a_failure(self):
        self.add_source("com.example.SampleIT")
        self.add_report("com.example.SampleIT", tests=2, failures=1)
        self.assert_problem(self.run_check(), "com.example.SampleIT", "failures=1")

    def test_server_class_skipped_as_a_whole_is_allowed(self):
        self.add_source("com.example.SampleIT")
        self.add_source("com.example.FlagServerIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_report("com.example.FlagServerIT", tests=2, skipped=2, subdir="bukkit")
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_server_class_partly_skipped(self):
        self.add_source("com.example.SampleIT")
        self.add_source("com.example.FlagServerIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_report("com.example.FlagServerIT", tests=2, skipped=1, subdir="bukkit")
        self.assert_problem(self.run_check(), "com.example.FlagServerIT", "partly skipped")

    def test_server_class_with_no_report(self):
        self.add_source("com.example.SampleIT")
        self.add_source("com.example.FlagServerIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.assert_problem(self.run_check(), "com.example.FlagServerIT", "no Failsafe report")

    def test_server_report_directly_in_the_reports_directory(self):
        self.add_source("com.example.SampleIT")
        self.add_source("com.example.FlagServerIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_report("com.example.FlagServerIT", tests=2, skipped=2)
        self.assert_problem(self.run_check(), "com.example.FlagServerIT",
                            "directly in the reports directory")

    def test_two_server_reports_in_different_subdirectories_are_allowed(self):
        self.add_source("com.example.SampleIT")
        self.add_source("com.example.FlagServerIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_report("com.example.FlagServerIT", tests=1, skipped=1, subdir="bukkit")
        self.add_report("com.example.FlagServerIT", tests=1, skipped=1, subdir="paper")
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_broken_xml_file(self):
        self.add_source("com.example.SampleIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_raw_report("TEST-broken.xml", "<testsuite name='x' tests='1'")
        self.assert_problem(self.run_check(), "TEST-broken.xml", "cannot parse")

    def test_unexpected_class(self):
        self.add_source("com.example.SampleIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_report("com.example.GhostIT", tests=1)
        self.assert_problem(self.run_check(), "com.example.GhostIT", "unexpected")

    def test_empty_source_directory(self):
        self.add_report("com.example.SampleIT", tests=1)
        self.assert_problem(self.run_check(), "no integration test class not ending with ServerIT")

    def test_missing_reports_directory(self):
        self.add_source("com.example.SampleIT")
        missing = self.root / "absent-reports"
        self.assert_problem(self.run_check(reports=missing), "directory not found")


if __name__ == "__main__":
    unittest.main()
