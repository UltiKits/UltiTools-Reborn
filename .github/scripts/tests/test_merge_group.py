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
        expected = {"maven-ci.yml": ["🧪 Test & Coverage", "Release tooling regression suites"],
                    "pr-spec.yml": ["PR spec / Validate"], "owner-approval.yml": ["Owner approval"]}
        for path in workflow_files(WORKFLOWS):
            if path.name not in expected:
                self.assertNotIn("merge_group:", path.read_text())
                continue
            workflow = load_workflow(path)
            self.assertEqual(workflow["on"].get("merge_group"), {"types": ["checks_requested"]}, path)
            if path.name == "maven-ci.yml":
                names = [workflow["jobs"][key]["name"] for key in ("test", "release-tooling")]
            else:
                job = workflow["jobs"]["queue"]
                self.assertEqual(job["if"], "github.event_name == 'merge_group'")
                match = re.fullmatch(r"\$\{\{ github.event_name == 'merge_group' && '([^']+)' \|\| 'Queue [^']+' }}",
                                     job["name"])
                self.assertIsNotNone(match)
                names = [match[1]]
            self.assertEqual(names, expected[path.name])

    def evaluate(self, ref, mode="owner", approved=True, errors=()):
        main = runpy.run_path(str(SCRIPTS / "merge_group.py"))["main"]
        event = json.dumps({"merge_group": {"head_ref": ref}})
        entries = [{"position": n, "pullRequest": {"number": n, "headRefOid": str(n)}} for n in (3, 1, 2)]
        nodes = "\n".join(map(json.dumps, entries)).encode()
        policy = Mock()
        owner = policy.owner_approval
        api = owner.GitHub.return_value
        api.request.side_effect = lambda path: {
            "head": {"sha": path[-1]}, "user": {"login": "contributor"}, "body": path}
        api.pages.return_value = []
        owner.is_owner.return_value = False
        owner.decide.side_effect = [("success" if approved else "pending", "first"), ("success", "last")]
        policy.pr_spec.check.side_effect = [Mock(errors=errors), Mock(errors=[])]
        env = {"GITHUB_REPOSITORY": "UltiKits/UltiTools-Reborn", "GH_TOKEN": "", "GITHUB_EVENT_PATH": "event"}
        with patch.dict(os.environ, env), patch.dict(sys.modules, {"policy.scripts": policy}), \
                patch("pathlib.Path.read_text", return_value=event), \
                patch("subprocess.check_output", return_value=nodes) as query:
            result = main(mode)
        self.assertIn("number=2", query.call_args.args[0])
        self.assertEqual([call.args[0] for call in api.request.call_args_list], ["pulls/1", "pulls/2"])
        self.assertEqual((owner.decide if mode == "owner" else policy.pr_spec.check).call_count, 2)
        return result

    def test_passing_group(self):
        for mode in ("owner", "spec"):
            self.assertEqual(self.evaluate("refs/heads/gh-readonly-queue/main/pr-2-" + "a" * 40, mode), 0)

    def test_unapproved_predecessor(self):
        self.assertEqual(self.evaluate("gh-readonly-queue/main/pr-2-" + "a" * 40, approved=False), 1)

    def test_invalid_predecessor_spec(self):
        self.assertEqual(self.evaluate("gh-readonly-queue/main/pr-2-" + "a" * 40, "spec", errors=["Issue"]), 1)

    def test_unreadable_ref(self):
        for ref in ("", "refs/heads/main", "gh-readonly-queue/main/pr-2-invalid"):
            with self.assertRaises(ValueError):
                self.evaluate(ref)
