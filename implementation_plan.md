# MAT-115 분류별 기초금액과 연관 공고 Section 조회 API

status: approved
readiness: ready
active_track: MAT-115-base-amount-query-api
linear_issue: MAT-115
repository: mate-backend
parent_issue: MAT-109
workflow: implement
phase: approved
baseline: origin/main@7511667
dependency: MAT-110 merged
integration_dependency: MAT-114 merged
database_migration: none

## 1. 목적

MAT-110에서 분리한 기초금액 수집 상태와 공식 값 저장 구조를 공개·관리자 조회 API에 연결한다. 물품·용역에서는 하나의 공고에 여러 `bidClsfcNo`가 존재하므로 Backend가 임의 대표 기초금액을 선택하거나 공고 전체 값을 합산하지 않는다.

같은 `bidClsfcNo` 선택을 다음 세 section에 일관되게 적용한다.

```text
기초금액
구매품목
개찰·낙찰 결과
```

사용자는 공고 공통 상세로 들어올 수 있고, 특정 분류를 선택해 같은 공고의 분류별 상세를 볼 수도 있다. Backend는 값이 없는 이유를 null로 추측하게 하지 않고 수집 상태와 값 availability를 함께 반환한다.

## 2. 현재 문제

- 공사 기초금액은 기존 공고 상세와 목록에 NOTICE 값 하나로 포함돼 있지만 분류별 공식 값 조회 API는 없다.
- 물품·용역 공고의 기초금액은 여러 CLASSIFICATION 값이 될 수 있어 기존 `basePrice` 한 칸으로 표현할 수 없다.
- 구매품목 API는 모든 분류를 한 page에 섞어 반환하며 `bidClsfcNo` 선택을 받지 않는다.
- 개찰결과 API는 분류별 결과를 반환하지만 특정 분류를 선택하는 입력이 없다.
- 각 API가 독립적으로 분류 소유권을 판단하면 동일한 `bidClsfcNo`가 한 section에서는 유효하고 다른 section에서는 404가 되는 불일치가 생길 수 있다.
- 구매품목 `specification=null`만으로는 원천 미제공인지 규격서 참조인지 구분할 수 없다.
- 관리자 목록은 공고 pagination을 유지해야 하므로 물품·용역 분류 수만큼 공고 row를 복제할 수 없다.

## 3. 범위

### 포함

- 공개 기초금액 section API
- 공고별 분류 catalog와 소유권 검증
- 구매품목 API의 optional `bidClsfcNo`
- 개찰·낙찰 결과 API의 optional `bidClsfcNo`
- 구매품목 규격 표시 상태
- 관리자 목록의 기초금액 요약, 필터와 정렬
- section 수집 상태와 값 availability의 명시적 응답

### 제외

- 기초금액 원문 접수·파싱·저장과 자동 재확인: MAT-114
- Pipeline DAG와 나라장터 HTTP 호출: MAT-111
- Admin 화면: MAT-112
- 공개 공고 목록 pagination 단위 변경
- 참여업체 page API의 선택 방식 변경
- 구매품목과 첨부파일의 확정적 관계
- 신규 DB table 또는 migration

## 4. 공통 분류 Catalog

### 4.1 책임

기초금액·구매품목·개찰결과가 공통으로 사용하는 조회 전용 분류 catalog를 둔다.

```text
공고 ID
-> 활성 공고와 BidType 조회
-> 현재 활성 기초금액 분류
-> 현재 활성 구매품목 분류
-> 현재 활성 최신 개찰결과 분류
-> 분류별 최초 관찰 시각 결합
-> 정렬된 catalog 반환
```

이 component는 값을 조립하거나 HTTP 응답을 만들지 않는다. 다음만 책임진다.

- 분류가 해당 공고에 속하는지 검증
- soft-delete row 제외
- 여러 section에서 관찰된 동일 분류 결합
- 분류별 안정적인 최초 `observedAt` 계산
- 정규화된 양의 10진 문자열 순서 제공

### 4.2 Catalog 원천과 observedAt

