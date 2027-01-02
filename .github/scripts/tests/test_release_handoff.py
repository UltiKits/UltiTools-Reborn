"""Hermetic end-to-end tests for the retained release handoff in .github/scripts/release.sh.

The tests run the real shell entrypoint. Every external command it can reach is replaced by
an executable placed first on PATH inside a temporary directory:

- ``mvn`` is a fake that logs each call and writes real ZIP files into ``target/``. Setting
  FAKE_MVN_FORBID=1 makes any Maven call exit 99, so a test can prove that a mode never builds.
- ``gh`` is a fake that logs each call and keeps releases and asset bytes in a local state
  directory. It refuses ``--clobber`` and any call it does not model.
- ``git`` is a guarded shim. It logs each call, refuses ``push`` and forwards everything else
  to the real git. The only remote is a local bare repository: GIT_ALLOW_PROTOCOL=file makes
  git refuse every network transport, so a mistake fails the test instead of reaching a server.

No test contacts a network service, creates a real tag or release, or publishes anything.
Standard library only.
"""

import csv
import hashlib
import json
import os
import re
import runpy
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import cast
from unittest.mock import patch

SCRIPTS = Path(__file__).resolve().parent.parent
REPO_ROOT = SCRIPTS.parent.parent
REAL_MVN = shutil.which("mvn")
RELEASE_SH = SCRIPTS / "release.sh"
HELPER = SCRIPTS / "release_artifacts.py"
REAL_GIT = shutil.which("git")
BASH = shutil.which("bash")
REPO = "UltiKits/UltiTools-Reborn"
REPO_URL = "https://github.com/UltiKits/UltiTools-Reborn.git"
VERSION = "6.3.0"
PRIOR = "6.2.5"
TAG = "v" + VERSION
PRIMARY = "UltiTools-API-%s.jar" % VERSION
POM = "UltiTools-API-%s.pom" % VERSION
SOURCES = "UltiTools-API-%s-sources.jar" % VERSION
JAVADOC = "UltiTools-API-%s-javadoc.jar" % VERSION
# The POM for GitHub Packages, whose coordinate is the lower-case com.ultikits:ultitools-api.
GHP_POM = "UltiTools-API-%s-github-packages.pom" % VERSION
MANIFEST = "UltiTools-API-%s-release-manifest.json" % VERSION
PANEL = "ultitools-dialog-panel-3.zip"
CONTROLS = "ultitools-dialog-controls-2.zip"
DEMO = "demo-module-%s.jar" % VERSION
PAYLOADS = (JAVADOC, SOURCES, PRIMARY, POM, GHP_POM, CONTROLS, PANEL, DEMO)
KIT_ARTIFACT = "ultitools-testkit"
KIT_BASENAME = "%s-%s" % (KIT_ARTIFACT, VERSION)
KIT_PRIMARY = KIT_BASENAME + ".jar"
KIT_POM = KIT_BASENAME + ".pom"
KIT_SOURCES = KIT_BASENAME + "-sources.jar"
KIT_JAVADOC = KIT_BASENAME + "-javadoc.jar"
KIT_MANIFEST = KIT_BASENAME + "-release-manifest.json"
KIT_PAYLOADS = (KIT_JAVADOC, KIT_SOURCES, KIT_PRIMARY, KIT_POM)
RELEASE_ASSETS = (*sorted(PAYLOADS), MANIFEST, *sorted(KIT_PAYLOADS), KIT_MANIFEST)
RELEASE_ROLE_LISTING = (
    ("github-packages-pom", GHP_POM), ("javadoc", JAVADOC), ("sources", SOURCES),
    ("primary", PRIMARY), ("pom", POM), ("demo-module", DEMO), ("dialog-controls", CONTROLS), ("dialog-panel", PANEL),
    ("javadoc", KIT_JAVADOC), ("sources", KIT_SOURCES), ("primary", KIT_PRIMARY), ("pom", KIT_POM),
)
APPROVAL_QUOTE = "publish these exact framework and test kit files"

POM_TEMPLATE = """<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>
    <artifactId>UltiTools-API</artifactId>
    <groupId>com.ultikits</groupId>
    <version>{version}</version>
    <packaging>jar</packaging>
    <dependencies><dependency><groupId>fixture</groupId><artifactId>shaded</artifactId>
        <version>1</version><scope>compile</scope></dependency></dependencies>
</project>
"""

PLUGIN_YML = """name: UltiTools
version: '${project.version}'
main: com.ultikits.ultitools.UltiTools
api-version: '26.3'
"""

FAKE_MVN = r'''#!{python} -I
import hashlib, json, os, re, shutil, sys, zipfile
from pathlib import Path
argv = sys.argv[1:]
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
    fh.write(json.dumps({"tool": "mvn", "argv": argv}) + "\n")
if os.environ.get("FAKE_MVN_FORBID") == "1":
    sys.stderr.write("fake mvn: a Maven build is forbidden in this mode\n")
    sys.exit(99)
if "-v" in argv:
    print("Apache Maven 3.9.9 (fixture)")
    print("Java version: %s, vendor: Fixture, runtime: fixture" % os.environ.get("FAKE_MAVEN_JAVA", "25.0.5.1"))
    sys.exit(0)
root = Path(os.getcwd())
if any(arg.endswith(":install-file") for arg in argv):
    sys.exit(0)
project = root
if "-f" in argv:
    pom = argv[argv.index("-f") + 1]
    if pom not in ("testkit/pom.xml", "examples/demo-module/pom.xml"):
        sys.stderr.write("fake mvn: unexpected project %r\n" % argv)
        sys.exit(96)
    project = (root / pom).parent
if project.name == "demo-module":
    variant = os.environ.get("FAKE_MVN_VARIANT", "normal")
    target = project / "target"
    shutil.rmtree(str(target), ignore_errors=True)
    target.mkdir()
    if variant != "missing-demo":
        fixed = (2026, 10, 19, 0, 0, 0)
        with zipfile.ZipFile(str(target / "demo-module-1.0.0.jar"), "w") as zf:
            if variant != "demo-without-descriptor":
                zf.writestr(zipfile.ZipInfo("plugin.yml", fixed), "name: Demo\nmain: org.example.Demo\nversion: '1.0.0'\napi-version: 71300\n")
            zf.writestr(zipfile.ZipInfo("org/example/Demo.class", fixed), b"\xca\xfe\xba\xbe" + os.environ.get("FAKE_MVN_STAMP", "build-1").encode())
    sys.exit(0)
version = re.search(r"<version>([^<]+)</version>", (project / "pom.xml").read_text()).group(1)
if "help:evaluate" in argv:
    print(version)
    sys.exit(0)
if "verify" in argv:
    variant = os.environ.get("FAKE_MVN_VARIANT", "normal")
    stamp = os.environ.get("FAKE_MVN_STAMP", "build-1").encode()
    target = project / "target"
    shutil.rmtree(str(target), ignore_errors=True)
    target.mkdir()

    def jar(name, entries):
        with zipfile.ZipFile(str(target / name), "w", zipfile.ZIP_DEFLATED) as zf:
            for entry, data in entries:
                zf.writestr(zipfile.ZipInfo(entry, date_time=(2026, 10, 19, 0, 0, 0)), data)

    if project != root:
        kit_pom = (project / "pom.xml").read_bytes()
        flattened = re.sub(rb"\s*<repositories>.*?</repositories>", b"", kit_pom, count=1, flags=re.S) + b"\n"
        if variant == "kit-pom-changed-dependency":
            flattened = re.sub(rb"(<artifactId>gson</artifactId>\s*<version>)[^<]+", rb"\g<1>0.0.0",
                               flattened, count=1)
        if variant != "kit-pom-missing":
            (project / ".flattened-pom.xml").write_bytes(flattened)
        basename = "ultitools-testkit-%s" % version
        jar(basename + ".jar", [
            ("com/ultikits/testkit/Fixture.class", b"\xca\xfe\xba\xbe" + stamp),
            ("META-INF/maven/com.ultikits/ultitools-testkit/pom.properties",
             ("groupId=com.ultikits\nartifactId=ultitools-testkit\nversion=%s\n" % version).encode()),
        ])
        jar(basename + "-sources.jar", [("com/ultikits/testkit/Fixture.java", b"class Fixture {}\n")])
        jar(basename + "-javadoc.jar", [("index.html", b"<html></html>")])
        sys.exit(0)

    plugin_version = "9.9.9" if variant == "wrong-plugin-version" else version
    main = [("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\n"),
            ("paper-plugin.yml", ("name: UltiTools\nversion: '%s'\nmain: com.ultikits.ultitools.UltiTools\n"
                            "api-version: '26.3'\n" % plugin_version).encode()),
            ("com/ultikits/ultitools/UltiTools.class", b"\xca\xfe\xba\xbe" + stamp),
            ("com/ultikits/ultitools/Shaded.class", b"\xca\xfe\xba\xbe" + stamp)]
    for name in ("ultitools-dialog-panel-3.zip", "ultitools-dialog-controls-2.zip"):
        jar(name, [("pack.mcmeta", name.encode())])
        digest = hashlib.sha256((target / name).read_bytes()).hexdigest()
        main.append(("META-INF/" + name + ".sha256", digest.encode()))
    if variant == "missing-pack":
        (target / "ultitools-dialog-controls-2.zip").unlink()
    if variant == "wrong-pack":
        (target / "ultitools-dialog-panel-3.zip").write_bytes(b"changed")
    if variant == "extra-pack":
        jar("ultitools-dialog-extra.zip", [("pack.mcmeta", b"extra")])
    if variant == "no-main-class":
        main = [e for e in main if e[0] != "com/ultikits/ultitools/UltiTools.class"]
    if variant == "no-plugin-yml":
        main = [e for e in main if e[0] != "paper-plugin.yml"]
    if variant == "legacy-plugin-yml":
        main.append(("plugin.yml", b"name: legacy\n"))
    if variant == "nested-paper-descriptor":
        main = [("nested/" + name if name == "paper-plugin.yml" else name, data) for name, data in main]
    jar("UltiTools-API-%s.jar" % version, main)
    jar("original-UltiTools-API-%s.jar" % version, [("com/ultikits/ultitools/UltiTools.class", b"\xca\xfe")])
    sources = [("com/ultikits/ultitools/UltiTools.java", b"package com.ultikits.ultitools;\nclass UltiTools {}\n")]
    if variant == "sources-without-java":
        sources = [("com/ultikits/ultitools/UltiTools.class", b"\xca\xfe\xba\xbe")]
    jar("UltiTools-API-%s-sources.jar" % version, sources)
    jar("UltiTools-API-%s-javadoc.jar" % version,
        [("index.html", b"<html></html>"), ("com/ultikits/ultitools/UltiTools.html", b"<html></html>")])
    # The publication POM the real flatten-maven-plugin made from this tree's pom.xml (see real_flattened_pom).
    shutil.copyfile(os.environ["FAKE_FLATTENED_POM"], str(root / ".flattened-pom.xml"))
    if variant == "untracked-build-file":
        build = root / "build"
        build.mkdir(exist_ok=True)
        (build / "test-output.json").write_text("{}\n")
    if variant == "test-store-output":
        store = root / os.environ["FAKE_TEST_STORE"]
        store.mkdir(parents=True, exist_ok=True)
        (store / "test-output.json").write_text("{}\n")
    if variant == "dirty-tree":
        with open(str(root / "pom.xml"), "a") as fh:
            fh.write("<!-- rewritten by the build -->\n")
    sys.exit(0)
sys.stderr.write("fake mvn: unexpected invocation %r\n" % argv)
sys.exit(96)
'''

FAKE_GH = r'''#!{python} -I
import json, os, shutil, subprocess, sys
from pathlib import Path
argv = sys.argv[1:]
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
    fh.write(json.dumps({"tool": "gh", "argv": argv, "lc_all": os.environ.get("LC_ALL")}) + "\n")
state_dir = Path(os.environ["FAKE_GH_STATE"])
state_file = state_dir / "state.json"
state = json.loads(state_file.read_text()) if state_file.exists() else {"releases": {}}


def save():
    state_file.write_text(json.dumps(state, indent=2, sort_keys=True))


def fail(message, code=1):
    sys.stderr.write("fake gh: %s\n" % message)
    sys.exit(code)


def origin_has_tag(tag):
    return subprocess.run([os.environ["REAL_GIT"], "--git-dir", os.environ["FAKE_ORIGIN"], "rev-parse", "-q",
                           "--verify", "refs/tags/" + tag], stdout=subprocess.DEVNULL).returncode == 0


def tag_origin(tag, target):
    if not origin_has_tag(tag):
        subprocess.run([os.environ["REAL_GIT"], "--git-dir", os.environ["FAKE_ORIGIN"], "tag", tag, target],
                       check=True)


def parse(rest, with_value, booleans):
    values, positional, i = {}, [], 0
    while i < len(rest):
        arg = rest[i]
        if arg in with_value:
            values[arg] = rest[i + 1]
            i += 2
        elif arg in booleans:
            values[arg] = True
            i += 1
        elif arg.startswith("--") and "=" in arg:
            key, value = arg.split("=", 1)
            values[key] = value
            i += 1
        elif arg.startswith("-"):
            fail("unexpected flag %s" % arg, 96)
        else:
            positional.append(arg)
            i += 1
    return values, positional


if argv[:2] == ["auth", "status"]:
    sys.exit(0)
if len(argv) < 3 or argv[0] != "release":
    fail("unexpected gh call %r" % argv, 96)
# Every release call must name the repository explicitly: gh's own default repository (gh repo set-default)
# may point at a fork, while the git checks use origin.
if argv.count("--repo") != 1 or argv.index("--repo") + 1 >= len(argv):
    fail("release call without exactly one --repo %r" % argv, 95)
repo_at = argv.index("--repo")
if argv[repo_at + 1] != os.environ.get("FAKE_GH_REPO", "UltiKits/UltiTools-Reborn"):
    fail("release call for the wrong repository %r" % argv, 95)
argv = argv[:repo_at] + argv[repo_at + 2:]
verb, tag, rest = argv[1], argv[2], argv[3:]
if "--clobber" in rest:
    fail("--clobber is forbidden", 98)
releases = state["releases"]
rel = releases.get(tag)
assets = state_dir / "assets" / tag
move_to = os.environ.get("FAKE_GH_VIEW_MOVE_MAIN_TO")
marker = state_dir / "moved-main"
if verb == "view" and move_to and not marker.exists():
    # Another actor moves origin/main while this run is between its checks and its write.
    marker.write_text(move_to)
    subprocess.run([os.environ["REAL_GIT"], "--git-dir", os.environ["FAKE_ORIGIN"], "update-ref", "refs/heads/main",
                    move_to], check=True)


def store(path, name):
    shutil.copyfile(path, str(assets / name))
    if os.environ.get("FAKE_GH_CORRUPT_UPLOAD") == name:
        with open(str(assets / name), "r+b") as handle:
            first = handle.read(1)
            handle.seek(0)
            handle.write(bytes([first[0] ^ 0xFF]))


if verb == "view":
    if os.environ.get("FAKE_GH_VIEW_ERROR"):
        sys.stderr.write(os.environ["FAKE_GH_VIEW_ERROR"] + "\n")
        sys.exit(int(os.environ.get("FAKE_GH_VIEW_EXIT", "1")))
    if rel is None:
        sys.stderr.write("release not found\n")
        sys.exit(1)
    values, _ = parse(rest, ("--json", "--jq"), ())
    if "--json" in values:
        print(json.dumps({"tagName": tag, "targetCommitish": rel["target"], "isDraft": rel["draft"],
                          "isPrerelease": rel["prerelease"],
                          "assets": [{"name": n, "size": (assets / n).stat().st_size} for n in rel["assets"]]}))
    else:
        print("title:\t" + rel["title"])
    sys.exit(0)
if verb == "create":
    if rel is not None:
        fail("a release with the same tag name already exists")
    values, files = parse(rest, ("--target", "--title", "--notes", "--notes-file"), ("--prerelease", "--draft"))
    if "--target" not in values:
        fail("create without --target", 96)
    rel = {"target": values["--target"], "draft": True, "prerelease": bool(values.get("--prerelease")),
           "title": values.get("--title", ""), "notes": values.get("--notes", ""), "assets": []}
    releases[tag] = rel
    save()
    assets.mkdir(parents=True, exist_ok=True)
    limit = os.environ.get("FAKE_GH_FAIL_AFTER_ASSETS")
    for index, path in enumerate(files):
        if limit is not None and index >= int(limit):
            fail("simulated interruption after %s assets" % limit)
        store(path, Path(path).name)
        rel["assets"].append(Path(path).name)
        save()
    if not values.get("--draft"):
        rel["draft"] = False
        save()
        tag_origin(tag, rel["target"])
    print("https://github.com/UltiKits/UltiTools-Reborn/releases/tag/" + tag)
    sys.exit(0)
if verb == "upload":
    if rel is None:
        fail("release not found")
    _, files = parse(rest, (), ())
    for path in files:
        name = Path(path).name
        if name in rel["assets"]:
            fail("asset %s already exists" % name)
        store(path, name)
        rel["assets"].append(name)
        save()
    sys.exit(0)
if verb == "download":
    if rel is None:
        fail("release not found")
    values, _ = parse(rest, ("--dir",), ())
    dest = Path(values.get("--dir", "."))
    dest.mkdir(parents=True, exist_ok=True)
    failure = os.environ.get("FAKE_GH_DOWNLOAD_ERROR")
    marker = state_dir / "download-failed"
    if failure and (failure == "always" or not marker.exists()):
        attempt = "retry" if marker.exists() else "first attempt"
        marker.write_text("failed")
        if rel["assets"]:
            (dest / rel["assets"][0]).write_bytes(b"partial download")
        fail("simulated asset transport error on %s" % attempt)
    for name in rel["assets"]:
        if (dest / name).exists():
            fail("%s already exists locally" % name)
        shutil.copyfile(str(assets / name), str(dest / name))
    sys.exit(0)
if verb == "edit":
    if rel is None:
        fail("release not found")
    values, _ = parse(rest, ("--notes",), ())
    if values.get("--draft") == "false" and set(values) <= {"--draft", "--notes", "--prerelease"}:
        if "--notes" in values:
            rel["notes"] = values["--notes"]
        if "--prerelease" in values:
            if values["--prerelease"] not in ("true", "false"):
                fail("--prerelease takes true or false", 96)
            rel["prerelease"] = values["--prerelease"] == "true"
        rel["draft"] = False
        save()
        tag_origin(tag, rel["target"])
        sys.exit(0)
fail("unexpected gh call %r" % argv, 96)
'''

