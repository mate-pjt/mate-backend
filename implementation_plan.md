# MAT-156 회사 등록 분쟁 운영자 조회·판정 API

status: approved
readiness: ready
active_track: MAT-156-company-registration-dispute
linear_issue: MAT-156
repository: mate-backend
parent_issue: MAT-143
baseline: origin/main@c559e4d

## 목적

MAT-145가 만든 회사 인증 충돌 사건을 Mate 운영자가 조회하고 판정한다. 운영자는 회사의 기준 상태와 재검토 방향만 결정하며, 구성원별 직급·대표자·권한 또는 실제 합치기는 결정하지 않는다.

## 승인된 제품 계약

### 심사 대상

- 이의제기가 접수된 `APPEAL_SUBMITTED` 사건
- 인증 회사가 합치기 검토 기한을 넘긴 사건
- 현재 존재하는 접수 유형은 `APPEAL`과 `INQUIRY`이며 Admin에서는 `이의제기·문의`로 표시한다.
- 별도의 사용자 `REPORT` 접수 기능은 이번 범위에 포함하지 않는다.

### 운영자 판정

1. `KEEP_VERIFIED_COMPANY`
   - 인증 회사를 유지한다.
   - 이의제기 사건이면 이의제기를 기각한다.
   - 미인증 회사의 보호를 종료하고 기존 cleanup 절차를 재개한다.
2. `REQUIRE_COMPANY_REVIEW`
   - 미인증 회사의 삭제 보호를 유지한다.
   - 인증 회사의 합치기 검토 권한 보유자에게 다시 검토를 요청한다.
   - 요청 시점부터 7일의 새 응답 기한을 부여하고, 다시 초과하면 운영 대기열에 재노출한다.
3. `CANCEL_VERIFICATION_AND_RESTORE_SOURCE`
   - 잘못된 인증 취소와 기존 미인증 회사 복구를 한 transaction에서 처리한다.
   - 이 결정은 `APPEAL_SUBMITTED` 사건에서만 허용한다. 단순 응답 지연만으로 인증을 취소하지 않는다.
   - 잘못 인증된 회사는 soft delete하고 활성 membership과 미처리 invitation을 종료한다.
   - 인증 문서와 감사 근거는 즉시 물리 삭제하지 않고 기존 문서 보관·파기 정책을 따른다.

### 공통 판정 규칙

- `expectedRevision`으로 stale 판정을 거부한다.
- `idempotencyKey`와 request digest로 동일 요청 replay와 다른 payload 충돌을 구분한다.
- 결정 사유와 사용자에게 전달할 답변을 필수로 저장한다.
- actor principal, nullable operator ID, 판정 시각과 전후 revision을 감사 근거로 남긴다.
- 운영 판정은 기존 구성원용 merge review/finalize use case를 대신 호출하지 않는다.

## API

### 목록

- `GET /api/v1/admin/company-registration-disputes`
- query: `scope=ACTION_REQUIRED|COMPLETED`, `reviewReason?`, `page`, `size`
- 처리 필요 목록은 이의제기와 응답 지연 사건만 포함한다.
- 기본 정렬은 처리 필요 우선, 오래된 접수/기한 순, case ID ASC로 안정화한다.

### 상세

- `GET /api/v1/admin/company-registration-disputes/{caseId}`
- 두 회사의 현재 상태, 사업자번호, 인증 문서 검증 요약, case revision/기한, 이의제기·문의, cleanup 상태, 과거 운영 판정을 제공한다.
- 문서 원본 위치, 전체 구성원 정보, 구성원 권한 초안은 제공하지 않는다.

### 판정

- `POST /api/v1/admin/company-registration-disputes/{caseId}/decisions`
- request: `expectedRevision`, `idempotencyKey`, `decision`, `decisionReason`, `userResponse`
- 동기 DB transaction 완료 결과를 200으로 반환한다.

## 데이터와 transaction

- V94 migration에서 `company_registration_dispute_decisions` append-only 테이블을 추가한다.
  - case, review reason, decision, expected/result revision, idempotency key, request digest
  - actor principal/operator ID, 결정 사유, 사용자 답변, 판정 시각
  - 같은 actor/key unique와 case/result revision unique
