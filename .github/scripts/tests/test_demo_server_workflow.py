"""Run the CI shell with a stand-in Maven; never start Paper or grant consent."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

from test_publish_workflows import SCRIPTS, WORKFLOWS, load_workflow


CONSENT = 'ULTITOOLS_ACCEPT_MOJANG_EULA'
FILTER = 'python3 -I .github/scripts/mask_demo_log.py'
CHECK = 'python3 -I .github/scripts/check_demo_server.py '


class DemoServerWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.jobs = load_workflow(WORKFLOWS / 'maven-ci.yml')['jobs']
        self.job = self.jobs['demo-server']
        self.steps = self.job['steps']
        self.verify = next(s for s in self.steps if 'examples/demo-module/pom.xml verify' in s.get('run', ''))

    def test_consent_is_exclusive_to_the_masked_verify_step(self):
        self.assertEqual(self.verify.get('env'), {CONSENT: 'true'})
        for path in WORKFLOWS.iterdir():
            if path.suffix in ('.yml', '.yaml'):
                text = path.read_text()
                self.assertEqual(text.count(CONSENT), int(path.name == 'maven-ci.yml'), path.name)
                self.assertNotIn('ultitools.test.acceptMojangEula', text)
        self.assertEqual(sum('examples/demo-module/pom.xml verify' in s.get('run', '') for s in self.steps), 1)
        self.assertIn('set -o pipefail', self.verify['run'])
        self.assertIn('2>&1 | ' + FILTER, self.verify['run'])

    def test_reports_follow_verification_in_both_jobs(self):
        for steps, mode in [(self.steps, 'ran'), (self.jobs['demo-module']['steps'], 'skipped')]:
            verify, = [i for i, s in enumerate(steps) if 'examples/demo-module/pom.xml verify' in s.get('run', '')]
            check, = [i for i, s in enumerate(steps) if s.get('run') == CHECK + mode]
            self.assertGreater(check, verify)
            for step in (steps[verify], steps[check]):
                self.assertNotIn('continue-on-error', step)
                self.assertNotIn('if', step)

    def test_job_has_only_read_access_and_narrow_caches(self):
        self.assertEqual(self.job['permissions'], {'contents': 'read'})
        self.assertEqual(self.job['name'], 'Demo module on real Paper')
        self.assertNotIn('outputs', self.job)
        actions = [s for s in self.steps if 'uses' in s]
        self.assertEqual([s['uses'].split('@')[0] for s in actions],
                         ['actions/checkout', 'actions/setup-java', 'actions/cache/restore', 'actions/cache'])
        self.assertEqual(actions[0]['with']['persist-credentials'], 'false')
        self.assertNotIn('cache', actions[1]['with'])
        demo_cache, = [s['with'] for s in self.jobs['demo-module']['steps'] if s.get('uses', '').startswith('actions/cache@')]
        self.assertEqual(actions[2]['with'], demo_cache)
        self.assertEqual(actions[3]['with']['path'].splitlines(),
                         ['~/.cache/ultitools-testkit/paper/*/*/paper.jar', '~/.cache/ultitools-testkit/paper/*/*/paper.sha256'])
        self.assertIn("hashFiles('pom.xml'", actions[3]['with']['key'])
        for step in self.steps:
            run = step.get('run', '')
            for forbidden in ('secrets.', 'tee ', 'console.log', 'GITHUB_ENV', 'GITHUB_STEP_SUMMARY', '::', '-X '):
                self.assertNotIn(forbidden, str(step))
            if 'GITHUB_OUTPUT' in run:
                self.assertEqual(step['id'], 'maven')
                self.assertLess(self.steps.index(step), self.steps.index(self.verify))
        self.assertNotRegex(self.verify['run'].replace('2>&1', ''), r'[<>]')

    def test_no_artifacts_or_server_tree_in_any_cache(self):
        for step in self.steps:
            action = step.get('uses', '').split('@')[0]
            self.assertNotEqual(action, 'actions/upload-artifact')
            if action == 'actions/setup-java':
                self.assertNotIn('cache', step['with'])
            if action.startswith('actions/cache'):
                paths = step['with']['path'].splitlines()
                if action == 'actions/cache/restore':
                    self.assertEqual(paths, ['${{ runner.temp }}/m2/*', '!${{ runner.temp }}/m2/com',
                                             '${{ runner.temp }}/m2/com/*', '!${{ runner.temp }}/m2/com/ultikits'])
                else:
                    self.assertEqual(paths, ['~/.cache/ultitools-testkit/paper/*/*/paper.jar',
                                             '~/.cache/ultitools-testkit/paper/*/*/paper.sha256'])

    def test_real_shell_preserves_status_and_filters_both_streams(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            shutil.copy2(WORKFLOWS.parents[1] / 'pom.xml', root / 'pom.xml')
            scripts = root / '.github/scripts'
            scripts.mkdir(parents=True)
            shutil.copy2(SCRIPTS / 'mask_demo_log.py', scripts)
            mvn = root / 'mvn'
            mvn.write_text('#!/bin/sh\nif [ "$CHATTER" = yes ]; then\n  printf "stdout Cookie: alpha-private\\n"\n  printf "stderr Authorization: stderr-private" >&2\nfi\nexit "$STATUS"\n')
            mvn.chmod(0o700)
            env = {'PATH': str(root) + ':' + os.defpath, 'RUNNER_TEMP': tmp}
            def run(status, chatter):
                return subprocess.run(['bash', '-e', '-c', self.verify['run']], cwd=root,
                                      env=dict(env, STATUS=str(status), CHATTER=chatter), capture_output=True)
            for status in (0, 7):
                for chatter in ('no', 'yes'):
                    with self.subTest(status=status, chatter=chatter):
                        result = run(status, chatter)
                        self.assertEqual(result.returncode, status)
                        output = result.stdout + result.stderr
                        self.assertNotIn(b'private', output)
                        if chatter == 'yes':
                            self.assertIn(b'stderr', output)
                            self.assertIn(b'stdout', output)
                        else:
                            self.assertEqual(output, b'')
            # No fallback to unfiltered Maven output on a failed filter.
            (scripts / 'mask_demo_log.py').write_text('import sys\nsys.stdin.buffer.read()\nsys.exit(8)\n')
            for status, expected in [(0, 8), (7, 7)]:
                result = run(status, 'yes')
                self.assertEqual(result.returncode, expected)
                self.assertNotIn(b'private', result.stdout + result.stderr)