FAKE_SLEEP = r'''#!{python} -I
import json, os, sys
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
    fh.write(json.dumps({"tool": "sleep", "argv": sys.argv[1:]}) + "\n")
'''

FAKE_GIT = r'''#!{python} -I
import json, os, sys
argv = sys.argv[1:]
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
    fh.write(json.dumps({"tool": "git", "argv": argv}) + "\n")
if "push" in argv:
    sys.stderr.write("fake git: push is refused in tests\n")
    sys.exit(97)
os.execv(os.environ["REAL_GIT"], ["git"] + argv)
'''


def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha256_file(path):
    return sha256_bytes(Path(path).read_bytes())


_REAL_FLATTENED = {}


def real_flattened_pom():
    """Run the real flatten-maven-plugin, as this tree's pom.xml configures it, offline on that pom.xml at the
    release version; return the flattened bytes. Cached per process. A run that cannot flatten fails."""
    if "pom" not in _REAL_FLATTENED:
        raw = (REPO_ROOT / "pom.xml").read_bytes()
        pom, count = re.subn(rb"<version>[^<]+</version>", ("<version>%s</version>" % VERSION).encode(), raw, count=1)
        if count != 1:
            raise AssertionError("pom.xml has no project version to pin")
        work = Path(tempfile.mkdtemp(prefix="real-flatten-"))
        try:
            (work / "pom.xml").write_bytes(pom)
            env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(Path.home()), "LANG": "C.UTF-8"}
            if os.environ.get("JAVA_HOME"):
                env["JAVA_HOME"] = os.environ["JAVA_HOME"]
            repository = os.environ.get("MAVEN_REPO_LOCAL")
            repo_args = ["-Dmaven.repo.local=" + repository] if repository else []
            proc = subprocess.run([REAL_MVN or "mvn", "-o", "-B", "-q", "-Pcentral-publishing"] + repo_args +
                                  ["org.codehaus.mojo:flatten-maven-plugin:flatten"], cwd=str(work), env=env,
                                  stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=600)
            flattened = work / ".flattened-pom.xml"
            if proc.returncode != 0 or not flattened.is_file():
                raise AssertionError("BLOCKED: the real flatten-maven-plugin did not run offline:\n"
                                     + proc.stdout.decode("utf-8", "replace")[-2000:])
            _REAL_FLATTENED["pom"] = flattened.read_bytes()
        finally:
            shutil.rmtree(str(work), ignore_errors=True)
    return _REAL_FLATTENED["pom"]


class ReleaseFixture(object):
    """A temporary framework checkout, its local bare origin and the fake tools."""

    def __init__(self):
        self.root = Path(tempfile.mkdtemp(prefix="release-handoff-"))
        self.bin = self.root / "bin"
        self.home = self.root / "home"
        self.origin = self.root / "origin.git"
        self.work = self.root / "work"
        self.gh_state = self.root / "gh-state"
        self.log = self.root / "calls.jsonl"
        self.receipts = self.root / "receipts"
        for path in (self.bin, self.home, self.gh_state, self.receipts):
            path.mkdir(parents=True)
        self.flattened = self.root / "real-flattened-pom.xml"
        self.flattened.write_bytes(real_flattened_pom())
        self.log.write_text("")
        for name, source in (("mvn", FAKE_MVN), ("gh", FAKE_GH), ("git", FAKE_GIT), ("sleep", FAKE_SLEEP)):
            exe = self.bin / name
            exe.write_text(source.replace("{python}", sys.executable))
            exe.chmod(0o755)
        (self.home / ".gitconfig").write_text("[user]\n\tname = Release Test\n\temail = release@test.invalid\n"
                                              "[init]\n\tdefaultBranch = main\n")
        self.env = {
            "PATH": os.pathsep.join([str(self.bin), str(Path(sys.executable).parent), "/usr/bin", "/bin"]),
            "HOME": str(self.home),
            "LANG": "C.UTF-8",
            "NO_COLOR": "1",
            "FAKE_LOG": str(self.log),
            "FAKE_GH_STATE": str(self.gh_state),
            "FAKE_ORIGIN": str(self.origin),
            "FAKE_FLATTENED_POM": str(self.flattened),
            "REAL_GIT": REAL_GIT,
            "GIT_ALLOW_PROTOCOL": "file",
            "GIT_CONFIG_NOSYSTEM": "1",
            "GIT_CONFIG_GLOBAL": str(self.home / ".gitconfig"),
            "GIT_TERMINAL_PROMPT": "0",
            "GH_CONFIG_DIR": str(self.home / "gh"),
            "GH_TOKEN": "",
            "GH_PROMPT_DISABLED": "1",
        }
        self.git_raw("init", "--bare", "-q", "-b", "main", str(self.origin), cwd=self.root)
        self.git_raw("init", "-q", "-b", "main", str(self.work), cwd=self.root)
        self.git_raw("remote", "add", "origin", REPO_URL)
        self.git_raw("config", "url.file://%s.insteadOf" % self.origin, REPO_URL)
        (self.work / ".gitignore").write_text("target/\n.flattened-pom.xml\n")
        (self.work / "src/main/resources").mkdir(parents=True)
        (self.work / "src/main/resources/paper-plugin.yml").write_text(PLUGIN_YML)
        for filename in ("README.md", "README.zh-CN.md"):
            (self.work / filename).write_text(f"Release `{VERSION}`.\n", encoding="utf-8")
        (self.work / "compatibility").mkdir()
        (self.work / "compatibility/6.3.md").write_text(
            "# 6.3\n\n## API\n\nAPI changes.\n\n## Configuration\n\nConfig changes.\n", encoding="utf-8",
        )
        (self.work / "compatibility/section-order.json").write_text(
            json.dumps({"6.3": ["API", "Configuration"]}), encoding="utf-8",
        )
        demo = self.work / "examples/demo-module"
        demo.mkdir(parents=True)
        shutil.copyfile(REPO_ROOT / "examples/demo-module/pom.xml", demo / "pom.xml")
        fixture_scripts = self.work / ".github/scripts"
        fixture_scripts.mkdir(parents=True)
        for script in (RELEASE_SH, HELPER):
            shutil.copy2(script, fixture_scripts / script.name)
        (fixture_scripts / "check-testkit-version.sh").write_text(
            '[[ ${FAKE_ALIGNMENT:-ok} = ok ]] || { echo "fixture alignment refused" >&2; exit 1; }\n')
        self.commit_pom(PRIOR, "release " + PRIOR)
        self.git_raw("tag", "v" + PRIOR)
        self.commit_pom(VERSION, "prepare " + VERSION)
        self.git_raw("push", "-q", "origin", "main", "--tags")
        self.git_raw("fetch", "-q", "origin")
        self.git_raw("branch", "-q", "--set-upstream-to=origin/main", "main")

    # ------------------------------------------------------------- repository helpers

    def git_raw(self, *args, **kwargs):
        cwd = kwargs.get("cwd", self.work)
        result = subprocess.run([REAL_GIT] + list(args), cwd=str(cwd), env=self.env, stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE)
        if result.returncode != 0:
            raise AssertionError("git %s failed: %s" % (" ".join(args), result.stderr.decode()))
        return result.stdout.decode().strip()

    def commit_pom(self, version, message, *, kit_version=None):
        (self.work / "pom.xml").write_text(POM_TEMPLATE.format(version=version))
        (self.work / "testkit").mkdir(exist_ok=True)
        raw = (REPO_ROOT / "testkit/pom.xml").read_bytes()
        kit_pom, count = re.subn(
            rb"(<artifactId>ultitools-testkit</artifactId>\s*<version>)[^<]+(</version>)",
            lambda match: match[1] + (kit_version or version).encode() + match[2], raw, count=1,
        )
        if count != 1:
            raise AssertionError("testkit/pom.xml has no project version to pin")
        (self.work / "testkit/pom.xml").write_bytes(kit_pom)
        self.git_raw("add", "-A")
        self.git_raw("commit", "-q", "-m", message)

    def head(self):
        return self.git_raw("rev-parse", "HEAD")

    def advance_origin(self):
        """Another actor moves origin/main after preparation."""
        other = self.root / "other"
        self.git_raw("clone", "-q", str(self.origin), str(other), cwd=self.root)
        (other / "NOTICE").write_text("moved\n")
        self.git_raw("add", "NOTICE", cwd=other)
        self.git_raw("commit", "-q", "-m", "move main", cwd=other)
        self.git_raw("push", "-q", "origin", "main", cwd=other)

    def tag_origin(self, tag, commit):
        self.git_raw("--git-dir", str(self.origin), "tag", tag, commit, cwd=self.root)

    # ------------------------------------------------------------------ fake GitHub

    def gh_state_data(self):
        path = self.gh_state / "state.json"
        return json.loads(path.read_text()) if path.exists() else {"releases": {}}

    def add_release(self, tag, target, assets, draft=False):
        state = self.gh_state_data()
        state["releases"][tag] = {"target": target, "draft": draft, "prerelease": False, "title": "pre-existing",
                                  "notes": "", "assets": sorted(assets)}
        folder = self.gh_state / "assets" / tag
        folder.mkdir(parents=True, exist_ok=True)
        for name, data in assets.items():
            (folder / name).write_bytes(data)
        (self.gh_state / "state.json").write_text(json.dumps(state, indent=2, sort_keys=True))

    def release_assets(self, tag=TAG):
        folder = self.gh_state / "assets" / tag
        rel = self.gh_state_data()["releases"].get(tag)
        if rel is None:
            return None
        return {name: sha256_file(folder / name) for name in rel["assets"]}

    # ----------------------------------------------------------------------- calls

    def calls(self, tool=None, raw=False):
        """The logged argument lists. Unless raw, gh's ``--repo <owner/name>`` pair (which the fake gh requires
        on every release call) is dropped, so positional checks read the call itself."""
        entries = [json.loads(line) for line in self.log.read_text().splitlines() if line.strip()]
        result = []
        for e in entries:
            if tool is not None and e["tool"] != tool:
                continue
            argv = list(e["argv"])
            if not raw and e["tool"] == "gh" and "--repo" in argv:
                at = argv.index("--repo")
                del argv[at:at + 2]
            result.append(argv)
        return result

    def gh_writes(self):
        return [argv for argv in self.calls("gh")
                if len(argv) > 1 and argv[0] == "release" and argv[1] in ("create", "upload", "edit", "delete")]

    def run_release(self, *args, **kwargs):
        env = dict(self.env)
        env.update(kwargs.get("env", {}))
        script = self.work / ".github/scripts/release.sh"
        return subprocess.run([BASH, str(script)] + list(args), cwd=kwargs.get("cwd", self.work), env=env,
                              stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              timeout=180)

    def run_helper(self, *args):
        return subprocess.run([sys.executable, "-I", str(HELPER)] + list(args), cwd=str(self.work),
                              env=self.env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE, timeout=60)

    # -------------------------------------------------------------------- receipts

    def write_receipts(self, manifest_path, authority_overrides=None, scope_overrides=None, uat_overrides=None,
                       gate_overrides=None, response_text=None, *, framework_only=False):
        """Bind publication authority to both manifests; bind UAT only to the framework."""
        manifest_path = Path(manifest_path)
        manifest = json.loads(manifest_path.read_text())
        manifest_sha = sha256_file(manifest_path)
        primary_sha = manifest["sha256"]
        head = manifest["source_head"]
        question = ("Publish UltiTools-API %s exactly as prepared? Test kit not published." % VERSION
                    if "testkit_skip" in manifest else
                    "Publish UltiTools-API and ultitools-testkit %s exactly as prepared?" % VERSION)
        question = (authority_overrides or {}).get("question", question)
        text = response_text or ("Question: %s\nAnswer: %s.\n"
                                 "Accepted blocked UAT rows: row-a, row-b, row-c.\n" % (question, APPROVAL_QUOTE))

        def artifacts(record):
            return [{key: item[key] for key in ("bytes", "filename", "sha256")} for item in record["artifacts"]]
        response = self.receipts / "response-framework-publish.txt"
        response.write_text(text)
        evidence = self.receipts / "evidence.txt"
        evidence.write_text("retained gate evidence\n")
        ref = {"path": "evidence.txt", "sha256": sha256_file(evidence)}
        scope = {
            "repo": REPO, "source_head": head, "product_tree": manifest["product_tree"],
            "version": manifest["version"], "manifest_sha256": manifest_sha,
            "artifacts": artifacts(manifest),
            "destinations": ["GitHub", "MavenCentral"],
            "allowed_actions": ["central-publish", "release", "tag"],
        }
        if not framework_only:
            kit_manifest = manifest_path.with_name(KIT_MANIFEST)
            scope["testkit"] = {"manifest_sha256": sha256_file(kit_manifest),
                                "artifacts": artifacts(json.loads(kit_manifest.read_text()))}
        scope.update(scope_overrides or {})
        authority = {
            "schema": "phase21-authority/1", "evidence_state": "observed", "action": "framework-publish",
            "repo": REPO, "question": question, "decision": "publish",
            "response_decision_quote": APPROVAL_QUOTE,
            "human_response": {"path": response.name, "sha256": sha256_file(response),
                               "received_at": "2026-10-19T00:00:00Z"},
            "scope": scope,
        }
        authority.update(authority_overrides or {})
        gates = [
            {"gate": "ci", "status": "pass", "head": head, "evidence": ref, "configured_checks": ["test"],
             "observed_checks": [{"name": "test", "head": head, "conclusion": "success"}]},
            {"gate": "codacy", "status": "pass", "head": head, "evidence": ref, "configured": True},
            {"gate": "codex-review", "status": "pass", "head": head, "evidence": ref, "model": "gpt-6.1-sol",
             "effort": "high", "runs": 1},
            {"gate": "own-review", "status": "pass", "head": head, "evidence": ref, "independent": True},
            {"gate": "tests", "status": "pass", "head": head, "evidence": ref},
            {"gate": "uat", "status": "pass", "head": head, "evidence": ref, "independent": True,
             "saw_review_output": False, "artifact_sha256": primary_sha, "release_authorized": False},
            {"gate": "verification", "status": "pass", "head": head, "evidence": ref, "independent": True},
        ]
        for name, change in (gate_overrides or {}).items():
            for entry in gates:
                if entry["gate"] == name:
                    if change is None:
                        gates.remove(entry)
                    else:
                        entry.update(change)
                    break
        uat = {"schema": "phase21-gates/1", "evidence_state": "observed", "repo": REPO, "source_head": head,
               "candidate_sha256": primary_sha, "manifest_sha256": manifest_sha, "release_authorized": False,
               "gates": gates}
        uat.update(uat_overrides or {})
        authority_path = self.receipts / "framework-publish.json"
        uat_path = self.receipts / "gates.json"
        authority_path.write_text(json.dumps(authority, indent=2, sort_keys=True))
        uat_path.write_text(json.dumps(uat, indent=2, sort_keys=True))
        return authority_path, uat_path

    def cleanup(self):
        for path in self.root.rglob("*"):
            if not path.is_symlink():
                try:
                    path.chmod(0o700 if path.is_dir() else 0o600)
                except OSError:
                    pass
        shutil.rmtree(str(self.root), ignore_errors=True)


