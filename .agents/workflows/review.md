---
description:
---

# Title: 코드 및 테스트 리뷰

# Description: 커밋 전 아키텍트, 보안전문가, QA 페르소나를 활용하여 코드와 테스트 품질을 심층 리뷰하고 리팩터링을 제안하는 프로세스

1. `.agents/bin/refresh-rules`를 실행하여 헌법 규칙을 읽어라.
2. 작업 시작 전 공통 preflight를 수행하라.
   - 공통 Linear/track/source-of-truth 판단은 `../mate-docs/docs/architecture/workflow-preflight-policy.md`를 따른다.
   - `../mate-docs/llms.md`는 목차로만 사용하고, 필요한 장기 문서 하나만 연다.
   - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Start Gate를 확인하라.
   - Linear issue, `implementation_plan.md`, 브랜치, `git status --short`, `git diff --stat`, `git diff --name-only`로 리뷰 범위를 식별하라.
   - 리뷰를 시작할 때 현재 issue를 `In Review`로 맞춘다.
   - 실제 코드, 테스트, migration, 설정, 문서 계약을 기준으로 findings를 판단하라.
3. 이번 작업에서 변경된 모든 파일을 나열하라.
4. 1차 리뷰: `code-review-ai-ai-review` 스킬을 활성화해 아키텍처, 레이어 의존성, 성능, N+1, O(n^2) 이상 반복, 메모리 누수 가능성을 점검하라.
5. 2차 리뷰: `security-auditor` 스킬을 활성화해 인증/인가 우회, 민감 정보 노출, SQL/NoSQL Injection, 예외 메시지 정보 유출을 점검하라.
6. 3차 리뷰: `qa-test-reviewer` 스킬을 활성화해 테스트 품질, BVA/EP 누락, 의미 없는 assert, 잘못된 mocking 전략을 점검하라.
   - 테스트 기대값이 승인된 계약보다 현재 production 동작에 맞춰 약화되지 않았는지 확인하라.
   - P0/P1 위험 또는 핵심 불변식의 반례·경계·오류 시나리오가 누락되지 않았고 실제 위험 분기를 검증하는지 확인하라.
   - 회귀 테스트 삭제, assertion 완화, 과도한 mock, skip/disable 추가에 계약 근거가 있는지 확인하라.
   - 커버리지 수치를 위해 production 구조나 JaCoCo 제외 범위를 왜곡하지 않았는지 확인하라.
7. 리팩터링 제안 및 적용:
   - 발견된 문제나 코드 냄새가 있으면 심각도 순서로 제시하라.
   - 필요하면 `code-refactoring-refactor-clean` 스킬로 개선안을 제안하라.
   - 제안한 코드가 Mate Conventions를 위반하지 않는지 교차 검증하라.
   - 제안 내용을 유저에게 보여주고 "수정 코드를 적용할까요?"라고 물어 승인을 받아라.
   - 승인 전에는 review-driven edit을 하지 마라.
   - 승인 후 finding을 나타내는 짧은 label을 정하고 `.agents/bin/workflow approve review-fixes <finding-label>`과 `.agents/bin/workflow guard edit <finding-label>`을 통과한 뒤 최소 범위로 수정하라.
   - 수정 후 필요한 범위 제한 검증을 실행하고 결과를 보고하라.
8. Wiki Update Check를 수행하라.
   - 예외적 실패나 다음 단계에서 반드시 알아야 할 내용이 있을 때만 Linear에 짧은 코멘트를 남겨라.
   - 같은 리뷰 지적이 반복될 가능성이 있으면 `../mate-docs/docs/lessons`에 방지 원칙으로 남겨라.
   - 장기 아키텍처 결정이 바뀌었으면 `../mate-docs/docs/decisions` 또는 architecture 문서를 갱신하라.
   - 단순 finding 목록 전체를 wiki에 복사하지 마라.
9. 위반 항목이나 수정할 사항이 없으면 "코드 리뷰를 통과했습니다. `/inspect` 워크플로우로 품질 게이트(QC)를 진행할 수 있습니다."라고 안내하라.
