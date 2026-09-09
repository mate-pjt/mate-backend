#!/usr/bin/env python3
"""실제 wrapper를 임시 저장소에서 검증한다. 실제 Gradle은 복사하지 않는다."""

import errno
import ctypes
import fcntl
import json
import os
import pwd
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import unittest


ROOT = Path(__file__).resolve().parents[2]
PHASE_TIMEOUT = 20.0

# 자식은 자신에게만 할당된 종료 파일이 생성되면 종료한다. 감독자를 SIGKILL한
# 시나리오에서도 테스트가 임의 PID를 찾아 신호를 보내지 않고 회수할 수 있다.
FAKE_CHILD = r'''
import json, os, signal, sys, time
from pathlib import Path
root = Path(os.environ['LOCK_TEST_CASE'])
token = os.environ['LOCK_TEST_TOKEN']
control = Path(os.environ['LOCK_TEST_CONTROL'])
def event(kind, **values):
    with (root / (token + '.events')).open('a') as out:
        out.write(json.dumps(dict(kind=kind, **values)) + '\n')
        out.flush()
def received(number, frame):
    event('signal', number=number)
    if os.environ.get('LOCK_TEST_IGNORE_SIGNAL') == '1':
        return
    raise SystemExit(128 + number)
for number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
    signal.signal(number, received)
try:
    event('enter', argv=sys.argv[1:], cwd=os.getcwd(), pid=os.getpid())
    if os.environ.get('LOCK_TEST_CLOSE_FDS') == '1':
        # fixture 종료 제어는 파일이므로 모든 비표준 FD를 닫아도 동작한다.
        import resource
        limit = min(resource.getrlimit(resource.RLIMIT_NOFILE)[0], 65536)
        for fd in range(3, int(limit)):
            try: os.close(fd)
            except OSError: pass
        event('fds_closed')
    event('ready')
    end = time.monotonic() + 90
    while time.monotonic() < end:
        if control.exists():
            break
        time.sleep(0.02)
    else:
        event('fixture_timeout')
        raise SystemExit(124)
    if os.environ.get('LOCK_TEST_STDIO') == '1':
        sys.stdout.write(sys.stdin.read())
        sys.stderr.write('fixture-stderr\n')
    if os.environ.get('LOCK_TEST_SELF_SIGNAL'):
        number = int(os.environ['LOCK_TEST_SELF_SIGNAL'])
        event('abrupt_signal', number=number)
        signal.signal(number, signal.SIG_DFL)
        os.kill(os.getpid(), number)
    raise SystemExit(int(os.environ.get('LOCK_TEST_EXIT', '0')))
finally:
    event('exit')
'''


class WrapperCase(unittest.TestCase):
    """각 case는 파일·Popen handle을 소유하고 원본 로그를 보존한다."""

    def setUp(self):
        # macOS의 TMPDIR alias를 fixture 루트에서만 정규화한다. 제품 입력을
        # 자동 보정하지 않으며 거절 테스트는 별도로 원래 문자열을 전달한다.
        self.case = Path(tempfile.mkdtemp(prefix='test-gradle-lock-')).resolve()
        self.lock = self.case / 'shared.lock'
        self.jobs = []
        self.tokens = []
        self.token_jobs = {}
        self.controls = []
        self.logs = []
        self.addCleanup(self.cleanup_owned)
        for name in ('gradle-safe', 'gradle-safe-lock.py'):
            self.assertTrue((ROOT / '.agents/bin' / name).is_file(),
                            'Stable runtime is required before test execution: ' + name)

    def cleanup_owned(self):
        # fixture 제어 파일로 종료한다. 고아 자식 PID에는 신호를 보내지 않는다.
        for control in self.controls:
            control.touch()
        for job in self.jobs:
            try:
                job.wait(timeout=PHASE_TIMEOUT)
            except subprocess.TimeoutExpired:
                job.terminate()
                try:
                    job.wait(timeout=PHASE_TIMEOUT)
                except subprocess.TimeoutExpired:
                    job.kill()
                    job.wait(timeout=PHASE_TIMEOUT)
        for stream in self.logs:
            stream.close()
        # 실패 재현에 필요한 fixture와 원본 로그는 삭제하지 않는다.
        print('evidence: ' + str(self.case), file=sys.stderr)
        # 감독자가 먼저 죽었어도 실제로 진입한 fixture 자식의 종료를 확인한다.
        # 종료하지 않은 자식을 PID 검색으로 정리하거나 성공으로 간주하지 않는다.
        for token in self.tokens:
            if any(event['kind'] == 'enter' for event in self.events(token)):
                if any(event['kind'] == 'abrupt_signal' for event in self.events(token)):
                    # signal 기본 종료는 finally를 실행하지 않는다. 이 경우 감독자의
                    # 실제 wait 완료를 증거로 사용하며 exit event를 꾸며내지 않는다.
                    self.assertIsNotNone(self.token_jobs[token].poll())
                else:
                    self.await_event(token, 'exit')

    def repo(self, name):
        repo = self.case / name
        binary = repo / '.agents/bin'
        binary.mkdir(parents=True)
        (repo / 'mate-api').mkdir()
        for source in ('gradle-safe', 'gradle-safe-lock.py'):
            shutil.copy2(ROOT / '.agents/bin' / source, binary / source)
        gradlew = repo / 'mate-api/gradlew'
        gradlew.write_text('#!' + sys.executable + '\n' + FAKE_CHILD)
        gradlew.chmod(0o700)
        return repo

    def start(self, token, args=('help',), *, prepare=None, input_bytes=None, **extra):
        repo = self.repo(token)
        if prepare is not None:
            prepare(repo)
        self.assertTrue(self.lock.is_relative_to(self.case))
        control = self.case / (token + '.release')
        self.controls.append(control)
        env = {
            'PATH': os.pathsep.join((str(Path(sys.executable).parent), '/usr/bin', '/bin')),
            'PYTHONDONTWRITEBYTECODE': '1',
            'MATE_BACKEND_GRADLE_LOCK_DIR': str(self.lock),
            'MATE_BACKEND_GRADLE_LOCK_WAIT_SECONDS': '0.05',
            'LOCK_TEST_CASE': str(self.case), 'LOCK_TEST_TOKEN': token,
            'LOCK_TEST_CONTROL': str(control), **extra,
        }
        stdout = (self.case / (token + '.stdout')).open('wb')
        stderr = (self.case / (token + '.stderr')).open('wb')
        self.logs.extend((stdout, stderr))
        stdin = subprocess.DEVNULL
        if input_bytes is not None:
            input_path = self.case / (token + '.stdin')
            input_path.write_bytes(input_bytes)
            stdin = input_path.open('rb')
            self.logs.append(stdin)
        job = subprocess.Popen(
            ['/bin/bash', str(repo / '.agents/bin/gradle-safe'), *args],
            env=env, cwd=repo, stdin=stdin,
            stdout=stdout, stderr=stderr, start_new_session=True,
        )
        self.jobs.append(job)
        self.tokens.append(token)
        self.token_jobs[token] = job
        return job, control

    def events(self, token):
        path = self.case / (token + '.events')
        if not path.exists():
            return []
        # append 중인 마지막 줄은 다음 poll에서 읽는다.
        return [json.loads(line) for line in path.read_text().splitlines(keepends=True)
                if line.endswith('\n')]

    def await_event(self, token, kind):
        deadline = time.monotonic() + PHASE_TIMEOUT
        while time.monotonic() < deadline:
            for event in self.events(token):
                if event['kind'] == kind:
                    return event
            time.sleep(0.02)
        self.fail('Expected fixture event ' + token + ':' + kind)

    def assert_no_entry(self, token):
        self.assertFalse(any(e['kind'] == 'enter' for e in self.events(token)),
                         'SAFETY: forbidden child entered')

    def await_waiting(self, token, job):
        # 실제 helper가 flock 경합을 확인한 뒤 내는 진단을 관측한다.
        # 시작 지연만으로 자식이 아직 없다는 사실을 배타 성공으로 오인하지 않는다.
        deadline = time.monotonic() + PHASE_TIMEOUT
        while time.monotonic() < deadline:
            output = b''.join((self.case / (token + suffix)).read_bytes()
                              for suffix in ('.stdout', '.stderr'))
            if b'Another Backend Gradle run holds the lock; waiting.' in output:
                self.assertIsNone(job.poll(), 'Contender exited while waiting')
                self.assert_no_entry(token)
                return
            if job.poll() is not None:
                self.fail('Contender exited before observed lock contention: ' + token)
            time.sleep(0.02)
        self.fail('Contender never reached observed lock contention: ' + token)

    def assert_locked(self):
        with self.lock.open('rb') as lock:
            try:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except OSError as error:
                self.assertIn(error.errno, (errno.EAGAIN, errno.EACCES))
            else:
                fcntl.flock(lock, fcntl.LOCK_UN)
                self.fail('SAFETY: active child has no OS exclusion')

    def release(self, control):
        control.touch()

    def assert_unlocked(self):
        with self.lock.open('rb') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            fcntl.flock(lock, fcntl.LOCK_UN)

    def last_record(self):
        return json.loads(self.lock.read_bytes().splitlines()[-1])

    def assert_refused(self, token, **kwargs):
        child, _ = self.start(token, **kwargs)
        self.assertNotEqual(child.wait(PHASE_TIMEOUT), 0)
        self.assert_no_entry(token)

    def write_records(self, *records):
        self.lock.write_bytes(b''.join(json.dumps(r).encode() + b'\n' for r in records))
        self.lock.chmod(0o600)

    def record(self, state='active', **changes):
        return dict(dict(version=1, state=state, pid=2147483647,
                         repository=str(self.case), started_ns=1), **changes)

    def completed_pair(self, **changes):
        active = self.record(**changes)
        return (json.dumps(active) + '\n' +
                json.dumps(dict(active, state='idle')) + '\n').encode()

    def assert_invalid_journal(self, raw, token):
        """완성 쌍의 단일 필드 오류가 미완료 거절에 가려지지 않도록 진입부터 확인한다."""
        self.lock.write_bytes(raw)
        self.lock.chmod(0o600)
        inode = self.lock.stat().st_ino
        child, control = self.start(token)
        # 잘못된 수용 구현도 곧 종료시켜 timeout이 안전 assertion을 가리지 않게 한다.
        self.release(control)
        code = child.wait(PHASE_TIMEOUT)
        self.assert_no_entry(token)
        self.assertNotEqual(code, 0)
        self.assertEqual(self.lock.read_bytes(), raw)
        self.assertEqual(self.lock.stat().st_ino, inode)


