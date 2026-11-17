"""Real temporary git history; never run builds, publish or deploy."""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'classify-ci-scope.py'
spec = importlib.util.spec_from_file_location('scope', SCRIPT)
scope = importlib.util.module_from_spec(spec); spec.loader.exec_module(scope)


class ScopeTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(); self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.git('init', '-q'); self.git('config', 'user.name', 'Fixture'); self.git('config', 'user.email', 'fixture@example.invalid')
        self.git('config', 'core.autocrlf', 'false')
        self.write('AGENTS.md', 'baseline'); self.write('mate-api/app.kt', 'baseline')
        self.base = self.commit()

    def git(self, *args):
        return subprocess.check_output(['git', '-C', str(self.root), *args], stderr=subprocess.DEVNULL).decode().strip()

    def write(self, name, data):
        path = self.root / name; path.parent.mkdir(parents=True, exist_ok=True); path.write_text(data)

    def commit(self):
        self.git('add', '-A'); self.git('commit', '-qm', 'fixture'); return self.git('rev-parse', 'HEAD')

    def check(self, head, full, event='pull_request', base=None):
        before = base or self.base
        payload = ({'pull_request': {'base': {'sha': before}, 'head': {'sha': head}}} if event=='pull_request'
                   else {'ref': 'refs/heads/dev', 'before': before, 'after': head})
        actual, reason = scope.classify(self.root, event, payload)
        self.assertEqual(actual, full, reason)

    def test_harness_only_pr_and_push(self):
        self.write('AGENTS.md', 'updated'); self.write('.agents/workflows/design.md', 'instructions')
        head = self.commit(); self.check(head, False); self.check(head, False, 'push')

    def test_product_and_mixed(self):
        self.write('mate-api/app.kt', 'product'); self.write('AGENTS.md', 'updated')
        head = self.commit(); self.check(head, True); self.check(head, True, 'push')

    def test_unknown_build_runtime_and_classifier_are_full(self):
        for name in ['ops/runtime/Dockerfile', 'ops/classify-ci-scope.py', '.github/workflows/ci.yml',
                     '.agents/bin/gradle-safe', '.agents/bin/dev-server', 'settings.gradle.kts', 'unknown.txt']:
            with self.subTest(name=name):
                self.assertFalse(scope.harness_path(name))

    def test_deleted_product_and_rename_into_harness(self):
        self.git('mv', 'mate-api/app.kt', 'removed.md'); self.check(self.commit(), True)
        self.git('mv', 'removed.md', 'AGENTS-renamed.md'); self.check(self.commit(), True)

    def test_product_renamed_exact_harness_path(self):
        self.git('rm', 'AGENTS.md'); self.git('mv', 'mate-api/app.kt', 'AGENTS.md'); self.check(self.commit(), True)

    def test_harness_deletion(self):
        self.git('rm', 'AGENTS.md'); self.check(self.commit(), False)

    def test_symlink_under_harness_is_full(self):
        p=self.root/'.agents/docs/link'; p.parent.mkdir(parents=True); p.symlink_to('../../mate-api/app.kt')
        self.check(self.commit(), True)

    def test_multicommit_push_includes_earlier_product(self):
        self.write('mate-api/app.kt', 'changed'); self.commit(); self.write('AGENTS.md', 'changed')
        self.check(self.commit(), True, 'push')

    def test_pr_uses_merge_base_not_base_tip(self):
        self.write('AGENTS.md', 'feature'); head=self.commit()
        self.git('checkout', '--detach', self.base); self.write('mate-api/app.kt', 'base-only'); base=self.commit()
        self.check(head, False, base=base)
        self.check(head, True, 'push', base=base)  # non-ancestor push is ambiguous

    def test_missing_zero_empty_and_unsupported_fail_closed(self):
        self.check(self.base, True)
        self.check(self.base, True, 'push', base='0'*40)
        self.check(self.base, True, base='f'*40)
        self.assertTrue(scope.classify(self.root, 'workflow_dispatch', {})[0])
        self.assertTrue(scope.classify(self.root, 'pull_request', {})[0])

    def test_cli_corrupt_payload_outputs_full(self):
        event=self.root/'event'; event.write_text('{'); output=self.root/'output'
        env={**os.environ, 'GITHUB_EVENT_PATH':str(event), 'GITHUB_EVENT_NAME':'push', 'GITHUB_OUTPUT':str(output)}
        subprocess.run(['python3', '-B', str(SCRIPT)], cwd=self.root, env=env, check=True, capture_output=True)
        self.assertEqual(output.read_text(), 'full-qc=true\n')


if __name__ == '__main__': unittest.main()
