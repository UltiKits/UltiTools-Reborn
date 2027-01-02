#!/usr/bin/env python3
"""Canonical retained-artifact model for the UltiTools-API release handoff.

release.sh builds a release candidate once, in --prepare mode, and keeps the exact bytes it
built. Independent acceptance (UAT, review, a human decision) then judges those bytes, and
--publish-approved publishes the same bytes without building again. This helper is the single
place that defines what "the same bytes" means:

  plan      list the release projects after checking source POMs, versions and (for builds) READMEs
  retain    copy each build's exact JAR, POM, sources and javadoc to a NEW directory, plus the
            GitHub Packages POM for the framework only; write one public manifest per project
  validate  re-check a manifest, the retained bytes, the source commit they came from and,
            when given, the authority and UAT receipts that accepted that exact manifest
            --primary-jar instead checks one local JAR's content and expected --version (including
            SNAPSHOTs); it cannot accept release authority, UAT receipts or a publication handoff
  stage     print the retained files to upload, in manifest order, after re-validating them
  compare   classify assets already on a release (downloaded into a directory) against the
            manifest: identical, partial or absent (reconcilable) or mismatch (never replaced)

Framework publication (publish-packages.yml, after a release with the retained assets is published):

  repository-state  read the primary JAR and POM at their coordinate in a Maven repository (Maven Central, or
                    GitHub Packages with a bearer token taken from an environment variable) and classify them
                    against the manifest: absent, identical, or a refused mismatch or partial coordinate
  central-inputs    validate the downloaded retained files, their source commit and tag and the four detached
                    signatures, then write the private registrar list and publisher model and compile
                    the release-only Maven core extension
                    (.github/scripts/maven) into an ephemeral helper JAR; nothing product is built
  central-recheck   re-hash every listed file and re-verify the signatures after publication

The manifest is public: it names files by basename and carries no local path, no approval
text and no receipt. Authority stays in the separate receipts, which are never uploaded.

Standard library only. The helper never runs a product build, only runs read-only git commands and makes no
network write. repository-state reads Maven repositories over HTTPS. central-inputs and central-recheck run
gpg --verify, and central-inputs compiles the small registrar source with the installed JDK's javac.
Exit codes: 0 ok, 1 refused, 2 usage error; compare uses 3 when the remote holds an identical subset that a
retry may complete.
"""

import argparse
import hashlib
import io
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import zipfile
import xml.etree.ElementTree as element_tree
from pathlib import Path

SCHEMA_VERSION = 1
FRAMEWORK_POM = "pom.xml"
TESTKIT_POM = "testkit/pom.xml"
RELEASE_PROJECTS = {FRAMEWORK_POM: ("com.ultikits", "UltiTools-API"),
                    TESTKIT_POM: ("com.ultikits", "ultitools-testkit")}
HEX40 = re.compile(r"^[0-9a-f]{40}$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")
FORMAL_VERSION = re.compile(r"^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$")
REPO_RE = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
COORD_RE = re.compile(r"^[A-Za-z0-9_][A-Za-z0-9_.-]*$")
GITHUB_URL = re.compile(r"github\.com[:/]([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?/?$")
RELEASE_READMES = ("README.md", "README.zh-CN.md")
# The Paper API that the copied dependencies use has no version without this suffix.
RELEASE_README_ALLOWLIST = dict.fromkeys(
    RELEASE_READMES, ("        <version>1.21.8-R0.1-SNAPSHOT</version><scope>provided</scope>",))
RELEASE_AGENT_DOCS = "src/main/agent-docs"  # packaged in the framework JAR
# Match version-bearing references, leaving historical prose and third-party dependencies alone.
README_ARTIFACT = "(?:" + "|".join(re.escape(name) for _, name in RELEASE_PROJECTS.values()) + ")"
# For intentional links to older release notes, add the exact line to RELEASE_README_ALLOWLIST for that file.
README_VERSION = re.compile(
    rf"(?:<groupId>\s*com\.ultikits\s*</groupId>\s*<artifactId>\s*{README_ARTIFACT}\s*</artifactId>\s*<version>\s*"
    rf"|(?<![\w.-])com\.ultikits:{README_ARTIFACT}:"
    rf"|central\.sonatype\.com/artifact/com\.ultikits/{README_ARTIFACT}/"
    r"|github\.com/UltiKits/UltiTools-Reborn/releases/(?:tag|download)/v?"
    r"|(?:github\.com/UltiKits/UltiTools-Reborn/(?:blob|tree|raw)|raw\.githubusercontent\.com/UltiKits/UltiTools-Reborn)"
    r"/(?:refs/tags/)?v"
    r"|dev\.ultikits\.com/(?:zh/)?(?:api|guide/release-notes)/)"
    r"(\d+\.\d+\.\d+(?:[.+-][a-z0-9_-]+)*)"
    r"|(?<![\w.-])UltiTools-API-(\d+\.\d+\.\d+)\.jar\b"
    r"|img\.shields\.io/badge/Maven_Central-(\d+\.\d+\.\d+)", re.IGNORECASE
)
SNAPSHOT_SUFFIX = re.compile(r"-snapshot\b", re.IGNORECASE)
CENTRAL_SNAPSHOT_URL = re.compile(
    r"(?i)(?<![\w.-])central\.sonatype\.com/repository/maven-snapshots(?=$|[/#?\s<>\[\]()'\"`])"
)
PRERELEASE_DOC_LINK = re.compile(
    r"(?i)(?:https?:)?//(?:(?:www\.)?github\.com/ultikits/ultitools-dev-doc/(?:blob|tree|raw|edit)/"
    r"|raw\.githubusercontent\.com/ultikits/ultitools-dev-doc/)(?:refs/heads/)?alpha(?=$|[/#?\s<>\[\]()'\"`])"
)
# The four files Maven Central receives, each with a detached signature. The GitHub Packages POM is retained and
# released with them but is never signed or sent to Central.
CENTRAL_ROLES = ("javadoc", "pom", "primary", "sources")
# GitHub Packages keeps the coordinate com.ultikits:ultitools-api it has always used. Gradle refuses a POM whose
# artifactId differs from its coordinate, so that registry gets the flattened POM with only the project
# artifactId lower-cased (maintainer decision, Phase 21).
GITHUB_PACKAGES_ROLE = "github-packages-pom"
# Release downloads only. Maven repositories keep the same coordinates and attachments.
DIALOG_PACKS = {"dialog-controls": "ultitools-dialog-controls-2.zip",
                "dialog-panel": "ultitools-dialog-panel-3.zip"}
DEMO_ROLE = "demo-module"
DEMO_POM = "examples/demo-module/pom.xml"


def project_roles(pom):
    return tuple(sorted((*DIALOG_PACKS, DEMO_ROLE, GITHUB_PACKAGES_ROLE, *CENTRAL_ROLES))) if pom == FRAMEWORK_POM else CENTRAL_ROLES


def manifest_project(manifest):
    gav = (manifest["group_id"], manifest["artifact_id"])
    return next((pom for pom, coordinates in RELEASE_PROJECTS.items() if coordinates == gav), None)
MANIFEST_KEYS = ("artifact_id", "artifacts", "bytes", "filename", "group_id", "identify_string",
                 "plugin_api_version", "prior_served_version", "product_tree", "repo", "schema_version",
                 "sha256", "source_head", "version")
TESTKIT_SKIP = "testkit_skip"
ARTIFACT_KEYS = ("bytes", "filename", "role", "sha256")
READ_ONLY_GIT = ("cat-file", "config", "rev-parse", "tag")

# Receipt contracts shared with the private release-evidence checker. The checker remains the
# full validator; this helper re-checks the fields that bind a receipt to one manifest.
AUTHORITY_SCHEMA = "phase21-authority/1"
GATES_SCHEMA = "phase21-gates/1"
PUBLISH_ACTIONS = ["central-publish", "release", "tag"]
PUBLISH_DESTINATIONS = ["GitHub", "MavenCentral"]
REQUIRED_GATES = ("ci", "codacy", "own-review", "tests", "uat", "verification")
CROSS_FAMILY_GATES = ("codex-review", "opus-review")
QUOTA_SKIPPABLE = ("codacy",) + CROSS_FAMILY_GATES
BOOLEAN_APPROVAL_KEYS = ("approved", "approval", "authorized", "is_approved", "granted")


class Problems(object):
    """Collects every refusal reason so one run reports all of them."""

    def __init__(self):
        self.items = []

    def add(self, code, detail):
        self.items.append((code, str(detail)))

    def __bool__(self):
        return bool(self.items)

    __nonzero__ = __bool__

    def emit(self):
        for code, detail in self.items:
            sys.stderr.write("refused: %s: %s\n" % (code, detail))


# ------------------------------------------------------------------------- basics

def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def canonical_manifest_bytes(manifest):
    return (json.dumps(manifest, indent=2, sort_keys=True, ensure_ascii=True) + "\n").encode("ascii")


def is_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


def version_tuple(value):
    match = FORMAL_VERSION.fullmatch(value) if isinstance(value, str) else None
    return tuple(int(part) for part in match.groups()) if match else None


def api_level(version):
    """The module API level UltiTools.parsePluginVersion gives this version, or None if it refuses it."""
    major, minor, patch = version
    two_digit_parts = version >= (7, 10, 0)
    if major > 9 or max(minor, patch) > (99 if two_digit_parts else 9):
        return None
    return major * 10000 + minor * 100 + patch if two_digit_parts else major * 100 + minor * 10 + patch


def check_release_version(value, problems):
    """Limit publication only. Historical tags and Maven plugin versions use the general parser."""
    version = version_tuple(value)
    if version is None:
        problems.add("version_format", "%r is not a formal MAJOR.MINOR.PATCH version" % value)
    elif api_level(version) is None:
        problems.add("module_api_level", f"Cannot publish version {value}. It has no module API level (#1462): "
                     "minor and patch must be 0-9 before 7.10.0 and 0-99 from 7.10.0 on, and major at most 9.")
    else:
        return version
    return None


def read_regular(path, problems, label):
    """Read a retained file in one pass; size and digest come from the same bytes."""
    path = Path(path)
    try:
        info = os.lstat(str(path))
    except OSError:
        problems.add("file_missing", "%s: %s is missing" % (label, path.name))
        return None
    if stat.S_ISLNK(info.st_mode) or not stat.S_ISREG(info.st_mode):
        problems.add("file_not_regular", "%s: %s must be a regular file, not a link" % (label, path.name))
        return None
    with open(str(path), "rb") as handle:
        return handle.read()


def reject_duplicate_keys(pairs):
    seen = {}
    for key, value in pairs:
        if key in seen:
            raise ValueError("duplicate key %r" % key)
        seen[key] = value
    return seen


def load_json_record(path, problems, label):
    raw = read_regular(path, problems, label)
    if raw is None:
        return None, None
    if not raw.strip():
        problems.add("record_empty", "%s is empty" % label)
        return None, raw
    try:
        data = json.loads(raw.decode("utf-8"), object_pairs_hook=reject_duplicate_keys)
    except (UnicodeDecodeError, ValueError) as exc:
        problems.add("record_invalid_json", "%s: %s" % (label, exc))
        return None, raw
    if not isinstance(data, dict) or not data:
        problems.add("record_empty", "%s must be a non-empty JSON object" % label)
        return None, raw
    return data, raw


# ----------------------------------------------------------------------------- git

