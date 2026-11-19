---
description: Independent multi-perspective backend diff review
---

# 코드 및 테스트 리뷰

Finding 검증에 Gradle이 필요하면 repository root의 `.agents/bin/gradle-safe`를 사용한다. 다른 workflow의 Testcontainers 실행이 진행 중이면 같은 Docker daemon에서 두 번째 검증을 시작하지 않는다.

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. Review 입력을 Linear child 계약과 risk checks, actual diff·관련 code, test evidence, migration·configuration으로 구성하고 이 증거에서 독립 결론을 만든다. Linear는 `In Progress`를 유지한다.
3. 아래 Skill 관점을 순서대로 검토한다.
   1. `code-review-ai-ai-review`: Kotlin, Spring, jOOQ, Gradle, runtime 동작과 behavioral regression
   2. `code-refactoring-refactor-clean`: 변경된 production 타입 전체의 함수들을 독립적인 변경 이유와 소유권별로 묶고, 책임 응집도·결합·분리 가능한 경계를 검토한다. 줄 수나 함수 수를 책임 판단 근거로 사용하지 않는다.
   3. `mate-conventions-check`: layer dependency, port/adapter, transaction, resource ownership, project convention
   4. `api-design-principles`: 변경된 HTTP URI, DTO, pagination, version, error contract와 기존 공개 API 일관성. HTTP 변경이 없으면 `N/A`로 닫는다.
   5. `security-auditor`: 불변식, 권한, 입력, secret, 개인정보, 데이터 보존과 외부 호출
   6. `qa-test-reviewer`: test oracle, mock, assertion, 위험 분기, coverage 설정과 false confidence
4. Finding은 severity, path:line, 영향, 근거, 추천 수정으로 작성한다.
5. 최종 검증 단계에서 중복 finding과 추측을 정리하고 `done_when`, `non_goals`, `risk_checks`별 결론을 요약한다.
6. 작성자는 각 finding을 반영 또는 거절로 분류하고 근거를 PR decision document에 남긴다.
7. 승인된 범위의 finding 수정은 만두가 판단하고 위임 근거를 기록한 뒤 finding label로 `.agents/bin/workflow approve review-fixes <label>`과 `guard edit <label>`을 실행한다.
8. 수정 후 영향받은 focused validation과 해당 Skill 관점을 갱신한다.
9. P0/P1 상태, finding 처리표, residual risk, inspect 인계 정보를 보고한다.

## 승인 기록

승인 주체와 CLI 기록은 [승인 위임 계약](../docs/delegated-approval.md)을 따른다. 이 문서의 `workflow approve` 명령에는 현재 단계의 `--record <JSON 파일>`을 함께 전달한다. 원 사용자 범위 승인과 내부 위임 판단을 분리하며, 위임된 단계에서 사용자 재승인을 반복하지 않는다.
