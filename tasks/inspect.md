# Backend 최종 점검 작업표

status: active
track: bid-notice-query-api

이 문서는 `mate-backend` inspect workflow가 관리한다.

## 사용 원칙

- 커밋 전 QC 기준과 현재 점검 대기 항목을 확인한다.
- inspect 실행 결과는 이 파일에 누적하지 않고 final response로 보고한다.
- QC gate 실패 시 diagnose workflow로 넘긴다.
- 커밋 메시지는 사용자 승인 전에는 실행하지 않는다.
- inspect workflow는 이 파일을 수정하지 않는다. track rollover가 필요하면 inspect 시작 전에 workflow lifecycle preflight로 현재 track의 빈 점검표를 준비한다.

## 현재 점검 대상

- `bid-notice-query-api` track Q4
- Q4: API 문서와 E2E 확인 handoff
- Workflow contract update: implement/test/review workflow가 구현 handoff에 의존하지 않고 실제 코드와 git diff를 독립적으로 판단하도록 조정

## 현재 점검 대기

- Linear/task/git 상태 정합성 확인
- Q4 구현, 테스트, 리뷰 완료 상태 확인
- workflow launcher와 AGENTS/workflow 문서 변경 확인
- 미해결 P0/P1 review finding 확인
- Gradle QC gates:
  - `./gradlew clean build -x test`
  - `./gradlew test`
  - `./gradlew jacocoTestCoverageVerification`
- Conventional Commit 메시지 제안
