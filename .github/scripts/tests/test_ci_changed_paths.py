"""Real Git range controls and structural checks for the required main-only CI check."""

import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import test_publish_workflows

from test_publish_workflows import SCRIPTS, WORKFLOWS, WorkflowParser, condition_holds, fixture_git, fixture_git_env, load_workflow, step_named, workflow_files


FIRST_PARTY_WORKFLOWS = "UltiKits/ci-workflows/.github/workflows/"
USES_KEY = r'''(?:\buses|'uses'|"uses")\s*:'''
FIRST_PARTY_MAIN_USES = re.compile(rf"\s*{USES_KEY}\s+{re.escape(FIRST_PARTY_WORKFLOWS)}[^/@\s]+@main\s*")


class ChangedPathsTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="ci-paths-")
        self.root = Path(self.temporary.name)
        self.home = self.root / "home"
        self.home.mkdir()
        self.git("init", "-q")
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.base = self.commit("README.md")

    def tearDown(self):
        self.temporary.cleanup()

    def git(self, *args):
        return fixture_git(self.root, self.home, *args)

    def commit(self, path, text="fixture"):
        target = self.root / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)
        self.git("add", "--", path)
        self.git("commit", "-qm", "fixture")
        return self.git("rev-parse", "HEAD")

    def classify(self, event, before=None, head=None, payload=None, ok=True, full="false"):
        event_file = self.root / "event.json"
        event_file.write_text(json.dumps(payload if payload is not None else {"before": before or self.base}))
        output = self.root / "output.txt"
        output.unlink(missing_ok=True)
        env = dict(fixture_git_env(self.home), GITHUB_EVENT_NAME=event, GITHUB_SHA=head or self.git("rev-parse", "HEAD"),
                   GITHUB_EVENT_PATH=str(event_file), GITHUB_OUTPUT=str(output), FULL_CI=full)
        process = subprocess.run([sys.executable, "-I", str(SCRIPTS / "ci_changed_paths.py")],
                                 cwd=self.root, env=env, capture_output=True, text=True)
        if not ok:
            self.assertNotEqual(process.returncode, 0, process.stdout + process.stderr)
            self.assertFalse(output.exists())
            return {}
        self.assertEqual(process.returncode, 0, process.stdout + process.stderr)
        return dict(line.split("=", 1) for line in output.read_text().splitlines())

    def test_full_verification_ignores_diff_even_without_a_readable_base(self):
        for event in ("schedule", "workflow_dispatch", "push"):
            self.assertEqual(self.classify(event, before="f" * 40, full="true"),
                             {"build": "true", "tooling": "true", "product": "true"})

    def test_merge_group_range(self):
        self.commit("pom.xml")
        head = self.commit("README.md", "docs")
        event = {"merge_group": {"base_sha": self.base, "head_sha": head}}
        self.assertEqual(self.classify("merge_group", payload=event),
                         {"product": "true", "build": "true", "tooling": "true"})

    def test_docs_only_push_is_fast(self):
        self.commit("CONTRIBUTING.md", "new docs")
        self.assertEqual(self.classify("push"), {"product": "false", "build": "false", "tooling": "false"})

    def test_entire_push_range_not_just_last_commit(self):
        self.commit("src/main/java/Example.java")
        self.commit("CONTRIBUTING.md", "last commit is docs")
        self.assertEqual(self.classify("push"), {"product": "true", "build": "true", "tooling": "false"})

    def test_testkit_source_change_is_product(self):
        self.commit("testkit/src/main/java/Example.java")
        self.assertEqual(self.classify("push"), {"product": "true", "build": "true", "tooling": "false"})

    def test_testkit_pom_change_is_product(self):
        self.commit("testkit/pom.xml")
        self.assertEqual(self.classify("push"), {"product": "true", "build": "true", "tooling": "true"})

    def test_demo_pom_change_runs_tooling_without_publishing(self):
        self.commit("examples/demo-module/pom.xml")
        self.assertEqual(self.classify("push"), {"product": "false", "build": "true", "tooling": "true"})

    def test_tooling_requires_the_exact_pom_filename(self):
        self.commit("docs/notpom.xml")
        self.assertEqual(self.classify("push")["tooling"], "false")

    def test_compatibility_release_inputs_run_tooling_without_publishing(self):
        for path in ("COMPATIBILITY.md", "compatibility/section-order.json", "compatibility/7.5.md"):
            with self.subTest(path=path):
                before = self.git("rev-parse", "HEAD")
                self.commit(path)
                result = self.classify("push", before=before)
                self.assertEqual(result["tooling"], "true")
                self.assertEqual(result["product"], "false")

    def test_both_sides_of_the_readme_example_check_run_tooling(self):
        demo = "examples/demo-module/src/main/"
        cases = {"README.md": ("false", "true"), "README.zh-CN.md": ("false", "true"),
                 "examples/demo-module/README.md": ("false", "true"),
                 demo + "java/org/example/ultitools/demo/report/ReportCommand.java": ("true", "true"),
                 demo + "resources/messages/zh.yml": ("true", "true"),
                 "examples/external-plugin/README.md": ("false", "false"), "docs/README.md": ("false", "false")}
        for path, (build, tooling) in cases.items():
            with self.subTest(path=path):
                before = self.git("rev-parse", "HEAD")
                self.commit(path, "changed example")
                self.assertEqual(self.classify("push", before=before),
                                 {"product": "false", "build": build, "tooling": tooling})

    def test_test_only_change_builds_but_does_not_publish(self):
        self.commit("src/test/java/ExampleTest.java")
        self.assertEqual(self.classify("push"), {"product": "false", "build": "true", "tooling": "false"})

    def test_packaged_docs_and_migration_data_trigger_snapshot_build(self):
        cases = {"src/main/agent-docs/README.md": True,
                 "compatibility/migrations.json": True,
                 "compatibility/migrations.schema.json": False,
                 "compatibility/deprecations.json": False}
        for path, product in cases.items():
            with self.subTest(path=path):
                before = self.git("rev-parse", "HEAD")
                self.commit(path)
                self.assertEqual(self.classify("push", before=before),
                                 {"product": str(product).lower(), "build": "true", "tooling": "false"})

    def test_tooling_changes_run_both_lanes(self):
        for path in (".github/scripts/new.py", ".github/workflows/new.yml", "pom.xml"):
            with self.subTest(path=path):
                before = self.git("rev-parse", "HEAD")
                self.commit(path)
                self.assertEqual(self.classify("push", before=before),
                                 {"product": str(path == "pom.xml").lower(), "build": "true", "tooling": "true"})

    def test_only_plain_documentation_uses_the_fast_path(self):
        cases = {"README.md": False, "compatibility/7.5.md": False,
                 "compatibility/archive/6.x/README.md": True, "guide/setup.md": False, "docs/diagram.png": False,
                 ".github/dependabot.yml": True, ".github/pull_request_template.md": True,
                 "compatibility/deprecations.json": True, "compatibility/DEPRECATIONS.md": True,
                 "compatibility/records/6.3.0.md": True, "DEPRECATIONS.md": True, "PROJECT.md": True,
                 "src/test/resources/config-golden/MANIFEST.md": True,
                 "src/test/resources/framework-config/MANIFEST.md": True,
                 "src/main/resources/README.md": True, "src/README.md": True,
                 "LICENSE": True, ".mvn/maven.config": True, "diagram.png": True,
                 "docs/script.py": True}
        for path, build in cases.items():
            with self.subTest(path=path):
                before = self.git("rev-parse", "HEAD")
                self.commit(path, "changed documentation or build input")
                self.assertEqual(self.classify("push", before=before)["build"], str(build).lower())

    def test_plain_docs_cannot_hide_an_asserted_markdown_change_in_the_range(self):
        self.commit("PROJECT.md")
        self.commit("README.md", "last commit is plain docs")
        self.assertEqual(self.classify("push")["build"], "true")

    def test_workflow_permission_and_dependabot_mutations_run_java_assertions(self):
        cases = ((".github/workflows/maven-ci.yml", "contents: read", "contents: write"),
                 (".github/dependabot.yml", 'target-branch: "main"', 'target-branch: "obsolete"'))
        for path, valid, invalid in cases:
            with self.subTest(path=path):
                original = (WORKFLOWS.parent.parent / path).read_text()
                self.assertIn(valid, original, "positive control: mutation must change the actual configuration")
                before = self.commit(path, original)
                self.commit(path, original.replace(valid, invalid, 1))
                result = self.classify("pull_request", payload={
                    "pull_request": {"base": {"sha": before}, "head": {"sha": self.git("rev-parse", "HEAD")}}})
                self.assertEqual(result["build"], "true", "the Java configuration assertions must run")

    def test_product_deletion_and_rename_out_of_scope_still_build(self):
        before = self.commit("src/main/java/Example.java")
        self.git("mv", "src/main/java/Example.java", "Example.java")
        self.git("commit", "-qm", "move out of product")
        self.assertEqual(self.classify("push", before=before)["product"], "true")
        before = self.commit("pom.xml")
        self.git("rm", "pom.xml")
        self.git("commit", "-qm", "remove pom")
        self.assertEqual(self.classify("push", before=before)["product"], "true")

    def test_new_branch_zero_before_uses_full_tree(self):
        self.commit("pom.xml")
        self.assertEqual(self.classify("push", before="0" * 40)["product"], "true")

    def test_pr_compares_merge_base_not_unrelated_base_changes(self):
        self.git("checkout", "-qb", "feature")
        head = self.commit("CONTRIBUTING.md", "feature docs")
        self.git("checkout", "-qb", "trunk", self.base)
        base = self.commit("src/main/java/Unrelated.java")
        payload = {"pull_request": {"base": {"sha": base}, "head": {"sha": head}}}
        self.assertEqual(self.classify("pull_request", payload=payload),
                         {"product": "false", "build": "false", "tooling": "false"})

    def test_unreadable_or_malformed_endpoints_fail_closed(self):
        for before in ("f" * 40, "HEAD~1", "--help", None):
            with self.subTest(before=before):
                self.classify("push", payload={"before": before}, ok=False)
        self.classify("schedule", ok=False)

    def test_manual_dispatch_can_request_product_build(self):
        self.assertEqual(self.classify("workflow_dispatch")["product"], "true")


