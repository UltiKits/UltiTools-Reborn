"""Regression tests for the framework UAT checklist checker."""

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


CHECKER = Path(__file__).resolve().parents[1] / "check-uat-checklist.py"
HEADER = "| ID | Steps | Owned by |\n| --- | --- | --- |\n"


class CheckUatChecklistTest(unittest.TestCase):
    def run_checker(self, text):
        with tempfile.TemporaryDirectory() as directory:
            checklist = Path(directory) / "checklist.md"
            checklist.write_text(text, encoding="utf-8")
            return subprocess.run(
                [sys.executable, str(CHECKER), str(checklist)],
                capture_output=True, text=True, check=False,
            )

    def assert_rejected(self, text, message):
        result = self.run_checker(text)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn(message, result.stderr)

    def test_fully_qualified_automated_owners(self):
        for owner in ("com.example.FooTest#bar", "com.example.Outer$Inner#m"):
            with self.subTest(owner=owner):
                result = self.run_checker(HEADER + f"| feature | Run test | {owner} |\n")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("1 tables, 1 rows; owners: 0 codex, 1 automated", result.stdout)

    def test_escaped_pipe_stays_inside_a_cell(self):
        result = self.run_checker(HEADER + "| feature | Run `a \\| b` | codex |\n")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("1 tables, 1 rows; owners: 1 codex, 0 automated", result.stdout)

    def test_ignores_fenced_examples(self):
        for example in ("   ````markdown\n| incomplete |\n```\n| still fenced |\n   ````` \n",
                        "~~~ markdown\n| incomplete |\n~~~\n"):
            with self.subTest(example=example):
                result = self.run_checker(example + "\n" + HEADER + "| feature | Run test | codex |\n")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("1 tables, 1 rows; owners: 1 codex, 0 automated", result.stdout)

    def test_counts_data_rows_without_leading_pipe(self):
        result = self.run_checker(HEADER + "feature | Run test | codex |\n")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("1 tables, 1 rows; owners: 1 codex, 0 automated", result.stdout)

    def test_counts_table_without_outer_pipes(self):
        result = self.run_checker("ID | Steps | Owned by\n--- | --- | ---\nfeature | Run test | codex\n")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("1 tables, 1 rows; owners: 1 codex, 0 automated", result.stdout)

    def test_accepts_data_row_without_trailing_pipe(self):
        result = self.run_checker(HEADER + "| feature | Run test | codex\n")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("1 tables, 1 rows; owners: 1 codex, 0 automated", result.stdout)

    def test_pipe_less_line_is_a_short_data_row_until_a_block_boundary(self):
        table = HEADER + "| feature | Run test | codex |\n"
        self.assert_rejected(table + "single cell\n", "line 4: expected 3 cells, got 1")
        for boundary in ("\n", "# Heading\n", "> Quote\n", "- List\n", "2. List\n", "    code\n",
                         "   <!-- checklist commentary -->\n", "<div>\n"):
            with self.subTest(boundary=boundary):
                result = self.run_checker(table + boundary + "outside the table\n")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("1 tables, 1 rows; owners: 1 codex, 0 automated", result.stdout)

    def test_rejects_bad_owner_in_row_without_leading_pipe(self):
        self.assert_rejected(HEADER + "feature | Run test | Codex |\n", "line 3: invalid 'Owned by' value 'Codex'")

    def test_missing_cell(self):
        self.assert_rejected(HEADER + "| feature | Run test |\n", "line 3: expected 3 cells, got 2")

    def test_extra_cell(self):
        self.assert_rejected(
            HEADER + "| feature | Run test | codex | extra |\n", "line 3: expected 3 cells, got 4",
        )

    def test_invalid_owner(self):
        self.assert_rejected(
            HEADER + "| feature | Run test | Codex |\n", "line 3: invalid 'Owned by' value 'Codex'",
        )

    def test_missing_owner_header(self):
        self.assert_rejected(
            "| ID | Steps |\n| --- | --- |\n| feature | Run test |\n",
            "line 1: expected exactly one 'Owned by' column",
        )

    def test_blank_line_splits_table(self):
        self.assert_rejected(
            HEADER + "| first | Run first test | codex |\n\n| second | Run second test | codex |\n",
            "line 5: expected exactly one 'Owned by' column",
        )

    def test_rejects_unqualified_automated_owners(self):
        for owner in ("FooTest#bar", ".#x"):
            with self.subTest(owner=owner):
                self.assert_rejected(
                    HEADER + f"| feature | Run test | {owner} |\n",
                    f"line 3: invalid 'Owned by' value {owner!r}",
                )

    def test_inventory_rejects_split_tables_wrong_headers_and_duplicate_ids(self):
        header = ("| ID | Feature | Kind | How to reach | Permission | Target | Tier | Manual | Source |\n"
                  "|---|---|---|---|---|---|---|---|---|\n")
        row = "| example | Test | gate | run | n/a | n/a | admin | none | Example#run |\n"
        with tempfile.TemporaryDirectory() as directory:
            checklist = Path(directory) / "checklist.md"
            checklist.write_text(HEADER + "| example | Run test | codex |\n", encoding="utf-8")
            features = checklist.with_name("FEATURES.md")
            for text, error in (
                (header + row, None),
                (header + row + "\n" + row, "line 5: expected feature inventory header"),
                (header.replace("How to reach", "Trigger") + row, "line 1: expected feature inventory header"),
                (header + row + row, "line 4: missing or duplicate feature ID"),
            ):
                with self.subTest(text=text):
                    features.write_text(text, encoding="utf-8")
                    result = subprocess.run(
                        [sys.executable, str(CHECKER), str(checklist), "--features", str(features)],
                        capture_output=True, text=True, check=False,
                    )
                    self.assertEqual(result.returncode, int(error is not None), result.stderr)
                    if error:
                        self.assertIn(error, result.stderr)
