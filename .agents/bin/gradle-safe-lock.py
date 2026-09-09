#!/usr/bin/env python3
"""영구 파일의 OS 잠금과 내구성 있는 실행 기록으로 협력하는 Gradle 실행을 직렬화한다.

잠금 FD는 자식에게 상속하고 마지막 보유자가 닫을 때까지 유지한다. 미완료 기록은
감독자가 사라지거나 자식이 FD를 닫은 경우에도 자동 재진입을 막는 별도 안전 장치다.
"""

import ctypes
import errno
import json
import math
import os
from pathlib import Path
import signal
import stat
import subprocess
import sys
import time

try:
    import fcntl
except ImportError:
    sys.exit("Backend Gradle gate requires flock; execution refused.")


DEFAULT_LOCK = "/private/tmp/mate-backend-gradle-testcontainers.lock"
MAX_JOURNAL = 1024 * 1024
MAX_RECORD = 4096
SIGNALS = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)


class GateError(Exception):
    """파일 내용이나 실행 인자를 노출하지 않는 실행 거절 사유다."""


class PermissionGuard:
    """mode 검사에 OS별 ACL 보호를 더한다. ACL 순서에 따른 실효 권한 계산은 하지 않는다."""

    # Darwin SDK sys/acl.h의 enum/bit 값. opaque ACL은 내부 구조를 직접 읽지 않는다.
    ACL_TYPE_EXTENDED = 0x100
    ACL_ALLOW = 1
    ACL_DENY = 2
    ACL_ONLY_INHERIT = 1 << 8
    ACL_MAX_ENTRIES = 128
    # 쓰기/추가, 삭제/자식 삭제, 속성/xattr/ACL/소유자 변경은 파일과 부모 모두 위험하다.
    RISKY_PERMISSIONS = sum(1 << bit for bit in (2, 4, 5, 6, 8, 10, 12, 13))

    def __init__(self):
        """macOS에서만 libc ABI를 연결한다. Linux POSIX ACL은 mode/mask 계약을 쓰며 다른 OS는 거절한다."""
        self.lib = None
        if sys.platform == "linux":
            return
        if sys.platform != "darwin":
            raise GateError("Unsupported permission platform; execution refused.")
        self.lib = ctypes.CDLL("/usr/lib/libSystem.B.dylib", use_errno=True)
        pointer = ctypes.c_void_p
        # acl_* opaque pointer, enum=int, uid_t=uint32, uuid_t=unsigned char[16].
        signatures = (
            ("acl_get_fd_np", pointer, [ctypes.c_int, ctypes.c_int]),
            ("acl_valid", ctypes.c_int, [pointer]),
            ("acl_get_entry", ctypes.c_int, [pointer, ctypes.c_int, ctypes.POINTER(pointer)]),
            ("acl_get_tag_type", ctypes.c_int, [pointer, ctypes.POINTER(ctypes.c_int)]),
            ("acl_get_flagset_np", ctypes.c_int, [pointer, ctypes.POINTER(pointer)]),
            ("acl_get_flag_np", ctypes.c_int, [pointer, ctypes.c_int]),
            ("acl_get_permset_mask_np", ctypes.c_int, [pointer, ctypes.POINTER(ctypes.c_uint64)]),
            ("acl_get_qualifier", pointer, [pointer]),
            ("acl_free", ctypes.c_int, [pointer]),
            ("mbr_uid_to_uuid", ctypes.c_int, [ctypes.c_uint32, ctypes.POINTER(ctypes.c_ubyte)]),
        )
        for name, result, arguments in signatures:
            function = getattr(self.lib, name)
            function.restype = result
            function.argtypes = arguments

    def _checked(self, name, *arguments):
        """고정된 이름의 0-success ACL API를 호출한다. 실패 시 안전한 API명/errno만 담아 거절한다."""
        ctypes.set_errno(0)
        if getattr(self.lib, name)(*arguments) != 0:
            raise GateError(f"ACL check failed: operation={name}, errno={ctypes.get_errno()}.")

    def _trusted_principal(self, entry, owner_uid):
        """위험 allow의 UUID가 해당 객체 소유자 또는 root UID에 대응하는지 반환한다.

        entry는 살아 있는 ACL의 entry다. qualifier는 독립 할당이므로 성공/실패 모두 해제한다.
        group·불명 UUID는 False, UID 변환·조회 실패는 GateError다. 이름이나 그룹 membership은 해석하지 않는다.
        """
        ctypes.set_errno(0)
        qualifier = self.lib.acl_get_qualifier(entry)
        if not qualifier:
            raise GateError(f"ACL qualifier lookup failed: errno={ctypes.get_errno()}.")
        try:
            principal = ctypes.string_at(qualifier, 16)
            for uid in {owner_uid, 0}:
                identity = (ctypes.c_ubyte * 16)()
                # membership API는 errno가 아니라 반환값 자체가 오류 번호다.
                error = self.lib.mbr_uid_to_uuid(uid, identity)
                if error != 0:
                    raise GateError(f"ACL owner identity lookup failed: errno={error}.")
                if principal == bytes(identity):
                    return True
            return False
        finally:
            self._checked("acl_free", qualifier)

    def _check_entry(self, entry, owner_uid):
        """entry의 현재 객체에 적용되는 위험 allow만 검사한다. 안전하면 반환값 없이 끝낸다.

        deny-only·읽기-only·only_inherit는 거절 사유가 아니다. inherited 표시는 적용 제외가 아니며,
        앞선 deny가 위험 allow를 가려도 비소유자 allow 존재 자체를 GateError로 거절한다.
        """
        tag = ctypes.c_int()
        self._checked("acl_get_tag_type", entry, ctypes.byref(tag))
        if tag.value == self.ACL_DENY:
            return
        if tag.value != self.ACL_ALLOW:
            raise GateError("Unknown ACL entry tag; execution refused.")
        flags = ctypes.c_void_p()
        self._checked("acl_get_flagset_np", entry, ctypes.byref(flags))
        ctypes.set_errno(0)
        only_inherit = self.lib.acl_get_flag_np(flags, self.ACL_ONLY_INHERIT)
        if only_inherit not in (0, 1):
            raise GateError(f"ACL flag lookup failed: errno={ctypes.get_errno()}.")
        if only_inherit:
            return
        permissions = ctypes.c_uint64()
        self._checked("acl_get_permset_mask_np", entry, ctypes.byref(permissions))
        if permissions.value & self.RISKY_PERMISSIONS and not self._trusted_principal(entry, owner_uid):
            raise GateError("Unsafe non-owner ACL allow; execution refused.")

    def check(self, fd, owner_uid):
        """호출자가 mode를 검증한 fd와 그 소유 UID에 대해 ACL 안전성을 확인한다. 반환값은 없다.

        열린 FD의 ACL 부재(ENOENT)만 허용하고 다른 조회/순회 실패는 거절한다. acl_valid를 통과한
        객체에서 FIRST/NEXT의 -1/EINVAL만 끝으로 해석한다. ACL과 qualifier는 각각 acl_free한다.
        Linux는 POSIX ACL mask가 mode의 group bits에 대응하므로 추가 Darwin 조회를 하지 않는다.
        """
        if self.lib is None:
            return
        os.fstat(fd)
        ctypes.set_errno(0)
        acl = self.lib.acl_get_fd_np(fd, self.ACL_TYPE_EXTENDED)
        if not acl:
            error = ctypes.get_errno()
            if error == errno.ENOENT:
                # Apple acl_get_fd_np → filesec_get_property(FILESEC_ACL)의 ACL 부재 계약.
                os.fstat(fd)
                return
            raise GateError(f"ACL fd lookup failed: errno={error}.")
        try:
            self._checked("acl_valid", acl)
            # Darwin은 성공 0/끝 -1+EINVAL이다. entry/flagset은 ACL에 빌린 포인터다.
            for index in range(self.ACL_MAX_ENTRIES + 1):
                entry = ctypes.c_void_p()
                ctypes.set_errno(0)
                result = self.lib.acl_get_entry(acl, 0 if index == 0 else -1, ctypes.byref(entry))
                if result == -1 and ctypes.get_errno() == errno.EINVAL:
                    return
                if result != 0 or not entry.value or index == self.ACL_MAX_ENTRIES:
                    raise GateError(f"ACL entry lookup failed: errno={ctypes.get_errno()}.")
                self._check_entry(entry, owner_uid)
        finally:
            self._checked("acl_free", acl)


