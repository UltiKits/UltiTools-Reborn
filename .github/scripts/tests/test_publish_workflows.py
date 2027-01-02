"""Hermetic execution tests for the two publication workflows.

The tests read the real workflow files, extract each job's steps with a small parser for the subset of YAML
the workflows use, and run every ``run:`` block the way GitHub Actions does (``bash --noprofile --norc -eo
pipefail``), in order, honouring ``if:`` conditions, step outputs and ``continue-on-error``. ``uses:`` steps
are simulated: checkout is prepared by the fixture; setup-java exports the private GPG home only when it
imports a key. An expression the harness
does not understand fails the test instead of being guessed, and a ``${{ }}`` expression inside a run block
fails it too, because a workflow must pass values to scripts through ``env``.

Every external command a step can reach is a fake placed first on PATH in a temporary directory:

- ``mvn`` logs each call. For snapshot-publish it answers ``help:evaluate`` with the fixture's project version
  and records a snapshot ``deploy``. For publish-packages it records ``deploy:deploy-file`` into a local
  GitHub Packages store, and hands the Central publisher goal to the REAL Maven in offline mode with an empty
  settings file: real Maven loads the registrar as a core extension, the registrar validates the retained
  files, and Maven then refuses the online-only goal before the mojo runs. Only after that refusal does the
  fake record a simulated upload. Any lifecycle build (clean, package, verify, install, deploy) or
  versions:set exits 97.
- ``gh`` serves release assets from a local state directory; anything it does not model exits 96.
- ``python3`` runs with a stand-in for ``urllib.request.urlopen`` that tracks Portal deployments independently
  of the Maven Central replica and GitHub Packages files in the state directory.
- ``gpg``, ``git`` and ``javac`` are real, with a throwaway key in a temporary GNUPGHOME.

The actual-plugin suite compiles a small Java probe against the installed central-publishing-maven-plugin
0.9.0 and the active Maven distribution, and drives the real registrar, MavenProject, PublishMojo work
directory and artifact collection, ArtifactStagerImpl and its Maven installer, and the bundler to a LOCAL
file boundary. The mojo's client, uploader and watcher stay null, so nothing can reach the network. A missing
plugin or Maven distribution fails those tests as BLOCKED; they are never skipped.

No test contacts a network service, publishes anything or reads a credential. Standard library only.
"""

import contextlib
import csv
import hashlib
import importlib.util
import io
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import textwrap
import unittest
import xml.etree.ElementTree as element_tree
import zipfile
from pathlib import Path
from unittest.mock import patch

SCRIPTS = Path(__file__).resolve().parent.parent
REPO_ROOT = SCRIPTS.parent.parent
WORKFLOWS = REPO_ROOT / ".github" / "workflows"
SNAPSHOT_WORKFLOW = WORKFLOWS / "snapshot-publish.yml"
PUBLISH_WORKFLOW = WORKFLOWS / "publish-packages.yml"
# The GitHub Packages upload names its plugin version instead of taking whatever the runner image resolves.
DEPLOY_FILE_GOAL = "org.apache.maven.plugins:maven-deploy-plugin:3.1.4:deploy-file"
HELPER = SCRIPTS / "release_artifacts.py"
with (REPO_ROOT / "src/test/resources/api-level-cases.csv").open(encoding="utf-8", newline="") as _cases:
    API_LEVEL_VERSIONS = [row["version"] for row in csv.DictReader(_cases)]
REGISTRAR_DIR = SCRIPTS / "maven"
REGISTRAR_SOURCE = REGISTRAR_DIR / "RetainedArtifactsParticipant.java"
REGISTRAR_DESCRIPTOR = REGISTRAR_DIR / "components.xml"
BASH = shutil.which("bash")
REAL_GIT = shutil.which("git")
REAL_GPG = shutil.which("gpg")
REAL_MVN = shutil.which("mvn")
PLUGIN_COORDS = ("org.sonatype.central", "central-publishing-maven-plugin", "0.9.0")
CENTRAL_PROFILE = "central-publishing"
CENTRAL_PROFILE_ARG = "-P" + CENTRAL_PROFILE
VERSION = "6.3.0"
CONSUMER_POMS = ("examples/demo-module/pom.xml", "examples/external-plugin/pom.xml")
PRIOR = "6.2.5"
TAG = "v" + VERSION
BASE = "UltiTools-API-" + VERSION
PAYLOADS = {"primary": BASE + ".jar", "pom": BASE + ".pom", "sources": BASE + "-sources.jar",
            "javadoc": BASE + "-javadoc.jar"}
MANIFEST = BASE + "-release-manifest.json"
SIGNED = (PAYLOADS["pom"], PAYLOADS["primary"], PAYLOADS["sources"], PAYLOADS["javadoc"])
# The POM for GitHub Packages (coordinate com.ultikits:ultitools-api): retained and released, never signed or
# sent to Central. PAYLOADS stays the four files Central publishes.
GHP_POM = BASE + "-github-packages.pom"
PACKS = ("ultitools-dialog-panel-3.zip", "ultitools-dialog-controls-2.zip")
DEMO = "demo-module-" + VERSION + ".jar"
RETAINED = list(PAYLOADS.values()) + [GHP_POM, *PACKS, DEMO]
KIT = "ultitools-testkit"
KIT_BASE = KIT + "-" + VERSION
KIT_PAYLOADS = {role: name.replace(BASE, KIT_BASE, 1) for role, name in PAYLOADS.items()}
KIT_MANIFEST = KIT_BASE + "-release-manifest.json"


class ReleaseValidationTests(unittest.TestCase):
    """Publication shape and URL trust checks must run before any upload or network read."""

    def test_real_testkit_flatten_preserves_the_model_except_repositories(self):
        source = (REPO_ROOT / 'testkit/pom.xml').read_bytes()
        flattened = real_flattened_pom_bytes('testkit/pom.xml', source)
        original = element_tree.fromstring(source)
        published = element_tree.fromstring(flattened)
        self.assertIsNone(published.find('m:repositories', POM_NS))
        for name in ('dependencies', 'name', 'description', 'url', 'licenses', 'developers', 'scm'):
            with self.subTest(element=name):
                self.assertEqual(*[element_tree.canonicalize(element_tree.tostring(
                    model.find('m:' + name, POM_NS), encoding='unicode'), strip_text=True)
                    for model in (published, original)])
        problems = self.helper.Problems()
        self.helper.check_testkit_pom(source, flattened, problems, backfill=False)
        self.assertEqual(problems.items, [])

    def test_paired_release_refuses_testkit_pom_with_repositories(self):
        source = (REPO_ROOT / 'testkit/pom.xml').read_bytes()
        self.assertIsNotNone(element_tree.fromstring(source).find('m:repositories', POM_NS))
        problems = self.helper.Problems()
        self.helper.check_testkit_pom(source, source, problems, backfill=False)
        self.assertEqual([code for code, _ in problems.items], ['testkit_pom_repositories'])

    def test_backfill_accepts_real_flattened_pom_with_padded_remove_setting(self):
        source = (REPO_ROOT / 'testkit/pom.xml').read_bytes()
        self.assertIn(b'<repositories>remove</repositories>', source)
        source = source.replace(b'<repositories>remove</repositories>', b'<repositories> remove </repositories>')
        flattened = real_flattened_pom_bytes('testkit/pom.xml', source)
        problems = self.helper.Problems()
        self.helper.check_testkit_pom(source, flattened, problems, backfill=True)
        self.assertEqual(problems.items, [])

    def test_legacy_backfill_refuses_byte_changes_to_the_source_pom(self):
        source = b'<project><modelVersion>4.0.0</modelVersion></project>\n'
        problems = self.helper.Problems()
        self.helper.check_testkit_pom(source, source, problems, backfill=True)
        self.assertEqual(problems.items, [])

        self.helper.check_testkit_pom(source, source + b'\n', problems, backfill=True)
        self.assertEqual([code for code, _ in problems.items], ['testkit_pom_not_source_bytes'])

    def test_download_refuses_an_existing_input_directory_before_calling_gh(self):
        script = SCRIPTS / 'download-release-artifacts.sh'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            existing = root / 'retained-inputs'
            existing.mkdir()
            sentinel = existing / 'sentinel'
            sentinel.write_text('already present')
            cli = root / 'gh'
            cli.write_text('#!/bin/sh\ntouch "$CALLED_GH"\nexit 99\n')
            cli.chmod(0o700)
            marker = root / 'called-gh'
            env = dict(os.environ, RUNNER_TEMP=directory, GITHUB_WORKSPACE=str(REPO_ROOT),
                       VERSION=VERSION, GITHUB_REF_NAME='v' + VERSION, CALLED_GH=str(marker),
                       PATH=directory + os.pathsep + os.environ['PATH'])
            result = subprocess.run(['bash', str(script)], env=env, capture_output=True, text=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('new retained-inputs directory', result.stderr)
            self.assertFalse(marker.exists())
            self.assertEqual(list(existing.iterdir()), [sentinel])

    @classmethod
    def setUpClass(cls):
        spec = importlib.util.spec_from_file_location("release_validation_helper", HELPER)
        cls.helper = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.helper)

    def publication_codes(self, raw):
        problems = self.helper.Problems()
        self.helper.inspect_pom(raw, VERSION, problems, publication=True)
        return [code for code, _ in problems.items]

    def test_real_flatten_output_of_this_tree_has_the_published_shape(self):
        # A pom.xml change that alters the flattened POM's shape turns this red before any release.
        raw = real_flattened_pom_bytes()
        self.assertEqual(self.publication_codes(raw), [])
        self.assertIsNone(parse_local_pom(raw).find("m:build", POM_NS))

    def test_synthetic_extra_or_missing_top_level_elements_are_refused(self):
        real = real_flattened_pom_bytes()
        for section in ("dependencies", "dependencyManagement", "repositories", "pluginRepositories", "profiles",
                        "distributionManagement", "properties", "packaging", "scm"):
            with self.subTest(extra=section):
                raw = real.replace(b"</project>", ("<%s/></project>" % section).encode("ascii"))
                self.assertIn("pom_publication_section", self.publication_codes(raw))
        missing = re.sub(rb"\s*<scm>.*?</scm>", b"", real, flags=re.S)
        self.assertIn("pom_publication_section", self.publication_codes(missing))

    def test_synthetic_build_other_than_the_publisher_extension_is_refused(self):
        plugin = ("<plugin><groupId>%s</groupId><artifactId>%s</artifactId><version>%s</version>"
                  "<extensions>true</extensions></plugin>" % PLUGIN_COORDS).encode()
        build = b"<build><plugins>" + plugin + b"</plugins></build>"
        real = real_flattened_pom_bytes().replace(b"</project>", build + b"</project>")
        self.assertEqual(self.publication_codes(real), [])
        self.assertIn("pom_publication_section",
                      self.publication_codes(real.replace(b"</project>", build + b"</project>")))
        variants = {
            "extra-plugin": real.replace(plugin, plugin + b"<plugin><groupId>x</groupId><artifactId>y</artifactId>"
                                         b"<version>1</version><extensions>true</extensions></plugin>"),
            "configuration": real.replace(b"</extensions>", b"</extensions><configuration/>"),
            "not-extension": real.replace(b"<extensions>true</extensions>", b"<extensions>false</extensions>"),
            "other-plugin": real.replace(b"central-publishing-maven-plugin", b"maven-deploy-plugin"),
            "extra-build-element": real.replace(b"</plugins>", b"</plugins><resources/>"),
        }
        for name, raw in variants.items():
            with self.subTest(variant=name):
                self.assertNotEqual(raw, real)
                self.assertIn("pom_publication_build", self.publication_codes(raw))

    def test_source_pom_is_not_a_publication_pom(self):
        self.assertIn("pom_publication_section", self.publication_codes(fixture_pom_bytes()))

    def test_source_only_enables_the_publisher_in_a_dedicated_profile(self):
        root = parse_local_pom(fixture_pom_bytes())
        profiles = root.findall("m:profiles/m:profile", POM_NS)
        selected = [item for item in profiles if item.findtext("m:id", namespaces=POM_NS) == CENTRAL_PROFILE]
        self.assertEqual(len(selected), 1)
        profile, = selected
        self.assertIsNone(profile.find("m:activation", POM_NS))
        plugin, = profile.findall("m:build/m:plugins/m:plugin", POM_NS)
        self.assertEqual(tuple(plugin.findtext("m:" + field, namespaces=POM_NS)
                               for field in ("groupId", "artifactId", "version")), PLUGIN_COORDS)
        self.assertEqual(plugin.findtext("m:extensions", namespaces=POM_NS), "true")
        self.assertEqual(plugin.findtext("m:configuration/m:publishingServerId", namespaces=POM_NS),
                         "ultikits-sonatype")
        self.assertFalse(any(item.findtext("m:artifactId", namespaces=POM_NS) == PLUGIN_COORDS[1]
                             for item in root.findall("m:build/m:plugins/m:plugin", POM_NS)))

    def test_testkit_publisher_model_accepts_one_pinned_profile_or_legacy_declaration(self):
        plugin = ("<plugin><groupId>%s</groupId><artifactId>%s</artifactId><version>%s</version>"
                  "<extensions>true</extensions></plugin>") % PLUGIN_COORDS
        build = "<build><plugins>" + plugin + "</plugins></build>"
        profile = "<profiles><profile><id>" + CENTRAL_PROFILE + "</id>" + build + "</profile></profiles>"
        manifest = {"group_id": "com.ultikits", "artifact_id": KIT, "version": VERSION, "source_head": "unused"}
        cases = (("legacy", build, True), ("named profile", profile, True),
                 ("missing", "", False), ("duplicate", build + profile, False),
                 ("not pinned", profile.replace(PLUGIN_COORDS[2], "${central.version}"), False),
                 ("unrelated profile", profile.replace(CENTRAL_PROFILE + "</id>", "other</id>"), False))
        for label, sections, accepted in cases:
            with self.subTest(case=label):
                xml = ('<project xmlns="http://maven.apache.org/POM/4.0.0">' + sections + "</project>").encode()
                problems = self.helper.Problems()
                with patch.object(self.helper, "checked_source_pom", return_value=xml):
                    model = self.helper.publication_project_model(None, manifest, problems)
                if accepted:
                    self.assertFalse(problems.items)
                    root = parse_local_pom(model)
                    self.assertEqual(root.findtext("m:build/m:plugins/m:plugin/m:version", namespaces=POM_NS),
                                     PLUGIN_COORDS[2])
                else:
                    self.assertIsNone(model)
                    self.assertIn("publisher_not_declared", [code for code, _ in problems.items])

    def test_local_release_xml_refuses_dtds_and_entities(self):
        for raw in (b'<!DOCTYPE project><project/>', b'<!ENTITY x "y"><project/>'):
            with self.subTest(raw=raw):
                with self.assertRaises(element_tree.ParseError):
                    self.helper.parse_release_xml(raw)
                with self.assertRaises(ValueError):
                    parse_local_pom(raw)

    def test_https_host_refuses_foreign_hosts_and_local_file_schemes(self):
        for url in ("file:///tmp/release", "http://repo1.maven.org/file",
                    "https://foreign.invalid/file", "https://repo1.maven.org.foreign.invalid/file",
                    "https://user@repo1.maven.org/file", "https://repo1.maven.org:8080/file"):
            with self.subTest(url=url):
                with self.assertRaises(self.helper.FetchError):
                    self.helper.check_https_host(url, "repo1.maven.org")
        self.helper.check_https_host("https://repo1.maven.org/file", "repo1.maven.org")

    def test_maven_cache_identity_includes_the_maven_pin(self):
        checked = 0
        pending = {
            ("maven-ci.yml", "testkit"): "steps.changes.outputs.build == 'true'",
            ("snapshot-publish.yml", "snapshot-publish"): "steps.changes.outputs.product == 'true'",
        }
        prefix = "maven-${{ runner.os }}-${{ runner.arch }}-"
        job_prefix = prefix + "${{ github.job }}-"
        for path in workflow_files(WORKFLOWS):
            jobs = path.read_text(encoding="utf-8").split("\njobs:", 1)[1]
            workflow = WorkflowParser("jobs:" + jobs).parse()
            for name, job in workflow.get("jobs", {}).items():
                for step in job.get("steps", []):
                    config = step.get("with", {})
                    with self.subTest(workflow=path.name, job=name):
                        if config.get("cache") == "maven":
                            checked += 1
                            inputs = config.get("cache-dependency-path", "").splitlines()
                            self.assertIn(".github/scripts/setup-pinned-maven.sh", inputs)
                            self.assertIn("pom.xml", inputs)
                        elif (step.get("uses", "").startswith(("actions/cache@", "actions/cache/restore@"))
                              and config.get("path") == "~/.m2/repository"):
                            checked += 1
                            if (path.name, name) == ("maven-ci.yml", "warm"):
                                self.assertIn(".github/scripts/setup-pinned-maven.sh", config["key"])
                                self.assertIn("pom.xml", config["key"])
                                self.assertEqual(config["lookup-only"], "true")
                            elif (path.name, name) in pending:
                                self.assertEqual(step.get("if"), pending.pop((path.name, name)))
                                # The test kit job also fetches the API of every supported Paper.
                                paper = (", 'src/main/resources/tested-paper.properties', "
                                         "'.github/scripts/check_paper_api.py'") if name == "testkit" else ""
                                self.assertEqual(config["key"], job_prefix + "${{ hashFiles('pom.xml', "
                                                 f"'testkit/pom.xml', '.github/scripts/setup-pinned-maven.sh'{paper}) }}}}")
                                self.assertEqual(config["restore-keys"].splitlines(), [job_prefix, prefix + "test-"])
                            else:
                                self.assertIn("hashFiles('pom.xml', '.github/scripts/setup-pinned-maven.sh')",
                                              config["key"])
        self.assertFalse(pending, f"Missing explicit Maven cache steps: {pending}")
        self.assertEqual(checked, 20)

    def test_random_order_retries_provider_resolution_without_running_tests(self):
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        root = element_tree.parse(REPO_ROOT / "pom.xml")
        plugin = root.find("m:build/m:plugins/m:plugin[m:artifactId='maven-surefire-plugin']", ns)
        version = plugin.findtext("m:version", namespaces=ns)
        workflow = WorkflowParser((WORKFLOWS / "random-order-tests.yml").read_text(encoding="utf-8")).parse()
        steps = workflow["jobs"]["random-order"]["steps"]
        (prefetch,) = [step["run"] for step in steps if "dependency:go-offline" in step.get("run", "")]
        for failures, exit_code in ((2, 0), (3, 1)):
            with self.subTest(failures=failures), tempfile.TemporaryDirectory() as temp:
                work = Path(temp)
                (work / "mvn").write_text(textwrap.dedent("""\
                    #!/bin/sh
                    printf '%s\\n' "$*" >> "$CALL_LOG"
                    [ "${*#*dependency:get}" != "$*" ] || exit 0
                    [ "$(grep -c dependency:get "$CALL_LOG")" -gt "$FAILURES" ]
                    """), encoding="utf-8")
                (work / "sleep").write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")
                for name in ("mvn", "sleep"):
                    (work / name).chmod(0o755)
                log = work / "calls"
                env = dict(os.environ, PATH=f"{work}{os.pathsep}{os.environ['PATH']}",
                           CALL_LOG=str(log), FAILURES=str(failures))
                result = subprocess.run([BASH, "-eo", "pipefail", "-c", prefetch], cwd=REPO_ROOT, env=env,
                                        text=True, capture_output=True, timeout=10, check=False)
                self.assertEqual(result.returncode, exit_code, result.stdout + result.stderr)
                calls = log.read_text(encoding="utf-8").splitlines()
                self.assertEqual(calls, ["-B -ntp -U dependency:go-offline",
                                         f"-B -ntp -U dependency:get -Dartifact=org.apache.maven.surefire:"
                                         f"surefire-junit-platform:{version}"] * 3)

    def test_direct_testkit_failsafe_goals_do_not_depend_on_mockito_agent_resolution(self):
        ns = {"m": "http://maven.apache.org/POM/4.0.0"}
        root = element_tree.parse(REPO_ROOT / "testkit" / "pom.xml")
        failsafe = root.find("m:build/m:plugins/m:plugin[m:artifactId='maven-failsafe-plugin']", ns)
        for arg_line in failsafe.findall(".//m:argLine", ns):
            self.assertNotIn("org.mockito:mockito-core:jar", arg_line.text or "",
                             "the real Paper job invokes Failsafe directly, skipping initialize")

    def test_staging_jobs_pin_maven_before_every_maven_run(self):
        required = {("maven-ci.yml", shard) for shard in ("tooling-1", "tooling-2")}
        required.add(("publish-packages.yml", "publish-central"))
        exempt = {
            ("published-artifact-smoke.yml", "smoke"),  # Consumer verification, no staging.
            ("maven-ci.yml", "warm"),  # Dependency cache version detection.
            ("maven-ci.yml", "test"),  # Verification, no staging or release probes.
            ("maven-ci.yml", "real-mysql"),  # Disposable database verification, no Central staging.
            ("maven-ci.yml", "paper-1"), ("maven-ci.yml", "paper-2"), ("maven-ci.yml", "paper-3"),
            ("maven-ci.yml", "paper-4"), ("maven-ci.yml", "paper-5"), ("maven-ci.yml", "paper-6"),
            ("maven-ci.yml", "paper-7"),
            ("maven-ci.yml", "unit-1"), ("maven-ci.yml", "unit-2"), ("maven-ci.yml", "unit-3"),
            ("maven-ci.yml", "oldest-1"), ("maven-ci.yml", "oldest-2"), ("maven-ci.yml", "oldest-3"),
            ("maven-ci.yml", "demo-module"),  # Isolated local install and example verification, no staging.
            ("maven-ci.yml", "testkit"),  # Local install and independent verification, no Central staging.
            ("publish-packages.yml", "publish-github"),  # deploy-file, not Central staging.
            ("snapshot-publish.yml", "snapshot-publish"),  # Indexed deferral, not a staging ZIP.
            ("random-order-tests.yml", "random-order"),  # Unit-test replay, no staging or release probe.
            ("devdoc-snippets.yml", "compare"),  # Documentation snippet comparison only, no Central staging.
        }
        found = set()
        for path in workflow_files(WORKFLOWS):
            # Trigger path lists are outside the harness's YAML subset; inspect every job instead.
            jobs = path.read_text(encoding="utf-8").split("\njobs:", 1)[1]
            workflow = WorkflowParser("jobs:" + jobs).parse()
            for name, job in workflow.get("jobs", {}).items():
                steps = job.get("steps", [])
                calls = [i for i, step in enumerate(steps) if re.search(r"\bmvn\b", step.get("run", ""))]
                if not calls:
                    continue
                key = (path.name, name)
                found.add(key)
                if key not in required:
                    continue
                pins = [i for i, step in enumerate(steps)
                        if step.get("name") == "Set up pinned Maven for Central staging"]
                self.assertEqual(len(pins), 1, key)
                if path.name == "maven-ci.yml":
                    self.assertEqual(steps[pins[0]]["if"], "steps.changes.outputs.tooling == 'true'")
                else:
                    # A re-run that finds the exact bytes already on Central publishes nothing, so it must
                    # not depend on downloading Maven either.
                    self.assertEqual(steps[pins[0]]["if"], "steps.central-state.outputs.publish == 'true'", key)
                self.assertNotIn("continue-on-error", steps[pins[0]], key)
                for call in calls:
                    with self.subTest(workflow=path.name, job=name, step=steps[call].get("name")):
                        self.assertLess(pins[0], call, "pin must precede every Maven run in the job")
        self.assertEqual(found, required | exempt)

    def test_only_known_maven_free_steps_precede_the_maven_pin(self):
        # Counting direct `mvn` in a step's run text misses scripts and suites that call Maven indirectly, so
        # the steps allowed before the pin are listed by name: anything new placed before it fails here.
        allowed = {
            **{("maven-ci.yml", shard): ["📥 Checkout code", "Classify changed paths", "☕ Set up JDK 25"]
               for shard in ("tooling-1", "tooling-2")},
            ("publish-packages.yml", "publish-central"): [
                "📥 Checkout code", "☕ Set up JDK 25 with Sonatype credentials", "🔑 Check GPG key expiry",
                "📥 Download and verify the retained release files", "🔍 Check Maven Central for this coordinate"],
        }
        for (workflow, job_name), names in allowed.items():
            with self.subTest(workflow=workflow, job=job_name):
                steps = load_workflow(WORKFLOWS / workflow)["jobs"][job_name]["steps"]
                pin = steps.index(step_named({"steps": steps}, "Set up pinned Maven for Central staging"))
                self.assertEqual([step.get("name") for step in steps[:pin]], names)
                for step in steps[:pin]:
                    self.assertNotRegex(step.get("run", ""), r"\bmvn\b|setup-pinned-maven|unittest", step.get("name"))

    def test_github_packages_deploy_names_its_plugin_version(self):
        job = load_workflow(PUBLISH_WORKFLOW)["jobs"]["publish-github"]
        scripts = "\n".join(step.get("run", "") for step in job["steps"])
        self.assertIn("mvn -B " + DEPLOY_FILE_GOAL + " ", scripts)
        self.assertNotRegex(scripts, r"(?<![:\w])deploy:deploy-file")

    def _run_pinned_maven_setup(self, curl_source):
        work = Path(tempfile.mkdtemp(prefix="pinned-maven-"))
        try:
            fake_bin, runner_temp = work / "bin", work / "runner-temp"
            fake_bin.mkdir()
            runner_temp.mkdir()
            curl = fake_bin / "curl"
            curl.write_text("#!%s -I\n%s" % (sys.executable, textwrap.dedent(curl_source)))
            curl.chmod(0o755)
            github_path = work / "github-path"
            github_path.write_text("")
            calls = work / "curl-calls"
            env = {"PATH": os.pathsep.join([str(fake_bin), "/usr/bin", "/bin"]), "RUNNER_TEMP": str(runner_temp),
                   "GITHUB_PATH": str(github_path), "CURL_CALLS": str(calls), "LANG": "C.UTF-8"}
            result = subprocess.run(["bash", str(SCRIPTS / "setup-pinned-maven.sh")], env=env,
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    timeout=60)
            tried = calls.read_text().splitlines() if calls.exists() else []
            return result, github_path.read_text(), tried
        finally:
            shutil.rmtree(str(work), ignore_errors=True)

    def test_pinned_maven_setup_refuses_wrong_bytes_and_failed_downloads(self):
        record = '''
            import os, sys
            argv = sys.argv[1:]
            url = [a for a in argv if a.startswith("https://")][0]
            with open(os.environ["CURL_CALLS"], "a") as fh:
                fh.write(url + "\\n")
        '''
        cases = {
            # A well-formed archive with the expected layout, so only the checksum can stop it.
            "wrong bytes": record + '''
            import io, tarfile
            with tarfile.open(argv[argv.index("--output") + 1], "w:gz") as archive:
                entry = tarfile.TarInfo("apache-maven-3.9.16/bin/mvn")
                body = b"#!/bin/sh\\n"
                entry.size = len(body)
                archive.addfile(entry, io.BytesIO(body))
            sys.exit(0)
            ''',
            "HTTP failure": record + '''
            sys.exit(22)
            ''',
        }
        for label, source in cases.items():
            with self.subTest(case=label):
                result, github_path, tried = self._run_pinned_maven_setup(source)
                self.assertNotEqual(result.returncode, 0, result.stdout.decode("utf-8", "replace"))
                self.assertEqual(github_path, "", "nothing may be put on PATH")
                if label == "HTTP failure":
                    self.assertEqual(len(tried), 2, "both sources are tried before giving up")
                    self.assertIn("Could not download Maven", result.stdout.decode("utf-8", "replace"))
                else:
                    self.assertEqual(len(tried), 1, "the first source answered; the checksum refuses it")

    def test_checkout_never_persists_credentials(self):
        checkouts = 0
        for path in workflow_files(WORKFLOWS):
            jobs = path.read_text(encoding="utf-8").split("\njobs:", 1)[1]
            workflow = WorkflowParser("jobs:" + jobs).parse()
            for job in workflow["jobs"].values():
                for step in job.get("steps", []):
                    if str(step.get("uses", "")).startswith("actions/checkout@"):
                        checkouts += 1
                        self.assertEqual((step.get("with") or {}).get("persist-credentials"), "false", path.name)
        self.assertGreaterEqual(checkouts, 1, "The scan must find at least one checkout step")

    def test_setup_java_uses_canonical_credential_inputs(self):
        expected = {"server-username-env-var": "SONATYPE_USERNAME",
                    "server-password-env-var": "SONATYPE_PASSWORD"}
        for path in (SNAPSHOT_WORKFLOW, PUBLISH_WORKFLOW):
            for job in load_workflow(path)["jobs"].values():
                for step in job.get("steps", []):
                    if not str(step.get("uses", "")).startswith("actions/setup-java@"):
                        continue
                    inputs = step.get("with") or {}
                    for alias in ("server-username", "server-password", "gpg-passphrase"):
                        self.assertNotIn(alias, inputs, path.name)
                    if inputs.get("server-id") == "ultikits-sonatype":
                        for key, value in expected.items():
                            self.assertEqual(inputs.get(key), value, path.name)
                    if "gpg-private-key" in inputs:
                        self.assertEqual(inputs.get("gpg-passphrase-env-var"), "MAVEN_GPG_PASSPHRASE")

    def test_signing_uses_explicit_loopback_without_agent_reconfiguration(self):
        job = load_workflow(PUBLISH_WORKFLOW)["jobs"]["publish-central"]
        scripts = "\n".join(step.get("run", "") for step in job["steps"])
        for unnecessary in ("gpg-agent.conf", "gpg.conf", "gpg-connect-agent"):
            self.assertNotIn(unnecessary, scripts)
        signing = step_named(job, "✍️ Sign the retained files")
        self.assertIn("--pinentry-mode loopback --passphrase-fd 0", signing["run"])

    def test_ci_checks_current_compatibility_section_order(self):
        job = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]["release-tooling"]
        step = step_named(job, "Check current compatibility section")
        self.assertNotIn("if", step)
        self.assertNotIn("continue-on-error", step)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".github/scripts").mkdir(parents=True)
            shutil.copy2(HELPER, root / ".github/scripts")
            (root / "compatibility").mkdir()
            (root / "compatibility/section-order.json").write_text('{"8.2": ["API", "Config"]}')
            for version in ("8.2.1-SNAPSHOT", "8.2.1"):
                (root / "pom.xml").write_text(
                    f'<project xmlns="{POM_NS["m"]}"><parent><version>1.0</version></parent>'
                    f'<version>{version}</version></project>')
                for headings in (["API", "Config"], ["API"], ["Config", "API"], ["API", "Config", "New"]):
                    with self.subTest(version=version, headings=headings):
                        (root / "compatibility/8.2.md").write_text(
                            "# 8.2\n" + "".join(f"## {title}\n" for title in headings))
                        result = subprocess.run([BASH, "-ec", step["run"]], cwd=root,
                                                capture_output=True, text=True, timeout=30)
                        if headings == ["API", "Config"]:
                            self.assertEqual(result.returncode, 0, result.stderr)
                        else:
                            self.assertEqual(result.returncode, 1, result.stderr)
                            self.assertIn("compatibility_section_order: compatibility/8.2.md", result.stderr)
                            self.assertIn("compatibility/section-order.json", result.stderr)

    def test_ci_allows_missing_compatibility_pair_only_for_new_minor_snapshots(self):
        job = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]["release-tooling"]
        step = step_named(job, "Check current compatibility section")
        snapshot = "8.3.0-SNAPSHOT"
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / ".github/scripts").mkdir(parents=True)
            shutil.copy2(HELPER, root / ".github/scripts")
            (root / "compatibility").mkdir()
            for version, heading, key, diagnostic in (
                (snapshot, False, False, None),
                (snapshot, True, False, "compatibility_section_order"),
                (snapshot, False, True, "compatibility_release_section"),
                (snapshot, True, True, None),
                ("8.3.1-SNAPSHOT", False, False, "compatibility_release_section"),
                ("8.3.0", False, False, "compatibility_release_section"),
                ("7.9.10-SNAPSHOT", False, False, "#1462"),
                ("7.10.100-SNAPSHOT", False, False, "#1462"),
                ("7.9.10", False, False, "#1462"),
            ):
                with self.subTest(version=version, heading=heading, key=key):
                    (root / "pom.xml").write_text(f"<project><version>{version}</version></project>")
                    order = {"8.2": ["API"]}
                    if key:
                        order["8.3"] = ["New"]
                    (root / "compatibility/section-order.json").write_text(json.dumps(order))
                    (root / "compatibility/8.2.md").write_text("# 8.2\n## API\n")
                    page = root / "compatibility/8.3.md"
                    page.unlink(missing_ok=True)
                    if heading:
                        page.write_text("# 8.3\n```md\n# 8.2\n```\n## New\n")
                    result = subprocess.run([BASH, "-ec", step["run"]], cwd=root,
                                            capture_output=True, text=True, timeout=30)
                    self.assertEqual(result.returncode, int(diagnostic is not None), result.stderr)
                    if diagnostic:
                        self.assertIn(diagnostic, result.stderr)

    def test_release_commands_refuse_unsafe_versions_before_accessing_sources_or_central(self):
        source = ["--source-checkout", ".", "--source-head", "a" * 40]
        for args in (["plan", *source], ["retain", "--dry-run", *source], ["backfill-state"]):
            with self.subTest(command=args[0]), patch.object(self.helper, "git_text", return_value="") as git, \
                    patch.object(self.helper, "central_backfill_probe") as probe, \
                    contextlib.redirect_stderr(io.StringIO()) as errors:
                status = self.helper.main([*args, "--version", "7.7.10"])
                self.assertEqual(status, 1)
                self.assertIn("#1462", errors.getvalue())
                git.assert_not_called()
                probe.assert_not_called()

    def test_release_tag_gate_matches_publication_versions_without_checkout(self):
        job = load_workflow(PUBLISH_WORKFLOW)["jobs"]["validate"]
        step = next(step for step in job["steps"] if step.get("id") == "version")
        with tempfile.TemporaryDirectory() as tmp:
            for version in (*API_LEVEL_VERSIONS, "7.07.1", "7.7.1-SNAPSHOT"):
                with self.subTest(version=version):
                    problems = self.helper.Problems()
                    self.helper.check_release_version(version, problems)
                    output = Path(tmp) / version
                    result = subprocess.run([BASH, "-ec", step["run"]], cwd=tmp, capture_output=True,
                                            text=True, env=dict(os.environ, GITHUB_REF_NAME="v" + version,
                                                               GITHUB_OUTPUT=str(output)), timeout=30)
                    if problems:
                        self.assertEqual(result.returncode, 1, result.stdout)
                        self.assertFalse(output.exists())
                        if "#1462" in str(problems.items):
                            self.assertIn("#1462", result.stdout)
                    else:
                        self.assertEqual(result.returncode, 0, result.stdout)
                        self.assertEqual(output.read_text(), f"version={version}\n")

    def test_parallel_ci_runs_all_release_suites_with_the_pinned_maven(self):
        workflow = load_workflow(WORKFLOWS / "maven-ci.yml")
        job = workflow["jobs"]["tooling-1"]
        self.assertEqual(job["needs"], "queue")
        self.assertEqual(job["if"], "${{ !cancelled() && (github.event_name != 'push' || github.ref != 'refs/heads/main' || "
                                    "needs.queue.result != 'success' || needs.queue.outputs.skip != 'true') }}")
        steps = job["steps"]
        command = "python3 -B -I .github/scripts/ci_shards.py tooling"
        suites = [i for i, step in enumerate(steps) if step.get("run") == command]
        self.assertEqual(len(suites), 1)
        self.assertIn("git status --porcelain", steps[suites[0] + 1]["run"])
        pin = step_named(job, "Set up pinned Maven for Central staging")
        self.assertLess(steps.index(pin), suites[0])
        self.assertEqual(pin["run"], "bash .github/scripts/setup-pinned-maven.sh")
        self.assertEqual(pin["if"], "steps.changes.outputs.tooling == 'true'")
        self.assertEqual(steps[suites[0]]["if"], pin["if"])
        self.assertNotIn("continue-on-error", steps[suites[0]])
        resolve = step_named(job, "Resolve release probe dependencies")
        self.assertLess(steps.index(pin), steps.index(resolve))
        self.assertLess(steps.index(step_named(job, "Cache Maven repository")), steps.index(resolve))
        self.assertLess(steps.index(resolve), suites[0])
        self.assertEqual(resolve["if"], pin["if"])
        self.assertEqual(resolve["run"], "mvn -B -ntp -Pcentral-publishing process-resources dependency:resolve-plugins")
        central = load_workflow(PUBLISH_WORKFLOW)["jobs"]["publish-central"]
        self.assertEqual(step_named(central, pin["name"])["run"], pin["run"])
        test_job = workflow["jobs"]["unit-1"]
        test_steps = test_job["steps"]
        self.assertFalse(any(s.get("name") == pin["name"] for s in test_steps))
        build = step_named(test_job, "🧪 Build & Test with Coverage")
        self.assertIn('mvn -B verify -Dtest="$classes"', build["run"])
        reports = step_named(test_job, "Check that every root project integration test ran")
        clean = step_named(test_job, "Verify checkout remains clean")
        self.assertEqual(test_steps.index(clean), test_steps.index(reports) + 1)
        self.assertIn("git status --porcelain", clean["run"])
        installer = (SCRIPTS / "setup-pinned-maven.sh").read_text(encoding="ascii")
        for value in ("MAVEN_VERSION=3.9.16", "sha512sum --check --strict", "repo1.maven.org/maven2/org/apache/maven/apache-maven", "archive.apache.org",
                      "--retry 3 --retry-all-errors --connect-timeout 30 --max-time 300", '"$GITHUB_PATH"'):
            self.assertIn(value, installer)


class PublishedSmokeWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.flow = load_workflow(WORKFLOWS / 'published-artifact-smoke.yml')
        self.job = self.flow['jobs']['smoke']

    def test_trigger_and_trust_boundary(self):
        triggers = self.flow['on']
        self.assertEqual(set(triggers), {'workflow_run', 'workflow_dispatch'})
        self.assertEqual(triggers['workflow_run'], {'workflows': ['Snapshot Publish'],
                         'types': ['completed'], 'branches': ['main']})
        inputs = triggers['workflow_dispatch']['inputs']
        self.assertEqual(set(inputs), {'version'})
        self.assertEqual(inputs['version']['required'], 'false')
        self.assertEqual(self.job['if'], "(github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main') || (github.event_name == 'workflow_run' && github.event.workflow_run.conclusion == 'success' && github.event.workflow_run.head_branch == 'main' && github.event.workflow_run.head_repository.full_name == github.repository)")

    def test_minimal_permissions_and_isolated_verify(self):
        self.assertEqual(self.flow['permissions'], {'contents': 'read'})
        self.assertNotIn('permissions', self.job)
        self.assertEqual(self.flow['concurrency']['cancel-in-progress'], 'false')
        steps = self.job['steps']
        self.assertNotIn('ref', steps[0]['with'])
        self.assertNotIn('repository', steps[0]['with'])
        self.assertNotIn('workflow_run.head_sha', str(self.flow))
        self.assertEqual(steps[0]['with']['persist-credentials'], 'false')
        self.assertNotRegex(str(self.flow), r'secrets\.|server-id|actions/cache|upload-artifact')
        self.assertFalse(any('cache' in (step.get('with') or {}) for step in steps))
        inline = '\n'.join(step.get('run', '') for step in steps)
        self.assertNotIn('${{', inline)
        self.assertNotRegex(inline, r'\binstall\b')
        build = step_named(self.job, 'Verify published dependencies')
        for token in ('mktemp -d', '$RUNNER_TEMP', '-Dmaven.repo.local=', '-U', 'examples/demo-module/pom.xml',
                      'examples/external-plugin/pom.xml',
                      '-Dultitools.version=', '-Dultitools.test.failOnSkip=true', 'verify', 'python3 -I',
                      'check_published_artifacts.py'):
            self.assertIn(token, build['run'])
        self.assertEqual(build['if'], "steps.version.outputs.test == 'true'")

    def test_consumer_uses_shared_maven_pin(self):
        pin = step_named(self.job, 'Set up consumer Maven')
        build = step_named(self.job, 'Verify published dependencies')
        self.assertEqual(pin['run'], 'bash .github/scripts/setup-pinned-maven.sh')
        self.assertEqual(pin['if'], build['if'])
        self.assertLess(self.job['steps'].index(pin), self.job['steps'].index(build))

    def test_keep_global_settings(self):
        build = step_named(self.job, 'Verify published dependencies')['run']
        self.assertIn('-s "$config/settings.xml"', build)
        self.assertNotRegex(build, r'(?:^|\s)(?:-gs|--global-settings)\b')

    def test_no_source_or_javadoc_skips(self):
        build = step_named(self.job, 'Verify published dependencies')['run']
        for option in ('-Dmaven.javadoc.skip', '-Dmaven.source.skip'):
            self.assertNotIn(option, build)

    def test_retry_only_central_rate_limits(self):
        build = step_named(self.job, 'Verify published dependencies')['run']
        error = ('[ERROR] Could not transfer artifact org.apache.maven.plugins:maven-failsafe-plugin:pom:3.6.1 '
                 'from/to central (https://repo.maven.apache.org/maven2): status code: 429, reason phrase: Too Many Requests')
        api = error.replace('org.apache.maven.plugins:maven-failsafe-plugin:pom:3.6.1',
                            'com.ultikits:UltiTools-API:jar:7.7.1')
        kit = api.replace('UltiTools-API', 'ultitools-testkit')
        both = api + '\n' + kit
        probe = """
            mvn() {
                echo "$pom" >> "$RUNNER_TEMP/events"
                attempt=$(grep -c pom.xml "$RUNNER_TEMP/events")
                if [[ "$FAILURES" == *"$attempt"* ]]; then
                    echo "$ERROR" >&2
                    return 57
                fi
            }
            sleep() {
                test "$1" -gt 0
                echo pause >> "$RUNNER_TEMP/events"
            }
            python3() { echo checked >> "$RUNNER_TEMP/events"; }
        """
        demo, external = CONSUMER_POMS
        # Number Maven invocations across both consumers, including retries.
        for message, failures, expected, status in [
                (error, '1', [demo, 'pause', demo, external, 'checked'], 0),
                (error, '2', [demo, external, 'pause', external, 'checked'], 0),
                (error, '1 3', [demo, 'pause', demo, external], 57),
                (error, '1 2', [demo, 'pause', demo], 57),
                (both, '1', [demo], 57),
                (api + '\n' + kit.replace('429, reason phrase: Too Many Requests', '503, reason phrase: Unavailable'),
                 '1', [demo], 57),
                (api + '\n[ERROR] Could not find artifact com.ultikits:ultitools-testkit:jar:7.7.1 in central',
                 '1', [demo], 57),
                (error.replace('429', '503'), '1', [demo], 57),
                (error.replace('repo.maven.apache.org', 'other.example'), '1', [demo], 57),
                ('[ERROR] Test failed: expected status code: 429', '1', [demo], 57)]:
            with self.subTest(message=message, failures=failures), tempfile.TemporaryDirectory() as tmp:
                run = subprocess.run(['bash', '-eo', 'pipefail', '-c', probe + build], capture_output=True, text=True,
                                     env=dict(os.environ, RUNNER_TEMP=tmp, VERSION='7.1.0-SNAPSHOT',
                                              FAILURES=failures, ERROR=message))
                self.assertEqual((Path(tmp) / 'events').read_text().splitlines(), expected)
                self.assertEqual(run.returncode, status, run.stderr)
                self.assertIn(message, run.stdout + run.stderr)

    def test_papermc_filter_and_source_check(self):
        build = step_named(self.job, 'Verify published dependencies')['run']
        self.assertEqual(build.rstrip().splitlines()[-1].strip(),
                         'python3 -I .github/scripts/check_published_artifacts.py "$repo" "$VERSION"')
        with tempfile.TemporaryDirectory() as tmp:
            # Observe the arguments and filter file produced by the actual shell, without downloading anything.
            probe = 'mvn() { printf "%s\\n" "---" "$@"; }; python3() { return 0; };\n'
            run = subprocess.run(['bash', '-e', '-c', probe + build], check=True, text=True, capture_output=True,
                                 env=dict(os.environ, RUNNER_TEMP=tmp, VERSION='7.1.0-SNAPSHOT'))
            prefix = '-Daether.remoteRepositoryFilter.groupId'
            _, *invocations = run.stdout.split('---\n')
            self.assertEqual(len(invocations), len(CONSUMER_POMS))
            repos, configs = set(), set()
            for pom, invocation in zip(CONSUMER_POMS, invocations):
                args = invocation.splitlines()
                self.assertEqual(args[-3:], ['-f', pom, 'verify'])
                self.assertIn('-Dultitools.version=7.1.0-SNAPSHOT', args)
                self.assertIn('-Dultitools.test.failOnSkip=true', args)
                self.assertEqual([arg for arg in args if arg.startswith(prefix + '=')], [prefix + '=true'])
                repo_arg, = [arg for arg in args if arg.startswith('-Dmaven.repo.local=')]
                config_arg, = [arg for arg in args if arg.startswith(prefix + '.basedir=')]
                repos.add(repo_arg.split('=', 1)[1])
                configs.add(config_arg.split('=', 1)[1])
            repo, = repos
            config, = configs
            self.assertEqual(Path(repo).parent, Path(tmp))
            groups = (Path(config) / 'groupId-papermc.txt').read_text().splitlines()
            self.assertCountEqual(groups, ['io.papermc.paper', 'com.mojang', 'net.md-5'])

    def test_checks_do_not_ignore_failure(self):
        self.assertNotIn('continue-on-error', self.job)
        for step in self.job['steps']:
            with self.subTest(step=step['name']):
                self.assertNotIn('continue-on-error', step)
                for line in step.get('run', '').splitlines():
                    code = re.sub(r'^\s*if\s+!?\s*\[\[.*?\]\]', '', line)
                    self.assertNotRegex(code, r'\|\||\bset\s+\+e\b|\bexit\s+0\b')

        build = step_named(self.job, 'Verify published dependencies')['run']
        with tempfile.TemporaryDirectory() as tmp:
            for maven, source in ((57, 0), (0, 58)):
                with self.subTest(maven=maven, source=source):
                    probe = 'mvn() { return %d; }; python3() { return %d; };\n' % (maven, source)
                    run = subprocess.run(['bash', '-e', '-c', probe + build], capture_output=True,
                                         env=dict(os.environ, RUNNER_TEMP=tmp, VERSION='7.1.0-SNAPSHOT'))
                    self.assertEqual(run.returncode, maven or source, run.stderr)

    def test_version_selection(self):
        step = step_named(self.job, 'Select version')
        self.assertEqual(step['env']['REQUESTED_VERSION'], '${{ inputs.version }}')
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for requested, event, pom, result in [
                    ('', 'workflow_run', '7.1.0-SNAPSHOT', True), ('', 'workflow_run', '7.1.0', False),
                    ('', 'workflow_run', '7.1.0-RC1', None), ('', 'workflow_dispatch', '7.1.0', True),
                    ('0.10.0', 'workflow_dispatch', 'bad', True), ('7.1.0-SNAPSHOT', 'workflow_dispatch', 'bad', True),
                    *[(v, 'workflow_dispatch', '7.1.0', None) for v in ('7.01.0', '00.1.2', '7.1', '7.1.0-rc', '7.1.0\n1', ';false')]]:
                with self.subTest(requested=requested, event=event, pom=pom):
                    out = root / 'output'; out.write_text('')
                    (root / 'pom.xml').write_text('<project><version>%s</version></project>' % pom)
                    run = subprocess.run(['bash', '-eo', 'pipefail', '-c', step['run']], cwd=root,
                                         env=dict(os.environ, REQUESTED_VERSION=requested, GITHUB_EVENT_NAME=event,
                                                  GITHUB_OUTPUT=str(out)), capture_output=True)
                    self.assertEqual(run.returncode == 0, result is not None, run.stderr)
                    if result is not None:
                        self.assertIn('test=' + str(result).lower(), out.read_text().splitlines())
                    if result:
                        self.assertIn('version=' + (requested or pom), out.read_text().splitlines())