class ExclusionTests(WrapperCase):
    def test_external_real_flock_holder_blocks_until_release(self):
        self.write_records(self.record(), self.record('idle'))
        # 이 테스트 프로세스는 wrapper 밖에서 OS 잠금을 보유하는 별도 소유자다.
        with self.lock.open('rb') as external:
            fcntl.flock(external, fcntl.LOCK_EX)
            child, control = self.start('external-contender')
            self.await_waiting('external-contender', child)
            self.assert_no_entry('external-contender')
            fcntl.flock(external, fcntl.LOCK_UN)
        self.await_event('external-contender', 'ready')
        self.release(control)
        self.assertEqual(child.wait(PHASE_TIMEOUT), 0)

    def test_two_repositories_handoff_preserves_inode(self):
        first, control = self.start('first')
        self.await_event('first', 'ready')
        inode = self.lock.stat().st_ino
        self.assert_locked()
        second, second_control = self.start('second')
        self.await_waiting('second', second)
        self.assertIsNone(first.poll())
        self.assertIsNone(second.poll())
        self.assert_no_entry('second')
        self.release(control)
        self.assertEqual(first.wait(PHASE_TIMEOUT), 0)
        self.await_event('second', 'ready')
        self.assertTrue(any(e['kind'] == 'exit' for e in self.events('first')))
        self.assert_locked()
        self.release(second_control)
        self.assertEqual(second.wait(PHASE_TIMEOUT), 0)
        self.assertEqual(self.lock.stat().st_ino, inode,
                         'SAFETY: permanent lock inode was replaced')


class WaitCancellationTests(WrapperCase):
    def test_cancel_waiter_does_not_signal_owner(self):
        first, control = self.start('owner')
        self.await_event('owner', 'ready')
        for number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP, signal.SIGKILL):
            with self.subTest(signal=number):
                token = 'waiter-' + str(number)
                waiter, _ = self.start(token)
                self.await_waiting(token, waiter)
                self.assert_no_entry(token)
                waiter.send_signal(number)
                self.assertNotEqual(waiter.wait(PHASE_TIMEOUT), 0)
                self.assertIsNone(first.poll())
                self.assert_locked()
                self.assertFalse(any(e['kind'] == 'signal' for e in self.events('owner')))
        self.release(control)
        self.assertEqual(first.wait(PHASE_TIMEOUT), 0)


