# MAT-120 회사 희망 입찰공고 금액대 저장·조회·수정

status: approved
readiness: ready
active_track: MAT-120-company-bid-notice-amount-preference
linear_issue: MAT-120
repository: mate-backend
parent_issue: none
workflow: implement
phase: approved
baseline: origin/main@f132118
dependency: none
blocks: MAT-13
database_migration: additive nullable company column

## 1. 목적

회사가 탐색하고 싶은 입찰공고 금액대를 회사 단위 선언적 선호로 저장한다. 최초 회사 등록 요청에 값이 있으면 회사와 최초 ADMIN membership을 만드는 기존 transaction에서 함께 확정하고, 이후 회사 ADMIN이 마이페이지용 API로 조회·수정한다.

이 값은 시공능력평가액이나 법적 입찰 가능 금액이 아니다. 후속 MAT-13은 별도의 구간 해석을 만들지 않고 같은 enum과 내부 경계를 사용한다.

## 2. 제외 범위

- MAT-13 추천 후보 query와 추천 응답 구현
- 추정가격을 기초금액·배정예산으로 대체하는 fallback
- mate-frontend와 mate-admin 변경
- 시공능력평가액, 업종, 소재지 수집·판정 변경
- 회사별 임의 최소·최대 금액 입력
- 금액대 label·최소값·최대값·선택지 목록을 공개 API 응답으로 제공

## 3. 도메인 계약

`PreferredBidNoticeAmountRange`는 회사 선호를 나타내는 고정 enum이다.

| enum | 최소 포함 | 최대 미포함 | UX 의미 |
|---|---:|---:|---|
| `BELOW_100_MILLION` | 없음 | 100,000,000 | 1억 원 미만 |
| `FROM_100_MILLION_TO_500_MILLION` | 100,000,000 | 500,000,000 | 1억~5억 원 |
| `FROM_500_MILLION_TO_1_BILLION` | 500,000,000 | 1,000,000,000 | 5억~10억 원 |
| `FROM_1_BILLION_TO_5_BILLION` | 1,000,000,000 | 5,000,000,000 | 10억~50억 원 |
| `AT_LEAST_5_BILLION` | 5,000,000,000 | 없음 | 50억 원 이상 |
| `ANY` | 없음 | 없음 | 명시적 상관없음 |

불변식:

- 구간은 서로 겹치지 않고 경계 전체를 연속적으로 덮는다.
- 최소값은 포함하고 최대값은 포함하지 않는다.
- DB `NULL`은 기존 회사 또는 구형 등록 요청의 `UNCONFIGURED` 상태다.
- `ANY`는 사용자가 명시적으로 선택한 값이며 `NULL`과 같게 취급하지 않는다.
- 공개 API는 enum만 반환한다. `configured`, label, min/max는 반환하지 않는다.

## 4. MAT-13 소비 계약

- 비교 원천은 `bid_notices.estimated_price`, 나라장터 원문은 `presmptPrce`다.
- 특정 구간의 비교 가능 조건은 `estimated_price IS NOT NULL AND estimated_price > 0`이다.
- 특정 구간은 enum의 최소 포함·최대 미포함 경계로만 비교한다.
- `estimated_price IS NULL OR estimated_price <= 0`은 `UNKNOWN`이며 특정 구간에 일치시키지 않는다.
- `ANY`는 금액 비교를 비활성화하므로 `UNKNOWN` 공고도 금액 조건을 통과한다.
- 회사 선호 `NULL`은 `ANY`로 치환하지 않는다. 후속 MAT-13이 `UNCONFIGURED`를 구분할 수 있게 그대로 전달한다.
- 기초금액 fallback은 사용하지 않는다. 2026-07-15~2026-08-13 등록 공고 35,145건 실측에서 추정가격 사용 불가는 417건(1.187%)이고, 그중 기초금액으로 보완 가능한 공고는 24건으로 전체의 0.068%였다.

## 5. DB 계약

Flyway `V74`에서 `companies`에 다음 컬럼을 추가한다.

```sql
preferred_bid_notice_amount_range VARCHAR(50) NULL
```

- 허용값 여섯 개를 CHECK constraint로 제한한다.
- 기존 row는 backfill하지 않고 `NULL`을 유지한다.
- default를 두지 않아 미설정과 `ANY`를 보존한다.
- 회사 ID로 단건 조회하므로 별도 index를 추가하지 않는다.
- 애플리케이션 rollback 시 nullable 컬럼은 남겨 데이터를 보존하고 구버전 코드가 무시하게 한다.

## 6. 최초 회사 등록 계약