SHELL_TOP_LEVEL_MARKER = re.compile(r"^(?:[A-Za-z_][A-Za-z0-9_]*\(\) \{|# -{3,})", re.M)


def shell_function(text, name):
    """Return the complete top-level definition of the shell function ``name`` in ``text``.

    The definition runs from its ``name() {`` line to the next explicit top-level marker (another
    function definition or a ``# ---`` section rule), not to the first column-0 ``}``, so a brace at
    column 0 inside the body (a here-document line, for example) cannot silently truncate it. The
    extracted text must end with the function's own closing ``}``; anything else between the
    function and the next marker (a stray top-level command) fails loudly instead of being run.
    """
    start = re.search(r"^%s\(\) \{$" % re.escape(name), text, re.M)
    if start is None:
        raise AssertionError("no top-level definition of %s()" % name)
    end = SHELL_TOP_LEVEL_MARKER.search(text, start.end())
    chunk = text[start.start():end.start() if end else len(text)].rstrip()
    if not chunk.endswith("\n}"):
        raise AssertionError("%s() is not followed directly by a top-level marker" % name)
    return chunk + "\n"


class HandoffTestCase(unittest.TestCase):

    def setUp(self):
        self.fx = ReleaseFixture()
        self.addCleanup(self.fx.cleanup)
        self.retain = self.fx.root / "retained" / VERSION
        self.retain.parent.mkdir()

    def prepare(self, **kwargs):
        return self.fx.run_release("--prepare", str(self.retain), **kwargs)

    def prepared(self):
        result = self.prepare()
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        return self.retain / MANIFEST

    def publish(self, manifest, authority, uat, *extra, **kwargs):
        env = {"FAKE_MVN_FORBID": "1"}
        env.update(kwargs.pop("env", {}))
        return self.fx.run_release("--publish-approved", str(manifest), "--authority-receipt", str(authority),
                                   "--uat-receipt", str(uat), "--notes", "Release notes.", "--yes", *extra,
                                   env=env, **kwargs)

    def assert_no_build(self):
        builds = [argv for argv in self.fx.calls("mvn") if "verify" in argv or "package" in argv
                  or "deploy" in argv or "install" in argv]
        self.assertEqual(builds, [], "publish-approved must never run a Maven build")
        self.assertEqual(self.fx.calls("mvn"), [], "publish-approved must not invoke Maven at all")

    def assert_blocked_without_writes(self, result, needle=None):
        output = result.stdout.decode()
        self.assertNotEqual(result.returncode, 0, output)
        self.assertEqual(self.fx.gh_writes(), [], "a blocked run must not write to GitHub: " + output)
        if needle is not None:
            self.assertIn(needle, output)


class ReleaseReadmeTests(HandoffTestCase):

    def write_readmes(self, english="Released `7.1.0`.\n", chinese="已发布 `7.1.0`。\n"):
        (self.fx.work / "README.md").write_text(english, encoding="utf-8")
        (self.fx.work / "README.zh-CN.md").write_text(chinese, encoding="utf-8")

    def check_readmes(self, version=VERSION):
        helper = runpy.run_path(str(HELPER))
        problems = helper["Problems"]()
        helper["check_release_readmes"](self.fx.work, version, problems)
        return problems

    def test_readme_check_rejects_leftovers_in_both_readmes(self):
        self.write_readmes(
            english="Release notes\nUse `2.1.0-SNAPSHOT`.\n"
                    "[Testing](https://github.com/UltiKits/UltiTools-Dev-Doc/blob/alpha/guide/testing.md)\n",
            chinese="[错误码](https://dev.ultikits.com/zh/v7.1.0-SNAPSHOT/guide/errors)\n"
                    "[指南]: https://raw.githubusercontent.com/UltiKits/UltiTools-Dev-Doc/refs/heads/alpha/guide.md\n",
        )
        self.assertEqual([(code, detail.split(": ", 1)[0]) for code, detail in self.check_readmes().items], [
            ("readme_snapshot", "README.md:2"),
            ("readme_prerelease_docs", "README.md:3"),
            ("readme_snapshot", "README.zh-CN.md:1"),
            ("readme_prerelease_docs", "README.zh-CN.md:2"),
        ])

    def test_readme_check_rejects_standalone_central_snapshot_repository_url(self):
        self.write_readmes(english="https://central.sonatype.com/repository/maven-snapshots/\n")
        self.assertEqual([code for code, _ in self.check_readmes().items], ["readme_snapshot_repository"])

    def test_readme_check_rejects_lowercase_snapshot_and_github_edit_link(self):
        self.write_readmes(english="`7.2.0-snapshot`\n"
                                  "https://www.github.com/UltiKits/UltiTools-Dev-Doc/edit/alpha/guide.md\n")
        self.assertEqual([code for code, _ in self.check_readmes().items], [
            "readme_snapshot", "readme_prerelease_docs",
        ])

    def test_readme_check_accepts_released_docs_and_unrelated_branch_links(self):
        self.write_readmes(
            english="[Released](https://github.com/UltiKits/UltiTools-Dev-Doc/blob/master/guide.md)\n"
                    "[Release branch](https://github.com/UltiKits/UltiTools-Dev-Doc/tree/alpha-notes)\n"
                    "[Unrelated](https://github.com/other/other-docs/tree/alpha)\n",
            chinese="[错误码](https://dev.ultikits.com/zh/guide/errors)\n",
        )
        self.assertFalse(self.check_readmes())

    def test_readme_check_requires_both_readmes(self):
        (self.fx.work / "README.zh-CN.md").unlink()
        self.assertTrue(any("README.zh-CN.md" in detail for _, detail in self.check_readmes().items))

    def test_readme_allowlist_applies_only_to_exact_lines_in_the_named_readme(self):
        helper = runpy.run_path(str(HELPER))
        allowed = "Historical example: `7.0.0-SNAPSHOT`"
        with patch.dict(helper["RELEASE_README_ALLOWLIST"], {"README.md": {allowed}}):
            self.write_readmes(english=allowed + "\n")
            accepted = helper["Problems"]()
            helper["check_release_readmes"](self.fx.work, VERSION, accepted)
            self.assertFalse(accepted)

            self.write_readmes(english=allowed + " and `7.1.0-SNAPSHOT`\n", chinese=allowed + "\n")
            rejected = helper["Problems"]()
            helper["check_release_readmes"](self.fx.work, VERSION, rejected)
            self.assertEqual([detail.split(":", 1)[0] for _, detail in rejected.items],
                             ["README.md", "README.zh-CN.md"])

    def checkout_historical_readmes(self, revision, align_version=False):
        for filename in ("README.md", "README.zh-CN.md"):
            readme = subprocess.check_output([REAL_GIT, "-C", str(REPO_ROOT), "show", f"{revision}:{filename}"],
                                             env=self.fx.env)
            if align_version:
                readme = readme.replace(revision[1:].encode(), VERSION.encode())
            (self.fx.work / filename).write_bytes(readme)
        self.fx.git_raw("add", "README.md", "README.zh-CN.md")
        self.fx.git_raw("commit", "-q", "-m", "Historic release READMEs")
        self.fx.git_raw("push", "-q", "origin", "main")

    def test_prepare_rejects_prerelease_readmes_before_build(self):
        self.checkout_historical_readmes("142a2f832^")
        result = self.prepare()
        self.assert_blocked_without_writes(result, "readme_snapshot")
        self.assertIn("README.md:", result.stdout.decode())
        self.assertIn("README.zh-CN.md:", result.stdout.decode())
        self.assertEqual([argv for argv in self.fx.calls("mvn") if "help:evaluate" not in argv], [])
        self.assertFalse(self.retain.exists())

    def test_only_release_references_are_checked(self):
        self.write_readmes(
            english="Since UltiTools-API 7.3.0, see Paper 26.3.0.\n"
                    "<groupId>other</groupId><artifactId>other</artifactId><version>1.0.0</version>\n"
                    "compileOnly 'com.ultikits:UltiTools-API:7.7.3'\n"
                    "https://central.sonatype.com/artifact/com.ultikits/UltiTools-API/7.7.3 "
                    "https://img.shields.io/badge/Maven_Central-7.7.3-blue\n",
            chinese="早在 7.0.0 就已支持。\n"
                    "`com.ultikits:ultitools-testkit:7.7.3`\n"
                    "https://dev.ultikits.com/zh/guide/release-notes/7.7.3\n"
                    "https://dev.ultikits.com/api/7.7.3/index.html\n",
        )
        self.assertFalse(self.check_readmes("7.7.3"))
        self.assertEqual(self.check_readmes("7.7.4").items, [
            ("readme_version", f"{location}: expected 7.7.4, found 7.7.3")
            for location in ("README.md:3", "README.md:4", "README.zh-CN.md:2", "README.zh-CN.md:3",
                             "README.zh-CN.md:4")
        ])

    def test_framework_jar_filename_must_match_even_when_link_is_current(self):
        self.write_readmes(
            english="https://github.com/UltiKits/UltiTools-Reborn/releases/tag/v7.7.4\n"
                    "Download `UltiTools-API-7.7.3.jar`.\n",
            chinese="`target/UltiTools-API-7.7.4.jar` 和 `other-UltiTools-API-7.0.0.jar`\n",
        )
        self.assertEqual(self.check_readmes("7.7.4").items, [
            ("readme_version", "README.md:2: expected 7.7.4, found 7.7.3")
        ])

    def test_same_numeric_prefix_is_not_a_matching_release(self):
        self.write_readmes(english="com.ultikits:UltiTools-API:7.7.4-rc1\n")
        self.assertEqual(self.check_readmes("7.7.4").items, [
            ("readme_version", "README.md:1: expected 7.7.4, found 7.7.4-rc1")
        ])

    def test_prepare_blocks_stale_v7_7_3_readmes_before_build(self):
        self.checkout_historical_readmes("v7.7.3")
        self.assertFalse(self.check_readmes("7.7.3"))
        self.assertIn(("readme_version", "README.md:161: expected 7.7.4, found 7.7.3"),
                      self.check_readmes("7.7.4").items)
        result = self.prepare()
        self.assert_blocked_without_writes(result, "readme_version")
        for location in ("README.md:161:", "README.zh-CN.md:157:", "README.md:22:", "README.zh-CN.md:22:"):
            self.assertIn(location, result.stdout.decode())
        self.assertFalse(self.retain.exists())
        self.assertFalse(any("verify" in argv for argv in self.fx.calls("mvn")))

    def write_agent_doc(self, name, text):
        page = self.fx.work / "src/main/agent-docs" / name
        page.parent.mkdir(parents=True, exist_ok=True)
        page.write_text(text, encoding="utf-8")

    def test_packaged_agent_docs_must_link_to_the_release(self):
        self.write_readmes()
        repository = "https://github.com/UltiKits/UltiTools-Reborn"
        self.write_agent_doc("errors/ULTI-1.md", f"# One\n\nSee [policy]({repository}/blob/v7.7.3/COMPATIBILITY.md).\n")
        self.write_agent_doc("README.md", f"[Notes]({repository}/tree/v7.7.3)\n"
                                          f"[Main]({repository}/blob/main/README.md)\n"
                                          "[Other](https://github.com/other/project/blob/v1.0.0/README.md)\n"
                                          "Changed in 7.0.0; `7.0.0-SNAPSHOT` was never released.\n")
        self.assertFalse(self.check_readmes("7.7.3"))
        self.assertEqual(self.check_readmes("7.7.4").items, [
            ("agent_docs_version", f"src/main/agent-docs/{location}: expected 7.7.4, found 7.7.3")
            for location in ("README.md:1", "errors/ULTI-1.md:3")
        ])

    def test_unpackaged_dot_files_in_agent_docs_are_ignored(self):
        self.write_readmes()
        self.write_agent_doc("errors/ULTI-1.md", "# One\n")
        (self.fx.work / "src/main/agent-docs/.DS_Store").write_bytes(b"\x00\x01Bud1\xff")
        self.assertFalse(self.check_readmes())

    def test_all_tag_link_forms_are_checked(self):
        self.write_readmes()
        for link in ("github.com/UltiKits/UltiTools-Reborn/blob/refs/tags/v7.7.3/README.md",
                     "raw.githubusercontent.com/UltiKits/UltiTools-Reborn/v7.7.3/README.md",
                     "raw.githubusercontent.com/UltiKits/UltiTools-Reborn/refs/tags/v7.7.3/README.md"):
            with self.subTest(link=link):
                self.write_agent_doc("page.md", f"https://{link}\n")
                self.assertFalse(self.check_readmes("7.7.3"))
                self.assertEqual(self.check_readmes("7.7.4").items, [
                    ("agent_docs_version", "src/main/agent-docs/page.md:1: expected 7.7.4, found 7.7.3")
                ])

    def test_checked_agent_docs_are_the_packaged_directory(self):
        directory = runpy.run_path(str(HELPER))["RELEASE_AGENT_DOCS"]
        self.assertTrue(any((REPO_ROOT / directory).rglob("*.md")))
        self.assertIn(f"<directory>{directory}</directory>", (REPO_ROOT / "pom.xml").read_text(encoding="utf-8"))

    def test_readme_file_links_must_match_the_release(self):
        self.write_readmes(english="https://github.com/UltiKits/UltiTools-Reborn/blob/v7.7.3/COMPATIBILITY.md\n")
        self.assertEqual(self.check_readmes("7.7.4").items, [
            ("readme_version", "README.md:1: expected 7.7.4, found 7.7.3")
        ])

    def test_prepare_blocks_stale_agent_docs_before_build(self):
        page = "src/main/agent-docs/errors/ULTI-6011.md"
        self.write_agent_doc("errors/ULTI-6011.md",
                             "https://github.com/UltiKits/UltiTools-Reborn/blob/v7.0.0/COMPATIBILITY.md\n")
        self.fx.git_raw("add", page)
        self.fx.git_raw("commit", "-q", "-m", "Stale agent docs")
        self.fx.git_raw("push", "-q", "origin", "main")
        result = self.prepare()
        self.assert_blocked_without_writes(result, "agent_docs_version")
        self.assertIn(f"{page}:1: expected {VERSION}, found 7.0.0", result.stdout.decode())
        self.assertFalse(self.retain.exists())
        self.assertFalse(any("verify" in argv for argv in self.fx.calls("mvn")))

    def test_prepare_accepts_matching_readmes_from_outside_checkout(self):
        self.checkout_historical_readmes("v7.1.0", align_version=True)
        result = self.prepare(cwd=self.fx.origin)
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        self.assertTrue((self.retain / MANIFEST).is_file())
        self.assertEqual(self.fx.gh_writes(), [])


