# MAT-116 이메일 재전송 통합 테스트 결정성

status: approved
readiness: ready
active_track: MAT-116-email-verification-test-determinism
linear_issue: MAT-116
repository: mate-backend
parent_issue: none
workflow: design
phase: approved
baseline: origin/main@3bfda14
dependency: MAT-73
database_migration: none

## 1. 목적

`EmailVerificationFlowIntegrationTest.successful resend supersedes a stale pending request`가 전체 suite 실행 순서, 시스템 시각의 미세한 이동, 랜덤 UUID 정렬에 의존하지 않고 항상 같은 운영 상태 전이 계약을 검증하게 한다.

운영 이메일 인증 코드, HTTP API, 데이터베이스 스키마는 변경하지 않는다. 정상 운영 경로는 동일 이메일 rate-limit 행 잠금과 양수인 재발송 cooldown으로 연속 요청을 직렬화하므로, MAT-116은 보호 장치를 `TRUNCATE`로 우회하면서도 첫 요청의 선후 관계를 만들지 않은 테스트 fixture를 교정한다.

## 2. 합의된 설계 결정

- MAT-116은 test-only PR slice다.
- stale 요청은 운영 `prepareRequest`와 rate-limit counter 삭제의 조합으로 간접 생성하지 않는다.
- 테스트 fixture에서 애플리케이션 `Clock` 기준 1분 전의 명시적 `requestedAt`을 가진 `PENDING_SEND` 요청을 직접 삽입한다.
- 현재 요청은 공개 `EmailVerificationUseCase.request` 흐름으로 실행해 준비 transaction, SMTP mock, 성공 finalization을 함께 검증한다.
- 임의 sleep, 실패 재시도, 전역 Clock 변경, DB 시간 변경을 사용하지 않는다.
- 운영의 `(requested_at, id)` 정렬, UUID tie-breaker, rate-limit 및 SMTP finalization 계약은 변경하지 않는다.

## 3. 완료 조건 (`done_when`)

- stale pending 요청의 `requested_at`이 현재 요청과 같은 애플리케이션 `Clock` 기준 1분 전으로 준비된다.
- stale fixture가 15분 `pending-send-timeout` 안쪽에 있어 auth cleanup 대상이 되지 않는다.
- 현재 요청이 정상 발급되고 `SENT`, stale 요청이 `SUPERSEDED`임을 함께 검증한다.
- 대상 테스트의 반복 실행 결과가 동일하다.
- `EmailVerificationFlowIntegrationTest` 전체와 이메일 finalization 동시성 테스트가 통과한다.
- 전체 Backend test 및 inspect gate가 통과한다.
- 테스트 종료 후 남는 executor, 비동기 callback, 변경된 Clock 상태가 없다.
- 실패를 숨기기 위한 sleep 또는 retry가 없다.

## 4. 제외 범위 (`non_goals`)

- 운영 `EmailVerificationService` 또는 `EmailVerificationTransactionService` 변경
- `EmailVerificationPort` 및 jOOQ persistence 정렬 변경
- 실제 생성 순서를 위한 sequence/generation 컬럼 추가
- Flyway migration 또는 jOOQ code generation
- 인증 HTTP endpoint, DTO, 응답, 오류 코드 변경
- 재발송 cooldown 및 rate-limit 정책 변경
- SMTP adapter 또는 executor 구성 변경
- Hikari metric 구현이나 시스템 시각 보정 정책 변경
- MAT-116과 무관한 flaky test 정리

## 5. 허용 파일 (`allowed_files`)