class FixtureGitIsolationTests(unittest.TestCase):
    def test_new_fixtures_ignore_contributor_signing_and_hooks(self):
        targets = ("test_ci_changed_paths.ChangedPathsTests.test_docs_only_push_is_fast",
                   "test_publish_workflows.SnapshotPublishTests.test_docs_only_push_does_not_even_evaluate_the_version")
        runner = ("import sys, unittest; sys.path.insert(0, sys.argv[1]); "
                  "unittest.main(module=None, argv=['unittest', sys.argv[2]], verbosity=2)")
        for pollution in ("global-signing", "global-hooks", "environment-signing", "environment-hooks"):
            for target in targets:
                with self.subTest(pollution=pollution, target=target), tempfile.TemporaryDirectory(prefix="git-pollution-") as folder:
                    root = Path(folder)
                    home = root / "home"
                    home.mkdir()
                    marker = root / "unexpected-execution"
                    failing = root / "unavailable-signer"
                    failing.write_text("#!/bin/sh\nprintf 'reached\\n' >> '" + str(marker) + "'\nexit 73\n")
                    failing.chmod(0o700)
                    hooks = root / "hooks"
                    hooks.mkdir()
                    hook = hooks / "pre-commit"
                    hook.write_bytes(failing.read_bytes())
                    hook.chmod(0o700)
                    config = root / "contributor.gitconfig"
                    config.touch()
                    base = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(home),
                            "GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": str(config),
                            "GIT_AUTHOR_NAME": "Fixture", "GIT_AUTHOR_EMAIL": "fixture@example.invalid",
                            "GIT_COMMITTER_NAME": "Fixture", "GIT_COMMITTER_EMAIL": "fixture@example.invalid"}
                    if pollution.endswith("signing"):
                        settings = {"commit.gpgsign": "true", "tag.gpgsign": "true", "gpg.program": str(failing)}
                    else:
                        settings = {"core.hooksPath": str(hooks)}
                    env = dict(base)
                    for index, (key, value) in enumerate(settings.items()):
                        if pollution.startswith("global"):
                            subprocess.run(["git", "config", "--file", str(config), key, value], env=base, check=True)
                        else:
                            env["GIT_CONFIG_KEY_%d" % index] = key
                            env["GIT_CONFIG_VALUE_%d" % index] = value
                    if pollution.startswith("environment"):
                        env["GIT_CONFIG_COUNT"] = str(len(settings))
                    # Positive control: this exact subprocess-only pollution really blocks a normal commit.
                    control = root / "control"
                    control.mkdir()
                    subprocess.run(["git", "init", "-q"], cwd=control, env=base, check=True)
                    blocked = subprocess.run(["git", "commit", "--allow-empty", "-qm", "control"],
                                             cwd=control, env=env, capture_output=True, text=True)
                    self.assertNotEqual(blocked.returncode, 0, pollution)
                    self.assertTrue(marker.exists(), blocked.stderr)
                    marker.unlink()
                    before = config.read_bytes()
                    process = subprocess.run([sys.executable, "-B", "-I", "-c", runner, str(SCRIPTS / "tests"), target],
                                             cwd=root, env=env, capture_output=True, text=True)
                    self.assertEqual(process.returncode, 0, process.stdout + process.stderr)
                    self.assertFalse(marker.exists(), "fixture must not execute contributor signer/hooks")
                    self.assertEqual(config.read_bytes(), before, "fixture must not rewrite contributor configuration")


