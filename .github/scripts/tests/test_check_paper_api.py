"""Tests for check_paper_api.py with small classes in place of the framework and Paper."""
import importlib.util
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "check_paper_api.py"
SPEC = importlib.util.spec_from_file_location("check_paper_api", SCRIPT)
check_paper_api = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(check_paper_api)

OLD = {
    "Action": "public class Action { public static final Action OPEN = null; }",
    "Base": "public class Base { public void inherited() { } }",
    "Panel": """public class Panel extends Base implements Comparable<Panel> {
        public Action action; public void open(String title) { } public int compareTo(Panel other) { return 0; } }""",
    "Listener": "public interface Listener { void opened(); default void closed() { } }",
    "Dropped": "public class Dropped { }",
}
USER = """import org.bukkit.*;
public class User implements Listener {
    public void opened() { }
    Object use(Panel panel, Dropped[] dropped) {
        panel.open("title"); panel.inherited(); panel.compareTo(panel); panel.hashCode(); opened(); closed();
        return new Object[]{panel.action, Action.OPEN, dropped.clone()};
    }
}"""


class CheckPaperApiTest(unittest.TestCase):

    def compile(self, name, sources, *options):
        directory = Path(self.temporary.name) / name
        files = []
        for path, text in sources.items():
            file = directory / "src" / path
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_text(text, encoding="utf-8")
            files.append(str(file))
        subprocess.run(["javac", "-d", str(directory / "classes"), *options, *files], check=True)
        return directory / "classes"

    def server(self, name, **changes):
        sources = {**OLD, **changes}
        return self.compile(name, {f"org/bukkit/{key}.java": f"package org.bukkit; {text}"
                                   for key, text in sources.items() if text})

    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        old = self.server("old")
        self.framework = check_paper_api.read([self.compile("framework", {"User.java": USER}, "-cp", str(old))])
        self.old = check_paper_api.read([old])

    def problems(self, **changes):
        return check_paper_api.check(self.framework, check_paper_api.read([self.server("new", **changes)]))

    def test_the_version_it_was_compiled_with(self):
        self.assertEqual([], check_paper_api.check(self.framework, self.old))

    def test_missing_class(self):
        self.assertEqual(["missing class org/bukkit/Dropped, used by User"], self.problems(Dropped=None))

    def test_method_with_other_parameters(self):
        panel = OLD["Panel"].replace("String title", "Object title")
        self.assertEqual(["missing member org/bukkit/Panel open (Ljava/lang/String;)V, used by User"],
                         self.problems(Panel=panel))

    def test_field_of_another_type(self):
        action = "public class Action { public static final Object OPEN = null; }"
        self.assertEqual(["missing member org/bukkit/Action OPEN Lorg/bukkit/Action;, used by User"],
                         self.problems(Action=action))

    def test_member_that_moved_to_a_parent_is_still_there(self):
        panel = OLD["Panel"].replace("public void open(String title) { }", "")
        base = OLD["Base"].replace("{ public", "{ public void open(String title) { } public", 1)
        self.assertEqual([], self.problems(Panel=panel, Base=base))

    def test_new_abstract_method_of_an_implemented_interface(self):
        listener = OLD["Listener"].replace("void opened();", "void opened(); void moved();")
        self.assertEqual(["User does not implement org/bukkit/Listener moved ()V"], self.problems(Listener=listener))

    def test_every_supported_version_is_checked(self):
        versions = list(check_paper_api.coordinates())
        self.assertIn("1.21.8-R0.1-SNAPSHOT", versions)
        self.assertIn("26.3.build.258-stable", versions)
        self.assertEqual(check_paper_api.BETA, versions[-1:])


if __name__ == "__main__":
    unittest.main()
