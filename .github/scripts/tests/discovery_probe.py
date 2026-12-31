"""Run on a JUnit worker with the same resolved dependencies as DiscoverTests."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


class DiscoveryProbe(unittest.TestCase):
    def test_missing_superclass_fails_instead_of_dropping_a_suite(self):
        script = Path(__file__).resolve().parents[1] / "DiscoverTests.java"
        dependencies = os.pathsep.join([str(Path("target/launcher").resolve() / "*"),
                                        Path("target/test.cp").read_text().strip()])
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            classes = root / "target/test-classes"
            source = root / "Fixture.java"
            source.write_text("""
                package fixture;
                import org.junit.jupiter.api.Test;
                class KeptTest { @Test void run() {} }
                class Missing {}
                class Dependency extends Missing {}
                class LostTest {
                    @Test void run() {}
                    Dependency helper() { return null; }
                }
            """)
            subprocess.run(["javac", "-cp", dependencies, "-d", str(classes), str(source)], check=True)
            discover = ["java", "-cp", str(classes) + os.pathsep + dependencies, str(script)]
            subprocess.run(discover, cwd=root, check=True)
            inventory = root / "target/expected.json"
            self.assertEqual(json.loads(inventory.read_text()), ["fixture.KeptTest", "fixture.LostTest"])
            inventory.unlink()
            (classes / "fixture/Missing.class").unlink()
            result = subprocess.run(discover, cwd=root, capture_output=True, text=True)
            self.assertNotEqual(result.returncode, 0, inventory.read_text() if inventory.exists() else result.stderr)
            self.assertIn("Missing", result.stderr)
            self.assertFalse(inventory.exists())


if __name__ == "__main__":
    unittest.main()