기존 `POST /api/v1/company-registrations` 요청에 다음 필드를 추가한다.

```json
{
  "preferredBidNoticeAmountRange": "FROM_100_MILLION_TO_500_MILLION"
}
```

- 필드는 rollout 호환성을 위해 nullable/optional이다. 구형 client가 생략하면 신규 회사도 `NULL`로 등록된다.
- 값이 있으면 JSON 문자열인 허용 enum만 받고, 문자열 외 값이나 알 수 없는 문자열은 400으로 거부한다.
- 값은 `RegisterVerifiedCompanyCommand`와 persistence command를 거쳐 기존 company insert에 포함한다.
- 회사 row, 선호값, 최초 ADMIN membership, 문서 확정, identity 확정은 기존 하나의 persistence transaction에서 함께 commit/rollback된다.
- 등록 응답의 company/membership 공개 식별자 계약은 변경하지 않는다.
- 멱등 digest는 선호가 없는 요청에 기존 v1 canonical을 유지하고, 선호가 있는 요청만 enum을 포함한 v2 canonical을 사용한다.
- 같은 `Idempotency-Key`에서 선호값이 달라지면 기존 `IDEMPOTENCY_CONFLICT`를 반환한다.

## 7. 마이페이지 API 계약

### 조회

```http
GET /api/v1/companies/{companyId}/bid-notice-preferences
```

```json
{
  "isSuccess": true,
  "data": {
    "preferredBidNoticeAmountRange": null
  }
}
```

- `200 OK`, `CommonResponse<T>`, `Cache-Control: no-store`
- 값은 enum 문자열 또는 `null`이다.

### 수정

```http
PATCH /api/v1/companies/{companyId}/bid-notice-preferences
Content-Type: application/json

{
  "preferredBidNoticeAmountRange": "ANY"
}
```

```json
{
  "isSuccess": true,
  "data": {
    "preferredBidNoticeAmountRange": "ANY"
  }
}
```

- `200 OK`, 조회와 같은 응답을 반환한다.
- PATCH 값은 필수이며 `null`로 미설정 상태를 새로 만들 수 없다.
- 같은 값 재요청은 성공하는 멱등적 last-write-wins 갱신이다.
- enum 외 문자열, 누락, 명시적 `null`, 유효하지 않은 company ID는 400이다.

## 8. 책임과 의존 방향

예상 production 경계:

- `domain/company/enums/PreferredBidNoticeAmountRange.kt`
  - enum과 내부 최소 포함·최대 미포함 경계 소유
- `adapter/input/web/companyregistration/**`
  - 기존 등록 DTO에 nullable enum 전달
- `application/port/input/companyregistration/**`, `application/service/companyregistration/**`
  - 등록 command 전달, v1/v2 digest, persistence 위임
- `adapter/out/persistence/companyregistration/CompanyRegistrationPersistenceAdapter.kt`
  - 기존 transaction의 company insert에 선호 저장
- `adapter/input/web/companypreference/**`
  - GET/PATCH transport DTO와 `CommonResponse`
- `application/port/input/companypreference/**`
  - 조회·수정 command/result/use case
- `application/service/companypreference/CompanyBidNoticePreferenceService.kt`
  - 활성 ADMIN 권한과 path company 일치 검증
- `application/port/out/companypreference/**`
  - company 선호 read/update persistence port
- `adapter/out/persistence/companypreference/**`
  - jOOQ 단건 조회와 atomic update-returning

Controller는 DTO만 처리하고, Service는 `CompanyMembershipQueryUseCase.requireRole(accountId, ADMIN)` 결과의 company ID를 path와 대조한다. jOOQ 타입은 persistence adapter 밖으로 노출하지 않는다.

## 9. 인증·권한·오류 계약

- 사용자 JWT 인증이 없거나 유효하지 않으면 기존 공통 401을 사용한다.
- 조회와 수정 모두 현재 회사 프로필 API와 동일하게 활성 회사 `ADMIN`만 허용한다.
- 활성 ADMIN이 아니거나 다른 `companyId`를 요청하면 `CM005 COMPANY_ROLE_FORBIDDEN` 403으로 회사 존재 여부를 노출하지 않는다.
- 권한 검증 뒤 회사가 없거나 soft-delete 상태면 `CO001 COMPANY_NOT_FOUND` 404를 사용한다.
- enum 역직렬화 실패와 필수 PATCH 값 누락/null은 공통 `INVALID_INPUT_VALUE` 400 계약을 사용한다.
- request/result/log/toString에 사업자번호나 회사 상세 정보는 새로 노출하지 않는다.
- 외부 API 호출, retry, secret 변경은 없다.

