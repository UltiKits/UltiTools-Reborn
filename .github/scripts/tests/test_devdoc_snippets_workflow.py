import os
from pathlib import Path
import subprocess
import tempfile
import unittest

from test_publish_workflows import WORKFLOWS, load_workflow


class DevDocSnippetsWorkflowTests(unittest.TestCase):
    def test_daily_and_manual_runs_compare_to_alpha(self):
        path = WORKFLOWS / 'devdoc-snippets.yml'
        self.assertTrue(path.is_file(), 'the scheduled documentation comparison is missing')
        workflow = load_workflow(path)
        self.assertEqual(set(workflow['on']), {'schedule', 'workflow_dispatch'})
        schedule, = workflow['on']['schedule']
        self.assertRegex(schedule['cron'], r'^[0-5]?\d (?:[01]?\d|2[0-3]) \* \* \*$')
        steps = workflow['jobs']['compare']['steps']
        framework, docs = [step['with'] for step in steps
                           if step.get('uses', '').startswith('actions/checkout@')]
        self.assertNotIn('repository', framework)
        self.assertEqual(docs['repository'], 'UltiKits/UltiTools-Dev-Doc')
        self.assertEqual(docs['ref'], 'alpha')
        self.assertEqual(docs['persist-credentials'], 'false')
        self.assertEqual(workflow['permissions'], {'contents': 'read'})
        comparison = steps[-1]
        self.assertEqual(comparison['run'],
                         'mvn -B test -Dtest=UltiCloudDocSnippetsTest '
                         f'-Dultitools.devdoc.root={docs["path"]}')
        self.assertNotIn('continue-on-error', workflow['jobs']['compare'])
        self.assertNotIn('continue-on-error', comparison)
        self.assertNotIn('if', comparison)

    def test_only_scheduled_comparison_failures_can_notify(self):
        jobs = load_workflow(WORKFLOWS / 'devdoc-snippets.yml')['jobs']
        self.assertNotIn('permissions', jobs['compare'])
        notify = jobs['notify']
        self.assertEqual(notify['permissions'], {'issues': 'write'})
        self.assertEqual(notify['needs'], 'compare')
        self.assertEqual(notify['if'], "failure() && needs.compare.result == 'failure' && github.event_name == 'schedule'")

    def test_notification_creates_or_updates_the_existing_alert(self):
        notify = load_workflow(WORKFLOWS / 'devdoc-snippets.yml')['jobs']['notify']
        step, = notify['steps']
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cli = root / 'gh'
            cli.write_text("#!/bin/bash\nprintf '%s\\n' \"$*\" >> \"$CALLS\"\n"
                           "if [[ $2 == list ]]; then printf '%s' \"$ISSUE\"; fi\n")
            cli.chmod(0o700)
            calls = root / 'calls'
            for issue, expected in [('', 'issue create'), ('123', 'issue comment 123')]:
                with self.subTest(issue=issue):
                    env = dict(os.environ, PATH=directory + os.pathsep + os.environ['PATH'],
                               CALLS=str(calls), ISSUE=issue, GITHUB_SERVER_URL='https://github.com',
                               GITHUB_REPOSITORY='Example/framework', GITHUB_RUN_ID='42')
                    subprocess.run(['bash', '-e', '-c', step['run']], check=True, env=env)
                    lookup, notification = calls.read_text().splitlines()
                    self.assertIn('issue list --state open', lookup)
                    self.assertIn('select(.title ==', lookup)
                    self.assertTrue(notification.startswith(expected), notification)
                    self.assertIn('https://github.com/Example/framework/actions/runs/42', notification)
                    calls.unlink()