class MainOnlyWorkflowTests(unittest.TestCase):
    def test_pr_spec_runs_for_pull_requests_with_read_only_permissions(self):
        workflow = load_workflow(WORKFLOWS / 'pr-spec.yml')
        self.assertEqual(set(workflow['on']), {'pull_request', 'merge_group'})
        self.assertEqual(workflow['permissions'], {'contents': 'read', 'issues': 'read', 'pull-requests': 'read'})
        self.assertTrue(all('permissions' not in job for job in workflow['jobs'].values()))

    def test_required_check_validates_the_actual_uat_checklist_on_every_change(self):
        job = load_workflow(WORKFLOWS / 'maven-ci.yml')['jobs']['test']
        check, = [step for step in job['steps'] if step.get('run') ==
                  'python3 -I .github/scripts/check-uat-checklist.py']
        self.assertNotIn('if', check)
        self.assertNotIn('continue-on-error', check)

    def test_required_check_resolves_documentation_links_on_every_change(self):
        job = load_workflow(WORKFLOWS / 'maven-ci.yml')['jobs']['test']
        check, = [step for step in job['steps'] if step.get('run') ==
                  'python3 -I .github/scripts/tests/test_compatibility_pages.py']
        self.assertNotIn('if', check)
        self.assertNotIn('continue-on-error', check)

    def test_maven_cache_keys_are_scoped_to_each_job(self):
        jobs = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]
        prefix = "maven-${{ runner.os }}-${{ runner.arch }}-${{ github.job }}-"
        for name in ("test", "real-mysql", "unit-1", "unit-2", "unit-3", "tooling-1", "tooling-2"):
            domain = {"unit": "test", "tooling": "release-tooling"}.get(name.split("-")[0], "${{ github.job }}")
            cache_prefix = prefix.replace("${{ github.job }}", domain)
            with self.subTest(job=name):
                job = jobs[name]
                setups = [step for step in job["steps"]
                          if step.get("uses", "").startswith("actions/setup-java@")]
                self.assertEqual(len(setups), 1)
                setup = setups[0]
                self.assertNotEqual(setup["with"].get("cache"), "maven")
                cache = step_named(job, "Cache Maven repository")
                action = "actions/cache/restore@" if name == "test" else "actions/cache@"
                self.assertTrue(cache["uses"].startswith(action))
                self.assertEqual(cache["with"]["path"], "~/.m2/repository")
                self.assertEqual(cache["with"]["key"],
                                 cache_prefix + "${{ hashFiles('pom.xml', '.github/scripts/setup-pinned-maven.sh') }}")
                self.assertEqual(cache["with"].get("restore-keys"), cache_prefix)
                if name.startswith("unit-"):
                    self.assertEqual(cache["if"], setup["if"] + " && env.PART == '1'")
                    restore = step_named(job, "Restore Maven repository")
                    self.assertEqual(restore["if"], setup["if"] + " && env.PART != '1'")
                    self.assertTrue(restore["uses"].startswith("actions/cache/restore@"))
                    self.assertEqual(restore["with"], cache["with"])
                else:
                    self.assertEqual(cache.get("if"), setup.get("if"))

    def test_root_integration_report_check_runs_after_verify_before_coverage_gate(self):
        jobs = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]
        self.assertIn("unit-1", jobs["test"]["needs"])
        job = jobs["unit-1"]
        steps = job["steps"]
        build = step_named(job, "🧪 Build & Test with Coverage")
        check = step_named(job, "Check that every root project integration test ran")
        self.assertIn('if [[ "$PART" == 1 ]]; then\n  mvn -B verify -Dtest="$classes"', build["run"])
        self.assertEqual(check["run"], "python3 -I .github/scripts/check_testkit_integration_tests.py "
                         "--source src/test/java --reports target/failsafe-reports")
        self.assertEqual(check["if"], "steps.changes.outputs.build == 'true' && env.PART == '1'")
        self.assertEqual(steps.index(check), steps.index(build) + 1)
        self.assertLess(steps.index(check), steps.index(step_named(job, "Upload unit evidence")))

    def test_coverage_floor_uses_combined_framework_execution_data(self):
        workflow = load_workflow(WORKFLOWS / "maven-ci.yml")
        test_job = workflow["jobs"]["test"]
        steps = test_job["steps"]
        build = step_named(test_job, "Download unit evidence")
        combined = step_named(test_job, "Combine coverage sessions")
        coverage = step_named(test_job, "Check combined line coverage")
        self.assertEqual(coverage["if"], "steps.changes.outputs.build == 'true'")
        self.assertLess(steps.index(build), steps.index(combined))
        upload = step_named(test_job, "📤 Upload Coverage Report")
        self.assertLess(steps.index(combined), steps.index(upload))
        for name in ("📤 Upload Coverage Report", "Reconcile unit reports",
                     "Verification instrument self-tests"):
            with self.subTest(step=name):
                self.assertLess(steps.index(step_named(test_job, name)), steps.index(coverage))
        self.assertEqual(coverage["run"].splitlines(), [
            "test -s target/jacoco.exec",
            "mvn -B jacoco:check@check",
        ])

    def test_build_and_publication_workflows_use_jdk25(self):
        expected = {"maven-ci.yml": 19, "publish-packages.yml": 2,
                    "random-order-tests.yml": 1, "snapshot-publish.yml": 1}
        for name, count in expected.items():
            with self.subTest(workflow=name):
                workflow = load_workflow(WORKFLOWS / name)
                setups = [step for job in workflow["jobs"].values() for step in job["steps"]
                          if step.get("uses", "").startswith("actions/setup-java@")]
                self.assertEqual(len(setups), count)
                for setup in setups:
                    # The last version is the default one. Only the run on the oldest Paper uses its Java.
                    oldest = setup.get("name") == "Set up JDK 21"
                    self.assertEqual(setup["with"]["java-version"].split()[-1], "21" if oldest else "25")
                    self.assertEqual(setup["with"]["distribution"], "temurin")

    def test_main_job_always_reports_and_heavy_steps_are_gated(self):
        workflow = load_workflow(WORKFLOWS / "maven-ci.yml")
        self.assertEqual(workflow["on"], {"workflow_call": None, "merge_group": {"types": ["checks_requested"]},
                                          "push": {"branches": ["main", "release/**"]},
                                          "pull_request": {"branches": ["main", "release/**"]}})
        job = workflow["jobs"]["test"]
        self.assertEqual(job["name"], "${{ needs.queue.result == 'success' && needs.queue.outputs.skip == 'true' && 'Reused / ' || '' }}🧪 Test & Coverage")
        self.assertEqual(job["if"], "${{ always() && !cancelled() && (github.event_name != 'push' || github.ref != 'refs/heads/main' || "
                                    "needs.queue.result != 'success' || needs.queue.outputs.skip != 'true') }}")
        self.assertEqual(job["needs"], ["queue", "unit-1", "unit-2", "unit-3", "oldest-1", "oldest-2", "oldest-3"])
        for name in ("☕ Set up JDK 25", "Download unit evidence", "Reconcile unit reports", "Combine coverage sessions",
                     "📤 Upload Coverage Report"):
            self.assertEqual(step_named(job, name)["if"], "steps.changes.outputs.build == 'true'")
        worker = workflow["jobs"]["unit-2"]
        self.assertIn("unit-2", job["needs"])
        self.assertEqual(step_named(worker, "CJK Comment/Javadoc Scope Gate")["if"], "env.PART == '2'")
        isolated = step_named(worker, "🧪 Run isolated-tagged tests")
        self.assertEqual(isolated["if"], "steps.changes.outputs.build == 'true' && env.PART == '2'")
        self.assertEqual(isolated["run"], "mvn -B test -Dgroups=isolated -DexcludedGroups=")
        preserve = step_named(worker, "Preserve regular reports")
        self.assertEqual(preserve["run"], "mv target/surefire-reports target/regular-surefire-reports")
        upload = step_named(worker, "Upload unit evidence")
        self.assertLess(worker["steps"].index(preserve), worker["steps"].index(isolated))
        self.assertLess(worker["steps"].index(isolated), worker["steps"].index(upload))
        self.assertIn("target/surefire-reports/", upload["with"]["path"])
        combined = step_named(job, "Combine coverage sessions")["run"]
        self.assertIn("for shard in unit-1 unit-2 unit-3; do", combined)
        self.assertIn('cat "target/shards/$shard/jacoco.exec" >> target/jacoco.exec', combined)
        self.assertIn("cp -R target/shards/unit-2/surefire-reports target/surefire-reports", combined)
        self.assertIn("mvn -B compile jacoco:report", combined)
        self.assertIn("target/regular-surefire-reports/", step_named(job, "📤 Upload Test Results")["with"]["path"])
        self.assertEqual(step_named(job, "Plain-documentation fast path")["if"], "steps.changes.outputs.build != 'true'")
        self.assertNotIn("build-snapshot", workflow["jobs"])
        self.assertFalse(any("badge" in str(step) or "Coverage Gate Check" in str(step) for step in job["steps"]))
        codacy = step_named(job, "📤 Upload Coverage to Codacy")
        self.assertEqual(codacy["if"],
                         "steps.changes.outputs.build == 'true' && "
                         "github.event_name == 'merge_group' || steps.changes.outputs.build == 'true' && "
                         "github.event_name == 'push' && github.ref == 'refs/heads/main' || "
                         "steps.changes.outputs.build == 'true' && env.CODACY_TOKEN_PRESENT == 'true' && "
                         "github.event_name == 'pull_request' && "
                         "github.event.pull_request.head.repo.full_name == github.repository")
        self.assertEqual(workflow["jobs"]["test"]["env"],
                         {"CODACY_TOKEN_PRESENT": "${{ secrets.CODACY_PROJECT_TOKEN != '' }}"})
        self.assertEqual(codacy["env"], {"CODACY_PROJECT_TOKEN": "${{ secrets.CODACY_PROJECT_TOKEN }}"})
        self.assertIn("/14.1.3/codacy-coverage-reporter-linux", codacy["run"])
        self.assertIn("sha256sum --check --strict", codacy["run"])
        self.assertIn('--commit-uuid "$GITHUB_SHA"', codacy["run"])
        self.assertNotIn("get.sh", codacy["run"])
        self.assertIn("--retry-all-errors", codacy["run"])
        self.assertLess(codacy["run"].index("sha256sum --check --strict"), codacy["run"].index('"$REPORTER" report'))
        cache = step_named(job, "📦 Cache Codacy Coverage Reporter")
        self.assertEqual(cache["if"], codacy["if"])
        self.assertRegex(cache["uses"], r"^actions/cache@[0-9a-f]{40}$")
        self.assertIn("14.1.3", cache["with"]["key"])
        self.assertIn("15c5f052207d27b8501ab5d5910c68c206ea70b0157ee1725132780530580875", cache["with"]["key"])
        for name, other in workflow["jobs"].items():
            for step in other["steps"]:
                if "CODACY_API_TOKEN" in str(step) or "CODACY_PROJECT_TOKEN" in str(step):
                    self.assertEqual(name, "test")
                    self.assertEqual(step, codacy)

    def test_codacy_guard_allows_only_built_main_pushes_and_same_repo_prs(self):
        guard = step_named(load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]["test"],
                           "📤 Upload Coverage to Codacy")["if"]
        for event in ("push", "merge_group", "pull_request", "workflow_dispatch", "schedule"):
            for ref in ("refs/heads/main", "refs/pull/725/merge"):
                for repository in ("UltiKits/UltiTools-Reborn", "contributor/fork"):
                    for build in ("true", "false"):
                      for token in ("true", "false"):
                        with self.subTest(event=event, ref=ref, repository=repository, build=build, token=token):
                            context = {"steps": {"changes": {"outputs": {"build": build}}},
                                       "env": {"CODACY_TOKEN_PRESENT": token},
                                       "github": {"event_name": event, "ref": ref,
                                                  "repository": "UltiKits/UltiTools-Reborn",
                                                  "event": {"pull_request": {"head": {"repo": {"full_name": repository}}}}}}
                            expected = build == "true" and (
                                event == "merge_group" or (event == "push" and ref == "refs/heads/main") or
                                (event == "pull_request" and token == "true" and
                                 repository == "UltiKits/UltiTools-Reborn"))
                            self.assertEqual(condition_holds(guard, context), expected)
        # Push events do not contain pull_request; short-circuit evaluation must still work.
        context = {"steps": {"changes": {"outputs": {"build": "true"}}}, "env": {"CODACY_TOKEN_PRESENT": "true"},
                   "github": {"event_name": "push", "ref": "refs/heads/main"}}
        self.assertTrue(condition_holds(guard, context))

    def test_codacy_upload_requires_main_push_token_but_skips_secret_free_prs(self):
        workflow = load_workflow(WORKFLOWS / "maven-ci.yml")
        guard = step_named(workflow["jobs"]["test"], "📤 Upload Coverage to Codacy")["if"]
        same_repo = {"head": {"repo": {"full_name": "UltiKits/UltiTools-Reborn"}}}
        cases = (
            ("same-repo PR, empty token", "pull_request", "refs/pull/725/merge", "dependabot-free-actor", "false", False),
            ("dependabot PR, empty token", "pull_request", "refs/pull/726/merge", "dependabot[bot]", "false", False),
            ("main push, token present", "push", "refs/heads/main", "maintainer", "true", True),
            ("main push, empty token must reach validation", "push", "refs/heads/main", "maintainer", "false", True),
        )
        for label, event, ref, actor, token, expected in cases:
            with self.subTest(label):
                context = {"steps": {"changes": {"outputs": {"build": "true"}}},
                           "env": {"CODACY_TOKEN_PRESENT": token},
                           "github": {"event_name": event, "ref": ref, "actor": actor,
                                      "repository": "UltiKits/UltiTools-Reborn",
                                      "event": {"pull_request": same_repo}}}
                self.assertEqual(condition_holds(guard, context), expected)

    def test_codacy_empty_token_fails_before_downloading_reporter(self):
        upload = step_named(load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]["test"],
                            "📤 Upload Coverage to Codacy")
        with tempfile.TemporaryDirectory(prefix="codacy-empty-token-") as folder:
            root = Path(folder)
            marker = root / "network-called"
            curl = root / "curl"
            curl.write_text("#!/bin/sh\nprintf called > \"$NETWORK_MARKER\"\nexit 97\n")
            curl.chmod(0o700)
            env = dict(os.environ, CODACY_PROJECT_TOKEN="", RUNNER_TEMP=folder,
                       NETWORK_MARKER=str(marker), PATH=folder + os.pathsep + os.environ["PATH"])
            process = subprocess.run(["bash", "-c", upload["run"]], env=env,
                                     capture_output=True, text=True)
            self.assertNotEqual(process.returncode, 0)
            self.assertIn("::error::CODACY_PROJECT_TOKEN is required for coverage upload", process.stdout + process.stderr)
            self.assertFalse(marker.exists(), "empty token must fail before a network request")

    def test_pr_concurrency_is_cancellable_but_each_push_has_its_own_group(self):
        concurrency = load_workflow(WORKFLOWS / "maven-ci.yml")["concurrency"]
        self.assertEqual(concurrency, {
            "group": "${{ github.workflow }}-${{ github.event_name == 'pull_request' && github.ref || github.sha }}",
            "cancel-in-progress": "${{ github.event_name == 'pull_request' }}"})
        self.assertNotIn("concurrency", load_workflow(WORKFLOWS / "snapshot-publish.yml"))

    def test_snapshot_main_only_and_product_range_guards(self):
        workflow = load_workflow(WORKFLOWS / "snapshot-publish.yml")
        self.assertEqual(workflow["on"]["push"], {"branches": ["main"]})
        job = workflow["jobs"]["snapshot-publish"]
        self.assertEqual(job["if"], "github.ref == 'refs/heads/main'")
        for name in ("Set up JDK 25", "Classify the project version"):
            self.assertEqual(step_named(job, name)["if"], "steps.changes.outputs.product == 'true'")
        self.assertEqual(step_named(job, "Deploy snapshot to Central")["if"],
                         "steps.changes.outputs.product == 'true' && steps.version.outputs.kind == 'snapshot'")
        self.assertEqual(step_named(job, "Classify changed paths")["run"],
                         "python3 -I .github/scripts/ci_changed_paths.py")

    def assert_workflow_policy(self, text, source):
        # The runner parser models job steps, not GPG's scalar trigger path list.
        parser = WorkflowParser("jobs:" + text.split("\njobs:", 1)[1])
        workflow = parser.parse()
        for job in workflow["jobs"].values():
            # GitHub rejects steps: on reusable-workflow caller jobs.
            if job.get("uses", "").startswith(FIRST_PARTY_WORKFLOWS) or job.get("uses") == "./.github/workflows/maven-ci.yml":
                continue
            self.assertIn("timeout-minutes", job, source)
            self.assertGreater(int(job["timeout-minutes"]), 0, source)
            for step in job["steps"]:
                if "uses" in step:
                    self.assertRegex(step["uses"], r"^[^@]+@[0-9a-f]{40}$")
                if str(step.get("uses", "")).startswith("actions/upload-artifact@"):
                    self.assertEqual(step["with"]["retention-days"], "7")
        for key, line in parser.mapping_lines:
            # Inline steps are outside the parser's block mapping subset.
            inline_uses = line.startswith("{") and re.search(r"(?:^\{|,)\s*" + USES_KEY, line)
            if line == "uses: ./.github/workflows/maven-ci.yml":
                continue
            if (key == "uses" or inline_uses) and not FIRST_PARTY_MAIN_USES.fullmatch(line):
                self.assertRegex(line, r"@[0-9a-f]{40} # v[0-9]+\.[0-9]+\.[0-9]+$")

    def test_all_workflow_jobs_have_timeouts_and_all_actions_are_pinned(self):
        for path in workflow_files(WORKFLOWS):
            self.assert_workflow_policy(path.read_text(), str(path))
        validate = load_workflow(WORKFLOWS / "publish-packages.yml")["jobs"]["validate"]
        self.assertEqual(validate["permissions"], {})

    def test_all_policy_scans_reject_invalid_yaml_workflows(self):
        release = test_publish_workflows.ReleaseValidationTests()
        cases = (
            (self.test_all_workflow_jobs_have_timeouts_and_all_actions_are_pinned,
             "uses: actions/checkout@main", "actions/checkout@main"),
            (release.test_maven_cache_identity_includes_the_maven_pin,
             "uses: actions/setup-java@main\n      with:\n        cache: maven", "setup-pinned-maven"),
            (release.test_staging_jobs_pin_maven_before_every_maven_run, "run: mvn test", "fixture.yaml"),
            (release.test_checkout_never_persists_credentials, "uses: actions/checkout@main", "fixture.yaml"),
        )
        with tempfile.TemporaryDirectory() as directory:
            root = shutil.copytree(WORKFLOWS, Path(directory) / "workflows")
            with patch(__name__ + ".WORKFLOWS", root), patch.object(test_publish_workflows, "WORKFLOWS", root):
                for scan, step, failure in cases:
                    with self.subTest(scan=scan.__name__):
                        (root / "fixture.yaml").write_text(
                            "name: Fixture\njobs:\n  fixture:\n    timeout-minutes: 1\n    steps:\n    - " + step + "\n",
                            encoding="utf-8")
                        with self.assertRaisesRegex(AssertionError, re.escape(failure)):
                            scan()

    def test_workflow_policy_checks_both_yaml_extensions(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            names = (".yaml", ".yml", "first.yml", "second.yaml")
            for name in (*names, "notes.txt"):
                (root / name).touch()
            (root / "directory.yml").mkdir()
            self.assertEqual(workflow_files(root), [root / name for name in names])

    def test_workflow_policy_does_not_read_statuses_permission_as_uses(self):
        caller = ("name: Fixture\njobs:\n  owner-approval:\n"
                  "    permissions:\n      statuses: write\n"
                  "    uses: UltiKits/ci-workflows/.github/workflows/owner-approval-status.yml@main\n")
        self.assert_workflow_policy(caller, "fixture")

    def test_workflow_policy_ignores_uses_in_scripts_and_comments(self):
        job = "name: Fixture\njobs:\n  script:\n    timeout-minutes: 1\n    steps:\n    - "
        for step in ('run: |\n        echo \'{"uses": "demo"}\'',
                     'run: |\n        cat <<EOF\n        "uses": demo\n        EOF',
                     'run: echo ok\n    # "uses": example',
                     '{run: echo ok} # "uses": example',
                     'run: echo ok  # "uses": example',
                     "name: 'Print \"uses\": example'\n      run: echo ok"):
            with self.subTest(step=step):
                self.assert_workflow_policy(job + step + "\n", "fixture")

    def test_workflow_policy_handles_alternate_uses_keys(self):
        job = "name: Fixture\njobs:\n  checkout:\n    timeout-minutes: 1\n    steps:\n    - "
        pinned = "actions/checkout@" + "a" * 40
        for key in ('"uses":', "'uses':", "uses :", '"uses" :'):
            step = key + " actions/checkout@main"
            for invalid in (step, "{" + step + "}", key + " " + pinned):
                with self.subTest(invalid=invalid):
                    with self.assertRaisesRegex(AssertionError, "actions/checkout@"):
                        self.assert_workflow_policy(job + invalid, "fixture")
            self.assert_workflow_policy(job + key + " " + pinned + " # v4.0.0", "fixture")
            caller = "name: Fixture\njobs:\n  caller:\n    " + key + " " + FIRST_PARTY_WORKFLOWS
            with self.subTest(caller=caller):
                self.assert_workflow_policy(caller + "pr-spec.yml@main", "fixture")

    def test_workflow_policy_rejects_other_unpinned_actions_and_workflows(self):
        reusable_job = "jobs:\n  caller:\n    uses: {}\n"
        cases = (
            (reusable_job.format("someone-else/repo/.github/workflows/x.yml@main"), "timeout-minutes"),
            (reusable_job.format("UltiKits/other-repo/.github/workflows/x.yml@main"), "timeout-minutes"),
            (reusable_job.format("UltiKits/ci-workflows/.github/workflows/pr-spec.yml@stable"), "pr-spec.yml@stable"),
            ("jobs:\n  checkout:\n    timeout-minutes: 1\n    steps:\n"
             "    - uses: actions/checkout@main\n", "actions/checkout@main"),
            # A statuses: permission must not hide an unpinned uses: in the same job.
            ("jobs:\n  caller:\n    permissions:\n      statuses: write\n"
             "    uses: UltiKits/ci-workflows/.github/workflows/owner-approval-status.yml@stable\n",
             "owner-approval-status.yml@stable"),
        )
        for workflow, failure in cases:
            with self.subTest(failure=failure):
                with self.assertRaisesRegex(AssertionError, re.escape(failure)):
                    self.assert_workflow_policy("name: Fixture\n" + workflow, "fixture")


if __name__ == "__main__":
    unittest.main()
