---
description: 
---

# Title: 테스트 생성 (QA & Vertical Slicing)

# Description: 구현된 코드에 대해 QA 관점에서 엣지 케이스를 분석하고 계층별로 테스트를 작성하는 프로세스

1. `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`를 실행하여 헌법 규칙을 읽어라. (테스트 관련 Gotchas 및 제약사항 숙지)

2. **Upstream context preflight (필수)**:
   - 공통 Linear/track/source-of-truth 판단은 `../mate-docs/docs/architecture/workflow-preflight-policy.md`를 따른다.
   - `../mate-docs/llms.md`는 목차로만 사용하고, 필요한 장기 문서 하나만 연다.
   - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Start Gate를 확인하라.
   - `tasks/implement.md`의 `Handoff Summary`와 `git diff --name-only`로 구현 범위를 먼저 확인하라. detail 섹션은 summary가 없거나 충돌하거나 부족할 때만 연다.
   - 구현자가 남긴 완료 기록을 테스트 설계의 정답으로 간주하지 마라.
   - 변경된 production 코드, 기존 테스트, 도메인 규칙, 실패 가능성을 독립적으로 분석해서 테스트 매트릭스를 작성하라.
   - 구현 완료 기록이 없거나 불충분하면 테스트를 추측해서 작성하지 말고, 필요한 보완 정보를 먼저 요청하라.
   - 테스트 매트릭스에는 어떤 implementation slice를 검증하는지 명시하라.
   - 새 `tasks/test.md`를 만들 때 최상단에 `Handoff Summary` 섹션을 포함하라.

3. **테스트 계획 수립 (QA 모드)**:
   - 프로덕션 코드를 분석한 후, `unit-testing-test-generate` 스킬을 활용하여 유저에게 **테스트 매트릭스(테스트할 시나리오 목록)**를 먼저 제안하라.
   - 테스트 매트릭스 상세 기준은 `../mate-docs/docs/architecture/test-workflow-matrix-guide.md`를 따른다.
   - workflow 본문에는 검증 대상, 테스트 타입, 기존 검증, 부족한 부분, 실행 명령만 요약한다.
   - 유저에게 "이 시나리오대로 테스트를 작성할까요? 누락된 엣지 케이스가 있나요?"라고 묻고 승인을 받아라.

4. **작업 분할 (Logical Vertical Slicing)**:
   - `agile-task-slicer` 스킬을 활성화하여 승인된 `implementation_plan.md`의 테스트 매트릭스를 `tasks/test.md`로 변환하라.
   - 단일 테스트 메서드 단위로 너무 잘게 쪼개지 말고, "5xx 에러 검증", "4xx 에러 검증" 등 **관련된 시나리오들을 하나의 논리적 그룹(Slice)으로 묶어라.** (단, 계층이나 클래스가 다르면 반드시 분리할 것)
   - 승인된 매트릭스의 단위/통합 테스트 구분과 레이어 구분을 `tasks/test.md` slice에도 보존하라.

5. **원시인 모드 켜기**:
   - `caveman` 스킬을 활성화하여 수다를 떨지 않고 건조하게 코드만 작성하라.

6. **논리적 그룹 단위 작성 루프 (조각 하나당 반복)**:
   - `spring-test-implementer` 스킬을 활성화하여 `tasks/test.md`의 현재 `[/]` 항목(논리적 시나리오 그룹)에 대한 테스트 코드를 작성하라.
   - 테스트를 작성하자마자 즉시 `./gradlew test --tests *ClassName*`을 실행하여 그룹 내 테스트들을 검증하라.
   - 실패 시 즉시 `diagnose` 스킬을 활성화하여 [재현 -> 가설 설정 -> 계측 -> 수정]을 진행하라 (최대 3회).
   - 성공 시 Wiki Update Check를 수행하라.
     - Linear issue의 Test 상태 또는 코멘트를 갱신해야 하는지 확인하라.
     - 테스트가 완료되면 Linear issue는 `In Progress`로 유지하고, `tasks/test.md` Handoff Summary와 최종 응답에 `Next phase: review`를 명시한다.
     - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Finish Gate를 확인하라.
     - 반복될 테스트 전략, flaky 회피 원칙, repo 간 계약 검증 방식이 생겼다면 `../mate-docs/docs/lessons` 또는 architecture 문서에 남겨라.
   - 단순 테스트 실행 로그는 기록하지 마라.
   - 테스트 조각 완료 시 `tasks/test.md` 최상단의 `Handoff Summary`를 최신 상태로 갱신하라. summary에는 `Track`, `Test scope`, `Tests added/changed`, `Validation`, `Failures/blocked`, `Remaining gaps`, `Next phase`만 짧게 남긴다.
   - 성공 시 유저에게 결과를 보고한 뒤 다음 그룹으로 진행할지 물어라.

7. **완료**:
   - 모든 테스트 조각이 완료되면 `caveman` 모드를 끄고 정상 말투로 돌아와라.
   - 전체 테스트(`./gradlew test`)가 통과했음을 알리고, "테스트 작성이 완료되었습니다. `/review`로 코드 리뷰를 진행하거나 `/inspect`로 최종 점검을 하세요."라고 안내하라.
