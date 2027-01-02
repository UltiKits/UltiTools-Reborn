"""Exercise the real build mojos in tiny offline projects, without a server or credentials."""
import copy
import csv
import os
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as element_tree
from pathlib import Path

from defusedxml.ElementTree import fromstring as parse_xml_text, parse as parse_xml

ROOT = Path(__file__).resolve().parents[3]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
POM = parse_xml(ROOT / "pom.xml")


def required(parent, path, namespaces=None):
    element = parent.find(path, namespaces)
    if element is None:
        raise AssertionError("Missing build configuration: " + path)
    return element


def local_tag(element):
    element.tag = element.tag.split("}")[-1]
    for child in element:
        local_tag(child)
    return element


DEFAULT_PLUGIN_GROUP = "org.apache.maven.plugins"


def tag_name(element):
    return element.tag.rsplit("}", 1)[-1]


def child(element, name):
    for item in element:
        if tag_name(item) == name:
            return item
    return None


def plugin_key(plugin):
    group = None
    artifact = None
    for item in plugin:
        name = tag_name(item)
        if name == "groupId":
            group = (item.text or "").strip()
        elif name == "artifactId":
            artifact = (item.text or "").strip()
    return "%s:%s" % (group or DEFAULT_PLUGIN_GROUP, artifact or "")


def _build_plugin_containers(build, prefix):
    plugins = child(build, "plugins")
    if plugins is not None:
        yield prefix + "build/plugins", plugins
    management = child(build, "pluginManagement")
    if management is not None:
        management_plugins = child(management, "plugins")
        if management_plugins is not None:
            yield prefix + "build/pluginManagement/plugins", management_plugins


def plugin_containers(root):
    """Yield (section, container) for every place a plugin may be declared."""
    build = child(root, "build")
    if build is not None:
        yield from _build_plugin_containers(build, "")
    profiles = child(root, "profiles")
    if profiles is not None:
        for profile in profiles:
            if tag_name(profile) != "profile":
                continue
            identifier = child(profile, "id")
            label = "profile '%s': " % ((identifier.text or "").strip() if identifier is not None else "")
            profile_build = child(profile, "build")
            if profile_build is not None:
                yield from _build_plugin_containers(profile_build, label)


def duplicate_plugin_declarations(pom_text):
    """Return [(section, "groupId:artifactId")] for every plugin declared twice in one section."""
    root = parse_xml_text(pom_text)
    duplicates = []
    for section, container in plugin_containers(root):
        seen = set()
        for plugin in container:
            if tag_name(plugin) != "plugin":
                continue
            key = plugin_key(plugin)
            if key in seen:
                duplicates.append((section, key))
            seen.add(key)
    return duplicates


class BuildConfigurationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="build-configuration-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_only_snapshot_distribution_has_a_maven_deploy_repository(self):
        distribution = required(POM, "m:distributionManagement", NS)
        self.assertIsNone(distribution.find("m:repository", NS))
        self.assertEqual(distribution.findtext("m:snapshotRepository/m:url", namespaces=NS),
                         "https://central.sonatype.com/repository/maven-snapshots/")

    def run_mojo(self, artifact, execution, *args):
        original = required(POM, "m:build/m:plugins/m:plugin[m:artifactId='%s']" % artifact, NS)
        plugin = local_tag(copy.deepcopy(original))
        executions = required(plugin, "executions")
        for item in list(executions):
            if item.findtext("id") != execution:
                executions.remove(item)
        # Match the real execution while keeping unrelated framework dependencies out of this probe.
        configuration = plugin.find("configuration")
        if configuration is not None:
            plugin.remove(configuration)
        project = element_tree.Element("project")
        for name, value in (("modelVersion", "4.0.0"), ("groupId", "probe"),
                            ("artifactId", "build-config"), ("version", "1")):
            element_tree.SubElement(project, name).text = value
        properties = local_tag(copy.deepcopy(required(POM, "m:properties", NS)))
        project.append(properties)
        # Offline resolution must recognise the repository IDs used by CI's online warm-up.
        for section in ("repositories", "pluginRepositories"):
            repositories = POM.find("m:" + section, NS)
            if repositories is not None:
                project.append(local_tag(copy.deepcopy(repositories)))
        plugins = element_tree.SubElement(element_tree.SubElement(project, "build"), "plugins")
        plugins.append(plugin)
        (self.root / "pom.xml").write_bytes(element_tree.tostring(project))
        env = dict(os.environ)
        env.pop("MAVEN_ARGS", None)
        selected = required(plugin, "executions/execution/goals/goal").text
        assert selected is not None
        prefix = "org.apache.maven.plugins:" + artifact + ":" + plugin.findtext("version") + ":"
        goals = [prefix + "compile"] if artifact == "maven-compiler-plugin" else []
        goals.append(prefix + selected + "@" + execution)
        # Resolve this probe's actual plugin realm online, not just the framework's realm.
        warm = subprocess.run(["mvn", "-B", "-ntp", *goals, *args], cwd=self.root, env=env,
                              stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              timeout=660)
        warm_output = warm.stdout.decode("utf-8", "replace")
        self.assertEqual(warm.returncode, 0, "Probe dependency warm-up failed:\n" + warm_output)
        result = subprocess.run(["mvn", "-B", "-o", "-ntp", *goals, *args], cwd=self.root, env=env,
                                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                timeout=660)
        return result, warm_output + result.stdout.decode("utf-8", "replace")

    def assert_compatibility_version(self, version, baseline, skip):
        self.assertRegex(version or "", r"\A[0-9]+\.[0-9]+\.[0-9]+(?:-SNAPSHOT)?\Z",
                         "Project version must match N.N.N or N.N.N-SNAPSHOT")
        self.assertIn(skip, ("true", "false"))
        if version not in ("7.0.0-SNAPSHOT", "7.0.0"):
            self.assertEqual(skip, "false", "After 7.0.0 set japicmp.skip=false")
            self.assertRegex(baseline, r"\A[0-9]+\.[0-9]+\.[0-9]+\Z")
            baseline_parts = tuple(map(int, baseline.split(".")))
            self.assertGreaterEqual(baseline_parts, (7, 0, 0))
            if not version.endswith("-SNAPSHOT"):
                self.assertLess(baseline_parts, tuple(map(int, version.split("."))),
                                "The baseline must be strictly less than the project version")

    def test_shared_project_version_cases(self):
        cases = ROOT / "src/test/resources/buildtools/project-version-cases.csv"
        with cases.open(encoding="utf-8", newline="") as source:
            for row in csv.DictReader(source):
                version = row["version"]
                valid = row["valid"] == "true"
                reset = row["baselineReset"] == "true"
                for skip in ("false", "true"):
                    with self.subTest(version=version, skip=skip):
                        if not valid:
                            with self.assertRaisesRegex(AssertionError, "must match N.N.N or N.N.N-SNAPSHOT"):
                                self.assert_compatibility_version(version, "7.0.0", skip)
                        elif skip == "true" and not reset:
                            with self.assertRaisesRegex(AssertionError, "japicmp.skip=false"):
                                self.assert_compatibility_version(version, "7.0.0", skip)
                        else:
                            self.assert_compatibility_version(version, "7.0.0", skip)

    def test_release_baseline_uses_numeric_segments(self):
        self.assert_compatibility_version("7.10.0", "7.9.0", "false")
        for version, baseline in (("7.9.0", "7.10.0"), ("7.1.0", "7.1.0")):
            with self.subTest(version=version, baseline=baseline):
                with self.assertRaisesRegex(AssertionError, "strictly less"):
                    self.assert_compatibility_version(version, baseline, "false")

    def test_compatibility_reset_is_bounded_and_generator_gets_the_effective_switch(self):
        properties = required(POM, "m:properties", NS)
        version = required(POM, "m:version", NS).text
        skip = required(properties, "m:japicmp.skip", NS).text
        baseline = required(properties, "m:japicmp.baseline.version", NS).text
        assert baseline is not None
        self.assert_compatibility_version(version, baseline, skip)
        plugins = required(POM, "m:build/m:plugins", NS)
        comparison = required(plugins, "m:plugin[m:artifactId='japicmp-maven-plugin']", NS)
        self.assertEqual(comparison.findtext("m:configuration/m:skip", namespaces=NS), "${japicmp.skip}")
        # The comparison execution has no id. Select it by its goal.
        phases = [execution.findtext("m:phase", namespaces=NS)
                  for execution in comparison.findall("m:executions/m:execution", NS)
                  if execution.find("m:goals[m:goal='cmp']", NS) is not None]
        self.assertEqual(phases, ["verify"])
        self.assertEqual(comparison.findtext(
            "m:configuration/m:parameter/m:breakBuildOnBinaryIncompatibleModifications", namespaces=NS), "true")
        self.assertEqual(comparison.findtext(
            "m:configuration/m:parameter/m:ignoreMissingOldVersion", namespaces=NS), "false")
        self.assertIsNotNone(comparison.find("m:configuration/m:parameter/m:excludes", NS))
        generator = required(plugins, "m:plugin[m:artifactId='exec-maven-plugin']", NS)
        registry = required(generator, "m:executions/m:execution[m:id='generate-deprecation-registry']", NS)
        self.assertEqual(registry.findtext("m:phase", namespaces=NS), "verify")
        arguments = registry.find("m:configuration/m:arguments", NS)
        if arguments is None:
            arguments = required(generator, "m:configuration/m:arguments", NS)
        self.assertEqual([item.text for item in arguments.findall("m:argument", NS)],
                         ["${project.basedir}", "${japicmp.skip}"])

    def test_dialog_packs_are_generated_during_process_classes(self):
        generator = required(POM, "m:build/m:plugins/m:plugin[m:artifactId='exec-maven-plugin']", NS)
        packs = required(generator, "m:executions/m:execution[m:id='generate-dialog-packs']", NS)
        self.assertEqual(packs.findtext("m:phase", namespaces=NS), "process-classes")
        configuration = required(packs, "m:configuration", NS)
        self.assertEqual(configuration.findtext("m:skip", namespaces=NS), "false")
        arguments = required(configuration, "m:arguments", NS)
        self.assertEqual(arguments.get("combine.self"), "override")
        self.assertEqual([item.text for item in arguments.findall("m:argument", NS)],
                         ["${project.build.directory}", "${project.build.outputDirectory}"])

    def test_paper_baseline_is_pinned_and_jsr305_is_explicit(self):
        dependencies = required(POM, "m:dependencies", NS)
        paper = required(dependencies, "m:dependency[m:artifactId='paper-api']", NS)
        self.assertEqual(paper.findtext("m:version", namespaces=NS), "${paper.version}")
        self.assertEqual(POM.findtext("m:properties/m:paper.version", namespaces=NS), "1.21.8-R0.1-20250906.215025-55")
        self.assertEqual(paper.findtext("m:scope", namespaces=NS), "provided")
        annotations = required(dependencies, "m:dependency[m:artifactId='jsr305']", NS)
        self.assertEqual(annotations.findtext("m:version", namespaces=NS), "3.0.2")
        self.assertEqual(annotations.findtext("m:scope", namespaces=NS), "provided")
        ignored = POM.findall(".//m:ignoredUsedUndeclaredDependency", NS)
        self.assertNotIn("com.google.code.findbugs:jsr305", [item.text for item in ignored])

    def test_java21_release_replaces_the_java8_signature_guard(self):
        self.assertEqual(required(POM, "m:properties/m:java.version", NS).text, "21")
        plugins = required(POM, "m:build/m:plugins", NS)
        compiler = required(plugins, "m:plugin[m:artifactId='maven-compiler-plugin']/m:configuration", NS)
        self.assertEqual(compiler.findtext("m:release", namespaces=NS), "${java.version}")
        self.assertIsNone(compiler.find("m:source", NS))
        self.assertIsNone(compiler.find("m:target", NS))
        self.assertIsNone(plugins.find("m:plugin[m:artifactId='animal-sniffer-maven-plugin']", NS))

    def test_old_paper_fixtures_are_retired_but_packaged_runtime_guard_remains(self):
        properties = required(POM, "m:properties", NS)
        self.assertFalse(any(item.tag.split("}")[-1].startswith("runtime.api.floor.")
                             for item in properties))
        executions = POM.findall("m:build/m:plugins/m:plugin/m:executions/m:execution/m:id", NS)
        self.assertFalse(any((item.text or "").startswith("runtime-api-floor") for item in executions))
        failsafe = required(POM, "m:build/m:plugins/m:plugin[m:artifactId='maven-failsafe-plugin']", NS)
        goals = [item.text for item in failsafe.findall("m:executions/m:execution/m:goals/m:goal", NS)]
        self.assertIn("integration-test", goals)
        self.assertIn("verify", goals)
        self.assertEqual(failsafe.findtext("m:configuration/m:includes/m:include", namespaces=NS),
                         "**/PackagedRuntimeLibraryIT.java")
        self.assertEqual(failsafe.findtext(
            "m:configuration/m:systemPropertyVariables/m:runtimeGuardArtifact", namespaces=NS),
            "${project.build.directory}/${project.build.finalName}.jar")
        self.assertNotIn("audit_framework_linkage.py",
                         (ROOT / ".github/workflows/maven-ci.yml").read_text())

    def test_helper_compile_does_not_replace_the_product_artifact_even_with_tests_skipped(self):
        source = self.root / "src/test/java/com/ultikits/ultitools/buildtools/deprecation/Helper.java"
        source.parent.mkdir(parents=True)
        source.write_text("package com.ultikits.ultitools.buildtools.deprecation; public class Helper {}")
        main = self.root / "src/main/java/Product.java"
        main.parent.mkdir(parents=True)
        main.write_text("public class Product {}")
        # Run the normal compile first in the same session so it assigns the product artifact.
        result, output = self.run_mojo("maven-compiler-plugin", "compile-deprecation-buildtools",
                                      "-Dmaven.test.skip=true")
        self.assertEqual(result.returncode, 0, output)
        self.assertNotIn("Overwriting artifact's file", output)
        self.assertTrue((self.root / "target/classes/Product.class").is_file())
        self.assertTrue((self.root / "target/buildtools-classes/com/ultikits/ultitools/buildtools/deprecation/Helper.class").is_file())
        self.assertFalse((self.root / "target/classes/com/ultikits/ultitools/buildtools/deprecation").exists())