물품·용역의 알려진 분류는 다음 활성 데이터의 합집합이다.

- CLASSIFICATION 기초금액
- 구매품목
- 최신 회차 개찰결과

분류별 `observedAt`은 현재 활성 projection에서 해당 분류가 처음 정상 관찰된 시각 중 가장 이른 값이다.

- 기초금액: 활성 공식 값의 안정된 `createdAt`
- 구매품목: 해당 분류 활성 품목의 가장 이른 `createdAt`
- 개찰결과: 해당 분류 활성 결과의 가장 이른 `createdAt`

`updatedAt`이나 세 원천의 최근 관찰 최댓값을 사용하지 않는다. 이후 재수집 시각을 사용하면 이미 완전 snapshot으로 평가한 분류가 다시 `NOT_EVALUATED`로 되돌아갈 수 있기 때문이다. 활성 projection의 최초 관찰 근거가 없다면 시간을 추측하지 않고 C006 정합성 오류로 처리한다.

### 4.3 업무 유형

- `CONSTRUCTION`: 분류 catalog를 사용하지 않고 NOTICE scope만 사용한다.
- `GOODS`, `SERVICE`: 양의 `bidClsfcNo` catalog를 사용한다.
- 공사 요청에 `bidClsfcNo`를 전달하면 400 입력 오류로 거부한다.
- 물품·용역에 전달된 분류가 현재 공고 catalog에 없으면 404로 거부한다.
- 다른 공고에 같은 번호가 존재하더라도 현재 공고 소유가 아니면 404다.

## 5. 기초금액 Section API

### 5.1 Endpoint

```http
GET /api/v1/bid-notices/{bidNoticeId}/base-amounts
GET /api/v1/bid-notices/{bidNoticeId}/base-amounts?bidClsfcNo=3
```

- `bidNoticeId`는 양수여야 한다.
- `bidClsfcNo`는 생략 가능하며, 값이 있으면 정규화된 양의 10진 문자열이어야 한다.
- 빈 문자열, boolean에 해당하는 표현, 소수, 음수, 0과 비정규 숫자 형식은 입력 오류다.
- 활성 공고가 없으면 404다.

### 5.2 선택 동작

공사:

- query를 생략한다.
- NOTICE entry 한 건을 반환한다.
- 원천의 `bidClsfcNo=0`은 공개 응답에 노출하지 않고 `bidClsfcNo=null`로 표현한다.
- 공식 값이 없더라도 NOTICE entry를 반환하고 availability로 이유를 설명한다.

물품·용역:

- query 생략: catalog의 모든 분류를 반환한다.
- query 존재: 소유권을 검증한 해당 분류 한 건만 반환한다.
- query 생략 시 특정 분류를 대표값으로 선택하거나 금액을 합산하지 않는다.
- catalog가 비어 있어도 정상 빈 목록과 catalog availability를 반환한다.

### 5.3 Response

```json
{
  "bidNoticeId": 42,
  "businessType": "GOODS",
  "scope": "CLASSIFICATION",
  "requestedBidClsfcNo": null,
  "publicationStatus": "PUBLISHED",
  "classificationCatalogAvailability": "PROVIDED",
  "lastCompleteSnapshotAt": "2026-08-18T12:00:00+09:00",
  "sectionCollectionState": {
    "status": "SUCCEEDED",
    "reasonCode": "COLLECTION_COMPLETED",
    "freshness": "CURRENT",
    "lastAttemptedAt": "2026-08-18T12:00:00+09:00",
    "lastSuccessfulAt": "2026-08-18T12:00:00+09:00",
    "sourceVersionAt": "2026-08-18T12:00:00+09:00"
  },
  "items": [
    {
      "bidClsfcNo": "3",
      "observedAt": "2026-08-18T11:58:00+09:00",
      "availability": "PROVIDED",
      "sourceInputAt": "2026-08-18T11:57:00+09:00",
      "baseAmount": 3322297,
      "evaluationBaseAmount": null,
      "pureConstructionCost": null,
      "availableAmount": null,
      "baseAmountOpenedAt": "2026-08-18T11:57:00+09:00",
      "reservePriceRangeBeginRate": null,
      "reservePriceRangeEndRate": null,
      "difficultyCoefficient": null,
      "otherGeneralExpenseBaseRate": null,
      "generalManagementBaseRate": null,
      "profitBaseRate": null,
      "laborCostBaseRate": null,
      "environmentConservationCost": null,
      "subcontractPaymentGuaranteeFee": null,
      "remark1": null,
      "remark2": null
    }
  ]
}
```

