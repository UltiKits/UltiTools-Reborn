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