class ReleaseCompatibilityTests(HandoffTestCase):

    def write_compatibility(self, document, page="6.3"):
        (self.fx.work / f"compatibility/{page}.md").write_text(document, encoding="utf-8")
        self.fx.git_raw("add", "compatibility")
        self.fx.git_raw("commit", "-q", "-m", "Update compatibility notes")
        self.fx.git_raw("push", "-q", "origin", "main")
        self.fx.log.write_text("")

    def test_prepare_rejects_incomplete_compatibility_before_build(self):
        for document, diagnostic in (
            ("# 6.3\n## API\n_No entries yet._\n## Configuration\n<!-- TODO: fill in -->\n",
             "compatibility_placeholder"),
            ("# 6.3\n## Configuration\nConfig.\n## API\nChanges.\n", "compatibility_section_order"),
            ("# 6.2\n## API\n## Configuration\nChanges.\n", "compatibility_release_section"),
        ):
            with self.subTest(diagnostic=diagnostic):
                self.write_compatibility(document)
                retain = self.retain.parent / diagnostic
                result = self.fx.run_release("--prepare", str(retain))
                self.assert_blocked_without_writes(result, diagnostic)
                self.assertEqual([argv for argv in self.fx.calls("mvn") if "help:evaluate" not in argv], [])
                self.assertFalse(retain.exists())
                if diagnostic == "compatibility_placeholder":
                    self.assertIn("compatibility/6.3.md:3:", result.stdout.decode())
                    self.assertIn("compatibility/6.3.md:5:", result.stdout.decode())

    def test_prepare_rejects_a_missing_compatibility_page_before_build(self):
        self.fx.git_raw("rm", "-q", "compatibility/6.3.md")
        self.fx.git_raw("commit", "-q", "-m", "Remove compatibility notes")
        self.fx.git_raw("push", "-q", "origin", "main")
        self.fx.log.write_text("")
        result = self.fx.run_release("--prepare", str(self.retain))
        self.assert_blocked_without_writes(result, "compatibility_release_section")
        self.assertIn("compatibility/6.3.md is missing", result.stdout.decode())
        self.assertFalse(self.retain.exists())

    def test_prepare_accepts_ordered_compatibility_and_ignores_other_versions(self):
        self.write_compatibility("# 6.4\n## Draft\n_No entries yet._\n", page="6.4")
        self.write_compatibility(
            "# 6.3\n## API\nChanges.\n```markdown\n# Sample\n## Example heading\n```\n"
            "### Detail\n## Configuration\nConfig.\n"
        )
        self.prepared()
        self.assertEqual(self.fx.gh_writes(), [])


class ReleaseCompatibilityDocumentTests(unittest.TestCase):

    def test_only_standalone_markers_and_unfinished_bullet_entries_are_placeholders(self):
        helper = runpy.run_path(str(HELPER))
        with tempfile.TemporaryDirectory() as directory:
            checkout = Path(directory)
            (checkout / "compatibility").mkdir()
            (checkout / "compatibility/section-order.json").write_text('{"7.5": ["API"]}')
            (checkout / "compatibility/7.5.md").write_text(
                "# 7.5\n## API\nThere are no entries yet for optional integrations.\n"
                "- **First.** TODO\n_No entries yet._\n- **Second.** TODO markers remain valid prose.\n"
                "- **X**. TODO\n1. **X.** TODO\n- **A.** **B.** TODO\n"
            )
            problems = helper["Problems"]()
            helper["check_release_compatibility"](checkout, "7.5.0", problems)
        self.assertEqual(problems.items, [
            ("compatibility_placeholder", "compatibility/7.5.md:4: placeholder in the 7.5 notes"),
            ("compatibility_placeholder", "compatibility/7.5.md:5: placeholder in the 7.5 notes"),
            ("compatibility_placeholder", "compatibility/7.5.md:7: placeholder in the 7.5 notes"),
            ("compatibility_placeholder", "compatibility/7.5.md:8: placeholder in the 7.5 notes"),
            ("compatibility_placeholder", "compatibility/7.5.md:9: placeholder in the 7.5 notes"),
        ])

    def test_every_recorded_page_matches_its_order(self):
        helper = runpy.run_path(str(HELPER))
        order = json.loads((REPO_ROOT / "compatibility/section-order.json").read_text(encoding="utf-8"))
        self.assertIn("7.4", order)
        for minor in order:
            with self.subTest(minor=minor):
                problems = helper["Problems"]()
                helper["check_release_compatibility"](REPO_ROOT, minor + ".0", problems)
                self.assertEqual(problems.items, [])