class PublishedArtifactSourceTests(unittest.TestCase):
    version = '7.1.0-SNAPSHOT'
    artifacts = ('UltiTools-API', 'ultitools-testkit')

    def setUp(self):
        tmp = tempfile.TemporaryDirectory(); self.addCleanup(tmp.cleanup)
        self.repo = Path(tmp.name)

    def fixture(self, version):
        snapshot = version.endswith('-SNAPSHOT')
        source = 'central-snapshots' if snapshot else 'central'
        for number, aid in enumerate(self.artifacts, 1):
            resolved = version.replace('SNAPSHOT', '20261130.12345%d-%d' % (number, number))
            folder = self.repo / 'com/ultikits' / aid / version; folder.mkdir(parents=True)
            entries = []
            for ext in ('pom', 'jar'):
                filename = '%s-%s.%s' % (aid, resolved, ext)
                (folder / filename).write_bytes(b'artifact')
                entries.append('%s>%s=\n' % (filename, source))
            (folder / '_remote.repositories').write_text(''.join(entries))
            if snapshot:
                values = ''.join('<snapshotVersion><extension>%s</extension><value>%s</value></snapshotVersion>'
                                 % (ext, resolved) for ext in ('pom', 'jar'))
                if aid == 'UltiTools-API':
                    for classifier in ('sources', 'javadoc'):
                        values += ('<snapshotVersion><extension>jar</extension><classifier>%s</classifier>'
                                   '<value>%s</value></snapshotVersion>') % (classifier, resolved)
                (folder / 'maven-metadata-central-snapshots.xml').write_text(
                    '<metadata><groupId>com.ultikits</groupId><artifactId>%s</artifactId><version>%s</version>'
                    '<versioning><snapshotVersions>%s</snapshotVersions></versioning></metadata>' % (aid, version, values))

    def check(self, version, accepted, expected_error=None):
        run = subprocess.run([sys.executable, '-I', str(SCRIPTS / 'check_published_artifacts.py'),
                              str(self.repo), version], text=True, capture_output=True)
        self.assertEqual(run.returncode == 0, accepted, run.stdout + run.stderr)
        if not accepted:
            self.assertNotIn("can't open file", run.stderr)
        if expected_error is not None:
            self.assertEqual(run.stderr.strip(), expected_error)

    def test_refuses_snapshot_declarations(self):
        self.fixture(self.version)
        for aid in self.artifacts:
            meta = self.repo / 'com/ultikits' / aid / self.version / 'maven-metadata-central-snapshots.xml'
            original = meta.read_bytes()
            for declaration in ('<!DOCTYPE metadata>', '<!DOCTYPE metadata [<!ENTITY label "sample">]>'):
                for encoding in ('utf-8', 'utf-16'):
                    with self.subTest(artifact=aid, declaration=declaration, encoding=encoding):
                        meta.write_bytes((declaration + '\n' + original.decode('ascii')).encode(encoding))
                        self.check(self.version, False, f'{aid}: DOCTYPE and ENTITY declarations are not snapshot metadata')
            meta.write_bytes(original)

    def test_snapshot(self):
        self.fixture(self.version); self.check(self.version, True)

    def add_build(self, aid, build, source='central-snapshots', extensions=('pom', 'jar')):
        folder = self.repo / 'com/ultikits' / aid / self.version
        with (folder / '_remote.repositories').open('a') as tracking:
            for ext in extensions:
                name = '%s-%s.%s' % (aid, self.version.replace('SNAPSHOT', build), ext)
                (folder / name).write_bytes(b'artifact')
                tracking.write('%s>%s=\n' % (name, source))

    def test_snapshot_ignores_older_builds_from_the_expected_source(self):
        self.fixture(self.version)
        for aid in self.artifacts:
            self.add_build(aid, '20261129.235959-0')
        self.check(self.version, True)

    def test_snapshot_refuses_other_builds(self):
        root = self.repo
        for defect, build, source in [('older-from-proxy', '20261129.235959-0', 'papermc'),
                                      ('older-installed-locally', '20261129.235959-0', ''),
                                      ('newer-than-metadata', '20261201.000000-9', 'central-snapshots'),
                                      ('not-a-build', 'extra', 'central-snapshots')]:
            for aid in self.artifacts:
                for ext in ('pom', 'jar'):
                    with self.subTest(defect=defect, artifact=aid, extension=ext):
                        self.repo = root / defect / aid / ext
                        self.fixture(self.version)
                        self.add_build(aid, build, source, (ext,))
                        self.check(self.version, False)

    def test_snapshot_refuses_only_an_older_build(self):
        root = self.repo
        for aid in self.artifacts:
            for ext in ('pom', 'jar'):
                with self.subTest(artifact=aid, extension=ext):
                    self.repo = root / aid / ext
                    self.fixture(self.version)
                    self.add_build(aid, '20261129.235959-0')
                    tracking = self.repo / 'com/ultikits' / aid / self.version / '_remote.repositories'
                    tracking.write_text(''.join(line for line in tracking.read_text().splitlines(True)
                                                if '20261130.' not in line or '.%s>' % ext not in line))
                    self.check(self.version, False)

    def test_release(self):
        self.fixture('7.1.0'); self.check('7.1.0', True)

    def test_release_refuses_a_second_file(self):
        self.version = '7.1.0'
        self.fixture(self.version)
        folder = self.repo / 'com/ultikits/UltiTools-API/7.1.0'
        (folder / 'UltiTools-API-7.0.0.jar').write_bytes(b'artifact')
        with (folder / '_remote.repositories').open('a') as tracking:
            tracking.write('UltiTools-API-7.0.0.jar>central=\n')
        self.check(self.version, False)

    def test_refuses_wrong_or_missing_evidence(self):
        root = self.repo
        common = ('jar-proxy', 'jar-local', 'pom-proxy', 'also-proxy', 'wrong-name', 'no-tracking',
                  'no-entry', 'no-jar', 'no-artifact')
        for version, defects in [(self.version, common + ('old-timestamp', 'wrong-base', 'no-metadata', 'invalid-xml')),
                                ('7.1.0', common)]:
            for aid in self.artifacts:
                for defect in defects:
                    with self.subTest(version=version, artifact=aid, defect=defect):
                        self.repo = root / version / aid / defect
                        self.fixture(version)
                        folder = self.repo / 'com/ultikits' / aid / version
                        self.break_evidence(folder, defect)
                        self.check(version, False)

    @staticmethod
    def break_evidence(folder, defect):
        meta = folder / 'maven-metadata-central-snapshots.xml'; tracking = folder / '_remote.repositories'
        text = tracking.read_text()
        if defect in ('jar-proxy', 'jar-local', 'pom-proxy'):
            ext, source = defect.split('-'); source = 'papermc' if source == 'proxy' else ''
            tracking.write_text(re.sub(ext + r'>[^=]*=', ext + '>' + source + '=', text))
        elif defect == 'also-proxy': tracking.write_text(text + re.sub(r'>[^=]*=', '>papermc=', text))
        elif defect == 'old-timestamp': meta.write_text(meta.read_text().replace('20261130.', '20261129.'))
        elif defect == 'wrong-base': meta.write_text(meta.read_text().replace('<version>7.1.0-', '<version>7.0.0-'))
        elif defect == 'no-tracking': tracking.unlink()
        elif defect == 'no-entry': tracking.write_text(text.splitlines()[0] + '\n')
        elif defect == 'no-metadata': meta.unlink()
        elif defect == 'invalid-xml': meta.write_text('<metadata>')
        elif defect == 'no-jar': next(folder.glob('*.jar')).unlink()
        elif defect == 'wrong-name':
            jar = next(folder.glob('*.jar'))
            wrong = jar.with_suffix('.wrong.jar')
            jar.rename(wrong)
            tracking.write_text(text.replace(jar.name, wrong.name))
        elif defect == 'no-artifact': shutil.rmtree(folder)


# ------------------------------------------------------------------ workflow parsing

class WorkflowParser(object):
    """Parse the YAML subset GitHub workflow files in this repository use.

    Supported: nested block mappings, block sequences of mappings (including a sequence at the same
    indentation as its parent key), literal block scalars (``|``), plain and quoted scalars, flow sequences
    of plain scalars and full-line or trailing comments outside block scalars. Anything else raises, so the
    harness never runs a step it misread.
    """

    def __init__(self, text):
        self.lines = text.splitlines()
        self.mapping_lines = []
        self.step_lists = {}
        self.i = 0

    @staticmethod
    def indent_of(line):
        return len(line) - len(line.lstrip(" "))

    def skip(self):
        while self.i < len(self.lines):
            stripped = self.lines[self.i].strip()
            if stripped and not stripped.startswith("#"):
                return
            self.i += 1

    def parse(self):
        self.skip()
        return self.parse_map(0)

    def parse_map(self, indent):
        result = {}
        while True:
            self.skip()
            if self.i >= len(self.lines):
                return result
            line = self.lines[self.i]
            current = self.indent_of(line)
            content = line.strip()
            if current < indent or content.startswith("- "):
                return result
            if current > indent:
                raise ValueError("unexpected indentation at line %d: %r" % (self.i + 1, line))
            key, sep, rest = content.partition(":")
            key = key.rstrip()
            if len(key) >= 2 and key[0] in ("'", '"') and key[-1] == key[0]:
                key = key[1:-1]
            if not sep or not key:
                raise ValueError("not a mapping entry at line %d: %r" % (self.i + 1, line))
            self.mapping_lines.append((key, content))
            rest = rest.strip()
            self.i += 1
            if key == "steps" and re.fullmatch(r"&[a-z_]+", rest):
                if rest[1:] in self.step_lists:
                    raise ValueError("Repeated step anchor")
                value = self.parse_list(current)
                self.step_lists[rest[1:]] = value
            elif key == "steps" and re.fullmatch(r"\*[a-z_]+", rest):
                value = self.step_lists[rest[1:]]
            elif rest == "|":
                value = self.block_scalar(current)
            elif rest == "" or rest.startswith("#"):
                self.skip()
                value = None
                if self.i < len(self.lines):
                    following = self.lines[self.i]
                    following_indent = self.indent_of(following)
                    if following.strip().startswith("- ") and following_indent >= current:
                        value = self.parse_list(following_indent)
                    elif following_indent > current:
                        value = self.parse_map(following_indent)
            else:
                value = self.scalar(rest)
            if key in result:
                raise ValueError("duplicate key %r at line %d" % (key, self.i))
            result[key] = value

    def parse_list(self, indent):
        items = []
        while True:
            self.skip()
            if self.i >= len(self.lines):
                return items
            line = self.lines[self.i]
            if self.indent_of(line) != indent or not line.strip().startswith("- "):
                return items
            self.lines[self.i] = " " * (indent + 2) + line.strip()[2:]
            items.append(self.parse_map(indent + 2))

    def block_scalar(self, key_indent):
        body = []
        while self.i < len(self.lines):
            line = self.lines[self.i]
            if line.strip() and self.indent_of(line) <= key_indent:
                break
            body.append(line)
            self.i += 1
        while body and not body[-1].strip():
            body.pop()
        return textwrap.dedent("\n".join(body)) + "\n"

    @staticmethod
    def scalar(rest):
        if rest[:1] in ("'", '"'):
            quote = rest[0]
            end = rest.index(quote, 1)
            return rest[1:end]
        if " #" in rest:
            rest = rest.split(" #", 1)[0].rstrip()
        if rest.startswith("[") and rest.endswith("]"):
            return [item.strip() for item in rest[1:-1].split(",") if item.strip()]
        if rest == "{}":
            return {}
        if rest.startswith("{"):
            raise ValueError("flow mappings are not supported: %r" % rest)
        return rest


def workflow_files(directory):
    return sorted(path for path in directory.iterdir() if path.name.endswith((".yml", ".yaml")) and path.is_file())


def load_workflow(path):
    return WorkflowParser(Path(path).read_bytes().decode("utf-8")).parse()


def step_named(job, name):
    matches = [s for s in job["steps"] if s.get("name") == name]
    if len(matches) != 1:
        raise AssertionError("expected exactly one step named %r, found %d" % (name, len(matches)))
    return matches[0]


# ------------------------------------------------------------------ expressions

EXPRESSION = re.compile(r"\$\{\{\s*(.*?)\s*\}\}")
COMPARISON = re.compile(r"^([A-Za-z_][A-Za-z0-9_.-]*)\s*(==|!=)\s*'([^']*)'$")
PATH_EXPR = re.compile(r"^[A-Za-z_][A-Za-z0-9_.-]*$")


class UnsupportedExpression(Exception):
    pass


def lookup(path, context):
    node = context
    for part in path.split("."):
        if not isinstance(node, dict):
            raise UnsupportedExpression("cannot resolve %r" % path)
        node = node.get(part, "")
    if isinstance(node, dict):
        raise UnsupportedExpression("%r resolves to a mapping" % path)
    return "" if node is None else str(node)


def split_expression(expression, operator):
    """Split only at top-level operators, not inside parentheses or quoted literals."""
    parts, start, depth, quoted = [], 0, 0, False
    for index, char in enumerate(expression):
        if char == "'":
            quoted = not quoted
        elif not quoted:
            if char == "(":
                depth += 1
            elif char == ")":
                depth -= 1
            elif depth == 0 and expression.startswith(operator, index):
                parts.append(expression[start:index])
                start = index + len(operator)
        if depth < 0:
            raise UnsupportedExpression("unbalanced parentheses in %r" % expression)
    if depth or quoted:
        raise UnsupportedExpression("unbalanced expression %r" % expression)
    return parts + [expression[start:]]


def evaluate(expression, context):
    expression = expression.strip()
    # GitHub evaluates && before || and short-circuits both operators.
    parts = split_expression(expression, " || ")
    if len(parts) > 1:
        return any(evaluate(part, context) for part in parts)
    parts = split_expression(expression, " && ")
    if len(parts) > 1:
        return all(evaluate(part, context) for part in parts)
    if expression.startswith("(") and expression.endswith(")"):
        return evaluate(expression[1:-1], context)
    if expression == "always()":
        return True
    if expression == "!cancelled()":
        return not context.get("cancelled", False)
    path_comparison = re.fullmatch(r"([A-Za-z_][A-Za-z0-9_.-]*)\s*(==|!=)\s*([A-Za-z_][A-Za-z0-9_.-]*)", expression)
    if path_comparison:
        equal = lookup(path_comparison.group(1), context) == lookup(path_comparison.group(3), context)
        return equal if path_comparison.group(2) == "==" else not equal
    match = COMPARISON.match(expression)
    if match:
        left = lookup(match.group(1), context)
        equal = left == match.group(3)
        return equal if match.group(2) == "==" else not equal
    if PATH_EXPR.match(expression):
        return lookup(expression, context)
    raise UnsupportedExpression("unsupported expression %r" % expression)


def substitute(value, context):
    return EXPRESSION.sub(lambda m: str(evaluate(m.group(1), context)), str(value))


def condition_holds(condition, context):
    if condition is None:
        return True
    text = str(condition).strip()
    whole = EXPRESSION.fullmatch(text)
    if whole:
        text = whole.group(1)
    result = evaluate(text, context)
    if not isinstance(result, bool):
        raise UnsupportedExpression("condition %r is not a comparison" % condition)
    return result


# ------------------------------------------------------------------ job runner

class JobResult(object):
    def __init__(self):
        self.status = "success"
        self.steps = []          # (name, outcome, returncode)
        self.outputs = {}        # step id -> outputs
        self.step_context = {}
        self.log = ""

    def outcome(self, name):
        for step_name, outcome, _ in self.steps:
            if step_name == name:
                return outcome
        return None


def parse_output_file(path):
    outputs = {}
    if not path.exists():
        return outputs
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line:
            key, _, value = line.partition("=")
            outputs[key] = value
    return outputs


def simulate_uses(step, uses_handler):
    if uses_handler is not None:
        return uses_handler(step)
    elif str(step["uses"]).split("@")[0] not in ("actions/checkout", "actions/setup-java"):
        raise UnsupportedExpression("no simulation for %r" % step["uses"])


def run_shell_step(step, name, index, workspace, base_env, context, runner_temp, path_file):
    script = step.get("run")
    if script is None:
        raise UnsupportedExpression("step %r has neither run nor uses" % name)
    if "${{" in script:
        raise AssertionError("step %r expands ${{ }} inside its run block; pass values through env" % name)
    env = dict(base_env)
    env["GITHUB_PATH"] = str(path_file)
    if path_file.exists():
        env["PATH"] = os.pathsep.join(reversed(path_file.read_text().splitlines())) + os.pathsep + env["PATH"]
    for key, value in (step.get("env") or {}).items():
        env[key] = substitute(value, context)
    output_file = runner_temp / ("output-%d" % index)
    if output_file.exists():
        output_file.unlink()
    env["GITHUB_OUTPUT"] = str(output_file)
    env["GITHUB_STEP_SUMMARY"] = str(runner_temp / "step-summary.md")
    script_file = runner_temp / ("step-%d.sh" % index)
    script_file.write_text(script, encoding="utf-8")
    proc = subprocess.run([BASH, "--noprofile", "--norc", "-eo", "pipefail", str(script_file)],
                          cwd=str(workspace), env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          timeout=600)
    return proc, parse_output_file(output_file)


def record_shell_step(result, context, step, name, proc, outputs):
    text = proc.stdout.decode("utf-8", "replace")
    result.log += "--- step: %s (exit %d)\n%s" % (name, proc.returncode, text)
    if step.get("id"):
        context["steps"][step["id"]] = {"outputs": outputs}
        result.outputs[step["id"]] = outputs
    if proc.returncode == 0:
        result.steps.append((name, "success", 0))
    elif str(step.get("continue-on-error", "")).lower() == "true":
        result.steps.append((name, "failure-continued", proc.returncode))
    else:
        result.steps.append((name, "failure", proc.returncode))
        result.status = "failure"


def run_job(job, workspace, base_env, context, runner_temp, uses_handler=None):
    """Run a job's steps in order the way the Actions runner does; return a JobResult."""
    result = JobResult()
    base_env = dict(base_env)  # Action exports belong to this job, never the next runner.
    path_file = runner_temp / "github-path"
    context = dict(context)
    context["steps"] = {}
    result.step_context = context["steps"]
    if not condition_holds(job.get("if"), context):
        result.status = "skipped"
        return result
    for index, step in enumerate(job["steps"]):
        name = step.get("name") or step.get("uses") or "step-%d" % index
        if result.status == "failure":
            result.steps.append((name, "skipped", None))
            continue
        if not condition_holds(step.get("if"), context):
            result.steps.append((name, "skipped", None))
            continue
        if "uses" in step:
            base_env.update(simulate_uses(step, uses_handler) or {})
            result.steps.append((name, "success", 0))
            continue
        proc, outputs = run_shell_step(step, name, index, workspace, base_env, context, runner_temp, path_file)
        record_shell_step(result, context, step, name, proc, outputs)
    return result


def job_outputs(job, result):
    """Resolve a job's declared outputs from the step outputs of its run."""
    context = {"steps": result.step_context}
    return dict((key, substitute(value, context)) for key, value in (job.get("outputs") or {}).items())


def make_executable(path, text):
    path.write_text(text.replace("{python}", sys.executable), encoding="utf-8")
    path.chmod(path.stat().st_mode | stat.S_IXUSR)


def read_log(path):
    if not path.exists():
        return []
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


# ------------------------------------------------------------------ snapshot workflow

FAKE_MVN_SNAPSHOT = r'''#!{python} -I
import json, os, sys
argv = sys.argv[1:]
entry = {"tool": "mvn", "argv": argv,
         "credentials": {k: bool(os.environ.get(k)) for k in ("SONATYPE_USERNAME", "SONATYPE_PASSWORD")}}
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
    fh.write(json.dumps(entry) + "\n")
if "help:evaluate" in argv:
    if os.environ.get("FAKE_EVAL_FAIL") == "1":
        sys.stderr.write("fake mvn: could not evaluate the project version\n")
        sys.exit(1)
    variable = "FAKE_TESTKIT_VERSION" if "-f" in argv else "FAKE_PROJECT_VERSION"
    sys.stdout.write(os.environ.get(variable, ""))
    sys.exit(0)
if "deploy" in argv:
    sys.exit(0)
sys.stderr.write("fake mvn: unexpected invocation %r\n" % argv)
sys.exit(96)
'''


def fixture_git_env(home):
    """Use a private identity/configuration, as ReleaseFixture.git does, not the contributor's Git state."""
    return {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(home),
            "GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": os.devnull,
            "GIT_AUTHOR_NAME": "Fixture", "GIT_AUTHOR_EMAIL": "fixture@example.invalid",
            "GIT_COMMITTER_NAME": "Fixture", "GIT_COMMITTER_EMAIL": "fixture@example.invalid"}


def fixture_git(checkout, home, *args):
    assert REAL_GIT is not None, "range fixtures require Git"
    process = subprocess.run([REAL_GIT, "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false",
                              "-c", "core.hooksPath=/dev/null", "-C", str(checkout), *args],
                             env=fixture_git_env(home), capture_output=True, text=True)
    if process.returncode != 0:
        raise AssertionError("fixture git %s failed: %s" % (args, process.stderr))
    return process.stdout.strip()


SNAPSHOT_DEPLOYS = {
    "Deploy snapshot to Central": ["-B", CENTRAL_PROFILE_ARG, "deploy", "-DskipTests"],
    "Deploy test kit snapshot to Central": ["-B", "-f", "testkit/pom.xml", "deploy", "-DskipTests"],
}


class SnapshotFixture(object):
    def __init__(self, root):
        self.root = Path(root)
        for name in ("bin", "workspace", "runner", "home"):
            (self.root / name).mkdir()
        self.log = self.root / "fake-log.jsonl"
        make_executable(self.root / "bin" / "mvn", FAKE_MVN_SNAPSHOT)
        workspace = self.root / "workspace"
        scripts = workspace / ".github" / "scripts"
        scripts.mkdir(parents=True)
        for name in ("ci_changed_paths.py", "check-testkit-version.sh", "release_artifacts.py"):
            shutil.copy2(SCRIPTS / name, scripts / name)
        for path in ("testkit/pom.xml", "src/main/resources/ultitools-libraries.txt", *CONSUMER_POMS):
            (workspace / path).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(REPO_ROOT / path, workspace / path)
        self.git("init", "-q")
        self.git("commit", "--allow-empty", "-qm", "base")
        before = self.git("rev-parse", "HEAD")
        (workspace / "pom.xml").write_text("fixture product change")
        self.git("add", "pom.xml")
        self.git("commit", "-qm", "product")
        self.head = self.git("rev-parse", "HEAD")
        self.event = self.root / "event.json"
        self.event.write_text(json.dumps({"before": before}))

    def git(self, *args):
        return fixture_git(self.root / "workspace", self.root / "home", *args)

    def env(self, version, eval_fail=False, testkit_version=None):
        testkit_version = version if testkit_version is None else testkit_version
        # The preflight reads the real POM shape, while Maven is stubbed independently.
        for path, fixture_version in (("pom.xml", version), ("testkit/pom.xml", testkit_version)):
            model = parse_local_pom((REPO_ROOT / path).read_bytes())
            model.find("m:version", POM_NS).text = fixture_version
            (self.root / "workspace" / path).write_bytes(element_tree.tostring(model, encoding="utf-8"))
        for path in CONSUMER_POMS:
            self.align_example(self.root / "workspace" / path, version)
        env = fixture_git_env(self.root / "home")
        env.update({"PATH": "%s:%s" % (self.root / "bin", os.environ.get("PATH", "/usr/bin:/bin")),
               "HOME": str(self.root / "home"), "FAKE_LOG": str(self.log), "FAKE_PROJECT_VERSION": version,
               "FAKE_TESTKIT_VERSION": testkit_version, "RUNNER_TEMP": str(self.root / "runner"), "GITHUB_WORKSPACE": str(self.root / "workspace"),
               "GITHUB_EVENT_NAME": "push", "GITHUB_REF": "refs/heads/main", "LANG": "C.UTF-8",
               "GITHUB_EVENT_PATH": str(self.event), "GITHUB_SHA": self.head})
        if eval_fail:
            env["FAKE_EVAL_FAIL"] = "1"
        return env

    @staticmethod
    def align_example(path, version):
        example = parse_local_pom(path.read_bytes())
        example.find("m:properties/m:ultitools.version", POM_NS).text = version
        repos = example.find("m:repositories", POM_NS)
        if repos is not None:
            for repo in repos.findall("m:repository[m:id='central-snapshots']", POM_NS):
                repos.remove(repo)
        if version.endswith("-SNAPSHOT"):
            if repos is None:
                repos = element_tree.SubElement(example, f'{{{POM_NS["m"]}}}repositories')
            repos.append(element_tree.fromstring(
                f'<repository xmlns="{POM_NS["m"]}">'
                '<id>central-snapshots</id><url>https://central.sonatype.com/repository/maven-snapshots/</url>'
                '<releases><enabled>false</enabled></releases>'
                '</repository>'
            ))
        path.write_bytes(element_tree.tostring(example, encoding="utf-8"))

    def context(self):
        return {"secrets": {"SONATYPE_USERNAME": "fixture-user", "SONATYPE_PASSWORD": "fixture-password"},
                "github": {"ref": "refs/heads/main", "event_name": "push"}, "vars": {}}

    @staticmethod
    def simulate_uses(step):
        if not step["uses"].startswith("actions/cache@"):
            return simulate_uses(step, None)

    def run(self, version, eval_fail=False, testkit_version=None):
        workflow = load_workflow(SNAPSHOT_WORKFLOW)
        job = workflow["jobs"]["snapshot-publish"]
        return run_job(job, self.root / "workspace", self.env(version, eval_fail, testkit_version), self.context(),
                       self.root / "runner", uses_handler=self.simulate_uses)

    def deploy_calls(self):
        return [e for e in read_log(self.log) if e["tool"] == "mvn" and "deploy" in e["argv"]]


