"""Exercise queue evidence and nightly issue handling without network access."""
import os
import runpy
import subprocess
import tempfile
from pathlib import Path
import unittest
from unittest.mock import Mock, patch

from test_publish_workflows import SCRIPTS, WORKFLOWS, condition_holds, load_workflow

NAMES = {"test": "🧪 Test & Coverage", "release-tooling": "Release tooling regression suites",
         "real-mysql": "Real MySQL comparison contracts", "testkit": "Test kit build",
         "demo-module": "Standalone demo module", "demo-server": "Demo module on real Paper"}
SHA = "a" * 40
REPO = "owner/repo"


class QueueTests(unittest.TestCase):
    def setUp(self):
        module = runpy.run_path(str(SCRIPTS / "ci_queue.py"))
        self.reuse = module["reuse"]
        self.assertEqual(set(module["REQUIRED"]), set(NAMES.values()))
        self.run_data = dict(id=11, run_number=12, run_attempt=1, event="merge_group", head_sha=SHA,
                             repository={"full_name": REPO}, head_repository={"full_name": REPO},
                             path=".github/workflows/maven-ci.yml", status="completed", conclusion="success")
        self.jobs = [dict(name=name, run_id=11, run_attempt=1, head_sha=SHA, status="completed", conclusion="success")
                     for name in NAMES.values()]

    def decide(self, *runs, jobs=None):
        data = self.jobs if jobs is None else jobs
        api = Mock(side_effect=[dict(total_count=len(runs), workflow_runs=list(runs)),
                                dict(total_count=len(data), jobs=data)])
        return self.reuse(REPO, SHA, api, retries=0)

    def test_only_latest_qualifying_run(self):
        self.assertTrue(self.decide(self.run_data))
        self.assertFalse(self.decide())
        for result in ("failure", "cancelled", "skipped", None):
            newer = dict(self.run_data, run_number=13, id=14, conclusion=result)
            self.assertFalse(self.decide(self.run_data, newer))
            self.assertFalse(self.decide(newer, self.run_data))
            self.assertFalse(self.decide(self.run_data, jobs=[dict(self.jobs[0], conclusion=result), *self.jobs[1:]]))

    def test_wrong_or_partial_evidence(self):
        for key, value in (("head_sha", "b" * 40), ("event", "push"), ("path", "other"),
                           ("repository", {"full_name": "other"}), ("head_repository", {}),
                           ("status", "in_progress"), ("id", None)):
            self.assertFalse(self.decide(dict(self.run_data, **{key: value})))
        for jobs in (self.jobs[1:], self.jobs + self.jobs[:1], [*self.jobs[1:], {}],
                     [dict(self.jobs[0], run_attempt=2), *self.jobs[1:]],
                     [dict(self.jobs[0], run_id=100), *self.jobs[1:]]):
            self.assertFalse(self.decide(self.run_data, jobs=jobs))
        for response in ({}, None, dict(total_count=2, workflow_runs=[self.run_data]),
                         subprocess.TimeoutExpired("gh", 5), subprocess.CalledProcessError(1, "gh")):
            self.assertFalse(self.reuse(REPO, SHA, Mock(side_effect=[response]), retries=0))

    def test_boolean_is_never_a_count_or_identifier(self):
        for key in ("id", "run_number", "run_attempt"):
            with self.subTest(run=key):
                self.assertFalse(self.decide(dict(self.run_data, **{key: True})))
        first = dict(self.run_data, id=1)
        jobs = [dict(job, run_id=1) for job in self.jobs]
        self.assertTrue(self.decide(first, jobs=jobs))
        for key in ("run_id", "run_attempt"):
            with self.subTest(job=key):
                self.assertFalse(self.decide(first, jobs=[dict(jobs[0], **{key: True}), *jobs[1:]]))
        api = Mock(side_effect=[dict(total_count=True, workflow_runs=[first]), dict(total_count=6, jobs=jobs)])
        self.assertFalse(self.reuse(REPO, SHA, api, retries=0))

    @patch("time.sleep")
    def test_in_progress_is_bounded_and_rechecks_latest_run(self, sleep):
        pending = dict(total_count=1, workflow_runs=[dict(self.run_data, status="in_progress", conclusion=None)])
        api = Mock(return_value=pending)
        self.assertFalse(self.reuse(REPO, SHA, api, retries=2))
        self.assertEqual(api.call_count, 3)
        api.side_effect = [pending, dict(total_count=1, workflow_runs=[self.run_data]),
                           dict(total_count=6, jobs=self.jobs)]
        self.assertTrue(self.reuse(REPO, SHA, api, retries=1))