- 원문 JSON과 source payload ID는 공개하지 않는다.
- 금액과 비율은 DB의 공식 타입을 유지하고 문자열로 임의 변환하지 않는다.
- section collection state는 현재 시도와 이전 성공의 stale 여부를 표현한다.
- stale이어도 마지막 정상 공식 값은 숨기지 않는다.

### 5.4 기존 공고 상세·목록 호환

- 기존 `GET /api/v1/bid-notices/{id}`와 공개 목록의 단일 `basePrice`는 공사 NOTICE 값만 사용한다.
- 공사에서 `publicationStatus=PUBLISHED`이면 NOTICE 값이 반드시 있어야 한다는 기존 불변식을 유지한다.
- 물품·용역에서 `publicationStatus=PUBLISHED`는 CLASSIFICATION 값이 존재한다는 뜻이므로 단일 `basePrice`는 null이어도 정상이다.
- 기존 mapper가 물품·용역의 PUBLISHED 상태에서 NOTICE 값을 요구하지 않도록 업무 유형별 불변식을 분리한다.
- 물품·용역의 실제 값은 새 `base-amounts` section에서만 제공하고 대표값이나 합계로 축약하지 않는다.

### 5.5 Availability

공식 값과 수집 상태를 분리한다.

- 활성 공식 값 존재: `PROVIDED`
- 알려진 분류의 `observedAt`이 완전 snapshot보다 늦거나 완전 snapshot이 아직 없음: `NOT_EVALUATED`
- 알려진 분류를 포함할 수 있는 완전 snapshot이 분류 관찰 이후 완료됐지만 공식 값이 없음: `SOURCE_NOT_PROVIDED`
- 공사 NOTICE에서 아직 완전 snapshot이 없음: `NOT_EVALUATED`
- 공사 NOTICE에서 정상 0건 완전 snapshot을 확인함: `SOURCE_NOT_PROVIDED`

`classificationCatalogAvailability`은 분류 목록 자체의 상태다.

- 공사: `NOT_APPLICABLE`
- 물품·용역에서 catalog가 존재: `PROVIDED`
- catalog가 없고 완전 snapshot도 없음: `NOT_EVALUATED`
- catalog가 없고 정상 완전 snapshot이 있음: `SOURCE_NOT_PROVIDED`

실패·부분 실패·재시도 대기는 값을 삭제하거나 availability를 실패로 덮지 않는다. 해당 상태는 `sectionCollectionState`로 전달한다.

## 6. 구매품목 Section

### 6.1 Optional 분류 선택

기존 endpoint에 optional query를 추가한다.

```http
GET /api/v1/bid-notices/{bidNoticeId}/purchase-items?page=0&size=50
GET /api/v1/bid-notices/{bidNoticeId}/purchase-items?bidClsfcNo=3&page=0&size=50
```

- query 생략: 기존처럼 모든 활성 구매품목을 분류·품목 순으로 반환한다.
- query 존재: 공통 catalog로 소유권을 확인한 뒤 해당 분류의 구매품목만 반환한다.
- 알려진 분류지만 구매품목이 없으면 404가 아니라 정상 빈 page를 반환한다.
- summary, `totalElements`, `totalPages`와 금액 범위는 선택된 분류 범위에서 계산한다.
- section collection state와 freshness는 공고 전체 구매품목 수집 상태를 유지한다.

### 6.2 규격 상태

각 구매품목은 원문 `specification`과 별도로 `specificationType`을 반환한다.

