---
description: 
---

# Title: 품질 검사 (QC) 및 자동 커밋

# Description: PR 또는 커밋 전 CI 관점의 최종 무결성 검사를 100% 자동화된 방식으로 수행하는 프로세스

1. **Upstream context preflight (필수)**:
   - 최종 점검 전에 아래 문서를 반드시 읽어라.
     - `../mate-docs/llms.md`
     - `../mate-docs/workboard/{active_track}.md` (존재할 때)
     - `implementation_plan.md`
     - `tasks/implement.md`
     - `tasks/test.md`
     - `tasks/review.md`
     - `tasks/inspect.md`
   - workboard의 Implement/Test/Review/Inspect 상태와 task 문서 상태가 맞는지 확인하라.
   - workboard와 task 문서가 충돌하면 QC를 시작하지 말고 context mismatch로 보고하라.
   - 구현 완료 상태, 테스트 완료 상태, 리뷰 finding의 미해결 여부를 확인하라.
   - `implementation_plan.md`의 `active_track`과 모든 task 문서의 `track`이 같은지 확인하라.
   - track이 하나라도 다르면 오래된 작업 문서가 섞인 상태이므로 QC를 시작하지 말고 해당 workflow에서 lifecycle preflight를 먼저 수행하도록 보고하라.
   - 미해결 P0/P1 리뷰 finding이나 실행되지 않은 필수 테스트가 있으면 QC gate 전에 멈추고 유저에게 보고하라.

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

5. **최종 통과 및 커밋 메시지 작성**
   - 위 3개의 게이트를 모두 통과했다면, 이번 작업에서 변경된 파일(`git diff --cached` 또는 `git diff`)을 추출하라.
   - `git-commit-formatter` 스킬을 활성화하여 변경 사항을 분석하고 완벽한 Conventional Commits 메시지를 생성하라.
   - 유저에게 다음과 같이 안내하라:
     "QC 파이프라인(빌드, 테스트, 아키텍처, 커버리지)을 완벽하게 통과했습니다! `git-commit-formatter`가 제안하는 커밋 메시지는 다음과 같습니다. 이대로 커밋할까요?"

6. **보고 원칙**
   - inspect workflow는 코드와 작업 문서를 수정하지 않는다.
   - 최종 QC 결과, 변경 요약, 남은 위험, 커밋 메시지 제안은 final response로 보고한다.
   - `tasks/inspect.md`는 실행 로그를 누적하는 파일이 아니라, 커밋 전 점검 기준과 현재 점검 대기 항목을 확인하는 preflight 문서로만 사용한다.
   - inspect는 track rollover를 수행하지 않는다. task 문서의 초기화는 implement/test/review workflow가 각자 담당한다.
   - Wiki Update Check를 검증하라. 필요한 `../mate-docs/workboard` 또는 `../mate-docs/docs` 업데이트가 누락됐으면 파일을 직접 수정하지 말고 final response에 누락 항목으로 보고한다.