class TracerHandoffTests(HandoffTestCase):
    """Task 1: one real prepare and retained-asset publication path under a fake remote."""

    def test_fakes_shadow_real_tools(self):
        result = subprocess.run([BASH, "-c", "command -v mvn; command -v gh; command -v git"], env=self.fx.env,
                                stdout=subprocess.PIPE, timeout=30)
        resolved = result.stdout.decode().split()
        self.assertEqual(resolved, [str(self.fx.bin / "mvn"), str(self.fx.bin / "gh"), str(self.fx.bin / "git")])

    def test_framework_only_prepare_retains_skip_and_never_builds_testkit(self):
        banner = "FRAMEWORK ONLY: This release does NOT publish the test kit."
        result = self.fx.run_release("--prepare", str(self.retain), "--framework-only", "Urgent fix")
        output = result.stdout.decode()
        self.assertEqual(result.returncode, 0, output)
        self.assertEqual(output.splitlines()[0], banner)
        self.assertEqual(output.count(banner), 2)
        manifest = json.loads((self.retain / MANIFEST).read_text())
        self.assertEqual(manifest["testkit_skip"], {
            "coordinate": f"com.ultikits:ultitools-testkit:{VERSION}",
            "reason": "Urgent fix", "backfill": "pending",
        })
        self.assertEqual({p.name for p in self.retain.iterdir()},
                         {a["filename"] for a in manifest["artifacts"]} | {MANIFEST})
        self.assertTrue(self.fx.calls("mvn"))
        self.assertFalse(any("testkit/pom.xml" in argv for argv in self.fx.calls("mvn")))
        self.assertEqual(self.fx.gh_writes(), [])

    def test_framework_only_publish_uses_recorded_choice_and_accepts_framework_receipts(self):
        result = self.fx.run_release("--prepare", str(self.retain), "--framework-only", "Urgent fix")
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        manifest = self.retain / MANIFEST
        authority, uat = self.fx.write_receipts(manifest, framework_only=True)
        before = self.fx.calls("mvn")
        published = self.fx.run_release("--publish-approved", str(manifest), "--authority-receipt", str(authority),
                                        "--uat-receipt", str(uat), "--notes", "Fixture release", "--dry-run")
        output = published.stdout.decode()
        self.assertEqual(published.returncode, 0, output)
        self.assertEqual(output.splitlines()[0], "FRAMEWORK ONLY: This release does NOT publish the test kit.")
        self.assertEqual(output.count("This release does NOT publish the test kit."), 2)
        self.assertIn("  testkit     NOT published (framework-only)", output)
        self.assertEqual(before, self.fx.calls("mvn"))
        self.assertEqual(self.fx.gh_writes(), [])

    def test_framework_only_requires_a_short_nonempty_single_line_reason(self):
        for reason in ("", "  ", "one\ntwo", "one\u00a0two", "--yes", "x" * 241):
            with self.subTest(reason=reason):
                result = self.fx.run_release("--prepare", str(self.retain), "--framework-only", reason)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("--framework-only requires a short reason", result.stdout.decode())
        self.assertFalse(self.fx.calls("mvn"))

    def test_prepare_runs_the_dependency_alignment_check_before_building(self):
        result = self.prepare(env={"FAKE_ALIGNMENT": "mismatch"})
        self.assertNotEqual(result.returncode, 0, result.stdout.decode())
        self.assertIn("fixture alignment refused", result.stdout.decode())
        self.assertFalse(any("verify" in argv for argv in self.fx.calls("mvn")))

    def test_prepare_refuses_missing_or_non_equivalent_testkit_flatten_output(self):
        for variant, diagnostic in (("kit-pom-missing", "file_missing"),
                                    ("kit-pom-changed-dependency", "testkit_pom_changed_model")):
            with self.subTest(variant=variant):
                result = self.prepare(env={"FAKE_MVN_VARIANT": variant})
                self.assert_blocked_without_writes(result, diagnostic)
                self.assertFalse(self.retain.exists())

    def test_framework_only_question_must_name_the_excluded_test_kit(self):
        prepared = self.fx.run_release("--prepare", str(self.retain), "--framework-only", "Urgent fix")
        self.assertEqual(prepared.returncode, 0, prepared.stdout.decode())
        manifest = self.retain / MANIFEST
        authority, uat = self.fx.write_receipts(manifest, framework_only=True,
                                                authority_overrides={"question": "Publish the release?"})
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "authority_testkit_skip")

    def test_framework_only_question_refuses_a_negated_or_questioned_exclusion(self):
        prepared = self.fx.run_release("--prepare", str(self.retain), "--framework-only", "Urgent fix")
        self.assertEqual(prepared.returncode, 0, prepared.stdout.decode())
        manifest = self.retain / MANIFEST
        for question in ('Publish both artifacts? It is not true that the test kit not published clause applies.',
                         'Publish the framework? Test kit not published?',
                         'Is the statement "Test kit not published." false?'):
            with self.subTest(question=question):
                authority, uat = self.fx.write_receipts(manifest, framework_only=True,
                                                        authority_overrides={"question": question})
                self.assert_blocked_without_writes(self.publish(manifest, authority, uat, "--dry-run"),
                                                   "authority_testkit_skip")

    def test_framework_only_question_accepts_full_width_sentence_boundaries(self):
        prepared = self.fx.run_release("--prepare", str(self.retain), "--framework-only", "Urgent fix")
        self.assertEqual(prepared.returncode, 0, prepared.stdout.decode())
        manifest = self.retain / MANIFEST
        for question in ("UltiTools-API 7.7.1 是否发布？Test kit not published.",
                         "只发布框架（已保留文件，不能删除）。 Test kit not published.",
                         "请只发布框架！Test kit not published."):
            with self.subTest(question=question):
                authority, uat = self.fx.write_receipts(manifest, framework_only=True,
                                                        authority_overrides={"question": question})
                published = self.publish(manifest, authority, uat, "--dry-run")
                self.assertEqual(published.returncode, 0, published.stdout.decode())
        self.assertEqual(self.fx.gh_writes(), [])

    def test_prepare_rejects_missing_dialog_pack(self):
        self.assert_blocked_without_writes(self.prepare(env={"FAKE_MVN_VARIANT": "missing-pack"}), "file_missing")
        self.assertFalse(self.retain.exists())

    def test_prepare_rejects_wrong_dialog_pack_digest(self):
        self.assert_blocked_without_writes(self.prepare(env={"FAKE_MVN_VARIANT": "wrong-pack"}), "pack_digest")
        self.assertFalse(self.retain.exists())

    def test_prepare_rejects_extra_dialog_pack(self):
        self.assert_blocked_without_writes(self.prepare(env={"FAKE_MVN_VARIANT": "extra-pack"}), "unexpected_asset")
        self.assertFalse(self.retain.exists())

    def test_prepare_rejects_a_missing_or_unusable_demo_module(self):
        for variant, code in (("missing-demo", "file_missing"), ("demo-without-descriptor", "demo_jar")):
            with self.subTest(variant=variant):
                self.assert_blocked_without_writes(self.prepare(env={"FAKE_MVN_VARIANT": variant}), code)
                self.assertFalse(self.retain.exists())

    def test_publish_refuses_a_candidate_without_its_demo_module(self):
        self.assertEqual(self.prepare().returncode, 0)
        manifest = self.retain / MANIFEST
        authority, uat = self.fx.write_receipts(manifest)
        (self.retain / DEMO).unlink()
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "file_missing")

    def test_prepare_builds_the_demo_module_against_the_candidate(self):
        for options in ((), ("--framework-only", "Urgent fix")):
            with self.subTest(options=options):
                fixture = ReleaseFixture()
                self.addCleanup(shutil.rmtree, str(fixture.root), True)
                result = fixture.run_release("--prepare", str(fixture.root / "retained"), *options)
                self.assertEqual(result.returncode, 0, result.stdout.decode())
                calls = fixture.calls("mvn")
                demo, = [argv for argv in calls if "examples/demo-module/pom.xml" in argv]
                install, = [argv for argv in calls if any(arg.endswith(":install-file") for arg in argv)]
                self.assertLess(calls.index(install), calls.index(demo))
                self.assertIn("-Dultitools.version=" + VERSION, demo)
                built = fixture.work / "examples/demo-module/target/demo-module-1.0.0.jar"
                self.assertEqual((fixture.root / "retained" / DEMO).read_bytes(), built.read_bytes())

    def test_prepare_retains_exact_files_and_creates_no_release(self):
        result = self.prepare()
        output = result.stdout.decode()
        self.assertEqual(result.returncode, 0, output)
        verify_calls = [argv for argv in self.fx.calls("mvn") if "verify" in argv]
        self.assertEqual(len(verify_calls), 2)
        framework_verify, kit_verify = verify_calls
        self.assertEqual(framework_verify, ["-B", "-Pcentral-publishing", "clean", "verify"])
        self.assertEqual(kit_verify[:3], ["-B", "-f", "testkit/pom.xml"])
        self.assertEqual(kit_verify[4:6], ["clean", "verify"])
        calls = self.fx.calls("mvn")
        install, = [argv for argv in calls if any(arg.endswith(":install-file") for arg in argv)]
        self.assertLess(calls.index(framework_verify), calls.index(install))
        self.assertLess(calls.index(install), calls.index(kit_verify))
        self.assertIn("-Dfile=target/" + PRIMARY, install)
        self.assertIn("-DpomFile=.flattened-pom.xml", install)
        local_repo, = [arg.split("=", 1)[1] for arg in install if arg.startswith("-DlocalRepositoryPath=")]
        self.assertEqual(kit_verify[3], "-Dmaven.repo.local=" + local_repo)
        self.assertEqual(sorted(p.name for p in self.retain.iterdir()), sorted(RELEASE_ASSETS))
        target = self.fx.work / "target"
        self.assertEqual((self.retain / PRIMARY).read_bytes(), (target / PRIMARY).read_bytes())
        self.assertEqual((self.retain / SOURCES).read_bytes(), (target / SOURCES).read_bytes())
        self.assertEqual((self.retain / JAVADOC).read_bytes(), (target / JAVADOC).read_bytes())
        for name in (PANEL, CONTROLS):
            self.assertEqual((self.retain / name).read_bytes(), (target / name).read_bytes())
        retained_pom = (self.retain / POM).read_bytes()
        self.assertEqual(retained_pom, (self.fx.work / ".flattened-pom.xml").read_bytes())
        self.assertNotEqual(retained_pom, (self.fx.work / "pom.xml").read_bytes())
        self.assertNotIn(b"<dependencies>", retained_pom)
        # GitHub Packages gets the flattened POM with only the project artifactId lower-cased.
        lower = retained_pom.replace(b"<artifactId>UltiTools-API</artifactId>",
                                     b"<artifactId>ultitools-api</artifactId>")
        self.assertNotEqual(lower, retained_pom)
        self.assertEqual((self.retain / GHP_POM).read_bytes(), lower)
        kit = self.fx.work / "testkit"
        for name in (KIT_PRIMARY, KIT_SOURCES, KIT_JAVADOC):
            self.assertEqual((self.retain / name).read_bytes(), (kit / "target" / name).read_bytes())
        retained_kit_pom = (self.retain / KIT_POM).read_bytes()
        self.assertEqual(retained_kit_pom, (kit / ".flattened-pom.xml").read_bytes())
        self.assertIn(b"<dependencies>", retained_kit_pom)
        self.assertNotIn(b"\n    <repositories>", retained_kit_pom)
        self.assertEqual(self.fx.gh_writes(), [])
        self.assertIsNone(self.fx.release_assets())
        self.assertEqual(self.fx.git_raw("tag", "-l", TAG), "")
        self.assertEqual(self.fx.git_raw("--git-dir", str(self.fx.origin), "tag", "-l", TAG, cwd=self.fx.root), "")

    def test_prepare_refuses_hidden_untracked_files_before_build(self):
        self.fx.git_raw("config", "status.showUntrackedFiles", "no")
        (self.fx.work / "untracked-source.txt").write_text("not accepted\n")
        result = self.prepare()
        self.assert_blocked_without_writes(result, "The working tree is not clean")
        self.assertIn("?? untracked-source.txt", result.stdout.decode())
        self.assertEqual(self.fx.calls("mvn"), [])
        self.assertFalse(self.retain.exists())

    def test_prepare_refuses_untracked_output_and_names_path(self):
        self.fx.git_raw("config", "status.showUntrackedFiles", "no")
        result = self.prepare(env={"FAKE_MVN_VARIANT": "untracked-build-file"})
        self.assert_blocked_without_writes(result, "The build changed the working tree")
        self.assertIn("?? build/", result.stdout.decode())
        self.assertFalse(self.retain.exists())

    def test_prepare_then_publish_same_checkout_with_real_test_store_path(self):
        # The test that wrote this store under target/ now uses a per-test @TempDir (#698), so it leaves nothing
        # in the checkout; the release must still tolerate test output under the ignored target/ directory.
        source = (REPO_ROOT / "src/test/java/com/ultikits/ultitools/manager/PluginManagerAopWiringTest.java")
        self.assertIsNone(re.search(r'new JsonStore\("', source.read_text()),
                          "a JsonStore at a fixed checkout path would restore a previous run's data")
        store = "target/test-wireaop-json"
        result = self.prepare(env={"FAKE_MVN_VARIANT": "test-store-output", "FAKE_TEST_STORE": store})
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        manifest = self.retain / MANIFEST
        authority, uat = self.fx.write_receipts(manifest)
        result = self.publish(manifest, authority, uat)
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        self.assertEqual(self.fx.git_raw("status", "--porcelain"), "")
        self.assertEqual(sorted(self.fx.release_assets()), sorted(RELEASE_ASSETS))

    def test_prepare_refuses_tracked_changes_made_by_build(self):
        result = self.prepare(env={"FAKE_MVN_VARIANT": "dirty-tree"})
        self.assert_blocked_without_writes(result, "The build changed the working tree")
        self.assertIn(" M pom.xml", result.stdout.decode())
        self.assertFalse(self.retain.exists())
        self.assertEqual(self.fx.git_raw("status", "--porcelain"), "M pom.xml")

    def test_dry_run_refuses_untracked_output_and_names_path(self):
        result = self.fx.run_release("--dry-run", env={"FAKE_MVN_VARIANT": "untracked-build-file"})
        self.assert_blocked_without_writes(result, "?? build/")
        self.assertFalse(self.retain.exists())

    def test_prepare_manifest_binds_source_and_raw_bytes(self):
        manifest_path = self.prepared()
        manifest = json.loads(manifest_path.read_text())
        self.assertEqual(manifest["schema_version"], 1)
        self.assertEqual(manifest["repo"], REPO)
        self.assertEqual(manifest["group_id"], "com.ultikits")
        self.assertEqual(manifest["artifact_id"], "UltiTools-API")
        self.assertEqual(manifest["version"], VERSION)
        self.assertEqual(manifest["source_head"], self.fx.head())
        self.assertEqual(manifest["product_tree"], self.fx.git_raw("rev-parse", "HEAD^{tree}"))
        self.assertEqual(manifest["prior_served_version"], PRIOR)
        self.assertIsNone(manifest["identify_string"])
        self.assertEqual(manifest["plugin_api_version"], "26.3")
        self.assertEqual(manifest["filename"], PRIMARY)
        self.assertEqual(manifest["sha256"], sha256_file(self.retain / PRIMARY))
        self.assertEqual(manifest["bytes"], (self.retain / PRIMARY).stat().st_size)
        roles = {a["role"]: a for a in manifest["artifacts"]}
        self.assertEqual(sorted(roles), ["demo-module", "dialog-controls", "dialog-panel", "github-packages-pom",
                                         "javadoc", "pom", "primary", "sources"])
        self.assertEqual([a["filename"] for a in manifest["artifacts"]], sorted(PAYLOADS))
        for artifact in manifest["artifacts"]:
            path = self.retain / artifact["filename"]
            self.assertEqual(artifact["sha256"], sha256_file(path))
            self.assertEqual(artifact["bytes"], path.stat().st_size)
        raw = manifest_path.read_text()
        self.assertNotIn(str(self.fx.root), raw, "the public manifest must never carry a private path")
        self.assertEqual(raw, json.dumps(manifest, indent=2, sort_keys=True, ensure_ascii=True) + "\n")

    @staticmethod
    def framework_manifest_golden_bytes(raw, fixture, retained):
        # Normalize only values supplied by the moving checkout or its real flattened POM.
        # Use expected bytes, not values parsed out of the manifest; all structure, spacing,
        # line endings and the deterministic fixture JARs' sizes and digests remain pinned.
        for field, value in (("source_head", fixture.head()), ("product_tree", fixture.git_raw("rev-parse", "HEAD^{tree}"))):
            raw = raw.replace(f'  "{field}": "{value}",\n'.encode(), f'  "{field}": "<fixture>",\n'.encode())
        for name in (POM, GHP_POM):
            data = (retained / name).read_bytes()
            field = f'      "filename": "{name}",\n'
            raw = raw.replace(f'      "bytes": {len(data)},\n{field}'.encode(),
                              f'      "bytes": <fixture>,\n{field}'.encode())
            raw = raw.replace(sha256_bytes(data).encode(), b"<fixture-pom-digest>")
        return raw

    def test_framework_manifest_matches_the_golden(self):
        raw = self.prepared().read_bytes()
        golden = self.framework_manifest_golden_bytes(raw, self.fx, self.retain)
        # Includes the demo module, both dialog pack entries and the digests embedded in the fixture JAR.
        self.assertEqual(sha256_bytes(golden), "c11c161812d56a4af9a5caab291c8aa5a513e386c70ec378423848d80abd5a90")

    def test_prepare_never_selects_a_wildcard_neighbour(self):
        manifest = json.loads(self.prepared().read_text())
        original = self.fx.work / "target" / ("original-" + PRIMARY)
        self.assertTrue(original.exists())
        self.assertNotEqual(manifest["sha256"], sha256_file(original))
        names = [a["filename"] for a in manifest["artifacts"]]
        self.assertNotIn("original-" + PRIMARY, names)

    def test_prepare_refuses_jar_without_main_class(self):
        result = self.prepare(env={"FAKE_MVN_VARIANT": "no-main-class"})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("main_class_missing", result.stdout.decode())
        self.assertFalse(self.retain.exists(), "nothing may be retained from a rejected build")

    def test_prepare_refuses_legacy_root_descriptor(self):
        result = self.prepare(env={"FAKE_MVN_VARIANT": "legacy-plugin-yml"})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("legacy_plugin_yml_present", result.stdout.decode())
        self.assertFalse(self.retain.exists())

    def test_dry_run_refuses_legacy_and_nonroot_descriptors(self):
        for variant, reason in (("legacy-plugin-yml", "legacy root plugin.yml"),
                                ("nested-paper-descriptor", "no root paper-plugin.yml")):
            with self.subTest(variant=variant):
                result = self.fx.run_release("--dry-run", env={"FAKE_MVN_VARIANT": variant})
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(reason, result.stdout.decode())
                self.assertEqual(self.fx.gh_writes(), [])

    def test_prepare_refuses_sources_jar_without_java_sources(self):
        result = self.prepare(env={"FAKE_MVN_VARIANT": "sources-without-java"})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sources_without_java", result.stdout.decode())
        self.assertFalse(self.retain.exists())

    def test_publish_approved_uploads_retained_bytes_without_building(self):
        manifest_path = self.prepared()
        head = self.fx.head()
        expected = {name: sha256_file(self.retain / name) for name in RELEASE_ASSETS}
        authority, uat = self.fx.write_receipts(manifest_path)
        self.fx.log.write_text("")
        result = self.publish(manifest_path, authority, uat)
        output = result.stdout.decode()
        self.assertEqual(result.returncode, 0, output)
        self.assert_no_build()
        creates = [argv for argv in self.fx.calls("gh") if argv[:2] == ["release", "create"]]
        self.assertEqual(len(creates), 1, output)
        create = creates[0]
        self.assertEqual(create[2], TAG)
        self.assertEqual(create[create.index("--target") + 1], head)
        uploaded = [arg for arg in create if arg.startswith(str(self.retain))]
        self.assertEqual([Path(p).name for p in uploaded], list(RELEASE_ASSETS))
        self.assertEqual(self.fx.release_assets(), expected)
        self.assertFalse(self.fx.gh_state_data()["releases"][TAG]["draft"])

    def test_paired_manifests_validate_and_share_source_identity(self):
        manifest_path = self.prepared()
        result = self.fx.run_helper("validate", "--release-set", "--manifest", str(manifest_path),
                                    "--source-checkout", str(self.fx.work))
        self.assertEqual(result.returncode, 0, result.stderr.decode())
        self.assertEqual(json.loads(result.stdout)["status"], "ok")
        framework = json.loads(manifest_path.read_text())
        kit = json.loads((self.retain / KIT_MANIFEST).read_text())
        for key in ("source_head", "product_tree", "version", "repo", "prior_served_version"):
            self.assertEqual(kit[key], framework[key])
        self.assertEqual(kit["artifact_id"], KIT_ARTIFACT)
        self.assertIsNone(kit["plugin_api_version"])
        self.assertEqual([(item["role"], item["filename"]) for item in kit["artifacts"]],
                         list(RELEASE_ROLE_LISTING[len(PAYLOADS):]))

    def test_prepare_rejects_mismatched_testkit_source_version_before_build(self):
        self.fx.commit_pom(VERSION, "diverge test kit version", kit_version=PRIOR)
        self.fx.git_raw("push", "-q", "origin", "main")
        result = self.prepare()
        self.assert_blocked_without_writes(result, "pom_version_mismatch")
        self.assertIn("testkit/pom.xml", result.stdout.decode())
        self.assertEqual([argv for argv in self.fx.calls("mvn") if "help:evaluate" not in argv], [])
        self.assertFalse(self.retain.exists())

    def test_prepare_rejects_missing_testkit_central_metadata_before_build(self):
        pom = self.fx.work / "testkit/pom.xml"
        original = pom.read_bytes()
        for field in ("name", "description", "url", "licenses", "developers", "scm"):
            with self.subTest(field=field):
                changed = re.sub(rb"(?ms)^    <" + field.encode() + rb">.*?</" + field.encode() + rb">\r?\n",
                                 b"", original, count=1)
                self.assertNotEqual(original, changed)
                pom.write_bytes(changed)
                self.fx.git_raw("add", "testkit/pom.xml")
                self.fx.git_raw("commit", "-q", "-m", "remove " + field)
                self.fx.git_raw("push", "-q", "origin", "main")
                self.retain = self.fx.root / ("retained-missing-" + field)
                self.fx.log.write_text("")
                result = self.prepare()
                self.assert_blocked_without_writes(result, "pom_central_metadata")
                output = result.stdout.decode()
                self.assertIn("testkit/pom.xml", output)
                self.assertIn("<" + field + ">", output)
                self.assertEqual([argv for argv in self.fx.calls("mvn") if "help:evaluate" not in argv], [])
                self.assertFalse(self.retain.exists())

    def commit_and_push(self, path, data, message):
        (self.fx.work / path).write_bytes(data)
        self.fx.git_raw("add", path)
        self.fx.git_raw("commit", "-q", "-m", message)
        self.fx.git_raw("push", "-q", "origin", "main")

    def test_prepare_rejects_a_source_pom_that_decides_the_central_publishing_mode(self):
        # #1165: an explicit POM value beats the workflow's -DautoPublish=false -DwaitUntil=uploaded.
        pom = self.fx.work / "pom.xml"
        original = pom.read_bytes()
        publisher = (b"<groupId>org.sonatype.central</groupId>"
                     b"<artifactId>central-publishing-maven-plugin</artifactId><version>0.9.0</version>")
        variants = {
            "plugin-autoPublish": b"<build><plugins><plugin>" + publisher
            + b"<configuration><autoPublish>true</autoPublish></configuration></plugin></plugins></build>",
            "plugin-waitUntil": b"<build><plugins><plugin>" + publisher
            + b"<configuration><waitUntil>published</waitUntil></configuration></plugin></plugins></build>",
            "management-deprecated-wait": b"<build><pluginManagement><plugins><plugin>" + publisher
            + b"<configuration><waitForPublishCompletion>true</waitForPublishCompletion></configuration>"
            b"</plugin></plugins></pluginManagement></build>",
            "execution": b"<build><plugins><plugin>" + publisher + b"<executions><execution><id>x</id>"
            b"<configuration><autoPublish>true</autoPublish></configuration></execution></executions>"
            b"</plugin></plugins></build>",
            "profile": b"<profiles><profile><id>p</id><build><plugins><plugin>" + publisher
            + b"<configuration><autoPublish>true</autoPublish></configuration></plugin></plugins></build>"
            b"</profile></profiles>",
            "property-default": b"<properties><autoPublish>true</autoPublish></properties>",
        }
        for name, block in variants.items():
            with self.subTest(variant=name):
                self.commit_and_push("pom.xml", original.replace(b"</project>", block + b"</project>"), name)
                self.retain = self.fx.root / ("retained-mode-" + name)
                self.fx.log.write_text("")
                result = self.prepare()
                self.assert_blocked_without_writes(result, "publisher_mode_in_pom")
                self.assertEqual([argv for argv in self.fx.calls("mvn") if "help:evaluate" not in argv], [])
                self.assertFalse(self.retain.exists())

    def test_prepare_accepts_a_publisher_that_leaves_the_mode_to_the_caller(self):
        pom = self.fx.work / "pom.xml"
        block = (b"<build><plugins><plugin><groupId>org.sonatype.central</groupId>"
                 b"<artifactId>central-publishing-maven-plugin</artifactId><version>0.9.0</version>"
                 b"<extensions>true</extensions><configuration><publishingServerId>ultikits-sonatype"
                 b"</publishingServerId></configuration></plugin></plugins></build>")
        self.commit_and_push("pom.xml", pom.read_bytes().replace(b"</project>", block + b"</project>"), "publisher")
        self.prepared()

    def test_prepare_rejects_a_snapshot_repository_in_the_testkit_pom(self):
        # #1160: the raw test kit POM is what Central serves, so it must not advertise a snapshot repository.
        pom = self.fx.work / "testkit/pom.xml"
        original = pom.read_bytes()
        repository = (b"<repository><id>%s</id><url>%s</url>%s</repository>")
        variants = {
            "central-snapshots-id": repository % (b"central-snapshots", b"https://example.invalid/m2", b""),
            "snapshot-url": repository % (b"other", b"https://central.sonatype.com/repository/maven-snapshots/", b""),
            "releases-disabled": repository % (b"other", b"https://example.invalid/m2",
                                               b"<releases><enabled>false</enabled></releases>"),
        }
        for name, entry in variants.items():
            for section in ("repositories", "pluginRepositories", "profile"):
                with self.subTest(variant=name, section=section):
                    if section == "profile":
                        block = b"<profiles><profile><id>p</id><repositories>" + entry + \
                            b"</repositories></profile></profiles>"
                    else:
                        tag = b"repository" if section == "repositories" else b"pluginRepository"
                        block = b"<%s>%s</%s>" % (section.encode(), entry.replace(b"repository>", tag + b">"),
                                                  section.encode())
                    changed = re.sub(rb"(?s)\s*<repositories>.*?</repositories>", b"", original, count=1)
                    changed = changed.replace(b"</project>", block + b"</project>")
                    self.commit_and_push("testkit/pom.xml", changed, "%s in %s" % (name, section))
                    self.retain = self.fx.root / ("retained-repo-%s-%s" % (name, section))
                    self.fx.log.write_text("")
                    result = self.prepare()
                    self.assert_blocked_without_writes(result, "pom_snapshot_repository")
                    self.assertIn("testkit/pom.xml", result.stdout.decode())
                    self.assertEqual([argv for argv in self.fx.calls("mvn") if "help:evaluate" not in argv], [])
                    self.assertFalse(self.retain.exists())

    def test_default_invocation_refuses_to_build_and_publish(self):
        result = self.fx.run_release("--yes")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual([argv for argv in self.fx.calls("mvn") if "verify" in argv], [])
        self.assertEqual(self.fx.gh_writes(), [])

    def test_dry_run_is_nonpublishing_and_not_acceptance_evidence(self):
        result = self.fx.run_release("--dry-run")
        output = result.stdout.decode()
        self.assertEqual(result.returncode, 0, output)
        self.assertEqual(self.fx.gh_writes(), [])
        self.assertIn(["-B", "-Pcentral-publishing", "clean", "verify"], self.fx.calls("mvn"))
        self.assertIn("not acceptance evidence", output)
        listing = [tuple(line.split("\t")) for line in output.splitlines() if "\t" in line]
        self.assertEqual(listing, list(RELEASE_ROLE_LISTING))
        self.assertFalse(self.retain.exists())


