#!/usr/bin/env python3
"""workflow 단계 기록, branch·plan key 대조, PR 크기 상한, 증거 manifest 검사를 격리된 임시 저장소에서 확인한다."""
import hashlib
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

SRC = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("evidence", SRC / ".agents/bin/pr-evidence.py")
evidence = importlib.util.module_from_spec(spec)
spec.loader.exec_module(evidence)


def git(repo, *args):
    subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True)


with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    repo = tmp / "repo"
    (repo / ".agents/bin").mkdir(parents=True)
    for name in ("workflow", "pr-size.py", "pr-evidence.py"):
        shutil.copy2(SRC / ".agents/bin" / name, repo / ".agents/bin" / name)
    (repo / "src").mkdir()
    (repo / "src/App.kt").write_text("fun main() {}\n")
    git(repo, "init", "-q", "-b", "base")
    git(repo, "-c", "user.email=t@example.com", "-c", "user.name=t", "add", ".")
    git(repo, "-c", "user.email=t@example.com", "-c", "user.name=t", "commit", "-q", "-m", "base")
    git(repo, "checkout", "-q", "-b", "codex/TASK-20261201-sample")

    plan = tmp / "plan.md"
    manifest = tmp / "evidence.json"
    env = dict(os.environ, PYTHONDONTWRITEBYTECODE="1", MATE_WORKFLOW_STATE_DIR=str(tmp / "state"),
               MATE_IMPLEMENTATION_PLAN_FILE=str(plan), MATE_WORKFLOW_BASE_REF="base", MATE_PR_EVIDENCE_FILE=str(manifest))

    def call(*args, ok=True):
        result = subprocess.run([str(repo / ".agents/bin/workflow"), *args], env=env, capture_output=True, text=True)
        if (result.returncode == 0) != ok:
            raise AssertionError((args, result.returncode, result.stdout, result.stderr))
        return result

    def write_evidence():
        log = tmp / "alt.log"
        log.write_text("focused tests PASS\n")
        head = subprocess.check_output(["git", "-C", str(repo), "rev-parse", "HEAD"], text=True).strip()
        manifest.write_text(json.dumps(dict(
            issue="TASK-20261201-sample", head=head, subject_sha256=evidence.subject_digest(repo), mode="unavailable",
            environment="isolated test", limitations="synthetic", unavailable_reason="synthetic test",
            alternative_validation=[dict(command="unit", result="PASS", log_path=str(log),
                                         sha256=hashlib.sha256(log.read_bytes()).hexdigest())])))

    # 단계 없이 check하면 실패하고, plan 단계는 plan 파일 없이도 시작된다.
    call("check", ok=False)
    call("plan")
    call("check")

    # build는 plan key와 branch key가 같아야 한다.
    call("build")
    call("check", ok=False)
    plan.write_text("task_key: TASK-20261201-other\npr_type: feature\n")
    call("check", ok=False)
    plan.write_text("task_key: TASK-20261201-sample\npr_type: feature\n")
    call("check")
    call("guard", "commit", ok=False)  # deliver 단계에서만 commit guard를 쓴다.

    # deliver: 증거가 없으면 실패, 변경과 맞는 증거가 있으면 통과, 변경 후 옛 증거는 실패.
    call("deliver")
    (repo / "src/Feature.kt").write_text("val x = 1\n" * 50)
    call("guard", "commit", ok=False)
    write_evidence()
    call("guard", "commit")
    (repo / "src/Feature.kt").write_text("val x = 2\n" * 50)
    call("guard", "commit", ok=False)

    # PR 크기: feature 1,000줄 초과는 실패, size_exception이 있으면 통과, refactor는 400줄 상한.
    (repo / "src/Feature.kt").write_text("val x = 1\n" * 1001)
    write_evidence()
    call("guard", "commit", ok=False)
    plan.write_text("task_key: TASK-20261201-sample\npr_type: feature\nsize_exception: generated mapping table\n")
    call("guard", "commit")
    plan.write_text("task_key: TASK-20261201-sample\npr_type: refactor\n")
    (repo / "src/Feature.kt").write_text("val x = 1\n" * 401)
    write_evidence()
    call("guard", "commit", ok=False)
    (repo / "src/Feature.kt").write_text("val x = 1\n" * 399)
    write_evidence()
    call("guard", "commit")

    # 생성 파일과 lock 파일은 세지 않는다.
    (repo / "src/swagger-readonly").mkdir()
    (repo / "src/swagger-readonly/app.json").write_text("{}\n" * 5000)
    write_evidence()
    call("guard", "commit")

    # harness-maintenance는 제품 경로 변경을 거절한다.
    call("harness-maintenance")
    call("check", ok=False)
    shutil.rmtree(repo / "src/swagger-readonly")
    (repo / "src/Feature.kt").unlink()
    (repo / ".agents/bin/note.md").write_text("harness note\n")
    call("check")

    # Plane key도 plan 식별자로 쓸 수 있다.
    call("build")
    plan.write_text("plane_issue: MATEP-290\npr_type: fix\n")
    env["MATE_WORKFLOW_BRANCH_NAME"] = "codex/MATEP-290-import-company"
    call("check")
    env["MATE_WORKFLOW_BRANCH_NAME"] = "codex/MATEP-291-other"
    call("check", ok=False)

subprocess.run([sys.executable, "-B", str(SRC / ".agents/bin/pr-evidence-test.py")], check=True)
print("Workflow regressions passed: stages, plan/branch key, PR size limits and evidence checks.")
