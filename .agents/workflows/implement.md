---
description: 
---

# Title: 코드 개발 (Process-Driven Vertical Slicing)

# Description: 승인된 설계안을 기반으로 기능을 "수직적(Vertical)"으로 잘라 안정적으로 구현하는 프로세스

1. `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`를 실행하여 헌법 규칙을 읽어라.

2. 유저가 승인한 설계안(`implementation_plan.md`)을 읽어라. 승인된 설계안이 없으면 "먼저 `/설계`를 실행해주세요."라고 안내하고 멈춰라.

3. **Track lifecycle preflight (필수)**:
   - `implementation_plan.md`의 `active_track`과 `tasks/implement.md`의 `track`을 비교하라.
   - 사용자 메시지, 대화 맥락, 현재 브랜치명에서 Linear issue/project track을 확인하라. 브랜치명에 `MAT-123` 같은 key가 있으면 우선 사용하라.
   - 사용자가 Linear issue를 직접 지정하지 않았다면 스스로 후보를 찾되, 순서는 `현재 브랜치 MAT key` -> `current-focus + repo:mate-backend + unblocked` -> `active project 안의 repo:mate-backend + unblocked`이다.
   - 후보가 하나면 "이 이슈로 진행하겠습니다"라고 보고하고 유저 확인을 받은 뒤 진행하라. 후보가 여러 개면 우선순위, blocking 관계, parent/child 순서 기준으로 추천 1개와 대안을 제시하라.
   - backend label이 없거나 blocked 상태인 issue는 구현 대상으로 선택하지 마라. blocked라면 무엇에 막혔는지 보고하고 선행 작업을 제안하라.
   - Linear issue를 끝내 식별할 수 없으면 현재 작업 상태의 원천이 없다고 보고하고, issue 생성 또는 지정이 필요하다고 말하라.
   - 작업 시작 시 Linear issue를 `In Progress + phase:implement`로 맞춘다. Linear 도구를 사용할 수 없으면 최종 응답에 필요한 상태 업데이트를 명시한다.
   - `../mate-docs/llms.md`와 `../mate-docs/docs/architecture/agent-eval-checks.md`의 Start Gate를 읽고, Linear issue와 `tasks/implement.md`, 실제 git diff가 서로 다른 진행 상태를 말하면 구현 계획 전에 context mismatch로 보고하라.
   - 값이 같으면 같은 큰 작업 범위이므로 완료된 slice를 포함한 기존 내용을 보존하고 이어서 작업하라.
   - 값이 다르면 새 작업 범위다. 이전 track이 커밋됐고 필수 test/review/inspect에 미해결 사항이 없는지 확인하라.
   - 이전 track이 미완료이거나 uncommitted이면 기존 문서를 지우지 말고 blocker를 보고하라.
   - 이전 track이 닫혔다면 `tasks/implement.md`만 새 track의 빈 작업표로 교체하라. 다른 workflow의 task 문서는 수정하지 마라.
   - 새 `tasks/implement.md`를 만들 때 최상단에 `Handoff Summary` 섹션을 포함하라. 이 섹션은 downstream workflow가 전체 구현 로그를 읽지 않고도 다음 단계를 시작할 수 있는 짧은 요약이다.
   - 이전 내용을 archive 파일로 옮기지 마라. 이력은 Git에서 조회한다.

4. **작업 분할 (Vertical Slicing)**:
   - `to-issues` 스킬을 활성화하여 설계안을 독립적으로 구현 가능한 수직적 조각(Vertical Slices)들로 쪼개라.
   - 쪼갠 조각들을 유저에게 보여주고 승인을 받아라. (이때는 아직 caveman 모드를 켜지 않는다)
   - 승인받은 조각들을 `tasks/implement.md`에 의존성 순서대로 기록하라.
   - 조각의 기준은 파일 개수가 아니라 논리적 완결성이다. 유저가 피드백하기 쉬운 도메인/기능/검증 단위로 자른다.

5. **상세 구현 전략 보고 (필수)**:
   - 각 조각을 구현하기 전에, 코드 수정 없이 먼저 아래 내용을 유저에게 보고하라.
     - 이번 slice 목표
     - 생성/수정할 파일 목록
     - 각 파일을 왜 건드리는지
     - 구현 방식
     - 대안과 선택 이유
     - 예상 리스크
     - 검증 명령
   - 유저가 구조나 구현 방향에 대해 피드백하면 먼저 전략을 수정하라.
   - 유저가 구현 방향을 승인하면, 파일을 수정하기 전에 반드시 구현 방식 선택을 물어라.
     - 질문 예시: "이번 slice 코드는 직접 작성하실래요, 아니면 제가 파일에 적용할까요?"
     - 유저가 직접 작성한다고 하면 코드를 파일별/순서별로 제시하고, 실제 파일 편집은 하지 마라.
     - 유저가 에이전트 적용을 선택하면 그때만 파일을 수정하라.
     - 이 선택은 slice마다 다시 물어야 한다. 이전 slice의 선택을 다음 slice에 자동 적용하지 마라.
   - 유저가 명시적으로 진행 승인과 구현 방식 선택을 모두 마친 뒤에만 파일을 수정하라.

