---
description:
---

# Title: 테스트 생성

# Description: 구현된 코드에 대해 QA 관점에서 엣지 케이스를 분석하고 계층별로 테스트를 작성하는 프로세스

1. `.agents/bin/refresh-rules`를 실행하여 헌법 규칙을 읽어라.
2. 작업 시작 전 공통 preflight를 수행하라.
   - 공통 Linear/track/source-of-truth 판단은 `../mate-docs/docs/architecture/workflow-preflight-policy.md`를 따른다.
   - `../mate-docs/llms.md`는 목차로만 사용하고, 필요한 장기 문서 하나만 연다.
   - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Start Gate를 확인하라.
   - Linear issue, `implementation_plan.md`, 브랜치, `git status --short`, `git diff --stat`, `git diff --name-only`로 테스트 범위를 식별하라.
   - 현재 issue를 `In Progress`로 유지한다.
   - 승인된 도메인 규칙, ADR, API 계약, 인수 조건을 테스트 기대 결과의 기준으로 삼고 production code와 기존 테스트는 검증 대상으로 분석하라.
   - 변경 범위가 불명확하면 추측해서 테스트하지 말고 필요한 보완 정보를 먼저 요청하라.
3. 테스트 계획을 수립하라.
   - 프로덕션 코드를 분석한 후, `unit-testing-test-generate` 스킬을 활용하여 테스트 매트릭스를 먼저 제안하라.
   - 테스트 매트릭스 상세 기준은 `../mate-docs/docs/architecture/test-workflow-matrix-guide.md`를 따른다.
   - P0/P1 위험 또는 핵심 불변식은 해당 구현 가정을 검증할 반례·경계·오류 시나리오를 매트릭스에 포함하거나 제외 근거를 남겨라.
   - workflow 본문에는 검증 대상, 테스트 타입, 기존 검증, 부족한 부분, 실행 명령만 요약한다.
   - 유저에게 "이 시나리오대로 테스트를 작성할까요? 누락된 엣지 케이스가 있나요?"라고 묻고 승인을 받아라.
   - 매트릭스에 영문/숫자/하이픈으로 된 짧은 matrix label을 함께 제시한다.
4. 테스트 작성은 승인된 논리 그룹 단위로 진행하라.
   - `.agents/bin/workflow approve matrix <matrix-label>`을 기록하고 `.agents/bin/workflow guard edit <matrix-label>`을 통과한 뒤 테스트를 편집한다.
   - `caveman` 스킬을 활성화하여 수다를 줄이고 코드와 검증에 집중하라.
   - 관련 시나리오들을 하나의 논리 그룹으로 묶되, 계층이나 클래스가 다르면 분리한다.
   - 테스트를 작성하자마자 즉시 범위 제한 검증을 실행하라.
   - 실패 시 수정 전에 `test-workflow-matrix-guide.md`에 따라 production 결함, 테스트 결함, 계약 불명확, 환경 문제로 분류하라.
   - production 결함이면 테스트 기대값을 유지하고 결함을 보고하라. 테스트 결함일 때만 계약 근거를 설명한 뒤 테스트를 수정하라.
   - 커버리지 수치는 진단 신호로 사용한다. 수치만 맞추기 위한 production 변경, 의미 없는 테스트, 광범위한 제외 설정은 제안하지 않는다.
   - `diagnose` 스킬의 재현 -> 가설 설정 -> 계측 절차는 최대 3회까지만 허용한다.
   - 성공 시 변경 파일, 추가/변경된 테스트, 검증 결과, 남은 공백을 유저에게 짧게 보고하라.
   - Wiki Update Check를 수행하라. 반복될 테스트 전략, flaky 회피 원칙, repo 간 계약 검증 방식이 생겼다면 `../mate-docs/docs/lessons` 또는 architecture 문서에 남겨라.
   - 단순 테스트 실행 로그는 기록하지 마라.
   - 다음 테스트 조각 진행 여부를 유저에게 확인하라.
5. 모든 테스트 조각이 완료되면 `caveman` 모드를 끄고 정상 말투로 돌아와라.
6. 전체 테스트가 통과했음을 알리고, "테스트 작성이 완료되었습니다. `/review`로 코드 리뷰를 진행하거나 `/inspect`로 최종 점검을 하세요."라고 안내하라.
