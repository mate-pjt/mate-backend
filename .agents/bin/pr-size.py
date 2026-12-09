#!/usr/bin/env python3
"""PR 하나의 제품 코드 변경량(추가한 줄)이 pr_type별 상한을 넘는지 검사한다. 삭제 줄과 테스트 코드는 세지 않는다."""
import argparse
import re
import subprocess
import sys
import urllib.parse

LIMITS = {"feature": 1000, "fix": 1000, "refactor": 400, "harness": 400, "docs": 400}
# 사람이 읽지 않는 생성물·lock 파일과 외부 원본(.agents/pstack, UPSTREAM.md 참고)은 리뷰 분량에서 뺀다.
EXCLUDED = re.compile(r"(^|/)(swagger-readonly/[^/]+\.json|pnpm-lock\.yaml|package-lock\.json|[^/]+\.lock)$|^\.agents/pstack/")
# 테스트 코드는 상한에 넣지 않는다(2026-12-05 사용자 결정). 테스트 소스 폴더, *Test.kt, *.test.mjs·*.spec.ts, 하네스 *-test 스크립트.
TESTS = re.compile(r"(^|/)tests?/|[^/]Tests?\.(kt|java)$|\.(test|spec)\.[cm]?[jt]sx?$|(^|/)test_[^/]+\.py$|[^/]-test(\.py)?$")


def skipped(path):
    return EXCLUDED.search(path) or TESTS.search(path)


def git(root, *args):
    # 한글 등 비ASCII 경로를 따옴표·8진수로 감싸지 않게 한다. 감싸면 파일명 끝 규칙(*Test.kt 등)이 맞지 않는다.
    return subprocess.check_output(["git", "-C", root, "-c", "core.quotePath=false", *args], text=True)


def changed_lines(root, base):
    """base 대비 working tree 변경(staged 포함)의 추가 줄과 untracked 파일의 줄 수를 센다. 삭제 줄과 통째로 삭제한 파일은 세지 않는다."""
    deleted = {line.split("\t", 1)[1] for line in git(root, "diff", "--name-status", "--no-renames", base).splitlines()
               if line.startswith("D\t")}
    total, counted = 0, []
    for line in git(root, "diff", "--numstat", "--no-renames", base).splitlines():
        added, removed, path = line.split("\t", 2)
        if path in deleted or skipped(path) or added == "-":
            continue
        n = int(added)
        total += n
        counted.append((path, n))
    for path in filter(None, git(root, "ls-files", "--others", "--exclude-standard", "-z").split("\0")):
        if skipped(path):
            continue
        try:
            with open(f"{root}/{path}", "rb") as f:
                data = f.read()
        except OSError:
            continue
        if b"\0" in data:
            continue
        n = data.count(b"\n") + (0 if data.endswith(b"\n") or not data else 1)
        total += n
        counted.append((path, n))
    return total, counted


def approval_link(value: str) -> bool:
    """사용자 승인 링크는 https 주소이고 호스트가 있어야 한다. netloc은 포트만 있어도 차므로 hostname을 본다."""
    try:  # 해석할 수 없는 주소(https://[ 닫히지 않은 괄호)와 잘못된 포트(https://host:abc)는 열 수 없는 링크다
        parsed = urllib.parse.urlparse(value.strip())
        parsed.port
    except ValueError:
        return False
    return parsed.scheme == "https" and bool(parsed.hostname) and " " not in value.strip()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--root", required=True)
    p.add_argument("--base", required=True)
    p.add_argument("--type", required=True)
    p.add_argument("--exception", default="")
    p.add_argument("--approval", default="", help="size_exception을 승인한 사용자 링크(https://...)")
    a = p.parse_args()
    if a.type not in LIMITS:
        print(f"PR size FAIL: pr_type must be one of {', '.join(LIMITS)}", file=sys.stderr)
        return 1
    total, counted = changed_lines(a.root, a.base)
    limit = LIMITS[a.type]
    if total <= limit:
        print(f"PR size PASS: {total} lines (limit {limit}, {a.type})")
        return 0
    top = ", ".join(f"{path} {n}" for path, n in sorted(counted, key=lambda x: -x[1])[:5])
    # 상한 완화는 사용자 결정이다. 이유만으로는 통과하지 않고 사용자 승인 링크가 있어야 한다.
    if a.exception.strip() and approval_link(a.approval):
        print(f"PR size EXCEPTION: {total} lines > {limit} ({a.type}). Reason: {a.exception.strip()}. "
              f"Approved by: {a.approval.strip()}. Largest: {top}")
        return 0
    if a.exception.strip():
        print(f"PR size FAIL: {total} lines > {limit} ({a.type}). size_exception needs size_exception_approved_by: "
              f"<사용자 승인 링크 https://...>. Split the PR or ask the user. Largest: {top}", file=sys.stderr)
        return 1
    print(f"PR size FAIL: {total} lines > {limit} ({a.type}, tests excluded). Split the PR, or ask the user and set "
          f"size_exception with size_exception_approved_by. Largest: {top}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
