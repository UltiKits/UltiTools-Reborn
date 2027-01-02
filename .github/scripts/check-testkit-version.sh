#!/usr/bin/env bash
# Check the standalone test kit before Maven builds or publishes either project.
set -euo pipefail
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
exec python3 -I - "$root" "$@" <<'PYTHON'
import argparse
import re
from copy import deepcopy
from pathlib import Path
from xml.etree import ElementTree as ET

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
API = ("com.ultikits", "UltiTools-API")
PAPER = ("io.papermc.paper", "paper-api")
SQLITE = ("org.xerial", "sqlite-jdbc")
GSON = ("com.google.code.gson", "gson")
LOG4J_API = ("org.apache.logging.log4j", "log4j-api")
LOG4J_CORE = ("org.apache.logging.log4j", "log4j-core")
LOG4J_PIN = "${log4j.version}"
TESTKIT_SUPPORT = {
    ("org.mockbukkit.mockbukkit", "mockbukkit-v26.3"),
    ("org.junit.jupiter", "junit-jupiter-api"),
    ("org.assertj", "assertj-core"),
}


def pom(path):
    data = path.read_bytes()
    if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
        raise ValueError(f"{path.name} must not declare DTDs or entities")
    return ET.fromstring(data)


def value(element, name):
    return element.findtext(f"m:{name}", "", NS).strip()


def key(dependency):
    return value(dependency, "groupId"), value(dependency, "artifactId")


def resolve_version(project, version, label, seen=frozenset()):
    # Resolve only values from this POM, without invoking Maven or consulting the environment.
    def expand(match):
        name = match.group(1)
        if name in seen:
            raise ValueError(f"circular POM version property {name!r} for {label}")
        raw = value(project, "version" if name == "project.version" else f"properties/m:{name}")
        return resolve_version(project, raw, label, seen | {name})

    resolved = re.sub(r"\$\{([\w.-]+)\}", expand, version)
    if not resolved or "${" in resolved:
        raise ValueError(f"cannot resolve POM version {version!r} for {label}")
    return resolved


def tested_with(framework):
    """What surefire puts in the place of the compiled-against Paper: the newest server the tests run on."""
    return framework.findall("m:build/m:plugins/m:plugin[m:artifactId='maven-surefire-plugin']/m:configuration/"
                             "m:additionalClasspathDependencies/m:dependency", NS)


