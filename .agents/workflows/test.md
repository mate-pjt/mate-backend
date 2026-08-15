---
description: Independent backend PR-slice test workflow
---

# 테스트

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. Linear child, plan, actual diff, existing tests, 승인된 계약을 독립적으로 읽고 `In Progress`를 유지한다.
3. `done_when`과 `risk_checks`를 기준으로 PR-slice test matrix를 제안한다.
   - 도메인 불변식과 경계값
   - DB constraint, transaction, 동시성
   - HTTP 계약과 권한
   - 외부 API retry·재처리·멱등성
   - 데이터 보존과 조용한 실패
4. 각 P0/P1 위험에 반례, 경계, 오류 시나리오를 연결하고 matrix label과 focused command를 제시한다.
5. 사용자 승인 후 `.agents/bin/workflow approve matrix <label>`과 `guard edit <label>`을 실행한다.
6. 승인된 논리 그룹별로 테스트를 작성하고 해당 class, package, tag 범위의 command를 즉시 실행한다.
7. 실패는 production 결함, 테스트 결함, 계약 불명확, 환경 문제로 분류하고 계약에 맞는 다음 행동을 수행한다.
8. 승인된 matrix 결과, production finding, 위험별 evidence, inspect full QC command, 남은 공백을 보고한다.
9. Wiki Update Check를 수행하고 Linear는 `In Progress`를 유지한다.