## 10. 동시성·실패·rollback

- 회사 등록은 기존 account/proposal/identity lock 순서와 transaction을 유지한다.
- 등록 과정의 후속 write가 하나라도 실패하면 선호값을 포함한 company 생성 전체가 rollback된다.
- PATCH는 단일 scalar의 atomic update-returning이며 같은 값 재요청도 성공한다.
- 동시 PATCH는 DB에 마지막으로 commit된 값이 최종값인 last-write-wins다. 별도 version/ETag은 이번 범위에 추가하지 않는다.
- 앱 rollback은 새 nullable 컬럼을 무시하며 저장값은 보존한다.

## 11. 단일 PR slice 판단

MAT-120을 추가 child로 나누지 않는다.

- DB enum 저장만 merge하면 사용자 결과가 완성되지 않는다.
- 등록 연결만 merge하면 기존 회사가 값을 관리할 수 없다.
- 조회·수정만 merge하면 최초 onboarding 선택이 유실된다.
- 한 scalar preference의 DB·등록·관리 API를 한 PR로 묶어야 acceptance criteria 하나가 완성되며 독립 rollback도 가능하다.

## 12. Allowed files

- `implementation_plan.md`
- `docs/domain/bid-notice-filter-glossary.md`
- `mate-api/src/main/resources/db/migration/V74__*.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/company/request/StrictPreferredBidNoticeAmountRangeDeserializer.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companyregistration/**`
- 신규 `companypreference` input/output/application/persistence package
- 위 production 경계와 직접 대응하는 `mate-api/src/test/**` 테스트

## 13. PR slice 내부 coding steps

1. V74 nullable 컬럼과 허용값 CHECK constraint를 추가하고 migration 계약을 검증한다.
2. enum과 연속·비중첩 내부 경계를 추가한다.
3. 회사 등록 DTO→command→digest→persistence transaction에 nullable 선호값을 전달한다.
4. 회사 ADMIN용 선호 조회 use case와 GET API를 추가한다.
5. 회사 ADMIN용 선호 atomic 수정 use case와 PATCH API를 추가한다.
6. MAT-13의 `estimated_price > 0`, min-inclusive/max-exclusive, no-fallback 계약을 도메인 문서에 기록한다.
7. 등록 멱등성·transaction rollback·기존 NULL·ANY 구분·권한·잘못된 enum 회귀 테스트를 완성한다.

## 14. Risk checks

- `NULL`과 `ANY`가 mapper, DB, JSON에서 합쳐지지 않는다.
- 최저 구간이 `estimated_price = 0` 공고를 포함하지 않는다는 후속 계약이 문서와 enum 경계에 남는다.
- 구형 등록 요청의 필드 생략과 기존 v1 idempotency replay가 깨지지 않는다.
- 같은 idempotency key의 다른 선호값이 replay 성공으로 처리되지 않는다.
- 다른 회사 ID, AGENT, VIEWER, 종료 membership이 조회·수정할 수 없다.
- company soft-delete row를 읽거나 갱신하지 않는다.
- 새 nullable 컬럼 때문에 기존 회사 조회·등록이 실패하지 않는다.
- 등록 transaction 중간 실패 시 선호값만 남지 않는다.

## 15. Validation

Focused implementation validation:

```bash
.agents/bin/gradle-safe migrationTest --tests '*CompanyBidNoticePreferenceMigrationTest'
.agents/bin/gradle-safe test --tests '*PreferredBidNoticeAmountRange*' --tests '*CompanyOnboardingRequestDigesterTest'
.agents/bin/gradle-safe test --tests '*CompanyRegistrationControllerTest' --tests '*RegisterVerifiedCompanyServiceTest' --tests '*CompanyRegistrationPersistenceAdapterTest' --tests '*CompanyRegistrationPersistenceAdapterSecurityTest'
.agents/bin/gradle-safe test --tests '*CompanyBidNoticePreference*'
```

Inspect full QC:

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
git diff --name-only
```

## 16. 완료 조건

- 회사별 nullable 선호값과 명시적 `ANY`가 DB·도메인·JSON에서 구분된다.
- 등록 요청의 값이 기존 회사 생성 transaction에서 유실 없이 저장된다.
- 활성 회사 ADMIN만 자신의 회사 값을 조회·수정한다.
- 기존 회사와 구형 등록 client가 nullable rollout 뒤에도 동작한다.
- MAT-13 비교 기준과 UNKNOWN 처리 계약이 문서화된다.
- focused validation과 inspect full QC가 통과한다.
- mate-frontend, mate-admin, MAT-13 query는 변경되지 않는다.