class ReleaseDocumentationTests(unittest.TestCase):
    # Valid Maven project versions can still have no module API level. UltiToolsTest runs the same file.
    with (REPO_ROOT / "src/test/resources/api-level-cases.csv").open(encoding="utf-8", newline="") as levels:
        API_LEVELS = {row["version"]: int(row["level"]) if row["level"] else None for row in csv.DictReader(levels)}
    PUBLICATION_CASES = {version: level is not None for version, level in API_LEVELS.items()}

    def test_framework_only_confirmation_names_the_excluded_artifact(self):
        confirm = re.search(r"(?ms)^confirm\(\) \{.*?^\}", RELEASE_SH.read_text())[0] + "\n"
        result = subprocess.run([BASH, "-ec", 'ASSUME_YES=0 VERSION=6.3.0 FRAMEWORK_ONLY=1\n' + confirm
                                 + 'confirm', "confirmation"], input="6.3.0\n",
                                capture_output=True, text=True, check=True)
        self.assertIn("Test kit not published", result.stdout)

    def test_help_records_minor_section_and_backfill_prerequisites(self):
        result = subprocess.run([BASH, str(RELEASE_SH), "--help"], capture_output=True, text=True, check=True)
        for detail in ("Before the first --prepare", "in the same commit", "Maven 3.9.16", "ultikits-sonatype",
                       "MAVEN_GPG_PASSPHRASE", "MAVEN_GPG_KEY_FINGERPRINT", "Test kit not published"):
            self.assertIn(detail, result.stdout)

    def test_api_levels_match_the_framework(self):
        helper = runpy.run_path(str(HELPER))
        self.assertGreater(len(self.API_LEVELS), 20)
        for version, level in self.API_LEVELS.items():
            with self.subTest(version=version):
                self.assertEqual(helper["api_level"](helper["version_tuple"](version)), level)

    def test_manifest_api_level_boundaries(self):
        helper = runpy.run_path(str(HELPER))
        for version, allowed in self.PUBLICATION_CASES.items():
            with self.subTest(version=version):
                problems = helper["Problems"]()
                helper["check_manifest_version"]({"version": version, "prior_served_version": "6.1.9"}, problems)
                if allowed:
                    self.assertEqual(problems.items, [])
                else:
                    self.assertIn("#1462", str(problems.items))

    def test_formal_version_gate_uses_the_shared_version_cases(self):
        gate = shell_function(RELEASE_SH.read_text(), "check_formal_version")
        command = ('die() { printf "%s\\n" "$1" >&2; exit 1; }\n' + gate
                   + 'helper() { python3 -I "$HELPER" "$@"; }\n'
                   + 'VERSION="$1"\nHELPER="$2"\ncheck_formal_version\nprintf "%s\\n" "$TAG"\n')
        with (REPO_ROOT / "src/test/resources/buildtools/project-version-cases.csv").open(
                encoding="utf-8", newline="") as source:
            cases = {row["version"]: row["valid"] == "true" and not row["version"].endswith("-SNAPSHOT")
                     for row in csv.DictReader(source)}
        cases.update(self.PUBLICATION_CASES)
        for version, allowed in cases.items():
            with self.subTest(version=version):
                result = subprocess.run([cast(str, BASH), "-ec", command, "version-gate", version, str(HELPER)],
                                        stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=30)
                if allowed:
                    self.assertEqual(result.returncode, 0, result.stderr)
                    self.assertEqual(result.stdout.strip(), "v" + version)
                else:
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn("version", result.stderr.lower())
                    if version in self.PUBLICATION_CASES:
                        self.assertIn("#1462", result.stderr)

    def test_help_explains_prerelease_does_not_prevent_permanent_central_publication(self):
        result = subprocess.run([cast(str, BASH), str(RELEASE_SH), "--help"], stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30)
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        self.assertIn("--prerelease only labels the GitHub release", result.stdout.decode())
        self.assertIn("permanent Maven Central publication", result.stdout.decode())

    def test_help_lists_notes_file_and_prerelease_options(self):
        result = subprocess.run([cast(str, BASH), str(RELEASE_SH), "--help"], stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30)
        output = result.stdout.decode()
        self.assertEqual(result.returncode, 0, output)
        for option in ("--notes-file <path>       Read release notes from a file.",
                       "--prerelease              Mark the release as a prerelease."):
            with self.subTest(option=option):
                self.assertIn(option, output)

    def test_help_explains_the_one_time_baseline_reset_and_restored_check(self):
        result = subprocess.run([cast(str, BASH), str(RELEASE_SH), "--help"], stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30)
        output = result.stdout.decode()
        self.assertEqual(result.returncode, 0, output)
        for required in ("7.0.0 alone may use japicmp.skip=true", "Every later candidate must enable japicmp",
                         "japicmp.baseline.version=7.0.0", "japicmp.skip=false", "7.1.0-SNAPSHOT restored japicmp"):
            with self.subTest(required=required):
                self.assertIn(required, output)

    def test_release_documentation_explains_prerelease_and_automatic_notes_limits(self):
        document = (REPO_ROOT / ".github/scripts/CI.md").read_text().split("## Releases\n", 1)[1].split("\n## ", 1)[0]
        self.assertIn("`--prerelease` only labels the GitHub release", document)
        self.assertIn("permanent Maven Central publication", document)
        self.assertIn("most recent 50 commits", document)
        self.assertIn("10 commits when no tag exists", document)
        self.assertIn("`--notes-file`", document)


class ReleaseNotesTests(HandoffTestCase):

    def publish_history(self, count, tagged=True, *notes_options):
        # The fixture already has one commit after its prior-release tag.
        for index in range(1, count):
            self.fx.git_raw("commit", "--allow-empty", "-qm", "change %d" % index)
        if not tagged:
            self.fx.git_raw("tag", "-d", "v" + PRIOR)
            self.fx.git_raw("--git-dir", str(self.fx.origin), "tag", "-d", "v" + PRIOR)
        self.fx.git_raw("push", "-q", "origin", "main")
        # Compute the uncapped control before prepare/publication can create a tag.
        log_range = ["v" + PRIOR + "..HEAD"] if tagged else []
        history = self.fx.git_raw("log", *log_range, "--pretty=format:- %s (%h)").splitlines()
        if not tagged:
            # A retained release requires a prior formal tag. Exercise the existing no-tag
            # notes fallback directly, without weakening that unrelated publication guard.
            command = (shell_function(RELEASE_SH.read_text(), "resolve_notes")
                       + "NOTES=''\nNOTES_FILE=''\nresolve_notes\nprintf '%s' \"$NOTES\"")
            result = subprocess.run([cast(str, BASH), "-ec", command], cwd=str(self.fx.work), env=self.fx.env,
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=30)
            self.assertEqual(result.returncode, 0, result.stderr.decode())
            self.assert_no_build()
            self.assertEqual(self.fx.gh_writes(), [])
            return result.stdout.decode(), history
        manifest = self.prepared()
        authority, uat = self.fx.write_receipts(manifest)
        self.fx.log.write_text("")
        # HandoffTestCase.publish injects --notes, so deliberately bypass it here.
        result = self.fx.run_release("--publish-approved", str(manifest), "--authority-receipt", str(authority),
                                     "--uat-receipt", str(uat), "--yes", *notes_options,
                                     env={"FAKE_MVN_FORBID": "1"})
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        self.assert_no_build()
        notes = self.fx.gh_state_data()["releases"][TAG]["notes"]
        return notes, history

    def test_function_extraction_keeps_a_column_zero_brace_inside_the_body(self):
        script = ("first() {\n    cat <<'EOF'\n}\nEOF\n    echo tail-of-first\n}\n\n"
                  "# ---------------------------------------------------------------- next\n\nsecond() {\n    :\n}\n")
        extracted = shell_function(script, "first")
        self.assertIn("echo tail-of-first", extracted)
        self.assertNotIn("second", extracted)
        result = subprocess.run([cast(str, BASH), "-ec", extracted + "first"], stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=30)
        self.assertEqual(result.returncode, 0, result.stderr.decode())
        self.assertEqual(result.stdout.decode(), "}\ntail-of-first\n")
        with self.assertRaises(AssertionError):
            shell_function("first() {\n    :\n}\nstray_top_level_command\n", "first")

    def test_automatic_notes_mark_truncation_after_fifty_commits(self):
        notes, history = self.publish_history(51)
        self.assertEqual(len(history), 51)
        self.assertEqual([line for line in notes.splitlines() if line.startswith("- ")], history[:50])
        self.assertIn("Release notes truncated to the most recent 50 commits", notes)
        self.assertIn("use --notes-file for complete release notes", notes)
        self.assertNotIn(history[50], notes)

    def test_exactly_fifty_commits_are_not_marked_truncated(self):
        notes, history = self.publish_history(50)
        self.assertEqual(len(history), 50)
        self.assertEqual(notes, "\n".join(history))

    def test_short_history_is_not_marked_truncated(self):
        notes, history = self.publish_history(3)
        self.assertEqual(len(history), 3)
        self.assertEqual(notes, "\n".join(history))

    def test_untagged_history_marks_truncation_after_ten_commits(self):
        notes, history = self.publish_history(10, False)
        # Untagged history also includes the fixture's initial release commit.
        self.assertEqual(len(history), 11)
        self.assertEqual([line for line in notes.splitlines() if line.startswith("- ")], history[:10])
        self.assertIn("Release notes truncated to the most recent 10 commits", notes)
        self.assertIn("use --notes-file for complete release notes", notes)

    def test_exactly_ten_untagged_commits_are_not_marked_truncated(self):
        notes, history = self.publish_history(9, False)
        self.assertEqual(len(history), 10)
        self.assertEqual(notes, "\n".join(history))

    def test_explicit_notes_are_not_changed_or_marked_truncated(self):
        original = "Curated release notes.\n\n- Keep this exact formatting."
        notes, _ = self.publish_history(51, True, "--notes", original)
        self.assertEqual(notes, original)

    def test_notes_file_is_not_changed_or_marked_truncated(self):
        original = "Curated notes from a file.\n\n- Keep this exact formatting."
        path = self.fx.root / "notes.txt"
        path.write_text(original)
        notes, _ = self.publish_history(51, True, "--notes-file", str(path))
        self.assertEqual(notes, original)
        self.assertEqual(path.read_text(), original)


def rewrite_manifest(path, mutate):
    """Rewrite a retained manifest canonically after applying mutate(data)."""
    path = Path(path)
    path.chmod(0o644)
    data = json.loads(path.read_text())
    mutate(data)
    path.write_text(json.dumps(data, indent=2, sort_keys=True, ensure_ascii=True) + "\n")
    return path


def flip_last_byte(path):
    path = Path(path)
    path.chmod(0o644)
    data = bytearray(path.read_bytes())
    data[-1] ^= 0x01
    path.write_bytes(bytes(data))


def lock_path(fx):
    return Path(fx.git_raw("rev-parse", "--absolute-git-dir")) / ("ultitools-release-%s.lock" % VERSION)


