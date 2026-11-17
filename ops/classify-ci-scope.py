#!/usr/bin/env python3
"""Fail closed: skip product QC only for a fully known harness-only range."""
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess

HARNESS_FILES = frozenset({
    'AGENTS.md', '.github/pull_request_template.md', '.github/workflows/harness-ci.yml',
    '.agents/bin/workflow', '.agents/bin/workflow-self-test',
    '.agents/bin/pr-evidence.py', '.agents/bin/pr-evidence-test.py',
    '.agents/bin/pr-evidence-workflow-test.py',
    '.agents/bin/review-score.py', '.agents/bin/review-score-test.py',
    '.agents/bin/review-whitespace.py', '.agents/bin/review-whitespace-test.py',
    '.agents/bin/harness-telemetry.py', '.agents/bin/harness-telemetry-test.py',
    '.agents/bin/stable-harness-check',
})
HARNESS_DIRS = ('.agents/docs/', '.agents/workflows/', '.agents/rules/',
                '.agents/skills/', '.agents/review-score/')


def harness_path(path):
    if str(PurePosixPath(path)) != path or path.startswith('/') or '..' in PurePosixPath(path).parts:
        return False
    return path in HARNESS_FILES or path.startswith(HARNESS_DIRS)


def git(root, *args):
    return subprocess.check_output(['git', '-C', str(root), *args], stderr=subprocess.DEVNULL, timeout=30)


def commit(root, sha):
    if not isinstance(sha, str) or re.fullmatch(r'[0-9a-f]{40}', sha) is None or sha == '0'*40:
        raise ValueError('unknown comparison commit')
    git(root, 'cat-file', '-e', sha + '^{commit}')
    return sha


def classify(root, event_name, event):
    """Return full_qc, reason. No data or environment mutation."""
    try:
        if event_name == 'pull_request':
            pr = event['pull_request']
            base = commit(root, pr['base']['sha']); head = commit(root, pr['head']['sha'])
            base = git(root, 'merge-base', base, head).decode().strip()
        elif event_name == 'push' and event.get('ref') in ('refs/heads/dev', 'refs/heads/main'):
            base = commit(root, event['before']); head = commit(root, event['after'])
            # Rewritten history is ambiguous; never skip verification on force pushes.
            git(root, 'merge-base', '--is-ancestor', base, head)
        else:
            return True, 'unsupported-event'
        # No rename detection: both old/deleted and new paths are classified.
        raw = git(root, 'diff', '--raw', '-z', '--no-renames', base, head, '--')
        tokens = raw.split(b'\0')
        if tokens[-1] != b'':
            raise ValueError('incomplete diff')
        tokens.pop()
        if not tokens:
            return True, 'empty-range'
        if len(tokens) % 2:
            raise ValueError('invalid diff')
        for offset in range(0, len(tokens), 2):
            metadata = tokens[offset].decode('ascii').split()
            if len(metadata) != 5 or not metadata[0].startswith(':'):
                raise ValueError('invalid metadata')
            old_mode, new_mode = metadata[0][1:], metadata[1]
            if old_mode not in ('000000', '100644', '100755') or new_mode not in ('000000', '100644', '100755'):
                return True, 'nonregular-change'
            if metadata[4] not in ('A', 'M', 'D'):
                return True, 'unknown-change'
            if not harness_path(tokens[offset+1].decode('utf-8')):
                return True, 'product-or-unknown-path'
        return False, 'harness-only'
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError):
        return True, 'comparison-unavailable'


def main():
    try:
        event = json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_text())
        full, reason = classify(Path.cwd(), os.environ.get('GITHUB_EVENT_NAME'), event)
    except (ValueError, KeyError, TypeError, OSError):
        full, reason = True, 'event-unavailable'
    # Errors publishing the result fail the job rather than silently skipping QC.
    with open(os.environ['GITHUB_OUTPUT'], 'a') as output:
        output.write('full-qc=' + str(full).lower() + '\n')
    print('CI scope: ' + reason + '; full-qc=' + str(full).lower())


if __name__ == '__main__':
    main()