def check(framework, testkit, libraries):
    version = value(framework, "version")
    kit_version = value(testkit, "version")
    if not version or version != kit_version:
        raise ValueError(f"testkit project version {kit_version!r} does not match framework {version!r}")

    dependencies = testkit.findall("m:dependencies/m:dependency", NS)

    def require(coordinates, expected_version, scope):
        matches = [dep for dep in dependencies if key(dep) == coordinates]
        label = ":".join(coordinates)
        if len(matches) != 1:
            raise ValueError(f"testkit must declare {label} exactly once; found {len(matches)}")
        dep = matches[0]
        actual = resolve_version(testkit, value(dep, "version"), label)
        if expected_version is None and (not re.fullmatch(r"[0-9][0-9A-Za-z._-]*", actual)
                                         or actual.upper().endswith("-SNAPSHOT")):
            raise ValueError(f"testkit {label} must declare a fixed version (not a SNAPSHOT), found {actual!r}")
        if expected_version is not None and actual != expected_version:
            raise ValueError(f"testkit {label} version {actual!r} does not match framework {expected_version!r}")
        if (value(dep, "scope") or "compile") != scope or value(dep, "optional").lower() == "true":
            raise ValueError(f"testkit {label} must be a non-optional {scope} dependency")

    require(API, version, "provided")
    framework_dependencies = framework.findall("m:dependencies/m:dependency", NS)
    newest = tested_with(framework)
    paper = [dep for dep in newest if key(dep) == PAPER]
    if len(paper) != 1:
        raise ValueError("framework tests must run with io.papermc.paper:paper-api exactly once")
    require(PAPER, resolve_version(framework, value(paper[0], "version"), "paper-api"), "provided")
    for coordinates in sorted(TESTKIT_SUPPORT):
        label = ":".join(coordinates)
        matches = [dep for dep in newest if key(dep) == coordinates] + [
            dep for dep in framework_dependencies if key(dep) == coordinates and value(dep, "scope") == "test"]
        if len(matches) != 1:
            raise ValueError(f"framework POM must declare test dependency {label} exactly once; found {len(matches)}")
        require(coordinates, resolve_version(framework, value(matches[0], "version"), label), "compile")

    # The standalone test kit deliberately has no framework parent POM. Enforce its mirrored
    # property here so both builds resolve the same Log4j pair without coupling published POMs.
    for coordinates in (LOG4J_API, LOG4J_CORE):
        matches = [dep for dep in framework_dependencies if key(dep) == coordinates]
        label = ":".join(coordinates)
        if len(matches) != 1 or value(matches[0], "scope") != "provided" or value(matches[0], "version") != LOG4J_PIN:
            raise ValueError(f"framework {label} must be provided and use {LOG4J_PIN}")
    require(LOG4J_CORE, resolve_version(framework, LOG4J_PIN, "log4j-core"), "runtime")
    kit_core = next(dep for dep in dependencies if key(dep) == LOG4J_CORE)
    if value(kit_core, "version") != LOG4J_PIN:
        raise ValueError(f"testkit log4j-core must use {LOG4J_PIN}")

    sqlite = [dep for dep in framework_dependencies if key(dep) == SQLITE]
    if len(sqlite) != 1 or not (sqlite_version := value(sqlite[0], "version")):
        raise ValueError("framework POM must declare a version for org.xerial:sqlite-jdbc exactly once")
    expected = {SQLITE: sqlite_version}
    for line in libraries.splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split(":")
        if len(parts) != 3 or not all(parts):
            raise ValueError(f"invalid runtime coordinate in ultitools-libraries.txt: {line!r}")
        group, artifact, library_version = parts
        if (group, artifact) in expected:
            raise ValueError(f"duplicate framework runtime coordinate: {group}:{artifact}")
        expected[group, artifact] = library_version
    for coordinates, library_version in expected.items():
        require(coordinates, library_version, "compile")
    # Also detect stale dependencies after the framework removes or renames a library.
    transitive = {key(dep) for dep in dependencies
                  if (value(dep, "scope") or "compile") in {"compile", "runtime"}
                  and value(dep, "optional").lower() != "true"}
    # Gson parses Fill metadata and writes results for the standalone real-server layer.
    require(GSON, None, "compile")
    extra = transitive - expected.keys() - TESTKIT_SUPPORT - {GSON, LOG4J_CORE}
    if extra:
        raise ValueError("unexpected testkit runtime dependencies: " + ", ".join(":".join(k) for k in sorted(extra)))
    return version, len(expected)


def dependency(project, coordinates):
    matches = [dep for dep in project.findall("m:dependencies/m:dependency", NS) if key(dep) == coordinates]
    if len(matches) != 1:
        raise ValueError(f"POM must declare {':'.join(coordinates)} exactly once")
    return matches[0]


def check_example(example, version, paper_version, label):
    if value(example, "properties/m:ultitools.version") != version:
        raise ValueError(f"{label} ultitools.version must match framework {version}")
    for coordinates in (API, ("com.ultikits", "ultitools-testkit")):
        if value(dependency(example, coordinates), "version") != "${ultitools.version}":
            raise ValueError(f"{label} {':'.join(coordinates)} must use ultitools.version")
    paper = dependency(example, PAPER)
    if resolve_version(example, value(paper, "version"), f"{label} paper-api") != paper_version:
        raise ValueError(f"{label} paper-api must match framework {paper_version}")
    if value(paper, "scope") != "provided":
        raise ValueError(f"{label} paper-api must have provided scope")
    repos = example.findall("m:repositories/m:repository", NS)
    snapshots = [repo for repo in repos if value(repo, "id") == "central-snapshots"
                 or "snapshot" in value(repo, "url").lower() or value(repo, "releases/m:enabled") == "false"]
    if version.endswith("-SNAPSHOT"):
        if not any(value(repo, "id") == "central-snapshots" and value(repo, "snapshots/m:enabled") != "false"
                   for repo in snapshots):
            raise ValueError(f"{label} SNAPSHOT requires central-snapshots")
    elif snapshots:
        raise ValueError(f"{label} release must not declare a snapshot repository")