class EdgeHandoffTests(HandoffTestCase):
    """Task 2: mutation, stale authorization, collisions and interrupted repeats all block or reconcile."""

    def approved(self):
        manifest = self.prepared()
        authority, uat = self.fx.write_receipts(manifest)
        self.fx.log.write_text("")
        return manifest, authority, uat

    def expected_assets(self):
        return {name: sha256_file(self.retain / name) for name in RELEASE_ASSETS}

    # ------------------------------------------------------------------- empty

    def test_framework_manifest_without_testkit_manifest_blocks_publication(self):
        manifest, authority, uat = self.approved()
        self.retain.chmod(0o755)
        (self.retain / KIT_MANIFEST).unlink()
        result = self.publish(manifest, authority, uat)
        self.assert_blocked_without_writes(result, "file_missing")
        self.assertIn(KIT_MANIFEST, result.stdout.decode())
        self.assert_no_build()

    def test_helper_refuses_receipts_without_the_release_set(self):
        manifest = self.prepared()
        authority, uat = self.fx.write_receipts(manifest, framework_only=True)
        result = self.fx.run_helper("validate", "--manifest", str(manifest),
                                    "--authority-receipt", str(authority), "--uat-receipt", str(uat))
        self.assertNotEqual(result.returncode, 0, result.stdout.decode())
        self.assertIn("--release-set", result.stderr.decode())

    def test_framework_only_authority_blocks_publication(self):
        manifest, _, _ = self.approved()
        authority, uat = self.fx.write_receipts(manifest, framework_only=True)
        result = self.publish(manifest, authority, uat)
        self.assert_blocked_without_writes(result, "authority_stale")
        self.assertIn("scope.testkit", result.stdout.decode())
        self.assert_no_build()

    def test_empty_manifest_blocks_publication(self):
        manifest, authority, uat = self.approved()
        manifest.chmod(0o644)
        manifest.write_bytes(b"")
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "record_empty")
        self.assert_no_build()

    def test_empty_artifact_list_blocks_publication(self):
        manifest, _, _ = self.approved()
        rewrite_manifest(manifest, lambda m: m.update(artifacts=[]))
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "artifacts_empty")

    def test_missing_receipts_block_publication(self):
        manifest, authority, _ = self.approved()
        result = self.fx.run_release("--publish-approved", str(manifest), "--authority-receipt", str(authority),
                                     "--yes", env={"FAKE_MVN_FORBID": "1"})
        self.assertEqual(result.returncode, 2)
        self.assertEqual(self.fx.gh_writes(), [])
        missing = self.fx.receipts / "absent.json"
        result = self.publish(manifest, authority, missing)
        self.assert_blocked_without_writes(result, "file_missing")

    # ------------------------------------------------------------ byte mutation

    def test_one_flipped_byte_in_the_primary_jar_blocks(self):
        manifest, authority, uat = self.approved()
        flip_last_byte(self.retain / PRIMARY)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "sha256_mismatch")

    def test_one_flipped_byte_in_the_testkit_jar_blocks(self):
        manifest, authority, uat = self.approved()
        flip_last_byte(self.retain / KIT_PRIMARY)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "sha256_mismatch")
        self.assert_no_build()

    def test_pom_byte_mutation_blocks(self):
        manifest, authority, uat = self.approved()
        pom = self.retain / POM
        pom.chmod(0o644)
        data = pom.read_bytes()
        changed = data.replace(b"</description>", b" </description>", 1)
        self.assertNotEqual(changed, data)
        pom.write_bytes(changed)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "sha256_mismatch")

    def test_github_packages_pom_differing_beyond_the_artifact_id_is_refused(self):
        # Synthetic refusal fixture: one extra byte in the lower-case POM, with the manifest and receipts
        # recomputed so only the derivation check can catch it.
        manifest, _, _ = self.approved()
        pom = self.retain / GHP_POM
        pom.chmod(0o644)
        changed = pom.read_bytes().replace(b"</description>", b" </description>", 1)
        pom.write_bytes(changed)

        def mutate(m):
            for artifact in m["artifacts"]:
                if artifact["role"] == "github-packages-pom":
                    artifact["bytes"] = len(changed)
                    artifact["sha256"] = sha256_bytes(changed)
        rewrite_manifest(manifest, mutate)
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "github_packages_pom_mismatch")

    def test_retained_compile_dependency_is_refused_even_with_consistent_receipts(self):
        manifest, _, _ = self.approved()
        pom = self.retain / POM
        pom.chmod(0o644)
        changed = pom.read_bytes().replace(b"</project>", b"<dependencies><dependency>"
                                           b"<groupId>fixture</groupId><artifactId>shaded</artifactId>"
                                           b"<version>1</version><scope>compile</scope>"
                                           b"</dependency></dependencies></project>")
        pom.write_bytes(changed)

        def mutate(m):
            for artifact in m["artifacts"]:
                if artifact["role"] == "pom":
                    artifact["bytes"] = len(changed)
                    artifact["sha256"] = sha256_bytes(changed)
        rewrite_manifest(manifest, mutate)
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "pom_publication_section")

    def test_detached_signature_may_be_added_but_payloads_stay_exact(self):
        manifest, authority, uat = self.approved()
        (self.retain / (PRIMARY + ".asc")).write_text("detached signature\n")
        result = self.publish(manifest, authority, uat)
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        self.assertEqual(self.fx.release_assets(), self.expected_assets())

    # ------------------------------------------------------------ names and source

    def test_wrong_exact_filename_blocks(self):
        manifest, _, _ = self.approved()
        lower = PRIMARY.lower()
        (self.retain / PRIMARY).rename(self.retain / lower)

        def mutate(m):
            m["filename"] = lower
            for artifact in m["artifacts"]:
                if artifact["role"] == "primary":
                    artifact["filename"] = lower
            m["artifacts"].sort(key=lambda a: a["filename"])
        rewrite_manifest(manifest, mutate)
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "artifact_filename")

    def test_wrong_source_tree_blocks(self):
        manifest, _, _ = self.approved()
        # Keep the pair mutually consistent so this checks the actual Git tree, not just pair agreement.
        for path in (manifest, self.retain / KIT_MANIFEST):
            rewrite_manifest(path, lambda m: m.update(product_tree="0" * 40))
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "product_tree_mismatch")

    def test_moving_remote_head_after_preparation_blocks(self):
        manifest, authority, uat = self.approved()
        self.fx.advance_origin()
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat))

    def test_remote_head_moving_just_before_the_write_blocks(self):
        manifest, authority, uat = self.approved()
        side = self.fx.root / "side"
        self.fx.git_raw("clone", "-q", str(self.fx.origin), str(side), cwd=self.fx.root)
        (side / "NOTICE").write_text("side\n")
        self.fx.git_raw("add", "NOTICE", cwd=side)
        self.fx.git_raw("commit", "-q", "-m", "side", cwd=side)
        self.fx.git_raw("push", "-q", "origin", "HEAD:refs/heads/side", cwd=side)
        side_sha = self.fx.git_raw("rev-parse", "HEAD", cwd=side)
        result = self.publish(manifest, authority, uat, env={"FAKE_GH_VIEW_MOVE_MAIN_TO": side_sha})
        self.assert_blocked_without_writes(result, "moved")

    # ---------------------------------------------------------- ordering/canonical

    def test_unsorted_or_noncanonical_manifest_blocks(self):
        manifest, _, _ = self.approved()
        rewrite_manifest(manifest, lambda m: m["artifacts"].reverse())
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "artifacts_not_sorted")
        data = json.loads(manifest.read_text())
        data["artifacts"].sort(key=lambda a: a["filename"])
        manifest.write_text(json.dumps(data, sort_keys=True))
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "manifest_not_canonical")

    def test_manifest_cannot_carry_permission_data_or_private_paths(self):
        manifest, _, _ = self.approved()
        rewrite_manifest(manifest, lambda m: m.update(authority_receipt=str(self.fx.receipts / "framework-publish.json")))
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "manifest_unknown_field")

    # -------------------------------------------------------------- stale authority

    def test_stale_or_insufficient_authority_blocks(self):
        cases = {
            "other manifest digest": ({}, {"manifest_sha256": "f" * 64}, None, "authority_stale"),
            "hold": ({"decision": "hold"}, {}, None, "authority_not_publish"),
            "boolean approval": ({"approved": True}, {}, None, "boolean_approval_rejected"),
            "tag not granted": ({}, {"allowed_actions": ["central-publish", "release"]}, None, "authority_actions"),
            "quote not in response": ({"response_decision_quote": "ship anything"}, {}, None,
                                      "decision_not_in_response"),
            "other source": ({}, {"source_head": "1" * 40}, None, "authority_stale"),
        }
        manifest, _, _ = self.approved()
        for label, (top, scope, text, code) in cases.items():
            with self.subTest(label):
                self.fx.log.write_text("")
                authority, uat = self.fx.write_receipts(manifest, authority_overrides=top, scope_overrides=scope,
                                                        response_text=text)
                self.assert_blocked_without_writes(self.publish(manifest, authority, uat), code)

    def test_tampered_retained_response_blocks(self):
        manifest, authority, uat = self.approved()
        (self.fx.receipts / "response-framework-publish.txt").write_text("Answer: " + APPROVAL_QUOTE + ". "
                                                                         "Also anything else.\n")
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "evidence_sha256_mismatch")

    def test_stale_or_incomplete_uat_blocks(self):
        cases = {
            "uat on other bytes": ({}, {"uat": {"artifact_sha256": "e" * 64}}, "uat_stale"),
            "uat missing": ({}, {"uat": None}, "uat_gate_missing"),
            "uat saw review": ({}, {"uat": {"saw_review_output": True}}, "uat_not_independent"),
            "ci pending": ({}, {"ci": {"status": "pending"}}, "uat_gate_not_passed"),
            "other manifest": ({"manifest_sha256": "d" * 64}, {}, "uat_stale"),
        }
        manifest, _, _ = self.approved()
        for label, (top, gates, code) in cases.items():
            with self.subTest(label):
                self.fx.log.write_text("")
                authority, uat = self.fx.write_receipts(manifest, uat_overrides=top, gate_overrides=gates)
                self.assert_blocked_without_writes(self.publish(manifest, authority, uat), code)

    def validate_receipts(self, manifest, authority, uat):
        result = self.fx.run_helper("validate", "--release-set", "--manifest", str(manifest),
                                    "--authority-receipt", str(authority), "--uat-receipt", str(uat))
        result.stdout += result.stderr
        return result

    def test_cross_family_gate_names(self):
        manifest, _, _ = self.approved()
        for names, error in ((["opus-review"], None), (["codex-review"], None),
                             (["codex-review", "opus-review"], None),
                             ([], "uat_gate_missing: codex-review|opus-review"),
                             (["unknown"], "uat_gate_invalid"),
                             (["codex-review", "codex-review"], "uat_gate_invalid"),
                             (["opus-review", "opus-review"], "uat_gate_invalid")):
            with self.subTest(names=names):
                authority, uat = self.fx.write_receipts(manifest)
                data = json.loads(uat.read_text())
                review = next(g for g in data["gates"] if g["gate"] == "codex-review")
                data["gates"] = [g for g in data["gates"] if g["gate"] != "codex-review"]
                data["gates"].extend(dict(review, gate=name) for name in names)
                uat.write_text(json.dumps(data))
                result = self.validate_receipts(manifest, authority, uat)
                if error:
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn(error, result.stdout.decode())
                else:
                    self.assertEqual(result.returncode, 0, result.stdout.decode())

    def test_both_cross_family_reviews_validate_every_entry(self):
        manifest, _, _ = self.approved()
        for name in ("codex-review", "opus-review"):
            for change, error in (({"head": "0" * 40}, "uat_stale"),
                                  ({"evidence": {}}, "evidence_missing"),
                                  ({"status": "blocked"}, "uat_gate_not_passed"),
                                  ({"status": "quota-skipped"}, "uat_gate_not_passed"),
                                  ({"status": "quota-skipped", "provider_message": "quota exhausted",
                                    "provider_evidence": {}}, "evidence_missing"),
                                  ({"evidence": {"path": "evidence.txt", "sha256": "0" * 64}},
                                   "evidence_sha256_mismatch")):
                with self.subTest(name=name, change=change):
                    authority, uat = self.fx.write_receipts(manifest)
                    data = json.loads(uat.read_text())
                    review = next(g for g in data["gates"] if g["gate"] == "codex-review")
                    data["gates"].append(dict(review, gate="opus-review"))
                    next(g for g in data["gates"] if g["gate"] == name).update(change)
                    uat.write_text(json.dumps(data))
                    result = self.validate_receipts(manifest, authority, uat)
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn(error, result.stdout.decode())

    def test_cross_family_quota_skip_requires_retained_provider_evidence(self):
        manifest, _, _ = self.approved()
        for name in ("codex-review", "opus-review"):
            with self.subTest(name=name):
                authority, uat = self.fx.write_receipts(manifest)
                data = json.loads(uat.read_text())
                review = next(g for g in data["gates"] if g["gate"] == "codex-review")
                review.update(gate=name, status="quota-skipped", provider_message="provider reports quota exhausted",
                              provider_evidence=review["evidence"])
                uat.write_text(json.dumps(data))
                result = self.validate_receipts(manifest, authority, uat)
                self.assertEqual(result.returncode, 0, result.stdout.decode())

    def test_blocked_uat_requires_exact_canonical_acceptance(self):
        manifest, _, _ = self.approved()
        rows = ["row-a", "row-b"]
        cases = [(rows, rows, None), (rows, None, "uat_gate_not_passed"),
                 (rows, rows + ["row-c"], "uat_acceptance_mismatch"),
                 (rows, ["row-a"], "uat_acceptance_mismatch")]
        for invalid in (["row-b", "row-a"], ["row-a", "row-a"], [], [1], [""], "row-a"):
            cases.append((rows, invalid, "authority_scope"))
            cases.append((invalid, rows, "uat_gate_not_passed"))
        for blocked, accepted, error in cases:
            with self.subTest(blocked=blocked, accepted=accepted):
                scope = {} if accepted is None else {"accepted_blocked_uat_rows": accepted}
                authority, uat = self.fx.write_receipts(
                    manifest, scope_overrides=scope,
                    gate_overrides={"uat": {"status": "blocked", "blocked_rows": blocked}})
                result = self.validate_receipts(manifest, authority, uat)
                if error:
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn(error, result.stdout.decode())
                else:
                    self.assertEqual(result.returncode, 0, result.stdout.decode())
                    result = self.publish(manifest, authority, uat, "--dry-run")
                    self.assertEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn("Maintainer-accepted blocked UAT rows: 2", result.stdout.decode())
                    self.assertEqual(self.fx.gh_writes(), [])
                    self.assert_no_build()

    def test_accepted_blocked_uat_keeps_all_safeguards(self):
        manifest, _, _ = self.approved()
        for gate, change, error in (
                ("uat", {"artifact_sha256": "0" * 64}, "uat_stale"),
                ("uat", {"independent": False}, "uat_not_independent"),
                ("uat", {"saw_review_output": True}, "uat_not_independent"),
                ("uat", {"release_authorized": True}, "release_authorized_not_false"),
                ("uat", {"head": "0" * 40}, "uat_stale"),
                ("uat", {"evidence": {}}, "evidence_missing"),
                ("tests", {"status": "blocked"}, "uat_gate_not_passed")):
            with self.subTest(gate=gate, change=change):
                overrides = {"uat": {"status": "blocked", "blocked_rows": ["row-a"]}}
                overrides.setdefault(gate, {}).update(change)
                authority, uat = self.fx.write_receipts(
                    manifest, scope_overrides={"accepted_blocked_uat_rows": ["row-a"]}, gate_overrides=overrides)
                result = self.validate_receipts(manifest, authority, uat)
                self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                self.assertIn(error, result.stdout.decode())

    def test_non_uat_blocked_gate_cannot_use_uat_acceptance(self):
        manifest, _, _ = self.approved()
        for name in ("ci", "codacy", "own-review", "tests", "verification", "codex-review", "opus-review"):
            for uat_status in ("pass", "blocked"):
                with self.subTest(gate=name, uat_status=uat_status):
                    authority, uat = self.fx.write_receipts(
                        manifest, scope_overrides={"accepted_blocked_uat_rows": ["row-a"]},
                        gate_overrides={"uat": {"status": uat_status, "blocked_rows": ["row-a"]}})
                    data = json.loads(uat.read_text())
                    if name == "opus-review":
                        review = next(g for g in data["gates"] if g["gate"] == "codex-review")
                        data["gates"].append(dict(review, gate=name))
                    next(g for g in data["gates"] if g["gate"] == name).update(
                        status="blocked", blocked_rows=["row-a"])
                    uat.write_text(json.dumps(data))
                    result = self.validate_receipts(manifest, authority, uat)
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn("uat_gate_not_passed", result.stdout.decode())

    def test_accepted_rows_must_appear_in_retained_response(self):
        manifest, _, _ = self.approved()
        for response, error in ((APPROVAL_QUOTE + "; row-a; row-b", None),
                                (APPROVAL_QUOTE + "; row-a", "accepted_row_not_in_response"),
                                (APPROVAL_QUOTE + "; ROW-A; row-b", "accepted_row_not_in_response")):
            with self.subTest(response=response):
                authority, uat = self.fx.write_receipts(
                    manifest, response_text=response,
                    scope_overrides={"accepted_blocked_uat_rows": ["row-a", "row-b"]},
                    gate_overrides={"uat": {"status": "blocked", "blocked_rows": ["row-a", "row-b"]}})
                result = self.validate_receipts(manifest, authority, uat)
                if error:
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn(error, result.stdout.decode())
                else:
                    self.assertEqual(result.returncode, 0, result.stdout.decode())

    def test_blocked_uat_cross_checks_optional_counts_and_rows(self):
        manifest, _, _ = self.approved()
        rows = [{"id": "row-a", "status": "blocked"}, {"id": "row-pass", "status": "pass"}]
        cases = [({}, None), ({"counts": {"fail": 0, "blocked": 1, "pass": 1}, "rows": rows}, None),
                 ({"counts": {"fail": 1, "blocked": 1}}, "uat_failed_rows"),
                 ({"counts": {"fail": 0, "blocked": 2}}, "uat_blocked_count_mismatch"),
                 ({"rows": rows + [{"id": "row-fail", "status": "fail"}]}, "uat_failed_rows"),
                 ({"rows": [{"id": "row-b", "status": "blocked"}]}, "uat_blocked_rows_mismatch"),
                 ({"rows": []}, "uat_blocked_rows_mismatch"),
                 ({"counts": {}}, None), ({"counts": []}, "uat_counts_invalid"),
                 ({"counts": {"fail": "0"}}, "uat_counts_invalid"),
                 ({"counts": {"blocked": True}}, "uat_counts_invalid"),
                 ({"rows": {}}, "uat_rows_invalid"), ({"rows": [None]}, "uat_rows_invalid"),
                 ({"rows": [{"status": "blocked"}]}, "uat_blocked_rows_mismatch")]
        for extra, error in cases:
            with self.subTest(extra=extra):
                authority, uat = self.fx.write_receipts(
                    manifest, scope_overrides={"accepted_blocked_uat_rows": ["row-a"]},
                    gate_overrides={"uat": dict(extra, status="blocked", blocked_rows=["row-a"])})
                result = self.validate_receipts(manifest, authority, uat)
                if error:
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn(error, result.stdout.decode())
                else:
                    self.assertEqual(result.returncode, 0, result.stdout.decode())

    def test_blocked_uat_rejects_noncanonical_row_statuses(self):
        manifest, _, _ = self.approved()
        for status in ("failed", "FAIL", None, "", "skipped", True, ["pass"]):
            with self.subTest(status=status):
                row = {"id": "row-other"}
                if status is not None:
                    row["status"] = status
                authority, uat = self.fx.write_receipts(
                    manifest, scope_overrides={"accepted_blocked_uat_rows": ["row-a"]},
                    gate_overrides={"uat": {"status": "blocked", "blocked_rows": ["row-a"],
                                            "rows": [{"id": "row-a", "status": "blocked"}, row]}})
                result = self.validate_receipts(manifest, authority, uat)
                self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                self.assertIn("uat_row_status_invalid", result.stdout.decode())

    def test_blocked_uat_counts_must_match_complete_row_tally(self):
        manifest, _, _ = self.approved()
        rows = [{"id": "row-a", "status": "blocked"}, {"id": "row-pass", "status": "pass"}]
        for counts in ({"pass": 0, "blocked": 1, "fail": 0},
                       {"pass": 2, "blocked": 1, "fail": 0},
                       {"blocked": 1}, {"pass": 1}, {}):
            with self.subTest(counts=counts):
                authority, uat = self.fx.write_receipts(
                    manifest, scope_overrides={"accepted_blocked_uat_rows": ["row-a"]},
                    gate_overrides={"uat": {"status": "blocked", "blocked_rows": ["row-a"],
                                            "rows": rows, "counts": counts}})
                result = self.validate_receipts(manifest, authority, uat)
                self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                self.assertIn("uat_counts_mismatch", result.stdout.decode())

    def test_blocked_uat_validates_pass_count_type(self):
        manifest, _, _ = self.approved()
        for count in (-1, True, "1", 1.0):
            with self.subTest(count=count):
                authority, uat = self.fx.write_receipts(
                    manifest, scope_overrides={"accepted_blocked_uat_rows": ["row-a"]},
                    gate_overrides={"uat": {"status": "blocked", "blocked_rows": ["row-a"],
                                            "counts": {"pass": count, "blocked": 1}}})
                result = self.validate_receipts(manifest, authority, uat)
                self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                self.assertIn("uat_counts_invalid", result.stdout.decode())

    def test_accepted_rows_require_whole_tokens_in_retained_response(self):
        manifest, _, _ = self.approved()
        for mention, accepted in (("row-a; row-b", True), ("(row-a), [row-b].", True),
                                  ("row-a\nrow-b", True), ("row-a1; row-b", False),
                                  ("prefixrow-a; row-b", False), ("row-a-extra; row-b", False),
                                  ("prefix-row-a; row-b", False), ("row-a_suffix; row-b", False),
                                  ("αrow-a; row-b", False)):
            with self.subTest(mention=mention):
                authority, uat = self.fx.write_receipts(
                    manifest, response_text=APPROVAL_QUOTE + "; " + mention,
                    scope_overrides={"accepted_blocked_uat_rows": ["row-a", "row-b"]},
                    gate_overrides={"uat": {"status": "blocked", "blocked_rows": ["row-a", "row-b"]}})
                result = self.validate_receipts(manifest, authority, uat)
                if accepted:
                    self.assertEqual(result.returncode, 0, result.stdout.decode())
                else:
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn("accepted_row_not_in_response", result.stdout.decode())

    def test_dotted_accepted_row_requires_its_own_token_in_retained_response(self):
        manifest, _, _ = self.approved()
        row = "ultitools.ul.reload"
        for mention, accepted in ((row, True), (row + ".", True), ("(" + row + ")", True),
                                  (row + ". Next sentence.", True), (row + ".\nNext sentence.", True),
                                  (row + ".neg-x", False), (row + ".c", False),
                                  ("x." + row, False), ("." + row, False),
                                  ("ultitoolsXulXreload", False)):
            with self.subTest(mention=mention):
                authority, uat = self.fx.write_receipts(
                    manifest, response_text=APPROVAL_QUOTE + "; " + mention,
                    scope_overrides={"accepted_blocked_uat_rows": [row]},
                    gate_overrides={"uat": {"status": "blocked", "blocked_rows": [row]}})
                result = self.validate_receipts(manifest, authority, uat)
                if accepted:
                    self.assertEqual(result.returncode, 0, result.stdout.decode())
                else:
                    self.assertNotEqual(result.returncode, 0, result.stdout.decode())
                    self.assertIn("accepted_row_not_in_response", result.stdout.decode())

    def test_passing_uat_does_not_report_stale_accepted_rows(self):
        manifest, _, _ = self.approved()
        authority, uat = self.fx.write_receipts(
            manifest, scope_overrides={"accepted_blocked_uat_rows": ["row-a"]})
        result = self.publish(manifest, authority, uat, "--dry-run")
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        self.assertIn("Maintainer-accepted blocked UAT rows: 0", result.stdout.decode())
        self.assertEqual(self.fx.gh_writes(), [])
        self.assert_no_build()

    def test_accepted_count_extraction_failure_stops_script(self):
        manifest, authority, uat = self.approved()
        python = self.fx.bin / "python3"
        python.write_text("#!%s -I\nimport os, sys\n"
                          "if '-c' in sys.argv:\n"
                          "    sys.stderr.write('count extraction failed\\n')\n"
                          "    sys.exit(73)\n"
                          "os.execv(%r, [%r] + sys.argv[1:])\n" %
                          (sys.executable, sys.executable, sys.executable))
        python.chmod(0o755)
        result = self.publish(manifest, authority, uat, "--dry-run")
        self.assert_blocked_without_writes(result, "count extraction failed")
        self.assertNotIn("Maintainer-accepted blocked UAT rows:", result.stdout.decode())
        self.assertNotIn("not acceptance evidence", result.stdout.decode())
        self.assert_no_build()

    def test_unknown_authority_scope_is_refused(self):
        manifest, _, _ = self.approved()
        authority, uat = self.fx.write_receipts(manifest, scope_overrides={"unknown_permission": "anything"})
        result = self.validate_receipts(manifest, authority, uat)
        self.assertNotEqual(result.returncode, 0, result.stdout.decode())
        self.assertIn("authority_scope", result.stdout.decode())

    # ------------------------------------------------------------- adjacency

    def test_equal_served_version_is_a_collision(self):
        manifest, _, _ = self.approved()
        rewrite_manifest(manifest, lambda m: m.update(prior_served_version=VERSION))
        authority, uat = self.fx.write_receipts(manifest)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "version_collision")

    def test_prepare_refuses_an_occupied_version(self):
        self.fx.tag_origin(TAG, self.fx.git_raw("rev-parse", "HEAD~1"))
        result = self.prepare()
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.retain.exists())
        self.assertEqual([argv for argv in self.fx.calls("mvn") if "verify" in argv], [])

    def test_candidate_modes_stop_when_release_absence_is_not_confirmed(self):
        cases = (("HTTP 500: Internal Server Error", "1"), ("release not found\ntransport error", "1"),
                 ("release not found", "2"))
        for mode in ("--prepare", "--dry-run"):
            for index, (message, status) in enumerate(cases):
                with self.subTest(mode=mode, message=message, status=status):
                    retain = self.retain.with_name("retained-" + str(index))
                    args = (mode, str(retain)) if mode == "--prepare" else (mode,)
                    self.fx.log.write_text("")
                    result = self.fx.run_release(*args, env={"FAKE_GH_VIEW_ERROR": message,
                                                            "FAKE_GH_VIEW_EXIT": status})
                    self.assert_blocked_without_writes(result, "Could not inspect release")
                    self.assertIn(message, result.stdout.decode())
                    self.assertFalse(retain.exists())
                    self.assertFalse(any("verify" in argv for argv in self.fx.calls("mvn")))

    def test_candidate_modes_require_maven_to_run_on_jdk_25(self):
        for args in (("--prepare", str(self.retain)), ("--dry-run",)):
            for version in ("21.0.9", "26-ea", "250.0.1", "unknown"):
                with self.subTest(mode=args[0], version=version):
                    self.fx.log.write_text("")
                    result = self.fx.run_release(*args, env={"FAKE_MAVEN_JAVA": version})
                    self.assert_blocked_without_writes(result, "JDK 25")
                    self.assertIn("JAVA_HOME", result.stdout.decode())
                    self.assertIn(version, result.stdout.decode())
                    self.assertFalse(self.retain.exists())
                    self.assertFalse(any("verify" in argv for argv in self.fx.calls("mvn")))

    def test_prepare_checks_maven_java_version_and_accepts_jdk_25(self):
        for version in ("25", "25-ea", "25.0.5.1"):
            with self.subTest(version=version):
                self.fx.log.write_text("")
                result = self.fx.run_release("--prepare", str(self.retain.parent / version),
                                             env={"FAKE_MAVEN_JAVA": version})
                self.assertEqual(result.returncode, 0, result.stdout.decode())
                maven = self.fx.calls("mvn")
                version_check, = (argv for argv in maven if "-v" in argv)
                verify = next(argv for argv in maven if "verify" in argv)
                self.assertLess(maven.index(version_check), maven.index(verify))

    def test_tag_at_another_commit_blocks_publication(self):
        manifest, authority, uat = self.approved()
        self.fx.tag_origin(TAG, self.fx.git_raw("rev-parse", "HEAD~1"))
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), TAG)

    def test_release_query_errors_are_not_absence(self):
        manifest, authority, uat = self.approved()
        for message in ("HTTP 401: Bad credentials", "HTTP 403: API rate limit exceeded",
                        "HTTP 500: Internal Server Error", "dial tcp: connection refused",
                        "HTTP 404: Not Found (repository inaccessible)",
                        "release not found\ntransport error"):
            with self.subTest(message=message):
                self.fx.log.write_text("")
                result = self.publish(manifest, authority, uat, env={"FAKE_GH_VIEW_ERROR": message})
                self.assert_blocked_without_writes(result, "Could not inspect release")

    def test_release_inspection_keeps_the_callers_locale(self):
        manifest, authority, uat = self.approved()
        self.fx.log.write_text("")
        result = self.publish(manifest, authority, uat, "--dry-run", env={"LC_ALL": "C.UTF-8"})
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        views = [entry for entry in map(json.loads, self.fx.log.read_text().splitlines())
                 if entry["tool"] == "gh" and entry["argv"][:2] == ["release", "view"]]
        self.assertTrue(views)
        self.assertTrue(all(entry["lc_all"] == "C.UTF-8" for entry in views), views)

    def test_asset_download_retries_with_a_clean_directory(self):
        manifest, authority, uat = self.approved()
        assets = {name: (self.retain / name).read_bytes() for name in self.expected_assets()}
        self.fx.add_release(TAG, self.fx.head(), assets, draft=True)
        self.fx.log.write_text("")
        result = self.publish(manifest, authority, uat, "--dry-run", env={"FAKE_GH_DOWNLOAD_ERROR": "once"})
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        retry = [entry for entry in map(json.loads, self.fx.log.read_text().splitlines())
                 if entry["tool"] == "sleep" or entry["argv"][:2] == ["release", "download"]]
        self.assertEqual([entry["tool"] for entry in retry], ["gh", "sleep", "gh"])
        self.assertLessEqual(float(retry[1]["argv"][0]), 5)
        self.assertGreater(float(retry[1]["argv"][0]), 0)
        self.assertEqual(self.fx.gh_writes(), [])

    def test_repeated_download_errors_stop_before_classifying_or_writing(self):
        manifest, authority, uat = self.approved()
        assets = {name: (self.retain / name).read_bytes() for name in self.expected_assets()}
        self.fx.add_release(TAG, self.fx.head(), assets, draft=True)
        self.fx.log.write_text("")
        result = self.publish(manifest, authority, uat, env={"FAKE_GH_DOWNLOAD_ERROR": "always"})
        self.assert_blocked_without_writes(result, "Could not download release assets")
        self.assertIn("simulated asset transport error on first attempt", result.stdout.decode())
        self.assertIn("simulated asset transport error on retry", result.stdout.decode())
        self.assertEqual(len([a for a in self.fx.calls("gh") if a[:2] == ["release", "download"]]), 2)

    def test_existing_release_with_different_bytes_is_never_replaced(self):
        manifest, authority, uat = self.approved()
        head = self.fx.head()
        other = (self.retain / PRIMARY).read_bytes() + b"different build"
        self.fx.add_release(TAG, head, {PRIMARY: other})
        before = self.fx.release_assets()
        result = self.publish(manifest, authority, uat)
        self.assert_blocked_without_writes(result, "mismatch")
        self.assertEqual(self.fx.release_assets(), before)

    def test_existing_release_on_another_target_is_refused(self):
        manifest, authority, uat = self.approved()
        self.fx.add_release(TAG, self.fx.git_raw("rev-parse", "HEAD~1"), {}, draft=True)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "target")

    def test_existing_release_with_an_unexpected_asset_is_refused(self):
        manifest, authority, uat = self.approved()
        self.fx.add_release(TAG, self.fx.head(), {"extra.jar": b"PK"}, draft=True)
        self.assert_blocked_without_writes(self.publish(manifest, authority, uat), "unexpected")

    def test_publish_dry_run_rechecks_without_writing(self):
        manifest, authority, uat = self.approved()
        result = self.publish(manifest, authority, uat, "--dry-run")
        output = result.stdout.decode()
        self.assertEqual(result.returncode, 0, output)
        self.assertIn("not acceptance evidence", output)
        self.assertEqual(re.findall(r"^  asset +(.+)$", output, flags=re.M), list(RELEASE_ASSETS))
        self.assertEqual(self.fx.gh_writes(), [])
        self.assertIsNone(self.fx.release_assets())
        self.assert_no_build()

    # ---------------------------------------------------------- idempotency

    def test_interrupted_publication_is_reconciled_without_replacement(self):
        manifest, authority, uat = self.approved()
        first = self.publish(manifest, authority, uat, env={"FAKE_GH_FAIL_AFTER_ASSETS": "2"})
        self.assertNotEqual(first.returncode, 0)
        partial = self.fx.release_assets()
        self.assertEqual(len(partial), 2)
        self.assertTrue(self.fx.gh_state_data()["releases"][TAG]["draft"])
        self.fx.log.write_text("")
        second = self.publish(manifest, authority, uat)
        output = second.stdout.decode()
        self.assertEqual(second.returncode, 0, output)
        self.assert_no_build()
        gh = self.fx.calls("gh")
        self.assertEqual([a for a in gh if a[:2] == ["release", "create"]], [], "a retry never creates twice")
        uploads = [a for a in gh if a[:2] == ["release", "upload"]]
        self.assertEqual(len(uploads), 1, output)
        uploaded = sorted(Path(p).name for p in uploads[0][3:])
        self.assertEqual(uploaded, sorted(set(self.expected_assets()) - set(partial)))
        self.assertEqual(self.fx.release_assets(), self.expected_assets())
        self.assertFalse(self.fx.gh_state_data()["releases"][TAG]["draft"])
        self.assertEqual(self.fx.git_raw("--git-dir", str(self.fx.origin), "rev-parse", TAG + "^{commit}",
                                         cwd=self.fx.root), self.fx.head())
        self.assertFalse(any("--clobber" in a for a in gh))

    def test_completing_a_draft_applies_the_requested_notes_and_prerelease(self):
        manifest, authority, uat = self.approved()
        first = self.publish(manifest, authority, uat, env={"FAKE_GH_FAIL_AFTER_ASSETS": "2"})
        self.assertNotEqual(first.returncode, 0)
        rel = self.fx.gh_state_data()["releases"][TAG]
        self.assertTrue(rel["draft"])
        self.assertFalse(rel["prerelease"])
        second = self.publish(manifest, authority, uat, "--notes", "Corrected notes.", "--prerelease")
        self.assertEqual(second.returncode, 0, second.stdout.decode())
        rel = self.fx.gh_state_data()["releases"][TAG]
        self.assertFalse(rel["draft"])
        self.assertEqual(rel["notes"], "Corrected notes.", "the completed draft carries this run's notes")
        self.assertTrue(rel["prerelease"], "the completed draft carries this run's --prerelease")

    def test_every_release_call_names_the_origin_repository(self):
        manifest, authority, uat = self.approved()
        self.fx.log.write_text("")
        result = self.publish(manifest, authority, uat)
        self.assertEqual(result.returncode, 0, result.stdout.decode())
        release_calls = [argv for argv in self.fx.calls("gh", raw=True) if argv[:1] == ["release"]]
        self.assertTrue(release_calls)
        for argv in release_calls:
            with self.subTest(argv=argv):
                self.assertEqual(argv.count("--repo"), 1)
                self.assertEqual(argv[argv.index("--repo") + 1], REPO)

    def test_repeat_after_success_changes_nothing(self):
        manifest, authority, uat = self.approved()
        self.assertEqual(self.publish(manifest, authority, uat).returncode, 0)
        published = self.fx.release_assets()
        self.fx.log.write_text("")
        again = self.publish(manifest, authority, uat)
        self.assertEqual(again.returncode, 0, again.stdout.decode())
        self.assertEqual(self.fx.gh_writes(), [])
        self.assertEqual(self.fx.release_assets(), published)
        self.assertIn("already published", again.stdout.decode())

    def test_readback_detects_a_corrupted_dialog_pack(self):
        manifest, authority, uat = self.approved()
        result = self.publish(manifest, authority, uat, env={"FAKE_GH_CORRUPT_UPLOAD": CONTROLS})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("readback", result.stdout.decode())

    def test_readback_detects_a_corrupted_upload(self):
        manifest, authority, uat = self.approved()
        result = self.publish(manifest, authority, uat, env={"FAKE_GH_CORRUPT_UPLOAD": PRIMARY})
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("readback", result.stdout.decode())

    # ---------------------------------------------------------- concurrency

    def test_concurrent_operation_on_the_same_version_is_rejected(self):
        manifest, authority, uat = self.approved()
        lock = lock_path(self.fx)
        lock.mkdir()
        result = self.publish(manifest, authority, uat)
        self.assert_blocked_without_writes(result, "in progress")
        self.assertTrue(lock.exists(), "a run must never remove a lock it did not take")
        lock.rmdir()
        self.assertEqual(self.publish(manifest, authority, uat).returncode, 0)
        self.assertFalse(lock.exists(), "the lock is released after the run")

    def test_prepare_is_rejected_while_the_version_is_locked(self):
        lock = lock_path(self.fx)
        lock.mkdir()
        result = self.prepare()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("in progress", result.stdout.decode())
        self.assertFalse(self.retain.exists())

    # ------------------------------------------------------------- helper model

    def test_compare_classifies_remote_assets(self):
        manifest = self.prepared()
        remote = self.fx.root / "remote"
        remote.mkdir()
        result = self.fx.run_helper("compare", "--release-set", "--manifest", str(manifest), "--remote-dir", str(remote))
        self.assertEqual(result.returncode, 3, result.stderr.decode())
        self.assertEqual(json.loads(result.stdout.decode())["status"], "absent")
        shutil.copyfile(str(self.retain / PRIMARY), str(remote / PRIMARY))
        result = self.fx.run_helper("compare", "--release-set", "--manifest", str(manifest), "--remote-dir", str(remote))
        self.assertEqual(result.returncode, 3)
        self.assertEqual(json.loads(result.stdout.decode())["status"], "partial")
        for name in RELEASE_ASSETS:
            shutil.copyfile(str(self.retain / name), str(remote / name))
        result = self.fx.run_helper("compare", "--release-set", "--manifest", str(manifest), "--remote-dir", str(remote))
        self.assertEqual(result.returncode, 0)
        self.assertEqual(json.loads(result.stdout.decode())["status"], "identical")
        flip_last_byte(remote / SOURCES)
        result = self.fx.run_helper("compare", "--release-set", "--manifest", str(manifest), "--remote-dir", str(remote))
        self.assertEqual(result.returncode, 1)
        self.assertEqual(json.loads(result.stdout.decode())["mismatched"], [SOURCES])


if __name__ == "__main__":
    unittest.main()
