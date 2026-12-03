"""Exercise check_testkit_integration_tests.py against temporary source trees and reports."""
import runpy
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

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

    def run_check(self, reports=None, *, options=()):
        return subprocess.run(
            [sys.executable, "-I", str(SCRIPT), "--source", str(self.source),
             "--reports", str(reports or self.reports), *options],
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

    def test_only_exact_it_suffix_is_tracked(self):
        self.add_source("SampleIT")
        self.add_source("SampleT")
        self.add_source("ITHelper")
        self.add_report("SampleIT", tests=1)
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_only_server_sources_are_not_enough(self):
        self.add_source("SampleServerIT")
        self.add_report("SampleServerIT", tests=1, subdir="paper")
        self.assert_problem(self.run_check(), "no integration test class not ending with ServerIT")

    def test_report_at_arbitrary_depth(self):
        self.add_source("SampleIT")
        self.add_report("SampleIT", tests=1, subdir="execution/nested")
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertIn("reports=execution/nested", result.stdout)

    def test_ignores_other_xml_files(self):
        self.add_source("SampleIT")
        self.add_report("SampleIT", tests=1)
        self.add_raw_report("failsafe-summary.xml", "<failsafe-summary/>")
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_report_identity_comes_from_suite_name(self):
        self.add_source("SampleIT")
        self.add_raw_report("TEST-alias.xml", report_xml("SampleIT", 1))
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_missing_or_invalid_count_is_reported(self):
        self.add_source("SampleIT")
        for attr in ("tests", "failures", "errors", "skipped"):
            original = ' %s="%d"' % (attr, int(attr == "tests"))
            for replacement, reason in (("", "no %s attribute" % attr),
                                        (' %s="unknown"' % attr, "%s attribute is not an integer" % attr)):
                with self.subTest(attribute=attr, replacement=replacement):
                    xml = report_xml("SampleIT", 1).replace(original, replacement)
                    self.add_raw_report("TEST-SampleIT.xml", xml)
                    self.assert_problem(self.run_check(), "TEST-SampleIT.xml", reason)

    def test_missing_suite_name_is_reported(self):
        self.add_source("SampleIT")
        self.add_raw_report("TEST-SampleIT.xml", report_xml("SampleIT", 1).replace(' name="SampleIT"', ""))
        self.assert_problem(self.run_check(), "TEST-SampleIT.xml", "no name attribute")

    def test_wrong_root_is_reported(self):
        self.add_source("SampleIT")
        self.add_raw_report("TEST-SampleIT.xml", report_xml("SampleIT", 1).replace("testsuite", "other"))
        self.assert_problem(self.run_check(), "TEST-SampleIT.xml", "root element is <other>, not <testsuite>")

    def test_unreadable_report_is_diagnosed_separately(self):
        self.add_report("SampleIT", tests=1)
        load = runpy.run_path(str(SCRIPT))["load_reports"]
        problems = []
        with patch.object(Path, "read_bytes", side_effect=OSError("read refused")):
            self.assertEqual(load(self.reports, problems), [])
        self.assertEqual(problems, ["%s: cannot read the report (read refused)" % (self.reports / "TEST-SampleIT.xml")])

    def test_errors_alone_fail_a_non_server_report(self):
        self.add_source("SampleIT")
        self.add_report("SampleIT", tests=1, errors=1)
        self.assert_problem(self.run_check(), "PROBLEM SampleIT: report . has failures=0 errors=1")

    def test_wholly_skipped_non_server_report_fails(self):
        self.add_source("SampleIT")
        self.add_report("SampleIT", tests=2, skipped=2)
        self.assert_problem(self.run_check(), "PROBLEM SampleIT: report . skipped 2")

    def test_every_server_execution_is_checked(self):
        self.add_source("SampleIT")
        self.add_report("SampleIT", tests=1)
        self.add_source("FlagServerIT")
        for bad, good in (("bukkit", "paper"), ("paper", "bukkit")):
            with self.subTest(failing_execution=bad):
                self.add_report("FlagServerIT", tests=1, subdir=good)
                self.add_report("FlagServerIT", tests=1, failures=1, subdir=bad)
                self.assert_problem(self.run_check(), "PROBLEM FlagServerIT: report %s has failures=1" % bad)

    def test_server_report_with_no_tests_fails(self):
        self.add_source("SampleIT")
        self.add_report("SampleIT", tests=1)
        self.add_source("FlagServerIT")
        self.add_report("FlagServerIT", tests=0, subdir="paper")
        self.assert_problem(self.run_check(), "PROBLEM FlagServerIT: report paper has no tests")

    def test_server_report_with_no_skips_passes(self):
        self.add_source("SampleIT")
        self.add_report("SampleIT", tests=1)
        self.add_source("FlagServerIT")
        self.add_report("FlagServerIT", tests=1, subdir="paper")
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stdout)

    def test_required_server_reports_reject_missing_or_all_skipped_execution(self):
        external = "com.example.ExternalPluginServerIT"
        additional = "com.example.AdditionalPluginServerIT"
        options = ("--require-executed", "bukkit", external,
                   "--require-executed", "paper", external,
                   "--require-executed", "also-install-plugin", additional)
        self.add_report(external, tests=1, subdir="bukkit")
        self.add_report(external, tests=1, skipped=1, subdir="paper")
        self.assert_problem(self.run_check(options=options),
                            external, "paper has no executed tests",
                            additional, "no Failsafe report found in also-install-plugin")

    def test_required_server_reports_accept_executed_tests(self):
        server = "com.example.ExternalPluginServerIT"
        self.add_report(server, tests=1, subdir="paper")
        result = self.run_check(options=("--require-executed", "paper", server))
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertIn("tests=1 failures=0 errors=0 skipped=0 reports=paper time=0.1s", result.stdout)

    def test_required_server_report_with_zero_tests_fails(self):
        server = "com.example.ExternalPluginServerIT"
        self.add_report(server, tests=0, subdir="paper")
        result = self.run_check(options=("--require-executed", "paper", server))
        self.assert_problem(result, "PROBLEM %s: report paper has no executed tests" % server)

    def test_required_server_report_with_failure_or_error_fails(self):
        server = "com.example.ExternalPluginServerIT"
        for failures, errors in ((1, 0), (0, 1)):
            with self.subTest(failures=failures, errors=errors):
                self.add_report(server, tests=1, failures=failures, errors=errors, subdir="paper")
                result = self.run_check(options=("--require-executed", "paper", server))
                self.assert_problem(result, "PROBLEM %s: report paper has failures=%d errors=%d"
                                    % (server, failures, errors))

    def test_help_explains_that_required_execution_ignores_source(self):
        result = self.run_check(options=("--help",))
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertIn("ignores --source", " ".join(result.stdout.split()))

    def test_all_problems_are_printed(self):
        self.add_source("EmptyIT")
        self.add_source("MissingIT")
        self.add_report("EmptyIT", tests=0)
        self.assert_problem(self.run_check(), "PROBLEM EmptyIT: report . has no tests",
                            "PROBLEM MissingIT: no Failsafe report found")

    def test_default_paths(self):
        args = runpy.run_path(str(SCRIPT))["parse_args"]([])
        self.assertEqual(args.source, "testkit/src/test/java")
        self.assertEqual(args.reports, "testkit/target/failsafe-reports")

    def assert_declaration_refused(self, declaration):
        self.add_source("SampleIT")
        xml = report_xml("SampleIT", 1).replace("<testsuite", declaration + "\n<testsuite", 1)
        self.add_raw_report("TEST-SampleIT.xml", xml)
        self.assert_problem(self.run_check(), "PROBLEM", "TEST-SampleIT.xml", "cannot parse", "declarations")

    def test_doctype_is_refused(self):
        self.assert_declaration_refused("<!DOCTYPE testsuite>")

    def test_entity_declaration_is_refused(self):
        self.assert_declaration_refused('<!ENTITY sample "fixture">')

    def test_broken_xml_file(self):
        self.add_source("com.example.SampleIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_raw_report("TEST-broken.xml", "<testsuite name='x' tests='1'")
        self.assert_problem(self.run_check(), "TEST-broken.xml", "cannot parse")

    def test_unexpected_class(self):
        self.add_source("com.example.SampleIT")
        self.add_report("com.example.SampleIT", tests=1)
        self.add_report("com.example.GhostIT", tests=1)
        self.assert_problem(self.run_check(), "com.example.GhostIT: unexpected report: "
                            "no matching *IT.java file under the source root")

    def test_empty_source_directory(self):
        self.add_report("com.example.SampleIT", tests=1)
        self.assert_problem(self.run_check(), "no integration test class not ending with ServerIT")

    def test_missing_reports_directory(self):
        self.add_source("com.example.SampleIT")
        missing = self.root / "absent-reports"
        self.assert_problem(self.run_check(reports=missing), "directory not found")


if __name__ == "__main__":
    unittest.main()
