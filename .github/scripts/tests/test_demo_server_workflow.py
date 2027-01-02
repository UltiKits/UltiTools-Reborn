"""Run the CI shell with a stand-in Maven; never start Paper or grant consent."""
import os
import runpy
import shutil
from pathlib import Path
import subprocess
import tempfile
import unittest

from test_publish_workflows import WORKFLOWS, load_workflow


CONSENT = 'ULTITOOLS_ACCEPT_MOJANG_EULA'
CHECK = 'python3 -I .github/scripts/check_demo_server.py '


class DemoServerWorkflowTests(unittest.TestCase):
    def setUp(self):
        self.jobs = load_workflow(WORKFLOWS / 'maven-ci.yml')['jobs']
        self.job = self.jobs['paper-1']
        self.steps = self.job['steps']
        self.verify = next(s for s in self.steps if 'examples/demo-module/pom.xml verify' in s.get('run', ''))

    def test_consent_is_exclusive_to_the_server_verify_step(self):
        self.assertEqual(self.verify.get('env'), {CONSENT: 'true'})
        for path in WORKFLOWS.iterdir():
            if path.suffix in ('.yml', '.yaml'):
                text = path.read_text()
                self.assertEqual(text.count(CONSENT), int(path.name == 'maven-ci.yml'), path.name)
                self.assertNotIn('ultitools.test.acceptMojangEula', text)
        self.assertEqual(sum('examples/demo-module/pom.xml verify' in s.get('run', '') for s in self.steps), 1)

    def test_reports_follow_verification_in_both_jobs(self):
        for steps, mode in [(self.steps, 'ran'), (self.jobs['demo-module']['steps'], 'skipped')]:
            verify, = [i for i, s in enumerate(steps) if 'examples/demo-module/pom.xml verify' in s.get('run', '')]
            matches = [i for i, step in enumerate(steps) if step.get('run') == CHECK + mode]
            self.assertEqual(len(matches), 1, 'Expected one report check: ' + mode)
            check = matches[0]
            self.assertGreater(check, verify)
            for step in (steps[verify], steps[check]):
                self.assertNotIn('continue-on-error', step)
                condition = "steps.changes.outputs.build == 'true'"
                if mode == 'ran' and step == steps[check]:
                    condition += " && (env.PART == '1' || env.PART == '3')"
                self.assertEqual(step.get('if'), condition)

    def test_each_execution_requires_its_own_server_report(self):
        check, = [step for step in self.steps if step.get('run') == 'python3 -I .github/scripts/ci_shards.py paper']
        self.assertGreater(self.steps.index(check), self.steps.index(self.verify))
        script = runpy.run_path(str(WORKFLOWS.parent / 'scripts/ci_shards.py'))
        expected = {
            'bukkit': 'ExternalPluginServerIT', 'paper': 'ExternalPluginServerIT',
            'also-install-module': 'ModuleAServerIT', 'also-install-plugin': 'AdditionalPluginServerIT',
            'test-player': 'TestPlayerServerIT', 'restart-plugin': 'RestartServerIT',
            'restart-module': 'RestartModuleServerIT', 'smoke': 'SmokeServerIT', 'player-holds': 'PlayerHoldsServerIT',
            'in-plugins': 'InPluginsServerIT',
        }
        pairs = script['executions']()
        self.assertCountEqual(script['paper_keys'](1) + script['paper_keys'](2), list(pairs))
        for directory, suite in expected.items():
            self.assertIn((directory, 'com.ultikits.ultitools.testkit.server.' + suite), pairs.values())
        self.assertNotIn('continue-on-error', check)
        self.assertEqual(check.get('if'), "steps.changes.outputs.build == 'true'")

    def test_pack_listener_requires_all_four_cases(self):
        step, = [s for s in self.steps if s['name'] == 'Check dialog pack listener order']
        self.assertNotIn('continue-on-error', step)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            props = root / 'target/classes/tested-paper.properties'
            props.parent.mkdir(parents=True)
            props.write_text('# Supported\n26.2=135\n26.3=258\n')
            jar = root / '.cache/ultitools-testkit/paper/26.3/258/bundle/versions/26.3/paper-26.3.jar'
            jar.parent.mkdir(parents=True)
            jar.touch()
            suite = 'com.ultikits.ultitools.ui.dialog.panel.PackListenerPaperProbe'
            report = root / f'target/surefire-reports/TEST-{suite}.xml'
            report.parent.mkdir()
            mvn = root / 'mvn'
            mvn.write_text('#!/bin/sh\nprintf "%s\\n" "$@" > args\n'
                           'if [ -f result ]; then mv result "$REPORT"; fi\n')
            mvn.chmod(0o700)
            env = dict(PATH=tmp+os.pathsep+os.defpath, RUNNER_TEMP=tmp, HOME=tmp, REPORT=str(report))
            for tests, skipped in [(0, 0), (3, 0), (4, 1), (4, 0)]:
                with self.subTest(tests=tests, skipped=skipped):
                    report.unlink(missing_ok=True)
                    if tests:
                        (root / 'result').write_text(f'<testsuite name="{suite}" tests="{tests}" '
                                                     f'failures="0" errors="0" skipped="{skipped}"/>')
                    run = subprocess.run(['bash', '-e', '-c', step['run']], cwd=root, env=env, capture_output=True)
                    self.assertEqual(run.returncode == 0, (tests, skipped) == (4, 0), run.stderr)
                    args = (root / 'args').read_text().splitlines()
                    self.assertIn('-Dtest=PackListenerPaperProbe', args)
                    self.assertIn('-Dmaven.test.additionalClasspath=' + str(jar), args)
                    self.assertIn('test', args)

    def test_documentation_changes_skip_demo_build_steps_without_suppressing_jobs(self):
        for name in ('demo-module', 'paper-1', 'paper-2', 'paper-3', 'paper-4', 'paper-5', 'paper-6', 'paper-7'):
            with self.subTest(job=name):
                job = self.jobs[name]
                self.assertEqual(job['if'], "${{ !cancelled() && (github.event_name != 'push' || github.ref != 'refs/heads/main' || "
                                            "needs.queue.result != 'success' || needs.queue.outputs.skip != 'true') }}")
                checkout, classify, *build = job['steps']
                self.assertEqual(str(checkout['with']['fetch-depth']), '0')
                self.assertEqual(classify['id'], 'changes')
                self.assertEqual(classify['run'], 'python3 -I .github/scripts/ci_changed_paths.py')
                for step in build:
                    self.assertIn("steps.changes.outputs.build == 'true'", step.get('if', ''))

    def test_import_guard_actually_scans_external_plugin_and_rejects_framework_package(self):
        script = WORKFLOWS.parent / 'scripts/CheckDemoImports.java'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for location, name, package in (
                    ('src/main/java', 'Framework', 'com.ultikits.ultitools.api'),
                    ('testkit/src/main/java', 'Kit', 'com.ultikits.ultitools.testkit'),
                    ('examples/demo-module/src', 'Demo', 'example.module'),
                    ('examples/external-plugin/src', 'External', 'com.ultikits.ultitools.api')):
                folder = root / location
                folder.mkdir(parents=True)
                (folder / f'{name}.java').write_text(f'package {package}; public class {name} {{}}')
            result = subprocess.run(['java', str(script)], cwd=root, capture_output=True, text=True)
            self.assertNotEqual(result.returncode, 0, result.stdout)
            self.assertRegex(result.stderr, r'External\.java:.*framework package')

    def test_job_has_only_read_access_and_narrow_caches(self):
        self.assertEqual(self.job['permissions'], {'contents': 'read'})
        self.assertEqual(self.jobs['demo-server']['name'], "${{ needs.queue.result == 'success' && "
                                           "needs.queue.outputs.skip == 'true' && 'Reused / ' || '' }}Demo module on real Paper")
        self.assertEqual(str(self.job['timeout-minutes']), '35')
        self.assertEqual(self.job['outputs'], {'record': '${{ steps.evidence.outputs.record }}'})
        actions = [s for s in self.steps if 'uses' in s]
        self.assertEqual([s['uses'].split('@')[0] for s in actions],
                         ['actions/checkout', 'actions/setup-java', 'actions/cache/restore', 'actions/cache',
                          'actions/cache/restore'])
        self.assertEqual(actions[0]['with']['persist-credentials'], 'false')
        self.assertNotIn('cache', actions[1]['with'])
        demo_cache, = [s['with'] for s in self.jobs['demo-module']['steps'] if s.get('uses', '').startswith('actions/cache@')]
        self.assertEqual(actions[2]['with'], demo_cache)
        self.assertEqual(actions[3]['with']['path'].splitlines(),
                         ['~/.cache/ultitools-testkit/paper/*/*/paper.jar', '~/.cache/ultitools-testkit/paper/*/*/paper.sha256'])
        self.assertEqual(
            actions[3]['with']['key'],
            "paper-servers-${{ runner.os }}-${{ hashFiles('src/main/resources/tested-paper.properties', "
            "'.github/smoke-servers.properties') }}")
        warm, = [s['with'] for s in self.jobs['warm']['steps'] if s.get('id') == 'paper']
        self.assertEqual(warm, {**actions[3]['with'], 'lookup-only': 'true'})
        self.assertNotIn('restore-keys', actions[3]['with'])
        # Only worker 1 may save the servers, and only after it has all of them.
        self.assertEqual(actions[4]['with'], actions[3]['with'])
        build = "steps.changes.outputs.build == 'true' && "
        self.assertEqual([s['if'] for s in actions[3:]], [build + "env.PART == '1'", build + "env.PART != '1'"])
        fetch = self.steps[self.steps.index(actions[3]) + 1]
        self.assertEqual(fetch['run'], 'python3 -I .github/scripts/ci_cache.py paper')
        self.assertEqual(fetch['if'], build + "env.PART == '1' && steps.servers.outputs.cache-hit != 'true'")
        for step in self.steps:
            run = step.get('run', '')
            for forbidden in ('secrets.', 'tee ', 'console.log', 'GITHUB_ENV', 'GITHUB_STEP_SUMMARY', '-X '):
                self.assertNotIn(forbidden, str(step))
            command_lines = [line.strip() for line in run.splitlines() if '::' in line]
            if step is self.verify:
                self.assertEqual(command_lines, ["trap 'printf \"\\n::%s::\\n\" \"$token\"' EXIT",
                                                 "printf '::stop-commands::%s\\n' \"$token\""])
            else:
                self.assertNotIn('::', str(step))
            if 'GITHUB_OUTPUT' in run:
                self.assertEqual(step['id'], 'maven')
                self.assertLess(self.steps.index(step), self.steps.index(self.verify))
        self.assertNotRegex(self.verify['run'].replace('read -ra args <<< "$goals"', ''), r'[|<>]')

    def test_no_artifacts_or_server_tree_in_any_cache(self):
        for step in self.steps:
            action = step.get('uses', '').split('@')[0]
            self.assertNotEqual(action, 'actions/upload-artifact')
            if action == 'actions/setup-java':
                self.assertNotIn('cache', step['with'])
            if action.startswith('actions/cache'):
                paths = step['with']['path'].splitlines()
                if action == 'actions/cache/restore' and 'm2' in paths[0]:
                    self.assertEqual(paths, ['${{ runner.temp }}/m2/*', '!${{ runner.temp }}/m2/com',
                                             '${{ runner.temp }}/m2/com/*', '!${{ runner.temp }}/m2/com/ultikits'])
                else:
                    self.assertEqual(paths, ['~/.cache/ultitools-testkit/paper/*/*/paper.jar',
                                             '~/.cache/ultitools-testkit/paper/*/*/paper.sha256'])

    def test_demo_job_steps_keep_their_order_and_checks(self):
        common = ['Checkout code', 'Classify changed paths', 'Set up JDK 25', 'Read Maven version for the cache key']
        clear = 'Clear download records from earlier runs'
        imports = 'Check demo imports against public APIs'
        remove = 'Remove UltiKits artifacts before cache save'
        reject = 'Reject restored UltiKits artifacts'
        origins = 'Clear origin records of restored artifacts'
        install = 'Install this build into the private Maven repository'
        before = 'Check installed JARs before demo verification'
        after = 'Check installed JARs after demo verification'
        for job, names in {
            'demo-module': ['Cache third-party Maven artifacts', clear, reject, origins, imports, install, before,
                            'Verify the demo as a standalone Maven project',
                            'Check the real-server test skipped for lack of EULA consent',
                            'Verify the external plugin as a standalone Maven project', after, remove,
                            'Show recorded Maven download errors'],
            'paper-1': ['Restore third-party Maven artifacts', 'Cache verified Paper distributions',
                        'Fetch every server for the cache', 'Restore verified Paper distributions', reject,
                            origins, install, before, 'Run the demo and external plugin server tests',
                            'Check the real-server test passed and print startup/shutdown milliseconds',
                            'Check dialog pack listener order', 'Check test kit server tests ran', after],
        }.items():
            with self.subTest(job=job):
                self.assertNotIn('continue-on-error', self.jobs[job])
                steps = self.jobs[job]['steps']
                self.assertEqual([s['name'] for s in steps], common + names)
                runs = {s['name']: s.get('run', '').strip() for s in steps}
                for name in (before, after):
                    self.assertEqual(runs[name], 'bash .github/scripts/check-demo-jars.sh')
                for text in ('group="$RUNNER_TEMP/m2/com/ultikits"', 'if [[ -e "$group" || -L "$group" ]]; then', 'exit 1'):
                    self.assertIn(text, runs[reject])
                if job == 'demo-module':
                    self.assertEqual(runs[imports], 'java .github/scripts/CheckDemoImports.java --self-test')
                    self.assertIn('find "$RUNNER_TEMP/m2" -type f -name \'*.lastUpdated\' -delete', runs[clear])
                    self.assertEqual(runs[remove], 'rm -rf -- "$RUNNER_TEMP/m2/com/ultikits"')
                    external = runs['Verify the external plugin as a standalone Maven project']
                    for token in ('-Dmaven.repo.local="$RUNNER_TEMP/m2"', 'ET.parse("pom.xml")',
                                  '-f examples/external-plugin/pom.xml verify',
                                  '-Dultitools.version="$version"', '-Dultitools.test.failOnSkip=true'):
                        self.assertIn(token, external)
                for run in runs.values():
                    self.assertNotRegex(run.lower(), r'failsafe-reports|latest\.log')

    def test_readme_explains_the_scope_and_publication_limits(self):
        readme = ' '.join((WORKFLOWS.parents[1] / 'examples/demo-module/README.md').read_text().lower().split())
        for text in ('in-process and real-server tests', 'even when the tests pass', '`target`',
                     'not masked', 'external plugin', 'before shutdown', 'later errors are not checked',
                     'does not exercise storage or either scheduled task'):
            self.assertIn(text, readme)
        self.assertNotIn('uuid', readme)

    def test_real_shell_preserves_status_streams_and_command_boundaries(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / '.github').mkdir()
            (root / '.github/scripts').symlink_to(WORKFLOWS.parent / 'scripts')
            (root / 'testkit').symlink_to(WORKFLOWS.parents[1] / 'testkit')
            pom = root / 'pom.xml'
            pom.write_text('<project><version>1.2-demo</version></project>')
            mvn = root / 'mvn'
            mvn.write_text("#!/bin/sh\nprintf '%s\\n' \"$@\" >> args\n"
                           "if [ \"$CHATTER\" = yes ]; then\n"
                           "  printf 'first line\\n::warning::example\\n'\n"
                           "  printf 'example diagnostic\\n' >&2\n"
                           "  printf 'last line'\nfi\n"
                           "if [ \"$6\" = testkit/pom.xml ]; then exit \"$TESTKIT_STATUS\"; fi\n"
                           "exit \"$DEMO_STATUS\"\n")
            mvn.chmod(0o700)
            args = root / 'args'
            # Consent belongs to the CI step (tested separately), never to this shell.
            env = {'PATH': str(root) + ':' + os.defpath, 'RUNNER_TEMP': tmp, 'PART': '1'}
            tokens = set()
            for demo_status, testkit_status in ((0, 0), (7, 0), (0, 8)):
                for chatter in ('yes', 'no'):
                    for merged in (False, True):
                        with self.subTest(demo_status=demo_status, testkit_status=testkit_status,
                                          chatter=chatter, merged=merged):
                            result = subprocess.run(['bash', '-e', '-c', self.verify['run']], cwd=root,
                                                    env=dict(env, DEMO_STATUS=str(demo_status),
                                                             TESTKIT_STATUS=str(testkit_status), CHATTER=chatter),
                                                    stdout=subprocess.PIPE,
                                                    stderr=subprocess.STDOUT if merged else subprocess.PIPE)
                            self.assertEqual(result.returncode, demo_status or testkit_status)
                            prefix = ['-e', '-B', '-ntp', '-Dmaven.repo.local=' + tmp + '/m2', '-f']
                            expected = prefix + ['examples/demo-module/pom.xml', 'verify',
                                                 '-Dultitools.version=1.2-demo', '-Dultitools.test.failOnSkip=true']
                            if not demo_status:
                                expected += prefix + ['testkit/pom.xml']
                                expected += [f'failsafe:{goal}@{execution}'
                                             for execution in ('bukkit-external-plugin', 'also-install-module', 'restart-module', 'smoke', 'in-plugins')
                                             for goal in ('integration-test', 'verify')]
                            self.assertEqual(args.read_text().splitlines(), expected)
                            args.unlink()
                            pause, _, body = result.stdout.partition(b'\n')
                            self.assertRegex(pause, rb'^::stop-commands::[0-9a-f]{32}$')
                            token = pause.split(b'::')[-1]
                            self.assertNotIn(token, tokens)
                            tokens.add(token)
                            diagnostic = b'example diagnostic\n' if chatter == 'yes' else b''
                            payload = (b'first line\n::warning::example\n' + (diagnostic if merged else b'')
                                       + b'last line') if chatter == 'yes' else b''
                            repeats = 1 if demo_status else 2
                            self.assertEqual(body, payload * repeats + b'\n::' + token + b'::\n')
                            if not merged:
                                self.assertEqual(result.stderr, diagnostic * repeats)
            result = subprocess.run(['bash', '-e', '-c', self.verify['run']], cwd=root,
                                    env=dict(env, PART='2', TESTKIT_STATUS='8'), capture_output=True)
            self.assertEqual(result.returncode, 8)
            self.assertEqual(args.read_text().splitlines(), prefix + ['testkit/pom.xml'] + [
                f'failsafe:{goal}@{execution}'
                for execution in ('paper-external-plugin', 'also-install-plugin', 'test-player', 'restart-plugin',
                                  'player-holds')
                for goal in ('integration-test', 'verify')])
            args.unlink(missing_ok=True)
            # Worker 4 runs its share on the oldest supported server.
            (root / 'src/main').mkdir(parents=True)
            (root / 'src/main/resources').symlink_to(WORKFLOWS.parents[1] / 'src/main/resources')
            result = subprocess.run(['bash', '-e', '-c', self.verify['run']], cwd=root,
                                    env=dict(env, PART='4', TESTKIT_STATUS='0', JAVA_HOME='new', JAVA_HOME_21_X64='old'),
                                    capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            passed = args.read_text().splitlines()
            self.assertEqual(passed[-3:], ['failsafe:verify@smoke', '-Dultitools.test.paperServer=1.21.8',
                                           '-Dultitools.test.paperJava=old'])
            args.unlink()
            # The workers after that have no Failsafe goals of their own: they package the demo and start the other servers.
            scripts = root / '.github/scripts'
            scripts.unlink()
            shutil.copytree(WORKFLOWS.parent / 'scripts', scripts, ignore=shutil.ignore_patterns('tests', '__pycache__'))
            (scripts / 'ci_servers.py').write_text("WORKERS = 2\ndef run(version, worker):\n"
                                                   "    open('args', 'a').write(f'servers {version} {worker}\\n')\n"
                                                   "    return 9\n")
            result = subprocess.run(['bash', '-e', '-c', self.verify['run']], cwd=root,
                                    env=dict(env, PART='7', DEMO_STATUS='0'), capture_output=True)
            self.assertEqual(result.returncode, 9, result.stderr)
            self.assertEqual(args.read_text().splitlines(), prefix + [
                'examples/demo-module/pom.xml', 'package', '-DskipTests', '-Dultitools.version=1.2-demo', 'servers 1.2-demo 1'])
            args.unlink()
            pom.unlink()
            result = subprocess.run(['bash', '-e', '-c', self.verify['run']], cwd=root, env=env, capture_output=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse(args.exists(), 'Maven ran after the version lookup failed')
