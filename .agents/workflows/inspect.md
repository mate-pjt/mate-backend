---
description: 
---

# Title: 품질 검사 (QC) 및 자동 커밋

# Description: PR 또는 커밋 전 CI 관점의 최종 무결성 검사를 수행하고 사용자 승인 후 commit/push/PR 준비를 담당하는 프로세스

1. **Upstream context preflight (필수)**:
   - 최종 점검 전에 아래 문서를 반드시 읽어라.
     - Linear issue/project track
     - `../mate-docs/llms.md`
     - `../mate-docs/docs/architecture/agent-eval-checks.md`
     - `implementation_plan.md`
     - `tasks/implement.md`의 track metadata와 `Handoff Summary`
     - `tasks/test.md`의 track metadata와 `Handoff Summary`
     - `tasks/review.md`의 track metadata와 `Handoff Summary`
     - `tasks/inspect.md`
   - inspect는 구현/테스트/리뷰 task 문서 전체를 먼저 읽지 않는다. 세 문서의 `Handoff Summary`, `git diff --name-only`, 필수 검증 결과만으로 QC 시작 여부를 판단하고, summary가 누락/충돌/불충분할 때만 detail 섹션을 연다.
   - 사용자가 Linear issue를 직접 지정하지 않았다면 `현재 브랜치 MAT key` -> `current-focus + repo:mate-backend` -> `git diff와 같은 active_track의 repo:mate-backend issue` 순서로 QC 대상 후보를 식별하라.
   - PR을 만들 때는 완료되는 child issue만 `Fixes MAT-xx`로 연결하고, parent issue는 `Refs MAT-yy`로만 연결하라.
   - parent issue 완료 여부는 자동 판단하지 말고, 모든 child 완료와 Done Criteria를 확인한 뒤 유저 승인으로 처리하라.
   - Linear issue의 Implement/Test/Review/Inspect 상태와 task 문서 상태가 맞는지 확인하라.
   - Linear issue와 task 문서가 충돌하면 QC를 시작하지 말고 context mismatch로 보고하라.
   - 구현 완료 상태, 테스트 완료 상태, 리뷰 finding의 미해결 여부를 확인하라.
   - `implementation_plan.md`의 `active_track`과 모든 task 문서의 `track`이 같은지 확인하라.
   - track이 하나라도 다르면 오래된 작업 문서가 섞인 상태이므로 QC를 시작하지 말고 해당 workflow에서 lifecycle preflight를 먼저 수행하도록 보고하라.
   - 미해결 P0/P1 리뷰 finding이나 실행되지 않은 필수 테스트가 있으면 QC gate 전에 멈추고 유저에게 보고하라.
   - 작업 시작 시 Linear issue가 `phase:inspect`인지 확인하고, 맞다면 `In Review + phase:inspect`로 맞춘다. 맞지 않으면 먼저 context mismatch를 보고한다.
   - Agent Eval Checks의 Start Gate와 Finish Gate를 최종 확인하고 누락 항목이 있으면 QC gate 전에 보고하라.

2. **무결성 게이트 1: 빌드 검증**
   - `./gradlew clean build -x test`를 실행하라.
   - 컴파일 자체가 실패하면 즉시 중단하고 `diagnose` 스킬을 사용하여 원인을 분석하고 해결책을 제시하라.

3. **무결성 게이트 2: 테스트 및 아키텍처(ArchUnit) 검증**
   - `./gradlew test`를 실행하라.
   - 이 단계에서 우리가 작성한 `ArchitectureTest`가 실행되어 헌법(계층 의존성, Entity @Setter 금지 등) 위반 여부가 물리적으로 검증된다.
   - 단 하나라도 실패하는 테스트가 있다면 중단하고, `diagnose` 스킬을 사용하여 실패 원인(특히 ArchUnit 위반 사항)을 분석하고 유저에게 수정안을 제시하라.

4. **무결성 게이트 3: 커버리지 검증 (Jacoco)**
   - `./gradlew jacocoTestCoverageVerification`을 실행하라.
   - 라인 커버리지가 80% 미만이라서 빌드가 실패한다면 즉시 중단하고, `diagnose` 스킬을 사용하여 커버리지가 부족한 파일을 찾아내고 어떤 테스트 코드가 추가되어야 하는지 구체적으로 제안하라.

5. **최종 통과 및 커밋/PR 준비**
   - 위 3개의 게이트를 모두 통과했다면, 이번 작업에서 변경된 파일(`git diff --cached` 또는 `git diff`)을 추출하라.
   - `git-commit-formatter` 스킬을 활성화하여 변경 사항을 분석하고 완벽한 Conventional Commits 메시지를 생성하라.
   - PR을 생성하는 경우 제목에는 Linear issue key를 포함하고, 본문에는 완료되는 child issue를 `Fixes MAT-xx`로, 관련 parent issue를 `Refs MAT-yy`로 연결하라.
   - 유저에게 다음과 같이 안내하라:
     "QC 파이프라인(빌드, 테스트, 아키텍처, 커버리지)을 통과했습니다. 제안 커밋 메시지는 다음과 같습니다. 승인해주시면 commit/push/PR 생성을 진행하겠습니다."

6. **보고 원칙**
   - inspect workflow는 코드와 작업 문서를 수정하지 않는다.
   - 최종 QC 결과, 변경 요약, 남은 위험, 커밋 메시지 제안은 final response로 보고한다.
   - 사용자 승인 전에는 `git add`, `git commit`, `git push`, PR 생성을 실행하지 않는다.
   - 사용자 승인 후에만 commit/push/PR 생성과 Linear issue PR 링크 업데이트를 수행한다.
   - `tasks/inspect.md`는 실행 로그를 누적하는 파일이 아니라, 커밋 전 점검 기준과 현재 점검 대기 항목을 확인하는 preflight 문서로만 사용한다.
   - inspect는 track rollover를 수행하지 않는다. task 문서의 초기화는 implement/test/review workflow가 각자 담당한다.
   - Wiki Update Check를 검증하라. 필요한 Linear 상태 업데이트 또는 `../mate-docs/docs` 업데이트가 누락됐으면 파일을 직접 수정하지 말고 final response에 누락 항목으로 보고한다.
   - QC 통과 후 Linear issue를 `In Review + phase:pr`로 넘긴다. PR merge 이후에만 Done 전환을 제안한다.
   - inspect workflow는 PR 완료 후 task 파일을 자동 초기화하지 않는다. 다음 track 시작 시 각 workflow의 lifecycle preflight가 자기 task 파일만 정리한다.
