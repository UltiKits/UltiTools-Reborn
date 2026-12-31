"""Regression tests for required merge queue checks."""

import json
import os
import re
import runpy
import sys
import unittest
from unittest.mock import Mock, patch

from test_publish_workflows import SCRIPTS, WORKFLOWS, load_workflow, workflow_files


class MergeGroupTests(unittest.TestCase):
    def test_required_checks(self):
        expected = {"maven-ci.yml": ["🧪 Test & Coverage", "Release tooling regression suites",
                                      "Real MySQL comparison contracts", "Test kit build",
                                      "Standalone demo module", "Demo module on real Paper"],
                    "pr-spec.yml": ["PR spec / Validate"], "owner-approval.yml": ["Owner approval"]}
        paths = workflow_files(WORKFLOWS)
        self.assertFalse(expected.keys() - {path.name for path in paths})
        for path in paths:
            if path.name not in expected:
                self.assertNotIn("merge_group:", path.read_text())
                continue
            workflow = load_workflow(path)
            self.assertEqual(workflow["on"].get("merge_group"), {"types": ["checks_requested"]}, path)
            if path.name == "maven-ci.yml":
                prefix = "${{ needs.queue.result == 'success' && needs.queue.outputs.skip == 'true' && 'Reused / ' || '' }}"
                names = []
                for key in ("test", "release-tooling", "real-mysql", "testkit", "demo-module", "demo-server"):
                    name = workflow["jobs"][key]["name"]
                    self.assertTrue(name.startswith(prefix))
                    self.assertNotIn(name, expected[path.name])
                    names.append(name[len(prefix):])
            else:
                job = workflow["jobs"]["queue"]
                self.assertEqual(job["if"], "github.event_name == 'merge_group'")
                match = re.fullmatch(r"\$\{\{ github.event_name == 'merge_group' && '([^']+)' \|\| 'Queue [^']+' }}",
                                     job["name"])
                self.assertIsNotNone(match)
                names = [match[1]]
            self.assertEqual(names, expected[path.name])

    def evaluate(self, ref, mode="owner", approved=True, errors=(), order=(1, 2, 3), rebuilt=False,
                 during_review=None):
        main = runpy.run_path(str(SCRIPTS / "merge_group.py"))["main"]
        event = json.dumps({"merge_group": {"head_ref": ref, "head_sha": "b" * 40}})
        entries = []
        for position, n in enumerate(order):
            entries.append({"position": position, "headCommit": {"oid": "abc"[n - 1] * 40},
                            "baseCommit": {"oid": "0ab"[n - 1] * 40},
                            "pullRequest": {"number": n, "headRefOid": str(n), "baseRef": {"target": {"oid": "0" * 40}}}})
        if rebuilt:
            entries[1]["headCommit"]["oid"] = "d" * 40
        entries.reverse()

        def snapshot(*args):
            return "\n".join(map(json.dumps, entries)).encode()

        def pages(path):
            if path == "pulls/1/reviews" and during_review:
                during_review(entries)
            return []

        policy = Mock()
        owner = policy.owner_approval
        api = owner.GitHub.return_value
        api.request.side_effect = lambda path: {
            "head": {"sha": path[-1]}, "user": {"login": "contributor"}, "body": path}
        api.pages.side_effect = pages
        owner.is_owner.return_value = False
        owner.decide.side_effect = [("success" if approved else "pending", "first"), ("success", "last")]
        policy.pr_spec.check.side_effect = [Mock(errors=errors), Mock(errors=[])]
        env = {"GITHUB_REPOSITORY": "UltiKits/UltiTools-Reborn", "GH_TOKEN": "", "GITHUB_EVENT_PATH": "event"}
        with patch.dict(os.environ, env), patch.dict(sys.modules, {"policy.scripts": policy}), \
                patch("pathlib.Path.read_text", return_value=event), \
                patch("subprocess.check_output", side_effect=snapshot) as query:
            result = main(mode)
        self.assertIn("number=2", query.call_args.args[0])
        self.assertEqual([call.args[0] for call in api.request.call_args_list], [f"pulls/{n}" for n in order[:order.index(2) + 1]])
        self.assertEqual((owner.decide if mode == "owner" else policy.pr_spec.check).call_count, order.index(2) + 1)
        return result

    def test_passing_group(self):
        for mode in ("owner", "spec"):
            self.assertEqual(self.evaluate("refs/heads/gh-readonly-queue/main/pr-2-" + "a" * 40, mode), 0)

    def test_unapproved_predecessor(self):
        self.assertEqual(self.evaluate("gh-readonly-queue/main/pr-2-" + "a" * 40, approved=False), 1)

    def test_invalid_predecessor_spec(self):
        self.assertEqual(self.evaluate("gh-readonly-queue/main/pr-2-" + "a" * 40, "spec", errors=["Issue"]), 1)

    def test_stale_group(self):
        for mode in ("owner", "spec"):
            for change in ({"order": (2, 3)}, {"order": (2, 1, 3)}, {"rebuilt": True}):
                with self.subTest(mode=mode, change=change), self.assertRaises(ValueError):
                    self.evaluate("gh-readonly-queue/main/pr-2-" + "a" * 40, mode, **change)

    def test_queue_changes_during_review(self):
        changes = [
            lambda entries: entries[-1]["pullRequest"].update(headRefOid="new"),
            lambda entries: entries.pop(),
            lambda entries: entries[-1].update(position=5),
            lambda entries: entries[1]["headCommit"].update(oid="d" * 40),
        ]
        for change in changes:
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.evaluate("gh-readonly-queue/main/pr-2-" + "a" * 40, during_review=change)

    def test_unreadable_ref(self):
        for ref in ("", "refs/heads/main", "gh-readonly-queue/main/pr-2-invalid"):
            with self.assertRaises(ValueError):
                self.evaluate(ref)
