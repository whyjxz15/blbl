import importlib.util
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

scripts = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(scripts))
spec = importlib.util.spec_from_file_location('actions_version', scripts / 'actions_version.py')
versioning = importlib.util.module_from_spec(spec)
spec.loader.exec_module(versioning)


class ActionsVersionTest(unittest.TestCase):
    # Actual behavior: start at ANCHOR_VERSION (142 = 134 + 8 deleted post-anchor runs),
    # then count all repository run IDs after the anchor and before this run,
    # regardless of workflow; include this run once.
    def test_successive_workflows_share_one_increasing_sequence(self):
        base = versioning.ANCHOR_RUN_ID
        with patch.object(versioning, 'api', return_value={'workflow_runs': [{'id': base}]}):
            self.assertEqual(143, versioning.version_for_run('owner/repo', base + 1))
        with patch.object(versioning, 'api', return_value={'workflow_runs': [
            {'id': base + 3}, {'id': base + 2}, {'id': base + 1}, {'id': base},
        ]}):
            self.assertEqual(145, versioning.version_for_run('owner/repo', base + 3))
            self.assertEqual(144, versioning.version_for_run('owner/repo', base + 2))

    def test_pagination_and_older_anchor(self):
        base = versioning.ANCHOR_RUN_ID
        first = [{'id': base + n} for n in range(150, 50, -1)]
        second = [{'id': base + 50}, {'id': base + 1}, {'id': base}]
        with patch.object(versioning, 'api', side_effect=[{'workflow_runs': first}, {'workflow_runs': second}]):
            self.assertEqual(245, versioning.version_for_run('owner/repo', base + 200))
        with self.assertRaises(ValueError):
            versioning.version_for_run('owner/repo', base)


if __name__ == '__main__':
    unittest.main()