- `INLINE_TEXT`: 화면에 바로 표시할 실제 규격 문자열
- `DOCUMENT_REFERENCE`: 규격서·첨부 문서를 확인하라는 원천 표시
- `SOURCE_NOT_PROVIDED`: 원천 필드가 null 또는 blank

원문 문자열은 보존한다. `DOCUMENT_REFERENCE` 판정은 별도 순수 policy가 정규화한 문자열에서 다음 두 종류가 함께 발견될 때만 적용한다.

- 문서 종류: `규격서`, `사양서`, `제안요청서`
- 참조 표현: `참조`, `첨부`, `별첨`, `확인`

그 밖의 비어 있지 않은 문자열은 `INLINE_TEXT`다. Controller나 Svelte가 문구를 추측하지 않으며 품목과 특정 첨부파일을 확정적으로 연결하지 않는다.

## 7. 개찰·낙찰 결과 Section

기존 endpoint에 같은 optional query를 추가한다.

```http
GET /api/v1/bid-notices/{bidNoticeId}/bid-results
GET /api/v1/bid-notices/{bidNoticeId}/bid-results?bidClsfcNo=3
```

- query 생략: 기존처럼 분류별 최신 결과를 모두 반환한다.
- query 존재: 공통 catalog 소유권 검증 후 해당 분류의 최신 결과만 반환한다.
- 알려진 분류지만 아직 결과가 없으면 정상 빈 result와 명시적인 completeness를 반환한다.
- 다른 분류의 결과가 존재한다는 이유로 선택 분류의 빈 상태를 404나 500으로 바꾸지 않는다.
- participant endpoint는 이미 `bidResultId` 소유권을 검증하므로 변경하지 않는다.
- 분류를 선택해도 notice-level 및 result-level recheck 상태의 기존 의미는 유지한다.

## 8. 관리자 목록

### 8.1 공고 pagination 유지

- 관리자 목록 한 row는 계속 공고 한 건이다.
- 물품·용역 분류 수만큼 row를 복제하지 않는다.
- `totalElements`, page와 size는 공고 수 기준을 유지한다.

각 row의 관리자 metadata에 다음 기초금액 요약을 추가한다.

- scope: `NOTICE | CLASSIFICATION`
- knownClassificationCount
- providedValueCount
- minBaseAmount
- maxBaseAmount
- singleBaseAmount: 활성 값이 정확히 한 건일 때만 값, 그 외 null
- lastCompleteSnapshotAt
- classificationCatalogAvailability

공사는 NOTICE 값 한 건으로 같은 응답 구조를 사용한다. 물품·용역 다중 값은 range와 count로 표현하고 임의 대표값을 선택하지 않는다.

### 8.2 필터와 정렬

`amountType=BASE_PRICE`의 계약을 다음처럼 확정한다.

- 금액 존재: 활성 공식 값이 하나 이상 존재
- 금액 누락: 활성 공식 값이 없음
- 범위 필터: 공고의 활성 공식 값 중 하나라도 요청 범위에 포함
- `AMOUNT_DESC`: 공고의 활성 공식 값 중 최댓값 내림차순
- 값 없는 공고는 뒤에 배치
- 동일 값은 기존 안정 정렬 기준으로 순서를 확정

공개 목록의 단일 `basePrice`에는 공사 NOTICE 값만 유지한다. 물품·용역 값을 임의로 넣지 않는다.

### 8.3 관리자 상태

- base amount collection state는 collection state의 완전 snapshot과 최신 target을 사용한다.
- 다중 분류 중 하나의 source payload를 공고 전체 성공 근거로 임의 선택하지 않는다.
- 이전 성공 값이 있고 현재 시도가 실패하면 stale 값과 실패 상태를 함께 반환한다.
- 품질 판단의 “공개 상태인데 기초금액 없음”은 공사 NOTICE와 물품·용역 분류 값을 구분한다.

## 9. 책임 분리

### 9.1 Classification catalog

- application query model과 selection policy
- 조회 전용 output port
- catalog persistence adapter

공통 분류 소유권과 observedAt만 담당한다.

### 9.2 Base amount query