class WorkflowTests(unittest.TestCase):
    def test_six_guards(self):
        jobs = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]
        main = "refs/heads/main"
        for event in ("push", "merge_group", "pull_request", "schedule", "workflow_dispatch"):
            for ref in (main, "refs/heads/release/7"):
                github = dict(event_name=event, ref=ref)
                push = event == "push" and ref == main
                self.assertEqual(condition_holds(jobs["queue"]["if"], {"github": github}), push)
                for result, output in (("success", "true"), ("success", ""), ("success", "false"),
                                       ("failure", "true"), ("skipped", ""), ("failure", "")):
                    queue = dict(result=result, outputs=dict(skip=output))
                    context = {"github": github, "needs": {"queue": queue}}
                    skip = push and result == "success" and output == "true"
                    self.assertEqual(condition_holds(jobs["warm"]["if"], context), skip)
                    for key in jobs.keys() - {"warm", "queue"}:
                        if key not in ("test", "release-tooling", "demo-server"):
                            self.assertEqual(jobs[key]["needs"], "queue")
                        self.assertFalse(condition_holds(jobs[key]["if"], dict(context, cancelled=True)))
                        self.assertIn("!cancelled()", jobs[key]["if"])
                        self.assertEqual(condition_holds(jobs[key]["if"], context), not skip)
                        if key != "real-mysql":
                            changes = next(s for s in jobs[key]["steps"] if s.get("id") == "changes")
                            self.assertEqual(condition_holds(changes["env"]["FULL_CI"], context),
                                             push or event in ("schedule", "workflow_dispatch"))

    def test_all_seven_cache_keys_and_paths_match(self):
        jobs = load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"]

        def caches(keys):
            return {(s["with"]["key"].replace("${{ github.job }}", key), s["with"]["path"])
                    for key in keys for s in jobs[key]["steps"] if s.get("uses", "").startswith("actions/cache@")}
        expected = caches(jobs.keys() - {"warm", "queue"})
        self.assertEqual(len(expected), 7)
        self.assertEqual(caches(["warm"]), expected)
        for step in jobs["warm"]["steps"]:
            if step.get("uses", "").startswith("actions/cache@"):
                self.assertEqual(step["with"]["lookup-only"], "true")

    def test_nightly_permissions(self):
        flow = load_workflow(WORKFLOWS / "nightly-ci.yml")
        self.assertEqual(set(flow["on"]), {"schedule", "workflow_dispatch"})
        suite, report = flow["jobs"]["suite"], flow["jobs"]["report"]
        self.assertEqual(suite["uses"], "./.github/workflows/maven-ci.yml")
        self.assertEqual(suite["if"], "github.ref == 'refs/heads/main'")
        self.assertEqual(suite["permissions"], {"contents": "read", "actions": "read"})
        self.assertEqual(report["permissions"], {"contents": "read", "actions": "read",
                                                 "security-events": "read", "issues": "write"})
        self.assertEqual(report["needs"], "suite")
        self.assertEqual(report["if"], "always() && github.ref == 'refs/heads/main'")