class RecordTests(WrapperCase):
    def test_missing_duplicate_and_mismatched_records_are_rejected(self):
        active = self.record()
        missing = dict(active)
        del missing['pid']
        duplicate = self.completed_pair().replace(b'"version": 1', b'"version": 1, "version": 1')
        samples = [(json.dumps(missing) + '\n' +
                    json.dumps(dict(missing, state='idle')) + '\n').encode(),
                   duplicate, b'[]\n', b'\xff\n',
                   json.dumps(active).encode() + b'\n' +
                   json.dumps(self.record('idle', started_ns=2)).encode() + b'\n',
                   json.dumps(self.record('idle')).encode() + b'\n',
                   b' ' * 4097 + b'\n']
        for index, raw in enumerate(samples):
            with self.subTest(schema_case=index):
                self.assert_invalid_journal(raw, 'schema-' + str(index))

    def test_capacity_exhaustion_refuses_without_compaction(self):
        pair = (json.dumps(self.record()).encode() + b'\n' +
                json.dumps(self.record('idle')).encode() + b'\n')
        original = pair * ((1024 * 1024 // len(pair)) + 1)
        self.lock.write_bytes(original)
        self.lock.chmod(0o600)
        inode = self.lock.stat().st_ino
        self.assert_refused('capacity')
        self.assertIn(b'capacity', (self.case / 'capacity.stderr').read_bytes())
        self.assertEqual(self.lock.read_bytes(), original)
        self.assertEqual(self.lock.stat().st_ino, inode)

    def test_active_record_does_not_depend_on_pid_liveness(self):
        self.write_records(self.record())
        original = self.lock.read_bytes()
        self.assert_unlocked()
        self.assert_refused('active')
        self.assertEqual(self.lock.read_bytes(), original)

    def test_unknown_schema_is_rejected(self):
        for index, changes in enumerate(({'version': 2}, {'version': True},
                                        {'pid': 0}, {'started_ns': '1'},
                                        {'started_ns': True},
                                        {'repository': 'relative'})):
            with self.subTest(changes=changes):
                self.assert_invalid_journal(self.completed_pair(**changes), 'invalid-' + str(index))

    def test_unknown_state_transition_is_rejected_separately(self):
        self.assert_invalid_journal(self.completed_pair(state='unknown'), 'unknown-state')

    def test_completed_execution_allows_next_run(self):
        first, control = self.start('completed')
        self.await_event('completed', 'ready')
        self.assertEqual(self.last_record()['state'], 'active')
        self.release(control)
        self.assertEqual(first.wait(PHASE_TIMEOUT), 0)
        self.assertEqual(self.last_record()['state'], 'idle')
        second, control = self.start('next')
        self.await_event('next', 'ready')
        self.release(control)
        self.assertEqual(second.wait(PHASE_TIMEOUT), 0)

    def test_existing_empty_file_is_not_fresh_creation(self):
        self.lock.touch(mode=0o600)
        inode = self.lock.stat().st_ino
        child, _ = self.start('empty')
        self.assertNotEqual(child.wait(PHASE_TIMEOUT), 0)
        self.assert_no_entry('empty')
        self.assertEqual(self.lock.read_bytes(), b'')
        self.assertEqual(self.lock.stat().st_ino, inode)

    def test_partial_record_is_rejected_unchanged(self):
        original = b'{"version":'
        self.lock.write_bytes(original)
        self.lock.chmod(0o600)
        child, _ = self.start('partial')
        self.assertNotEqual(child.wait(PHASE_TIMEOUT), 0)
        self.assert_no_entry('partial')
        self.assertEqual(self.lock.read_bytes(), original)


class FileSafetyTests(WrapperCase):
    def test_real_file_permission_denial(self):
        self.assertNotEqual(os.geteuid(), 0, 'ENV: permission proof requires non-root user')
        self.write_records(self.record(), self.record('idle'))
        self.lock.chmod(0)
        try:
            with self.assertRaises(PermissionError):
                os.open(self.lock, os.O_RDWR)
            self.assert_refused('permission')
            self.assertEqual(self.lock.stat().st_mode & 0o777, 0)
        finally:
            self.lock.chmod(0o600)

    def test_real_parent_creation_permission_denial(self):
        self.assertNotEqual(os.geteuid(), 0, 'ENV: permission proof requires non-root user')
        parent = self.case / 'read-only'
        parent.mkdir(mode=0o700)
        self.lock = parent / 'lock'
        parent.chmod(0o500)
        try:
            with self.assertRaises(PermissionError):
                os.open(self.lock, os.O_RDWR | os.O_CREAT | os.O_EXCL, 0o600)
            self.assert_refused('parent-permission')
            self.assertFalse(self.lock.exists())
        finally:
            parent.chmod(0o700)

    def test_socket_is_rejected(self):
        with socket.socket(socket.AF_UNIX) as server:
            # macOS의 짧은 UNIX socket 경로 한계를 넘지 않는 fixture 이름을 쓴다.
            self.lock = self.case / 's'
            server.bind(str(self.lock))
            self.assert_refused('socket')

    def test_dangling_symlink_is_preserved(self):
        target = self.case / 'absent'
        self.lock.symlink_to(target)
        self.assert_refused('dangling')
        self.assertTrue(self.lock.is_symlink())
        self.assertFalse(target.exists())

    def test_fifo_is_rejected_without_blocking_open(self):
        os.mkfifo(self.lock, 0o600)
        self.assert_refused('fifo')

    def test_hard_link_is_preserved(self):
        self.write_records(self.record(), self.record('idle'))
        target = self.case / 'hard-link'
        os.link(self.lock, target)
        original = target.read_bytes()
        self.assert_refused('hardlink')
        self.assertEqual(target.read_bytes(), original)
        self.assertEqual(self.lock.stat().st_nlink, 2)

    def test_unsafe_mode_is_not_silently_repaired(self):
        self.write_records(self.record(), self.record('idle'))
        self.lock.chmod(0o666)
        self.assert_refused('mode')
        self.assertEqual(self.lock.stat().st_mode & 0o777, 0o666)

    def test_replaced_path_while_waiting_is_rejected(self):
        owner, control = self.start('owner')
        self.await_event('owner', 'ready')
        waiter, _ = self.start('waiter')
        self.await_waiting('waiter', waiter)
        # 공격 재현은 이 테스트가 만든 경로에만 적용한다.
        old = self.case / 'original-inode'
        self.lock.rename(old)
        self.write_records(self.record(), self.record('idle'))
        self.assertNotEqual(waiter.wait(PHASE_TIMEOUT), 0)
        self.assert_no_entry('waiter')
        self.release(control)
        self.assertNotEqual(owner.wait(PHASE_TIMEOUT), 0)
        self.assertTrue(old.exists())

    def test_existing_directory_is_preserved(self):
        self.lock.mkdir()
        owner = self.lock / 'owner'
        owner.write_bytes(b'fixture owner\n')
        child, _ = self.start('directory')
        self.assertNotEqual(child.wait(PHASE_TIMEOUT), 0)
        self.assert_no_entry('directory')
        self.assertEqual(owner.read_bytes(), b'fixture owner\n')

    def test_symlink_target_is_not_modified(self):
        target = self.case / 'target'
        target.write_bytes(b'preserve target')
        self.lock.symlink_to(target)
        child, _ = self.start('symlink')
        self.assertNotEqual(child.wait(PHASE_TIMEOUT), 0)
        self.assert_no_entry('symlink')
        self.assertTrue(self.lock.is_symlink())
        self.assertEqual(target.read_bytes(), b'preserve target')


class PathInputTests(WrapperCase):
    """잠금 경로는 정규화된 절대 경로이고 부모 symlink를 거치지 않아야 한다."""

    def assert_path_refused(self, token, override, leaves):
        child, control = self.start(token, MATE_BACKEND_GRADLE_LOCK_DIR=override)
        self.release(control)
        code = child.wait(PHASE_TIMEOUT)
        self.assertTrue(all(not leaf.exists() for leaf in leaves),
                        'SAFETY: invalid input created a lock leaf')
        self.assert_no_entry(token)
        self.assertNotEqual(code, 0)

    def test_relative_path_is_rejected_before_creation(self):
        self.assert_path_refused('relative-path', 'relative.lock',
                                 [self.case / 'relative-path/relative.lock'])

    def test_parent_components_are_rejected_before_creation(self):
        (self.case / 'hop').mkdir(mode=0o700)
        self.assert_path_refused('parent-components', str(self.case) + '/hop/../dotdot.lock',
                                 [self.case / 'dotdot.lock'])

    def test_dot_and_repeated_separator_are_not_normalized_into_acceptance(self):
        for index, suffix in enumerate(('/./dot.lock', '//double.lock')):
            with self.subTest(noncanonical_suffix=suffix):
                self.assert_path_refused('noncanonical-' + str(index), str(self.case) + suffix,
                                         [self.case / ('dot.lock' if index == 0 else 'double.lock')])

    def test_unsafe_alias_and_retarget_are_both_rejected(self):
        unsafe = self.case / 'unsafe-alias-parent'
        unsafe.mkdir(mode=0o700)
        unsafe.chmod(0o777)
        safe_a = self.case / 'safe-A'
        safe_b = self.case / 'safe-B'
        safe_a.mkdir(mode=0o700)
        safe_b.mkdir(mode=0o700)
        alias = unsafe / 'link'
        alias.symlink_to(safe_a, target_is_directory=True)
        override = str(alias / 'shared.lock')
        leaves = [safe_a / 'shared.lock', safe_b / 'shared.lock']
        try:
            self.assert_path_refused('alias-A', override, leaves)
            # 링크 교체는 바깥 0700 격리 아래의 자기 fixture에만 적용한다.
            alias.unlink()
            alias.symlink_to(safe_b, target_is_directory=True)
            self.assert_path_refused('alias-B', override, leaves)
        finally:
            unsafe.chmod(0o700)

    def test_safe_parent_alias_is_also_rejected(self):
        safe = self.case / 'safe-target'
        safe.mkdir(mode=0o700)
        alias = self.case / 'safe-alias'
        alias.symlink_to(safe, target_is_directory=True)
        self.assert_path_refused('safe-alias-rejection', str(alias / 'shared.lock'),
                                 [safe / 'shared.lock'])

    def test_canonical_actual_path_allows_execution(self):
        safe = self.case / 'canonical'
        safe.mkdir(mode=0o700)
        self.lock = safe / 'actual.lock'
        self.assertEqual(str(self.lock), os.path.realpath(self.lock))
        child, control = self.start('canonical')
        self.await_event('canonical', 'ready')
        self.assert_locked()
        self.release(control)
        self.assertEqual(child.wait(PHASE_TIMEOUT), 0)


@unittest.skipUnless(sys.platform == 'darwin', 'N/A: Darwin extended ACL; Linux uses a different ACL API')
class DarwinACLTests(WrapperCase):
    """0700 격리 경로 안의 자기 fixture에만 실제 macOS ACL을 설정하고 FD로 관측한다."""

    def setUp(self):
        super().setUp()
        self.assertEqual(self.case.stat().st_mode & 0o777, 0o700)
        self.assertEqual(self.case.stat().st_uid, os.getuid())
        self.acl_library = ctypes.CDLL('/usr/lib/libSystem.B.dylib', use_errno=True)
        self.acl_library.acl_get_fd_np.argtypes = (ctypes.c_int, ctypes.c_int)
        self.acl_library.acl_get_fd_np.restype = ctypes.c_void_p
        self.acl_library.acl_to_text.argtypes = (ctypes.c_void_p, ctypes.POINTER(ctypes.c_ssize_t))
        self.acl_library.acl_to_text.restype = ctypes.c_void_p
        self.acl_library.acl_free.argtypes = (ctypes.c_void_p,)
        self.acl_library.acl_free.restype = ctypes.c_int

    def acl_snapshot(self, path, label):
        self.assertTrue(path.is_relative_to(self.case))
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
        acl = None
        text = None
        try:
            info = os.fstat(fd)
            ctypes.set_errno(0)
            acl = self.acl_library.acl_get_fd_np(fd, 0x100)
            if not acl:
                raise OSError(ctypes.get_errno(), 'Fixture ACL lookup failed')
            size = ctypes.c_ssize_t()
            text = self.acl_library.acl_to_text(acl, ctypes.byref(size))
            if not text:
                raise OSError(ctypes.get_errno(), 'Fixture ACL text failed')
            snapshot = dict(mode=info.st_mode & 0o777, uid=info.st_uid,
                            inode=info.st_ino, acl=ctypes.string_at(text, size.value).decode())
            (self.case / (label + '-acl.json')).write_text(json.dumps(snapshot, indent=2))
            return snapshot
        finally:
            if text:
                self.acl_library.acl_free(text)
            if acl:
                self.acl_library.acl_free(acl)
            os.close(fd)

    def add_acl(self, path, entry):
        self.assertTrue(path.is_relative_to(self.case))
        self.assertEqual(path.stat().st_uid, os.getuid())
        self.assertFalse(path.is_symlink())
        result = subprocess.run(['/bin/chmod', '+a', entry, str(path)],
                                capture_output=True, timeout=PHASE_TIMEOUT)
        label = str(len(list(self.case.glob('chmod-*.json'))))
        (self.case / ('chmod-' + label + '.json')).write_text(json.dumps(dict(
            path=str(path), entry=entry, code=result.returncode,
            stdout=result.stdout.decode(), stderr=result.stderr.decode()), indent=2))
        self.assertEqual(result.returncode, 0, 'ENV: own-fixture chmod ACL failed')

    def allow_run(self, token):
        child, control = self.start(token)
        self.await_event(token, 'ready')
        self.assert_locked()
        self.release(control)
        self.assertEqual(child.wait(PHASE_TIMEOUT), 0)

    def acl_lookup_failure(self, token, api, diagnostic, return_value):
        """복사 runtime의 libc 호출 한 개만 실패시키고 실제 호출 표식을 보존한다."""
        def inject(repo):
            source = '''import ctypes, errno, os
from pathlib import Path
original = ctypes.CDLL
class Failure:
    def __call__(self, *args):
        Path(os.environ['LOCK_TEST_CASE'], 'acl-api-injected').write_text(API)
        ctypes.set_errno(errno.EIO)
        return RETURN_VALUE
class Library:
    def __init__(self, *args, **kwargs):
        self.real = original(*args, **kwargs)
        self.failure = Failure()
    def __getattr__(self, name):
        return self.failure if name == API else getattr(self.real, name)
ctypes.CDLL = Library
'''
            (repo / '.agents/bin/sitecustomize.py').write_text(
                'API = ' + repr(api) + '\nRETURN_VALUE = ' + repr(return_value) + '\n' + source)
        path = self.case / token / '.agents/bin'
        self.assert_refused(token, prepare=inject, PYTHONPATH=str(path))
        self.assertEqual((self.case / 'acl-api-injected').read_text(), api)
        output = (self.case / (token + '.stderr')).read_bytes()
        self.assertIn(diagnostic, output)
        self.assertIn(('errno=' + str(errno.EIO)).encode(), output)
        self.assertNotIn(b'Traceback', output)

    def test_acl_fd_lookup_failure_refuses_before_leaf_creation(self):
        self.acl_lookup_failure('acl-fd-failure', 'acl_get_fd_np', b'ACL fd lookup failed', None)
        self.assertFalse(self.lock.exists())

    def test_acl_owner_identity_lookup_failure_preserves_file(self):
        self.write_records(self.record(), self.record('idle'))
        self.add_acl(self.lock, 'user:' + pwd.getpwuid(os.getuid()).pw_name + ' allow read,write')
        before = self.acl_snapshot(self.lock, 'identity-before')
        data = self.lock.read_bytes()
        self.acl_lookup_failure('acl-identity-failure', 'mbr_uid_to_uuid',
                                b'ACL owner identity lookup failed', errno.EIO)
        self.assertEqual(self.lock.read_bytes(), data)
        self.assertEqual(self.acl_snapshot(self.lock, 'identity-after'), before)

    def test_explicit_everyone_write_acl_is_rejected(self):
        self.write_records(self.record(), self.record('idle'))
        self.add_acl(self.lock, 'group:everyone allow read,write')
        before = self.acl_snapshot(self.lock, 'explicit-before')
        self.assertEqual(before['mode'], 0o600)
        self.assertIn('allow', before['acl'])
        self.assertIn('write', before['acl'])
        data = self.lock.read_bytes()
        self.assert_refused('explicit-acl')
        self.assertEqual(self.lock.read_bytes(), data)
        self.assertEqual(self.acl_snapshot(self.lock, 'explicit-after'), before)

    def test_inherited_everyone_write_acl_is_rejected(self):
        parent = self.case / 'inherited'
        parent.mkdir(mode=0o700)
        self.add_acl(parent, 'group:everyone allow read,write,file_inherit,only_inherit')
        before = self.acl_snapshot(parent, 'parent-before')
        # 형제 control 파일로 실제 상속을 입증한다. gate는 부모나 새 파일 중
        # 어느 검사 단계에서든 위험 ACL을 거절할 수 있다.
        sibling = parent / 'inheritance-control'
        fd = os.open(sibling, os.O_RDWR | os.O_CREAT | os.O_EXCL, 0o600)
        os.close(fd)
        inherited = self.acl_snapshot(sibling, 'inherited-control')
        self.assertEqual(inherited['mode'], 0o600)
        self.assertIn('inherited', inherited['acl'])
        self.assertIn('write', inherited['acl'])
        self.lock = parent / 'new.lock'
        self.assert_refused('inherited-acl')
        self.assertEqual(self.acl_snapshot(parent, 'parent-after'), before)

    def test_deny_only_acl_still_allows_safe_run(self):
        self.write_records(self.record(), self.record('idle'))
        self.add_acl(self.lock, 'group:everyone deny delete')
        before = self.acl_snapshot(self.lock, 'deny-before')
        self.assertIn('deny', before['acl'])
        self.allow_run('deny-only')
        self.assertEqual(self.acl_snapshot(self.lock, 'deny-after'), before)

    def test_readonly_everyone_acl_still_allows_safe_run(self):
        self.write_records(self.record(), self.record('idle'))
        self.add_acl(self.lock, 'group:everyone allow read')
        before = self.acl_snapshot(self.lock, 'readonly-before')
        self.allow_run('readonly')
        self.assertEqual(self.acl_snapshot(self.lock, 'readonly-after'), before)

    def test_owner_or_root_only_write_acl_allows_safe_run(self):
        for index, principal in enumerate((pwd.getpwuid(os.getuid()).pw_name, 'root')):
            with self.subTest(acl_principal=principal):
                self.lock = self.case / ('trusted-' + str(index) + '.lock')
                self.write_records(self.record(), self.record('idle'))
                self.add_acl(self.lock, 'user:' + principal + ' allow read,write')
                before = self.acl_snapshot(self.lock, 'trusted-before-' + str(index))
                self.allow_run('trusted-' + str(index))
                self.assertEqual(self.acl_snapshot(self.lock, 'trusted-after-' + str(index)), before)


class ArgumentsTests(WrapperCase):
    def test_wait_and_error_do_not_expose_secret_arguments_or_record(self):
        secret = 'synthetic-safe-error-secret'
        owner, control = self.start('secret-owner')
        self.await_event('secret-owner', 'ready')
        waiter, _ = self.start('secret-waiter', (secret,))
        self.await_waiting('secret-waiter', waiter)
        waiter.terminate()
        waiter.wait(PHASE_TIMEOUT)
        self.release(control)
        self.assertEqual(owner.wait(PHASE_TIMEOUT), 0)
        self.lock = self.case / 'secret-error.lock'
        self.lock.write_bytes(secret.encode())
        self.lock.chmod(0o600)
        self.assert_refused('secret-error', args=(secret,))
        for token in ('secret-waiter', 'secret-error'):
            for suffix in ('.stdout', '.stderr'):
                self.assertNotIn(secret.encode(), (self.case / (token + suffix)).read_bytes())

    def test_stdio_bytes_are_preserved(self):
        payload = b'fixture stdin\nsecond line\n'
        child, control = self.start('stdio', input_bytes=payload, LOCK_TEST_STDIO='1')
        self.await_event('stdio', 'ready')
        self.release(control)
        self.assertEqual(child.wait(PHASE_TIMEOUT), 0)
        self.assertEqual((self.case / 'stdio.stdout').read_bytes(), payload)
        self.assertEqual((self.case / 'stdio.stderr').read_bytes(), b'fixture-stderr\n')

    def test_no_arguments_returns_usage_error(self):
        child, _ = self.start('usage', ())
        self.assertEqual(child.wait(PHASE_TIMEOUT), 2)
        self.assert_no_entry('usage')

    def test_exact_arguments_and_no_secret_diagnostic(self):
        args = ('', 'two words', 'line\nbreak', '"quoted"', '*', '한글',
                '--fixture-secret=synthetic-not-real')
        child, control = self.start('argv', args)
        entry = self.await_event('argv', 'enter')
        self.assertEqual(entry['argv'], list(args))
        self.assertEqual(entry['cwd'], str(self.case / 'argv/mate-api'))
        self.release(control)
        self.assertEqual(child.wait(PHASE_TIMEOUT), 0)
        for path in (self.lock, self.case / 'argv.stdout', self.case / 'argv.stderr'):
            self.assertNotIn(b'synthetic-not-real', path.read_bytes(),
                             'SAFETY: wrapper leaked a secret argument')


class SupervisorLifetimeTests(WrapperCase):
    def supervisor_loss(self, closes_fds):
        owner, control = self.start('owner', LOCK_TEST_CLOSE_FDS=str(int(closes_fds)))
        self.await_event('owner', 'ready')
        self.assert_locked()
        owner.kill()
        self.assertEqual(owner.wait(PHASE_TIMEOUT), -signal.SIGKILL)
        self.assertFalse(any(e['kind'] == 'exit' for e in self.events('owner')))
        if closes_fds:
            self.assert_unlocked()
            self.assert_refused('contender')
        else:
            self.assert_locked()
            contender, _ = self.start('contender')
            self.await_waiting('contender', contender)
            self.assert_no_entry('contender')
            contender.terminate()
            self.assertEqual(contender.wait(PHASE_TIMEOUT), 128 + signal.SIGTERM)
        self.assertEqual(self.last_record()['state'], 'active')
        self.release(control)
        self.await_event('owner', 'exit')
        # exit event는 finally에서 기록되므로 실제 FD close까지 제한적으로 기다린다.
        deadline = time.monotonic() + PHASE_TIMEOUT
        while True:
            try:
                self.assert_unlocked()
                break
            except BlockingIOError:
                if time.monotonic() >= deadline:
                    raise
                time.sleep(0.02)
        self.assert_refused('after-child-exit')

    def test_inherited_lock_survives_supervisor_kill(self):
        self.supervisor_loss(False)

    def test_closed_child_fds_still_leave_active_record_protection(self):
        self.supervisor_loss(True)


class ExitSignalTests(WrapperCase):
    def test_direct_child_signal_maps_negative_returncode_and_blocks_retry(self):
        for number in (signal.SIGTERM, signal.SIGHUP):
            with self.subTest(direct_child_signal=number):
                self.lock = self.case / ('direct-' + str(number) + '.lock')
                token = 'direct-' + str(number)
                child, control = self.start(token, LOCK_TEST_SELF_SIGNAL=str(number))
                self.await_event(token, 'ready')
                self.release(control)
                self.assertEqual(child.wait(PHASE_TIMEOUT), 128 + number)
                self.assertEqual(self.await_event(token, 'abrupt_signal')['number'], number)
                self.assertEqual(self.last_record()['state'], 'active')
                self.assert_unlocked()
                self.assert_refused(token + '-next')

    def test_ignored_signal_does_not_release_live_child(self):
        owner, control = self.start('ignores', LOCK_TEST_IGNORE_SIGNAL='1')
        self.await_event('ignores', 'ready')
        owner.terminate()
        self.assertEqual(self.await_event('ignores', 'signal')['number'], signal.SIGTERM)
        self.assertIsNone(owner.poll())
        self.assertFalse(any(e['kind'] == 'exit' for e in self.events('ignores')))
        self.assert_locked()
        contender, _ = self.start('ignored-contender')
        self.await_waiting('ignored-contender', contender)
        self.assert_no_entry('ignored-contender')
        self.release(control)
        self.assertEqual(owner.wait(PHASE_TIMEOUT), 128 + signal.SIGTERM)
        self.await_event('ignores', 'exit')
        self.assertNotEqual(contender.wait(PHASE_TIMEOUT), 0)
        self.assert_no_entry('ignored-contender')
        self.assertEqual(self.last_record()['state'], 'active')

    def test_ordinary_exit_codes_and_handoff(self):
        for code in (0, 7, 42):
            token = 'exit-' + str(code)
            child, control = self.start(token, LOCK_TEST_EXIT=str(code))
            self.await_event(token, 'ready')
            self.release(control)
            self.assertEqual(child.wait(PHASE_TIMEOUT), code)
            self.assertEqual(self.last_record()['state'], 'idle')
            successor = token + '-next'
            next_child, next_control = self.start(successor)
            self.await_event(successor, 'ready')
            self.release(next_control)
            self.assertEqual(next_child.wait(PHASE_TIMEOUT), 0)

    def test_synthetic_positive_signal_exit_codes_preserve_active_record(self):
        # 실제 JVM 종료 검증이 아니다. fixture가 양수 상태 코드로 직접 종료한다.
        for code in (128, 130, 143, 255):
            with self.subTest(synthetic_exit_code=code):
                self.lock = self.case / ('synthetic-' + str(code) + '.lock')
                token = 'synthetic-' + str(code)
                child, control = self.start(token, LOCK_TEST_EXIT=str(code))
                self.await_event(token, 'ready')
                self.release(control)
                self.assertEqual(child.wait(PHASE_TIMEOUT), code)
                self.await_event(token, 'exit')
                self.assertEqual(self.last_record()['state'], 'active')
                self.assert_unlocked()
                self.assert_refused(token + '-next')

    def test_synthetic_exit_127_is_confirmed_completion_boundary(self):
        child, control = self.start('synthetic-127', LOCK_TEST_EXIT='127')
        self.await_event('synthetic-127', 'ready')
        self.release(control)
        self.assertEqual(child.wait(PHASE_TIMEOUT), 127)
        self.assertEqual(self.last_record()['state'], 'idle')
        successor, next_control = self.start('after-127')
        self.await_event('after-127', 'ready')
        self.release(next_control)
        self.assertEqual(successor.wait(PHASE_TIMEOUT), 0)

    def test_signals_forward_to_child_and_leave_uncertain_record(self):
        for number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            with self.subTest(signal=number):
                self.lock = self.case / ('signal-' + str(number) + '.lock')
                token = 'signal-' + str(number)
                child, _ = self.start(token)
                self.await_event(token, 'ready')
                child.send_signal(number)
                self.assertEqual(child.wait(PHASE_TIMEOUT), 128 + number)
                self.assertEqual(self.await_event(token, 'signal')['number'], number)
                self.await_event(token, 'exit')
                self.assertEqual(self.last_record()['state'], 'active')
                self.assert_refused(token + '-next')

    def test_exec_failure_never_marks_completion(self):
        def remove_fake(repo):
            (repo / 'mate-api/gradlew').unlink()
        self.assert_refused('missing-child', prepare=remove_fake)
        self.assertEqual(self.last_record()['state'], 'active')
        self.assert_refused('after-exec-failure')


class CapabilityTests(WrapperCase):
    def test_unsupported_permission_platform_is_explicitly_rejected(self):
        def unsupported_platform(repo):
            (repo / '.agents/bin/sitecustomize.py').write_text(
                'import ctypes, subprocess, pathlib, signal, sys, os\n'
                'pathlib.Path(os.environ["LOCK_TEST_CASE"], "platform-injected").touch()\n'
                'sys.platform = "fixture-unsupported-os"\n')
        path = self.case / 'unsupported-platform/.agents/bin'
        self.assert_refused('unsupported-platform', prepare=unsupported_platform, PYTHONPATH=str(path))
        self.assertTrue((self.case / 'platform-injected').exists())
        output = (self.case / 'unsupported-platform.stderr').read_bytes()
        self.assertIn(b'Unsupported permission platform; execution refused.', output)
        self.assertNotIn(b'Traceback', output)
        self.assertFalse(self.lock.exists())

    def test_short_active_write_prevents_entry_and_preserves_incomplete_record(self):
        self.write_records(self.record(), self.record('idle'))
        def short_write(repo):
            (repo / '.agents/bin/sitecustomize.py').write_text(
                'import os\nfrom pathlib import Path\noriginal = os.write\n'
                'def short(fd, data):\n'
                '    Path(os.environ["LOCK_TEST_CASE"], "short-write-injected").touch()\n'
                '    return original(fd, data[:-1])\n'
                'os.write = short\n')
        path = self.case / 'short-write/.agents/bin'
        self.assert_refused('short-write', prepare=short_write, PYTHONPATH=str(path))
        self.assertTrue((self.case / 'short-write-injected').exists())
        original = self.lock.read_bytes()
        self.assertFalse(original.endswith(b'\n'))
        self.assert_refused('after-short-write')
        self.assertEqual(self.lock.read_bytes(), original)

    def test_missing_fcntl_import_refuses(self):
        def missing(repo):
            (repo / '.agents/bin/fcntl.py').write_text('raise ImportError("fixture")\n')
        self.assert_refused('no-fcntl', prepare=missing)
        self.assertIn(b'requires flock', (self.case / 'no-fcntl.stderr').read_bytes())

    def test_enotsup_diagnostic_preserves_errno_without_exception_payload(self):
        def unsupported(repo):
            (repo / '.agents/bin/fcntl.py').write_text(
                'import errno\nLOCK_EX = 2\nLOCK_NB = 4\n'
                'def flock(*args):\n'
                '    raise OSError(errno.ENOTSUP, "synthetic-private-payload")\n')
        self.assert_refused('enotsup', prepare=unsupported)
        output = (self.case / 'enotsup.stderr').read_bytes()
        self.assertIn(('errno=' + str(errno.ENOTSUP)).encode(), output)
        self.assertIn(b'operation=lock-acquire', output)
        self.assertNotIn(b'synthetic-private-payload', output)
        self.assertNotIn(b'Traceback', output)

    def test_fsync_failure_prevents_child_entry(self):
        def fail_fsync(repo):
            # OS 장애 주입은 복사 fixture의 Python 초기화 경계에만 적용한다.
            (repo / '.agents/bin/sitecustomize.py').write_text(
                'import os, errno\nfrom pathlib import Path\n'
                'def fail(fd):\n'
                '    Path(os.environ["LOCK_TEST_CASE"], "fsync-injected").touch()\n'
                '    raise OSError(errno.EIO, "fixture fsync")\n'
                'os.fsync = fail\n')
        path = self.case / 'fsync/.agents/bin'
        self.assert_refused('fsync', prepare=fail_fsync, PYTHONPATH=str(path))
        self.assertTrue((self.case / 'fsync-injected').exists())

    def test_active_record_fsync_failure_prevents_child_entry(self):
        self.write_records(self.record(), self.record('idle'))
        def fail_fsync(repo):
            (repo / '.agents/bin/sitecustomize.py').write_text(
                'import os, errno\nfrom pathlib import Path\n'
                'def fail(fd):\n'
                '    Path(os.environ["LOCK_TEST_CASE"], "fsync-injected").touch()\n'
                '    raise OSError(errno.EIO, "fixture fsync")\n'
                'os.fsync = fail\n')
        path = self.case / 'active-fsync/.agents/bin'
        self.assert_refused('active-fsync', prepare=fail_fsync, PYTHONPATH=str(path))
        self.assertTrue((self.case / 'fsync-injected').exists())
        self.assertEqual(self.last_record()['state'], 'active')
        self.assert_refused('after-fsync-failure')

    def test_missing_python_refuses_execution(self):
        binary = self.case / 'no-python'
        binary.mkdir()
        (binary / 'dirname').symlink_to('/usr/bin/dirname')
        self.assert_refused('no-python', PATH=str(binary))

    def test_missing_flock_refuses_execution(self):
        def missing_flock(repo):
            (repo / '.agents/bin/fcntl.py').write_text('LOCK_EX = 2\nLOCK_NB = 4\n')
        self.assert_refused('no-flock', prepare=missing_flock)

    def test_unsupported_flock_refuses_execution(self):
        def unsupported(repo):
            (repo / '.agents/bin/fcntl.py').write_text(
                'import errno\nLOCK_EX = 2\nLOCK_NB = 4\n'
                'def flock(*args):\n    raise OSError(errno.ENOSYS, "fixture")\n')
        self.assert_refused('unsupported', prepare=unsupported)


class AssertionStrengthTests(unittest.TestCase):
    """같은 오라클의 원본 성공과 단일 결함 실패를 별도 결과로 보존한다."""

    def prove_mutation(self, label, before, after, oracle, expected):
        class Probe(WrapperCase):
            mutation = False

            def repo(self, name):
                repo = super().repo(name)
                if self.mutation:
                    helper = repo / '.agents/bin/gradle-safe-lock.py'
                    source = helper.read_text()
                    self.assertEqual(source.count(before), 1,
                                     'Mutation anchor changed; not a safety detection')
                    helper.write_text(source.replace(before, after, 1))
                return repo

            def runTest(self):
                oracle(self)

        baseline = Probe()
        baseline_result = unittest.TestResult()
        baseline.run(baseline_result)
        self.assertTrue(baseline_result.wasSuccessful(),
                        'Baseline must PASS before mutation: ' + repr(
                            baseline_result.failures + baseline_result.errors))
        mutated = Probe()
        mutated.mutation = True
        mutation_result = unittest.TestResult()
        mutated.run(mutation_result)
        report = dict(label=label, baseline_pass=baseline_result.wasSuccessful(),
                      baseline_evidence=str(baseline.case),
                      mutation_evidence=str(mutated.case),
                      errors=[detail for _, detail in mutation_result.errors],
                      failures=[detail for _, detail in mutation_result.failures])
        (mutated.case / 'mutation-result.json').write_text(json.dumps(report, indent=2))
        self.assertFalse(mutation_result.errors, 'Startup/timeout error is not mutation proof')
        self.assertEqual(len(mutation_result.failures), 1)
        self.assertIn(expected, mutation_result.failures[0][1])

    def test_bypassed_flock_is_detected_by_real_probe(self):
        def oracle(case):
            child, control = case.start('proof')
            case.await_event('proof', 'ready')
            case.assert_locked()
            case.release(control)
            case.assertEqual(child.wait(PHASE_TIMEOUT), 0)
        self.prove_mutation('bypass-flock',
                            'fcntl.flock(self.fd, fcntl.LOCK_EX | fcntl.LOCK_NB)',
                            'None', oracle, 'SAFETY: active child has no OS exclusion')

    def schema_mutation(self, label, before, after, changes=None, duplicate=False):
        def oracle(case):
            raw = case.completed_pair(**(changes or {}))
            if duplicate:
                raw = raw.replace(b'"version": 1', b'"version": 1, "version": 1')
            case.assert_invalid_journal(raw, 'proof')
        self.prove_mutation(label, before, after, oracle, 'SAFETY: forbidden child entered')

    def test_removed_version_value_check_is_detected(self):
        self.schema_mutation('r2-version-value', ' or record["version"] != 1', '', {'version': 2})

    def test_removed_version_type_check_is_detected(self):
        self.schema_mutation('r2-version-type', 'type(record["version"]) is not int or ', '',
                             {'version': True})

    def test_removed_pid_range_check_is_detected(self):
        self.schema_mutation('r2-pid-range', ' or record["pid"] <= 0', '', {'pid': 0})

    def test_removed_timestamp_type_check_is_detected(self):
        # bool은 int 비교를 통과하므로 타입 검사만 제거한 결함을 독립 검출한다.
        self.schema_mutation('r2-time-type', 'type(record["started_ns"]) is not int or ', '',
                             {'started_ns': True})

    def test_removed_absolute_repository_check_is_detected(self):
        self.schema_mutation('r2-repository-path',
                             'or not os.path.isabs(record["repository"])', 'or False',
                             {'repository': 'relative'})

    def test_removed_duplicate_key_check_is_detected(self):
        self.schema_mutation('r2-duplicate-key',
                             'object_pairs_hook=unique_record_fields', 'object_pairs_hook=dict',
                             duplicate=True)

    def test_accepted_active_record_is_detected_by_entry_assertion(self):
        def oracle(case):
            case.write_records(case.record())
            child, control = case.start('proof')
            case.release(control)
            child.wait(PHASE_TIMEOUT)
            case.assert_no_entry('proof')
        self.prove_mutation('accept-active',
                            'raise GateError("Unfinished Gradle run; manual review required.")',
                            'return', oracle, 'SAFETY: forbidden child entered')

    def test_early_unlock_is_detected_while_child_lives(self):
        def oracle(case):
            child, control = case.start('proof')
            case.await_event('proof', 'ready')
            case.assertIsNone(child.poll())
            case.assert_locked()
            case.release(control)
            case.assertEqual(child.wait(PHASE_TIMEOUT), 0)
        self.prove_mutation('early-unlock', '    forwarded = False',
                            '    fcntl.flock(lock.fd, fcntl.LOCK_UN)\n    forwarded = False',
                            oracle, 'SAFETY: active child has no OS exclusion')

    def test_lock_replacement_is_detected_after_completion(self):
        def oracle(case):
            child, control = case.start('proof')
            case.await_event('proof', 'ready')
            inode = case.lock.stat().st_ino
            case.release(control)
            case.assertEqual(child.wait(PHASE_TIMEOUT), 0)
            case.assertEqual(case.lock.stat().st_ino, inode,
                             'SAFETY: permanent lock inode was replaced')
        self.prove_mutation('replace-inode', '                os.close(self.fd)',
                            '                os.unlink(self.path)\n'
                            '                replacement = os.open(self.path, os.O_CREAT | os.O_EXCL | os.O_RDWR, 0o600)\n'
                            '                os.close(replacement)\n'
                            '                os.close(self.fd)',
                            oracle, 'SAFETY: permanent lock inode was replaced')

    def test_argument_logging_is_detected(self):
        def oracle(case):
            child, control = case.start('proof', ('synthetic-mutation-secret',))
            case.await_event('proof', 'ready')
            case.release(control)
            case.assertEqual(child.wait(PHASE_TIMEOUT), 0)
            output = (case.case / 'proof.stderr').read_bytes()
            case.assertNotIn(b'synthetic-mutation-secret', output,
                             'SAFETY: wrapper leaked a secret argument')
        self.prove_mutation('leak-argv',
                            'return supervise(lock, app, sys.argv[1:], cancellation)',
                            'print(sys.argv[1:], file=sys.stderr)\n        '
                            'return supervise(lock, app, sys.argv[1:], cancellation)',
                            oracle, 'SAFETY: wrapper leaked a secret argument')


class LegacyTests(WrapperCase):
    def test_actual_baseline_wrapper_cannot_remove_permanent_file(self):
        original = subprocess.run(
            ['git', 'show', 'cdb16f068ccc948c1acf61142a7f4d285ee7db1d:.agents/bin/gradle-safe'],
            cwd=ROOT, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            check=True, timeout=PHASE_TIMEOUT).stdout
        (self.case / 'legacy-original').write_bytes(original)
        def legacy(repo):
            (repo / '.agents/bin/gradle-safe').write_bytes(original)
        owner, control = self.start('new')
        self.await_event('new', 'ready')
        inode = self.lock.stat().st_ino
        old, _ = self.start('legacy', prepare=legacy)
        deadline = time.monotonic() + PHASE_TIMEOUT
        while b'Waiting for the shared lock' not in (self.case / 'legacy.stdout').read_bytes():
            self.assertIsNone(old.poll())
            if time.monotonic() >= deadline:
                self.fail('Actual legacy wrapper did not reach its wait branch')
            time.sleep(0.02)
        self.assert_no_entry('legacy')
        self.release(control)
        self.assertEqual(owner.wait(PHASE_TIMEOUT), 0)
        completed = self.lock.read_bytes()
        # 구버전의 실제 1초 stale-owner 재검사를 한 번 더 통과시킨다.
        time.sleep(1.3)
        self.assertIsNone(old.poll())
        self.assert_no_entry('legacy')
        self.assertEqual(self.lock.read_bytes(), completed)
        self.assertEqual(self.lock.stat().st_ino, inode)
        # 구버전 TERM trap은 대기 loop에서 복귀할 수 있어 소유한 wrapper만 종료한다.
        old.kill()
        old.wait(PHASE_TIMEOUT)


class CountedResult(unittest.TextTestResult):
    """메서드·subTest·변형 검출 개수를 중복 없이 구분해 보고한다."""

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.subtests = 0
        self.mutations = 0

    def addSubTest(self, test, subtest, error):
        self.subtests += 1
        super().addSubTest(test, subtest, error)

    def addSuccess(self, test):
        if isinstance(test, AssertionStrengthTests):
            self.mutations += 1
        super().addSuccess(test)


if __name__ == '__main__':
    # 미지원 호스트에서 skip만 출력하고 성공하는 검증을 방지한다.
    if not callable(getattr(fcntl, 'flock', None)):
        raise SystemExit('ERROR: real fcntl.flock is required for this suite')
    program = unittest.main(verbosity=2, exit=False,
                            testRunner=unittest.TextTestRunner(resultclass=CountedResult, verbosity=2))
    result = program.result
    print('SUMMARY_JSON=' + json.dumps(dict(methods=result.testsRun, subtests=result.subtests,
          mutations_detected=result.mutations, skipped=len(result.skipped),
          failures=len(result.failures), errors=len(result.errors))))
    sys.exit(0 if result.wasSuccessful() else 1)