- Controller: HTTP 입력을 query로 변환하고 response mapper 호출
- Query service: 공고 업무 유형, catalog, collection state와 availability 조합
- Query adapter: collection state와 활성 공식 값 조회
- Availability policy: complete snapshot과 observedAt 비교
- Response mapper: application result를 공개 DTO로 변환

### 9.3 Purchase item과 bid result

기존 query service와 persistence adapter를 유지하되 selection을 명시적인 query 객체로 전달한다. 공통 catalog를 직접 SQL로 복제하지 않는다.

### 9.4 Admin

기존 독립 facts reader 구조를 유지한다. 기초금액 summary reader가 page의 공고 ID 집합을 batch 조회하고, 목록 service는 결과를 response metadata로 조립한다. 공고별 반복 SQL을 만들지 않는다.

## 10. 트랜잭션과 성능

- 분류 소유권 검증과 선택 section 조회는 같은 `readOnly + REPEATABLE_READ` transaction에서 수행한다.
- 관리자 목록 batch facts 조회는 기존 read-only transaction을 유지한다.
- 외부 HTTP 호출과 원문 JSON parsing은 없다.
- 공통 catalog는 한 공고 section 조회에서는 한 번만 읽는다.
- 관리자 목록은 page의 공고 ID 집합을 batch query하며 N+1을 만들지 않는다.
- 분류 정렬은 숫자 의미를 보존한다. 문자열 사전식으로 `10`이 `2`보다 앞서지 않게 한다.
- 기존 공고 목록 count query에 분류 join을 직접 추가해 row를 증폭시키지 않는다.

## 11. 오류 계약

- 잘못된 공고 ID, page, size, `bidClsfcNo`: 기존 C001 입력 오류
- 활성 공고 없음: 404
- 현재 공고에 속하지 않는 분류: 404
- 공사에 분류 query 전달: C001
- 저장 enum, scope/identity, snapshot pair와 관찰 증거 불변식 위반: C006
- 정상적인 값 없음, 미수집, 원천 미제공와 stale: HTTP 오류가 아니라 상태가 포함된 200

## 12. 변경 파일 경계

allowed_files:

- `mate-api/src/main/java/**/baseamount/**` 조회 경계
- 신규 공통 classification 조회 경계
- `mate-api/src/main/java/**/purchaseitem/**` 조회·표시 경계
- `mate-api/src/main/java/**/bidresult/**` 공개 조회 경계
- `mate-api/src/main/java/**/adminnotice/**`
- 공고 public/admin web DTO, controller와 mapper
- 관련 persistence query adapter와 기존 fixture
- `implementation_plan.md`

Production command, ingestion, scheduler와 DB migration은 변경하지 않는다.

## 13. 병렬 구현 경계

MAT-115는 MAT-110 schema만 읽고 신규 migration을 만들지 않는다. MAT-114와 병렬 구현하되 다음 경계를 지킨다.

- MAT-114: 원문 접수, businessType 저장, normalization, whole-set reconcile, 재확인·수동 claim
- MAT-115: 조회 전용 port, policy, adapter와 web response
- MAT-115는 MAT-114의 미병합 production 타입을 import하지 않는다.
- MAT-114 병합 뒤 `businessType` 컬럼과 생성 jOOQ 모델 정합성을 최신 main에서 다시 확인한다.
- 공통 파일 충돌이 생기면 양쪽 기능을 섞어 해결하지 않고 승인 계획의 소유 책임에 따라 병합한다.

## 14. 위험과 방어

risk_checks:

- 공사 raw `bidClsfcNo=0`이 공개 응답에 노출되지 않는가
- 다른 공고의 같은 분류번호가 소유권 검증을 통과하지 않는가
- soft-delete 값·품목·결과가 catalog에 포함되지 않는가
- WINDOW 관찰만으로 `SOURCE_NOT_PROVIDED`를 단정하지 않는가
- complete snapshot보다 늦게 발견된 분류가 미제공으로 오인되지 않는가
- stale 이전 성공 값이 현재 실패 때문에 숨겨지지 않는가
- 구매품목 summary와 pagination이 선택 분류 범위와 일치하는가
- 선택 분류가 기초금액·구매품목·개찰결과에 동일하게 적용되는가
- 관리자 목록 sub-row가 공고 pagination을 변경하지 않는가
- BASE_PRICE 필터와 정렬이 다중 분류에서 비결정적이지 않은가
- 규격서 참조 문구를 실제 inline 규격으로 오인하지 않는가
- 관리자 page에서 N+1 query가 생기지 않는가