class SnapshotPublishTests(unittest.TestCase):
    """A formal version on main is a successful non-publication; only a SNAPSHOT reaches the deploy."""

    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="snapshot-wf-")
        self.fixture = SnapshotFixture(self.tmp)

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def test_harness_reads_the_real_workflow_and_shadows_maven(self):
        workflow = load_workflow(SNAPSHOT_WORKFLOW)
        job = workflow["jobs"]["snapshot-publish"]
        self.assertGreaterEqual(len(job["steps"]), 3)
        raw = SNAPSHOT_WORKFLOW.read_bytes().decode("utf-8").replace("\r\n", "\n")
        for name in SNAPSHOT_DEPLOYS:
            for line in step_named(job, name)["run"].strip().splitlines():
                self.assertIn(line.strip(), raw)
        resolved = subprocess.run([BASH, "-c", "command -v mvn"], env=self.fixture.env("1.0.0-SNAPSHOT"),
                                  stdout=subprocess.PIPE).stdout.decode().strip()
        self.assertEqual(resolved, str(Path(self.tmp) / "bin" / "mvn"))

    def test_snapshot_fixture_adds_repository_to_demo_without_repositories(self):
        path = self.fixture.root / "workspace/examples/demo-module/pom.xml"
        demo = parse_local_pom(path.read_bytes())
        for repos in demo.findall("m:repositories", POM_NS):
            demo.remove(repos)
        path.write_bytes(element_tree.tostring(demo))

        self.fixture.env("1.0.0-SNAPSHOT")
        repo = parse_local_pom(path.read_bytes()).find(
            "m:repositories/m:repository[m:id='central-snapshots']", POM_NS)
        self.assertIsNotNone(repo)
        self.assertEqual(repo.findtext("m:releases/m:enabled", namespaces=POM_NS), "false")
        self.assertIsNone(repo.find("m:snapshots", POM_NS))

    def test_snapshot_version_selects_the_deploy(self):
        result = self.fixture.run("6.3.1-SNAPSHOT")
        self.assertEqual(result.status, "success", result.log)
        calls = self.fixture.deploy_calls()
        self.assertEqual([call["argv"] for call in calls], list(SNAPSHOT_DEPLOYS.values()), result.log)
        for deploy, call in zip(SNAPSHOT_DEPLOYS, calls):
            self.assertEqual(result.outcome(deploy), "success", result.log)
            self.assertEqual(call["credentials"], {"SONATYPE_USERNAME": True, "SONATYPE_PASSWORD": True})
        self.assertEqual(read_log(self.fixture.log)[0]["credentials"],
                         {"SONATYPE_USERNAME": False, "SONATYPE_PASSWORD": False})

    def test_default_simulator_rejects_the_snapshot_cache(self):
        job = load_workflow(SNAPSHOT_WORKFLOW)["jobs"]["snapshot-publish"]
        with self.assertRaises(UnsupportedExpression):
            simulate_uses(step_named(job, "Cache Maven repository"), None)

    def test_formal_version_is_a_successful_nonpublication(self):
        result = self.fixture.run("6.3.0")
        self.assertEqual(result.status, "success", result.log)
        self.assertEqual(self.fixture.deploy_calls(), [], result.log)
        for deploy in SNAPSHOT_DEPLOYS:
            self.assertEqual(result.outcome(deploy), "skipped", result.log)
        self.assertRegex(result.log, r"::notice::.*6\.3\.0.*no(thing)? .*publish", result.log)

    def test_docs_only_push_does_not_even_evaluate_the_version(self):
        workspace = self.fixture.root / "workspace"
        before = self.fixture.head
        (workspace / "README.md").write_text("docs only")
        self.fixture.git("add", "README.md")
        self.fixture.git("commit", "-qm", "docs")
        self.fixture.head = self.fixture.git("rev-parse", "HEAD")
        self.fixture.event.write_text(json.dumps({"before": before}))
        result = self.fixture.run("6.3.1-SNAPSHOT")
        self.assertEqual(result.status, "success", result.log)
        self.assertEqual(read_log(self.fixture.log), [])
        self.assertEqual(result.outcome("Classify the project version"), "skipped")

    def test_manual_dispatch_publishes_only_from_main(self):
        job = load_workflow(SNAPSHOT_WORKFLOW)["jobs"]["snapshot-publish"]
        cases = (("refs/heads/feature", "6.3.1-SNAPSHOT", "skipped", []),
                 ("refs/heads/main", "6.3.0", "success", []),
                 ("refs/heads/main", "6.3.1-SNAPSHOT", "success", list(SNAPSHOT_DEPLOYS.values())))
        for ref, version, status, deploys in cases:
            with self.subTest(ref=ref, version=version):
                self.fixture.log.unlink(missing_ok=True)
                context = self.fixture.context()
                context["github"].update(ref=ref, event_name="workflow_dispatch")
                env = self.fixture.env(version)
                env.update(GITHUB_REF=ref, GITHUB_EVENT_NAME="workflow_dispatch")
                result = run_job(job, self.fixture.root / "workspace", env, context, self.fixture.root / "runner",
                                 uses_handler=self.fixture.simulate_uses)
                self.assertEqual(result.status, status, result.log)
                self.assertEqual([call["argv"] for call in self.fixture.deploy_calls()], deploys, result.log)

    def test_testkit_version_drift_blocks_both_deploys(self):
        for testkit_version in ("6.3.1", "6.3.2-SNAPSHOT"):
            with self.subTest(testkit_version=testkit_version):
                self.fixture.log.unlink(missing_ok=True)
                result = self.fixture.run("6.3.1-SNAPSHOT", testkit_version=testkit_version)
                self.assertEqual(result.status, "failure", result.log)
                self.assertIn("testkit project version", result.log)
                self.assertEqual(self.fixture.deploy_calls(), [], result.log)

    def test_external_example_version_drift_is_rejected(self):
        workspace = self.fixture.root / "workspace"
        env = self.fixture.env("6.3.1-SNAPSHOT")
        path = workspace / "examples/external-plugin/pom.xml"
        example = parse_local_pom(path.read_bytes())
        example.find("m:properties/m:ultitools.version", POM_NS).text = "6.3.2-SNAPSHOT"
        path.write_bytes(element_tree.tostring(example, encoding="utf-8"))
        result = subprocess.run([BASH, ".github/scripts/check-testkit-version.sh"], cwd=workspace,
                                env=env, capture_output=True, text=True)
        self.assertEqual(result.returncode, 1, result.stdout + result.stderr)
        self.assertIn("examples/external-plugin/pom.xml ultitools.version must match framework", result.stderr)

    def test_malformed_or_empty_version_fails_without_deploy(self):
        for version in ("", "6.3", "6.3.0-RC1", "v6.3.0", "06.3.0", " 6.3.0", "6.3.0\n6.3.1",
                        "x-SNAPSHOT", "6.3-SNAPSHOT"):
            with self.subTest(version=version):
                if self.fixture.log.exists():
                    self.fixture.log.unlink()
                result = self.fixture.run(version)
                self.assertEqual(result.status, "failure", result.log)
                self.assertEqual(self.fixture.deploy_calls(), [], result.log)

    def test_snapshot_api_level_boundaries(self):
        for version, allowed in (("7.9.10", False), ("7.10.100", False), ("10.0.0", False),
                                 ("7.7.9", True), ("7.10.0", True), ("8.2.10", True)):
            with self.subTest(version=version):
                self.fixture.log.unlink(missing_ok=True)
                result = self.fixture.run(version + "-SNAPSHOT")
                if allowed:
                    self.assertEqual(result.status, "success", result.log)
                    self.assertEqual(len(self.fixture.deploy_calls()), 2)
                else:
                    self.assertEqual(result.status, "failure", result.log)
                    self.assertEqual(result.outcome("Classify the project version"), "failure")
                    self.assertIn("#1462", result.log)
                    self.assertIn("::error::", result.log)
                    self.assertEqual(self.fixture.deploy_calls(), [])

    def test_unevaluable_version_fails_without_deploy(self):
        result = self.fixture.run("6.3.1-SNAPSHOT", eval_fail=True)
        self.assertEqual(result.status, "failure", result.log)
        self.assertEqual(self.fixture.deploy_calls(), [], result.log)

    def test_deploy_steps_keep_their_own_snapshot_guards(self):
        # With the step conditions removed, each deploy must reject its own bad version even
        # when the other project's version is a valid SNAPSHOT.
        job = load_workflow(SNAPSHOT_WORKFLOW)["jobs"]["snapshot-publish"]
        valid = "6.3.1-SNAPSHOT"
        for name, argv in SNAPSHOT_DEPLOYS.items():
            deploy = dict(step_named(job, name))
            deploy.pop("if", None)
            for version in ("6.3.0", "", "x-SNAPSHOT", "7.7.10-SNAPSHOT", "7.10.100-SNAPSHOT"):
                with self.subTest(deploy=name, version=version):
                    self.fixture.log.unlink(missing_ok=True)
                    env = (self.fixture.env(valid, testkit_version=version) if "-f" in argv
                           else self.fixture.env(version, testkit_version=valid))
                    result = run_job({"steps": [deploy]}, Path(self.tmp) / "workspace", env,
                                     self.fixture.context(), Path(self.tmp) / "runner")
                    self.assertEqual(result.status, "failure", result.log)
                    self.assertIn("::error::", result.log)
                    self.assertIn("publishes snapshots only", result.log)
                    self.assertEqual(self.fixture.deploy_calls(), [], result.log)

    def test_credentials_reach_only_the_conditioned_deploy_steps(self):
        job = load_workflow(SNAPSHOT_WORKFLOW)["jobs"]["snapshot-publish"]
        holders = [s.get("name") for s in job["steps"]
                   if any("secrets." in str(v) for v in (s.get("env") or {}).values())
                   or "secrets." in str(s.get("with") or "")]
        self.assertEqual(holders, list(SNAPSHOT_DEPLOYS))
        self.assertNotIn("secrets.", json.dumps({k: v for k, v in job.items() if k != "steps"}))
        for name in SNAPSHOT_DEPLOYS:
            deploy = step_named(job, name)
            self.assertEqual(str(deploy.get("if", "")).replace(" ", ""),
                             "steps.changes.outputs.product=='true'&&steps.version.outputs.kind=='snapshot'")
            self.assertEqual(deploy["env"], {"SONATYPE_USERNAME": "${{ secrets.SONATYPE_USERNAME }}",
                                             "SONATYPE_PASSWORD": "${{ secrets.SONATYPE_PASSWORD }}"})
        classify = [s for s in job["steps"] if s.get("id") == "version"]
        self.assertEqual(len(classify), 1)
        self.assertNotIn("secrets.", json.dumps(classify[0]))


# ------------------------------------------------------------------ retained release fixture

def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha256_file(path):
    return sha256_bytes(Path(path).read_bytes())


def digests(folder):
    """Name -> SHA-256 of every entry in a directory (a link or subdirectory is recorded as such)."""
    result = {}
    for name in sorted(os.listdir(str(folder))):
        path = Path(folder) / name
        if path.is_symlink():
            result[name] = "link"
        elif path.is_dir():
            result[name] = "dir"
        else:
            result[name] = sha256_file(path)
    return result


def local_repository():
    """The local Maven repository holding the installed plugin. settings.xml is never read."""
    override = os.environ.get("MAVEN_REPO_LOCAL")
    return Path(override) if override else Path.home() / ".m2" / "repository"


def maven_home():
    if not REAL_MVN:
        return None
    home = Path(os.path.realpath(REAL_MVN)).parent.parent
    if not list((home / "lib").glob("maven-core*.jar")) or not list((home / "boot").glob("plexus-classworlds*.jar")):
        return None
    return home


def plugin_file(extension):
    group, artifact, version = PLUGIN_COORDS
    return local_repository().joinpath(*group.split(".")) / artifact / version / ("%s-%s.%s" % (
        artifact, version, extension))


POM_NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def repository_file(group, artifact, version, extension):
    return local_repository().joinpath(*group.split(".")) / artifact / version / ("%s-%s.%s" % (
        artifact, version, extension))


def parse_local_pom(data):
    """Read local Maven metadata, refusing DTD and entity declarations before parsing."""
    if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
        raise ValueError("a local POM must not declare DTDs or entities")
    # Parses trusted local Maven POMs and test fixtures, never untrusted XML.
    parser = element_tree.XMLParser()  # nosemgrep
    parser.feed(data)
    return parser.close()


def pom_model(group, artifact, version, depth=0):
    """(properties, dependencies) of a POM in the local repository, with parent properties merged."""
    path = repository_file(group, artifact, version, "pom")
    if depth > 6 or not path.is_file():
        return {}, []
    root = parse_local_pom(path.read_bytes())
    properties = {}
    parent = root.find("m:parent", POM_NS)
    if parent is not None:
        properties.update(pom_model(parent.findtext("m:groupId", "", POM_NS).strip(),
                                    parent.findtext("m:artifactId", "", POM_NS).strip(),
                                    parent.findtext("m:version", "", POM_NS).strip(), depth + 1)[0])
    project_version = (root.findtext("m:version", "", POM_NS) or version).strip()
    properties.update({"project.version": project_version, "project.parent.version": version})
    declared = root.find("m:properties", POM_NS)
    for node in (list(declared) if declared is not None else []):
        properties[node.tag.split("}", 1)[-1]] = (node.text or "").strip()
    return properties, root.findall("m:dependencies/m:dependency", POM_NS)


def expand(value, properties):
    for _ in range(10):
        match = re.search(r"\$\{([^}]+)\}", value)
        if not match or match.group(1) not in properties:
            break
        value = value.replace(match.group(0), properties[match.group(1)])
    return value


def plugin_runtime_jars():
    """The plugin JAR plus its compile/runtime dependencies two levels deep, as far as the local repository
    holds them. Maven itself puts the plugin's whole runtime closure into the plugin realm; the probe only
    approximates that closure for its classpath and fails loudly if a class it needs is absent."""
    jars, seen = [plugin_file("jar")], set()
    frontier = [PLUGIN_COORDS]
    for _ in range(2):
        following = []
        for group, artifact, version in frontier:
            properties, dependencies = pom_model(group, artifact, version)
            for dep in dependencies:
                scope = (dep.findtext("m:scope", "", POM_NS) or "compile").strip()
                if scope not in ("compile", "runtime") or (dep.findtext("m:optional", "", POM_NS) or "").strip() == "true":
                    continue
                coords = (expand(dep.findtext("m:groupId", "", POM_NS).strip(), properties),
                          expand(dep.findtext("m:artifactId", "", POM_NS).strip(), properties),
                          expand((dep.findtext("m:version", "", POM_NS) or "").strip(), properties))
                if not coords[2] or "$" in "".join(coords) or coords[:2] in seen:
                    continue
                seen.add(coords[:2])
                jar = repository_file(coords[0], coords[1], coords[2], "jar")
                if jar.is_file():
                    jars.append(jar)
                    following.append(coords)
        frontier = following
    return jars


def blocked_reason():
    """Why the actual-plugin probe cannot run here, or None. A blocked probe fails; it is never skipped."""
    if maven_home() is None:
        return "BLOCKED: no Maven distribution with lib/maven-core*.jar and boot/plexus-classworlds*.jar on PATH"
    if not plugin_file("jar").is_file() or not plugin_file("pom").is_file():
        return "BLOCKED: %s:%s:%s is not in the local repository %s" % (PLUGIN_COORDS + (local_repository(),))
    if not shutil.which("javac"):
        return "BLOCKED: no javac on PATH"
    if not REAL_GPG:
        return "BLOCKED: no gpg on PATH"
    return None


def fixture_pom_bytes():
    """The real source POM, committed separately from the publication fixture."""
    raw = (REPO_ROOT / "pom.xml").read_bytes()
    pom, count = re.subn(rb"<version>[^<]+</version>", ("<version>%s</version>" % VERSION).encode(), raw, count=1)
    if count != 1:
        raise AssertionError("pom.xml has no project version to pin")
    return pom


_REAL_FLATTENED = {}


def real_flattened_pom_bytes(project="pom.xml", source=None):
    """The publication POM the real build makes: flatten-maven-plugin, as pom.xml configures it, run offline on
    this tree's pom.xml at the fixture version. Cached per process; a run that cannot flatten fails, never skips."""
    cache_key = (project, sha256_bytes(source) if source is not None else None)
    if cache_key not in _REAL_FLATTENED:
        work = Path(tempfile.mkdtemp(prefix="real-flatten-"))
        try:
            (work / "pom.xml").write_bytes(fixture_pom_bytes() if source is None else source)
            env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(Path.home()), "LANG": "C.UTF-8"}
            if os.environ.get("JAVA_HOME"):
                env["JAVA_HOME"] = os.environ["JAVA_HOME"]
            proc = run_maven_respecting_gate([REAL_MVN or "mvn", "-o", "-B", "-q", CENTRAL_PROFILE_ARG,
                                              "-Dmaven.repo.local=%s" % local_repository(),
                                              "org.codehaus.mojo:flatten-maven-plugin:flatten"], env, work)
            flattened = work / ".flattened-pom.xml"
            if proc.returncode != 0 or not flattened.is_file():
                raise AssertionError("BLOCKED: the real flatten-maven-plugin did not run offline:\n"
                                     + proc.stdout.decode("utf-8", "replace")[-2000:])
            _REAL_FLATTENED[cache_key] = flattened.read_bytes()
        finally:
            shutil.rmtree(str(work), ignore_errors=True)
    return _REAL_FLATTENED[cache_key]


def zip_bytes(entries):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, data in entries:
            archive.writestr(zipfile.ZipInfo(name, date_time=(2026, 10, 19, 0, 0, 0)), data)
    return buffer.getvalue()


PLUGIN_YML = ("name: UltiTools\nversion: '%s'\nmain: com.ultikits.ultitools.UltiTools\napi-version: '26.3'\n"
              % VERSION).encode()

PRODUCT_FILES = (".github/scripts/release_artifacts.py", ".github/scripts/hangar_upload.py",
                 "examples/demo-module/pom.xml", ".github/scripts/central_portal.py",
                 ".github/scripts/check-gpg-expiry.sh",
                 ".github/scripts/setup-pinned-maven.sh", ".github/scripts/download-release-artifacts.sh",
                 ".github/scripts/maven/RetainedArtifactsParticipant.java", ".github/scripts/maven/components.xml")


