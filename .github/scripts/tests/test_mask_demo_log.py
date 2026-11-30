import selectors
import subprocess
import sys
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "mask_demo_log.py"
COMMAND = [sys.executable, "-I", str(SCRIPT)]
COMPACT = "0123456789AbCdEf0123456789aBcDeF"
DASHED = "FeDcBa98-7654-3210-fEdC-Ba9876543210"


class MaskDemoLogTest(unittest.TestCase):
    def assert_filtered(self, source, expected):
        result = subprocess.run(COMMAND, input=source, capture_output=True, timeout=5)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stderr, b"")
        self.assertEqual(result.stdout, expected)

    def test_uuids_in_both_forms_and_cases(self):
        for compact, dashed in ((COMPACT, DASHED), (COMPACT.lower(), DASHED.upper()),
                                (COMPACT.upper(), DASHED.lower())):
            with self.subTest(compact=compact, dashed=dashed):
                self.assert_filtered(
                    f"({compact}),[{dashed}];{compact}!\n".encode(),
                    b"([REDACTED]),[[REDACTED]];[REDACTED]!\n",
                )

    def test_masks_remainder_after_shipped_uuid_labels_and_headers(self):
        for label in ("Server UUID:", "sErVeR uUiD:", "服务器UUID:", "服务器uuid:",
                      "cOoKiE:", "Set-Cookie:", "AUTHORIZATION:"):
            with self.subTest(label=label):
                self.assert_filtered(
                    f"[INFO] U L T I {label} synthetic/value with spaces; {COMPACT}\r\n".encode(),
                    f"[INFO] U L T I {label} [REDACTED]\r\n".encode(),
                )

    def test_keeps_checksums_public_codes_and_ordinary_maven_failure(self):
        source = (
            "SHA-1 " + "a1" * 20 + " SHA-256 " + "b2" * 32 + "\n"
            "[ERROR] ULTI-2009 ULTI-TEST-CHECK: Could not resolve dependencies\n"
            "[ERROR] Could not transfer artifact example:fixture:jar:1.0\n"
        ).encode()
        self.assert_filtered(source, source)

    def test_decolors_before_matching_labels_and_values(self):
        self.assert_filtered(
            f"\x1b[31m{COMPACT[:8]}\x1b[1;32m{COMPACT[8:]}\x1b[0m, {DASHED}; "
            "Author\x1b[33mization:\x1b[0m Bearer synthetic-secret\n".encode(),
            b"[REDACTED], [REDACTED]; Authorization: [REDACTED]\n",
        )

    def test_invalid_utf8_and_unterminated_last_line(self):
        self.assert_filtered(
            b"invalid \xff" + COMPACT.encode() + b"\xfe\n" + DASHED.encode(),
            "invalid �[REDACTED]�\n[REDACTED]".encode(),
        )

    def test_keeps_assert_no_errors_exception_and_stack_frame(self):
        self.assert_filtered(
            b"[ERROR] ULT-TEST-EXAMPLE: Unexpected console errors\n"
            b"[Server thread/INFO]: Server UUID: synthetic-legacy-id\n"
            b"java.lang.IllegalStateException: example failure\n"
            b"\tat example.Fixture.run(Fixture.java:12)\n",
            b"[ERROR] ULT-TEST-EXAMPLE: Unexpected console errors\n"
            b"[Server thread/INFO]: Server UUID: [REDACTED]\n"
            b"java.lang.IllegalStateException: example failure\n"
            b"\tat example.Fixture.run(Fixture.java:12)\n",
        )

    def test_neutralizes_workflow_command_delimiters(self):
        self.assert_filtered(
            b" \x1b[0m:\x1b[1m::notice::synthetic\n[INFO] #\x1b[0m#[warning]synthetic\n",
            b" : : :notice: :synthetic\n[INFO] # #[warning]synthetic\n",
        )

    def test_report_entries_keep_timings_but_not_paths(self):
        self.assert_filtered(
            b"[INFO] ReportEntry [timestamp = 2026-01-01T00:00:00, "
            b"Paper startup = 123 ms; /synthetic/run with spaces]\n"
            b"Paper shutdown: 45 ms; /synthetic/another-run\n"
            b"[ERROR] Could not read Paper startup output\n",
            b"[INFO] ReportEntry [timestamp = 2026-01-01T00:00:00, Paper startup = 123 ms\n"
            b"Paper shutdown: 45 ms\n"
            b"[ERROR] Could not read Paper startup output\n",
        )

    def test_flushes_each_line_before_eof(self):
        with subprocess.Popen(COMMAND, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE) as process:
            try:
                with selectors.DefaultSelector() as selector:
                    selector.register(process.stdout, selectors.EVENT_READ)
                    process.stdin.write(f"{COMPACT}\n".encode())
                    process.stdin.flush()
                    self.assertTrue(selector.select(timeout=5), "no output before EOF")
                    self.assertEqual(process.stdout.readline(), b"[REDACTED]\n")
                self.assertEqual(process.communicate(timeout=5), (b"", b""))
                self.assertEqual(process.returncode, 0)
            finally:
                if process.poll() is None:
                    process.kill()

    def test_filter_failure_never_emits_raw_line_or_exception(self):
        # Inject a failure into the actual CLI loop on the second line only.
        harness = """
import runpy
import sys
module = runpy.run_path(sys.argv[1])
main = module['main']
mask = main.__globals__['mask_line']
def buggy_mask(line):
    if b'synthetic-secret' in line:
        raise ValueError(line)
    return mask(line)
main.__globals__['mask_line'] = buggy_mask
raise SystemExit(main())
"""
        result = subprocess.run(
            [sys.executable, "-I", "-c", harness, str(SCRIPT)],
            input=b"previous safe line\nCookie: synthetic-secret\nnot reached\n",
            capture_output=True, timeout=5,
        )
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stdout, b"previous safe line\n")
        self.assertEqual(result.stderr, b"Demo log filtering failed.\n")

    def test_empty_input(self):
        self.assert_filtered(b"", b"")


if __name__ == "__main__":
    unittest.main()
