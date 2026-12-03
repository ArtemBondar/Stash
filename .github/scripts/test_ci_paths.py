import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import ci_paths


class ClassificationTests(unittest.TestCase):
    def test_paths(self):
        cases = [
            (['shared/src/Store.kt'], ci_paths.JOBS),
            (['iosApp/src/Main.kt'], {'ios'}),
            (['shared/test@ios/Test.kt'], {'ios'}),
            (['androidApp/src/Main.kt'], {'android'}),
            (['desktopApp/src/Main.kt'], {'jvm'}),
            (['shared/test@jvm/Test.kt'], {'jvm'}),
            (['webApp/src/Main.kt'], {'web'}),
            (['webApp/module.yaml'], ci_paths.JOBS),
            (['.github/workflows/ci.yml'], ci_paths.JOBS),
            (['project.yaml'], ci_paths.JOBS),
            (['unknown/new-file'], ci_paths.JOBS),
            (['androidApp/src/A.kt', 'iosApp/src/B.kt'], {'android', 'ios'}),
            (['docs/design.md', 'README.md'], set()),
        ]
        for paths, expected in cases:
            with self.subTest(paths=paths):
                self.assertEqual(ci_paths.classify(paths), expected)

    def test_deleted_and_renamed_paths(self):
        with tempfile.TemporaryDirectory() as directory:
            def git(*args):
                return subprocess.check_output(['git', '-C', directory, *args], stderr=subprocess.DEVNULL).decode().strip()
            git('init')
            git('config', 'user.email', 'test@example.invalid')
            git('config', 'user.name', 'Test')
            root = Path(directory)
            (root / 'iosApp').mkdir()
            (root / 'iosApp' / 'old').write_text('content')
            git('add', '.')
            git('commit', '-m', 'base')
            base = git('rev-parse', 'HEAD')
            (root / 'androidApp').mkdir()
            (root / 'iosApp' / 'old').rename(root / 'androidApp' / 'new')
            git('add', '-A')
            git('commit', '-m', 'rename')
            head = git('rev-parse', 'HEAD')
            previous = os.getcwd()
            try:
                os.chdir(directory)
                self.assertEqual(ci_paths.classify(ci_paths.changed_paths(base, head)), {'android', 'ios'})
            finally:
                os.chdir(previous)

    def test_release_and_diff_failure_run_everything(self):
        with tempfile.NamedTemporaryFile() as output:
            env = {'EVENT_NAME': 'workflow_dispatch', 'GITHUB_OUTPUT': output.name}
            with patch.dict(os.environ, env, clear=True):
                ci_paths.main()
            self.assertEqual(Path(output.name).read_text().count('=true'), len(ci_paths.JOBS))
        with tempfile.NamedTemporaryFile() as output:
            env = {'EVENT_NAME': 'pull_request', 'BASE_SHA': 'bad', 'HEAD_SHA': 'bad', 'GITHUB_OUTPUT': output.name}
            with patch.dict(os.environ, env, clear=True), patch.object(ci_paths, 'changed_paths', side_effect=subprocess.CalledProcessError(1, 'git')):
                ci_paths.main()
            self.assertEqual(Path(output.name).read_text().count('=true'), len(ci_paths.JOBS))


if __name__ == '__main__':
    unittest.main()