def example_self_test(example, paper_version, label):
    def expect_error(message, model, version):
        try:
            check_example(model, version, paper_version, label)
        except ValueError as exc:
            if message not in str(exc):
                raise AssertionError(f"unexpected fixture diagnostic: {exc}") from exc
            print(f"Mismatch fixture rejected: {exc}")
        else:
            raise AssertionError(f"fixture was accepted: {message}")

    version = value(example, "properties/m:ultitools.version")
    expect_error("ultitools.version must match", example, version + "-different")
    for coords in (API, ("com.ultikits", "ultitools-testkit")):
        fixture = deepcopy(example)
        dependency(fixture, coords).find("m:version", NS).text = version
        expect_error("must use ultitools.version", fixture, version)
    fixture = deepcopy(example)
    dependency(fixture, PAPER).find("m:version", NS).text = "stale"
    expect_error("paper-api must match", fixture, version)
    fixture = deepcopy(example)
    dependency(fixture, PAPER).find("m:scope", NS).text = "compile"
    expect_error("provided scope", fixture, version)

    fixture = deepcopy(example)
    prop = fixture.find("m:properties/m:ultitools.version", NS)
    repos = fixture.find("m:repositories", NS)
    for repo in list(repos):
        if value(repo, "id") == "central-snapshots":
            repos.remove(repo)
    prop.text = "1.0.0-SNAPSHOT"
    expect_error("requires central-snapshots", fixture, prop.text)
    prop.text = "1.0.0"
    check_example(fixture, prop.text, paper_version, label)
    repo = ET.SubElement(repos, "{%s}repository" % NS["m"])
    ET.SubElement(repo, "{%s}id" % NS["m"]).text = "central-snapshots"
    expect_error("must not declare a snapshot repository", fixture, prop.text)


