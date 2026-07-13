# Mate Backend Codex Harness

이 저장소는 workflow 파일을 최상위 작업 계약으로 사용한다. workflow 파일은 가볍게 참고하는 문서가 아니라, 작업을 시작할 때 따라야 하는 실행 계약이다.

## 필수 진입점

사용자 요청이 workflow를 직접 언급하거나 암시하면, 계획을 세우거나 파일을 수정하기 전에 반드시 workflow launcher를 실행한다.

```bash
.agents/bin/workflow design
.agents/bin/workflow implement
.agents/bin/workflow test
.agents/bin/workflow review
.agents/bin/workflow inspect
```

사용자가 "기획", "설계", "구현", "개발", "테스트", "리뷰", "점검", "QC"처럼 말하면 가장 가까운 workflow를 선택한다.

launcher 실행 후에는 다음을 지킨다.

- launcher가 출력한 state file은 현재 workflow와 track 상태로 사용한다.
- launcher가 출력한 workflow file을 현재 실행 계약으로 읽는다.
- 참조된 skill은 workflow를 대체하는 것이 아니라 보조 절차로 사용한다.
- approval gate와 stop condition을 그대로 지킨다.
- workflow 시작 후와 재개 전에는 `.agents/bin/workflow check`를 실행한다.
- workflow 작업 중 파일을 수정하기 직전에는 workflow가 정한 승인 label 또는 허용 경로를 넣어 `.agents/bin/workflow guard edit ...`를 실행한다.
- 사용자가 gate를 명시적으로 승인하면 대응되는 launcher approval command로 기록한다.
- commit/push/PR 직전에는 inspect workflow에서 승인 label을 기록하고 `.agents/bin/workflow guard commit <label>`을 통과한다.

## Workflow Map

- `design`: 요구사항을 명확히 하고 `implementation_plan.md`를 작성한 뒤 승인 전까지 멈춘다.
- `implement`: 승인된 계획을 읽고 논리적 slice를 제안한 뒤, 한 번에 하나의 slice만 구현한다.
- `test`: 코드와 diff에서 테스트 범위를 판단하고 test matrix를 제안한 뒤, slice 단위로 테스트를 작성한다.
- `review`: 변경 파일을 아키텍처, 보안, QA, 리팩터링 관점에서 검토한다.
- `inspect`: 최종 QC gate를 실행하고 commit/PR 내용을 제안한 뒤, 사용자 승인 후에만 실행한다.

## Project Rules

- 공유 Mate 맥락은 `../mate-docs/llms.md`에 있다. 이 파일은 색인으로만 사용하고, 필요한 장기 문서만 골라서 연다.
- 현재 작업 상태는 Linear에 있다. issue 선택, track 정합성 확인, context mismatch 처리는 workflow preflight의 책임이다.
- `../mate-docs/docs/architecture/context-budget-policy.md`를 따른다. 전체 문서, 긴 diff, 긴 로그를 열기 전에 metadata, 요약, diff stat, 필요한 섹션부터 확인한다.
- `current-focus`, parent/child issue 구조, blocking 관계는 design/orchestrator가 관리한다. 다른 workflow는 이를 읽되, 사용자가 요청하지 않으면 이동시키지 않는다.
- 브랜치명에는 가능하면 Linear issue key를 포함한다: `<type>/<MAT-123>-<short-description>`.
- PR은 Linear와 의도적으로 연결한다. 완료되는 child issue는 `Fixes MAT-child`, 관련 parent issue는 `Refs MAT-parent`를 사용한다.
- 오래 남길 도메인, 아키텍처, 의사결정, 교훈이 생기면 Wiki Update Check를 수행한다.
- `AGENTS.md`는 고수준 하네스 계약으로 유지한다. 자세한 도메인, 기능, 학습, 교훈, 의사결정 기준은 `mate-docs` 또는 workflow 파일에 둔다.
- 사용자 변경사항을 보존한다. 명시적 승인 없이 관련 없는 변경을 reset, checkout, revert하지 않는다.
- backend 코드는 `mate-api` 아래에 있으며, 검증은 해당 디렉터리에서 Gradle로 수행한다.
- 구현은 임의의 파일 개수 기준이 아니라 논리적 도메인/기능 slice로 나눈다.
- implement workflow에서는 파일 수정 전에 slice 전략을 보고하고, 각 slice마다 사용자가 직접 코드를 입력할지 agent가 적용할지 묻는다.
- Git 작업과 PR 생성은 사용자가 해당 작업을 처리하는 workflow를 명시적으로 요청했을 때만 수행한다.
- 사용자에게 설명하거나 진행 상황을 보고할 때 `source payload` 같은 내부 영어 용어를 그대로 쓰지 않는다. 코드 식별자, DB 테이블명, API 필드명처럼 정확한 이름을 말해야 하는 경우를 제외하고는 `원문 응답`, `원문 저장 데이터`, `나라장터 원문`, `원문 JSON 저장`처럼 한국어로 풀어쓴다.
