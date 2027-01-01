"""The README shows code from examples/demo-module. Keep both the same."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
DEMO = ROOT / "examples/demo-module/src/main"
SOURCES = DEMO / "java/org/example/ultitools/demo/report"


class ReadmeExampleTests(unittest.TestCase):

    def blocks(self, readme, language):
        text = (ROOT / readme).read_text(encoding="utf-8")
        return re.findall(rf"^```{language}\n(.*?)^```$", text, re.MULTILINE | re.DOTALL)

    def test_report_example_matches_the_demo_module(self):
        command = (SOURCES / "ReportCommand.java").read_text(encoding="utf-8")
        entity = (SOURCES / "Report.java").read_text(encoding="utf-8")
        for readme, locale in (("README.md", "en"), ("README.zh-CN.md", "zh")):
            with self.subTest(readme=readme):
                shown_entity, = (b for b in self.blocks(readme, "java") if b.startswith("@Table"))
                shown_command, = (b for b in self.blocks(readme, "java") if b.startswith("@CmdExecutor"))
                shown_messages, = (b for b in self.blocks(readme, "yaml") if b.startswith("report:"))
                messages = (DEMO / f"resources/messages/{locale}.yml").read_text(encoding="utf-8")
                self.assertEqual(shown_command, command[command.index("@CmdExecutor("):])
                # The README replaces the constructors and getters with one comment line.
                self.assertIn(shown_entity.partition("    // ")[0], entity)
                self.assertEqual(shown_messages, messages[messages.index("report:"):])


if __name__ == "__main__":
    unittest.main()