def self_test(framework, testkit, libraries):
    def reject(message, mutate, fixture_libraries=libraries):
        fixture = deepcopy(testkit)
        mutate(fixture)
        try:
            check(framework, fixture, fixture_libraries)
        except ValueError as exc:
            if message not in str(exc):
                raise AssertionError(f"unexpected fixture diagnostic: {exc}") from exc
            print(f"Mismatch fixture rejected: {exc}")
        else:
            raise AssertionError(f"fixture was accepted: {message}")

    def runtime(fixture, coordinates):
        return next(dep for dep in fixture.findall("m:dependencies/m:dependency", NS) if key(dep) == coordinates)

    def set_gson_scope(fixture):
        gson = runtime(fixture, GSON)
        scope = gson.find("m:scope", NS)
        if scope is None:
            scope = ET.SubElement(gson, f"{{{NS['m']}}}scope")
        scope.text = "provided"

    first_library = next(line.strip() for line in libraries.splitlines()
                         if line.strip() and not line.lstrip().startswith("#"))
    group, artifact, _ = first_library.split(":")
    coordinates = (group, artifact)
    label = ":".join(coordinates)
    reject("testkit project version", lambda fixture: setattr(fixture.find("m:version", NS), "text", "0.0.0"))
    reject(f"{label} version", lambda fixture: setattr(
        runtime(fixture, coordinates).find("m:version", NS), "text", "0.0.0"))
    reject(f"must declare {label} exactly once", lambda fixture: setattr(
        runtime(fixture, coordinates).find("m:artifactId", NS), "text", "wrong-artifact"))
    reject("org.xerial:sqlite-jdbc version", lambda fixture: setattr(
        runtime(fixture, SQLITE).find("m:version", NS), "text", "0.0.0"))
    reject("cannot resolve POM version", lambda fixture: setattr(
        runtime(fixture, GSON).find("m:version", NS), "text", ""))
    reject("com.google.code.gson:gson must declare a fixed version", lambda fixture: setattr(
        runtime(fixture, GSON).find("m:version", NS), "text", "[2,3)"))
    reject("com.google.code.gson:gson must declare a fixed version", lambda fixture: setattr(
        runtime(fixture, GSON).find("m:version", NS), "text", "2.16.0-SNAPSHOT"))
    reject("com.google.code.gson:gson must be a non-optional compile dependency", set_gson_scope)

    gson_fixture = deepcopy(testkit)
    runtime(gson_fixture, GSON).find("m:version", NS).text += "-fixture"
    check(framework, gson_fixture, libraries)
    print("Gson version changed only in the test kit POM accepted.")
    reject("must be a non-optional compile dependency", lambda fixture: setattr(
        runtime(fixture, SQLITE).find("m:scope", NS), "text", "provided"))
    reject(f"unexpected testkit runtime dependencies: {label}", lambda fixture: None,
           "\n".join(line for line in libraries.splitlines() if line.strip() != first_library))
    reject("io.papermc.paper:paper-api version", lambda fixture: setattr(
        runtime(fixture, PAPER).find("m:version", NS), "text", "26.3.build.1-stable"))
    for support in sorted(TESTKIT_SUPPORT):
        reject(f"{':'.join(support)} version", lambda fixture: setattr(
            runtime(fixture, support).find("m:version", NS), "text", "0.0.0"))

    reject("org.apache.logging.log4j:log4j-core version", lambda fixture: setattr(
        fixture.find("m:properties/m:log4j.version", NS), "text", "0.0.0"))
    reject("must be a non-optional runtime dependency", lambda fixture: setattr(
        runtime(fixture, LOG4J_CORE).find("m:scope", NS), "text", "provided"))
    reject("testkit log4j-core must use", lambda fixture: setattr(
        runtime(fixture, LOG4J_CORE).find("m:version", NS), "text",
        value(fixture, "properties/m:log4j.version")))

    property_fixture = deepcopy(framework)
    support = sorted(TESTKIT_SUPPORT)[0]
    framework_version = runtime(property_fixture, support).find("m:version", NS)
    properties = property_fixture.find("m:properties", NS)
    ET.SubElement(properties, f"{{{NS['m']}}}testkit-fixture.version").text = framework_version.text
    framework_version.text = "${testkit-fixture.version}"
    check(property_fixture, testkit, libraries)
    print("Matching framework dependency version declared by a POM property accepted.")


parser = argparse.ArgumentParser(description="Check framework/test kit versions and runtime dependencies")
parser.add_argument("root", type=Path)
parser.add_argument("--self-test", action="store_true")
args = parser.parse_args()
try:
    framework = pom(args.root / "pom.xml")
    testkit = pom(args.root / "testkit/pom.xml")
    libraries = (args.root / "src/main/resources/ultitools-libraries.txt").read_text(encoding="utf-8")
    version, count = check(framework, testkit, libraries)
    paper_version = resolve_version(framework, value(dependency(framework, PAPER), "version"), "paper-api")
    for path in ("examples/demo-module/pom.xml", "examples/external-plugin/pom.xml"):
        example = pom(args.root / path)
        check_example(example, version, paper_version, path)
        print(f"{path} matches framework {version} and Paper {paper_version}.")
        if args.self_test:
            example_self_test(example, paper_version, path)
    print(f"Test kit matches framework {version} and {count} runtime dependencies.")
    if args.self_test:
        self_test(framework, testkit, libraries)
except (OSError, ValueError, ET.ParseError) as exc:
    parser.exit(1, f"check-testkit-version: {exc}\n")
PYTHON
