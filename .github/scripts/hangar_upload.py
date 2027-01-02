#!/usr/bin/env python3
"""Upload the released framework JAR to Hangar, once.

publish-packages.yml runs this after the release files are downloaded and checked against the manifest. The JAR
is the one on the GitHub release; nothing is built. Supported Paper versions come from tested-paper.properties
inside that JAR, and the changelog is the text of the GitHub release.

Without HANGAR_API_TOKEN (repository secret) or HANGAR_PROJECT (repository variable), and for a prerelease, it
prints one line and succeeds. A version that Hangar already has is never uploaded again: the same bytes succeed,
different bytes fail.
"""

import argparse
import hashlib
import http.client
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
import zipfile
from pathlib import Path

CHANNEL = "Release"
TESTED_PAPER = "tested-paper.properties"
PAPER_LINE = re.compile(r"^(\d+(?:\.\d+)+)\s*=", re.MULTILINE)


class HangarError(Exception):
    """A failure to report. Its text never contains the API token."""


class Hangar:
    session = None

    def __init__(self, url, project, token):
        self.api = url.rstrip("/") + "/api/v1"
        self.project = "/projects/" + urllib.parse.quote(project, safe="")
        # The API takes the token in the query string, so no error may show this URL.
        session = self.call("/authenticate", query="?" + urllib.parse.urlencode({"apiKey": token}), data=b"")
        self.session = session["token"]

    def call(self, path, *, query="", data=None, content_type=None, missing=False):
        request = urllib.request.Request(self.api + path + query, data=data, headers={
            "User-Agent": "ultitools-release", "Accept": "application/json"})
        if content_type:
            request.add_header("Content-Type", content_type)
        if self.session:
            request.add_unredirected_header("Authorization", "Bearer " + self.session)
        try:
            with urllib.request.urlopen(request, timeout=120) as response:  # nosemgrep
                return json.load(response)
        except urllib.error.HTTPError as failure:
            if missing and failure.code == 404:
                return None
            # An answer to the token request could repeat the token.
            detail = failure.read(500).decode("utf-8", "replace") if self.session else ""
            raise HangarError("%s answered %d %s" % (path, failure.code, " ".join(detail.split()))) from None
        except (OSError, ValueError) as failure:
            raise HangarError("%s failed: %s" % (path, type(failure).__name__)) from None

    def uploaded_sha256(self, version):
        """The SHA-256 of the uploaded JAR, or None if Hangar does not have the version."""
        found = self.call(self.project + "/versions/" + version, missing=True)
        if found is None:
            return None
        paper = found.get("downloads", {}).get("PAPER") or {}
        return (paper.get("fileInfo") or {}).get("sha256Hash") or "no file"

    def upload(self, version, jar, paper_versions, changelog):
        details = {"version": version, "channel": CHANNEL, "description": changelog, "files": [{"platforms": ["PAPER"]}],
                   "platformDependencies": {"PAPER": paper_versions}, "pluginDependencies": {"PAPER": []}}
        boundary = uuid.uuid4().hex
        body = b"".join((
            part(boundary, 'name="files"; filename="%s"' % jar.name, "application/java-archive", jar.read_bytes()),
            part(boundary, 'name="versionUpload"', "application/json", json.dumps(details).encode("utf-8")),
            ("--%s--\r\n" % boundary).encode("ascii")))
        return self.call(self.project + "/upload", data=body, content_type="multipart/form-data; boundary=" + boundary)


def part(boundary, disposition, content_type, data):
    head = "--%s\r\nContent-Disposition: form-data; %s\r\nContent-Type: %s\r\n\r\n" % (boundary, disposition, content_type)
    return head.encode("utf-8") + data + b"\r\n"


def paper_versions(jar):
    with zipfile.ZipFile(jar) as archive:
        versions = PAPER_LINE.findall(archive.read(TESTED_PAPER).decode("utf-8"))
    if not versions:
        raise HangarError("%s in %s names no Paper version" % (TESTED_PAPER, jar.name))
    return versions


def publish(manifest_path, release, url, project, token):
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    version, jar = manifest["version"], manifest_path.parent / manifest["filename"]
    supported = paper_versions(jar)
    hangar = Hangar(url, project, token)
    existing = hangar.uploaded_sha256(version)
    if existing is None:
        changelog = (release.get("body") or "").strip() or release["html_url"]
        hangar.upload(version, jar, supported, changelog)
        return "Uploaded %s to Hangar for Paper %s." % (jar.name, ", ".join(supported))
    if existing != hashlib.sha256(jar.read_bytes()).hexdigest():
        raise HangarError("Hangar already has a different file for %s; nothing was uploaded" % version)
    return "Hangar already has these exact bytes for %s; nothing was uploaded." % version


def main():
    parser = argparse.ArgumentParser(description="Upload the released JAR to Hangar")
    parser.add_argument("--manifest", type=Path, required=True)
    args = parser.parse_args()
    token, project = os.environ.get("HANGAR_API_TOKEN"), os.environ.get("HANGAR_PROJECT")
    if not token or not project:
        print("::notice::Hangar upload skipped: HANGAR_API_TOKEN or HANGAR_PROJECT is not set.")
        return 0
    release = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))["release"]
    if release["prerelease"]:
        print("::notice::Hangar upload skipped: this is a prerelease.")
        return 0
    try:
        print(publish(args.manifest, release, os.environ.get("HANGAR_URL") or "https://hangar.papermc.io", project, token))
    except (HangarError, OSError, http.client.HTTPException, KeyError, zipfile.BadZipFile) as failure:
        print("::error::Hangar upload failed: %s" % failure)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
