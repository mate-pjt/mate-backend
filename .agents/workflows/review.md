---
description: 
---

# Title: 코드 및 테스트 리뷰 (AI-Assisted Expert Review)

# Description: 커밋 전 아키텍트, 보안전문가, QA 페르소나를 활용하여 코드와 테스트 품질을 심층 리뷰하고 리팩토링을 제안하는 프로세스

1. `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`를 실행하여 헌법 규칙을 읽어라.

2. **Upstream context preflight (필수)**:
   - 리뷰 전에 아래 문서를 반드시 읽어라.
     - Linear issue/project track
     - `../mate-docs/llms.md`
     - `implementation_plan.md`
     - `tasks/implement.md`의 track metadata와 `Handoff Summary`
     - `tasks/test.md`의 track metadata와 `Handoff Summary`
     - `tasks/review.md`
   - `tasks/implement.md`와 `tasks/test.md` 전체를 먼저 읽지 마라. 각 `Handoff Summary`와 `git diff --name-only`를 비교하고, 누락/충돌/불충분한 경우에만 필요한 detail 섹션을 열어라.
   - 사용자가 Linear issue를 직접 지정하지 않았다면 `현재 브랜치 MAT key` -> `current-focus + repo:mate-backend` -> `git diff와 같은 active_track의 repo:mate-backend issue` 순서로 리뷰 대상 후보를 식별하라.
   - 후보 issue는 리뷰 범위를 좁히는 힌트일 뿐이다. findings는 반드시 실제 코드, 테스트, migration, 설정, git diff를 기준으로 판단하라.
   - 후보가 여러 개면 변경 파일과 issue의 연결 근거를 보고하고, 리뷰 시작 전에 대상 issue 확인을 받아라.
   - Linear issue에서 Implement/Test 상태를 확인하고 리뷰 범위 후보를 확인하되, 리뷰 findings는 반드시 실제 코드, 테스트, git diff를 직접 분석해서 도출하라.
   - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Start Gate를 확인하라.
   - Linear issue, task 문서, 실제 git diff가 서로 다른 진행 상태를 말하면 리뷰 findings 전에 context mismatch로 보고하라.
   - 작업 시작 시 Linear issue가 `phase:review`인지 확인하고, 맞다면 `In Progress + phase:review`로 맞춘다. 맞지 않으면 먼저 context mismatch를 보고한다.
   - `tasks/implement.md`에서 완료된 구현 slice의 `Changed files`, `Behavior changed`, `Acceptance criteria result`, `Validation run`은 범위 확인과 문맥 정합성 검사용으로만 확인하라.
   - 구현자가 남긴 완료 기록을 리뷰 관점이나 안전성 판단의 정답으로 간주하지 마라.
   - `tasks/test.md`에서 해당 구현 slice에 대해 실제로 작성/실행된 테스트와 남은 테스트 공백을 확인하라.
   - `git status`, `git diff --name-only`, 필요하면 `git diff`로 실제 변경 범위를 확인하라.
   - 변경된 production 코드, 테스트 코드, 설정, DB migration, 문서 계약을 독립적으로 분석해서 리뷰 범위를 결정하라.
   - 구현 작업표, 테스트 작업표, 실제 diff가 서로 맞지 않으면 리뷰 findings 전에 "context mismatch"로 먼저 보고하라.
   - `implementation_plan.md`, `tasks/implement.md`, `tasks/test.md`의 track이 모두 같은지 확인하라. 다르면 현재 track의 구현/테스트 완료 기록이 준비되지 않은 것이므로 중단하라.
   - `tasks/review.md`의 track만 다르고 이전 review finding이 모두 해결·커밋됐다면 `tasks/review.md`만 현재 track의 빈 작업표로 교체하라.
   - 새 `tasks/review.md`를 만들 때 최상단에 `Handoff Summary` 섹션을 포함하라.
   - 이전 track에 미해결 finding이나 uncommitted review fix가 있으면 기존 내용을 보존하고 blocker를 보고하라.
   - 같은 track이면 해결된 finding도 현재 큰 작업 범위가 끝날 때까지 유지하고 archive 파일은 만들지 마라.

3. 이번 작업에서 변경된 모든 파일을 나열하라 (`git diff --name-only`).

4. **1차 리뷰 (아키텍처 & 성능 딥 다이브)**:
   - `code-review-ai-ai-review` 스킬을 활성화하라.
   - 단순한 오타 검사가 아닌, 레이어 의존성 역전, N+1 쿼리 발생 가능성, O(n^2) 이상의 비효율적 반복문, 메모리 누수 가능성을 전문가 시각에서 낱낱이 파헤쳐라.

5. **2차 리뷰 (보안 감사)**:
   - `security-auditor` 스킬을 활성화하라.
   - 인증/인가 우회 가능성, 민감 정보(비밀번호, 토큰) 하드코딩 여부, SQL/NoSQL Injection 위험, 예외 메시지를 통한 정보 유출 가능성을 엄격하게 점검하라.

6. **3차 리뷰 (QA 관점의 테스트 품질 평가)**:
   - `qa-test-reviewer` 스킬을 활성화하여 작성된 테스트 코드를 집중적으로 리뷰하라.
   - BVA(경계값 분석), EP(동등 분할) 누락, 의미 없는 가짜 Assert문, 잘못된 Mocking 전략 등을 매섭게 적발하라.

7. **리팩토링 제안 및 적용**:
   - 위 리뷰에서 발견된 문제점이나 냄새나는 코드(Code Smell)가 있다면, 지적만 하고 끝내지 마라.
   - `code-refactoring-refactor-clean` 스킬을 활성화하여 SOLID 원칙에 입각한 **개선된 코드 스니펫을 제안**하라.
   - 제안한 코드가 기존 헌법(Mate Conventions)을 위반하지 않는지 교차 검증하라.
   - 리뷰 findings와 후속 수정 상태는 `tasks/review.md`에 기록하라.
   - 리뷰가 끝날 때 `tasks/review.md` 최상단의 `Handoff Summary`를 최신 상태로 갱신하라. summary에는 `Track`, `Review scope`, `Findings summary`, `Fixes applied`, `Remaining risks`, `Validation reviewed`, `Next phase`만 짧게 남긴다.
   - 제안 내용을 유저에게 보여주고 "수정 코드를 적용할까요?"라고 물어 승인을 받아라.
   - Wiki Update Check를 수행하라.
     - Linear issue의 Review 상태 또는 코멘트를 갱신해야 하는지 확인하라.
     - 미해결 P0/P1이 없으면 Linear issue를 `In Review + phase:inspect`로 넘긴다. Linear 도구를 사용할 수 없으면 최종 응답에 필요한 상태 업데이트를 명시한다.
     - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Finish Gate를 확인하라.
     - 같은 리뷰 지적이 반복될 가능성이 있으면 `../mate-docs/docs/lessons`에 방지 원칙으로 남겨라.
     - 장기 아키텍처 결정이 바뀌었으면 `../mate-docs/docs/decisions` 또는 architecture 문서를 갱신하라.
     - 단순 finding 목록 전체를 wiki에 복사하지 마라.

8. **완료**:
   - 위반 항목이나 수정할 사항이 없으면 "완벽합니다! 코드 리뷰를 통과했습니다. `/inspect` 워크플로우로 품질 게이트(QC)를 통과한 후 커밋하세요."라고 안내하라.
