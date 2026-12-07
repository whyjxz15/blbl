import importlib.util
from pathlib import Path
import unittest
import tempfile
import os
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('package_schedule', Path(__file__).resolve().parents[1] / 'package_schedule.py')
schedule = importlib.util.module_from_spec(spec)
spec.loader.exec_module(schedule)


class PackageScheduleTest(unittest.TestCase):
    # Actual rule: inspect up to four preceding runs. A complete set among them means fewer than five runs since that package.
    # A forced or interrupted attempt is retried; with no history wait until run five.
    def test_fifth_and_retry_after_interrupted_upload(self):
        self.assertFalse(schedule.package_due(['none', 'none', 'none', 'success']))
        self.assertTrue(schedule.package_due(['none', 'none', 'none', 'none']))
        self.assertTrue(schedule.package_due(['none', 'attempted']))

    def test_scheduled_run_failing_before_packaging_is_retried(self):
        # Four earlier ordinary runs make the fifth due even when it never reached packaging.
        self.assertTrue(schedule.package_due(['none'] * 5))
        self.assertTrue(schedule.package_due(['none'] * 8))
        self.assertFalse(schedule.package_due(['success'] + ['none'] * 5))

    def test_first_run_without_history_does_not_package(self):
        self.assertFalse(schedule.package_due([]))
        self.assertFalse(schedule.package_due(['none', 'none', 'none']))

    def test_attempts_count_reruns_by_start_time_and_exclude_current_and_newer(self):
        def run(id, attempt, date):
            return {'id': id, 'run_attempt': attempt, 'run_started_at': date}
        old_first = run(101, 1, '2026-01-01T00:00:00Z')
        newer = run(102, 1, '2026-01-02T00:00:00Z')
        old_rerun = run(101, 2, '2026-01-03T00:00:00Z')
        current = run(103, 1, '2026-01-04T00:00:00Z')
        future = run(104, 1, '2026-01-05T00:00:00Z')
        def api(path):
            if '/runs/103/attempts/1' in path: return current
            if '/runs/101/attempts/1' in path: return old_first
            return {'workflow_runs': [future, current, newer, old_rerun]}
        with patch.object(schedule, 'api', side_effect=api):
            previous = schedule.previous_attempts('owner/repo', 'feature/a', 103, 1)
        self.assertEqual([(101, 2), (102, 1), (101, 1)],
                         [(run['id'], run['run_attempt']) for run in previous])
        self.assertTrue(schedule.package_due(['none'] * len(previous) + ['none']))

    def test_current_rerun_counts_its_previous_attempt(self):
        first = {'id': 101, 'run_attempt': 1, 'run_started_at': '2026-01-01T00:00:00Z'}
        second = {'id': 101, 'run_attempt': 2, 'run_started_at': '2026-01-03T00:00:00Z'}
        def api(path):
            if '/runs/101/attempts/2' in path: return second
            if '/runs/101/attempts/1' in path: return first
            return {'workflow_runs': [second]}
        with patch.object(schedule, 'api', side_effect=api):
            previous = schedule.previous_attempts('owner/repo', 'branch', 101, 2)
        self.assertEqual([(101, 1)], [(x['id'], x['run_attempt']) for x in previous])

    def test_unrelated_manual_workflow_is_not_a_forced_package(self):
        unrelated = {'path': '.github/workflows/other.yml', 'event': 'workflow_dispatch'}
        ci = {'path': '.github/workflows/ci.yml', 'event': 'workflow_dispatch'}
        self.assertFalse(schedule.package_attempted(unrelated, []))
        self.assertTrue(schedule.package_attempted(ci, []))

    def test_reusable_manual_workflow_only_forces_when_caller_requests_it(self):
        # A manual legacy workflow is counted but is not itself a forced package.
        # The main CI explicitly sets PACKAGE_REQUESTED for its manual dispatch.
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / 'output'
            env = {'GITHUB_REPOSITORY': 'owner/repo', 'GITHUB_REF_NAME': 'branch',
                   'GITHUB_RUN_ID': '100', 'GITHUB_OUTPUT': str(output),
                   'GITHUB_EVENT_NAME': 'workflow_dispatch', 'PACKAGE_REQUESTED': 'false'}
            with patch.dict(os.environ, env, clear=True), patch.object(schedule, 'previous_attempts', return_value=[]):
                schedule.main()
            self.assertEqual('package=false\n', output.read_text())
            output.write_text('')
            env['PACKAGE_REQUESTED'] = 'true'
            with patch.dict(os.environ, env, clear=True):
                schedule.main()
            self.assertEqual('package=true\n', output.read_text())

    def test_jobs_paginate_and_api_errors_propagate(self):
        first = [{'id': i} for i in range(100)]
        with patch.object(schedule, 'api', side_effect=[{'jobs': first}, {'jobs': [{'id': 100}]}]):
            self.assertEqual(101, len(schedule.run_jobs('owner/repo', 123, 1)))
        with patch.object(schedule, 'api', side_effect=RuntimeError('API unavailable')):
            with self.assertRaises(RuntimeError):
                schedule.run_jobs('owner/repo', 123, 1)

    def test_package_requires_four_successful_upload_steps(self):
        names = schedule.UPLOAD_STEPS
        complete = [{'steps': [{'name': name, 'conclusion': 'success'} for name in names]}]
        self.assertTrue(schedule.uploaded_all_apks(complete))
        incomplete = [{'steps': [{'name': name, 'conclusion': 'success' if i < 3 else 'cancelled'}
                                 for i, name in enumerate(sorted(names))]}]
        self.assertFalse(schedule.uploaded_all_apks(incomplete))
        self.assertFalse(schedule.uploaded_all_apks([]))


if __name__ == '__main__':
    unittest.main()
