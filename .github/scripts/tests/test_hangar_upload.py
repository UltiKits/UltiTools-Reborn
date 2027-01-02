"""Run hangar_upload.py against a local stand-in for the Hangar API. No test contacts Hangar."""

import email
import email.policy
import hashlib
import http.server
import json
import os
import re
import subprocess
import sys
import tempfile
import threading
import unittest
import zipfile
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "hangar_upload.py"
TOKEN = "0123-secret.hangar-token"
SESSION = "session-of-this-run"
JAR = "UltiTools-API-7.19.0.jar"
PAPER = "# Supported Paper servers\n1.21.8=60\n1.21.10=130\n26.3=258\n"


class FakeHangar(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def answer(self, status, body):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def authorized(self):
        if self.headers.get("Authorization") == "Bearer " + SESSION:
            return True
        self.answer(401, {"message": "no session"})
        return False

    def do_GET(self):
        if not self.authorized():
            return
        version = self.server.versions.get(self.path)
        self.answer(200 if version else 404, version or {"message": "Not found"})

    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"]))
        if self.server.cut:
            self.send_response(200)
            self.send_header("Content-Length", "1000")
            self.end_headers()
            self.wfile.write(b'{"token":')
        elif self.path.startswith("/api/v1/authenticate?"):
            if self.path.endswith("apiKey=" + TOKEN):
                self.answer(200, {"token": SESSION, "expiresIn": 300000})
            else:
                self.answer(401, {"message": "Bad key in " + self.path})
        elif self.authorized():
            if self.server.refuse:
                self.answer(400, {"message": self.server.refuse})
                return
            message = email.message_from_bytes(b"Content-Type: " + self.headers["Content-Type"].encode() + b"\r\n\r\n" + body,
                                               policy=email.policy.HTTP)
            parts = {part.get_param("name", header="content-disposition"): part for part in message.iter_parts()}
            jar, details = parts["files"], json.loads(parts["versionUpload"].get_content())
            self.server.uploads.append((self.path, jar.get_filename(), jar.get_content(), details))
            digest = hashlib.sha256(jar.get_content()).hexdigest()
            self.server.versions[self.path.replace("/upload", "/versions/" + details["version"])] = {
                "downloads": {"PAPER": {"fileInfo": {"sha256Hash": digest}}}}
            self.answer(200, {"url": "https://hangar.example/versions/7.19.0"})


class HangarUploadTests(unittest.TestCase):
    def setUp(self):
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), FakeHangar)
        self.server.versions, self.server.uploads, self.server.refuse = {}, [], None
        self.server.cut = False
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.jar(PAPER)
        (self.folder / "manifest.json").write_text(json.dumps({"version": "7.19.0", "filename": JAR}))

    def jar(self, paper):
        with zipfile.ZipFile(self.folder / JAR, "w") as archive:
            archive.writestr("tested-paper.properties", paper)

    def run_upload(self, *, prerelease=False, body="### New\n\n- 中文 note", **env):
        event = self.folder / "event.json"
        event.write_text(json.dumps({"release": {"prerelease": prerelease, "body": body, "html_url": "https://example/v7.19.0"}}))
        settings = {"PATH": os.environ["PATH"], "GITHUB_EVENT_PATH": str(event), "HANGAR_API_TOKEN": TOKEN,
                    "HANGAR_PROJECT": "UltiTools", "HANGAR_URL": "http://127.0.0.1:%d" % self.server.server_port, **env}
        result = subprocess.run([sys.executable, "-I", str(SCRIPT), "--manifest", str(self.folder / "manifest.json")],
                                env=settings, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60, check=False)
        output = result.stdout.decode()
        self.assertNotIn(env.get("HANGAR_API_TOKEN") or TOKEN, output)
        self.assertNotIn(SESSION, output)
        self.assertEqual(len(output.splitlines()), 1, output)
        return result.returncode, output

    def test_the_released_jar_is_uploaded_with_its_paper_versions_and_changelog(self):
        code, output = self.run_upload()
        self.assertEqual(code, 0, output)
        (path, name, data, details), = self.server.uploads
        self.assertEqual((path, name), ("/api/v1/projects/UltiTools/upload", JAR))
        self.assertEqual(data, (self.folder / JAR).read_bytes())
        self.assertEqual(details, {
            "version": "7.19.0", "channel": "Release", "description": "### New\n\n- 中文 note",
            "files": [{"platforms": ["PAPER"]}], "pluginDependencies": {"PAPER": []},
            "platformDependencies": {"PAPER": ["1.21.8", "1.21.10", "26.3"]}})

    def test_a_rerun_uploads_nothing(self):
        self.assertEqual(self.run_upload()[0], 0)
        code, output = self.run_upload()
        self.assertEqual(code, 0, output)
        self.assertIn("already has these exact bytes", output)
        self.assertEqual(len(self.server.uploads), 1)

    def test_a_different_file_under_the_same_version_fails(self):
        self.assertEqual(self.run_upload()[0], 0)
        self.jar(PAPER + "26.4=1\n")
        code, output = self.run_upload()
        self.assertEqual(code, 1)
        self.assertIn("different file for 7.19.0", output)
        self.assertEqual(len(self.server.uploads), 1)

    def test_missing_settings_and_prereleases_are_skipped_without_a_request(self):
        for options in ({"HANGAR_API_TOKEN": ""}, {"HANGAR_PROJECT": ""}, {"prerelease": True}):
            with self.subTest(options=options):
                code, output = self.run_upload(HANGAR_URL="http://127.0.0.1:1", **options)
                self.assertEqual(code, 0, output)
                self.assertTrue(output.startswith("::notice::Hangar upload skipped"), output)
        self.assertEqual(self.server.uploads, [])

    def test_failures_are_reported_without_the_token(self):
        self.assertEqual(self.run_upload(HANGAR_API_TOKEN="wrong-secret")[1],
                         "::error::Hangar upload failed: /authenticate answered 401 \n")
        self.server.refuse = "version.new.error.invalidPlatformVersion"
        code, output = self.run_upload()
        self.assertEqual(code, 1)
        self.assertIn(self.server.refuse, output)
        self.assertEqual(self.run_upload(HANGAR_URL="http://127.0.0.1:1")[0], 1)
        self.server.cut = True
        self.assertEqual(self.run_upload()[0], 1)

    def test_a_jar_without_paper_versions_or_a_release_without_text(self):
        self.assertEqual(self.run_upload(body=None)[0], 0)
        self.assertEqual(self.server.uploads[0][3]["description"], "https://example/v7.19.0")
        self.jar("version=26.3.build.258-stable\n")
        code, output = self.run_upload()
        self.assertEqual(code, 1)
        self.assertRegex(output, re.escape("names no Paper version"))


if __name__ == "__main__":
    unittest.main()