def unique_record_fields(pairs):
    """JSON의 키/값 쌍을 dict로 반환하되 중복 키는 손상으로 거절한다. 원문은 노출하지 않는다."""
    record = {}
    for key, value in pairs:
        if key in record:
            raise GateError("Duplicate lock field; manual review required.")
        record[key] = value
    return record


class Cancellation:
    """대기 취소와 자식 감독에 공유할 첫 종료 신호만 보관한다."""

    def __init__(self):
        """아직 종료 요청을 받지 않은 상태로 시작한다."""
        self.signum = 0

    def receive(self, signum, _frame):
        """INT/TERM/HUP의 signum을 첫 요청으로 기록한다. _frame은 사용하지 않고 반환값은 없다.

        handler에서는 다른 프로세스를 조작하지 않으며, spawn 도중 예외를 던지지 않는다.
        """
        if not self.signum:
            self.signum = signum

    def check(self):
        """종료 요청이 있으면 자식을 시작하지 않고 관례적인 128+신호 코드로 끝낸다."""
        if self.signum:
            raise SystemExit(128 + self.signum)


class LockFile:
    """경로 검증·OS 잠금·기록을 소유한다. close는 자기 FD만 닫고 명시적 잠금 해제는 하지 않는다."""

    def __init__(self, path):
        """path는 정규화된 절대 파일 경로여야 한다. 상대/../중복 구분자 입력은 변환 없이 거절한다.

        아직 파일을 열지 않는다. 부모 symlink는 open 전 조상 검사에서 거절하며 실제 경로로 치환하지 않는다.
        """
        if (not path.startswith("/") or path.startswith("//") or path == "/"
                or "\0" in path or os.path.normpath(path) != path):
            raise GateError("Lock path must be a normalized absolute file path; execution refused.")
        self.path = path
        self.parent = os.path.dirname(path)
        self.name = os.path.basename(self.path)
        self.directory_fd = None
        self.fd = None
        self.created = False
        self.permissions = PermissionGuard()

    def check_parents(self):
        """입력 경로의 모든 조상에 symlink가 없는지, 열린 FD의 mode·ACL이 안전한지 검사한다.

        root sticky tmp도 위험 ACL은 거절한다. alias를 해석한 뒤 원래 경로 검사를 생략하지 않는다.
        """
        current = self.parent
        while True:
            if stat.S_ISLNK(os.stat(current, follow_symlinks=False).st_mode):
                raise GateError("Lock parent symlinks are unsupported; use the canonical absolute path.")
            descriptor = os.open(current, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
            try:
                info = os.fstat(descriptor)
                shared_tmp = info.st_uid == 0 and bool(info.st_mode & stat.S_ISVTX)
                if (not stat.S_ISDIR(info.st_mode) or info.st_uid not in (0, os.getuid())
                        or (info.st_mode & 0o022 and not shared_tmp)):
                    raise GateError("Unsafe lock parent; execution refused.")
                self.permissions.check(descriptor, info.st_uid)
                current_info = os.stat(current, follow_symlinks=False)
                if (info.st_dev, info.st_ino) != (current_info.st_dev, current_info.st_ino):
                    raise GateError("Lock parent changed; execution refused.")
            finally:
                os.close(descriptor)
            if current == os.path.dirname(current):
                break
            current = os.path.dirname(current)

    def open(self):
        """일반 파일을 독점 생성하거나 기존 파일을 연다. 디렉터리·symlink는 보존하고 거절한다."""
        self.check_parents()
        self.directory_fd = os.open(self.parent, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
        flags = os.O_RDWR | os.O_APPEND | os.O_NOFOLLOW | os.O_NONBLOCK
        try:
            self.fd = os.open(self.name, flags | os.O_CREAT | os.O_EXCL, 0o600,
                              dir_fd=self.directory_fd)
            self.created = True
        except FileExistsError:
            existing = os.stat(self.name, dir_fd=self.directory_fd, follow_symlinks=False)
            if stat.S_ISDIR(existing.st_mode):
                raise GateError("Legacy lock directory preserved; execution refused.")
            if not stat.S_ISREG(existing.st_mode):
                raise GateError("Non-regular lock file preserved; execution refused.")
            self.fd = os.open(self.name, flags, dir_fd=self.directory_fd)
        self.verify()
        if self.created:
            # 새 파일 이름도 자식 실행 전에 디렉터리에 내구성 있게 남긴다.
            os.fsync(self.directory_fd)

    def verify(self):
        """열린 FD와 현재 경로가 같은 안전한 단일 링크 파일인지 확인한다. 교체 시 실패한다."""
        self.check_parents()
        directory = os.fstat(self.directory_fd)
        current_directory = os.stat(self.parent, follow_symlinks=False)
        if (directory.st_dev, directory.st_ino) != (current_directory.st_dev, current_directory.st_ino):
            raise GateError("Lock directory changed; execution refused.")
        info = os.fstat(self.fd)
        current = os.stat(self.name, dir_fd=self.directory_fd, follow_symlinks=False)
        if (not stat.S_ISREG(info.st_mode) or not stat.S_ISREG(current.st_mode)
                or (info.st_dev, info.st_ino) != (current.st_dev, current.st_ino)
                or info.st_uid != os.getuid() or info.st_nlink != 1
                or stat.S_IMODE(info.st_mode) != 0o600):
            raise GateError("Unsafe or replaced lock file; execution refused.")
        # 0600만으로는 macOS의 추가 allow ACL을 배제할 수 없다. 상속 직후 새 파일도 검사한다.
        self.permissions.check(self.fd, info.st_uid)

    def acquire(self, cancellation, interval):
        """배타 잠금을 보유한 상태로 반환한다. interval은 양의 유한 대기 초, cancellation은 종료 요청이다.

        반환값은 없고 취소는 SystemExit, 경로·OS 실패는 예외다. 대기자는 소유자를 조작하지 않는다.
        """
        reported = False
        while True:
            cancellation.check()
            self.verify()
            try:
                fcntl.flock(self.fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
                break
            except OSError as error:
                if error.errno not in (errno.EAGAIN, errno.EACCES):
                    raise
            if not reported:
                print("Another Backend Gradle run holds the lock; waiting.", file=sys.stderr)
                reported = True
            deadline = time.monotonic() + interval
            while time.monotonic() < deadline:
                cancellation.check()
                time.sleep(min(0.1, max(0, deadline - time.monotonic())))
        self.verify()
        cancellation.check()

    def validate_journal(self):
        """최대 1MiB만 읽어 모든 active/idle 쌍을 검증한다. 미완료·손상·용량 소진은 거절한다."""
        size = os.fstat(self.fd).st_size
        if size > MAX_JOURNAL - 2 * MAX_RECORD:
            raise GateError("Lock journal capacity reached; manual review required.")
        raw = os.pread(self.fd, size + 1, 0)
        if len(raw) != size or (raw and not raw.endswith(b"\n")):
            raise GateError("Incomplete lock journal; manual review required.")
        if not raw:
            if self.created:
                return
            raise GateError("Existing empty lock file; manual review required.")
        active = None
        for line in raw.splitlines():
            if not line or len(line) + 1 > MAX_RECORD:
                raise GateError("Invalid lock journal; manual review required.")
            try:
                record = json.loads(line, object_pairs_hook=unique_record_fields)
            except (ValueError, UnicodeError):
                raise GateError("Invalid lock journal; manual review required.") from None
            if (not isinstance(record, dict)
                    or set(record) != {"version", "state", "pid", "repository", "started_ns"}
                    or type(record["version"]) is not int or record["version"] != 1
                    or type(record["pid"]) is not int or record["pid"] <= 0
                    or type(record["started_ns"]) is not int or record["started_ns"] <= 0
                    or not isinstance(record["repository"], str)
                    or not os.path.isabs(record["repository"])):
                raise GateError("Invalid lock schema; manual review required.")
            if record["state"] == "active" and active is None:
                active = record
            elif record["state"] == "idle" and active is not None and record == dict(active, state="idle"):
                active = None
            else:
                raise GateError("Invalid lock transition; manual review required.")
        if active is not None:
            raise GateError("Unfinished Gradle run; manual review required.")

    def append(self, record):
        """진단용 record를 최대 4KiB로 추가하고 fsync한다. 짧은 쓰기·용량·I/O 오류는 실패한다.

        반환값은 없으며 파일을 truncate하지 않는다. 호출자는 OS 잠금을 보유해야 한다.
        """
        self.verify()
        data = (json.dumps(record, ensure_ascii=True, separators=(",", ":")) + "\n").encode("ascii")
        if len(data) > MAX_RECORD or os.fstat(self.fd).st_size + len(data) > MAX_JOURNAL:
            raise GateError("Lock journal capacity reached; manual review required.")
        if os.write(self.fd, data) != len(data):
            raise GateError("Incomplete lock write; manual review required.")
        os.fsync(self.fd)

    def close(self):
        """자기 파일·디렉터리 FD만 닫는다. 상속 FD의 잠금을 풀거나 영구 파일을 지우지 않는다."""
        try:
            if self.fd is not None:
                os.close(self.fd)
        finally:
            if self.directory_fd is not None:
                os.close(self.directory_fd)


def supervise(lock, app, arguments, cancellation):
    """원래 인자/stdio로 자식을 실행하고 종료 코드를 돌려준다. 불확실한 종료에는 idle을 남기지 않는다.

    lock은 검증한 배타 잠금, app은 현재 저장소의 mate-api, arguments는 비밀일 수 있는 Gradle 인자,
    cancellation은 첫 종료 요청이다. 일반 종료 코드를 보존하고 직접 신호 종료는 128+신호로 반환한다.
    시작/감독 실패는 예외로 전파하며 active 기록과 상속 FD를 보존한다.
    """
    record = {"version": 1, "state": "active", "pid": os.getpid(),
              "repository": str(app.parent), "started_ns": time.time_ns()}
    # 실행 의도를 먼저 확정해 감독자만 죽어도 다음 호출이 자동 진입하지 못하게 한다.
    cancellation.check()
    lock.append(record)
    cancellation.check()
    lock.verify()
    try:
        child = subprocess.Popen([str(app / "gradlew"), *arguments], cwd=app,
                                 pass_fds=(lock.fd,), start_new_session=True)
    except OSError as error:
        raise GateError(f"Child spawn failed (errno={error.errno}); manual review required.") from None
    forwarded = False
    while True:
        # 회수 전 자식 PID는 재사용되지 않는다. 이미 끝난 자식 그룹에는 신호를 보내지 않는다.
        result = child.poll()
        if result is not None:
            break
        if cancellation.signum and not forwarded:
            try:
                os.killpg(child.pid, cancellation.signum)
            except ProcessLookupError:
                pass
            forwarded = True
        try:
            result = child.wait(timeout=0.1)
            break
        except subprocess.TimeoutExpired:
            continue

    # 완료 판정 중 신호 handler가 끼어들지 않게 하고 이미 대기 중인 종료 요청도 확인한다.
    previous = signal.pthread_sigmask(signal.SIG_BLOCK, SIGNALS)
    try:
        pending = set(signal.sigpending()).intersection(SIGNALS)
        # JVM/셸이 신호를 받아 양수 128+신호로 끝낼 수도 있어 0..127만 완료로 인정한다.
        if 0 <= result < 128 and not cancellation.signum and not pending:
            lock.append(dict(record, state="idle"))
    finally:
        signal.pthread_sigmask(signal.SIG_SETMASK, previous)
    if cancellation.signum:
        return 128 + cancellation.signum
    return result if result >= 0 else 128 - result


def main():
    """설정·잠금·기록을 검증한 뒤 현재 저장소의 Gradle만 실행한다. 거절은 1, 사용 오류는 2다."""
    if len(sys.argv) < 2:
        print("Usage: .agents/bin/gradle-safe <gradle-task-or-option> [...]", file=sys.stderr)
        return 2
    cancellation = Cancellation()
    for sig in SIGNALS:
        signal.signal(sig, cancellation.receive)
    lock = None
    operation = "configuration"
    try:
        interval = float(os.environ.get("MATE_BACKEND_GRADLE_LOCK_WAIT_SECONDS", "5"))
        if not math.isfinite(interval) or interval <= 0:
            raise GateError("Invalid lock wait interval; execution refused.")
        path = os.environ.get("MATE_BACKEND_GRADLE_LOCK_DIR", DEFAULT_LOCK)
        if not path:
            raise GateError("Empty lock path; execution refused.")
        app = Path(__file__).resolve().parents[2] / "mate-api"
        # 파일의 안전성과 이전 실행 완료를 먼저 확인한 호출만 자식 감독 단계로 넘어간다.
        lock = LockFile(path)
        operation = "lock-open"
        lock.open()
        operation = "lock-acquire"
        lock.acquire(cancellation, interval)
        operation = "journal-validation"
        lock.validate_journal()
        operation = "child-lifecycle"
        return supervise(lock, app, sys.argv[1:], cancellation)
    except GateError as error:
        print(str(error), file=sys.stderr)
        return 1
    except OSError as error:
        print(f"Backend Gradle gate failed: operation={operation}, errno={error.errno}; execution stopped.",
              file=sys.stderr)
        return 1
    except Exception:
        # OS 예외에는 경로·환경·명령이 섞일 수 있어 원문이나 traceback을 기록하지 않는다.
        print(f"Backend Gradle gate failed: operation={operation}; execution stopped, manual review may be required.",
              file=sys.stderr)
        return 1
    finally:
        if lock is not None:
            try:
                lock.close()
            except OSError:
                # 정리 실패에도 원문 예외를 출력하거나 직접 실행으로 우회하지 않는다.
                print("Backend Gradle gate descriptor cleanup failed.", file=sys.stderr)


if __name__ == "__main__":
    sys.exit(main())
