# Mate Backend Harness

작업 단위는 `1 Plane 이슈(MATEP-n) 또는 task key = 1 branch = 1 PR`이다. PR은 혼자 merge·test·review·revert할 수 있는 최소 단위다.
작업은 origin/dev 기준 worktree에서 한다. Backend 코드는 `mate-api` 아래에 있다.
`CLAUDE.md`는 `@AGENTS.md` 한 줄이다. Mate 워크스페이스 루트의 `AGENTS.md`(mate-dev: `~/project/mate/AGENTS.md`, Mac: 각 컴퓨터의 mate 워크스페이스 폴더. 언어, 승인, PR 리뷰, 기록 위치)도 함께 따른다. worktree는 `<워크스페이스>/.worktrees/<이름>/`에 있어 상대 경로로 찾지 않는다. pstack과 이 파일이 충돌하면 이 파일을 따른다.

## 시작: 모든 작업은 workflow로 연다

```bash
.agents/bin/workflow <type>   # feature | bug-fix | refactoring | perf-issue | investigation | multi-phase-plan | harness-maintenance
```

- 출력되는 pstack 플레이북과 Mate 체크리스트(`.agents/playbooks/<type>.md`)를 따른다.
- feature·bug-fix는 코드를 쓰기 전에 설계(`architect`)와 PR 나누기를 먼저 한다.
- commit 전 `.agents/bin/workflow guard commit`을 통과한다. 통과하면 PR 체크리스트가 출력된다.

## 꼭 지킬 것

- Backend Gradle은 `.agents/bin/gradle-safe <args...>`로만 실행한다. `gradlew` 직접 실행과 잠금·Ryuk·PostgreSQL 컨테이너 임의 종료는 금지다. 개발 서버는 `.agents/bin/dev-server`. 자세한 것은 `.agents/docs/gradle.md`.
- `mate-frontend`는 읽기만 한다. 화면 변경은 `mate-web-reference`의 별도 branch·PR로 한다.
- 비밀값, 실제 환경값, access token, private payload를 읽거나 출력하거나 기록하지 않는다.
- merge, 배포, 실제 데이터 변경, 비밀정보·권한·보안 설정은 사용자 승인 없이 하지 않는다.
- PR 크기 상한 예외는 사용자 승인 링크를 plan의 `size_exception_approved_by:`에 적어야 한다.
- 현재 작업 밖의 사용자 변경을 되돌리거나 지우거나 일괄 포맷하지 않는다.
- 코드 규칙은 `.agents/rules/`를 따른다.
- PR 리뷰 기준·위험도·렌즈는 `.agents/review/`에 있다(리뷰 봇: mate-pjt/agent-tools). 바꾸면 사람이 merge한다.

## 반복 실수는 검사로 막는다

- 같은 지적이 두 번 나오면 `.agents/pstack/skills/correct/SKILL.md`대로 가장 높은 단계(아키텍처 → 타입 → lint·테스트 → 문서)에서 막는다. 새 검사는 실제 과거 실수에서 실패하는지 확인한다.
- 흔한 패턴은 지금 있는 위반을 얼려 두고 새 위반만 실패시킨다. 얼린 목록을 늘리거나 검사를 끄는 변경은 사용자 확인이 필요하다.
- 강제 수단이 없는 규칙이 다시 어겨지면 같은 변경에서 검사로 올린다. 실수가 일어날 수 없게 되면 그 줄을 지운다.

| 규칙 | 강제 수단 |
| --- | --- |
| 계층 의존 방향 중 `ArchitectureTest`에 규칙이 있는 방향(input adapter ↛ 출력 쪽, service ↛ adapter·jOOQ, adapter·port ↛ application.service 등). input adapter ↛ 출력 쪽과 adapter·port ↛ service는 지금 있는 위반을 얼려 두고 새 위반만 실패하고, 나머지는 예외 없이 실패한다. 나머지 방향은 아직 검사 없음 | `ArchitectureTest` (CI) |
| 패키지 전체 경로 대신 import(이름이 겹치면 import 별칭, 일괄 정리는 `.agents/bin/fqn-to-imports`) | `SourceConventionTest` (CI) |
| 코드 포맷 | ktlint (CI) |
| 작업은 workflow로 시작 | `guard commit`이 활성 workflow 없으면 실패 |
| PR 크기 상한과 예외 승인 링크, branch·key 일치, 화면 증거 | `.agents/bin/workflow guard commit` |
| Backend Gradle은 한 번에 하나 | `.agents/bin/gradle-safe` (flock) |
| 입력 adapter는 조회·핵심 분기를 application service로 넘긴다 | 없음(판단 필요) — AI 리뷰 |