@patch.dict(os.environ, GITHUB_REPOSITORY=REPO, GITHUB_RUN_ID="42", GITHUB_SHA=SHA, GITHUB_RUN_ATTEMPT="1")
class NightlyTests(unittest.TestCase):
    def setUp(self):
        module = runpy.run_path(str(SCRIPTS / "nightly_ci.py"))
        self.report = module["report"]
        self.alert = {"number": 8, "rule": {"id": "java/example"}}
        self.issue = {"number": 7, "user": {"login": "github-actions[bot]"}, "body": module["MARKER"]}

    def test_open_once_ignore_spoofs_and_pull_requests(self):
        api = Mock(side_effect=[[self.alert], [dict(self.issue, user={"login": "other"}),
                                               dict(self.issue, pull_request={})], {}])
        self.assertFalse(self.report("success", api))
        self.assertEqual(api.call_args.args[0], "issues")
        self.assertIn("java/example", api.call_args.kwargs["body"])

    def test_append_once_and_distinguish_replays(self):
        api = Mock(side_effect=[[self.alert], [self.issue], [], {}])
        self.assertFalse(self.report("success", api))
        self.assertEqual(api.call_args.args[0], "issues/7/comments")
        body = api.call_args.kwargs["body"]
        for issue, comments in ((dict(self.issue, body=body), []), (self.issue, [dict(self.issue, body=body)])):
            api = Mock(side_effect=[[self.alert], [issue], comments])
            self.assertFalse(self.report("success", api))
            self.assertTrue(all(not call.kwargs for call in api.call_args_list))

    def test_no_recovery_write_and_no_silent_scan_failure(self):
        api = Mock(return_value=[])
        self.assertTrue(self.report("success", api))
        self.assertEqual(api.call_count, 1)
        for response in (subprocess.CalledProcessError(1, "gh"), [{}]):
            api = Mock(side_effect=[response, [], {}])
            self.assertFalse(self.report("success", api))
            self.assertIn("Code scanning", api.call_args.kwargs["body"])

    def test_only_failed_job_names(self):
        api = Mock(side_effect=[[], [{"name": "suite / test", "conclusion": "failure", "logs": "secret"},
                                     {"name": "suite / good", "conclusion": "success"}], [], {}])
        self.assertFalse(self.report("failure", api))
        body = api.call_args.kwargs["body"]
        self.assertIn("suite / test", body)
        self.assertNotIn("secret", body)
        self.assertNotIn("good", body)


