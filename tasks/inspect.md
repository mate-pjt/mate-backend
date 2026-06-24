# Backend 최종 점검 작업표

status: active
track: source-payload-normalization

이 문서는 `mate-backend` inspect workflow가 관리한다.

## 사용 원칙

- 커밋 전 QC 기준과 현재 점검 대기 항목을 확인한다.
- inspect 실행 결과는 이 파일에 누적하지 않고 final response로 보고한다.
- QC gate 실패 시 diagnose workflow로 넘긴다.
- 커밋 메시지는 사용자 승인 전에는 실행하지 않는다.
- inspect workflow는 이 파일을 수정하지 않는다. track rollover가 필요하면 inspect 시작 전에 workflow lifecycle preflight로 현재 track의 빈 점검표를 준비한다.

## 현재 점검 대기

- `source-payload-normalization` track 최종 QC
- workboard/task 문서 정합성 확인
- 미해결 P0/P1 review finding 확인
- Gradle QC gates:
  - `./gradlew clean build -x test`
  - `./gradlew test`
  - `./gradlew jacocoTestCoverageVerification`
- Conventional Commit 메시지 제안
