---
status: approved
readiness: ready
active_track: MAT-210-source-membership-boundary
linear_issue: MAT-210
repository: mate-backend
parent_issue: none
---

# MAT-210 원본 소속의 일반 변경 경계 검증

## 승인과 범위 원천

2026-09-07 사용자는 MAT-210 → MAT-212 → MAT-211 순서로 기존 구현과 테스트를 감사하고 부족한 증거를 보강하며 재현된 결함만 최소 수정하는 진행을 승인했다. 기존 정책과 routine test 구현 전략·step은 이 승인에 포함한다. 총괄은 구체 계획을 검토하고 진행을 확인했다. commit·push·PR·Linear 변경은 여기서 수행하지 않는다.

실제 Linear [MAT-210](https://linear.app/mate-pjt/issue/MAT-210)의 goal, done_when, non_goals, allowed_files, risk_checks, validation_commands를 2026-09-07 직접 읽었다. 해당 이슈가 범위 원천이다. Linear parent 관계는 없으며 MAT-198은 관련 설계 맥락일 뿐이다. 기준은 origin/main 4908ccb (PR #93), branch codex/MAT-210-source-membership-boundary다.

## 계약과 책임

기존 CROSS_COMPANY 분리를 유지한다. 미결정·승인 초안·거절은 최종화 전 원본 회사 ACTIVE 소속이며 일반 팀원 API는 인증 회사 actor가 다른 회사 membership ID를 변경하지 못하게 한다. 검토 결정과 최종화는 기존 use case가 소유하고 최종화는 원본을 LEFT로 종료하여 승인자에게 새 target 소속을 생성한다. 기존 서비스의 actor 회사 검사와 회사 행 잠금이 이 계약을 충족하는지 실증한다. API·DB schema·정책 변경은 예상하지 않는다.

## Coding step: boundary-proof

예상 파일은 이 계획과 companymerge/CompanyMergeMembershipBoundaryIntegrationTest.kt다. 기존 AdminRetentionFixtures를 재사용하고 실제 Spring 서비스, PostgreSQL, MockMvc와 access JWT/session 인증을 연결한다.

- PENDING/APPROVED/REJECTED × permissions/position/remove 9개 API 경계에서 올바른 요청도 CM005로 거절되고 원본·revision을 포함한 DB snapshot이 동일한지 확인한다. 이후 합치기 거절과 최종화가 성공하는지 확인한다.
- 최종화 후 원본 ID 요청과 새 target ID 요청을 분리하고 새 소속의 실제 권한·직급·내보내기 성공을 positive control로 확인한다. 정상 기존 팀원 내보내기와 마지막 ADMIN 보호를 기존 회귀 검증에 연결한다.
- 실제 PostgreSQL blocker/waiter PID를 확인하는 제한시간 있는 두 순서의 경합으로 제거 실패와 최종화 성공, 원본 LEFT 및 새 소속 단일 생성, 재시도 불변을 검증한다. executor와 트랜잭션은 finally에서 정리한다.

대안인 controller mock-only 검증은 DB 변경 경계를 증명하지 못하므로 사용하지 않는다. 제품 결함이 재현되면 근거와 최소 수정 범위를 먼저 총괄에 보고한다. 테스트만 되돌릴 수 있는 독립 PR slice이며 후속 MAT-212/211과 API 호환성 변화가 없다.

## 검증과 인계

모든 Gradle은 .agents/bin/gradle-safe로 실행한다. 구현 담당은 신규 class focused test와 변경 파일 ktlint, 인프라 검사, self-audit를 완료한다. 총괄의 중복 실행 방지 지시에 따라 Linear의 CompanyMembership/CompanyMerge 관련 회귀는 독립 test 담당이 수행한다. 공통 lock은 대기하며 살아 있는 process를 종료하지 않는다. inspect full QC는 Linear 명령과 실제 test-only 위험을 기준으로 총괄이 판단한다. 장기 문서 영향 후보는 없음이며 최종 판단은 inspect에 넘긴다. 상세 근거는 ignored build/reports/inspect/MAT-210-implementation.md에 기록한다.