class DuplicatePluginDeclarationTests(unittest.TestCase):
    def test_every_tracked_pom_declares_each_plugin_once(self):
        listing = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, stdin=subprocess.DEVNULL,
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)
        self.assertEqual(listing.returncode, 0, listing.stdout.decode("utf-8", "replace"))
        tracked = [name for name in listing.stdout.decode("utf-8").split("\0")
                   if name == "pom.xml" or name.endswith("/pom.xml")]
        self.assertTrue(tracked, "git ls-files found no tracked pom.xml")
        problems = []
        for relative in tracked:
            text = (ROOT / relative).read_text(encoding="utf-8")
            for section, key in duplicate_plugin_declarations(text):
                problems.append("%s: %s is declared twice in %s" % (relative, key, section))
        self.assertEqual([], problems, "\n" + "\n".join(problems))

    @staticmethod
    def pom(build="", profiles=""):
        return ('<?xml version="1.0"?><project xmlns="http://maven.apache.org/POM/4.0.0">'
                "%s%s</project>" % (build, profiles))

    def test_duplicate_in_build_plugins(self):
        pom = self.pom(build="<build><plugins>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "</plugins></build>")
        self.assertEqual([("build/plugins", "com.example:alpha")], duplicate_plugin_declarations(pom))

    def test_duplicate_in_plugin_management(self):
        pom = self.pom(build="<build><pluginManagement><plugins>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "</plugins></pluginManagement></build>")
        self.assertEqual([("build/pluginManagement/plugins", "com.example:alpha")],
                         duplicate_plugin_declarations(pom))

    def test_duplicate_in_a_profile(self):
        pom = self.pom(profiles="<profiles><profile><id>ci</id><build><plugins>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "</plugins></build></profile></profiles>")
        self.assertEqual([("profile 'ci': build/plugins", "com.example:alpha")],
                         duplicate_plugin_declarations(pom))

    def test_duplicate_in_profile_plugin_management(self):
        plugin = "<plugin><artifactId>alpha</artifactId></plugin>"
        pom = self.pom(profiles="<profiles><profile><id>ci</id><build><pluginManagement><plugins>"
                       + plugin * 2 + "</plugins></pluginManagement></build></profile></profiles>")
        self.assertEqual([("profile 'ci': build/pluginManagement/plugins", DEFAULT_PLUGIN_GROUP + ":alpha")],
                         duplicate_plugin_declarations(pom))

    def test_duplicate_in_second_profile(self):
        plugin = "<plugin><artifactId>alpha</artifactId></plugin>"
        pom = self.pom(profiles="<profiles><profile><id>first</id><build><plugins>" + plugin
                       + "</plugins></build></profile><profile><id>second</id><build><plugins>" + plugin * 2
                       + "</plugins></build></profile></profiles>")
        self.assertEqual([("profile 'second': build/plugins", DEFAULT_PLUGIN_GROUP + ":alpha")],
                         duplicate_plugin_declarations(pom))

    def test_different_groups_may_use_the_same_artifact_id(self):
        pom = self.pom(build="<build><plugins>"
                       "<plugin><groupId>com.example.one</groupId><artifactId>alpha</artifactId></plugin>"
                       "<plugin><groupId>com.example.two</groupId><artifactId>alpha</artifactId></plugin>"
                       "</plugins></build>")
        self.assertEqual([], duplicate_plugin_declarations(pom))

    def test_omitted_group_id_means_the_default_group(self):
        pom = self.pom(build="<build><plugins>"
                       "<plugin><artifactId>alpha</artifactId></plugin>"
                       "<plugin><groupId>org.apache.maven.plugins</groupId><artifactId>alpha</artifactId></plugin>"
                       "</plugins></build>")
        self.assertEqual([("build/plugins", "org.apache.maven.plugins:alpha")],
                         duplicate_plugin_declarations(pom))

    def test_plugins_and_plugin_management_may_each_declare_the_plugin(self):
        pom = self.pom(build="<build><pluginManagement><plugins>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "</plugins></pluginManagement><plugins>"
                       "<plugin><groupId>com.example</groupId><artifactId>alpha</artifactId></plugin>"
                       "</plugins></build>")
        self.assertEqual([], duplicate_plugin_declarations(pom))


if __name__ == "__main__":
    unittest.main()