def gpg(home, *args):
    proc = subprocess.run([REAL_GPG, "--homedir", str(home), "--batch", "--no-tty"] + list(args),
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if proc.returncode != 0:
        raise AssertionError("gpg %s failed: %s" % (args[:2], proc.stderr.decode("utf-8", "replace")))
    return proc.stdout


def make_key(home, uid, expired=False):
    Path(home).mkdir(mode=0o700, parents=True, exist_ok=True)
    extra = ["--faked-system-time", "20200101T000000!"] if expired else []
    gpg(home, *(extra + ["--passphrase", "", "--pinentry-mode", "loopback", "--quick-gen-key", uid, "ed25519",
                         "sign", "1d" if expired else "1y"]))


def sign(home, path, uid=None, armor=True, output=None):
    args = ["--pinentry-mode", "loopback", "--passphrase", "", "--detach-sign", "--output",
            str(output or (str(path) + ".asc"))]
    if armor:
        args.insert(0, "--armor")
    if uid:
        args += ["--local-user", uid]
    gpg(home, *(args + [str(path)]))


def kill_agent(home):
    if shutil.which("gpgconf"):
        subprocess.run(["gpgconf", "--homedir", str(home), "--kill", "all"], stdout=subprocess.DEVNULL,
                       stderr=subprocess.DEVNULL)


def flip_byte(path, offset=None):
    """Change one byte without changing the size."""
    data = bytearray(Path(path).read_bytes())
    if offset is None:
        offset = len(data) // 2
    data[offset] = (data[offset] + 1) % 256
    os.chmod(str(path), 0o644)
    Path(path).write_bytes(bytes(data))


def flip_pom_comment(path):
    """Change one letter inside the first XML comment (or, in a comment-free flattened POM, inside the
    description), so the POM still parses and keeps its shape but its bytes differ."""
    data = bytearray(Path(path).read_bytes())
    if b"<!--" in data:
        start = data.index(b"<!--") + 4
        end = data.index(b"-->", start)
    else:
        start = data.index(b"<description>") + len(b"<description>")
        end = data.index(b"</description>", start)
    for offset in range(start, end):
        if chr(data[offset]).isalpha():
            data[offset] = ord("Q") if data[offset] != ord("Q") else ord("Z")
            os.chmod(str(path), 0o644)
            Path(path).write_bytes(bytes(data))
            return
    raise AssertionError("the POM has no letter to change")


class ReleaseFixture(object):
    """A framework checkout at an accepted head, two retained manifests written by the real helper's
    ``retain`` and a throwaway signing key in a temporary GNUPGHOME."""

    SIGNER = "UltiTools Fixture Signing <signing@example.invalid>"
    OTHER = "Unrelated Fixture Key <other@example.invalid>"

    def __init__(self, root):
        self.root = Path(root)
        self.checkout = self.root / "checkout"
        self.retained = self.root / "retained"
        self.gnupg = self.root / "gnupg"
        self.home = self.root / "home"
        for path in (self.checkout, self.home):
            path.mkdir(parents=True)
        self.git("init", "-q", "-b", "main")
        self.git("remote", "add", "origin", "https://github.com/UltiKits/UltiTools-Reborn.git")
        (self.checkout / "README.md").write_text("fixture\n", encoding="utf-8")
        self.git("add", "README.md")
        self.git("commit", "-q", "-m", "base")
        self.git("tag", "v" + PRIOR)
        self.base_head = self.git("rev-parse", "HEAD")
        (self.checkout / ".gitignore").write_text("target/\n.flattened-pom.xml\n", encoding="utf-8")
        (self.checkout / "pom.xml").write_bytes(fixture_pom_bytes())
        kit = self.checkout / "testkit"
        kit.mkdir()
        kit_pom = (REPO_ROOT / "testkit/pom.xml").read_bytes()
        (kit / "pom.xml").write_bytes(re.sub(rb"<version>[^<]+</version>",
                                                   ("<version>%s</version>" % VERSION).encode(), kit_pom, count=1))
        # The workflow runs scripts from its checkout. A product file that does not exist yet is copied as
        # missing, so the run itself fails instead of the fixture.
        for relative in PRODUCT_FILES:
            source = REPO_ROOT / relative
            if source.is_file():
                target = self.checkout / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(str(source), str(target))
        self.git("add", "-A")
        self.git("commit", "-q", "-m", "candidate")
        self.head = self.git("rev-parse", "HEAD")
        (self.checkout / ".flattened-pom.xml").write_bytes(real_flattened_pom_bytes())
        target = self.checkout / "target"
        target.mkdir()
        digests = []
        for name in PACKS:
            data = zip_bytes([("pack.mcmeta", name.encode())])
            (target / name).write_bytes(data)
            digests.append(("META-INF/" + name + ".sha256", sha256_bytes(data).encode()))
        (target / PAYLOADS["primary"]).write_bytes(zip_bytes([*digests,
            ("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\n"), ("paper-plugin.yml", PLUGIN_YML),
            ("com/ultikits/ultitools/UltiTools.class", b"\xca\xfe\xba\xbe accepted")]))
        (target / PAYLOADS["sources"]).write_bytes(zip_bytes([
            ("com/ultikits/ultitools/UltiTools.java", b"package com.ultikits.ultitools;\nclass UltiTools {}\n")]))
        (target / PAYLOADS["javadoc"]).write_bytes(zip_bytes([("index.html", b"<html></html>")]))
        target = self.checkout / "examples/demo-module/target"
        target.mkdir()
        (target / "demo-module-1.0.0.jar").write_bytes(zip_bytes([
            ("plugin.yml", b"name: Demo\nmain: org.example.Demo\nversion: '1.0.0'\n"), ("org/example/Demo.class", b"demo")]))
        target = kit / "target"
        target.mkdir()
        metadata = ("groupId=com.ultikits\nartifactId=%s\nversion=%s\n" % (KIT, VERSION)).encode("ascii")
        kit_class = "com/ultikits/ultitools/testkit/Fixture"
        (target / KIT_PAYLOADS["primary"]).write_bytes(zip_bytes([
            ("META-INF/maven/com.ultikits/%s/pom.properties" % KIT, metadata),
            (kit_class + ".class", b"fixture bytecode")]))
        (target / KIT_PAYLOADS["sources"]).write_bytes(zip_bytes([(kit_class + ".java", b"class Fixture {}\n")]))
        (target / KIT_PAYLOADS["javadoc"]).write_bytes(zip_bytes([("index.html", b"<html></html>")]))
        (kit / ".flattened-pom.xml").write_bytes(real_flattened_pom_bytes("testkit/pom.xml", (kit / "pom.xml").read_bytes()))
        proc = subprocess.run([sys.executable, "-I", str(HELPER), "retain", "--release-set",
                               "--source-checkout", str(self.checkout),
                               "--source-head", self.head, "--version", VERSION, "--retain-dir", str(self.retained)],
                              env=self.env(), stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if proc.returncode != 0:
            raise AssertionError("retain failed: %s" % proc.stderr.decode("utf-8", "replace"))
        self.git("tag", TAG)
        make_key(self.gnupg, self.SIGNER)
        make_key(self.gnupg, self.OTHER)

    def env(self, **extra):
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(self.home),
               "GNUPGHOME": str(self.gnupg), "LANG": "C.UTF-8", "GIT_CONFIG_NOSYSTEM": "1"}
        if os.environ.get("JAVA_HOME"):
            env["JAVA_HOME"] = os.environ["JAVA_HOME"]
        env.update(extra)
        return env

    def git(self, *args):
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(self.home), "GIT_CONFIG_NOSYSTEM": "1",
               "GIT_AUTHOR_NAME": "Fixture", "GIT_AUTHOR_EMAIL": "f@example.invalid", "GIT_COMMITTER_NAME": "Fixture",
               "GIT_COMMITTER_EMAIL": "f@example.invalid"}
        proc = subprocess.run([REAL_GIT, "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false",
                               "-c", "core.hooksPath=/dev/null", "-C", str(self.checkout)] + list(args),
                              env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if proc.returncode != 0:
            raise AssertionError("git %s failed: %s" % (args, proc.stderr.decode("utf-8", "replace")))
        return proc.stdout.decode("utf-8").strip()

    def make_inputs(self, dest, signed=True):
        """What a publish job downloads from the release: the retained framework assets, writable, then signed."""
        dest = Path(dest)
        dest.mkdir(parents=True)
        for name in RETAINED + [MANIFEST]:
            shutil.copyfile(str(self.retained / name), str(dest / name))
        if signed:
            for name in SIGNED:
                sign(self.gnupg, dest / name, uid=self.SIGNER)
        return dest

    def central_inputs(self, inputs, work, scratch, **overrides):
        args = {"--manifest": str(Path(inputs) / MANIFEST), "--source-checkout": str(self.checkout),
                "--expected-source-head": self.head, "--tag": TAG, "--maven-home": str(maven_home() or ""),
                "--work-dir": str(work), "--scratch-dir": str(scratch)}
        args.update(overrides)
        argv = [sys.executable, "-I", str(HELPER), "central-inputs"]
        for key, value in args.items():
            argv += [key, value]
        proc = subprocess.run(argv + ["--shell"], env=self.env(), stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                              timeout=300)
        values = {}
        for line in proc.stdout.decode("utf-8", "replace").splitlines():
            key, sep, value = line.partition("=")
            if sep:
                values[key] = value
        return proc, values

    def close(self):
        kill_agent(self.gnupg)


def read_properties(path):
    values = {}
    for line in Path(path).read_text(encoding="ascii").splitlines():
        if line and not line.startswith("#"):
            key, _, value = line.partition("=")
            values[key] = value
    return values


# The registrar entry layout: (role, type, classifier, file name).
LAYOUT = (("pom", "pom", "", PAYLOADS["pom"]), ("primary", "jar", "", PAYLOADS["primary"]),
          ("sources", "jar", "sources", PAYLOADS["sources"]), ("javadoc", "jar", "javadoc", PAYLOADS["javadoc"]),
          ("pom-signature", "pom.asc", "", PAYLOADS["pom"] + ".asc"),
          ("primary-signature", "jar.asc", "", PAYLOADS["primary"] + ".asc"),
          ("sources-signature", "jar.asc", "sources", PAYLOADS["sources"] + ".asc"),
          ("javadoc-signature", "jar.asc", "javadoc", PAYLOADS["javadoc"] + ".asc"))


# ------------------------------------------------------------------ central-inputs

class CentralInputsTests(unittest.TestCase):
    """release_artifacts.py central-inputs validates the retained files and signatures, then writes the private
    registrar list and the ephemeral helper JAR, and refuses any mismatch before creating anything."""

    @classmethod
    def setUpClass(cls):
        reason = blocked_reason()
        if reason:
            raise AssertionError(reason)
        cls.tmp = tempfile.mkdtemp(prefix="central-inputs-")
        cls.fixture = ReleaseFixture(Path(cls.tmp) / "fixture")

    @classmethod
    def tearDownClass(cls):
        cls.fixture.close()
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def case_dir(self, name):
        path = Path(self.tmp) / ("case-%s-%s" % (self._testMethodName, name))
        path.mkdir()
        return path

    def test_valid_inputs_yield_the_registrar_list_and_helper_jar_without_touching_inputs(self):
        case = self.case_dir("ok")
        inputs = self.fixture.make_inputs(case / "inputs")
        before = digests(inputs)
        work, scratch = case / "work", case / "scratch"
        proc, values = self.fixture.central_inputs(inputs, work, scratch)
        self.assertEqual(proc.returncode, 0, proc.stderr.decode("utf-8", "replace"))
        self.assertEqual(sorted(values), ["DEFERRED_DIR", "HELPER_JAR", "HELPER_JAR_SHA256", "OUTPUT_DIR",
                                          "PROJECT_POM", "PROPERTIES", "RETAINED_POM", "SIGNER_FINGERPRINT",
                                          "STAGING_DIR", "VERSION"])
        self.assertEqual(values["RETAINED_POM"], str(inputs / PAYLOADS["pom"]))
        # Maven reads the project model from the verified source POM; the flattened POM is what is uploaded.
        project_pom = Path(values["PROJECT_POM"])
        self.assertEqual(project_pom, work / "project-model" / "pom.xml")
        self.assertEqual(project_pom.read_bytes(), (self.fixture.checkout / "pom.xml").read_bytes())
        self.assertNotEqual(project_pom.read_bytes(), (inputs / PAYLOADS["pom"]).read_bytes())
        profiles = parse_local_pom(project_pom.read_bytes()).findall("m:profiles/m:profile", POM_NS)
        self.assertIn(CENTRAL_PROFILE, [profile.findtext("m:id", namespaces=POM_NS) for profile in profiles])
        self.assertNotIn(b"<dependencies>", (inputs / PAYLOADS["pom"]).read_bytes())
        self.assertEqual(values["VERSION"], VERSION)
        self.assertEqual([values["STAGING_DIR"], values["DEFERRED_DIR"], values["OUTPUT_DIR"]],
                         [str(scratch / "staging"), str(scratch / "deferred"), str(scratch / "output")])
        self.assertEqual(os.listdir(str(scratch)), [])
        self.assertEqual(stat.S_IMODE(work.stat().st_mode), 0o700)
        props = read_properties(values["PROPERTIES"])
        self.assertEqual(stat.S_IMODE(Path(values["PROPERTIES"]).stat().st_mode), 0o600)
        self.assertEqual(props["format"], "ultitools-retained-artifacts/2")
        self.assertEqual((props["group_id"], props["artifact_id"], props["version"], props["packaging"],
                          props["count"]), ("com.ultikits", "UltiTools-API", VERSION, "jar", "8"))
        self.assertEqual(len(props), 6 + 3 + 8 * 6)
        model = project_pom.read_bytes()
        self.assertEqual((props["project_pom.file"], props["project_pom.bytes"], props["project_pom.sha256"]),
                         (str(project_pom), str(len(model)), sha256_bytes(model)))
        for index, (role, kind, classifier, name) in enumerate(LAYOUT, 1):
            prefix = "artifact.%d." % index
            self.assertEqual((props[prefix + "role"], props[prefix + "type"], props[prefix + "classifier"]),
                             (role, kind, classifier))
            self.assertEqual(props[prefix + "file"], str(inputs / name))
            data = (inputs / name).read_bytes()
            self.assertEqual((props[prefix + "bytes"], props[prefix + "sha256"]), (str(len(data)), sha256_bytes(data)))
        manifest = json.loads((inputs / MANIFEST).read_text(encoding="ascii"))
        accepted = dict((a["filename"], a["sha256"]) for a in manifest["artifacts"])
        for index, (_, _, _, name) in enumerate(LAYOUT, 1):
            if name in accepted:
                self.assertEqual(props["artifact.%d.sha256" % index], accepted[name])
        jar = Path(values["HELPER_JAR"])
        self.assertEqual(sha256_file(jar), values["HELPER_JAR_SHA256"])
        self.assertEqual(os.path.commonpath([str(jar), str(work)]), str(work))
        with zipfile.ZipFile(str(jar)) as archive:
            names = sorted(n for n in archive.namelist() if not n.endswith("/"))
            self.assertEqual(names, ["META-INF/plexus/components.xml",
                                     "com/ultikits/release/RetainedArtifactsParticipant.class"])
            self.assertEqual(archive.read("META-INF/plexus/components.xml"), REGISTRAR_DESCRIPTOR.read_bytes())
        self.assertEqual(digests(inputs), before)
        self.assertRegex(values["SIGNER_FINGERPRINT"], r"^[0-9A-F]{40,64}$")

    def test_maven_core_version_guard_reads_properties_not_filename(self):
        for version, accepted in (("3.10.0", False), ("3.9.16", True), ("3.8.7", True), (None, False)):
            with self.subTest(version=version):
                case = self.case_dir(str(version))
                home = case / "maven"
                shutil.copytree(str(maven_home()), str(home), symlinks=False)
                for jar in (home / "lib").glob("maven-core*.jar"):
                    jar.unlink()
                core = home / "lib" / "maven-core-3.x.jar"
                real_core = next((maven_home() / "lib").glob("maven-core*.jar"))
                entry = "META-INF/maven/org.apache.maven/maven-core/pom.properties"
                with zipfile.ZipFile(str(real_core)) as source, zipfile.ZipFile(str(core), "w") as dest:
                    for name in source.namelist():
                        if name != entry:
                            dest.writestr(name, source.read(name))
                    if version is not None:
                        dest.writestr(entry, "version=%s\n" % version)
                inputs = self.fixture.make_inputs(case / "inputs")
                proc, _ = self.fixture.central_inputs(inputs, case / "work", case / "scratch",
                                                       **{"--maven-home": str(home)})
                self.assertEqual(proc.returncode, 0 if accepted else 1, proc.stderr.decode())
                if not accepted:
                    self.assertIn("refused: maven_version", proc.stderr.decode())
                    self.assertIn("resolver bookkeeping", proc.stderr.decode())
                    self.assertFalse((case / "work").exists())
                    self.assertFalse((case / "scratch").exists())

    def signature_refusal_cases(self):
        fixture = self.fixture

        def remove_signature(c):
            os.unlink(str(c["inputs"] / (PAYLOADS["sources"] + ".asc")))

        def extra_file(c):
            (c["inputs"] / "notes.txt").write_text("x", encoding="ascii")

        def wrong_signature(c):
            shutil.copyfile(str(c["inputs"] / (PAYLOADS["pom"] + ".asc")), str(c["inputs"] / (PAYLOADS["primary"] + ".asc")))

        def other_signer(c):
            os.unlink(str(c["inputs"] / (PAYLOADS["javadoc"] + ".asc")))
            sign(fixture.gnupg, c["inputs"] / PAYLOADS["javadoc"], uid=ReleaseFixture.OTHER)

        def binary_signature(c):
            os.unlink(str(c["inputs"] / (PAYLOADS["primary"] + ".asc")))
            sign(fixture.gnupg, c["inputs"] / PAYLOADS["primary"], uid=ReleaseFixture.SIGNER, armor=False)

        return (("remove_signature", remove_signature, "inputs_listing"),
                 ("extra_file", extra_file, "inputs_listing"),
                 ("wrong_signature", wrong_signature, "signature_invalid"),
                 ("other_signer", other_signer, "signature_signer"),
                 ("binary_signature", binary_signature, "signature_format"))

    def payload_refusal_cases(self):
        fixture = self.fixture

        def payload_byte(c):
            flip_byte(c["inputs"] / PAYLOADS["primary"])

        def pom_byte(c):
            flip_pom_comment(c["inputs"] / PAYLOADS["pom"])

        def head_mismatch(c):
            c["args"]["--expected-source-head"] = fixture.base_head

        def tag_version(c):
            c["args"]["--tag"] = "v" + PRIOR

        return (("payload_byte", payload_byte, "sha256_mismatch"),
                 ("pom_byte", pom_byte, "sha256_mismatch"),
                 ("head_mismatch", head_mismatch, "source_head_mismatch"),
                 ("tag_version", tag_version, "tag_mismatch"))

    def path_refusal_cases(self):
        def scratch_inside_inputs(c):
            c["args"]["--scratch-dir"] = str(c["inputs"] / "scratch")

        def work_is_scratch(c):
            c["args"]["--work-dir"] = c["args"]["--scratch-dir"]

        def work_inside_inputs(c):
            c["args"]["--work-dir"] = str(c["inputs"] / "work")

        def scratch_exists(c):
            Path(c["args"]["--scratch-dir"]).mkdir()

        def linked_inputs(c):
            link = c["case"] / "linked"
            os.symlink(str(c["inputs"]), str(link))
            c["args"]["--manifest"] = str(link / MANIFEST)

        def maven_config(c):
            (c["case"] / ".mvn").mkdir()

        def no_maven(c):
            empty = c["case"] / "not-maven"
            empty.mkdir()
            c["args"]["--maven-home"] = str(empty)

        def linked_payload(c):
            target = c["case"] / "elsewhere.jar"
            shutil.copyfile(str(c["inputs"] / PAYLOADS["javadoc"]), str(target))
            os.unlink(str(c["inputs"] / PAYLOADS["javadoc"]))
            os.symlink(str(target), str(c["inputs"] / PAYLOADS["javadoc"]))

        return (("scratch_inside_inputs", scratch_inside_inputs, "path_overlap"),
                 ("work_is_scratch", work_is_scratch, "path_overlap"),
                 ("work_inside_inputs", work_inside_inputs, "path_overlap"),
                 ("scratch_exists", scratch_exists, "scratch_dir_exists"),
                 ("linked_inputs", linked_inputs, "path_link"),
                 ("maven_config", maven_config, "maven_config_dir"),
                 ("no_maven", no_maven, "maven_home"),
                 ("linked_payload", linked_payload, "file_not_regular"))
    def test_each_refusal_happens_before_anything_is_created(self):
        fixture = self.fixture
        cases = self.signature_refusal_cases() + self.payload_refusal_cases() + self.path_refusal_cases()
        for name, mutate, code in cases:
            with self.subTest(case=name):
                case = self.case_dir(name)
                inputs = fixture.make_inputs(case / "inputs")
                c = {"case": case, "inputs": inputs, "args": {"--work-dir": str(case / "work"),
                                                              "--scratch-dir": str(case / "scratch")}}
                mutate(c)
                existed = dict((k, os.path.lexists(c["args"][k])) for k in ("--work-dir", "--scratch-dir"))
                work, scratch = c["args"].pop("--work-dir"), c["args"].pop("--scratch-dir")
                proc, values = fixture.central_inputs(inputs, work, scratch, **c["args"])
                stderr = proc.stderr.decode("utf-8", "replace")
                self.assertEqual(proc.returncode, 1, stderr)
                self.assertIn("refused: %s" % code, stderr)
                self.assertEqual(values, {})
                if not existed["--work-dir"]:
                    self.assertFalse(os.path.lexists(work), "the work directory was created")
                if not existed["--scratch-dir"]:
                    self.assertFalse(os.path.lexists(scratch), "the scratch directory was created")

    def test_tag_at_another_commit_is_refused(self):
        case = self.case_dir("tag")
        inputs = self.fixture.make_inputs(case / "inputs")
        self.fixture.git("tag", "-f", TAG, self.fixture.base_head)
        try:
            proc, _ = self.fixture.central_inputs(inputs, case / "work", case / "scratch")
        finally:
            self.fixture.git("tag", "-f", TAG, self.fixture.head)
        self.assertEqual(proc.returncode, 1)
        self.assertIn("refused: tag_mismatch", proc.stderr.decode("utf-8", "replace"))
        self.assertFalse(os.path.lexists(str(case / "work")))

    def test_recheck_confirms_unchanged_inputs_and_refuses_a_later_change(self):
        case = self.case_dir("recheck")
        inputs = self.fixture.make_inputs(case / "inputs")
        proc, values = self.fixture.central_inputs(inputs, case / "work", case / "scratch")
        self.assertEqual(proc.returncode, 0, proc.stderr.decode("utf-8", "replace"))
        argv = [sys.executable, "-I", str(HELPER), "central-recheck", "--manifest", str(inputs / MANIFEST),
                "--properties", values["PROPERTIES"]]
        ok = subprocess.run(argv, env=self.fixture.env(), stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        self.assertEqual(ok.returncode, 0, ok.stderr.decode("utf-8", "replace"))
        self.assertIn("RECHECK=ok", ok.stdout.decode("ascii"))
        flip_byte(inputs / (PAYLOADS["sources"] + ".asc"), offset=40)
        bad = subprocess.run(argv, env=self.fixture.env(), stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        self.assertEqual(bad.returncode, 1)
        self.assertIn("refused: sha256_mismatch", bad.stderr.decode("utf-8", "replace"))


# ------------------------------------------------------------------ actual plugin probe

PROBE_SOURCE = r'''
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.factory.ArtifactFactory;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Model;
import org.apache.maven.model.Profile;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.profile.DefaultProfileInjector;
import org.apache.maven.plugin.LegacySupport;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.project.MavenProject;
import org.apache.maven.repository.internal.MavenRepositorySystemUtils;
import org.codehaus.plexus.ContainerConfiguration;
import org.codehaus.plexus.DefaultContainerConfiguration;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.PlexusConstants;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.repository.LocalRepository;
import org.sonatype.central.publisher.plugin.PublishMojo;
import org.sonatype.central.publisher.plugin.bundler.ArtifactBundler;
import org.sonatype.central.publisher.plugin.model.ArtifactWithFile;
import org.sonatype.central.publisher.plugin.model.BundleArtifactRequest;
import org.sonatype.central.publisher.plugin.model.ChecksumRequest;
import org.sonatype.central.publisher.plugin.stager.ArtifactStager;
import org.sonatype.central.publisher.plugin.utils.MojoUtils;
import org.sonatype.central.publisher.plugin.utils.ProjectUtils;

/**
 * Drives the real central-publishing-maven-plugin 0.9.0 components to a LOCAL file boundary. The mojo's
 * publisher client, uploader, watcher and published-checker stay null, so an attempt to reach the network
 * fails with a NullPointerException instead of opening a connection. Arguments are quadruples of
 * mode (handoff | resolver-bookkeeping | unregistered | register-only), properties file or "-", POM file and scratch directory;
 * each scenario gets a fresh MavenSession and MavenProject inside one Plexus container.
 */
public class CentralHandoffProbe {

    /** Exposes the real protected PublishMojo methods; nothing is overridden. */
    public static class ExposedPublishMojo extends PublishMojo {
        public File workDirectory(File forced, String relative) {
            return getWorkDirectory(forced, relative);
        }

        public List<ArtifactWithFile> artifacts() throws Exception {
            return getArtifactWithFiles();
        }

        public void release(List<ArtifactWithFile> artifacts, File staging) throws Exception {
            processRelease(artifacts, staging);
        }
    }

    public static void main(String[] args) throws Exception {
        ContainerConfiguration cc = new DefaultContainerConfiguration()
                .setClassPathScanning(PlexusConstants.SCANNING_INDEX).setAutoWiring(true).setName("probe");
        DefaultPlexusContainer container = new DefaultPlexusContainer(cc);
        int errors = 0;
        for (int i = 0; i + 4 <= args.length; i += 4) {
            System.out.println("@@ SCENARIO " + (i / 4) + " " + args[i]);
            try {
                run(container, args[i], args[i + 1], new File(args[i + 2]), new File(args[i + 3]));
            } catch (Exception e) {
                errors++;
                System.out.println("RESULT ERROR " + e.getClass().getName() + ": " + e.getMessage());
            }
        }
        container.dispose();
        System.exit(errors == 0 ? 0 : 3);
    }

    static void run(DefaultPlexusContainer container, String mode, String properties, File pomFile, File scratch)
            throws Exception {
        Model model;
        try (Reader reader = Files.newBufferedReader(pomFile.toPath())) {
            model = new MavenXpp3Reader().read(reader);
        }
        for (Profile profile : model.getProfiles()) {
            if ("central-publishing".equals(profile.getId())) {
                new DefaultProfileInjector().injectProfile(model, profile, new DefaultModelBuildingRequest(), null);
            }
        }
        MavenProject project = new MavenProject(model);
        project.setFile(pomFile);
        ArtifactFactory artifactFactory = container.lookup(ArtifactFactory.class);
        project.setArtifact(artifactFactory.createBuildArtifact(model.getGroupId(), model.getArtifactId(),
                model.getVersion(), model.getPackaging()));

        RepositorySystem repositorySystem = container.lookup(RepositorySystem.class);
        DefaultRepositorySystemSession repositorySession = MavenRepositorySystemUtils.newSession();
        // Sharing the session repository with staging forces Maven 3.10's enhanced-manager layout on 3.8/3.9.
        File localRepository = "resolver-bookkeeping".equals(mode) ? new File(scratch, "staging")
                : new File(scratch.getParentFile(), scratch.getName() + "-unused-local-repo");
        repositorySession.setLocalRepositoryManager(repositorySystem.newLocalRepositoryManager(repositorySession,
                new LocalRepository(localRepository)));
        repositorySession.setOffline(true);
        MavenExecutionRequest request = new DefaultMavenExecutionRequest();
        Properties user = new Properties();
        if (!"-".equals(properties)) {
            user.setProperty("retainedArtifacts.properties", properties);
        }
        request.setUserProperties(user);
        request.setOffline(true);
        @SuppressWarnings("deprecation")
        MavenSession session = new MavenSession(container, repositorySession, request, new DefaultMavenExecutionResult());
        session.setProjects(Collections.singletonList(project));
        session.setCurrentProject(project);
        container.lookup(LegacySupport.class).setSession(session);

        if (!"unregistered".equals(mode)) {
            AbstractMavenLifecycleParticipant registrar =
                    container.lookup(AbstractMavenLifecycleParticipant.class, "retained-artifacts");
            System.out.println("REGISTRAR " + registrar.getClass().getName());
            try {
                registrar.afterProjectsRead(session);
            } catch (Exception e) {
                System.out.println("RESULT REGISTRAR_REFUSED " + e.getMessage());
                return;
            }
            if ("register-only".equals(mode)) {
                System.out.println("RESULT REGISTERED " + project.getAttachedArtifacts().size());
                return;
            }
        }

        ExposedPublishMojo mojo = new ExposedPublishMojo();
        MojoDescriptor descriptor = new MojoDescriptor();
        descriptor.setGoal("publish");
        set(mojo, "mavenSession", session);
        set(mojo, "mojoExecution", new MojoExecution(descriptor, "default-cli"));
        set(mojo, "artifactFactory", artifactFactory);
        set(mojo, "mojoUtils", container.lookup(MojoUtils.class));
        set(mojo, "projectUtils", container.lookup(ProjectUtils.class));
        set(mojo, "pluginGroupId", "org.sonatype.central");
        set(mojo, "pluginArtifactId", "central-publishing-maven-plugin");
        set(mojo, "pluginVersion", "0.9.0");
        set(mojo, "checksums", "all");
        set(mojo, "waitUntil", "published");
        set(mojo, "autoPublish", Boolean.TRUE);
        set(mojo, "waitMaxTime", Integer.valueOf(1800));
        set(mojo, "waitPollingInterval", Integer.valueOf(5));
        set(mojo, "publishCompletionPollInterval", Integer.valueOf(1000));
        set(mojo, "outputFilename", "central-bundle.zip");
        set(mojo, "excludeArtifacts", new ArrayList<String>());
        ArtifactStager stager = container.lookup(ArtifactStager.class);
        ArtifactBundler bundler = container.lookup(ArtifactBundler.class);
        set(mojo, "artifactStager", stager);
        set(mojo, "artifactBundler", bundler);
        mojo.validateParameters();

        File deferred = mojo.workDirectory(new File(scratch, "deferred"), "central-deferred");
        File staging = mojo.workDirectory(new File(scratch, "staging"), "central-staging");
        File output = mojo.workDirectory(new File(scratch, "output"), "central-publishing");
        for (File dir : new File[] {staging, deferred, output}) {
            String[] left = dir.list();
            System.out.println("WORKDIR " + dir.getName() + " " + (left == null ? -1 : left.length));
        }
        List<ArtifactWithFile> artifacts;
        try {
            artifacts = mojo.artifacts();
        } catch (Exception e) {
            System.out.println("RESULT COLLECT_REFUSED " + e.getMessage());
            return;
        }
        for (ArtifactWithFile a : artifacts) {
            Artifact artifact = a.getArtifact();
            System.out.println("COLLECTED " + artifact.getType() + " " + artifact.getClassifier() + " "
                    + a.getFile().getAbsolutePath());
        }
        mojo.release(artifacts, staging);
        Path bundle = bundler.bundle(new BundleArtifactRequest(project, staging, output, "central-bundle.zip",
                ChecksumRequest.ALL));
        try (Stream<Path> walk = Files.walk(staging.toPath())) {
            for (Path p : walk.filter(Files::isRegularFile).sorted().collect(Collectors.toList())) {
                System.out.println("STAGED " + staging.toPath().relativize(p) + " " + sha256(p.toFile()));
            }
        }
        List<String> lines = new ArrayList<String>();
        try (ZipFile zip = new ZipFile(bundle.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory()) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        lines.add("BUNDLED " + entry.getName() + " " + sha256(in));
                    }
                }
            }
        }
        Collections.sort(lines);
        for (String line : lines) {
            System.out.println(line);
        }
        System.out.println("RESULT STAGED_AND_BUNDLED " + bundle.toAbsolutePath());
    }

    static void set(Object target, String name, Object value) throws Exception {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                // the field is declared on a superclass
            }
        }
        throw new NoSuchFieldException(name);
    }

    static String sha256(File file) throws Exception {
        try (InputStream in = new FileInputStream(file)) {
            return sha256(in);
        }
    }

    static String sha256(InputStream in) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        int read;
        while ((read = in.read(buffer)) != -1) {
            sha.update(buffer, 0, read);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sha.digest()) {
            hex.append(String.format("%02x", b & 0xff));
        }
        return hex.toString();
    }
}
'''

STAGED_DIR = "com/ultikits/UltiTools-API/%s/" % VERSION
CHECKSUM_EXTENSIONS = (".md5", ".sha1", ".sha256", ".sha512")


def run_maven_respecting_gate(argv, env, cwd):
    """Run the real Maven; a local memory gate may answer 75 (retry later), which is retried, never ignored."""
    for _ in range(20):
        proc = subprocess.run(argv, env=env, cwd=str(cwd), stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              timeout=600)
        if proc.returncode != 75:
            return proc
        import time
        time.sleep(15)
    raise AssertionError("BLOCKED: the local Maven memory gate kept answering 75")


class ActualCentralHandoffTests(unittest.TestCase):
    """The real plugin, the real registrar and the real Maven installer at a local, non-publishing boundary."""

    @classmethod
    def setUpClass(cls):
        reason = blocked_reason()
        if reason:
            raise AssertionError(reason)
        cls.tmp = tempfile.mkdtemp(prefix="central-probe-")
        root = Path(cls.tmp)
        cls.fixture = ReleaseFixture(root / "fixture")
        home = maven_home()
        cls.maven_lib = [str(p) for p in sorted((home / "lib").glob("*.jar"))] + \
            [str(p) for p in sorted((home / "boot").glob("*.jar"))]
        cls.plugin_jars = [str(p) for p in plugin_runtime_jars()]
        source_dir, cls.probe_classes = root / "probe-src", root / "probe-classes"
        source_dir.mkdir()
        cls.probe_classes.mkdir()
        (source_dir / "CentralHandoffProbe.java").write_text(PROBE_SOURCE, encoding="utf-8")
        compile_proc = subprocess.run(["javac", "-proc:none", "-nowarn", "-cp",
                                       os.pathsep.join(cls.maven_lib + cls.plugin_jars), "-d", str(cls.probe_classes),
                                       str(source_dir / "CentralHandoffProbe.java")],
                                      stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        if compile_proc.returncode != 0:
            raise AssertionError("BLOCKED: the probe does not compile against the installed plugin and Maven "
                                 "interfaces:\n" + compile_proc.stdout.decode("utf-8", "replace"))

    @classmethod
    def tearDownClass(cls):
        cls.fixture.close()
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def case_dir(self, name):
        path = Path(self.tmp) / ("case-%s-%s" % (self._testMethodName, name))
        path.mkdir()
        return path

    def prepare(self, inputs, case, label):
        work, scratch = case / ("work-" + label), case / ("scratch-" + label)
        proc, values = self.fixture.central_inputs(inputs, work, scratch)
        self.assertEqual(proc.returncode, 0, "central-inputs refused valid retained inputs: "
                         + proc.stderr.decode("utf-8", "replace"))
        return values

    def probe(self, scenarios, helper_jar):
        classpath = os.pathsep.join([str(self.probe_classes), helper_jar] + self.maven_lib + self.plugin_jars)
        argv = ["java", "-cp", classpath, "CentralHandoffProbe"]
        for scenario in scenarios:
            argv += [str(part) for part in scenario]
        proc = subprocess.run(argv, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=300,
                              env={"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "LANG": "C.UTF-8"})
        text = proc.stdout.decode("utf-8", "replace")
        results, current = [], None
        for line in text.splitlines():
            if line.startswith("@@ SCENARIO "):
                current = {"lines": [], "result": None}
                results.append(current)
            elif current is not None:
                current["lines"].append(line)
                if line.startswith("RESULT "):
                    current["result"] = line[len("RESULT "):]
        self.assertEqual(len(results), len(scenarios), text)
        return results, text

    @staticmethod
    def tagged(result, tag):
        return [line[len(tag) + 1:] for line in result["lines"] if line.startswith(tag + " ")]

    def assert_handoff(self, result, inputs, scratch, project_pom, text):
        self.assertTrue(result["result"] and result["result"].startswith("STAGED_AND_BUNDLED "), text)
        self.assertIn("REGISTRAR com.ultikits.release.RetainedArtifactsParticipant", result["lines"])
        # First-project initialization cleaned every seeded work directory.
        self.assertEqual(sorted(self.tagged(result, "WORKDIR")), ["deferred 0", "output 0", "staging 0"], text)
        for sub in ("staging", "deferred", "output"):
            self.assertFalse((scratch / sub / "SENTINEL").exists(), "%s sentinel survived" % sub)
        collected = sorted(self.tagged(result, "COLLECTED"))
        expected = sorted(["jar null %s" % (inputs / PAYLOADS["primary"]),
                           "jar sources %s" % (inputs / PAYLOADS["sources"]),
                           "jar javadoc %s" % (inputs / PAYLOADS["javadoc"]),
                           "pom.asc null %s" % (inputs / (PAYLOADS["pom"] + ".asc")),
                           "jar.asc null %s" % (inputs / (PAYLOADS["primary"] + ".asc")),
                           "jar.asc sources %s" % (inputs / (PAYLOADS["sources"] + ".asc")),
                           "jar.asc javadoc %s" % (inputs / (PAYLOADS["javadoc"] + ".asc"))])
        self.assertEqual(collected, expected, text)
        staged = dict(line.rsplit(" ", 1) for line in self.tagged(result, "STAGED"))
        retained = dict((STAGED_DIR + name, sha256_file(inputs / name)) for name in
                        list(PAYLOADS.values()) + [n + ".asc" for n in SIGNED])
        checksums = set(STAGED_DIR + name + ext for name in PAYLOADS.values() for ext in CHECKSUM_EXTENSIONS)
        self.assertEqual(set(staged), set(retained) | checksums, text)
        for name, digest in retained.items():
            self.assertEqual(staged[name], digest, "%s is not byte-equal to the retained file" % name)
        for name in PAYLOADS.values():
            sidecar = (scratch / "staging" / (STAGED_DIR + name + ".sha256")).read_text(encoding="ascii").strip()
            self.assertEqual(sidecar, retained[STAGED_DIR + name])
        bundled = dict(line.rsplit(" ", 1) for line in self.tagged(result, "BUNDLED"))
        self.assertEqual(bundled, staged, "the bundle differs from the staged repository layout")
        # The uploaded POM is the retained flattened POM, never the source POM Maven read the model from.
        published_pom = bundled[STAGED_DIR + PAYLOADS["pom"]]
        self.assertEqual(published_pom, sha256_file(inputs / PAYLOADS["pom"]),
                         "the bundled POM is not the retained one")
        self.assertNotEqual(published_pom, sha256_file(project_pom), "the source POM was bundled for upload")

    def test_actual_plugin_handoff_cleans_scratch_keeps_inputs_and_retries(self):
        case = self.case_dir("handoff")
        inputs = self.fixture.make_inputs(case / "inputs")
        before = digests(inputs)
        first = self.prepare(inputs, case, "first")
        retry = self.prepare(inputs, case, "retry")   # a rerun: fresh work and scratch, same retained inputs
        scratches = [Path(first["STAGING_DIR"]).parent, Path(retry["STAGING_DIR"]).parent]
        for scratch in scratches:
            for sub in ("staging", "deferred", "output"):
                (scratch / sub).mkdir()
                (scratch / sub / "SENTINEL").write_text("seeded before the publisher ran\n", encoding="ascii")
        results, text = self.probe([("handoff", first["PROPERTIES"], first["PROJECT_POM"], scratches[0]),
                                    ("handoff", retry["PROPERTIES"], retry["PROJECT_POM"], scratches[1])],
                                   first["HELPER_JAR"])
        for result, scratch, values in zip(results, scratches, (first, retry)):
            self.assert_handoff(result, inputs, scratch, Path(values["PROJECT_POM"]), text)
        self.assertEqual(digests(inputs), before, "a retained input or signature changed or disappeared")
        print("ACTUAL_CENTRAL_HANDOFF_OK")
        sys.stdout.flush()

    def test_maven_310_layout_is_reproduced_and_version_is_refused_before_staging(self):
        case = self.case_dir("resolver-layout")
        inputs = self.fixture.make_inputs(case / "inputs")
        before = digests(inputs)
        values = self.prepare(inputs, case, "control")
        scratch = Path(values["STAGING_DIR"]).parent
        results, text = self.probe([("resolver-bookkeeping", values["PROPERTIES"], values["PROJECT_POM"], scratch)],
                                   values["HELPER_JAR"])
        staged = set(line.rsplit(" ", 1)[0] for line in self.tagged(results[0], "STAGED"))
        retained = set(STAGED_DIR + name for name in list(PAYLOADS.values()) + [n + ".asc" for n in SIGNED])
        checksums = set(STAGED_DIR + name + ext for name in PAYLOADS.values() for ext in CHECKSUM_EXTENSIONS)
        extras = {STAGED_DIR + "_remote.repositories"} | {
            STAGED_DIR + "_remote.repositories" + ext for ext in CHECKSUM_EXTENSIONS} | {
            "com/ultikits/UltiTools-API/maven-metadata-local.xml"}
        self.assertTrue(results[0]["result"].startswith("STAGED_AND_BUNDLED "), text)
        self.assertEqual(staged - retained - checksums, extras, text)
        # The production boundary rejects the Maven version that produces this layout, before any staging.
        home = case / "maven-310"
        (home / "lib").mkdir(parents=True)
        with zipfile.ZipFile(str(home / "lib" / "maven-core-3.x.jar"), "w") as jar:
            jar.writestr("META-INF/maven/org.apache.maven/maven-core/pom.properties", "version=3.10.0\n")
        work, refused_scratch = case / "work-refused", case / "scratch-refused"
        proc, _ = self.fixture.central_inputs(inputs, work, refused_scratch,
                                               **{"--maven-home": str(home)})
        self.assertEqual(proc.returncode, 1, proc.stderr.decode())
        self.assertIn("refused: maven_version", proc.stderr.decode())
        self.assertFalse(work.exists())
        self.assertFalse(refused_scratch.exists())
        self.assertEqual(digests(inputs), before)

    def test_unregistered_project_is_refused_by_the_actual_collector(self):
        case = self.case_dir("unregistered")
        inputs = self.fixture.make_inputs(case / "inputs")
        before = digests(inputs)
        values = self.prepare(inputs, case, "control")
        scratch = Path(values["STAGING_DIR"]).parent
        results, text = self.probe([("unregistered", "-", values["PROJECT_POM"], scratch)], values["HELPER_JAR"])
        self.assertEqual(results[0]["result"],
                         "COLLECT_REFUSED The packaging for this project did not assign a file to the build artifact",
                         text)
        self.assertEqual(digests(inputs), before)
        staged = [p for p in (scratch / "staging").rglob("*") if p.is_file()]
        self.assertEqual(staged, [])

    def test_registrar_refuses_mutations_links_and_incomplete_lists(self):
        case = self.case_dir("mutations")
        inputs = self.fixture.make_inputs(case / "inputs")
        values = self.prepare(inputs, case, "base")
        good = Path(values["PROPERTIES"]).read_text(encoding="ascii")
        pom = values["PROJECT_POM"]
        scenarios, expected = [], []

        def add(label, properties, pom_file, code):
            scratch = case / ("scratch-" + label)
            scenarios.append(("register-only", properties, pom_file, scratch))
            expected.append((label, code))

        def copy_inputs(label):
            folder = case / ("copy-" + label)
            shutil.copytree(str(inputs), str(folder))
            for name in os.listdir(str(folder)):
                os.chmod(str(folder / name), 0o644)
            props = case / ("props-" + label)
            props.write_text(good.replace(str(inputs) + "/", str(folder) + "/"), encoding="ascii")
            return folder, props

        for index, (role, _, _, name) in enumerate(LAYOUT, 1):
            folder, props = copy_inputs("byte-%d" % index)
            if role == "pom":
                flip_pom_comment(folder / name)
            else:
                flip_byte(folder / name)
            add("byte-%s" % role, props, pom, "sha256_mismatch")
        folder, props = copy_inputs("short")
        data = (folder / (PAYLOADS["javadoc"] + ".asc")).read_bytes()
        (folder / (PAYLOADS["javadoc"] + ".asc")).write_bytes(data[:-1])
        add("short", props, pom, "bytes_mismatch")
        folder, props = copy_inputs("link")
        shutil.copyfile(str(folder / PAYLOADS["primary"]), str(case / "primary-elsewhere.jar"))
        os.unlink(str(folder / PAYLOADS["primary"]))
        os.symlink(str(case / "primary-elsewhere.jar"), str(folder / PAYLOADS["primary"]))
        add("link", props, pom, "entry_file")
        extra = case / "props-extra"
        extra.write_text(good + "unexpected=1\n", encoding="ascii")
        add("extra-key", extra, pom, "properties_keys")
        missing = case / "props-missing"
        missing.write_text("".join(line + "\n" for line in good.splitlines()
                                   if not line.startswith("artifact.8.sha256=")), encoding="ascii")
        add("missing-key", missing, pom, "properties_keys")
        other_version = case / "props-version"
        other_version.write_text(good.replace("version=%s\n" % VERSION, "version=6.3.1\n"), encoding="ascii")
        add("other-version", other_version, pom, "project_identity")
        snapshot_list = case / "props-snapshot"
        snapshot_list.write_text(good.replace("version=%s\n" % VERSION, "version=%s-SNAPSHOT\n" % VERSION),
                                 encoding="ascii")
        add("snapshot-list", snapshot_list, pom, "properties_identity")
        elsewhere = case / "elsewhere"
        elsewhere.mkdir()
        shutil.copyfile(str(inputs / LAYOUT[7][3]), str(elsewhere / LAYOUT[7][3]))
        split = case / "props-split"
        split.write_text(good.replace("artifact.8.file=%s/" % inputs, "artifact.8.file=%s/" % elsewhere),
                         encoding="ascii")
        add("folder", split, pom, "entry_folder")
        foreign_pom_dir = case / "foreign-pom"
        foreign_pom_dir.mkdir()
        shutil.copyfile(pom, str(foreign_pom_dir / "pom.xml"))
        add("pom-not-project-file", values["PROPERTIES"], foreign_pom_dir / "pom.xml", "pom_not_project_file")
        model_copy = case / "model-byte"
        model_copy.mkdir()
        shutil.copyfile(pom, str(model_copy / "pom.xml"))
        flip_pom_comment(model_copy / "pom.xml")
        model_byte = case / "props-model-byte"
        model_byte.write_text(good.replace("project_pom.file=%s\n" % pom, "project_pom.file=%s\n" % (
            model_copy / "pom.xml")), encoding="ascii")
        add("project-model-byte", model_byte, model_copy / "pom.xml", "sha256_mismatch")
        # Synthetic refusal fixture: a project model without a build. With it the publisher would skip
        # cleaning its scratch directories, so the registrar refuses it.
        no_build_dir = case / "synthetic-no-build-model"
        no_build_dir.mkdir()
        no_build = no_build_dir / "pom.xml"
        no_build.write_bytes(re.sub(rb"\s*<build>.*?</build>", b"", Path(values["RETAINED_POM"]).read_bytes(),
                                    flags=re.S))
        no_build_props = case / "props-synthetic-no-build-model"
        no_build_props.write_text("".join(line + "\n" for line in good.splitlines()
                                          if not line.startswith("project_pom.")) +
                                  "project_pom.file=%s\nproject_pom.bytes=%d\nproject_pom.sha256=%s\n" % (
                                      no_build, no_build.stat().st_size, sha256_file(no_build)),
                                  encoding="ascii")
        add("synthetic-no-build-model", no_build_props, no_build, "publisher_not_declared")
        add("unset", "-", pom, "properties_missing")
        snapshot_dir = case / "snapshot-pom"
        snapshot_dir.mkdir()
        (snapshot_dir / "pom.xml").write_bytes(Path(pom).read_bytes().replace(
            ("<version>%s</version>" % VERSION).encode(), ("<version>%s-SNAPSHOT</version>" % VERSION).encode(), 1))
        add("snapshot-project", values["PROPERTIES"], snapshot_dir / "pom.xml", "project_identity")
        linked = case / "list-link"
        os.symlink(values["PROPERTIES"], str(linked))
        add("linked-list", linked, pom, "properties_file")
        add("control-valid", values["PROPERTIES"], pom, None)

        results, text = self.probe(scenarios, values["HELPER_JAR"])
        self.assertIn("a release project (framework or test kit)", text)
        for (label, code), result in zip(expected, results):
            with self.subTest(case=label):
                if code is None:
                    self.assertEqual(result["result"], "REGISTERED 6", text)
                else:
                    self.assertTrue(result["result"] and result["result"].startswith(
                        "REGISTRAR_REFUSED retained-artifacts refused: %s:" % code), "%s: %s" % (label, result))

    def test_real_maven_loads_the_registrar_as_a_core_extension_and_stops_offline(self):
        case = self.case_dir("cli")
        inputs = self.fixture.make_inputs(case / "inputs")
        before = digests(inputs)
        values = self.prepare(inputs, case, "cli")
        scratch = Path(values["STAGING_DIR"]).parent
        (scratch / "staging").mkdir()
        (scratch / "staging" / "SENTINEL").write_text("the mojo never ran\n", encoding="ascii")
        settings = case / "empty-settings.xml"
        settings.write_text("<settings/>\n", encoding="ascii")

        def maven(properties, helper_jar, pom):
            argv = [REAL_MVN, "-B", "-o", CENTRAL_PROFILE_ARG, "-s", str(settings), "-Dmaven.repo.local=%s" % local_repository(),
                    "-f", str(pom), "-Dmaven.ext.class.path=%s" % helper_jar,
                    "-DretainedArtifacts.properties=%s" % properties,
                    "-DstagingDirectory=%s" % values["STAGING_DIR"], "-DdeferredDirectory=%s" % values["DEFERRED_DIR"],
                    "-DoutputDirectory=%s" % values["OUTPUT_DIR"], "-DcentralBaseUrl=https://127.0.0.1:9",
                    "%s:%s:%s:publish" % PLUGIN_COORDS, "-DpublishingServerId=ultikits-sonatype",
                    "-DautoPublish=true", "-DwaitUntil=published", "-Dchecksums=all"]
            env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(Path.home()), "LANG": "C.UTF-8"}
            if os.environ.get("JAVA_HOME"):
                env["JAVA_HOME"] = os.environ["JAVA_HOME"]
            return run_maven_respecting_gate(argv, env, case)

        accepted = maven(values["PROPERTIES"], values["HELPER_JAR"], values["PROJECT_POM"])
        out = accepted.stdout.decode("utf-8", "replace")
        self.assertIn("[retained-artifacts] assigned %s and 6 attachments" % PAYLOADS["primary"], out)
        self.assertIn("Goal requires online mode for execution but Maven is currently offline", out)
        self.assertNotEqual(accepted.returncode, 0)
        self.assertTrue((scratch / "staging" / "SENTINEL").exists(), "the publisher mojo ran")
        self.assertEqual(digests(inputs), before)

        mutated = case / "mutated"
        shutil.copytree(str(inputs), str(mutated))
        flip_byte(mutated / PAYLOADS["sources"])
        props = case / "mutated.properties"
        props.write_text(Path(values["PROPERTIES"]).read_text(encoding="ascii").replace(
            str(inputs) + "/", str(mutated) + "/"), encoding="ascii")
        refused = maven(props, values["HELPER_JAR"], values["PROJECT_POM"])
        out = refused.stdout.decode("utf-8", "replace")
        self.assertNotEqual(refused.returncode, 0)
        self.assertIn("retained-artifacts refused: sha256_mismatch", out)
        self.assertNotIn("Goal requires online mode", out)


# ------------------------------------------------------------------ publish-packages workflow

FAKE_GH_PUBLISH = r'''#!{python} -I
import fnmatch, json, os, shutil, sys
from pathlib import Path
argv = sys.argv[1:]
with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
    fh.write(json.dumps({"tool": "gh", "argv": argv}) + "\n")
state = Path(os.environ["FAKE_STATE"])
if argv[:2] == ["release", "download"] and len(argv) >= 3:
    tag, rest, folder, patterns = argv[2], argv[3:], None, []
    while rest:
        flag, value, rest = rest[0], rest[1] if len(rest) > 1 else None, rest[2:]
        if flag == "--dir":
            folder = value
        elif flag == "--pattern":
            patterns.append(value)
        else:
            sys.stderr.write("fake gh: unmodelled flag %r\n" % flag)
            sys.exit(96)
    if tag != os.environ["FAKE_RELEASE_TAG"]:
        sys.stderr.write("release not found\n")
        sys.exit(1)
    assets = state / "release-assets"
    matched = [n for n in sorted(os.listdir(str(assets))) if any(fnmatch.fnmatchcase(n, p) for p in patterns)]
    if not matched:
        sys.stderr.write("no assets match the file pattern\n")
        sys.exit(1)
    os.makedirs(folder, exist_ok=True)
    for name in matched:
        target = Path(folder) / name
        if target.exists():
            sys.stderr.write("%s already exists\n" % name)
            sys.exit(1)
        shutil.copyfile(str(assets / name), str(target))
    sys.exit(0)
sys.stderr.write("fake gh: unmodelled call %r\n" % argv)
sys.exit(96)
'''

FAKE_MVN_PUBLISH = r'''#!{python} -I
import json, os, shutil, subprocess, sys, time, uuid
import xml.etree.ElementTree as element_tree
from pathlib import Path
argv = sys.argv[1:]
state = Path(os.environ["FAKE_STATE"])
MODE = ("autoPublish", "waitUntil", "waitForPublishCompletion")


def publisher_mode(pom, props):
    """Maven's precedence for the publisher's mode: an explicit project POM value beats -D (#1165)."""
    mode = {"autoPublish": "false", "waitUntil": "validated", "waitForPublishCompletion": "false"}
    root = element_tree.parse(pom).getroot()
    name = lambda element: element.tag.split("}", 1)[-1]
    model = dict((name(child), (child.text or "").strip()) for properties in root
                 if name(properties) == "properties" for child in properties)
    mode.update((key, model[key]) for key in MODE if key in model)
    mode.update((key, props[key]) for key in MODE if key in props)
    for plugin in root.iter():
        fields = dict((name(child), (child.text or "").strip()) for child in plugin)
        if name(plugin) != "plugin" or fields.get("artifactId") != "central-publishing-maven-plugin":
            continue
        for configuration in plugin.iter():
            if name(configuration) == "configuration":
                for child in configuration:
                    value = (child.text or "").strip()
                    if name(child) in MODE:
                        mode[name(child)] = props.get(value[2:-1], value) if value.startswith("${") else value
    return mode


def log(entry):
    with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
        fh.write(json.dumps(entry) + "\n")


log({"tool": "mvn", "argv": argv, "credentials": {k: bool(os.environ.get(k)) for k in
                                                  ("SONATYPE_USERNAME", "SONATYPE_PASSWORD", "GITHUB_TOKEN")}})
args = [a for a in argv if a != "-B"]
if args in (["-v"], ["--version"]):
    print("Apache Maven 3.9.9 (fixture)")
    print("Maven home: " + os.environ["REAL_MAVEN_HOME"])
    sys.exit(0)
goals, props, rest, project_pom = [], {}, list(args), None
while rest:
    item = rest.pop(0)
    if item in ("-f", "--file"):
        project_pom = rest.pop(0)
    elif item in ("-s", "--settings"):
        rest.pop(0)
    elif item.startswith("-D") and "=" in item:
        key, value = item[2:].split("=", 1)
        props[key] = value
    elif not item.startswith("-"):
        goals.append(item)
if goals == ["org.apache.maven.plugins:maven-deploy-plugin:3.1.4:deploy-file"]:
    store = state / "ghp"
    store.mkdir(exist_ok=True)
    stem = "%s-%s" % (props["artifactId"], props["version"])
    for key, extension in (("file", ".jar"), ("pomFile", ".pom")):
        target = store / (stem + extension)
        if target.exists():
            sys.stderr.write("409 Conflict\n")
            sys.exit(1)
        shutil.copyfile(props[key], str(target))
    sys.exit(0)
if goals == ["org.sonatype.central:central-publishing-maven-plugin:0.9.0:publish"]:
    if os.environ.get("FAKE_CENTRAL_PUBLISH_FAIL") == "1":
        sys.stderr.write("simulated Central publication failure\n")
        sys.exit(1)
    real = [os.environ["REAL_MVN"], "-B", "-o", "-s", os.environ["EMPTY_SETTINGS"],
            "-Dmaven.repo.local=" + os.environ["MAVEN_LOCAL_REPO"], "-DcentralBaseUrl=https://127.0.0.1:9"] + args
    env = dict(os.environ)
    env["HOME"] = os.environ["REAL_HOME"]
    env["PATH"] = os.environ["REAL_PATH"]
    for _ in range(20):
        proc = subprocess.run(real, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        if proc.returncode != 75:
            break
        time.sleep(15)
    out = proc.stdout.decode("utf-8", "replace")
    sys.stdout.write(out)
    assigned = "[retained-artifacts] assigned" in out
    offline = "Goal requires online mode for execution" in out
    log({"tool": "real-mvn", "assigned": assigned, "offline_stop": offline, "returncode": proc.returncode})
    if not (assigned and offline):
        sys.exit(1)
    registrar = Path(props["retainedArtifacts.properties"]).read_text(encoding="ascii").splitlines()
    artifact, = (line.split("=", 1)[1] for line in registrar if line.startswith("artifact_id="))
    live = state / "portal-published" / artifact
    mode = publisher_mode(project_pom, props)
    # The real publisher switches to automatic publishing for either of these settings.
    user_managed = mode["autoPublish"] == "false" and mode["waitForPublishCompletion"] == "false"
    log({"tool": "portal", "operation": "upload", "artifact": artifact,
         "publishingType": "USER_MANAGED" if user_managed else "AUTOMATIC"})
    if live.exists():
        sys.exit("simulated Central refusal for " + artifact)
    deployment_id = str(uuid.uuid4())
    deployment = state / "central-deployments" / deployment_id
    payloads = deployment / "payloads"
    payloads.mkdir(parents=True)
    (deployment / "artifact").write_text(artifact)
    (deployment / "state").write_text("PENDING")
    if not user_managed:
        (deployment / "automatic").touch()
    for line in Path(props["retainedArtifacts.properties"]).read_text(encoding="ascii").splitlines():
        key, _, value = line.partition("=")
        if key.startswith("artifact.") and key.endswith(".file"):
            shutil.copyfile(value, str(payloads / Path(value).name))
    print("[INFO] Uploaded bundle successfully, deployment name: Deployment, deploymentId: %s. Deployment will %s"
          % (deployment_id, "require manual publishing" if user_managed else "publish automatically"))
    wait = "published" if mode["waitForPublishCompletion"] == "true" else mode["waitUntil"]
    if wait == "uploaded":
        print("[INFO] Deployment %s has been uploaded. To finish publishing visit "
              "https://central.sonatype.com/publishing/deployments" % deployment_id)
        sys.exit(0)
    # The fake Portal advances only when polled by the workflow, so a publisher that waits here times out.
    print("[ERROR] Polling for %s timed out before the deployment completed" % deployment_id)
    sys.exit(1)
log({"tool": "mvn-forbidden", "argv": argv})
sys.stderr.write("fake mvn: a lifecycle build or unmodelled goal is forbidden in publication: %r\n" % argv)
sys.exit(97)
'''

FAKE_PYTHON = r'''#!{python} -I
import os, sys
args = sys.argv[1:]
while args and args[0].startswith("-"):
    if args[0] in ("-I", "-B", "-u", "-E", "-s", "-S"):
        args = args[1:]
        continue
    sys.stderr.write("fake python3: unsupported flag %r\n" % args[0])
    sys.exit(95)
os.execv(sys.executable, [sys.executable, "-I", os.environ["FAKE_PY_SHIM"]] + args)
'''

PYTHON_SHIM = r'''
import base64, email.message, io, json, os, runpy, shutil, sys, time, urllib.error, urllib.parse, urllib.request
from pathlib import Path
args = sys.argv[1:]
state = Path(os.environ["FAKE_STATE"])
CENTRAL = tuple("https://repo1.maven.org/maven2/com/ultikits/%s/%s/" % (artifact, os.environ["FAKE_VERSION"])
                for artifact in ("UltiTools-API", "ultitools-testkit"))
GHP = "https://maven.pkg.github.com/UltiKits/UltiTools-Reborn/com/ultikits/ultitools-api/%s/" % os.environ["FAKE_VERSION"]


def log(entry):
    with open(os.environ["FAKE_LOG"], "a", encoding="utf-8") as fh:
        fh.write(json.dumps(entry) + "\n")


def route_portal(request):
    assert request.get_header("Authorization") == "Bearer " + base64.b64encode(
        b"fixture-user:fixture-password").decode("ascii")
    assert "Authorization" not in request.headers, "authorization must not follow redirects"
    url = urllib.parse.urlsplit(request.full_url)
    method = request.get_method()
    params = urllib.parse.parse_qs(url.query)
    endpoint = url.path.removeprefix("/api/v1/publisher/")
    published = state / "portal-published"
    if method == "GET" and endpoint == "published":
        artifact, = params["name"]
        assert params == {"namespace": ["com.ultikits"], "name": [artifact], "version": [os.environ["FAKE_VERSION"]]}
        assert artifact in ("UltiTools-API", "ultitools-testkit")
        live = (published / artifact).exists()
        log({"tool": "portal", "operation": "published", "artifact": artifact, "published": live})
        if os.environ.get("FAKE_PORTAL_BAD_PUBLISHED") == artifact:
            return 200, b'{"published":"false"}'
        return 200, json.dumps({"published": live}).encode("ascii")
    if method == "POST" and endpoint == "status":
        deployment_id, = params["id"]
        assert params == {"id": [deployment_id]}
    elif method in ("POST", "DELETE") and endpoint.startswith("deployment/"):
        deployment_id = endpoint.split("/", 1)[1]
        assert not params
    else:
        raise AssertionError("unexpected Portal request: %s %s" % (method, request.full_url))
    deployment = state / "central-deployments" / deployment_id
    artifact = (deployment / "artifact").read_text()
    status_path = deployment / "state"
    status = status_path.read_text()
    if endpoint == "status":
        if status in ("PENDING", "VALIDATING") and os.environ.get("FAKE_CENTRAL_VALIDATION_FAIL") == artifact:
            status = "FAILED"
        log({"tool": "portal", "operation": "status", "artifact": artifact, "state": status})
        if status == "PUBLISHING":
            destination = state / "central-published"
            destination.mkdir(exist_ok=True)
            for payload in (deployment / "payloads").iterdir():
                shutil.copyfile(payload, destination / payload.name)
            (published / artifact).touch()
        following = {"PENDING": "VALIDATING", "VALIDATING": "VALIDATED", "PUBLISHING": "PUBLISHED"}.get(status, status)
        if status == "VALIDATED" and (deployment / "automatic").exists():
            following = "PUBLISHING"
        status_path.write_text(following)
        return 200, json.dumps({"deploymentId": deployment_id, "deploymentState": status}).encode("ascii")
    if method == "POST":
        log({"tool": "portal", "operation": "publish", "artifact": artifact})
        if status != "VALIDATED" or os.environ.get("FAKE_CENTRAL_PUBLISH_REFUSED") == artifact:
            return 409, b"Deployment cannot be published"
        status_path.write_text("PUBLISHING")
    else:
        log({"tool": "portal", "operation": "drop", "artifact": artifact})
        if status not in ("VALIDATED", "FAILED"):
            return 409, b"Deployment cannot be dropped"
        shutil.rmtree(deployment)
    return 204, b""


def route(request):
    url = request.full_url
    if url.startswith("https://central.sonatype.com/"):
        return route_portal(request)
    central_coordinate = next((prefix for prefix in CENTRAL if url.startswith(prefix)), None)
    if central_coordinate:
        if os.environ.get("FAKE_CENTRAL_STATUS"):
            return int(os.environ["FAKE_CENTRAL_STATUS"]), b"error"
        path = state / "central" / url[len(central_coordinate):]
        return (200, path.read_bytes()) if path.is_file() else (404, b"Not Found")
    if url.startswith(GHP):
        if request.get_header("Authorization") != "Bearer " + os.environ["FAKE_GHP_TOKEN"]:
            return 401, b"Unauthorized"
        path = state / "ghp" / url[len(GHP):]
        return (200, path.read_bytes()) if path.is_file() else (404, b"Not Found")
    log({"tool": "https-unexpected", "url": url})
    raise RuntimeError("the fake internet has no route for %s" % url)


class Response(io.BytesIO):
    def __init__(self, url, status, body):
        io.BytesIO.__init__(self, body)
        self.status, self.url, self.headers = status, url, email.message.Message()

    def geturl(self):
        return self.url

    def getcode(self):
        return self.status

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        self.close()


def fake_urlopen(request, timeout=None, **kwargs):
    if isinstance(request, str):
        request = urllib.request.Request(request)
    status, body = route(request)
    log({"tool": "https", "url": request.full_url, "status": status,
         "auth": request.get_header("Authorization") is not None,
         "auth_redirected": "Authorization" in request.headers})
    if status >= 400:
        raise urllib.error.HTTPError(request.full_url, status, "fake", email.message.Message(), io.BytesIO(body))
    return Response(request.full_url, status, body)


urllib.request.urlopen = fake_urlopen
# Every modeled deployment reaches a terminal state after a fixed number of polls.
time.sleep = lambda seconds: None
sys.argv = [args[0]] + args[1:]
runpy.run_path(args[0], run_name="__main__")
'''

# External installation is faked like setup-java: no workflow fixture may download or run an archive.
FAKE_MAVEN_BOOTSTRAP = r'''#!{python} -I
import json, os, sys
from pathlib import Path
name = Path(sys.argv[0]).name
args = sys.argv[1:]
version = "3.9.16"
digest = "831a8591fe20c8243b1dbe7d71e3244f31d1665b0804b2e825e38cbbe5ce0cafb8338851f90780735568773e0a6cd07bbec107cda0b896b008b861075358b6f6"
with open(os.environ["FAKE_LOG"], "a") as log:
    log.write(json.dumps({"tool": name, "argv": args}) + "\n")
if name == "curl":
    url = "https://repo1.maven.org/maven2/org/apache/maven/apache-maven/%s/apache-maven-%s-bin.tar.gz" % (version, version)
    assert args == ["--fail", "--location", "--silent", "--show-error", "--retry", "3", "--retry-all-errors",
                    "--connect-timeout", "30", "--max-time", "300", url, "--output", args[-1]], args
    Path(args[-1]).write_bytes(b"hermetic Maven archive fixture")
elif name == "sha512sum":
    assert args == ["--check", "--strict"], args
    expected, path = sys.stdin.read().strip().split("  ", 1)
    assert expected == digest, expected
    assert Path(path).read_bytes() == b"hermetic Maven archive fixture"
elif name == "tar":
    assert args[:1] == ["-xzf"] and args[2:3] == ["-C"], args
    assert Path(args[1]).read_bytes() == b"hermetic Maven archive fixture"
    target = Path(args[3]) / ("apache-maven-%s" % version) / "bin"
    target.mkdir(parents=True)
    (target / "mvn").symlink_to(Path(os.environ["FAKE_BIN"]) / "mvn")
else:
    raise AssertionError(name)
'''


# Missing or wrong GNUPGHOME must never fall back to the developer's real agent, even in a
# deliberately misordered workflow. gpg-connect-agent is recording-only; signing uses real gpg
# only after its private home has been checked.
GUARDED_GPG = r'''#!{python} -I
import json, os, sys
from pathlib import Path
name = Path(sys.argv[0]).name
home = os.environ.get("GNUPGHOME", "")
allowed = home == os.environ["EXPECTED_GNUPGHOME"]
with open(os.environ["FAKE_LOG"], "a") as log:
    log.write(json.dumps({"tool": name if allowed else name + "-blocked", "argv": sys.argv[1:]}) + "\n")
if not allowed:
    sys.exit("refusing GPG without the fixture's isolated GNUPGHOME")
if name == "gpg-connect-agent":
    sys.exit(0)
os.execv(os.environ["REAL_GPG"], [os.environ["REAL_GPG"]] + sys.argv[1:])
'''


FORBIDDEN_GOALS = ("clean", "compile", "package", "verify", "install", "deploy", "versions:set", "test")


def assert_private_agent(env):
    """Refuse to run workflow steps whose gpg would reach the real user's agent or keyring."""
    real = subprocess.run(["gpgconf", "--list-dirs", "agent-socket"], stdout=subprocess.PIPE).stdout.strip()
    fixture = subprocess.run(["gpgconf", "--list-dirs", "agent-socket"], env=env, stdout=subprocess.PIPE).stdout.strip()
    home = subprocess.run(["gpgconf", "--list-dirs", "homedir"], env=env, stdout=subprocess.PIPE).stdout.strip()
    if not fixture or fixture == real or not home.decode().startswith(env["GNUPGHOME"]):
        raise AssertionError("refusing to run: the fixture's gpg would use the real agent or keyring")


class PublishWorkflowFixture(object):
    """One release event: the accepted checkout, a release carrying the retained framework assets, a fake GitHub
    Packages store and a fake Maven Central, and fresh runner directories for each job."""

    def __init__(self, release, root):
        self.release = release
        self.root = Path(root)
        for name in ("bin", "state", "home", "runners"):
            (self.root / name).mkdir()
        self.state = self.root / "state"
        self.log = self.root / "fake-log.jsonl"
        assets = self.state / "release-assets"
        assets.mkdir()
        for name in RETAINED + [MANIFEST, KIT_MANIFEST] + list(KIT_PAYLOADS.values()):
            shutil.copyfile(str(release.retained / name), str(assets / name))
        (self.state / "central").mkdir()
        (self.state / "portal-published").mkdir()
        shim = self.root / "python_shim.py"
        shim.write_text(PYTHON_SHIM, encoding="utf-8")
        self.shim = shim
        for name, text in (("gh", FAKE_GH_PUBLISH), ("mvn", FAKE_MVN_PUBLISH), ("python3", FAKE_PYTHON),
                           ("curl", FAKE_MAVEN_BOOTSTRAP), ("sha512sum", FAKE_MAVEN_BOOTSTRAP),
                           ("tar", FAKE_MAVEN_BOOTSTRAP), ("gpg", GUARDED_GPG),
                           ("gpg-connect-agent", GUARDED_GPG)):
            make_executable(self.root / "bin" / name, text)
        self.settings = self.root / "empty-settings.xml"
        self.settings.write_text("<settings/>\n", encoding="ascii")
        # The key setup-java would import from the secret: a throwaway key in this runner's own keyring.
        # GNUPGHOME must differ from $HOME/.gnupg: GnuPG treats $HOME/.gnupg as the default home and would
        # talk to the real user's agent socket. The guard refuses to run if that ever happens.
        self.gnupg = self.root / "gnupg"
        make_key(self.gnupg, ReleaseFixture.SIGNER)
        # setup-java v6 exports an isolated GNUPGHOME without creating $HOME/.gnupg.
        self.head = release.head
        self.vars = {"PUBLISH_TO_CENTRAL": "true"}
        self.extra_env = {}
        private_env = self.env(self.root / "runners")
        private_env["GNUPGHOME"] = str(self.gnupg)
        assert_private_agent(private_env)

    def simulate_uses(self, step):
        simulate_uses(step, None)  # Reject any action the fixture does not model.
        if (str(step["uses"]).startswith("actions/setup-java@")
                and (step.get("with") or {}).get("gpg-private-key")):
            return {"GNUPGHOME": str(self.gnupg)}
        return {}

    def env(self, runner):
        env = {"PATH": "%s:%s" % (self.root / "bin", os.environ.get("PATH", "/usr/bin:/bin")),
               "HOME": str(self.root / "home"), "EXPECTED_GNUPGHOME": str(self.gnupg),
               "REAL_GPG": REAL_GPG, "LANG": "C.UTF-8",
               "GIT_CONFIG_NOSYSTEM": "1", "GITHUB_WORKSPACE": str(self.release.checkout), "GITHUB_SHA": self.head,
               "GITHUB_REF": "refs/tags/" + TAG, "GITHUB_REF_NAME": TAG, "GITHUB_EVENT_NAME": "release",
               "GITHUB_REPOSITORY": "UltiKits/UltiTools-Reborn", "GITHUB_ACTOR": "fixture-actor",
               "RUNNER_TEMP": str(runner), "FAKE_BIN": str(self.root / "bin"), "FAKE_LOG": str(self.log), "FAKE_STATE": str(self.state),
               "FAKE_RELEASE_TAG": TAG, "FAKE_VERSION": VERSION, "FAKE_GHP_TOKEN": "fixture-github-token",
               "FAKE_PY_SHIM": str(self.shim), "REAL_MVN": REAL_MVN or "", "REAL_MAVEN_HOME": str(maven_home() or ""),
               "MAVEN_LOCAL_REPO": str(local_repository()), "EMPTY_SETTINGS": str(self.settings),
               "REAL_HOME": str(Path.home()), "REAL_PATH": os.environ.get("PATH", "/usr/bin:/bin")}
        if os.environ.get("JAVA_HOME"):
            env["JAVA_HOME"] = os.environ["JAVA_HOME"]
        env.update(self.extra_env)
        return env

    def context(self, version):
        return {"secrets": {"GITHUB_TOKEN": "fixture-github-token", "SONATYPE_USERNAME": "fixture-user",
                            "SONATYPE_PASSWORD": "fixture-password", "MAVEN_GPG_PASSPHRASE": "",
                            "MAVEN_GPG_PRIVATE_KEY": "fixture-key-material", "DOCS_REPO_TOKEN": "fixture-docs"},
                "vars": dict(self.vars), "github": {"token": "fixture-github-token", "ref_name": TAG},
                # Individual-job tests assume successful dependencies; run_release supplies actual results.
                "needs": {"validate": {"outputs": {"version": version}, "result": "success"},
                          "publish-central": {"result": "success"}, "publish-github": {"result": "success"}}}

    def run(self, job_name, version=VERSION, needs=None, cancelled=False):
        workflow = load_workflow(PUBLISH_WORKFLOW)
        job = workflow["jobs"][job_name]
        runner = self.root / "runners" / job_name
        runner.mkdir()
        context = self.context(version)
        context["cancelled"] = cancelled
        if needs is not None:
            context["needs"] = needs
        # Actions implicitly applies success() unless the job condition has a status-check function.
        condition = str(job.get("if", ""))
        if needs is not None and "cancelled()" not in condition and any(
                value["result"] != "success" for value in needs.values()):
            result = JobResult()
            result.status = "skipped"
        else:
            result = run_job(job, self.release.checkout, self.env(runner), context,
                             runner, uses_handler=self.simulate_uses)
        result.runner = runner
        return result

    def run_release(self, tag=TAG):
        """Schedule the real workflow DAG with actual dependency outputs and job results."""
        jobs = load_workflow(PUBLISH_WORKFLOW)["jobs"]
        results = {}
        self.extra_env["GITHUB_REF_NAME"] = tag

        def visit(name):
            if name in results:
                return
            dependencies = jobs[name].get("needs", [])
            if isinstance(dependencies, str):
                dependencies = [dependencies]
            needs = {}
            for dependency in dependencies:
                visit(dependency)
                result = results[dependency]
                needs[dependency] = {"result": result.status,
                                     "outputs": job_outputs(jobs[dependency], result)}
            results[name] = self.run(name, needs=needs)

        for name in jobs:
            visit(name)
        return results

    def run_validate(self):
        workflow = load_workflow(PUBLISH_WORKFLOW)
        runner = self.root / "runners" / "validate"
        runner.mkdir()
        job = workflow["jobs"]["validate"]
        result = run_job(job, self.release.checkout, self.env(runner), self.context(""), runner)
        return result, job_outputs(job, result)

    def entries(self, tool):
        return [e for e in read_log(self.log) if e["tool"] == tool]

    def mvn_goal_calls(self, goal):
        return [e for e in self.entries("mvn") if goal in e["argv"]]


class PublishWorkflowTests(unittest.TestCase):
    """Both publish jobs consume the retained, accepted files from the release; nothing is rebuilt."""

    @classmethod
    def setUpClass(cls):
        reason = blocked_reason()
        if reason:
            raise AssertionError(reason)
        cls.tmp = tempfile.mkdtemp(prefix="publish-wf-")
        cls.release = ReleaseFixture(Path(cls.tmp) / "release")

    @classmethod
    def tearDownClass(cls):
        cls.release.close()
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def setUp(self):
        self.fixture = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-", dir=self.tmp))

    def tearDown(self):
        kill_agent(self.fixture.gnupg)

    @staticmethod
    def failed_step(result):
        failed = [name for name, outcome, _ in result.steps if outcome == "failure"]
        return failed[0] if len(failed) == 1 else failed

    def retained_digest(self, name):
        return sha256_file(self.release.retained / name)

    def assert_no_lifecycle_build(self):
        for entry in self.fixture.entries("mvn"):
            argv = entry["argv"]
            for goal in FORBIDDEN_GOALS:
                self.assertNotIn(goal, argv, "publication ran a lifecycle build: %r" % argv)
            expected_profiles = []
            if "%s:%s:%s:publish" % PLUGIN_COORDS in argv:
                model = parse_local_pom(Path(argv[argv.index("-f") + 1]).read_bytes())
                if model.findtext("m:artifactId", namespaces=POM_NS) == "UltiTools-API":
                    expected_profiles = [CENTRAL_PROFILE_ARG]
            self.assertEqual([arg for arg in argv if arg.startswith(("-P", "--activate-profiles"))],
                             expected_profiles, argv)
        self.assertEqual(self.fixture.entries("mvn-forbidden"), [])
        for entry in self.fixture.entries("gh"):
            self.assertEqual(entry["argv"][:2], ["release", "download"], entry["argv"])

    def test_central_failure_blocks_github_publication(self):
        for label, setting in (("lookup", {"FAKE_CENTRAL_STATUS": "503"}),
                               ("publish", {"FAKE_CENTRAL_PUBLISH_FAIL": "1"})):
            with self.subTest(failure=label):
                fixture = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-fail-", dir=self.tmp))
                self.fixture = fixture
                fixture.extra_env.update(setting)
                results = fixture.run_release()
                self.assertEqual(results["publish-central"].status, "failure", results["publish-central"].log)
                self.assertEqual(results["publish-github"].status, "skipped", results["publish-github"].log)
                self.assertEqual(fixture.mvn_goal_calls(DEPLOY_FILE_GOAL), [])
                self.assertFalse((fixture.state / "ghp").exists())
                self.assertFalse((fixture.state / "central-published").exists())
                self.assert_no_lifecycle_build()
                kill_agent(fixture.gnupg)

    def test_central_success_precedes_github_publication(self):
        results = self.fixture.run_release()
        for name in ("validate", "publish-central", "publish-github"):
            self.assertEqual(results[name].status, "success", results[name].log)
        calls = self.fixture.entries("mvn")
        central = self.fixture.mvn_goal_calls("org.sonatype.central:central-publishing-maven-plugin:0.9.0:publish")
        github = self.fixture.mvn_goal_calls(DEPLOY_FILE_GOAL)
        self.assertEqual(len(central), 2)
        self.assertEqual([CENTRAL_PROFILE_ARG in call["argv"] for call in central], [True, False])
        self.assertEqual(len(github), 1)
        self.assertNotIn(CENTRAL_PROFILE_ARG, github[0]["argv"])
        self.assertLess(calls.index(central[-1]), calls.index(github[0]))
        self.assertTrue((self.fixture.state / "central-published").is_dir())
        self.assertTrue((self.fixture.state / "ghp").is_dir())
        self.assert_no_lifecycle_build()

    def test_disabled_central_preserves_github_only_publication(self):
        # Keep Central's existing 'true' guard; false, unset and empty retain GitHub-only publishing.
        for variables in ({"PUBLISH_TO_CENTRAL": "false"}, {}, {"PUBLISH_TO_CENTRAL": ""}):
            with self.subTest(variables=variables):
                fixture = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-off-", dir=self.tmp))
                self.fixture = fixture
                fixture.vars = variables
                results = fixture.run_release()
                self.assertEqual(results["validate"].status, "success")
                self.assertEqual(results["publish-central"].status, "skipped")
                self.assertEqual(results["publish-github"].status, "success", results["publish-github"].log)
                self.assertEqual(len(fixture.mvn_goal_calls(DEPLOY_FILE_GOAL)), 1)
                self.assertFalse((fixture.state / "central-published").exists())
                self.assertEqual(fixture.entries("real-mvn"), [])
                self.assert_no_lifecycle_build()
                kill_agent(fixture.gnupg)

    def test_failed_validation_blocks_both_channels_even_with_central_disabled(self):
        self.fixture.vars = {"PUBLISH_TO_CENTRAL": "false"}
        results = self.fixture.run_release(tag="not-a-version")
        self.assertEqual(results["validate"].status, "failure")
        self.assertEqual(results["publish-central"].status, "skipped")
        self.assertEqual(results["publish-github"].status, "skipped")
        self.assertEqual(self.fixture.entries("mvn"), [])

    def test_cancelled_release_does_not_start_github_publication(self):
        result = self.fixture.run("publish-github", cancelled=True, needs={
            "validate": {"result": "success", "outputs": {"version": VERSION}},
            "publish-central": {"result": "success"}})
        self.assertEqual(result.status, "skipped", result.log)
        self.assertEqual(self.fixture.entries("mvn"), [])

    def test_enabled_central_must_succeed_not_merely_finish(self):
        for status in ("skipped", "cancelled"):
            with self.subTest(central=status):
                fixture = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-status-", dir=self.tmp))
                self.fixture = fixture
                result = fixture.run("publish-github", needs={
                    "validate": {"result": "success", "outputs": {"version": VERSION}},
                    "publish-central": {"result": status}})
                self.assertEqual(result.status, "skipped", result.log)
                self.assertEqual(fixture.entries("mvn"), [])
                kill_agent(fixture.gnupg)

    def test_central_job_outlasts_the_publishers_own_wait(self):
        # The 6.3.1 run was cancelled by the job timeout while waiting for Central (issue #813).
        # The job needs room for two bounded Portal waits and the other steps.
        job = load_workflow(PUBLISH_WORKFLOW)["jobs"]["publish-central"]
        publish = step_named(job, "📤 Publish the retained files to Maven Central")
        match = re.search(r"--wait-seconds (\d+)(?:\s|$)", publish["run"])
        self.assertIsNotNone(match, "the Portal wait bound is not explicit")
        wait_minutes = int(match.group(1)) / 60.0
        self.assertGreaterEqual(wait_minutes, 45)
        self.assertGreaterEqual(int(job["timeout-minutes"]), 2 * wait_minutes + 20)
        recheck = step_named(job, "🔁 Re-check the retained files after publication")
        self.assertNotIn("timeout-minutes", recheck)

    def test_hangar_is_skipped_with_one_line_when_it_is_not_set_up(self):
        for central in ("true", "false"):
            with self.subTest(central=central):
                fixture = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-hangar-", dir=self.tmp))
                self.fixture = fixture
                fixture.vars = {"PUBLISH_TO_CENTRAL": central}
                hangar = fixture.run_release()["publish-hangar"]
                self.assertEqual(hangar.status, "success", hangar.log)
                self.assertEqual(hangar.log.count("::notice::Hangar upload skipped"), 1, hangar.log)
                kill_agent(fixture.gnupg)

    def test_hangar_waits_for_github_packages(self):
        for status in ("failure", "skipped", "cancelled"):
            result = self.fixture.run("publish-hangar", needs={
                "validate": {"result": "success", "outputs": {"version": VERSION}}, "publish-github": {"result": status}})
            self.assertEqual(result.status, "skipped", result.log)
            shutil.rmtree(self.fixture.root / "runners" / "publish-hangar")

    def test_github_job_explicitly_depends_on_central(self):
        job = load_workflow(PUBLISH_WORKFLOW)["jobs"]["publish-github"]
        self.assertEqual(job["needs"], ["validate", "publish-central"])

    def test_gpg_home_is_exported_only_after_setup_java_imports_key(self):
        runner = self.fixture.root / "runners" / "home-export"
        runner.mkdir()
        env = self.fixture.env(runner)
        self.assertNotIn("GNUPGHOME", env)
        setup = next(s for s in load_workflow(PUBLISH_WORKFLOW)["jobs"]["publish-central"]["steps"]
                     if str(s.get("uses", "")).startswith("actions/setup-java@"))
        job = {"steps": [{"name": "before import", "run": 'test -z "${GNUPGHOME:-}"'}, setup,
                         {"name": "after import", "run": 'test "$GNUPGHOME" = "$EXPECTED_GNUPGHOME"'}]}
        result = run_job(job, self.release.checkout, env, self.fixture.context(VERSION), runner,
                         uses_handler=self.fixture.simulate_uses)
        self.assertEqual(result.status, "success", result.log)
        self.assertNotIn("GNUPGHOME", env, "job-local exports must not leak to later jobs")

    def test_key_dependent_step_before_setup_java_fails_without_real_agent(self):
        runner = self.fixture.root / "runners" / "early-key-check"
        runner.mkdir()
        env = self.fixture.env(runner)
        self.assertNotIn("GNUPGHOME", env)
        steps = load_workflow(PUBLISH_WORKFLOW)["jobs"]["publish-central"]["steps"]
        setup = next(s for s in steps if str(s.get("uses", "")).startswith("actions/setup-java@"))
        expiry = next(s for s in steps if "Check GPG key expiry" in s.get("name", ""))
        result = run_job({"steps": [expiry, setup]}, self.release.checkout, env,
                         self.fixture.context(VERSION), runner, uses_handler=self.fixture.simulate_uses)
        self.assertEqual(result.status, "failure", result.log)
        self.assertEqual(self.failed_step(result), expiry["name"])
        self.assertEqual(result.outcome(setup["name"]), "skipped")
        self.assertTrue(self.fixture.entries("gpg-blocked"), result.log)
        self.assertFalse((self.fixture.root / "home" / ".gnupg").exists())

    def test_both_jobs_publish_the_retained_bytes_without_a_lifecycle_build(self):
        validate, outputs = self.fixture.run_validate()
        self.assertEqual(validate.status, "success", validate.log)
        self.assertEqual(outputs["version"], VERSION)
        github = self.fixture.run("publish-github", outputs["version"])
        self.assertEqual(github.status, "success", github.log)
        central = self.fixture.run("publish-central", outputs["version"])
        self.assertEqual(central.status, "success", central.log)
        self.assertFalse((self.fixture.gnupg / "gpg-agent.conf").exists())
        self.assertFalse((self.fixture.gnupg / "gpg.conf").exists())
        self.assertFalse((self.fixture.root / "home" / ".gnupg").exists())
        self.assertEqual(self.fixture.entries("gpg-connect-agent"), [])

        deploys = self.fixture.mvn_goal_calls(DEPLOY_FILE_GOAL)
        self.assertEqual(len(deploys), 1, github.log)
        gh_inputs = github.runner / "retained-inputs" / "UltiTools-API"
        argv = deploys[0]["argv"]
        for expected in ("-DgroupId=com.ultikits", "-DartifactId=ultitools-api", "-Dversion=" + VERSION,
                         "-Dpackaging=jar", "-Dfile=%s" % (gh_inputs / PAYLOADS["primary"]),
                         "-DpomFile=%s" % (gh_inputs / GHP_POM), "-DgeneratePom=false",
                         "-DrepositoryId=github", "-Durl=https://maven.pkg.github.com/UltiKits/UltiTools-Reborn"):
            self.assertIn(expected, argv)
        self.assertTrue(deploys[0]["credentials"]["GITHUB_TOKEN"])
        ghp = self.fixture.state / "ghp"
        self.assertEqual(sha256_file(ghp / ("ultitools-api-%s.jar" % VERSION)), self.retained_digest(PAYLOADS["primary"]))
        uploaded_pom = ghp / ("ultitools-api-%s.pom" % VERSION)
        self.assertEqual(sha256_file(uploaded_pom), self.retained_digest(GHP_POM))
        # The uploaded POM names the coordinate it is uploaded to, or Gradle rejects the module metadata.
        root = parse_local_pom(uploaded_pom.read_bytes())
        self.assertEqual((root.findtext("m:groupId", "", POM_NS), root.findtext("m:artifactId", "", POM_NS),
                          root.findtext("m:version", "", POM_NS)), ("com.ultikits", "ultitools-api", VERSION))
        ghp_reads = [e for e in self.fixture.entries("https") if "maven.pkg.github.com" in e["url"]]
        self.assertTrue(ghp_reads and all(e["auth"] and not e["auth_redirected"] for e in ghp_reads), ghp_reads)
        self.assertTrue(any(e["status"] == 200 for e in ghp_reads), "GitHub Packages was not read back")

        publishes = self.fixture.mvn_goal_calls("org.sonatype.central:central-publishing-maven-plugin:0.9.0:publish")
        self.assertEqual(len(publishes), 2, central.log)
        central_inputs = central.runner / "retained-inputs" / "UltiTools-API"
        kit_inputs = central.runner / "retained-inputs" / KIT
        argv = publishes[0]["argv"]
        self.assertEqual(argv[argv.index("-f") + 1],
                         str(central.runner / "central-helper-UltiTools-API" / "project-model" / "pom.xml"))
        joined = "\n".join(argv)
        self.assertRegex(joined, r"(?m)^-Dmaven\.ext\.class\.path=%s/.+\.jar$" % re.escape(str(central.runner)))
        self.assertRegex(joined, r"(?m)^-DretainedArtifacts\.properties=%s/.+$" % re.escape(str(central.runner)))
        for name in ("staging", "deferred", "output"):
            self.assertRegex(joined, r"(?m)^-D%sDirectory=%s/.+/%s$" % (name, re.escape(str(central.runner)), name))
        for expected in ("-DpublishingServerId=ultikits-sonatype", "-DautoPublish=false", "-DwaitUntil=uploaded",
                         "-Dchecksums=all"):
            self.assertIn(expected, argv)
        self.assertEqual(publishes[0]["credentials"]["SONATYPE_USERNAME"], True)
        real = self.fixture.entries("real-mvn")
        self.assertEqual(len(real), 2)
        self.assertTrue(all(run["assigned"] and run["offline_stop"] for run in real), central.log)
        kit_argv = publishes[1]["argv"]
        self.assertEqual(kit_argv[kit_argv.index("-f") + 1],
                         str(central.runner / ("central-helper-" + KIT) / "project-model" / "pom.xml"))
        published = self.fixture.state / "central-published"
        expected = {}
        for folder, payloads in ((central_inputs, PAYLOADS), (kit_inputs, KIT_PAYLOADS)):
            for name in payloads.values():
                expected[name] = sha256_file(folder / name)
                expected[name + ".asc"] = sha256_file(folder / (name + ".asc"))
                self.assertEqual(expected[name], self.retained_digest(name))
        self.assertEqual(digests(published), expected)
        self.assertEqual((published / KIT_PAYLOADS["pom"]).read_bytes(),
                         (self.release.checkout / "testkit/.flattened-pom.xml").read_bytes())
        self.assertEqual(set(p.name for p in ghp.iterdir()), {uploaded_pom.name, "ultitools-api-%s.jar" % VERSION})
        self.assertTrue(all(KIT not in entry["url"] for entry in ghp_reads))
        for name in RETAINED:
            self.assertEqual(sha256_file(gh_inputs / name), self.retained_digest(name))
        verify = subprocess.run([REAL_GPG, "--homedir", str(self.fixture.gnupg), "--batch",
                                 "--verify", str(central_inputs / (PAYLOADS["primary"] + ".asc")),
                                 str(central_inputs / PAYLOADS["primary"])], stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE)
        self.assertEqual(verify.returncode, 0)
        self.assertEqual(central.log.count("RECHECK=ok"), 2, central.log)
        self.assert_no_lifecycle_build()

    def test_missing_or_mutated_asset_blocks_both_jobs_before_any_write(self):
        def remove_sources(assets):
            os.unlink(str(assets / PAYLOADS["sources"]))

        def remove_panel(assets):
            (assets / PACKS[0]).unlink()

        def remove_demo(assets):
            (assets / DEMO).unlink()

        def mutate_controls(assets):
            flip_byte(assets / PACKS[1])

        def extra_pack(assets):
            (assets / "ultitools-dialog-old.zip").write_bytes(b"unexpected")

        def mutate_primary(assets):
            flip_byte(assets / PAYLOADS["primary"])

        def mutate_pom(assets):
            flip_pom_comment(assets / PAYLOADS["pom"])

        def mutate_github_packages_pom(assets):
            flip_pom_comment(assets / GHP_POM)

        def mutate_manifest(assets):
            path = assets / MANIFEST
            os.chmod(str(path), 0o644)
            path.write_bytes(path.read_bytes().replace(b'"schema_version": 1', b'"schema_version": 1 '))

        def remove_kit_manifest(assets):
            (assets / KIT_MANIFEST).unlink()

        def mutate_kit_version(assets):
            path = assets / KIT_MANIFEST
            path.write_bytes(path.read_bytes().replace(('"version": "%s"' % VERSION).encode(),
                                                       b'"version": "9.9.9"'))

        for label, mutate in (("remove_sources", remove_sources), ("mutate_primary", mutate_primary),
                              ("remove_panel", remove_panel), ("remove_demo", remove_demo), ("mutate_controls", mutate_controls),
                              ("extra_pack", extra_pack),
                              ("mutate_pom", mutate_pom), ("mutate_github_packages_pom", mutate_github_packages_pom),
                              ("mutate_manifest", mutate_manifest), ("missing_testkit_manifest", remove_kit_manifest),
                              ("mismatched_testkit_version", mutate_kit_version)):
            with self.subTest(case=label):
                fixture = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-" + label, dir=self.tmp))
                self.fixture = fixture
                mutate(fixture.state / "release-assets")
                for job in ("publish-github", "publish-central"):
                    result = fixture.run(job)
                    self.assertEqual(result.status, "failure", result.log)
                    self.assertEqual(self.failed_step(result), "📥 Download and verify the retained release files",
                                     result.log)
                self.assertEqual(fixture.mvn_goal_calls(DEPLOY_FILE_GOAL), [])
                self.assertEqual(fixture.entries("real-mvn"), [])
                self.assertFalse((fixture.state / "ghp").exists())
                self.assert_no_lifecycle_build()
                kill_agent(fixture.gnupg)

    def test_source_head_mismatch_blocks_both_jobs(self):
        self.fixture.head = self.release.base_head
        for job in ("publish-github", "publish-central"):
            result = self.fixture.run(job)
            self.assertEqual(result.status, "failure", result.log)
            self.assertEqual(self.failed_step(result), "📥 Download and verify the retained release files")
            self.assertIn("source_head_mismatch", result.log)
        self.assertEqual(self.fixture.mvn_goal_calls(DEPLOY_FILE_GOAL), [])
        self.assertEqual(self.fixture.entries("real-mvn"), [])

    def test_identical_remotes_are_reconciled_and_different_or_unreadable_remotes_refused(self):
        ghp = self.fixture.state / "ghp"
        ghp.mkdir()
        shutil.copyfile(str(self.release.retained / PAYLOADS["primary"]), str(ghp / ("ultitools-api-%s.jar" % VERSION)))
        shutil.copyfile(str(self.release.retained / GHP_POM), str(ghp / ("ultitools-api-%s.pom" % VERSION)))
        github = self.fixture.run("publish-github")
        self.assertEqual(github.status, "success", github.log)
        self.assertEqual(self.fixture.mvn_goal_calls(DEPLOY_FILE_GOAL), [])
        for artifact, payloads in (("UltiTools-API", PAYLOADS), (KIT, KIT_PAYLOADS)):
            (self.fixture.state / "portal-published" / artifact).touch()
            for role in ("primary", "pom"):
                name = payloads[role]
                shutil.copyfile(str(self.release.retained / name), str(self.fixture.state / "central" / name))
        central = self.fixture.run("publish-central")
        self.assertEqual(central.status, "success", central.log)
        self.assertEqual(self.fixture.entries("real-mvn"), [])
        self.assertFalse(list((central.runner / "retained-inputs").rglob("*.asc")), "signed although published")

        different = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-diff", dir=self.tmp))
        (different.state / "portal-published" / "UltiTools-API").touch()
        (different.state / "central" / PAYLOADS["primary"]).write_bytes(b"other bytes")
        (different.state / "central" / PAYLOADS["pom"]).write_bytes(b"<project/>")
        (different.state / "ghp").mkdir()
        (different.state / "ghp" / ("ultitools-api-%s.jar" % VERSION)).write_bytes(b"other bytes")
        for job in ("publish-github", "publish-central"):
            result = different.run(job)
            self.assertEqual(result.status, "failure", result.log)
            self.assertIn("remote_", result.log)
        self.assertEqual(different.mvn_goal_calls(DEPLOY_FILE_GOAL), [])
        self.assertEqual(different.entries("real-mvn"), [])
        kill_agent(different.gnupg)

        outage = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-outage", dir=self.tmp))
        outage.extra_env["FAKE_CENTRAL_STATUS"] = "503"
        result = outage.run("publish-central")
        self.assertEqual(result.status, "failure", result.log)
        self.assertEqual(outage.entries("real-mvn"), [])
        kill_agent(outage.gnupg)

    def test_framework_only_publishes_exactly_one_central_deployment(self):
        assets = self.fixture.state / "release-assets"
        path = assets / MANIFEST
        manifest = json.loads(path.read_text())
        manifest["testkit_skip"] = {
            "coordinate": f"com.ultikits:ultitools-testkit:{VERSION}", "reason": "Urgent fix", "backfill": "pending",
        }
        path.write_text(json.dumps(manifest, indent=2, sort_keys=True, ensure_ascii=True) + "\n")
        for name in [KIT_MANIFEST] + list(KIT_PAYLOADS.values()):
            (assets / name).unlink()

        result = self.fixture.run_release()
        for key in ("validate", "publish-central", "publish-github"):
            self.assertEqual(result[key].status, "success", result[key].log)
        publishes = self.fixture.mvn_goal_calls("org.sonatype.central:central-publishing-maven-plugin:0.9.0:publish")
        self.assertEqual(len(publishes), 1)
        self.assertIn("central-helper-UltiTools-API", " ".join(publishes[0]["argv"]))
        self.assertEqual(len(self.fixture.mvn_goal_calls(DEPLOY_FILE_GOAL)), 1)
        self.assertTrue((self.fixture.state / "central-published" / PAYLOADS["primary"]).is_file())
        self.assertFalse((self.fixture.state / "central-published" / KIT_PAYLOADS["primary"]).exists())
        self.assert_no_lifecycle_build()

    def test_central_retries_only_the_missing_testkit_while_repo1_lags(self):
        for replica in ("absent", "partial"):
            with self.subTest(repo1=replica):
                self.fixture = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-lag", dir=self.tmp))
                state = self.fixture.state
                (state / "portal-published" / "UltiTools-API").touch()
                if replica == "partial":
                    name = PAYLOADS["primary"]
                    shutil.copyfile(self.release.retained / name, state / "central" / name)
                result = self.fixture.run("publish-central")
                self.assertEqual(result.status, "success", result.log)
                events = self.fixture.entries("portal")
                self.assertEqual([(e["artifact"], e["published"]) for e in events if e["operation"] == "published"],
                                 [("UltiTools-API", True), (KIT, False)])
                for operation in ("upload", "publish"):
                    self.assertEqual([e["artifact"] for e in events if e["operation"] == operation], [KIT])
                self.assertEqual(set(digests(state / "central-published")), set(KIT_PAYLOADS.values()) |
                                 {name + ".asc" for name in KIT_PAYLOADS.values()})
                self.assertEqual(len(self.fixture.entries("real-mvn")), 1)
                self.assert_no_lifecycle_build()

    def test_central_validates_both_deployments_before_publishing_either(self):
        result = self.fixture.run("publish-central")
        self.assertEqual(result.status, "success", result.log)
        events = self.fixture.entries("portal")
        uploads = [(i, e) for i, e in enumerate(events) if e["operation"] == "upload"]
        self.assertEqual([(e["artifact"], e["publishingType"]) for _, e in uploads],
                         [("UltiTools-API", "USER_MANAGED"), (KIT, "USER_MANAGED")])
        status = [i for i, e in enumerate(events) if e["operation"] == "status"]
        self.assertLess(uploads[-1][0], status[0], events)
        publish = [i for i, e in enumerate(events) if e["operation"] == "publish"]
        self.assertEqual([events[i]["artifact"] for i in publish], ["UltiTools-API", KIT])
        for expected in ("VALIDATED", "PUBLISHED"):
            self.assertEqual([e["artifact"] for e in events if e.get("state") == expected], ["UltiTools-API", KIT])
        self.assertTrue(all(i < publish[0] for i, e in enumerate(events) if e.get("state") == "VALIDATED"))

    def test_kit_validation_failure_drops_both_deployments_without_publishing(self):
        self.fixture.extra_env["FAKE_CENTRAL_VALIDATION_FAIL"] = KIT
        result = self.fixture.run("publish-central")
        self.assertEqual(result.status, "failure", result.log)
        self.assertFalse((self.fixture.state / "central-published").exists(), result.log)
        events = self.fixture.entries("portal")
        self.assertIn((KIT, "FAILED"), [(e["artifact"], e.get("state")) for e in events])
        self.assertEqual([e for e in events if e["operation"] == "publish"], [])
        self.assertEqual({e["artifact"] for e in events if e["operation"] == "drop"}, {"UltiTools-API", KIT})
        self.assertEqual(list((self.fixture.state / "central-deployments").iterdir()), [])
        self.assertIn("validation", result.log.lower())
        self.assertIn("FAILED", result.log)

    def test_publish_refusal_does_not_prevent_the_other_validated_deployment(self):
        self.fixture.extra_env["FAKE_CENTRAL_PUBLISH_REFUSED"] = "UltiTools-API"
        results = self.fixture.run_release()
        self.assertEqual(results["publish-central"].status, "failure", results["publish-central"].log)
        self.assertEqual(results["publish-github"].status, "skipped")
        events = self.fixture.entries("portal")
        self.assertEqual([e["artifact"] for e in events if e["operation"] == "publish"], ["UltiTools-API", KIT])
        self.assertTrue((self.fixture.state / "portal-published" / KIT).is_file())
        self.assertFalse((self.fixture.state / "portal-published" / "UltiTools-API").exists())

    def test_unknown_portal_publication_state_blocks_upload(self):
        self.fixture.extra_env["FAKE_PORTAL_BAD_PUBLISHED"] = KIT
        result = self.fixture.run("publish-central")
        self.assertEqual(result.status, "failure", result.log)
        self.assertFalse(self.fixture.entries("real-mvn"))
        self.assertIn("published", result.log)

    def test_partial_testkit_coordinate_stops_central_before_writing_the_framework(self):
        name = KIT_PAYLOADS["primary"]
        shutil.copyfile(self.release.retained / name, self.fixture.state / "central" / name)
        result = self.fixture.run("publish-central")
        self.assertEqual(result.status, "failure", result.log)
        self.assertIn("remote_partial", result.log)
        self.assertEqual(self.fixture.entries("mvn"), [])
        self.assertEqual(self.fixture.entries("real-mvn"), [])
        self.assertFalse((self.fixture.state / "central-published").exists())

    def test_central_variable_and_key_expiry_guards_are_kept(self):
        self.fixture.vars = {}
        skipped = self.fixture.run("publish-central")
        self.assertEqual(skipped.status, "skipped")
        expired = PublishWorkflowFixture(self.release, tempfile.mkdtemp(prefix="wf-expired", dir=self.tmp))
        gnupg = expired.gnupg
        kill_agent(gnupg)
        shutil.rmtree(str(gnupg))
        make_key(gnupg, "Expired Fixture <expired@example.invalid>", expired=True)
        result = expired.run("publish-central")
        self.assertEqual(result.status, "failure", result.log)
        self.assertEqual(self.failed_step(result), "🔑 Check GPG key expiry", result.log)
        self.assertIn("2020-01-02", result.log)   # the expiry date: it fails as expired, not as a missing key
        self.assertNotIn("Download and verify", "".join(n for n, o, _ in result.steps if o == "success"))
        self.assertEqual(expired.entries("real-mvn"), [])
        kill_agent(gnupg)

    def test_workflow_structure_keeps_guards_and_drops_rebuild_and_duplicate_docs_issue(self):
        workflow = load_workflow(PUBLISH_WORKFLOW)
        jobs = workflow["jobs"]
        self.assertEqual(sorted(jobs), ["publish-central", "publish-github", "publish-hangar", "validate"])
        self.assertEqual(jobs["publish-hangar"]["permissions"], {"contents": "read"})
        self.assertEqual(str(jobs["publish-central"].get("if", "")).replace(" ", ""),
                         "${{vars.PUBLISH_TO_CENTRAL=='true'}}")
        self.assertEqual(jobs["publish-github"]["permissions"], {"contents": "read", "packages": "write"})
        self.assertEqual(jobs["publish-central"]["permissions"], {"contents": "read"})
        runs = "\n".join(s.get("run") or "" for job in jobs.values() for s in job["steps"])
        for forbidden in ("gh issue create", "gh release upload", "versions:set", "clean verify", "mvn -B deploy ",
                          "--clobber", "generatePom=true"):
            self.assertNotIn(forbidden, runs)
        central_names = [s.get("name") or "" for s in jobs["publish-central"]["steps"]]
        expiry = [i for i, n in enumerate(central_names) if "expiry" in n.lower()]
        publish = [i for i, n in enumerate(central_names) if "Publish" in n]
        self.assertEqual(len(expiry), 1)
        self.assertTrue(publish and expiry[0] < publish[0])
        for job in jobs.values():
            for step in job["steps"]:
                holds = [v for v in (step.get("env") or {}).values() if "secrets." in str(v)]
                if holds and step.get("run"):
                    self.assertTrue(any(word in step["run"] for word in ("mvn", "gpg", "repository-state", "hangar_upload.py")),
                                    "%s receives a secret it does not use" % step.get("name"))


if __name__ == "__main__":
    unittest.main()
