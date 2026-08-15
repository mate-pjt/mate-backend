# Mate Backend Codex Harness

이 저장소는 PR slice를 하나의 Linear child issue로 전달한다.

```text
1 child issue = 1 worktree = 1 branch = 1 issue-specific plan = 1 PR
```

PR slice는 독립적으로 merge, test, review, revert 가능한 최소 기능 완성 단위다.

## Entry point

요청의 단계에 맞는 launcher를 계획과 편집보다 먼저 실행한다.

```bash
.agents/bin/workflow design
.agents/bin/workflow implement
.agents/bin/workflow test
.agents/bin/workflow review
.agents/bin/workflow inspect
```

Launcher가 출력한 workflow file, state, approval gate, validation 책임을 현재 실행 계약으로 사용한다. Workflow 시작과 재개 시 `.agents/bin/workflow check`, 편집 직전 `guard edit`, commit·push·PR 직전 `guard commit`을 실행한다.

## Workflow map

- `design`: parent 설계를 merge-safe child PR slice로 나누고 issue-specific plan 승인을 받는다.
- `implement`: 승인된 PR slice를 coding step으로 구현하고 focused validation을 실행한다.
- `test`: 실제 diff와 위험을 독립적으로 분석해 PR-slice test matrix를 작성·실행한다.
- `review`: 언어·프레임워크, 아키텍처·인프라·책임, 도메인·보안, 검증 무결성을 순서대로 검토한다.
- `inspect`: 변경 경로와 위험에 맞는 pre-PR final QC, PR decision document, commit·push·PR 승인 gate를 담당한다.

## Delivery state

```text
Ready
→ In Progress: implement / test / review / inspect
→ In Review: PR created
→ Ready to Merge: clean CI + user final diff check
→ Done: merge confirmed
```

## Project rules

- 현재 상태와 범위는 Linear child issue의 `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`를 기준으로 판단한다.
- 현재 repository/worktree와 명시된 `mate-docs` 공유 문서 밖의 파일에 접근하거나 편집하지 않는다. cross-repo 변경은 사용자와 Linear child가 명시한 repository별 slice에서 수행한다.
- 공유 장기 맥락은 `../mate-docs/llms.md`에서 필요한 문서 하나를 골라 읽는다.
- 컨텍스트는 branch/issue key, plan metadata, diff stat, path-scoped diff 순서로 펼친다.
- Backend 코드는 `mate-api` 아래에 있으며 Gradle 검증도 해당 디렉터리에서 수행한다.
- 현재 child issue 밖의 사용자 변경을 되돌리거나 삭제하거나 일괄 포맷하지 않는다.
- 비밀값, 실제 환경값, access token, private payload를 읽거나 출력하거나 파일·로그·commit에 기록하지 않는다.
- 오래 사용할 도메인·아키텍처 결정과 반복 lesson은 Wiki Update Check로 연결한다.
- 브랜치와 PR 제목은 Linear child key를 포함한다.
- PR은 child에 `Fixes MAT-child`, parent에 `Refs MAT-parent`를 사용한다.
- 사용자 승인 전에는 commit, push, PR 생성과 외부 상태 변경을 수행하지 않는다.
- 사용자 설명은 실제 데이터 흐름과 한국어 의미를 먼저 전달한다.
