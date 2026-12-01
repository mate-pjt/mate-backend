---
description: Independent backend PR-slice test workflow
---

# 테스트

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. Linear child, plan, actual diff, existing tests, 승인된 계약을 독립적으로 읽고 `In Progress`를 유지한다.
3. `unit-testing-test-generate`로 `done_when`과 `risk_checks`를 기준으로 PR-slice test matrix를 제안한다.
   - 도메인 불변식과 경계값
   - DB constraint, transaction, 동시성
   - HTTP 계약과 권한
   - 외부 API retry·재처리·멱등성
   - 데이터 보존과 조용한 실패
4. 각 P0/P1 위험에 반례, 경계, 오류 시나리오를 연결하고 matrix label과 focused command를 제시한다.
5. 승인된 범위 안의 matrix는 만두가 판단하고 위임 근거를 기록한 뒤 `.agents/bin/workflow approve matrix <label>`과 `guard edit <label>`을 실행한다.
6. `spring-test-implementer`로 승인된 논리 그룹별 테스트를 가장 좁은 유효 경계에 작성하고 해당 class, package, tag 범위의 command를 즉시 실행한다.
   - Backend Gradle command는 `.agents/bin/gradle-safe`로 실행한다.
   - lock이 사용 중이면 새 Gradle JVM을 시작하지 않고 기존 실행이 끝날 때까지 기다린다.
   - 각 논리 그룹 완료 후 `qa-test-reviewer`로 assertion 강도, 실제 경계, mock 현실성, false confidence를 검산하고 발견된 테스트 결함을 수정한다.
7. 실패는 `diagnose`와 `error-recovery`로 production 결함, 테스트 결함, 계약 불명확, 환경 문제를 분류하고 계약에 맞는 다음 행동을 수행한다.
8. 승인된 matrix 결과, production finding, 위험별 evidence, inspect focused QC command, 남은 공백을 보고한다.
9. Linear는 `In Progress`를 유지한다.

## 승인 기록

승인 주체와 CLI 기록은 [승인 위임 계약](../docs/delegated-approval.md)을 따른다. 이 문서의 `workflow approve` 명령에는 현재 단계의 `--record <JSON 파일>`을 함께 전달한다. 원 사용자 범위 승인과 내부 위임 판단을 분리하며, 위임된 단계에서 사용자 재승인을 반복하지 않는다.
