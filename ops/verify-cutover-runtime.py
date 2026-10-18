#!/usr/bin/env python3
"""실제 bootJar의 정책과 Spring 이전 probe 분기를 검증한다. AWS/운영 DB에는 접근하지 않는다."""

import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import time
import zipfile


ROOT = Path(__file__).resolve().parents[1]
POLICY_ENTRY = "META-INF/mate/deployment-policy.json"


def strict_object(pairs):
    """중복 키를 허용해 마지막 값으로 바꾸지 않는다."""
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate policy key")
        result[key] = value
    return result


def validate_policy(raw):
    """이미지 label로 쓰는 세 필드의 정확한 타입과 범위를 검산한다."""
    policy = json.loads(raw.decode("utf-8"), object_pairs_hook=strict_object)
    if (not isinstance(policy, dict) or set(policy) != {"schema", "mode", "writer_epoch"}
            or type(policy["schema"]) is not int or policy["schema"] != 1
            or policy["mode"] not in ("rolling", "maintenance")
            or type(policy["writer_epoch"]) is not int or not 0 <= policy["writer_epoch"] <= 65535):
        raise ValueError("Invalid deployment policy")
    return policy


def checked_jar():
    """실제로 빌드한 실행 JAR 한 개와 source policy의 원본 바이트가 같은지 확인한다."""
    source = ROOT / "ops/runtime/deployment-policy.json"
    if source.is_symlink() or not source.is_file():
        raise ValueError("Policy must be a regular file")
    raw = source.read_bytes()
    validate_policy(raw)
    jars = [p for p in (ROOT / "mate-api/build/libs").glob("*.jar") if not p.name.endswith("-plain.jar")]
    if len(jars) != 1 or jars[0].is_symlink() or not jars[0].is_file():
        raise ValueError("Exactly one regular executable JAR is required")
    with zipfile.ZipFile(jars[0]) as jar:
        if jar.namelist().count(POLICY_ENTRY) != 1 or jar.read(POLICY_ENTRY) != raw:
            raise ValueError("Source and JAR policy mismatch")
        manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8")
        if "Main-Class: org.springframework.boot.loader.launch.JarLauncher" not in manifest.splitlines():
            raise ValueError("Not an executable Spring Boot JAR")
    return jars[0]


def assert_failure(result, code):
    """앱 로그나 예외 원문을 출력하는 경우도 실패로 취급한다."""
    if result.returncode != 20 or result.stdout != b"" or result.stderr != (code + "\n").encode():
        raise AssertionError("Probe did not return only the expected safe failure code")


def smoke(jar):
    """각 subprocess는 실제 JAR을 쓰되 운영 identity mount가 없는 환경에서만 실패 입력을 전달한다."""
    java_home = os.environ.get("JAVA_HOME")
    java = str(Path(java_home) / "bin/java") if java_home else shutil.which("java")
    if not java:
        raise ValueError("Java 21 runtime is required")
    if os.path.lexists("/run/identity"):
        raise ValueError("Runtime smoke requires an environment without an identity mount")
    with tempfile.TemporaryDirectory(prefix="mate-cutover-smoke-") as home:
        # 개발자 JVM 옵션·AWS 자격 증명을 subprocess에 넘기지 않는다.
        env = {"PATH": os.defpath, "HOME": home, "AWS_EC2_METADATA_DISABLED": "true",
               "AWS_CONFIG_FILE": "/dev/null", "AWS_SHARED_CREDENTIALS_FILE": "/dev/null"}
        command = [java, "-jar", str(jar)]
        invalid = "CUTOVER_PROBE_INVALID_INPUT"
        unsupported = "CUTOVER_PROBE_UNSUPPORTED_CONTRACT"
        cases = [
            (["--mate-cutover-probe=true"], b"{}", invalid),
            (["--mate-cutover-prob"], b"{}", invalid),
            (["--mate-cutover-probe", "--spring.profiles.active=prod"], b"{}", invalid),
            (["--mate-cutover-probe"], b"{}", invalid),
            (["--mate-cutover-probe"], b'\xff', invalid),
            (["--mate-cutover-probe"], b"x" * 257, invalid),
            (["--mate-cutover-probe"], b'{"schema":1,"schema":1,"from_writer_epoch":0,"to_writer_epoch":1}', invalid),
            (["--mate-cutover-probe"], b'{"schema":1,"from_writer_epoch":2,"to_writer_epoch":1}', unsupported),
            # 내장 policy가 실제 classloader에서도 읽힌 다음, 없는 고정 profile에서 종료되어야 한다.
            (["--mate-cutover-probe"], b'{"schema":1,"from_writer_epoch":0,"to_writer_epoch":1}',
             "CUTOVER_PROBE_CONFIGURATION_UNAVAILABLE"),
        ]
        for args, data, code in cases:
            result = subprocess.run(command + args, input=data, capture_output=True, env=env, cwd=home, timeout=15)
            assert_failure(result, code)
        print(f"JAR policy and {len(cases)} pre-Spring failure cases: PASS", flush=True)

        # EOF가 오지 않는 상황을 실제 process로 재현한다. CLI의 60초 deadline이 process를 끝내야 한다.
        started = time.monotonic()
        process = subprocess.Popen(command + ["--mate-cutover-probe"], stdin=subprocess.PIPE,
                                   stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=env, cwd=home)
        try:
            while process.poll() is None and time.monotonic() - started < 65:
                time.sleep(0.1)
            if process.poll() is None:
                raise AssertionError("Probe exceeded its bounded deadline")
            stdout, stderr = process.communicate()
            assert_failure(subprocess.CompletedProcess(command, process.returncode, stdout, stderr), "CUTOVER_PROBE_TIMEOUT")
            if time.monotonic() - started < 59:
                raise AssertionError("Deadline smoke did not exercise the full wait")
        finally:
            if process.poll() is None:
                process.kill()  # 이 smoke가 직접 시작한 합성 입력 process만 정리한다.
                process.communicate()
        print("JAR EOF/deadline and isolated stdout/stderr: PASS", flush=True)


def main():
    """정책과 진입점 검증을 모두 통과해야 CI가 artifact를 게시할 수 있다."""
    smoke(checked_jar())


if __name__ == "__main__":
    main()