- `implementation_plan.md`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/auth/EmailVerificationFlowIntegrationTest.kt`

그 밖의 파일 변경은 scope 위반으로 간주하고 설계 단계로 되돌린다.

## 6. 기존 운영 계약과 데이터 흐름

1. `prepareRequest`가 동일 이메일·IP의 다섯 rate-limit counter를 잠그고 요청 횟수를 선점한다.
2. `email_verification_challenges`에 `PENDING_SEND` 요청을 저장하고 transaction을 commit한다.
3. SMTP 발송은 DB transaction 밖에서 수행한다.
4. `finalizeSent`가 같은 이메일의 `PENDING_SEND`와 `SENT` 요청을 `(requested_at, id)` 순서로 잠근다.
5. 가장 최신 요청만 `SENT`가 되고 이전 열린 요청은 `SUPERSEDED`가 된다.

현재 실패 테스트는 2번까지만 직접 실행한 뒤 rate-limit counter를 삭제하고 즉시 새 요청을 만든다. 이 fixture는 첫 요청이 stale이라는 선후 관계를 명시하지 않기 때문에 시스템 Clock 이동이나 저장 시각 정밀도에 따라 새 요청이 최신으로 선택되지 않을 수 있다.

## 7. 테스트 fixture 계약

- 기존 `insertPendingVerification` helper를 사용해 stale 요청을 삽입한다.
- 테스트 클래스에 애플리케이션 `Clock`을 주입하고 stale `requestedAt`을 `OffsetDateTime.now(clock).minusMinutes(1)`로 만든다.
- 1분 차이는 DB timestamp 정밀도와 미세한 시스템 시각 보정에서 선후 관계를 유지하면서도 15분 auth cleanup cutoff 안쪽에 머문다.
- stale fixture 생성은 rate-limit counter를 만들지 않으므로 counter `TRUNCATE`도 제거한다.
- 새 요청은 `useCase.request(...)`로 실행하고 반환된 `verificationId`를 보존한다.
- stale 요청은 `SUPERSEDED`, 새 요청은 `SENT`이고 인증번호 digest가 남아 있음을 확인한다.
- UUID는 식별자일 뿐 두 요청의 시간 선후 관계를 대신하지 않는다.

## 8. API·DB·보안 계약

### HTTP API

N/A. endpoint, request/response DTO, status code, `CommonResponse`, 공개 오류 계약을 변경하지 않는다.

### 데이터베이스

N/A. schema, constraint, index, jOOQ generated code를 변경하지 않는다. 테스트는 기존 lifecycle constraint를 만족하는 행만 삽입한다.

### 보안

- 실제 인증번호나 HMAC key를 로그 또는 assertion message에 노출하지 않는다.
- rate-limit 운영 정책을 약화하지 않는다.
- production secret, 환경값, 실제 사용자 payload를 사용하지 않는다.
- 테스트의 placeholder digest와 Mockito SMTP capture 범위를 유지한다.

## 9. 실패·동시성·시간·격리 검산

- 테스트는 synchronous Mockito mail port를 사용하며 자체 executor를 시작하지 않는다.
- 기존 `EmailVerificationFinalizationConcurrencyTest`의 executor는 `finally`에서 종료하고 종료 완료를 검증하므로 별도 수정하지 않는다.
- 새 fixture는 애플리케이션 Clock 또는 DB 현재 시각을 변경하지 않고 같은 애플리케이션 `Clock`을 읽기만 한다.
- `Instant.EPOCH`처럼 cleanup 대상이 되는 오래된 pending fixture를 사용하지 않는다. 매일 04:00 UTC scheduler와 겹쳐도 1분 전 요청은 15분 stale cutoff에 포함되지 않아야 한다.
- Hikari 음수 duration 경고가 다시 나타나면 같은 실행의 timestamp와 대상 테스트 실패 여부를 대조한다. MAT-116 변경과 독립적으로 발생하면 별도 infrastructure evidence로 남기며 이 테스트에 sleep/retry를 추가하지 않는다.
- focused 반복 실행은 flake를 숨기는 retry가 아니라 매 실행을 독립 성공 조건으로 취급한다.

## 10. PR slice 내부 구현 단계

1. 대상 테스트의 `transactions.prepareRequest`와 rate-limit counter `TRUNCATE` fixture를 제거한다.
2. 애플리케이션 `Clock`을 주입하고 기존 helper로 현재보다 1분 전인 stale `PENDING_SEND` 요청을 삽입한다.
3. 공개 use case로 현재 요청을 발급하고 stale/current 두 상태를 모두 assertion한다.
4. focused test, 반복 실행, auth flow와 finalization concurrency 회귀 검증을 수행한다.
5. 최종 diff가 두 허용 파일 안에만 있는지 self-audit한다.

## 11. Validation

모든 Backend Gradle 명령은 repository root에서 machine-wide harness를 통해 순차 실행한다.

~~~bash
.agents/bin/gradle-safe test --tests '*EmailVerificationFlowIntegrationTest.successful resend supersedes a stale pending request*' --rerun-tasks
.agents/bin/gradle-safe test --tests '*EmailVerificationFlowIntegrationTest'
.agents/bin/gradle-safe test --tests '*EmailVerificationFinalizationConcurrencyTest'
.agents/bin/gradle-safe test
git diff --check
git diff --name-only
~~~

Test workflow에서는 첫 focused command를 최소 20회 독립 실행하며 한 번의 실패도 허용하지 않는다. Gradle JVM은 동시에 둘 이상 시작하지 않는다.

Inspect full QC에서는 최종 scope, 전체 test evidence, Hikari 경고와 실패의 상관관계, rollback 가능성을 다시 확인한다.

## 12. Standalone merge·review·rollback

- 단독 merge 후 production binary와 DB schema는 바뀌지 않는다.
- 변경 파일과 assertion이 작아 독립 test와 review가 가능하다.
- 실패 시 이 PR 하나를 revert하면 이전 테스트 fixture로 돌아가며 운영 데이터에는 영향이 없다.
- 후속 production ordering hardening이 필요해도 별도 이슈와 migration으로 독립 설계할 수 있다.

## 13. Wiki Update Check

N/A. 장기 도메인·아키텍처 결정은 바뀌지 않고 기존 테스트 fixture만 운영 계약에 맞게 교정한다.

## 14. 승인 게이트

사용자가 test-only 구현 계획을 승인했다. metadata를 `approved / ready`로 고정하고 `.agents/bin/workflow approve plan` 기록 후 implement workflow로 인계한다.