6. **수직적 구현 루프 (조각 하나당 반복)**:
   a. **변경 범위 원칙**: 한 번에 한 논리적 slice만 구현하라. 파일 수를 맞추려고 구조를 비틀지 마라. 좋은 패키지 구조와 도메인 모델을 우선하되, 변경 범위는 유저가 리뷰 가능한 크기로 유지하라.
   a-1. **Code comment policy**:
      - 새 코드 또는 의미가 바뀐 코드에는 한국어 주석을 남겨라.
      - 주석은 파일을 처음 여는 사람이 역할을 바로 이해할 수 있게 쓴다.
      - 주석은 현재 workflow 단계가 아니라 코드의 현재 책임, 사용 위치, 동작 방식, 값의 의미를 설명한다.
      - 필요한 경우, 특히 처리 과정이 복잡하거나 유저와 논의해 정한 정책이라면 "어떻게 작동하는지"도 함께 적는다.
      - 다음에는 class/interface/file 수준 KDoc 또는 SQL 주석을 반드시 남긴다:
        - request/response DTO, command, result, read model
        - use case, service, port, adapter
        - migration에서 새로 추가되는 주요 table/column/constraint
        - 외부 시스템 필드와 내부 도메인 의미가 달라지는 값
        - soft delete, idempotency, unique constraint, bulk 처리 정책
      - public/protected 함수와 interface 함수에는 간략한 KDoc을 남긴다.
      - private 함수도 정책 판단, 검증, 변환, transaction 경계, 외부 시스템 의미, 복잡한 처리 과정을 담으면 간략한 KDoc을 남긴다.
      - 주석 예시는 다음 톤을 따른다:
        - "프로필 저장을 위해 외부에서 controller에 요청할 때 사용하는 DTO다."
        - "업종 마스터 저장을 위해 application service가 DB 저장 계층에 전달하는 값이다."
        - "DB에서 조회한 업종 마스터를 application service로 돌려줄 때 사용하는 read model이다."
        - "업종 마스터 목록을 bulk로 저장하거나 갱신한다."
        - "같은 업종-대분류 매핑이 중복 저장되지 않도록 categoryCodes 중복을 제거한다."
      - "M1/M2/M3에서", "나중에", "후속 slice에서", "테스트를 위해" 같은 workflow 단계 의존 주석을 코드에 남기지 않는다.
      - 단순 getter, 자명한 private helper, 반복되는 필드에는 기계적으로 주석을 달지 않는다.
      - 단, 값의 의미가 헷갈리는 필드에는 KDoc 또는 가까운 주석으로 설명한다.
      - 구현 완료 전 mate-conventions-check 단계에서 주석이 코드의 현재 동작과 어긋나지 않는지 확인한다.
   b. **헌법 체크**: 파일 작성 후 `mate-conventions-check` 스킬을 돌려라.
      - Entity: `@Setter`/`@Data` 없음, 양방향 매핑 없음 (`@ManyToOne` 단방향만)
      - Exception: `MateException` + `ErrorCode` 패턴 사용
   c. **컴파일/테스트**: 해당 조각과 관련된 테스트(`./gradlew test`)를 돌려라.
   d. **정밀 진단 (에러 발생 시)**:
      - 에러가 나면 절대 무지성으로 코드를 고치지 마라!
      - 즉시 `diagnose` 스킬을 활성화하여 [재현 -> 3가지 가설 설정 -> 계측(로그) -> 수정]의 과학적 절차를 밟아라. (최대 3회까지만 허용)
   e. **완료 기록**: 하나의 조각이 완료되면 `tasks/implement.md`의 해당 slice에 아래 내용을 반드시 기록하라.
      - `Status`
      - `Changed files`
      - `Behavior changed`
      - `Acceptance criteria result`
      - `Validation run`
      - 구현 agent는 테스트나 리뷰를 위한 안내를 작성하지 않는다.
      - 후속 workflow는 변경된 코드와 실제 상태를 기준으로 독립적으로 판단한다.
      - 파일 최상단의 `Handoff Summary`를 최신 상태로 갱신하라. summary에는 `Track`, `Implemented slices`, `Changed files`, `Behavior changed`, `Validation`, `Known gaps/risks`, `Next phase`만 짧게 남긴다.
   f. **Wiki Update Check**: slice 완료 후 아래를 판단하라.
      - Linear issue의 Implement 상태 또는 코멘트를 갱신해야 하는가?
      - 모든 구현 조각이 완료되면 Linear issue를 `In Progress + phase:test`로 넘긴다. Linear 도구를 사용할 수 없으면 최종 응답에 필요한 상태 업데이트를 명시한다.
      - backend/pipelines 공통 계약, 장기 설계 이유, 반복될 장애/혼동이 생겼는가?
      - 필요하면 `../mate-docs/docs/decisions`, `../mate-docs/docs/lessons`, domain/architecture 문서를 갱신하라.
      - 단순 명령 실행 결과나 Git diff로 충분한 내용은 기록하지 마라.
      - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Finish Gate를 확인하라.
   g. 유저에게 "다음 조각 진행할까?" 확인을 받아라.

7. **완료**:
   - 모든 조각이 완료되면 원시인 모드(`caveman`)를 끄고 정상 말투로 돌아와라.
   - "모든 수직적 구현이 완료되었습니다. 다음 workflow는 사용자가 선택한 뒤 독립적으로 판단합니다."라고 안내하라.