class CacheTests(unittest.TestCase):
    CLEAR = "bash .github/scripts/clear-maven-origins.sh "

    def test_every_restored_maven_cache_loses_its_origin_records_before_maven_runs(self):
        repositories = {"~/.m2/repository": '"$HOME/.m2/repository"', "${{ runner.temp }}/m2/*": '"$RUNNER_TEMP/m2"'}
        covered = set()
        for name, job in load_workflow(WORKFLOWS / "maven-ci.yml")["jobs"].items():
            steps = job.get("steps", [])
            for index, step in enumerate(steps):
                options = step.get("with", {})
                if not step.get("uses", "").startswith("actions/cache") or options.get("lookup-only") == "true":
                    continue
                target = repositories.get(options["path"].splitlines()[0])
                if target is None:
                    self.assertNotIn("m2", options["path"])
                    continue
                with self.subTest(job=name, step=step["name"]):
                    later = steps[index + 1:]
                    found = [i for i, s in enumerate(later) if s.get("run") == self.CLEAR + target]
                    self.assertEqual(len(found), 1)
                    clear = later[found[0]]
                    # The unit shards restore in one of two steps, selected by PART.
                    self.assertEqual(clear.get("if"), step["if"].split(" && env.PART")[0] if "if" in step else None)
                    self.assertNotIn("continue-on-error", clear)
                    self.assertFalse(any("mvn" in s.get("run", "") for s in later[:found[0]]))
                    covered.add(name)
        self.assertEqual(covered, {"unit-1", "unit-2", "unit-3", "oldest-1", "oldest-2", "oldest-3", "test", "real-mysql", "testkit", "demo-module",
                                   "paper-1", "paper-2", "paper-3", "paper-4", "paper-5", "paper-6", "paper-7",
                                   "tooling-1", "tooling-2"})

    def test_only_ci_builds_clear_origin_records(self):
        users = {path.name for path in WORKFLOWS.iterdir() if "clear-maven-origins" in path.read_text(encoding="utf-8")}
        self.assertEqual(users, {"maven-ci.yml"})

    def test_clearing_keeps_artifacts_and_ultikits_origins(self):
        with tempfile.TemporaryDirectory() as temp:
            repo = Path(temp) / "local repo"

            def clear():
                return subprocess.run(["bash", str(SCRIPTS / "clear-maven-origins.sh"), str(repo)],
                                      check=True, capture_output=True, text=True).stdout
            self.assertIn("No restored Maven repository", clear())
            self.assertFalse(repo.exists())
            kept, removed = [], []
            for folder, origins in (("org/example/lib/1", removed), ("com/ultikitsother/lib/1", removed),
                                    ("com/other/com/ultikits/1", removed), ("com/ultikits/UltiTools-API/1", kept)):
                directory = repo / folder
                directory.mkdir(parents=True)
                for name in ("lib-1.jar", "lib-1.pom", "lib-1.pom.sha1", "maven-metadata-papermc.xml"):
                    (directory / name).write_text(name)
                    kept.append(directory / name)
                (directory / "_remote.repositories").write_text("lib-1.jar>papermc=\n")
                origins.append(directory / "_remote.repositories")
            before = {path: path.read_bytes() for path in kept}
            self.assertIn("Cleared 3 origin records", clear())
            self.assertEqual({path: path.read_bytes() for path in repo.rglob("*") if path.is_file()}, before)
            self.assertIn("Cleared 0 origin records", clear())

    def test_hits_do_no_work_and_misses_fill_each_consumer(self):
        prepare = runpy.run_path(str(SCRIPTS / "ci_cache.py"))["prepare"]
        hits = {key: {"outputs": {"cache-hit": "true"}} for key in ("test", "mysql", "kit", "demo", "paper", "codacy")}
        consumers = {"maven": Mock(), "paper": Mock(), "codacy": Mock()}
        with patch.dict(prepare.__globals__, consumers):
            for key in [None, *hits]:
                with self.subTest(key=key):
                    prepare({**hits, key: {"outputs": {}}})
                    for name, mock in consumers.items():
                        self.assertEqual(mock.called, key in ("test", "mysql", "kit", "demo")
                                         if name == "maven" else key == name)
                        mock.reset_mock()

    def test_cold_kit_fetches_the_api_of_every_supported_paper(self):
        prepare = runpy.run_path(str(SCRIPTS / "ci_cache.py"))["prepare"]
        fetch = Mock()
        with patch("subprocess.run"), patch.dict(prepare.__globals__["PAPER_API"], fetch=fetch):
            prepare({key: {"outputs": {"cache-hit": str(key != "kit").lower()}}
                     for key in ("test", "mysql", "kit", "demo", "paper", "codacy")})
        versions = [call.args[0] for call in fetch.call_args_list]
        self.assertEqual(versions, list(prepare.__globals__["PAPER_API"]["coordinates"]()))
        self.assertIn("1.21.8-R0.1-SNAPSHOT", versions)

    def test_cold_demo_resolves_all_projects_and_copies_only_third_party_artifacts(self):
        prepare = runpy.run_path(str(SCRIPTS / "ci_cache.py"))["prepare"]
        with tempfile.TemporaryDirectory() as temp, patch("subprocess.run") as run, \
                patch.dict(os.environ, RUNNER_TEMP=temp, HOME=temp):
            repo = Path(temp) / ".m2/repository/com"
            for group in ("ultikits", "example"):
                (repo / group).mkdir(parents=True)
                (repo / group / "fixture.jar").write_bytes(b"fixture")
            prepare({key: {"outputs": {"cache-hit": str(key != "demo").lower()}}
                     for key in ("test", "mysql", "kit", "demo", "paper", "codacy")})
            self.assertFalse((Path(temp) / "m2/com/ultikits").exists())
            self.assertTrue((Path(temp) / "m2/com/example/fixture.jar").is_file())
            commands = [c.args[0] for c in run.call_args_list]
            self.assertEqual([cmd[cmd.index("-f") + 1] for cmd in commands if "-f" in cmd],
                             ["testkit/pom.xml", "examples/demo-module/pom.xml", "examples/external-plugin/pom.xml"])
            self.assertTrue(all("-DexcludeGroupIds=com.ultikits" in cmd for cmd in commands if "-f" in cmd))
            self.assertFalse(any(set(cmd) & {"install", "test", "verify"} for cmd in commands))

    def test_bad_download_is_never_cached(self):
        download = runpy.run_path(str(SCRIPTS / "ci_cache.py"))["download"]
        with tempfile.TemporaryDirectory() as temp, patch("subprocess.run") as run:
            run.return_value.stdout = b"bad"
            target = Path(temp) / "cache"
            with self.assertRaises(ValueError):
                download("https://example.org/download", target, "0" * 64)
            self.assertFalse(target.exists())
            args = run.call_args.args[0]
            self.assertEqual(args[:2], ["curl", "--disable"])
            self.assertEqual(args[args.index("--proto") + 1], "=https")
            self.assertEqual(args[-2:], ["--", "https://example.org/download"])
            self.assertFalse(run.call_args.kwargs.get("shell", False))
            run.reset_mock()
            with self.assertRaises(ValueError):
                download("http://example.org/download", target, "0" * 64)
            run.assert_not_called()