def run_git(checkout, *args):
    if not args or args[0] not in READ_ONLY_GIT:
        raise RuntimeError("git %s is not a read-only command allowed here" % (args[:1],))
    result = subprocess.run(["git", "-C", str(checkout)] + list(args), stdin=subprocess.DEVNULL,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    return result.returncode, result.stdout


def git_text(checkout, *args):
    code, out = run_git(checkout, *args)
    return out.decode("utf-8", "replace").strip() if code == 0 else None


def origin_repo(checkout):
    url = git_text(checkout, "config", "--get", "remote.origin.url")
    match = GITHUB_URL.search(url or "")
    return "%s/%s" % match.groups() if match else None


# ------------------------------------------------------------------- content checks

def check_release_readmes(checkout, version, problems):
    """Check the READMEs and packaged agent docs, allowing only exact, intentional lines listed for each file."""
    checkout = Path(checkout)
    # The build leaves dot files, such as .DS_Store, out of the JAR.
    agent_docs = sorted(path.relative_to(checkout).as_posix()
                        for path in (checkout / RELEASE_AGENT_DOCS).rglob("*")
                        if not path.is_dir() and not path.name.startswith("."))
    for filename in (*RELEASE_READMES, *agent_docs):
        code = "readme_version" if filename in RELEASE_READMES else "agent_docs_version"
        allowed = RELEASE_README_ALLOWLIST.get(filename, ())
        raw = read_regular(checkout / filename, problems, filename)
        if raw is None:
            continue
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError:
            problems.add("readme_not_utf8", "%s must be UTF-8" % filename)
            continue
        lines = text.splitlines()
        reported = set()  # A badge and its link may repeat the same version on one line.
        for match in README_VERSION.finditer(text):
            actual = match.group(match.lastindex)
            if actual != version:
                number = text.count("\n", 0, match.start(match.lastindex)) + 1
                if lines[number - 1] not in allowed and (number, actual) not in reported:
                    reported.add((number, actual))
                    problems.add(code, f"{filename}:{number}: expected {version}, found {actual}")
        if filename not in RELEASE_READMES:
            continue  # Agent docs may describe snapshots; only their versioned references are pinned.
        for number, line in enumerate(lines, 1):
            if line in allowed:
                continue
            if SNAPSHOT_SUFFIX.search(line):
                problems.add("readme_snapshot", "%s:%d: contains -SNAPSHOT" % (filename, number))
            if CENTRAL_SNAPSHOT_URL.search(line):
                problems.add("readme_snapshot_repository", "%s:%d: contains the Central snapshot repository URL"
                             % (filename, number))
            if PRERELEASE_DOC_LINK.search(line):
                problems.add("readme_prerelease_docs", "%s:%d: contains a pre-release documentation link"
                             % (filename, number))


def check_release_compatibility(checkout, version, problems, *, opening_minor=False):
    """Check the page of the release's minor version against its recorded heading order."""
    section = version.rsplit(".", 1)[0]
    order_path = "compatibility/section-order.json"
    order, _ = load_json_record(checkout / order_path, problems, order_path)
    filename = f"compatibility/{section}.md"
    if not os.path.lexists(checkout / filename):
        # A version bump may precede the first entry. Once either side exists, require both.
        if opening_minor and order is not None and section not in order:
            return
        problems.add("compatibility_release_section", f"{filename} is missing; add the page for {section}")
        return
    raw = read_regular(checkout / filename, problems, filename)
    if raw is None:
        return
    try:
        lines = raw.decode("utf-8").splitlines()
    except UnicodeDecodeError:
        problems.add("compatibility_not_utf8", f"{filename} must be UTF-8")
        return

    level_one = re.compile(r"^#[ \t]+(.+?)\s*$")
    level_two = re.compile(r"^##[ \t]+(.+?)\s*$")
    fence = re.compile(r"^ {0,3}(`{3,}|~{3,})(.*)$")
    entry_title = re.compile(r"^(?:[-+*]|[0-9]{1,9}[.)])[ \t]+(?:\*\*[^*]+\*\*\.?[ \t]+)+")
    draft_marker = re.compile(r"(?:TODO|TBD|placeholder|no entries yet)(?:[.!]|:.*)?", re.IGNORECASE)
    open_fence = None
    titles = []
    headings = []
    for number, line in enumerate(lines, 1):
        marker = fence.match(line)
        if open_fence:
            if (marker and marker[1].startswith(open_fence) and not marker[2].strip()):
                open_fence = None
            continue
        if marker:
            open_fence = marker[1]
            continue
        title = level_one.match(line)
        if title:
            titles.append(title[1])
        heading = level_two.match(line)
        if heading:
            headings.append(heading[1])
        plain = re.sub(r"^\s*<!--|-->\s*$", "", line).strip()
        plain = entry_title.sub("", plain).strip(" \t*_`-")
        if draft_marker.fullmatch(plain):
            problems.add("compatibility_placeholder", f"{filename}:{number}: placeholder in the {section} notes")
    expected = order.get(section) if order is not None else None
    if not isinstance(expected, list) or not expected or not all(
            isinstance(heading, str) and heading.strip() for heading in expected
    ) or len(expected) != len(set(expected)):
        problems.add("compatibility_section_order", f"{order_path} must list unique section titles for {section}")
    elif titles != [section]:
        problems.add("compatibility_release_section", f"{filename} must have '# {section}' as its only level-one heading")
    elif headings != expected:
        problems.add("compatibility_section_order",
                     f"{filename}: expected sections {expected!r}, found {headings!r}. "
                     f"If the change is intentional, update {order_path} in the same commit.")


def open_zip(data, problems, label):
    try:
        archive = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile as exc:
        problems.add("zip_unreadable", "%s: %s" % (label, exc))
        return None, None
    names = archive.namelist()
    if len(names) != len(set(names)):
        problems.add("zip_duplicate_entry", "%s repeats an entry name" % label)
        return None, None
    bad = archive.testzip()
    if bad is not None:
        problems.add("zip_crc_mismatch", "%s: entry %s fails its CRC check" % (label, bad))
        return None, None
    return archive, names


def parse_plugin_yml(text, problems):
    values = {}
    for line in text.splitlines():
        if not line or line[0] in " \t#-":
            continue
        match = re.match(r"^([A-Za-z][A-Za-z0-9_-]*):\s*(.*?)\s*$", line)
        if not match:
            continue
        key, value = match.groups()
        if len(value) >= 2 and value[0] in "'\"" and value[-1] == value[0]:
            value = value[1:-1]
        if key in values:
            problems.add("plugin_yml_duplicate_key", key)
        values[key] = value
    return values


def inspect_primary(data, version, problems, *, packs=None):
    """Return (main class entry, paper-plugin.yml values) of the shaded Paper plugin JAR."""
    archive, names = open_zip(data, problems, "primary JAR")
    if archive is None:
        return None, {}
    if packs is not None:
        for role, name in DIALOG_PACKS.items():
            digest = "META-INF/" + name + ".sha256"
            if digest not in names or archive.read(digest) != sha256_bytes(packs[role]).encode("ascii"):
                problems.add("pack_digest", "%s does not match the primary JAR" % name)
    if "plugin.yml" in names:
        problems.add("legacy_plugin_yml_present", "the primary JAR still contains a legacy root plugin.yml")
    if "paper-plugin.yml" not in names:
        problems.add("paper_plugin_yml_missing", "the primary JAR has no root paper-plugin.yml; this is not a Paper plugin JAR")
        return None, {}
    plugin = parse_plugin_yml(archive.read("paper-plugin.yml").decode("utf-8", "replace"), problems)
    if plugin.get("version") != version:
        problems.add("plugin_version_mismatch", "paper-plugin.ymlversion %r, release %r" % (plugin.get("version"), version))
    main = plugin.get("main") or ""
    entry = main.replace(".", "/") + ".class"
    if not main or entry not in names:
        problems.add("main_class_missing", "paper-plugin.ymlmain %r has no class entry; wrong JAR selected" % main)
    if not plugin.get("api-version"):
        problems.add("plugin_api_version_missing", "paper-plugin.ymldeclares no api-version")
    return entry, plugin


def inspect_sources(data, main_entry, problems):
    archive, names = open_zip(data, problems, "sources JAR")
    if archive is None:
        return
    if not any(name.endswith(".java") for name in names):
        problems.add("sources_without_java", "the sources JAR holds no .java entry")
    if main_entry and main_entry[:-len(".class")] + ".java" not in names:
        problems.add("sources_main_missing", "the sources JAR lacks the main class source")
    if any(name.endswith(".class") for name in names):
        problems.add("sources_with_classes", "the sources JAR holds compiled classes")


def inspect_javadoc(data, problems):
    archive, names = open_zip(data, problems, "javadoc JAR")
    if archive is None:
        return
    if "index.html" not in names:
        problems.add("javadoc_index_missing", "the javadoc JAR has no index.html")
    if any(name.endswith(".class") for name in names):
        problems.add("javadoc_with_classes", "the javadoc JAR holds compiled classes")


def parse_release_xml(data):
    """Parse local release XML without accepting DTDs or entity declarations."""
    if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
        raise element_tree.ParseError("DOCTYPE and ENTITY declarations are not release metadata")
    # Parses this release's own POM, never untrusted XML.
    parser = element_tree.XMLParser()  # nosemgrep
    parser.feed(data)
    return parser.close()


# Flattened publication POMs contain only these top-level elements. Older retained POMs, like the
# UltiTools-API 6.2.5 POM on Central, can also have a build that only declares the Central extension.
# Neither shape permits dependencies, repositories, profiles, properties, or other build configuration.
PUBLICATION_POM_ELEMENTS = ("modelVersion", "groupId", "artifactId", "version", "name", "description", "url",
                            "licenses", "developers", "scm")
PUBLICATION_BUILD_PLUGIN = ("org.sonatype.central", "central-publishing-maven-plugin")
PUBLICATION_BUILD_PROFILE = "central-publishing"
PUBLICATION_PLUGIN_ELEMENTS = ("groupId", "artifactId", "version", "extensions")


def local_name(element):
    return element.tag.split("}", 1)[-1] if isinstance(element.tag, str) else ""


def check_publication_build(build, problems):
    """The build may only declare the Central publisher as an extension, as the 6.2.5 POM does."""
    plugins = list(build)
    entries = list(plugins[0]) if len(plugins) == 1 and local_name(plugins[0]) == "plugins" else []
    fields = {}
    if len(entries) == 1 and local_name(entries[0]) == "plugin":
        fields = dict((local_name(child), (child.text or "").strip()) for child in entries[0] if not list(child))
    if sorted(fields) != sorted(PUBLICATION_PLUGIN_ELEMENTS) or len(list(entries[0])) != len(fields) \
            or (fields["groupId"], fields["artifactId"]) != PUBLICATION_BUILD_PLUGIN \
            or fields["extensions"] != "true" or not fields["version"]:
        problems.add("pom_publication_build", "the publication POM's build must only declare %s:%s as an "
                     "extension" % PUBLICATION_BUILD_PLUGIN)


def check_publication_shape(root, problems):
    """Require the flattened shape, or the same shape with the legacy publisher extension."""
    names = [local_name(child) for child in root]
    builds = [child for child in root if local_name(child) == "build"]
    if len(builds) > 1 or sorted(name for name in names if name != "build") != sorted(PUBLICATION_POM_ELEMENTS):
        problems.add("pom_publication_section", "the publication POM has %s; expected exactly %s, with at most "
                     "one legacy build section" % (", ".join(sorted(names)), ", ".join(sorted(PUBLICATION_POM_ELEMENTS))))
        return
    if builds:
        check_publication_build(builds[0], problems)


def child_text(element, name):
    return next(((child.text or "").strip() for child in element if local_name(child) == name), "")


def check_testkit_publication_metadata(root, problems):
    """The raw test kit POM needs Central metadata, not the framework's flattened shape."""
    required = ("name", "description", "url", "licenses/license/name", "developers/developer/name",
                "scm/connection", "scm/developerConnection", "scm/url")
    for field in required:
        parts = field.split("/")
        if not any((node.text or "").strip() for node in root.findall("/".join("{*}" + part for part in parts))):
            problems.add("pom_central_metadata", "test kit POM needs nonblank " + "/".join(f"<{part}>" for part in parts))
    # Central serves this POM unchanged, so it must not advertise a development-only repository (#1160). This
    # is the demo module's release rule, applied anywhere a repository can be declared, profiles included.
    repositories = [entry for section in root.iter() if local_name(section) in ("repositories", "pluginRepositories")
                    for entry in section]
    for repository in repositories:
        releases = next((child for child in repository if local_name(child) == "releases"), None)
        if child_text(repository, "id") == "central-snapshots" or "snapshot" in child_text(repository, "url").lower() \
                or (releases is not None and child_text(releases, "enabled") == "false"):
            problems.add("pom_snapshot_repository", "a released test kit POM must not declare the snapshot "
                         "repository %r" % (child_text(repository, "id") or child_text(repository, "url")))


# Maven gives an explicit POM value precedence over a -D user property, so a mode written in a POM silently
# overrides the publishing commands' -DautoPublish=false -DwaitUntil=uploaded (#1165). The caller decides.
PUBLISHER_MODE_PARAMETERS = ("autoPublish", "waitUntil", "waitForPublishCompletion")


def check_publisher_mode(root, problems):
    """A source POM must leave the Central publisher's publishing mode to the command that uploads."""
    found = set()
    for element in root.iter():
        if local_name(element) == "properties":
            found.update(local_name(child) for child in element if local_name(child) in PUBLISHER_MODE_PARAMETERS)
        if local_name(element) != "plugin" or (child_text(element, "groupId"), child_text(element, "artifactId")) \
                != PUBLICATION_BUILD_PLUGIN:
            continue
        for configuration in element.iter():
            if local_name(configuration) == "configuration":
                found.update(local_name(child) for child in configuration
                             if local_name(child) in PUBLISHER_MODE_PARAMETERS)
    if found:
        problems.add("publisher_mode_in_pom", "the POM sets %s; the publishing command alone must choose how "
                     "Central publishes, because a POM value overrides its -D options" % ", ".join(sorted(found)))


def inspect_pom(data, version, problems, publication=False, *, testkit_metadata=False):
    """Return directly declared coordinates and apply the requested publication checks."""
    if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
        problems.add("pom_doctype_refused", "a POM with a DOCTYPE or ENTITY declaration is refused")
        return None, None
    try:
        root = parse_release_xml(data)
    except element_tree.ParseError as exc:
        problems.add("pom_unreadable", exc)
        return None, None
    if publication:
        check_publication_shape(root, problems)
    if testkit_metadata:
        check_testkit_publication_metadata(root, problems)
    fields = {}
    for child in root:
        tag = local_name(child)
        if tag in ("groupId", "artifactId", "version", "packaging"):
            fields[tag] = (child.text or "").strip()
    if fields.get("version") != version:
        problems.add("pom_version_mismatch", "POM version %r, release %r" % (fields.get("version"), version))
    if fields.get("packaging", "jar") != "jar":
        problems.add("pom_packaging", "packaging %r is not jar" % fields.get("packaging"))
    group, artifact = fields.get("groupId"), fields.get("artifactId")
    if not (group and COORD_RE.match(group)) or not (artifact and COORD_RE.match(artifact)):
        problems.add("pom_coordinates", "groupId/artifactId must be declared directly: %r/%r" % (group, artifact))
        return None, None
    return group, artifact


def payload_names(artifact_id, version, pom=FRAMEWORK_POM):
    base = "%s-%s" % (artifact_id, version)
    names = {"primary": base + ".jar", "pom": base + ".pom", "sources": base + "-sources.jar",
             "javadoc": base + "-javadoc.jar"}
    if pom == FRAMEWORK_POM:
        names.update(DIALOG_PACKS)
        names[GITHUB_PACKAGES_ROLE] = base + "-github-packages.pom"
        names[DEMO_ROLE] = "demo-module-%s.jar" % version
    return names


def github_packages_pom(flattened, artifact_id):
    """The flattened POM with exactly one byte-level change: the project's own artifactId lower-cased.
    Returns None when that element does not occur exactly once."""
    original = ("<artifactId>%s</artifactId>" % artifact_id).encode("ascii")
    if flattened.count(original) != 1:
        return None
    return flattened.replace(original, ("<artifactId>%s</artifactId>" % artifact_id.lower()).encode("ascii"))


def check_github_packages_pom(contents, group, artifact_id, version, problems):
    """The GitHub Packages POM must be exactly the derivation of the retained flattened POM."""
    derived = github_packages_pom(contents["pom"], artifact_id or "")
    if derived is None or derived != contents[GITHUB_PACKAGES_ROLE]:
        problems.add("github_packages_pom_mismatch", "the GitHub Packages POM must equal the flattened POM with "
                     "only its project artifactId lower-cased")
        return
    lower = Problems()
    if inspect_pom(derived, version, lower, publication=True) != (group, artifact_id.lower()):
        problems.add("github_packages_pom_mismatch", "the GitHub Packages POM does not declare %s:%s:%s" % (
            group, artifact_id.lower(), version))


def manifest_name(artifact_id, version):
    return "%s-%s-release-manifest.json" % (artifact_id, version)


def inspect_testkit_jar(data, version, problems):
    archive, names = open_zip(data, problems, "test kit JAR")
    if archive is None:
        return
    group, artifact = RELEASE_PROJECTS[TESTKIT_POM]
    metadata = "META-INF/maven/%s/%s/pom.properties" % (group, artifact)
    if metadata not in names or "paper-plugin.yml" in names or "plugin.yml" in names:
        problems.add("testkit_jar", "expected the test kit Maven metadata and no root plugin descriptor")
        return
    fields = dict(line.split("=", 1) for line in archive.read(metadata).decode("utf-8", "replace").splitlines()
                  if "=" in line and not line.startswith("#"))
    if (fields.get("groupId"), fields.get("artifactId"), fields.get("version")) != (group, artifact, version) \
            or not any(name.endswith(".class") for name in names):
        problems.add("testkit_jar", "the test kit JAR needs the expected Maven coordinates and compiled classes")


def inspect_demo_jar(data, problems):
    """The demo is a module: a root plugin.yml that names a class in the JAR."""
    archive, names = open_zip(data, problems, "demo module JAR")
    if archive is None:
        return
    plugin = parse_plugin_yml(archive.read("plugin.yml").decode("utf-8", "replace"), problems) if "plugin.yml" in names else {}
    if (plugin.get("main") or "").replace(".", "/") + ".class" not in names:
        problems.add("demo_jar", "the demo module JAR needs a root plugin.yml and its main class")


def inspect_payloads(contents, version, pom, problems):
    """The framework is a Paper plugin; the test kit is a standalone Maven library."""
    if pom == FRAMEWORK_POM:
        main_entry, plugin = inspect_primary(contents["primary"], version, problems, packs=contents)
        inspect_demo_jar(contents[DEMO_ROLE], problems)
    else:
        inspect_testkit_jar(contents["primary"], version, problems)
        main_entry, plugin = None, {}
    inspect_sources(contents["sources"], main_entry, problems)
    inspect_javadoc(contents["javadoc"], problems)
    group, artifact = inspect_pom(contents["pom"], version, problems, publication=pom == FRAMEWORK_POM,
                                  testkit_metadata=pom == TESTKIT_POM)
    if pom == FRAMEWORK_POM and group and artifact:
        check_github_packages_pom(contents, group, artifact, version, problems)
    return group, artifact, plugin


# ------------------------------------------------------------------------ manifest

def check_manifest_version(manifest, problems):
    version = check_release_version(manifest["version"], problems)
    prior = version_tuple(manifest["prior_served_version"])
    if prior is None:
        problems.add("prior_served_version_format", repr(manifest["prior_served_version"]))
    if version is not None and prior is not None:
        if version == prior:
            problems.add("version_collision", "%s equals the served version; equal versions never overwrite"
                         % manifest["version"])
        elif version < prior:
            problems.add("version_regression", "%s is below the served %s" % (manifest["version"],
                                                                              manifest["prior_served_version"]))


def check_manifest_identity(manifest, pom, problems):
    if manifest["schema_version"] != SCHEMA_VERSION or not is_int(manifest["schema_version"]):
        problems.add("schema_version", "expected %d, got %r" % (SCHEMA_VERSION, manifest["schema_version"]))
    if not isinstance(manifest["repo"], str) or not REPO_RE.match(manifest["repo"]):
        problems.add("repo_format", repr(manifest["repo"]))
    for key in ("group_id", "artifact_id"):
        if not isinstance(manifest[key], str) or not COORD_RE.match(manifest[key]):
            problems.add("coordinate_format", "%s %r" % (key, manifest[key]))
    for key in ("source_head", "product_tree"):
        if not isinstance(manifest[key], str) or not HEX40.match(manifest[key]):
            problems.add("%s_format" % key, repr(manifest[key]))
    check_manifest_version(manifest, problems)
    identify = manifest["identify_string"]
    if identify is not None and (not isinstance(identify, str) or not identify):
        problems.add("identify_string_format", repr(identify))
    if pom == FRAMEWORK_POM:
        if not isinstance(manifest["plugin_api_version"], str) or not manifest["plugin_api_version"]:
            problems.add("plugin_api_version_format", repr(manifest["plugin_api_version"]))
    elif manifest["plugin_api_version"] is not None or identify is not None:
        problems.add("testkit_plugin_metadata", "the test kit manifest has no Paper plugin metadata")


def check_manifest_artifacts(manifest, pom, problems):
    artifacts = manifest["artifacts"]
    if not isinstance(artifacts, list) or not artifacts:
        problems.add("artifacts_empty", "an empty artifact list is never a release candidate")
        return False
    ok = True
    expected = payload_names(manifest["artifact_id"], manifest["version"], pom) if version_tuple(manifest["version"]) else {}
    roles = project_roles(pom)
    actual_roles = []
    for index, artifact in enumerate(artifacts):
        where = "artifacts[%d]" % index
        if not isinstance(artifact, dict) or sorted(artifact) != sorted(ARTIFACT_KEYS):
            problems.add("artifact_fields", "%s must have exactly %s" % (where, ", ".join(ARTIFACT_KEYS)))
            ok = False
            continue
        actual_roles.append(artifact["role"])
        if artifact["role"] not in roles:
            problems.add("artifact_role", "%s role %r" % (where, artifact["role"]))
            ok = False
        elif artifact["filename"] != expected.get(artifact["role"]):
            problems.add("artifact_filename", "%s: %r is not the exact name %r" % (
                where, artifact["filename"], expected.get(artifact["role"])))
            ok = False
        if not is_int(artifact["bytes"]) or artifact["bytes"] <= 0:
            problems.add("artifact_bytes", where)
        if not isinstance(artifact["sha256"], str) or not HEX64.match(artifact["sha256"]):
            problems.add("artifact_sha256", where)
    if not all(isinstance(role, str) for role in actual_roles) or sorted(actual_roles) != list(roles):
        problems.add("artifact_roles", "exactly one each of %s, got %s" % (", ".join(roles), actual_roles))
        ok = False
    if ok:
        names = [a["filename"] for a in artifacts]
        if names != sorted(names):
            problems.add("artifacts_not_sorted", "artifacts must be sorted by filename")
        primary = [a for a in artifacts if a["role"] == "primary"][0]
        for key in ("filename", "bytes", "sha256"):
            if manifest[key] != primary[key]:
                problems.add("primary_mismatch", "top-level %s differs from the primary artifact" % key)
    return ok


def valid_skip_reason(reason):
    return (isinstance(reason, str) and 1 <= len(reason) <= 240 and bool(reason.strip())
            and reason.isprintable() and not reason.startswith("-"))


def cmd_check_skip_reason(args):
    if valid_skip_reason(args.reason):
        return 0
    print("--framework-only requires a short reason (1-240 printable characters).", file=sys.stderr)
    return 1


def testkit_skip(version, reason):
    return {"coordinate": "%s:%s:%s" % (*RELEASE_PROJECTS[TESTKIT_POM], version),
            "reason": reason, "backfill": "pending"}


def check_testkit_skip(manifest, pom, problems):
    if TESTKIT_SKIP not in manifest:
        return
    record = manifest[TESTKIT_SKIP]
    reason = record.get("reason") if isinstance(record, dict) else None
    if (pom != FRAMEWORK_POM or not valid_skip_reason(reason)
            or record != testkit_skip(manifest["version"], reason)):
        problems.add("testkit_skip_invalid", "expected a framework-only skip record for this test kit coordinate")


def validate_manifest_shape(manifest, raw, problems, expected_pom):
    if raw != canonical_manifest_bytes(manifest):
        problems.add("manifest_not_canonical", "the manifest bytes are not its canonical serialization")
    missing = sorted(set(MANIFEST_KEYS) - set(manifest))
    unknown = sorted(set(manifest) - set(MANIFEST_KEYS) - {TESTKIT_SKIP})
    if missing:
        problems.add("manifest_missing_field", ", ".join(missing))
    if unknown:
        problems.add("manifest_unknown_field", "%s (the public manifest allowlists its fields)" % ", ".join(unknown))
    if missing:
        return False
    pom = manifest_project(manifest)
    if pom is None or (expected_pom is not None and pom != expected_pom):
        problems.add("manifest_project", "the manifest coordinates do not match %s" % (expected_pom or "a release project"))
        return False
    check_manifest_identity(manifest, pom, problems)
    check_testkit_skip(manifest, pom, problems)
    return check_manifest_artifacts(manifest, pom, problems)


def load_manifest(path, problems, expected_pom=None):
    manifest, raw = load_json_record(path, problems, "manifest %s" % Path(path).name)
    if manifest is None:
        return None, raw
    if not validate_manifest_shape(manifest, raw, problems, expected_pom):
        return None, raw
    expected = manifest_name(manifest["artifact_id"], manifest["version"])
    if Path(path).name != expected:
        problems.add("manifest_filename", "%r is not the exact name %r" % (Path(path).name, expected))
    return manifest, raw


def check_extra_packs(folder, problems):
    for entry in Path(folder).glob("ultitools-dialog-*.zip"):
        if entry.name not in DIALOG_PACKS.values():
            problems.add("unexpected_asset", "%s is not a release pack" % entry.name)


def check_retained(manifest, folder, problems):
    """Re-hash every retained payload and re-inspect its content; return role -> bytes."""
    contents = {}
    for artifact in manifest["artifacts"]:
        data = read_regular(Path(folder) / artifact["filename"], problems, artifact["role"])
        if data is None:
            continue
        if len(data) != artifact["bytes"]:
            problems.add("bytes_mismatch", "%s: manifest %d, retained %d" % (artifact["filename"], artifact["bytes"],
                                                                             len(data)))
        if sha256_bytes(data) != artifact["sha256"]:
            problems.add("sha256_mismatch", "%s: retained bytes differ from the accepted digest"
                         % artifact["filename"])
        contents[artifact["role"]] = data
    pom = manifest_project(manifest)
    if pom == FRAMEWORK_POM:
        check_extra_packs(folder, problems)
    if len(contents) != len(project_roles(pom)):
        return None
    group, artifact_id, plugin = inspect_payloads(contents, manifest["version"], pom, problems)
    if (group, artifact_id) != (manifest["group_id"], manifest["artifact_id"]):
        problems.add("pom_coordinates", "POM %s:%s, manifest %s:%s" % (group, artifact_id, manifest["group_id"],
                                                                       manifest["artifact_id"]))
    if plugin.get("api-version") != manifest["plugin_api_version"]:
        problems.add("plugin_api_version_mismatch", "paper-plugin.yml%r, manifest %r" % (
            plugin.get("api-version"), manifest["plugin_api_version"]))
    if plugin.get("identify-string") != manifest["identify_string"]:
        problems.add("identify_string_mismatch", "paper-plugin.yml%r, manifest %r (exact comparison)" % (
            plugin.get("identify-string"), manifest["identify_string"]))
    return contents


def testkit_pom_model(project):
    """Normalize only Maven's serialization of the unchanged test kit model."""
    namespace = project.tag[:-len("project")]
    defaults = ((".", "packaging", "jar"),
                ("build/plugins/plugin", "groupId", "org.apache.maven.plugins"),
                ("build/plugins/plugin/executions/execution", "id", "default"))
    for parent_path, name, value in defaults:
        path = "/".join(namespace + part for part in parent_path.split("/")) if parent_path != "." else "."
        for parent in project.findall(path):
            for node in parent.findall(namespace + name):
                if not node.attrib and not len(node) and (node.text or "").strip() == value:
                    parent.remove(node)
    unordered_fields = ("properties", "build/resources/resource", "build/plugins/plugin")
    for field in unordered_fields:
        path = "/".join(namespace + part for part in field.split("/"))
        for node in project.findall(path):
            node[:] = sorted(node, key=lambda child: child.tag)
    project[:] = sorted(project, key=lambda node: node.tag)
    return element_tree.canonicalize(element_tree.tostring(project, encoding="unicode"), strip_text=True)


def testkit_backfill_uses_source_pom(project):
    return not any(
        plugin.findtext("{*}groupId", "").strip() == "org.codehaus.mojo"
        and plugin.findtext("{*}artifactId", "").strip() == "flatten-maven-plugin"
        and plugin.findtext("{*}configuration/{*}pomElements/{*}repositories", "").strip() == "remove"
        for plugin in project.findall("{*}build/{*}plugins/{*}plugin")
    )


def check_testkit_pom(source, retained, problems, *, backfill):
    try:
        source_model = parse_release_xml(source)
        if backfill and testkit_backfill_uses_source_pom(source_model):
            if retained != source:
                problems.add("testkit_pom_not_source_bytes", "the backfilled test kit POM must equal the verified source POM")
            return
        retained_model = parse_release_xml(retained)
    except element_tree.ParseError as exc:
        problems.add("pom_unreadable", exc)
        return
    if any(local_name(child) == "repositories" for child in retained_model):
        problems.add("testkit_pom_repositories", "the retained test kit POM must not declare repositories")
        return
    for child in list(source_model):
        if local_name(child) == "repositories":
            source_model.remove(child)
    if testkit_pom_model(source_model) != testkit_pom_model(retained_model):
        problems.add("testkit_pom_changed_model", "the retained test kit POM must preserve the source model except for repositories")


def check_source(manifest, checkout, problems, contents, *, backfill=False):
    head = manifest["source_head"]
    if git_text(checkout, "cat-file", "-t", head) != "commit":
        problems.add("source_head_unknown", "%s is not a commit in this checkout" % head)
        return
    tree = git_text(checkout, "rev-parse", "--verify", head + "^{tree}")
    if tree != manifest["product_tree"]:
        problems.add("product_tree_mismatch", "commit tree %s, manifest %s" % (tree, manifest["product_tree"]))
    repo = origin_repo(checkout)
    if repo != manifest["repo"]:
        problems.add("source_repo_mismatch", "origin %r, manifest %r" % (repo, manifest["repo"]))
    pom = manifest_project(manifest)
    source = checked_project_pom(checkout, head, pom, manifest["version"], problems)
    if pom == TESTKIT_POM and source is not None and contents is not None:
        check_testkit_pom(source, contents["pom"], problems, backfill=backfill)


def checked_source_pom(checkout, head, problems, pom=FRAMEWORK_POM):
    """Check source provenance separately from the publication payload."""
    code, blob = run_git(checkout, "cat-file", "blob", head + ":" + pom)
    if code != 0:
        problems.add("pom_unreadable", "no %s at %s" % (pom, head))
        return None
    working = read_regular(Path(checkout) / pom, problems, pom)
    if working is not None and blob != working:
        problems.add("pom_not_source_bytes", "the working %s differs from %s" % (pom, head))
    if b"<!DOCTYPE" not in blob and b"<!ENTITY" not in blob:
        try:
            root = parse_release_xml(blob)
        except element_tree.ParseError:
            root = None  # The callers that read the model report the unreadable POM.
        if root is not None:
            local = Problems()
            check_publisher_mode(root, local)
            for code, detail in local.items:
                problems.add(code, "%s: %s" % (pom, detail))
    return blob


def checked_project_pom(checkout, head, pom, version, problems):
    source = checked_source_pom(checkout, head, problems, pom)
    if source is not None:
        local = Problems()
        declared = inspect_pom(source, version, local, testkit_metadata=pom == TESTKIT_POM)
        if declared != RELEASE_PROJECTS[pom]:
            local.add("pom_coordinates", "expected %s:%s" % RELEASE_PROJECTS[pom])
        for code, detail in local.items:
            problems.add(code, "%s: %s" % (pom, detail))
    return source


def cmd_framework_mode(args):
    problems = Problems()
    manifest, _ = load_manifest(args.manifest, problems, FRAMEWORK_POM)
    if problems or manifest is None:
        problems.emit()
        return 1
    print("framework-only" if TESTKIT_SKIP in manifest else "both")
    return 0


def plan_projects(args, problems):
    if args.framework_only:
        return (FRAMEWORK_POM,)
    if args.framework_manifest:
        manifest, _ = load_manifest(args.framework_manifest, problems, FRAMEWORK_POM)
        if manifest is None or problems:
            return ()
        if (manifest["source_head"], manifest["version"]) != (args.source_head, args.version):
            problems.add("release_identity", "the framework manifest does not name this release commit and version")
        if TESTKIT_SKIP in manifest:
            return (FRAMEWORK_POM,)
    return RELEASE_PROJECTS


def cmd_check_version(args):
    problems = Problems()
    if args.snapshot and not args.version.endswith("-SNAPSHOT"):
        problems.add("version_format", f"{args.version!r} is not a -SNAPSHOT version")
    else:
        check_release_version(args.version.removesuffix("-SNAPSHOT") if args.snapshot else args.version, problems)
    if args.snapshot and problems:
        print("::error::This workflow publishes snapshots only. Formal releases require an explicit "
              "maintainer instruction.", file=sys.stderr)
    problems.emit()
    return int(bool(problems))


def cmd_check_compatibility(args):
    """Run the release check on the working tree, including a development POM."""
    checkout = Path.cwd()
    problems = Problems()
    try:
        project = parse_release_xml((checkout / FRAMEWORK_POM).read_bytes())
        declared = child_text(project, "version")
        version = declared.removesuffix("-SNAPSHOT")
        if check_release_version(version, problems) is not None:
            check_release_compatibility(checkout, version, problems, opening_minor=declared.endswith(".0-SNAPSHOT"))
    except (OSError, element_tree.ParseError) as exc:
        problems.add("pom_unreadable", exc)
    problems.emit()
    return int(bool(problems))


def cmd_plan(args):
    """Plan the default pair unless the caller explicitly selects the framework alone."""
    problems = Problems()
    projects = plan_projects(args, problems)
    version = check_release_version(args.version, problems)
    if not HEX40.fullmatch(args.source_head) or version is None:
        problems.add("release_identity", "the release needs a source commit and a publishable MAJOR.MINOR.PATCH version")
    elif git_text(args.source_checkout, "rev-parse", "HEAD") != args.source_head:
        problems.add("source_head_mismatch", "checkout HEAD is not %s" % args.source_head)
    else:
        for pom in projects:
            checked_project_pom(args.source_checkout, args.source_head, pom, args.version, problems)
        if args.check_readmes:
            check_release_readmes(Path(args.source_checkout), args.version, problems)
        if args.check_compatibility:
            check_release_compatibility(Path(args.source_checkout), args.version, problems)
    if problems:
        problems.emit()
        return 1
    for pom in projects:
        group, artifact = RELEASE_PROJECTS[pom]
        github_id = artifact.lower() if pom == FRAMEWORK_POM else "-"
        print("\t".join((pom, group, artifact, manifest_name(artifact, args.version), github_id)))
    return 0


# ------------------------------------------------------------------------ receipts

def check_tag(manifest, tag, checkout, problems):
    """The release tag must be v<version> and, in the checkout, name exactly the accepted source commit."""
    if tag != "v" + manifest["version"]:
        problems.add("tag_mismatch", "tag %r is not v%s" % (tag, manifest["version"]))
        return
    if not checkout:
        problems.add("tag_unverified", "checking the tag needs --source-checkout")
        return
    target = git_text(Path(checkout), "rev-parse", "-q", "--verify", "refs/tags/%s^{commit}" % tag)
    if target != manifest["source_head"]:
        problems.add("tag_mismatch", "tag %s names %r, the accepted source is %s" % (tag, target,
                                                                                  manifest["source_head"]))


def find_boolean_approvals(value, where):
    found = []
    if isinstance(value, dict):
        for key, item in value.items():
            if key in BOOLEAN_APPROVAL_KEYS and item is True:
                found.append("%s.%s" % (where, key))
            found.extend(find_boolean_approvals(item, "%s.%s" % (where, key)))
    elif isinstance(value, list):
        for index, item in enumerate(value):
            found.extend(find_boolean_approvals(item, "%s[%d]" % (where, index)))
    return found


def check_retained_ref(ref, base, problems, where):
    """An evidence reference is {path, sha256} of a retained file next to the receipt."""
    if not isinstance(ref, dict) or not isinstance(ref.get("path"), str) or not ref.get("path"):
        problems.add("evidence_missing", "%s needs {path, sha256} of a retained file" % where)
        return None
    path = Path(ref["path"])
    path = path if path.is_absolute() else Path(base) / path
    data = read_regular(path, problems, where)
    if data is None:
        return None
    if not data.strip():
        problems.add("evidence_empty", where)
        return None
    if sha256_bytes(data) != ref.get("sha256"):
        problems.add("evidence_sha256_mismatch", "%s does not match its recorded digest" % where)
        return None
    return data


def check_authority_response(receipt, path, problems):
    response = receipt.get("human_response")
    text = check_retained_ref(response, Path(path).resolve().parent, problems, "authority.human_response")
    quote = receipt.get("response_decision_quote")
    if text is not None:
        try:
            decoded = text.decode("utf-8")
        except UnicodeDecodeError:
            decoded = None
            problems.add("response_not_utf8", "the retained response is not UTF-8 text")
        if decoded is not None:
            if not isinstance(quote, str) or not quote.strip() or quote not in decoded:
                problems.add("decision_not_in_response", "the decision quote must appear verbatim in the response")
            scope = receipt.get("scope")
            rows = scope.get("accepted_blocked_uat_rows") if isinstance(scope, dict) else None
            if isinstance(rows, list) and valid_row_ids(rows):
                for row in rows:
                    # Dotted prefixes/suffixes belong to row IDs; a sentence-ending period does not.
                    if not re.search(r"(?<![\w.-])" + re.escape(row) + r"(?!\.?[\w-])", decoded):
                        problems.add("accepted_row_not_in_response",
                                     "accepted blocked UAT row %r must appear as a whole token in the response" % row)


def valid_row_ids(rows):
    """Require a non-empty, sorted, unique list of non-empty row-id strings."""
    return (isinstance(rows, list) and bool(rows)
            and all(isinstance(row, str) and bool(row.strip()) for row in rows)
            and rows == sorted(set(rows)))


def check_authority_scope(receipt, manifest, manifest_sha, problems, testkit=None, *, backfill=False):
    """Bind publication scope exactly, allowing only explicit blocked-UAT row acceptance."""
    scope = receipt.get("scope")
    if not isinstance(scope, dict):
        problems.add("authority_scope", "scope must be an object")
        return
    allowed = {"repo", "source_head", "product_tree", "version", "manifest_sha256", "artifacts",
               "destinations", "allowed_actions"}
    if not backfill:
        allowed.add("accepted_blocked_uat_rows")
    if testkit is not None:
        allowed.add("testkit")
        kit, kit_sha = testkit
        expected_testkit = {"manifest_sha256": kit_sha, "artifacts": authority_artifacts(kit)}
        if scope.get("testkit") != expected_testkit:
            problems.add("authority_stale", "scope.testkit must name the exact test kit manifest and its retained files")
    if set(scope) - allowed:
        problems.add("authority_scope", "unknown scope keys: %s" % sorted(set(scope) - allowed))
    if "accepted_blocked_uat_rows" in scope and not valid_row_ids(scope["accepted_blocked_uat_rows"]):
        problems.add("authority_scope", "accepted_blocked_uat_rows must be non-empty, sorted, unique row ids")
    check_authority_binding(receipt, scope, manifest, manifest_sha, problems)
    for field, expected in publication_scope(backfill).items():
        if scope.get(field) != expected:
            code = "authority_actions" if field == "allowed_actions" else "authority_destinations"
            problems.add(code, "%s must be exactly %s, got %r" % (field, expected, scope.get(field)))


def check_authority_binding(receipt, scope, manifest, manifest_sha, problems):
    if receipt.get("repo") != manifest["repo"] or scope.get("repo") != manifest["repo"]:
        problems.add("authority_repo", "receipt repo does not match %s" % manifest["repo"])
    for key in ("source_head", "product_tree", "version"):
        if scope.get(key) != manifest[key]:
            problems.add("authority_stale", "scope.%s %r does not match the manifest %r" % (key, scope.get(key),
                                                                                         manifest[key]))
    if scope.get("manifest_sha256") != manifest_sha:
        problems.add("authority_stale", "scope.manifest_sha256 does not match this manifest's bytes")
    if scope.get("artifacts") != authority_artifacts(manifest):
        problems.add("authority_stale", "scope.artifacts do not equal the manifest's accepted files")

def publication_scope(backfill):
    return {"destinations": ["MavenCentral"], "allowed_actions": ["central-publish"]} if backfill else {
        "destinations": PUBLISH_DESTINATIONS, "allowed_actions": PUBLISH_ACTIONS,
    }


def authority_artifacts(manifest):
    return [{key: artifact[key] for key in ("bytes", "filename", "sha256")} for artifact in manifest["artifacts"]]


def check_authority(manifest, manifest_sha, path, problems, testkit=None, *, backfill=False):
    receipt, _ = load_json_record(path, problems, "authority receipt")
    if receipt is None:
        return
    for where in find_boolean_approvals(receipt, "authority"):
        problems.add("boolean_approval_rejected", "%s: approval is a retained human response, never a flag" % where)
    if receipt.get("schema") != AUTHORITY_SCHEMA or receipt.get("evidence_state") != "observed":
        problems.add("authority_schema", "expected an observed %s receipt" % AUTHORITY_SCHEMA)
        return
    action = "testkit-backfill" if backfill else "framework-publish"
    if receipt.get("action") != action:
        problems.add("authority_action", "receipt action %r is not %s" % (receipt.get("action"), action))
    if receipt.get("decision") != "publish":
        problems.add("authority_not_publish", "decision %r does not grant publication" % receipt.get("decision"))
    if not isinstance(receipt.get("question"), str) or not receipt["question"].strip():
        problems.add("authority_question_missing", "the question asked must be retained")
    elif TESTKIT_SKIP in manifest and not re.search(
            r"(?:^|[.!?]\s+|[。！？]\s*)[ \t]*Test kit not published\.(?=\s|$)",
            receipt["question"], re.IGNORECASE | re.MULTILINE):
        problems.add("authority_testkit_skip", 'framework-only authority question must include the standalone sentence '
                     '"Test kit not published."')
    check_authority_response(receipt, path, problems)
    check_authority_scope(receipt, manifest, manifest_sha, problems, testkit, backfill=backfill)
    return receipt


def check_blocked_uat_details(entry, problems):
    """Cross-check optional row/count evidence without requiring it on older receipts."""
    blocked = entry.get("blocked_rows")
    counts = entry.get("counts")
    counts_valid = isinstance(counts, dict) and all(is_int(value) and value >= 0 for value in counts.values())
    if "counts" in entry:
        if not counts_valid:
            problems.add("uat_counts_invalid", "UAT counts must contain non-negative integer counts")
        else:
            if counts.get("fail", 0) != 0:
                problems.add("uat_failed_rows", "blocked UAT must not contain failed rows")
            if "blocked" in counts and valid_row_ids(blocked) and counts["blocked"] != len(blocked):
                problems.add("uat_blocked_count_mismatch", "UAT counts.blocked must equal len(blocked_rows)")
    if "rows" in entry:
        rows = entry["rows"]
        if not isinstance(rows, list) or not all(isinstance(row, dict) for row in rows):
            problems.add("uat_rows_invalid", "UAT rows must be a list of row objects")
            return
        if any(row.get("status") == "fail" for row in rows):
            problems.add("uat_failed_rows", "blocked UAT must not contain failed rows")
        if any(row.get("status") not in ("pass", "blocked") for row in rows):
            problems.add("uat_row_status_invalid", "blocked UAT row statuses must be exactly pass or blocked")
        actual = [row.get("id") for row in rows if row.get("status") == "blocked"]
        if not all(isinstance(row, str) for row in actual) or sorted(actual) != blocked:
            problems.add("uat_blocked_rows_mismatch", "blocked-status row ids must exactly match blocked_rows")
        if counts_valid:
            tally = {status: sum(row.get("status") == status for row in rows)
                     for status in ("pass", "blocked", "fail")}
            if any(counts.get(status, 0) != tally.get(status, 0) for status in set(counts) | set(tally)):
                problems.add("uat_counts_mismatch", "UAT counts must equal the tally of row statuses")


def check_gate_evidence(gates, manifest, path, problems, accepted_rows=None):
    """Require all base gates and either review; only explicitly accepted UAT may be blocked."""
    base = Path(path).resolve().parent
    seen = {}
    for entry in gates:
        name = entry.get("gate") if isinstance(entry, dict) else None
        if name not in REQUIRED_GATES + CROSS_FAMILY_GATES or name in seen:
            problems.add("uat_gate_invalid", "unknown or repeated gate %r" % name)
            continue
        seen[name] = entry
    if not any(name in seen for name in CROSS_FAMILY_GATES):
        problems.add("uat_gate_missing", "codex-review|opus-review")
    for name in REQUIRED_GATES + tuple(name for name in CROSS_FAMILY_GATES if name in seen):
        entry = seen.get(name)
        if entry is None:
            problems.add("uat_gate_missing", name)
            continue
        status = entry.get("status")
        blocked_uat = name == "uat" and status == "blocked"
        if status == "pass" or blocked_uat:
            if blocked_uat:
                rows = entry.get("blocked_rows")
                if not valid_row_ids(rows) or accepted_rows is None:
                    problems.add("uat_gate_not_passed", "gate uat is 'blocked' without explicit valid row acceptance")
                elif rows != accepted_rows:
                    problems.add("uat_acceptance_mismatch", "accepted blocked UAT rows must exactly match blocked_rows")
                check_blocked_uat_details(entry, problems)
            if entry.get("head") != manifest["source_head"]:
                problems.add("uat_stale", "gate %s ran on %r" % (name, entry.get("head")))
            check_retained_ref(entry.get("evidence"), base, problems, "gate %s evidence" % name)
        elif status == "not-configured" and name == "codacy" and entry.get("configured") is False:
            continue
        elif status == "quota-skipped" and name in QUOTA_SKIPPABLE and entry.get("provider_message"):
            check_retained_ref(entry.get("provider_evidence"), base, problems, "gate %s provider evidence" % name)
        else:
            problems.add("uat_gate_not_passed", "gate %s is %r" % (name, status))
    return seen


def check_independent_uat(seen, manifest, problems):
    uat = seen.get("uat")
    if uat is not None and uat.get("status") in ("pass", "blocked"):
        if uat.get("artifact_sha256") != manifest["sha256"]:
            problems.add("uat_stale", "UAT accepted %r, not the retained primary JAR" % uat.get("artifact_sha256"))
        if uat.get("independent") is not True or uat.get("saw_review_output") is not False:
            problems.add("uat_not_independent", "UAT must be independent and must not see review output")
        if uat.get("release_authorized") is not False:
            problems.add("release_authorized_not_false", "UAT verdicts keep release_authorized false")


def check_uat(manifest, manifest_sha, path, problems, accepted_rows=None):
    """Validate independent retained-byte UAT, including explicitly accepted blocked rows."""
    record, _ = load_json_record(path, problems, "UAT receipt")
    if record is None:
        return
    if record.get("schema") != GATES_SCHEMA or record.get("evidence_state") != "observed":
        problems.add("uat_schema", "expected an observed %s record" % GATES_SCHEMA)
        return
    if record.get("release_authorized") is not False:
        problems.add("release_authorized_not_false", "a gates record never grants release authority")
    if record.get("repo") != manifest["repo"] or record.get("source_head") != manifest["source_head"]:
        problems.add("uat_stale", "gates repo/source_head do not match the manifest")
    if record.get("candidate_sha256") != manifest["sha256"]:
        problems.add("uat_stale", "gates candidate_sha256 is not the retained primary JAR")
    if record.get("manifest_sha256") != manifest_sha:
        problems.add("uat_stale", "gates manifest_sha256 does not match this manifest's bytes")
    gates = record.get("gates")
    if not isinstance(gates, list) or not gates:
        problems.add("uat_gates_missing", "the gates record lists no gate")
        return
    seen = check_gate_evidence(gates, manifest, path, problems, accepted_rows)
    check_independent_uat(seen, manifest, problems)


# ------------------------------------------------------------------------ commands

def read_demo_jar(checkout, problems):
    """The demo has its own version, so its POM names the file that the build made."""
    try:
        version = child_text(parse_release_xml((checkout / DEMO_POM).read_bytes()), "version")
    except (OSError, element_tree.ParseError) as exc:
        problems.add("demo_pom", exc)
        return None
    return read_regular((checkout / DEMO_POM).parent / "target" / ("demo-module-%s.jar" % version), problems, DEMO_ROLE)


def read_build_payloads(checkout, pom, source_pom, version, problems, *, backfill):
    """Read only the named outputs of the same clean verification build."""
    group, artifact_id = RELEASE_PROJECTS[pom]
    names = payload_names(artifact_id, version, pom)
    project = (checkout / pom).parent
    contents, plugin = {}, {}
    roles = ("primary", "sources", "javadoc")
    if pom == FRAMEWORK_POM:
        roles += tuple(DIALOG_PACKS)
        check_extra_packs(project / "target", problems)
    for role in roles:
        data = read_regular(project / "target" / names[role], problems, role)
        if data is not None:
            contents[role] = data
    if pom == FRAMEWORK_POM:
        demo = read_demo_jar(checkout, problems)
        if demo is not None:
            contents[DEMO_ROLE] = demo
    if pom == TESTKIT_POM:
        try:
            use_source_pom = backfill and testkit_backfill_uses_source_pom(parse_release_xml(source_pom))
        except element_tree.ParseError as exc:
            problems.add("pom_unreadable", exc)
            return contents, plugin, names
        retained = source_pom if use_source_pom else read_regular(project / ".flattened-pom.xml", problems, "pom")
        if retained is not None:
            check_testkit_pom(source_pom, retained, problems, backfill=backfill)
            contents["pom"] = retained
    else:
        flattened = read_regular(project / ".flattened-pom.xml", problems, "pom")
        if flattened is not None:
            contents["pom"] = flattened
            derived = github_packages_pom(flattened, artifact_id)
            if derived is None:
                problems.add("github_packages_pom_mismatch", "the flattened POM must declare <artifactId>%s"
                             "</artifactId> exactly once" % artifact_id)
            else:
                contents[GITHUB_PACKAGES_ROLE] = derived
    if len(contents) == len(names):
        retained_group, retained_artifact, plugin = inspect_payloads(contents, version, pom, problems)
        if (retained_group, retained_artifact) != (group, artifact_id):
            problems.add("pom_coordinates", "the publication POM coordinates differ from the source project")
    return contents, plugin, names


def check_retain_destination(retain_dir, checkout, problems):
    retain = Path(os.path.abspath(retain_dir))
    if os.path.lexists(str(retain)):
        problems.add("retain_dir_exists", "prepare writes into a new directory only")
    elif not retain.parent.is_dir():
        problems.add("retain_parent_missing", "the parent of the retention directory must exist")
    else:
        real_parent = os.path.realpath(str(retain.parent))
        real_checkout = os.path.realpath(str(checkout))
        if os.path.commonpath([real_parent, real_checkout]) == real_checkout:
            problems.add("retain_dir_inside_checkout", "retained files must live outside the source checkout")
    return retain


def check_retain_mode(args, problems):
    if args.release_set and args.pom not in (None, FRAMEWORK_POM):
        problems.add("release_set", "a release set starts with the framework POM")
    if args.framework_only is not None and (args.pom not in (None, FRAMEWORK_POM)
                                            or not valid_skip_reason(args.framework_only)):
        problems.add("testkit_skip_invalid", "--framework-only requires a short reason (1-240 printable characters)")
    if args.backfill and (args.release_set or args.pom != TESTKIT_POM):
        problems.add("backfill_project", "backfill requires the test kit POM alone")


def check_retain_arguments(args, problems):
    if not HEX40.fullmatch(args.source_head or ""):
        problems.add("source_head_format", repr(args.source_head))
    check_release_version(args.version, problems)
    check_retain_mode(args, problems)
    if args.dry_run == bool(args.retain_dir):
        problems.add("retain_destination", "choose either --dry-run or --retain-dir")


def retain_identity(args, checkout, problems):
    head, version = args.source_head, args.version
    if git_text(checkout, "rev-parse", "HEAD") != head:
        problems.add("source_head_moved", "checkout HEAD is not %s" % head)
    tree = git_text(checkout, "rev-parse", "--verify", head + "^{tree}")
    repo = origin_repo(checkout)
    if repo is None:
        problems.add("source_repo_unresolved", "origin is not a GitHub repository URL")
    if args.backfill:
        check_tag({"version": version, "source_head": head}, "v" + version, checkout, problems)
    prior = prior_served_version(checkout, version, problems, backfill=args.backfill)
    return {"repo": repo, "source_head": head, "product_tree": tree, "version": version,
            "prior_served_version": prior, "schema_version": SCHEMA_VERSION}


def cmd_retain(args):
    problems = Problems()
    check_retain_arguments(args, problems)
    if problems:
        problems.emit()
        return 1
    checkout = Path(args.source_checkout).resolve()
    identity = retain_identity(args, checkout, problems)
    retain = check_retain_destination(args.retain_dir, checkout, problems) if not args.dry_run else None
    projects = RELEASE_PROJECTS if args.release_set and args.framework_only is None else (args.pom or FRAMEWORK_POM,)
    candidate = build_payloads(checkout, projects, args.source_head, args.version, problems, backfill=args.backfill)
    if problems:
        problems.emit()
        return 1
    if args.dry_run:
        for _, _, _, names in candidate:
            for role, name in sorted(names.items(), key=lambda item: item[1]):
                print("%s\t%s" % (role, name))
        return 0
    # Check all builds before creating the destination; a missing default kit leaves no retained candidate.
    os.mkdir(str(retain), 0o755)
    paths = [retain_project(retain, identity, project, args.framework_only) for project in candidate]
    if not check_written_manifests(paths, retain):
        return 1
    # The framework manifest is the default release-set entry point.
    print(str(paths[0]))
    return 0


def build_payloads(checkout, projects, head, version, problems, *, backfill):
    candidate = []
    for pom in projects:
        source = checked_project_pom(checkout, head, pom, version, problems)
        if source is None:
            continue
        contents, plugin, names = read_build_payloads(checkout, pom, source, version, problems, backfill=backfill)
        candidate.append((pom, contents, plugin, names))
    return candidate


def retain_project(retain, identity, project, skip_reason):
    pom, contents, plugin, names = project
    group, artifact_id = RELEASE_PROJECTS[pom]
    artifacts = [{"bytes": len(contents[role]), "filename": name, "role": role,
                  "sha256": sha256_bytes(contents[role])} for role, name in names.items()]
    artifacts.sort(key=lambda item: item["filename"])
    primary = contents["primary"]
    manifest = dict(identity, group_id=group, artifact_id=artifact_id, filename=names["primary"],
                    bytes=len(primary), sha256=sha256_bytes(primary), identify_string=plugin.get("identify-string"),
                    plugin_api_version=plugin.get("api-version"), artifacts=artifacts)
    version = identity["version"]
    if skip_reason is not None:
        manifest[TESTKIT_SKIP] = testkit_skip(version, skip_reason)
    for role, name in names.items():
        write_once(retain / name, contents[role])
    path = retain / manifest_name(artifact_id, version)
    write_once(path, canonical_manifest_bytes(manifest))
    return path


def check_written_manifests(paths, retain):
    problems = Problems()
    for path in paths:
        written, _ = load_manifest(path, problems)
        if written is not None:
            check_retained(written, retain, problems)
    problems.emit()
    return not problems


def write_once(path, data):
    """Create a file that did not exist, flush it to disk and make it read-only."""
    fd = os.open(str(path), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o644)
    try:
        view = memoryview(data)
        while view:
            written = os.write(fd, view)
            view = view[written:]
        os.fsync(fd)
    finally:
        os.close(fd)
    os.chmod(str(path), 0o444)


def prior_served_version(checkout, version, problems, *, backfill=False):
    """The highest formal version tag below the release version is the served version."""
    listing = git_text(checkout, "tag", "--list", "v*")
    target = version_tuple(version)
    candidates = []
    for tag in (listing or "").splitlines():
        parsed = version_tuple(tag.strip()[1:])
        if parsed is None:
            continue
        if parsed == target and not backfill:
            problems.add("version_collision", "tag %s already exists" % tag.strip())
        elif parsed < target:
            candidates.append(parsed)
    if not candidates:
        problems.add("prior_served_version_unresolved", "no formal version tag below %s" % version)
        return None
    return "%d.%d.%d" % max(candidates)


def manifest_set(args, problems):
    """Load one manifest, or the required pair using the framework manifest as its entry point."""
    release_set = getattr(args, "release_set", False)
    pom = getattr(args, "pom", None)
    if release_set and pom not in (None, FRAMEWORK_POM):
        problems.add("release_set", "a release set starts with the framework POM")
        return []
    path = Path(os.path.abspath(args.manifest))
    manifest, raw = load_manifest(path, problems, FRAMEWORK_POM if release_set else pom)
    if manifest is None:
        return []
    result = [(path, manifest, sha256_bytes(raw))]
    if release_set and not problems:
        kit_path = path.with_name(manifest_name(RELEASE_PROJECTS[TESTKIT_POM][1], manifest["version"]))
        if TESTKIT_SKIP in manifest:
            if os.path.lexists(kit_path):
                problems.add("testkit_skip_conflict", "a framework-only release cannot carry a test kit manifest")
            return result
        kit, kit_raw = load_manifest(kit_path, problems, TESTKIT_POM)
        if kit is not None:
            for key in ("version", "repo", "source_head", "product_tree", "prior_served_version"):
                if manifest[key] != kit[key]:
                    problems.add("release_set_mismatch", "framework and test kit differ in %s" % key)
            result.append((kit_path, kit, sha256_bytes(kit_raw)))
    return result


def validated(args, problems):
    manifests = manifest_set(args, problems)
    if problems or not manifests:
        return []
    checkout = getattr(args, "source_checkout", None)
    expected_head = getattr(args, "expected_source_head", None)
    tag = getattr(args, "tag", None)
    for path, manifest, _ in manifests:
        contents = check_retained(manifest, path.parent, problems)
        if checkout:
            check_source(manifest, Path(checkout), problems, contents,
                         backfill=getattr(args, "testkit_backfill", False))
        if expected_head is not None and expected_head != manifest["source_head"]:
            problems.add("source_head_mismatch", "the run is at %r, the accepted source is %s" % (
                expected_head, manifest["source_head"]))
        if tag is not None:
            check_tag(manifest, tag, checkout, problems)
    check_publication_receipts(args, manifests, problems)
    return manifests


def check_publication_receipts(args, manifests, problems):
    _, manifest, manifest_sha = manifests[0]
    authority = getattr(args, "authority_receipt", None)
    uat = getattr(args, "uat_receipt", None)
    if getattr(args, "testkit_backfill", False):
        if not authority or uat or manifest_project(manifest) != TESTKIT_POM or not args.tag:
            problems.add("receipt_missing", "backfill needs the tagged test kit manifest and its Central-only authority receipt")
        else:
            check_authority(manifest, manifest_sha, authority, problems, backfill=True)
    elif authority or uat:
        if not (authority and uat) or manifest_project(manifest) != FRAMEWORK_POM:
            problems.add("receipt_missing", "publication needs the framework manifest and both authority and UAT receipts")
        elif not getattr(args, "release_set", False):
            problems.add("release_set_required", "use --release-set to validate publication receipts")
        else:
            companion = manifests[1][1:] if len(manifests) == 2 else None
            receipt = check_authority(manifest, manifest_sha, authority, problems, companion)
            scope = receipt.get("scope") if receipt else None
            accepted_rows = scope.get("accepted_blocked_uat_rows") if isinstance(scope, dict) else None
            check_uat(manifest, manifest_sha, uat, problems, accepted_rows)


def validate_primary_jar(args):
    """Content-only check for local builds, including SNAPSHOTs; never a publication receipt."""
    problems = Problems()
    if not args.version:
        problems.add("version_required", "--primary-jar requires the expected --version")
    if any((args.source_checkout, args.authority_receipt, args.uat_receipt, args.expected_source_head,
            args.tag, args.shell, args.pom, args.release_set, args.testkit_backfill)):
        problems.add("content_only", "--primary-jar cannot validate source, authority or UAT receipts, tags or shell handoffs")
    data = read_regular(Path(args.primary_jar), problems, "primary JAR")
    if data is not None:
        inspect_primary(data, args.version, problems)
    if problems or data is None:
        problems.emit()
        return 1
    print(json.dumps({"status": "ok", "scope": "primary-jar-content-only", "version": args.version,
                      "bytes": len(data), "sha256": sha256_bytes(data), "release_authorized": False}, sort_keys=True))
    return 0


def cmd_validate(args):
    if args.primary_jar:
        return validate_primary_jar(args)
    problems = Problems()
    if args.version:
        problems.add("manifest_version", "manifest validation takes its version only from the manifest")
    manifests = validated(args, problems)
    if problems or not manifests:
        problems.emit()
        return 1
    _, manifest, manifest_sha = manifests[0]
    if args.shell:
        fields = (("REPO", manifest["repo"]), ("VERSION", manifest["version"]), ("TAG", "v" + manifest["version"]),
                  ("SOURCE_HEAD", manifest["source_head"]), ("PRODUCT_TREE", manifest["product_tree"]),
                  ("MANIFEST_SHA256", manifest_sha), ("PRIMARY_FILENAME", manifest["filename"]),
                  ("PRIMARY_BYTES", str(manifest["bytes"])), ("PRIMARY_SHA256", manifest["sha256"]))
        for key, value in fields:
            print("%s=%s" % (key, value))
    else:
        print(json.dumps({"status": "ok", "version": manifest["version"], "source_head": manifest["source_head"],
                          "manifest_sha256": manifest_sha, "primary_sha256": manifest["sha256"]}, sort_keys=True))
    return 0


def cmd_stage(args):
    problems = Problems()
    manifests = validated(args, problems)
    if problems or not manifests:
        problems.emit()
        return 1
    paths = []
    for path, manifest, _ in manifests:
        paths.extend(str(path.parent / a["filename"]) for a in manifest["artifacts"])
        paths.append(str(path))
    if any("\n" in p or "\r" in p for p in paths):
        sys.stderr.write("refused: path_format: a retained path contains a line break\n")
        return 1
    for path in paths:
        print(path)
    return 0


def compare_remote_payloads(remote, expected, problems):
    present, mismatched, unexpected = [], [], []
    for entry in sorted(os.listdir(str(remote))):
        path = remote / entry
        if entry not in expected:
            unexpected.append(entry)
            problems.add("unexpected_asset", "%s is not part of the accepted candidate" % entry)
            continue
        data = read_regular(path, problems, entry)
        if data is None:
            mismatched.append(entry)
            continue
        present.append(entry)
        if sha256_bytes(data) != expected[entry]:
            mismatched.append(entry)
            problems.add("asset_mismatch", "%s on the release differs from the accepted bytes" % entry)
    return present, mismatched, unexpected


def compare_release_view(release_json, manifest, remote, present, mismatched, unexpected, problems):
    draft = None
    if release_json:
        release, _ = load_json_record(release_json, problems, "release view")
        if release is not None:
            draft = release.get("isDraft")
            if release.get("tagName") != "v" + manifest["version"]:
                problems.add("release_tag", "release tag %r is not v%s" % (release.get("tagName"), manifest["version"]))
            if release.get("targetCommitish") != manifest["source_head"]:
                problems.add("release_target", "the release targets %r, the accepted source is %s" % (
                    release.get("targetCommitish"), manifest["source_head"]))
            if not isinstance(draft, bool):
                problems.add("release_draft_unknown", "isDraft must be a boolean")
            listed = release.get("assets")
            if not isinstance(listed, list):
                problems.add("release_assets_unknown", "the release view lists no assets array")
                listed = []
            for item in listed:
                name = item.get("name") if isinstance(item, dict) else None
                if name not in present and name not in mismatched and name not in unexpected:
                    problems.add("asset_not_read_back", "%r is listed on the release but was not downloaded" % name)
                elif name in present and item.get("size") != (remote / name).stat().st_size:
                    problems.add("asset_mismatch", "%s: listed size differs from the downloaded bytes" % name)
            names = set(item.get("name") for item in listed if isinstance(item, dict))
            for name in present:
                if name not in names:
                    problems.add("asset_not_listed", "%s was downloaded but is not listed on the release" % name)
    return draft


def cmd_compare(args):
    """Compare a release's downloaded assets with the accepted manifest, byte for byte."""
    problems = Problems()
    manifests = manifest_set(args, problems)
    if problems or not manifests:
        problems.emit()
        return 1
    expected = {}
    for path, manifest, digest in manifests:
        expected.update((a["filename"], a["sha256"]) for a in manifest["artifacts"])
        expected[path.name] = digest
    _, manifest, _ = manifests[0]
    remote = Path(args.remote_dir)
    present, mismatched, unexpected = compare_remote_payloads(remote, expected, problems)
    draft = compare_release_view(args.release_json, manifest, remote, present, mismatched, unexpected, problems)
    missing = sorted(set(expected) - set(present) - set(mismatched))
    if problems:
        status = "mismatch"
    elif not missing:
        status = "identical"
    elif not present:
        status = "absent"
    else:
        status = "partial"
    problems.emit()
    if args.shell:
        print("STATUS=%s" % status)
        print("DRAFT=%s" % ("true" if draft else "false"))
        for name in missing:
            print("MISSING=%s" % name)
    else:
        print(json.dumps({"status": status, "missing": missing, "mismatched": sorted(mismatched),
                          "unexpected": unexpected, "draft": draft}, sort_keys=True))
    return {"identical": 0, "mismatch": 1}.get(status, 3)


# ------------------------------------------------------------ framework publication
#
# publish-packages.yml publishes the retained, accepted files of a published release; it never builds. The
# commands below check those files again in the credentialed job, observe the target repositories before and
# after a write, and prepare the Central handoff: a private list of the exact files and a release-only Maven
# core extension (.github/scripts/maven) that assigns them to the project Maven reads, so the existing
# central-publishing-maven-plugin publishes those bytes and nothing a build would produce. Maven reads the
# project model with a publisher declaration (the framework source POM or a minimal test kit model) so
# the plugin cleans its scratch directories. The registrar binds the retained POM as the project file,
# which is the POM the plugin stages and uploads.

REGISTRAR_DIR = Path(os.path.abspath(__file__)).parent / "maven"
REGISTRAR_SOURCE = "RetainedArtifactsParticipant.java"
REGISTRAR_DESCRIPTOR = "components.xml"
REGISTRAR_CLASS = "com/ultikits/release/RetainedArtifactsParticipant.class"
REGISTRAR_IMPLEMENTATION = "com.ultikits.release.RetainedArtifactsParticipant"
REGISTRAR_FORMAT = "ultitools-retained-artifacts/2"
PROJECT_MODEL_DIR = "project-model"
REGISTRAR_FIELDS = ("role", "type", "classifier", "file", "bytes", "sha256")
# (entry role, Maven type, classifier, manifest role of the payload, file-name suffix)
REGISTRAR_LAYOUT = (
    ("pom", "pom", "", "pom", ""),
    ("primary", "jar", "", "primary", ""),
    ("sources", "jar", "sources", "sources", ""),
    ("javadoc", "jar", "javadoc", "javadoc", ""),
    ("pom-signature", "pom.asc", "", "pom", ".asc"),
    ("primary-signature", "jar.asc", "", "primary", ".asc"),
    ("sources-signature", "jar.asc", "sources", "sources", ".asc"),
    ("javadoc-signature", "jar.asc", "javadoc", "javadoc", ".asc"),
)
ARMOR_HEADER = b"-----BEGIN PGP SIGNATURE-----"
REPOSITORY_LIMIT = 512 << 20
SIGNATURE_FAILURES = ("BADSIG", "ERRSIG", "EXPSIG", "EXPKEYSIG", "REVKEYSIG", "NO_PUBKEY")


def cmd_repository_state(args):
    """Classify the primary JAR and POM at their coordinate in a Maven repository against the manifest."""
    problems = Problems()
    manifest, _ = load_manifest(args.manifest, problems, args.pom)
    if manifest is None:
        problems.emit()
        return 1
    artifact_id = args.artifact_id or manifest["artifact_id"]
    if args.github_packages:
        if args.artifact_id or manifest_project(manifest) != FRAMEWORK_POM:
            problems.add("github_packages_project", "GitHub Packages accepts only the framework project")
        artifact_id = manifest["artifact_id"].lower()
    if artifact_id not in (manifest["artifact_id"], manifest["artifact_id"].lower()):
        problems.add("artifact_id", "%r is neither the manifest artifactId nor its lower-case form" % artifact_id)
    base = args.base_url.rstrip("/")
    if not base.startswith("https://"):
        problems.add("base_url", "the repository URL must be https")
    authorization = None
    if args.token_env:
        token = os.environ.get(args.token_env, "")
        if not token:
            problems.add("token_missing", "the environment variable %s is empty" % args.token_env)
        authorization = "Bearer " + token
    if problems:
        problems.emit()
        return 1
    expected = dict((a["role"], a["sha256"]) for a in manifest["artifacts"])
    version = manifest["version"]
    coordinate = "%s:%s:%s" % (manifest["group_id"], artifact_id, version)
    # The lower-case GitHub Packages coordinate serves the POM that names it; Central serves the flattened POM.
    pom_role = {manifest["artifact_id"]: "pom"}.get(artifact_id, GITHUB_PACKAGES_ROLE)
    observed = {}
    try:
        for role, extension in (("primary", ".jar"), (pom_role, ".pom")):
            url = "%s/%s/%s/%s/%s-%s%s" % (base, manifest["group_id"].replace(".", "/"), artifact_id, version,
                                           artifact_id, version, extension)
            status, body = https_get(url, REPOSITORY_LIMIT, urllib.parse.urlsplit(base).hostname,
                                     accept="*/*", authorization=authorization)
            if status == 404:
                observed[role] = "absent"
            elif status == 200:
                observed[role] = "identical" if sha256_bytes(body) == expected[role] else "different"
            else:
                raise FetchError("the %s request answered HTTP %d" % (role, status))
    except FetchError as exc:
        sys.stderr.write("error: repository_unreadable: %s (never read as absent)\n" % exc)
        return 4
    states = set(observed.values())
    if "different" in states:
        problems.add("remote_mismatch", "%s holds bytes that differ from the accepted files; a published coordinate"
                     " is never replaced" % coordinate)
    elif len(states) > 1:
        if args.allow_replica_lag:
            # The Portal has already confirmed this coordinate. Verify every visible byte,
            # but do not mistake its still-missing counterpart for an incomplete publication.
            print("STATE=partial")
            return 0
        problems.add("remote_partial", "%s holds only part of the coordinate (%s)" % (
            coordinate, ", ".join("%s %s" % item for item in sorted(observed.items()))))
    if problems:
        problems.emit()
        return 1
    print("STATE=%s" % states.pop())
    return 0


def central_backfill_probe(pom, version, suffix):
    group, artifact = RELEASE_PROJECTS[pom]
    host = "repo1.maven.org"
    url = "https://%s/maven2/%s/%s/%s/%s-%s.%s" % (host, group.replace(".", "/"), artifact, version,
                                                  artifact, version, suffix)
    status, _ = https_get(url, 0, host, accept="*/*", method="HEAD")
    if status not in (200, 404):
        raise FetchError("HTTP %d checking %s:%s:%s (%s)" % (status, group, artifact, version, suffix))
    return status == 200


def cmd_backfill_state(args):
    problems = Problems()
    version = args.version
    if check_release_version(version, problems) is not None:
        try:
            if not all(central_backfill_probe(FRAMEWORK_POM, version, suffix) for suffix in ("pom", "jar")):
                problems.add("framework_not_published", "UltiTools-API:%s is not served on Maven Central" % version)
            elif any(central_backfill_probe(TESTKIT_POM, version, suffix) for suffix in ("pom", "jar")):
                problems.add("testkit_already_published", "ultitools-testkit:%s already exists on Maven Central" % version)
        except FetchError as exc:
            problems.add("repository_unreadable", exc)
    if problems:
        problems.emit()
        return 1
    return 0


def check_publication_paths(inputs, work, scratch, checkout, problems):
    """Retained inputs, helper output and publisher scratch must be disjoint, link-free and new where written."""
    named = [("inputs", inputs), ("work", work), ("scratch", scratch)]
    if checkout:
        named.append(("source checkout", checkout))
    resolved = []
    for name, path in named:
        absolute = os.path.abspath(str(path))
        if os.path.realpath(absolute) != absolute:
            problems.add("path_link", "the %s path resolves through a symbolic link" % name)
        resolved.append((name, absolute.rstrip(os.sep) or os.sep))
    for index, (first, a) in enumerate(resolved):
        for second, b in resolved[index + 1:]:
            if a == b or a.startswith(b + os.sep) or b.startswith(a + os.sep):
                problems.add("path_overlap", "the %s and %s paths overlap; they must stay disjoint" % (first, second))
    for name, path in (("work", work), ("scratch", scratch)):
        if os.path.lexists(str(path)):
            problems.add("%s_dir_exists" % name, "the %s directory must not exist yet" % name)
        elif not os.path.isdir(os.path.dirname(os.path.abspath(str(path)))):
            problems.add("%s_parent_missing" % name, "the parent of the %s directory must exist" % name)
    for name, path in (("inputs", inputs), ("work", work)):
        folder = Path(os.path.abspath(str(path)))
        if any(os.path.lexists(str(directory / ".mvn")) for directory in [folder] + list(folder.parents)):
            problems.add("maven_config_dir", "a .mvn directory at or above the %s would configure Maven" % name)


def check_inputs_listing(manifest, folder, problems):
    expected = set(a["filename"] for a in manifest["artifacts"])
    expected |= set(a["filename"] + ".asc" for a in manifest["artifacts"] if a["role"] in CENTRAL_ROLES)
    expected.add(manifest_name(manifest["artifact_id"], manifest["version"]))
    try:
        actual = set(os.listdir(str(folder)))
    except OSError:
        problems.add("inputs_unreadable", "the inputs directory cannot be listed")
        return
    if actual != expected:
        problems.add("inputs_listing", "the inputs directory must hold exactly the manifest, the retained "
                     "files and the signatures of the four Central files (unexpected: %s; missing: %s)" % (
                         ", ".join(sorted(actual - expected)) or "none", ", ".join(sorted(expected - actual)) or "none"))


def verify_signatures(manifest, folder, gpg, problems):
    """Verify each detached signature with gpg; return the one signing key fingerprint, or None."""
    fingerprints = set()
    for artifact in [a for a in manifest["artifacts"] if a["role"] in CENTRAL_ROLES]:
        name = artifact["filename"]
        signature = read_regular(Path(folder) / (name + ".asc"), problems, name + ".asc")
        if signature is None:
            continue
        if not signature.startswith(ARMOR_HEADER):
            problems.add("signature_format", "%s.asc is not an ASCII-armoured detached signature" % name)
            continue
        try:
            proc = subprocess.run([gpg, "--batch", "--no-tty", "--status-fd", "1", "--verify",
                                   str(Path(folder) / (name + ".asc")), str(Path(folder) / name)],
                                  stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        except OSError:
            problems.add("gpg_unavailable", "gpg cannot be run")
            return None
        status = [line.split() for line in proc.stdout.decode("utf-8", "replace").splitlines()
                  if line.startswith("[GNUPG:] ")]
        words = [fields[1] for fields in status if len(fields) > 1]
        valid = [fields for fields in status if len(fields) > 2 and fields[1] == "VALIDSIG"]
        if proc.returncode != 0 or "GOODSIG" not in words or any(w in SIGNATURE_FAILURES for w in words) \
                or len(valid) != 1:
            problems.add("signature_invalid", "%s.asc does not verify as one good signature over %s" % (name, name))
            continue
        fingerprints.add(valid[0][-1].upper())
    if len(fingerprints) > 1:
        problems.add("signature_signer", "the detached signatures were made by different keys")
        return None
    return fingerprints.pop() if fingerprints else None


def registrar_entries(manifest, folder):
    """The eight registrar entries in order: (role, type, classifier, absolute path)."""
    names = payload_names(manifest["artifact_id"], manifest["version"], manifest_project(manifest))
    return [(role, kind, classifier, os.path.join(os.path.abspath(str(folder)), names[payload] + suffix))
            for role, kind, classifier, payload, suffix in REGISTRAR_LAYOUT]


def check_descriptor(data, problems):
    try:
        root = parse_release_xml(data)
    except element_tree.ParseError:
        problems.add("registrar_descriptor", "components.xml does not parse")
        return
    components = root.findall("components/component")
    if b"<!DOCTYPE" in data or len(components) != 1 \
            or components[0].findtext("role") != "org.apache.maven.AbstractMavenLifecycleParticipant" \
            or components[0].findtext("role-hint") != "retained-artifacts" \
            or components[0].findtext("implementation") != REGISTRAR_IMPLEMENTATION:
        problems.add("registrar_descriptor", "components.xml must declare exactly the retained-artifacts participant")


def build_registrar_jar(work, lib, problems):
    """Compile only the registrar source against the active Maven distribution and package the helper JAR."""
    source = REGISTRAR_DIR / REGISTRAR_SOURCE
    descriptor = read_regular(REGISTRAR_DIR / REGISTRAR_DESCRIPTOR, problems, "registrar descriptor")
    if read_regular(source, problems, "registrar source") is None or descriptor is None:
        return None
    check_descriptor(descriptor, problems)
    java_home = os.environ.get("JAVA_HOME")
    javac = os.path.join(java_home, "bin", "javac") if java_home else None
    if not javac or not os.path.isfile(javac):
        javac = shutil.which("javac")
    if not javac:
        problems.add("javac_missing", "the installed JDK's javac is required to compile the registrar")
    if problems:
        return None
    classes = Path(work) / "classes"
    os.mkdir(str(classes), 0o700)
    proc = subprocess.run([javac, "--release", "8", "-proc:none", "-implicit:none", "-encoding", "UTF-8", "-nowarn",
                           "-Xlint:-options", "-cp", os.path.join(str(lib), "*"), "-d", str(classes), str(source)],
                          stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if proc.returncode != 0:
        problems.add("registrar_compile", proc.stdout.decode("utf-8", "replace").strip()[-2000:])
        return None
    compiled = sorted(str(p.relative_to(classes)).replace(os.sep, "/") for p in classes.rglob("*") if p.is_file())
    if compiled != [REGISTRAR_CLASS]:
        problems.add("registrar_compile", "expected exactly %s, got %s" % (REGISTRAR_CLASS, compiled))
        return None
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, data in (("META-INF/plexus/components.xml", descriptor),
                           (REGISTRAR_CLASS, (classes / REGISTRAR_CLASS).read_bytes())):
            archive.writestr(zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0)), data)
    jar = Path(work) / "retained-artifacts-helper.jar"
    write_private(jar, buffer.getvalue())
    return jar


def write_private(path, data):
    fd = os.open(str(path), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        view = memoryview(data)
        while view:
            view = view[os.write(fd, view):]
        os.fsync(fd)
    finally:
        os.close(fd)


def registrar_lines(manifest, entries, project_pom, model, problems):
    """The private registrar list: identity, the project-model POM Maven reads and the eight uploaded files."""
    lines = ["# Written by release_artifacts.py central-inputs for RetainedArtifactsParticipant; private, never uploaded.",
             "format=" + REGISTRAR_FORMAT, "group_id=" + manifest["group_id"], "artifact_id=" + manifest["artifact_id"],
             "version=" + manifest["version"], "packaging=jar", "count=%d" % len(entries),
             "project_pom.file=%s" % project_pom, "project_pom.bytes=%d" % len(model),
             "project_pom.sha256=" + sha256_bytes(model)]
    for index, (role, kind, classifier, path) in enumerate(entries, 1):
        data = read_regular(path, problems, os.path.basename(path))
        if data is None:
            break
        values = (role, kind, classifier, path, str(len(data)), sha256_bytes(data))
        lines += ["artifact.%d.%s=%s" % (index, field, value) for field, value in zip(REGISTRAR_FIELDS, values)]
    return lines


def check_central_maven(lib, problems):
    """The pinned publisher uses the legacy installer layout provided by Maven 3.8/3.9 only."""
    cores = sorted(lib.glob("maven-core*.jar")) if lib is not None and lib.is_dir() else []
    if not cores:
        problems.add("maven_home", "--maven-home must name the active Maven distribution (lib/maven-core*.jar)")
        return
    reason = ("central-publishing-maven-plugin 0.9.0 requires Maven 3.8/3.9 to keep resolver bookkeeping "
              "out of staging; Maven 3.10 adds _remote.repositories and maven-metadata-local.xml")
    try:
        if len(cores) != 1:
            raise ValueError("ambiguous maven-core jars")
        with zipfile.ZipFile(str(cores[0])) as jar:
            raw = jar.read("META-INF/maven/org.apache.maven/maven-core/pom.properties").decode("ascii")
        versions = re.findall(r"^version\s*=\s*(\S+)\s*$", raw, re.MULTILINE)
        if len(versions) != 1 or not re.fullmatch(r"3\.[89]\.\d+", versions[0]):
            raise ValueError("unsupported or missing version: %s" % versions)
    except (OSError, ValueError, KeyError, zipfile.BadZipFile) as exc:
        problems.add("maven_version", "%s; cannot accept maven-core version: %s" % (reason, exc))


def publication_project_model(checkout, manifest, problems):
    """Keep the framework model unchanged; give the test kit an isolated publisher-only model."""
    framework = checked_source_pom(checkout, manifest["source_head"], problems)
    if framework is None or manifest_project(manifest) == FRAMEWORK_POM:
        return framework
    try:
        root = parse_release_xml(framework)
    except element_tree.ParseError as exc:
        problems.add("pom_unreadable", exc)
        return None
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    plugin_path = "m:build/m:plugins/m:plugin"
    plugins = root.findall(plugin_path, ns)
    for profile in root.findall("m:profiles/m:profile", ns):
        if profile.findtext("m:id", namespaces=ns) == PUBLICATION_BUILD_PROFILE:
            plugins.extend(profile.findall(plugin_path, ns))
    versions = [entry.findtext("m:version", namespaces=ns) for entry in plugins
                if (entry.findtext("m:groupId", namespaces=ns), entry.findtext("m:artifactId", namespaces=ns))
                == PUBLICATION_BUILD_PLUGIN]
    if len(versions) != 1 or not versions[0] or version_tuple(versions[0]) is None:
        problems.add("publisher_not_declared", "the framework POM must name one pinned Central publisher")
        return None
    # This model is private and never uploaded. The registrar binds the unmodified retained kit POM instead.
    model = element_tree.Element("project", xmlns=ns["m"])
    for key, value in (("modelVersion", "4.0.0"), ("groupId", manifest["group_id"]),
                       ("artifactId", manifest["artifact_id"]), ("version", manifest["version"])):
        element_tree.SubElement(model, key).text = value
    publisher = element_tree.SubElement(element_tree.SubElement(element_tree.SubElement(model, "build"),
                                                               "plugins"), "plugin")
    for key, value in zip(("groupId", "artifactId", "version"), PUBLICATION_BUILD_PLUGIN + (versions[0],)):
        element_tree.SubElement(publisher, key).text = value
    return element_tree.tostring(model, encoding="UTF-8", xml_declaration=True)


def cmd_central_inputs(args):
    """Validate the downloaded retained files and signatures, then write the registrar list and helper JAR."""
    problems = Problems()
    manifests = validated(args, problems)
    if not manifests or problems:
        problems.emit()
        return 1
    path, manifest, _ = manifests[0]
    folder = path.parent
    work, scratch = Path(os.path.abspath(args.work_dir)), Path(os.path.abspath(args.scratch_dir))
    check_inputs_listing(manifest, folder, problems)
    check_publication_paths(folder, work, scratch, args.source_checkout, problems)
    lib = Path(args.maven_home) / "lib" if args.maven_home else None
    check_central_maven(lib, problems)
    fingerprint = verify_signatures(manifest, folder, args.gpg, problems)
    entries = registrar_entries(manifest, folder)
    project_pom = work / PROJECT_MODEL_DIR / "pom.xml"
    for _, _, _, path in entries + [("", "", "", str(project_pom)), ("", "", "", str(scratch))]:
        if any(ord(c) < 0x21 or ord(c) > 0x7e for c in path) or "\\" in path:
            problems.add("path_format", "paths handed to Maven must be printable ASCII without spaces or backslashes")
            break
    if problems or fingerprint is None:
        if not problems:
            problems.add("signature_invalid", "no detached signature verified")
        problems.emit()
        return 1
    model = publication_project_model(Path(args.source_checkout), manifest, problems)
    lines = registrar_lines(manifest, entries, project_pom, model or b"", problems)
    if problems:
        problems.emit()
        return 1
    os.mkdir(str(work), 0o700)
    os.mkdir(str(project_pom.parent), 0o700)
    os.mkdir(str(scratch), 0o700)
    write_private(project_pom, model)
    properties = work / "registrar.properties"
    write_private(properties, ("\n".join(lines) + "\n").encode("ascii"))
    jar = build_registrar_jar(work, lib, problems)
    if jar is None:
        problems.emit()
        return 1
    # RETAINED_POM is read by no workflow step; it is the test suites' handle on the retained publication POM.
    fields = (("RETAINED_POM", entries[0][3]), ("PROJECT_POM", str(project_pom)),
              ("PROPERTIES", str(properties)), ("HELPER_JAR", str(jar)),
              ("HELPER_JAR_SHA256", sha256_bytes(jar.read_bytes())), ("STAGING_DIR", str(scratch / "staging")),
              ("DEFERRED_DIR", str(scratch / "deferred")), ("OUTPUT_DIR", str(scratch / "output")),
              ("SIGNER_FINGERPRINT", fingerprint), ("VERSION", manifest["version"]))
    if args.shell:
        emit_kv(fields)
    else:
        print(json.dumps(dict(fields), sort_keys=True))
    return 0


def cmd_central_recheck(args):
    """After publication: every listed file is unchanged and every signature still verifies."""
    problems = Problems()
    manifests = validated(args, problems)
    if not manifests or problems:
        problems.emit()
        return 1
    path, manifest, _ = manifests[0]
    folder = path.parent
    raw = read_regular(args.properties, problems, "registrar list")
    listed = {}
    for line in (raw or b"").decode("ascii", "replace").splitlines():
        if line and not line.startswith("#"):
            key, _, value = line.partition("=")
            listed[key] = value
    entries = registrar_entries(manifest, folder)
    accepted = dict((a["role"], a["sha256"]) for a in manifest["artifacts"])
    for index, (role, kind, classifier, path) in enumerate(entries, 1):
        prefix = "artifact.%d." % index
        if (listed.get(prefix + "role"), listed.get(prefix + "type"), listed.get(prefix + "classifier"),
                listed.get(prefix + "file")) != (role, kind, classifier, path):
            problems.add("registrar_list", "entry %d does not name %s" % (index, os.path.basename(path)))
            continue
        data = read_regular(path, problems, os.path.basename(path))
        if data is None:
            continue
        if str(len(data)) != listed.get(prefix + "bytes"):
            problems.add("bytes_mismatch", "%s changed size after it was listed" % os.path.basename(path))
        if sha256_bytes(data) != listed.get(prefix + "sha256"):
            problems.add("sha256_mismatch", "%s changed after it was listed" % os.path.basename(path))
        payload = REGISTRAR_LAYOUT[index - 1]
        if not payload[4] and listed.get(prefix + "sha256") != accepted.get(payload[3]):
            problems.add("sha256_mismatch", "the listed %s digest is not the accepted one" % role)
    verify_signatures(manifest, folder, args.gpg, problems)
    if problems:
        problems.emit()
        return 1
    print("RECHECK=ok")
    return 0


# ------------------------------------------------------------- shared publication transport

class FetchError(Exception):
    """A transport, authentication or server failure: an error, never evidence that something is absent."""


def check_https_host(url, expected_host):
    """Only fetch HTTPS URLs at the host chosen by the caller, never local-file schemes."""
    try:
        parsed = urllib.parse.urlsplit(url)
        valid = (parsed.scheme == "https" and parsed.hostname == expected_host and bool(expected_host)
                 and parsed.username is None and parsed.password is None and parsed.port in (None, 443))
    except ValueError:
        valid = False
    if not valid:
        raise FetchError("refusing a URL outside the expected HTTPS host")


def https_get(url, limit, expected_host, accept="application/json", authorization=None, *, method="GET"):
    """GET over https; return (status, body). 4xx statuses are returned; transport errors raise FetchError.

    An authorization value is sent as an unredirected header: urllib does not copy it to a redirect target, so
    a token for one host is never handed to the storage host a repository redirects a download to.
    """
    check_https_host(url, expected_host)
    request = urllib.request.Request(url, headers={"User-Agent": "ultitools-module-release", "Accept": accept}, method=method)
    if authorization:
        request.add_unredirected_header("Authorization", authorization)
    try:
        # HTTPS scheme and caller-selected host are checked above; no local-file URL can reach this call.
        with urllib.request.urlopen(request, timeout=60) as response:  # nosemgrep
            final = response.geturl() if hasattr(response, "geturl") else url
            if not str(final).startswith("https://"):
                raise FetchError("redirected away from https")
            body = response.read(limit + 1) if method == "GET" else b""
            status = getattr(response, "status", None) or response.getcode()
    except urllib.error.HTTPError as exc:
        try:
            body = exc.read(limit + 1) if method == "GET" else b""
        except Exception:  # noqa: BLE001 - the status is what matters for an HTTP error
            body = b""
        status = exc.code
    except (urllib.error.URLError, OSError, ValueError) as exc:
        raise FetchError("transport failure: %s" % type(exc).__name__)
    if len(body) > limit:
        raise FetchError("response larger than %d bytes" % limit)
    return status, body


def emit_kv(pairs):
    for key, value in pairs:
        print("%s=%s" % (key, value))


def main(argv=None):
    parser = argparse.ArgumentParser(prog="release_artifacts.py", description=__doc__.split("\n")[0])
    sub = parser.add_subparsers(dest="command")
    sub.add_parser("check-compatibility", help="check compatibility notes for the current project version")
    version = sub.add_parser("check-version", help="check a framework version before publication")
    version.add_argument("--version", required=True)
    version.add_argument("--snapshot", action="store_true", help="require the -SNAPSHOT suffix")
    skip_reason = sub.add_parser("check-skip-reason", help="check the public framework-only skip reason")
    skip_reason.add_argument("--reason", required=True)
    plan = sub.add_parser("plan", help="list validated release projects as tab-separated records")
    plan.add_argument("--source-checkout", required=True)
    plan.add_argument("--source-head", required=True)
    plan.add_argument("--version", required=True)
    plan.add_argument("--check-readmes", action="store_true",
                      help="reject stale versions and pre-release references before building")
    plan.add_argument("--check-compatibility", action="store_true", help="check the release's compatibility notes")
    plan_mode = plan.add_mutually_exclusive_group()
    plan_mode.add_argument("--framework-only", action="store_true")
    plan_mode.add_argument("--framework-manifest", help="validated release manifest selects the published projects")
    mode = sub.add_parser("framework-mode", help="read the release mode from a framework manifest")
    mode.add_argument("--manifest", required=True)
    backfill_state = sub.add_parser("backfill-state", help="check whether Central can accept a test kit backfill")
    backfill_state.add_argument("--version", required=True)
    retain = sub.add_parser("retain", help="retain clean build payloads and write the manifest(s)")
    retain.add_argument("--source-checkout", required=True)
    retain.add_argument("--source-head", required=True)
    retain.add_argument("--version", required=True)
    retain.add_argument("--retain-dir")
    retain.add_argument("--framework-only", metavar="REASON")
    retain.add_argument("--backfill", action="store_true")
    retain.add_argument("--dry-run", action="store_true", help="list the validated payload roles and basenames, without retention")
    validate = sub.add_parser("validate", help="re-check a manifest, its retained bytes, source and receipts")
    validation_input = validate.add_mutually_exclusive_group(required=True)
    validation_input.add_argument("--manifest")
    validation_input.add_argument("--primary-jar", help="content-only local JAR check; never release acceptance")
    validate.add_argument("--version", help="expected descriptor version for --primary-jar only")
    validate.add_argument("--source-checkout")
    validate.add_argument("--authority-receipt")
    validate.add_argument("--testkit-backfill", action="store_true")
    validate.add_argument("--uat-receipt")
    validate.add_argument("--expected-source-head", help="the commit the run is at (GITHUB_SHA)")
    validate.add_argument("--tag", help="the release tag; must be v<version> naming the accepted source")
    validate.add_argument("--shell", action="store_true", help="print KEY=VALUE lines of validated fields")
    stage = sub.add_parser("stage", help="print the retained files to upload, in manifest order")
    stage.add_argument("--manifest", required=True)
    compare = sub.add_parser("compare", help="classify a release's downloaded assets against the manifest")
    compare.add_argument("--manifest", required=True)
    compare.add_argument("--remote-dir", required=True)
    compare.add_argument("--release-json", help="output of gh release view --json tagName,targetCommitish,isDraft,assets")
    compare.add_argument("--shell", action="store_true", help="print STATUS, DRAFT and MISSING lines")
    repo_state = sub.add_parser("repository-state", help="classify the coordinate in a Maven repository")
    repo_state.add_argument("--manifest", required=True)
    repo_state.add_argument("--base-url", required=True)
    repo_state.add_argument("--artifact-id", help="override the artifactId with the validated GitHub Packages alias")
    repo_state.add_argument("--github-packages", action="store_true", help="read the framework's GitHub Packages coordinate")
    repo_state.add_argument("--token-env", help="name of the environment variable holding a bearer token")
    repo_state.add_argument("--allow-replica-lag", action="store_true",
                            help="accept matching partial reads for a coordinate Central Portal confirms is published")
    central = sub.add_parser("central-inputs", help="validate retained files and signatures; prepare the registrar")
    central.add_argument("--manifest", required=True)
    central.add_argument("--source-checkout", required=True)
    central.add_argument("--expected-source-head", required=True)
    central.add_argument("--tag", required=True)
    central.add_argument("--testkit-backfill", action="store_true")
    central.add_argument("--authority-receipt")
    central.add_argument("--maven-home", required=True)
    central.add_argument("--work-dir", required=True)
    central.add_argument("--scratch-dir", required=True)
    central.add_argument("--gpg", default="gpg")
    central.add_argument("--shell", action="store_true", help="print KEY=VALUE lines")
    recheck = sub.add_parser("central-recheck", help="re-hash the listed files and re-verify the signatures")
    recheck.add_argument("--manifest", required=True)
    recheck.add_argument("--properties", required=True)
    recheck.add_argument("--gpg", default="gpg")
    for command in (retain, validate, stage, compare, repo_state, central, recheck):
        command.add_argument("--pom", choices=tuple(RELEASE_PROJECTS), help="checkout-relative POM of this release project")
    for command in (retain, validate, stage, compare):
        command.add_argument("--release-set", action="store_true", help="require both manifests unless the framework manifest explicitly skips the test kit")
    args = parser.parse_args(argv)
    handlers = {"plan": cmd_plan, "framework-mode": cmd_framework_mode, "backfill-state": cmd_backfill_state,
                "check-compatibility": cmd_check_compatibility, "check-version": cmd_check_version,
                "check-skip-reason": cmd_check_skip_reason,
                "retain": cmd_retain, "validate": cmd_validate, "stage": cmd_stage, "compare": cmd_compare,
                "repository-state": cmd_repository_state, "central-inputs": cmd_central_inputs,
                "central-recheck": cmd_central_recheck}
    if args.command not in handlers:
        parser.print_usage(sys.stderr)
        return 2
    return handlers[args.command](args)


if __name__ == "__main__":
    sys.exit(main())
