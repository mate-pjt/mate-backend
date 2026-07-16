---
description:
---

# Title: 품질 검사 (QC) 및 자동 커밋

# Description: PR 또는 커밋 전 CI 관점의 최종 무결성 검사를 수행하고 사용자 승인 후 commit/push/PR 준비를 담당하는 프로세스

1. `.agents/bin/refresh-rules`를 한 번 실행한 뒤 공통 preflight를 수행하라.
   - 공통 Linear/track/source-of-truth 판단은 `../mate-docs/docs/architecture/workflow-preflight-policy.md`를 따른다.
   - `../mate-docs/llms.md`는 목차로만 사용하고, 필요한 장기 문서 하나만 연다.
   - Linear issue, `implementation_plan.md`, 브랜치, `git status --short`, `git diff --stat`, `git diff --name-only`, 필수 검증 결과로 QC 범위를 식별하라.
   - 현재 issue를 `In Review`로 맞춘다.
   - PR을 만들 때는 완료되는 child issue만 `Fixes MAT-xx`로 연결하고, parent issue는 `Refs MAT-yy`로만 연결하라.
   - parent issue 완료 여부는 자동 판단하지 말고, 모든 child 완료와 Done Criteria를 확인한 뒤 유저 승인으로 처리하라.
   - 미해결 P0/P1 리뷰 finding이나 실행되지 않은 필수 테스트가 있으면 QC gate 전에 멈추고 유저에게 보고하라.
   - 테스트 기대값·삭제·skip/disable 또는 커버리지 제외 설정이 바뀌었다면 승인된 계약과 변경 근거가 확인됐는지 점검하라.
   - review에서 핵심 불변식의 반례·경계·오류 시나리오와 실제 위험 분기 검증 여부를 확인했는지 점검하라.
   - Agent Eval Checks의 Start Gate와 Finish Gate를 최종 확인하고 누락 항목이 있으면 QC gate 전에 보고하라.
2. `mate-api` 디렉터리에서 무결성 게이트 1인 `./gradlew clean build -x test`를 실행하라.
   - 컴파일 자체가 실패하면 즉시 중단하고 `diagnose` 스킬로 원인을 분석하고 해결책을 제시하라.
3. 같은 디렉터리에서 무결성 게이트 2인 `./gradlew test`를 실행하라.
   - 테스트가 하나라도 실패하면 즉시 중단하고 `diagnose` 스킬로 실패 원인을 분석하고 수정안을 제시하라.
4. 같은 디렉터리에서 무결성 게이트 3인 `./gradlew jacocoTestCoverageVerification`을 실행하라.
   - 커버리지 기준 때문에 실패하면 실제 검증 공백인지 먼저 판단하고, 의미 있는 테스트 후보 또는 최소 범위 제외 근거를 제안하라. 수치만 맞추는 변경은 QC 통과로 인정하지 않는다.
5. 최종 통과 및 커밋/PR 준비:
   - 위 게이트를 모두 통과했다면 이번 작업에서 변경된 파일을 추출하라.
   - `git-commit-formatter` 스킬을 활성화하여 Conventional Commits 메시지를 생성하라.
   - PR을 생성하는 경우 제목에는 Linear issue key를 포함하고, 본문에는 완료되는 child issue를 `Fixes MAT-xx`로, 관련 parent issue를 `Refs MAT-yy`로 연결하라.
   - 유저에게 "QC 파이프라인을 통과했습니다. 제안 커밋 메시지는 다음과 같습니다. 승인해주시면 commit/push/PR 생성을 진행하겠습니다."라고 안내하라.
6. 보고 원칙:
   - inspect workflow는 QC/PR 준비 중에는 코드와 작업 문서를 수정하지 않는다.
   - 최종 QC 결과, 변경 요약, 남은 위험, 커밋 메시지 제안은 final response로 보고한다.
   - 사용자 승인 전에는 `git add`, `git commit`, `git push`, PR 생성을 실행하지 않는다.
   - 사용자 승인 후 작업을 나타내는 짧은 label로 `.agents/bin/workflow approve commit <label>`과 `.agents/bin/workflow guard commit <label>`을 통과한 뒤에만 commit/push/PR 생성과 Linear issue PR 링크 업데이트를 수행한다.
   - Wiki Update Check를 검증하라. 필요한 Linear 상태 업데이트 또는 `../mate-docs/docs` 업데이트가 누락됐으면 파일을 직접 수정하지 말고 final response에 누락 항목으로 보고한다.
   - QC 통과 후 PR이 생성되면 Linear issue를 `Ready to Merge`로 바꾼다. 사용자가 merge 완료를 확인하면 `Done`으로 바꾼다.
