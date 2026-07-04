---
description: 
---

# Title: 코드 및 테스트 리뷰 (AI-Assisted Expert Review)

# Description: 커밋 전 아키텍트, 보안전문가, QA 페르소나를 활용하여 코드와 테스트 품질을 심층 리뷰하고 리팩토링을 제안하는 프로세스

1. `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`를 실행하여 헌법 규칙을 읽어라.

2. **Upstream context preflight (필수)**:
   - 공통 Linear/track/source-of-truth 판단은 `../mate-docs/docs/architecture/workflow-preflight-policy.md`를 따른다.
   - `../mate-docs/llms.md`는 목차로만 사용하고, 필요한 장기 문서 하나만 연다.
   - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Start Gate를 확인하라.
   - `tasks/implement.md`, `tasks/test.md`의 `Handoff Summary`와 `git diff --name-only`로 리뷰 범위를 먼저 확인하라. detail 섹션은 summary가 없거나 충돌하거나 부족할 때만 연다.
   - 구현자가 남긴 완료 기록을 리뷰 관점이나 안전성 판단의 정답으로 간주하지 마라.
   - 후보 issue와 task 문서는 범위 힌트일 뿐이다. findings는 반드시 실제 코드, 테스트, migration, 설정, git diff를 기준으로 판단하라.
   - 변경된 production 코드, 테스트 코드, 설정, DB migration, 문서 계약을 독립적으로 분석해서 리뷰 범위를 결정하라.
   - 새 `tasks/review.md`를 만들 때 최상단에 `Handoff Summary` 섹션을 포함하라.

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
     - 미해결 P0/P1이 없으면 Linear issue를 `In Review`로 맞추고, `tasks/review.md` Handoff Summary와 최종 응답에 `Next phase: inspect`를 명시한다.
     - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Finish Gate를 확인하라.
     - 같은 리뷰 지적이 반복될 가능성이 있으면 `../mate-docs/docs/lessons`에 방지 원칙으로 남겨라.
     - 장기 아키텍처 결정이 바뀌었으면 `../mate-docs/docs/decisions` 또는 architecture 문서를 갱신하라.
     - 단순 finding 목록 전체를 wiki에 복사하지 마라.

8. **완료**:
   - 위반 항목이나 수정할 사항이 없으면 "완벽합니다! 코드 리뷰를 통과했습니다. `/inspect` 워크플로우로 품질 게이트(QC)를 통과한 후 커밋하세요."라고 안내하라.