- 기존 `company_merge_cases`에는 인증 취소 terminal 상태와 세 판정에 필요한 최소 제약만 추가한다.
- KEEP은 MAT-145 cleanup 시작 writer를 재사용한다.
- REQUIRE는 기존 member decision을 바꾸지 않고 기한과 reviewer notification만 갱신한다.
- CANCEL은 case, 두 회사, business identity를 정해진 순서로 잠그고 다음을 한 transaction에서 처리한다.
  - verified company soft delete
  - verified membership/invitation 종료
  - identity를 source unverified company로 복구
  - case 종료와 판정 기록
- 외부 API나 원격 파일 삭제는 판정 transaction 안에서 실행하지 않는다.

## 책임 분리

- `domain/companyregistrationdispute`: 심사 사유와 decision 허용 정책
- `application/.../companyregistrationdispute`: 목록·상세·판정 use case와 command/result
- query persistence: 목록/상세 projection
- decision persistence: lock, revision, idempotency, 원자적 상태 변경
- web adapter: Admin 인증 actor 해석, 요청 검증, DTO mapping
- 기존 `companymerge`: cleanup과 reviewer notification의 작은 재사용 경계만 제공

## Coding steps

### Step 1 — 운영 심사 목록

- 최소 migration 기반과 review reason policy를 추가한다.
- 이의제기·응답 지연·완료 사건을 server-side pagination으로 조회한다.
- 목록 API와 경계 시각·안정 정렬·민감 필드 미노출 테스트를 완료한다.

### Step 2 — 운영 심사 상세

- 회사 현재 상태, 인증 검증 요약, APPEAL/INQUIRY, cleanup, 운영 판정을 bounded history로 조합한다.
- 상세 API와 case 혼입 방지·없는 case·완료 이력 테스트를 완료한다.

### Step 3 — 운영자 판정

- 세 decision policy와 transaction을 구현한다.
- 정상 전이, 허용되지 않은 조합, stale revision, replay, idempotency 충돌, rollback을 검증한다.
- KEEP cleanup 재사용, REQUIRE 7일 재검토, CANCEL 원자 복구와 membership/invitation 종료를 검증한다.

## non_goals

- 사용자 신고 접수 API와 화면
- 운영자가 구성원별 merge 결과를 결정하는 기능
- 범용 workflow/state-machine/event-sourcing/audit framework
- 회사·구성원 전체 snapshot
- 문서 보관 기간 정책 변경
- mate-admin 구현

## risk_checks

- 응답 지연 사건에서 인증 취소가 거부되는가
- REQUIRE가 기존 member decision과 권한 초안을 바꾸지 않는가
- KEEP과 expiry worker가 동시에 실행되어도 cleanup이 중복되지 않는가
- CANCEL 후 활성 verified company는 0, 활성 source unverified company는 1이고 identity pointer가 일치하는가
- soft delete된 회사 membership이 남아 계정의 새 소속을 막지 않는가
- 문의·답변·문서 정보가 로그와 오류 응답에 노출되지 않는가

## validation

Coding step에서는 관련 focused test와 `git diff --check`만 실행한다.

```bash
.agents/bin/gradle-safe test --tests '*CompanyRegistrationDispute*Test'
```

Step 3에서는 기존 cleanup·merge·membership 회귀를 함께 확인한다.

```bash
.agents/bin/gradle-safe test --tests '*CompanyRegistrationDispute*Test' --tests '*CompanyMergeExpiry*Test' --tests '*CompanyMergeFinalize*Test' --tests '*CompanyMembership*Test'
```

전체 build·ktlint·JaCoCo 검증은 inspect workflow에서만 수행한다.

## 승인

- 전체 제품 계약과 네 세부 결정은 2026-08-27 총괄 대화에서 승인됨.
- 구현 workflow는 전체 strategy와 각 coding step 상세 전략을 별도로 제시하고 승인받은 뒤 해당 step만 편집한다.