## 15. 구현 자가 점검

- Controller에 availability, catalog와 규격 판정 정책이 들어가지 않는다.
- 공통 catalog SQL과 소유권 규칙을 세 section이 복제하지 않는다.
- Base amount query service가 persistence row 조립까지 맡지 않는다.
- Admin facts reader는 batch 조회를 유지하고 목록 service에 jOOQ가 역류하지 않는다.
- null을 화면 문구로 추론하게 하지 않고 Backend enum으로 이유를 전달한다.
- 새·변경 production 함수의 한국어 KDoc과 비직관적인 상태 비교 이유를 확인한다.
- 긴 함수, 혼합 책임, 중복 분기와 서로 다른 시간 의미의 혼용 여부를 implementation-self-audit로 점검한다.

## 16. 구현 중 검증

구체적인 테스트 시나리오와 테스트 매트릭스는 이 계획에서 미리 지정하지 않는다. 구현 workflow는 기본 실행 가능성과 관련 회귀를 확인하고, test workflow가 승인 계약과 실제 diff를 독립적으로 분석한다.

```bash
.agents/bin/gradle-safe clean compileKotlin
.agents/bin/gradle-safe compileTestKotlin
.agents/bin/gradle-safe test --tests '*BaseAmount*'
.agents/bin/gradle-safe test --tests '*PurchaseItem*'
.agents/bin/gradle-safe test --tests '*BidNotice*Query*'
.agents/bin/gradle-safe test --tests '*MateApiApplicationTests'
.agents/bin/gradle-safe ktlintCheck
git diff --check
.agents/bin/workflow check
```

모든 Backend Gradle 실행은 `.agents/bin/gradle-safe`를 사용한다. 공통 lock이 사용 중이면 기다리고 두 번째 Gradle JVM이나 Testcontainers 세션을 시작하지 않는다.

## 17. 완료 조건

done_when:

- 기초금액 API가 공사 NOTICE와 물품·용역 CLASSIFICATION을 구분한다.
- query 생략 시 알려진 분류를 모두 반환하고 임의 대표값을 선택하지 않는다.
- query 존재 시 같은 공고의 분류만 선택한다.
- 완전 snapshot과 observedAt으로 `NOT_EVALUATED`와 `SOURCE_NOT_PROVIDED`를 구분한다.
- 구매품목과 개찰결과가 같은 optional `bidClsfcNo` 선택 계약을 사용한다.
- 구매품목 규격 상태가 세 가지 명시적 enum으로 반환된다.
- 관리자 목록은 공고 수 pagination을 유지하면서 분류별 기초금액 요약을 제공한다.
- 다중 분류 BASE_PRICE 필터와 정렬 기준이 적용된다.
- 실패·부분 실패·stale은 section 상태로 전달되고 이전 정상 값은 유지된다.
- 관련 구현 검증과 workflow check가 통과한다.

## 18. Rollback

DB migration이 없으므로 MAT-115의 조회 port, service, adapter, DTO와 controller 변경을 함께 revert한다. MAT-114가 수집한 분류별 공식 값은 삭제하지 않으며, 조회 API만 이전 상태로 되돌린다.

## 19. Wiki Update Check

분류 catalog와 complete snapshot 대비 availability 판정은 공고 section 전반에 재사용 가능성이 있다. 구현과 독립 test/review에서 계약이 안정적임이 확인되면 “여러 비동기 section이 공유하는 선택 key와 값 없음 상태”를 Wiki 후보로 제안하되, 이번 구현에서 문서를 선반영하지 않는다.
