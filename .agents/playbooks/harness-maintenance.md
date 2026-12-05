# harness-maintenance: Mate backend 체크리스트

1. 바꿀 수 있는 경로: `AGENTS.md`, `CLAUDE.md`, `.agents/**`, `.github/workflows/harness-ci.yml`, `.github/pull_request_template.md`. 제품 경로를 건드리면 `workflow check`가 실패한다.
2. plan은 `task_key`(또는 `plane_issue`)와 `pr_type: harness`. 상한은 제품 코드 400줄(테스트·`.agents/pstack/**` 제외).
3. 검증: `.agents/bin/harness-check`(문법, Gradle 잠금 가짜 테스트, workflow 회귀 테스트). 스크립트 동작을 바꿨으면 회귀 테스트에 경우를 더하고, 실제 worktree에서 한 번 돌린 출력을 남긴다.
4. 화면 증거는 `mode: unavailable`이 기본이다. 대체 검증은 위 실행 로그다.
5. `.github/workflows/`를 바꾸는 commit은 봇이 push하지 못한다(워크스페이스 `AGENTS.md` "컴퓨터별 차이").
6. commit 전 `.agents/bin/workflow guard commit`을 통과한다.
