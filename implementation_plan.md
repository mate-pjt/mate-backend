# MAT-61 물품·용역 구매품목 저장·조회

```yaml
status: approved
readiness: ready
active_track: MAT-61-purchase-item-sections
linear_issue: MAT-61
repo: mate-backend
workflow: design
phase: approved
owner: design
baseline: origin/main@2f602aa
cross_repo_issue: MAT-62
```

## 0. 한눈에 보는 결정

이번 작업은 업무별 공고 상세 전체를 한 번에 구현하지 않는다. 물품·용역 상세 화면에서 공통으로 필요한 **구매대상 품목**을 첫 번째 독립 section으로 완성한다.

```text
BID_NOTICE_LIST 완료
-> 현재 Run의 GOODS·SERVICE 공고를 immutable target snapshot으로 저장
-> 물품·용역 구매품목 Window 원문 접수
-> 공통 Processing Job이 원문을 비동기 처리
-> Window에서 확인되지 않은 target은 공고번호 단건 원문으로 보완
-> 모든 Job과 target outcome이 terminal
-> Run별 임시 정규화 결과를 공고별 현재 목록으로 일괄 반영
-> PURCHASE_ITEM operation 완료
```

핵심 계약은 다음과 같다.

- 한 API 페이지 원문 한 건과 Processing Job 한 건은 1:1이다.
- 한 target은 현재 Run에 포함된 물품 또는 용역 공고 한 건이다.
- Window 응답 한 페이지는 여러 target의 품목을 포함할 수 있고, 한 target의 품목은 여러 페이지에 걸칠 수 있다.
- worker는 페이지 처리 시 현재 품목 목록을 바로 교체하지 않고 Run별 staging에 누적한다.
- 전체 목록 교체는 operation complete transaction에서만 수행한다.
- 행의 source key는 `bidNoticeId + bidClsfcNo + prdctSno`다. 분류번호나 순번이 바뀌면 기존 행을 억지로 같은 상품으로 추정하지 않고 삭제와 신규 행으로 처리한다.
- 느린 과거 Run은 `sourceVersionAt`, 같은 버전에서는 더 나중 target ID를 기준으로 최신 목록을 덮어쓰지 못한다.
- 정상 0건은 기존 목록을 비우고 `NO_ROWS`, 수집 실패는 기존 목록을 유지하고 `FETCH_FAILED`다.

## 1. 목적과 비목표

### 1.1 목적

- 물품·용역 구매대상 품목 API 원문을 requestKey 기준으로 멱등 보존한다.
- 신규 원문을 공통 Processing Job과 같은 transaction에서 저장하고 commit 이후 비동기로 처리한다.
- 현재 Run에서 실제로 처리해야 하는 공고를 target snapshot으로 확정한다.
- Window 대량 수집과 공고번호 단건 보완 결과를 같은 target outcome으로 집계한다.
- 여러 페이지의 정규화 결과를 모은 뒤 공고별 현재 품목 목록을 whole-set reconciliation한다.
- 과거 Run과 재시도가 최신 section을 되돌리지 못하게 한다.
- 기존 기본 상세 응답과 분리된 구매품목 section 조회 API를 제공한다.
- 관리자가 한 공고의 구매품목을 즉시 비동기 재수집할 수 있는 Backend 계약을 제공한다.

### 1.2 비목표

- 공사 전용 내역서·공종 상세
- 첨부파일, 공고문 미리보기, 정정 이력, 개찰·낙찰 결과
- 화면 구현과 FCM 완료 알림
- 품목명·규격을 이용한 추측성 동일 상품 매칭
- 면허제한·참가가능지역을 새 snapshot 구조로 리팩터링
- AI 품목 분류와 추천 처리

## 2. 도메인 용어와 책임

### 2.1 Source payload

나라장터 구매품목 API 응답 한 페이지를 원문 그대로 저장한 행이다. 공고 한 건이 아니라 여러 공고의 품목 row가 묶인 페이지일 수 있다.

### 2.2 Processing Job

원문 한 건의 실행 장부다. `RECEIVED`, `PROCESSING`, retry와 terminal 상태, token 소유권, item 처리 건수를 공통 Job 테이블이 소유한다.

### 2.3 Collection target

이번 `PURCHASE_ITEM` operation이 결론을 내야 하는 공고 한 건이다. target의 선택 정보는 생성 후 교체하지 않는다.

```text
collectionRunId
bidNoticeId
businessType = GOODS | SERVICE
selectedSourceVersionAt
directRequestKey
```

### 2.4 Current section

사용자 조회에 제공되는 공고별 최신 구매품목 목록과 상태다. Run별 staging과 분리하며 오직 최신 우선순위 검증을 통과한 target만 갱신한다.

## 3. Collection Run과 target snapshot

`NaraCollectionRunOperation`에 `PURCHASE_ITEM`을 추가한다. Pipeline은 Run 생성 시 해당 operation을 등록하지만 target은 공고 목록이 완료된 뒤 생성한다.

### 3.1 Snapshot API

```http
POST /internal/v1/nara/collection-runs/{collectionRunId}/operations/PURCHASE_ITEM/targets
```

요청 body는 없다. Backend가 같은 Run의 활성 `nara_collection_run_notices`를 기준으로 `bid_notices.bid_type IN (GOODS, SERVICE)`인 공고를 직접 선택한다.

성공 응답은 `201 Created`, 동일한 target 집합의 재호출은 `200 OK`와 `duplicate=true`를 반환한다.

```json
{
  "collectionRunId": 200,
  "operation": "PURCHASE_ITEM",
  "selectedTargetCount": 4,
  "goodsTargetCount": 3,
  "serviceTargetCount": 1,
  "duplicate": false
}
```

등록 transaction은 다음 순서를 사용한다.

```text
Collection Run과 PURCHASE_ITEM operation 잠금
-> BID_NOTICE_LIST가 terminal인지 검증
-> 같은 Run의 GOODS·SERVICE 공고를 ID 순서로 조회
-> 기존 snapshot 존재 여부 확인
-> target 일괄 저장
```

같은 Run 재등록 시 기존 target과 새로 계산한 target의 `bidNoticeId`, `businessType`, 선택 버전이 정확히 같아야 멱등 성공이다. 일부 추가·누락·변경된 집합은 C006 정합성 오류로 거부한다. target 0건은 정상이며 빈 snapshot으로 확정한다.

## 4. DB 계약

V31 migration에서 다음 구조를 추가·확장한다. 기존 운영 데이터의 값을 추측해 backfill하지 않는다.

### 4.1 공통 enum과 Job 제약

- `NaraCollectionRunOperation.PURCHASE_ITEM`
- `NaraSourcePayloadType.PURCHASE_ITEM`
- 물품 구매품목 source operation
- 용역 구매품목 source operation
- 구매품목 조회 기준 `REGISTERED_AT`, `BID_NOTICE_NO`

공통 Job의 결합 제약은 다음을 보장한다.

```text
payloadType=PURCHASE_ITEM
-> collectionOperation=PURCHASE_ITEM
-> businessType IN (GOODS, SERVICE)
-> queryType IN (REGISTERED_AT, BID_NOTICE_NO)
```

Window 페이지의 논리 중복은 `Run + operation + businessType + queryType + pageNo`로 막는다. 단건 보완에서 target의 `directRequestKey`는 target별 고정 seed다. 각 페이지 원문의 전역 requestKey는 정확히 `${directRequestKey}:page=${pageNo}`로 파생하고, 원문 테이블의 target/page 제약도 함께 사용해 서로 다른 target과 여러 페이지가 충돌하지 않게 한다.

### 4.2 원문과 실패

`bid_notice_purchase_item_source_payloads`

- requestKey, source operation, request params, payload JSON, fetchedAt
- collectionRunId, collectionOperation, businessType, queryType, pageNo
- direct query일 때 collectionTargetId
- itemCount, processingJobId
- Job과 1:1, requestKey unique

`bid_notice_purchase_item_source_failures`

- sourcePayloadId, itemIndex
- 식별 가능한 경우 collectionTargetId
- errorCode, errorField, errorMessage, rawItemJson
- 기존 원문 실패 행과 같은 멱등 upsert 및 해결 상태 계약

`bid_notice_purchase_item_collection_failure_events`

- targetId와 canonical requestKey
- 나라장터 최종 호출 실패 유형과 안전한 오류 요약
- HTTP URL, serviceKey, 원문 전체는 저장하지 않음
- 같은 target의 같은 실패 보고는 멱등

실패 보고 endpoint:

```http
POST /internal/v1/nara/bid-notice-purchase-items/collection-failures
```

### 4.3 Target과 원문 연결

`bid_notice_purchase_item_collection_targets`

- immutable 선택 정보: Run, notice, businessType, selectedSourceVersionAt, directRequestKey
- outcome: `PENDING`, `SOURCE_RECEIVED`, `EXTERNAL_FAILED`
- 단건 조회일 때 expectedDirectPayloadCount
- externalFailureEventId, resolvedAt
- applyResult: `PENDING`, `APPLIED`, `SUPERSEDED`, `FAILED_RETAINED`
- `(collection_run_id, bid_notice_id)` unique
- directRequestKey unique

모든 direct page는 같은 양의 `targetPageCount`를 보내야 한다. Backend는 첫 direct page 접수 시 이를 `expectedDirectPayloadCount`로 고정하고, 이후 page의 값과 범위, 파생 requestKey를 검증한다.

`bid_notice_purchase_item_target_payloads`

- targetId, sourcePayloadId
- 한 target이 여러 페이지 원문과 연결되고 한 Window 원문이 여러 target과 연결되는 다대다 증거
- `(target_id, source_payload_id)` unique

target row를 먼저 `FOR UPDATE`로 잠근 뒤에만 source outcome 또는 external failure outcome을 확정한다. target의 terminal outcome은 `SOURCE_RECEIVED`와 `EXTERNAL_FAILED` 중 하나만 가질 수 있다. 다만 원문 연결 행은 실행 증거이므로 단건 여러 페이지 중 후속 페이지 호출이 실패한 경우에도 이미 접수된 앞 페이지 원문 연결을 삭제하지 않는다. 이때 target outcome은 `EXTERNAL_FAILED`이고 staging은 현재 목록에 반영하지 않는다.

단건 원문은 첫 접수에서 전체 `expectedDirectPayloadCount`를 저장하고 이후 페이지도 같은 값을 보내야 한다. 성공적으로 처리된 target 원문 연결 수가 expected count에 도달했을 때만 `SOURCE_RECEIVED`로 확정한다. 일부 페이지만 도착한 상태를 정상 성공으로 계산하지 않는다.

### 4.4 Staging과 현재 목록

`bid_notice_purchase_item_staging_rows`

- targetId, sourcePayloadId, source item index
- bidClsfcNo, prdctSno와 정규화된 품목 필드
- Run 처리 중 결과를 모으는 임시 정규화 영역
- 같은 source row의 재시도는 멱등

`bid_notice_purchase_items`

- bidNoticeId
- source key: bidClsfcNo, prdctSno
- 품목분류번호·이름, 세부품명번호·이름, 규격
- 수량, 단위, 단가
- 납품기한·일수·장소·조건
- 마지막으로 반영한 sourcePayloadId와 targetId
- soft delete
- 활성 unique: `(bid_notice_id, bid_clsfc_no, product_sequence_no)`

`bid_notice_purchase_item_section_states`

- bidNoticeId unique
- status: `HAS_ROWS`, `NO_ROWS`, `FETCH_FAILED`
- appliedSourceVersionAt, appliedTargetId
- lastSuccessfulCollectedAt, lastAttemptedAt
- last collectionRunId와 안전한 오류 요약

상태 행이 없으면 조회에서 `UNKNOWN`으로 해석한다. 구매품목은 버전 우선순위와 마지막 성공 시각을 소유해야 하므로 기존 범용 상태 테이블에 target 전용 컬럼을 억지로 추가하지 않고 전용 section state를 둔다. 상태 값은 기존 `BidNoticeEnrichmentStatus`를 재사용한다.

## 5. 원문 접수 API와 멱등성

```http
POST /internal/v1/nara/bid-notice-purchase-items/source-payloads
```

기존 원문 envelope를 따른다.

```json
{
  "source": "NARA",
  "operation": "getBidPblancListInfoThngPurchsObjPrdct",
  "collectionMode": "INCREMENTAL",
  "requestKey": "...",
  "requestParams": {},
  "payloadJson": {},
  "fetchedAt": "...",
  "collectionRunId": 200,
  "collectionOperation": "PURCHASE_ITEM"
}
```

접수 순서:

```text
operation·businessType·queryType·pageNo·target 검증
-> PURCHASE_ITEM operation 잠금
-> requestKey 기존 Job 조회
-> 중복이면 논리 요청 전체 일치 검증 후 기존 결과 반환
-> 신규 Job과 원문 JSON 저장
-> commit
-> AFTER_COMMIT Job ID dispatch
```

신규 응답은 `201 Created`, 정상 중복은 `200 OK`다. HTTP 성공은 원문과 Job의 안전한 접수만 의미하고 품목 정규화 완료를 의미하지 않는다.

Window 원문은 targetId가 없어야 한다. `BID_NOTICE_NO` 단건 원문은 Backend가 발급한 targetId와 directRequestKey가 반드시 일치해야 한다. target에 저장된 공고번호·차수와 다른 단건 응답 row는 해당 item 실패로 기록한다.

단건 원문의 request metadata에는 `targetPageCount`가 필수다. 같은 target의 모든 페이지는 동일한 양의 값을 사용하며 pageNo는 `1..targetPageCount` 범위여야 한다. target의 `directRequestKey`는 고정 seed이고 페이지 원문의 requestKey는 정확히 `${directRequestKey}:page=${pageNo}`여야 한다.

## 6. 비동기 Job 처리

패키지는 기존 MAT-48 구조에 맞춰 `application/service/bid/purchaseitem` 아래 `parser`, `job`, `event`로 나눈다.

```text
dispatcher
-> coordinator가 UUID processing token으로 Job 선점
-> handler가 processingJobId로 원문 조회
-> transaction 밖에서 JSON 파싱·target 매칭·정규화
-> 짧은 REQUIRES_NEW finalizer
   -> Job row와 현재 token 잠금·재검증
   -> target/source 연결
   -> staging row와 item 실패 저장
   -> Job terminal 상태와 건수 저장
```

기존 Job policy, timeout, 최대 시도, recovery scheduler를 그대로 사용하고 `PURCHASE_ITEM` handler·policy만 등록한다. token을 잃은 worker는 staging, target outcome, 실패 행과 Job 상태를 어떤 것도 변경하지 못한다.

### 6.1 Row 매칭과 건수

Window row는 `bidNtceNo + bidNtceOrd + businessType`으로 같은 Run의 target을 찾는다.

- target에 포함된 정상 row: succeeded
- 현재 Run target 밖 row: excluded
- target을 식별했지만 필수 키나 값이 잘못된 row: failed
- 업무 유형 불일치: item failure

Job item 등식은 기존 공통 계약을 유지한다.

```text
itemCount = succeededItemCount + failedItemCount + excludedItemCount
```

단건 응답이 정상 0건이면 request metadata의 targetId를 source payload와 연결하고 staging row 없이 `SOURCE_RECEIVED`로 확정한다. Window 0건은 특정 target의 0건 증거가 아니므로 어떤 target도 해결하지 않는다.

## 7. 품목 행 식별과 전체 목록 반영

### 7.1 Source key

나라장터가 제공하는 다음 조합을 원문 행 식별자로 사용한다.

```text
bidNoticeId + bidClsfcNo + prdctSno
```

이 값은 현실 세계 상품의 영구 ID가 아니다. 품목명과 규격이 같더라도 분류번호나 순번이 달라지면 같은 상품이라고 추측하지 않는다.

```text
기존: 분류 1, 순번 1, 노트북
신규: 분류 1, 순번 3, 노트북

-> 기존 key soft delete
-> 신규 key insert
```

같은 target·같은 source key의 정규화 결과가 여러 페이지에서 완전히 같으면 하나로 합친다. 값이 다르면 배열 순서나 마지막 페이지를 임의로 선택하지 않고 원문 계약 모순으로 operation 완료를 거부한다.

### 7.2 최신 우선순위

target 생성 시 `bid_notices.source_version_at`을 `selectedSourceVersionAt`으로 복사한다. section state의 마지막 반영 기준과 다음 순서로 비교한다.

```text
1순위: selectedSourceVersionAt
2순위: targetId
```

- 더 최신 source version: 반영
- 더 오래된 source version: `SUPERSEDED`, 현재 목록과 상태 변경 없음
- 같은 source version: 더 큰 targetId만 반영
- 같은 target 재시도: 멱등
- legacy NULL version끼리: targetId 비교
- 현재가 non-null이고 incoming이 NULL: 과거로 보고 반영하지 않음
- 현재가 NULL이고 incoming이 non-null: incoming 반영

따라서 느린 과거 Run이 나중에 complete되더라도 최신 품목을 삭제하거나 되돌릴 수 없다. 같은 공고 버전을 나중에 관리자가 재수집하면 더 큰 targetId가 이겨 API 반영 지연을 보완할 수 있다.

### 7.3 Whole-set reconciliation

페이지 finalizer는 staging에만 저장한다. 모든 Window와 단건 원문이 처리된 뒤 operation complete transaction에서 target을 ID 순서로 잠그고 다음을 수행한다.

```text
external failure 또는 target 관련 item failure
-> 현재 품목 유지
-> section status=FETCH_FAILED
-> applyResult=FAILED_RETAINED

정상 source outcome + staging 0건
-> 기존 활성 품목 soft delete
-> section status=NO_ROWS
-> applyResult=APPLIED

정상 source outcome + staging 존재
-> 같은 key update
-> 신규 key insert
-> 새 집합에 없는 기존 key soft delete
-> section status=HAS_ROWS
-> applyResult=APPLIED

과거 우선순위
-> 목록과 section state 유지
-> applyResult=SUPERSEDED
```

JSON 파싱은 이미 transaction 밖에서 끝났으며 complete transaction은 DB staging 검산과 정렬된 batch insert/update/soft-delete만 수행한다. target과 공고를 ID 순서로 잠가 동시 complete와 수동 재수집의 lock 순서를 안정화한다. 중간 target까지만 commit하지 않고 operation 상태와 함께 전부 rollback한다.

## 8. 두 단계 readiness와 미해결 target

기존 readiness API를 확장한다.

```http
GET /internal/v1/nara/collection-runs/{collectionRunId}/operations/PURCHASE_ITEM/readiness
```

`targetSummary`는 다음을 반환한다.

```text
selectedTargetCount
sourcePayloadReceivedTargetCount
externalCallFailedTargetCount
missingTargetCount
```

`readyToComplete=true` 조건:

```text
pendingPayloadCount == 0
failedPayloadCount == 0
missingTargetCount == 0
```

target 0건과 Job 0건은 정상적으로 true다. `PARTIALLY_PROCESSED` Job과 external failure target은 terminal이므로 완료 자체는 허용하지만 최종 operation 상태 계산에는 실패로 반영한다.

공통 Job 상태에서 `FAILED`는 원문 envelope 또는 페이지 자체를 신뢰 가능한 item 결과로 확정하지 못한 경우다. `PURCHASE_ITEM`은 원문 페이지 처리를 끝냈지만 item-level 실패만 존재해 성공 item이 0인 경우에도 `PARTIALLY_PROCESSED`로 기록한다. 이 예외는 `PURCHASE_ITEM`에만 적용하며 기존 payload type은 성공 item과 실패 item이 모두 있어야 `PARTIALLY_PROCESSED`다. terminal 건수 등식은 모든 경우 그대로 유지한다.

Window 단계가 끝났는지는 Airflow가 모든 Window POST task 종료를 보장한 뒤 `pendingPayloadCount==0`으로 판단한다. 이 시점에는 `missingTargetCount>0`이어도 정상이다.

미해결 조회:

```http
GET /internal/v1/nara/collection-runs/{collectionRunId}/operations/PURCHASE_ITEM/unresolved-targets?limit=1000
```

자동 Run의 미해결 target 응답 상한은 Airflow 3.2.1 기본 `max_map_length=1024` 안에서 안전하게 동적 매핑할 수 있도록 1000건으로 고정한다. Pipeline은 `limit=1000` query parameter를 명시하고 응답의 `limit=1000`을 검증한다. Backend는 `limit`을 필수로 받아 `1..1000`만 허용하고 DB에서 `limit + 1`까지 확인한다. 요청 limit을 초과하면 목록을 잘라 반환하지 않고 명시적인 계약/시스템 한계 오류로 거부하며 Pipeline은 이를 operation failure로 종결한다. 이번 Slice에는 범용 pagination이나 backfill loop를 추가하지 않는다.

Backend는 같은 transaction snapshot에서 활성 Window Job의 pending·failed 상태를 재검사한다.

- pending 존재: 아직 누락을 확정할 수 없으므로 거부
- 최종 FAILED Job 존재: 단건 보완으로 숨기지 않고 거부
- 모두 terminal: outcome이 `PENDING`인 target을 ID 순서로 반환

응답에는 targetId, bidNoticeId, bidNtceNo, bidNtceOrd, businessType, canonical directRequestKey만 포함한다. 원문 JSON은 포함하지 않는다.

## 9. Complete와 operation 상태

`NaraCollectionRunPersistenceAdapter`의 operation 완료 분기에 `PURCHASE_ITEM`을 추가하되, 정규화와 reconciliation 책임은 구매품목 전용 port/adapter에 둔다. complete는 기존 Run·operation 잠금과 같은 transaction에서 target summary와 Job readiness를 다시 검증한 뒤 전용 reconciliation을 호출한다.

최종 상태:

```text
target 0건
-> COMPLETED

모든 target 정상 HAS_ROWS/NO_ROWS/SUPERSEDED
-> COMPLETED

정상 target과 FETCH_FAILED target 혼재
또는 item 일부 실패 존재
-> PARTIALLY_FAILED

정상 반영 target 없이 모든 target 실패
-> FAILED

pending target, pending Job, 최종 FAILED Job
-> complete 거부, operation 상태 변경 없음
```

FAILED target이 있더라도 실패 결과가 명시적으로 저장돼 `missing=0`이면 complete 호출은 가능하다. operation의 terminal 상태가 실패 정도를 표현한다.

## 10. 사용자 section 조회

기존 `GET /api/v1/bid-notices/{id}`에 품목 전체를 추가하지 않는다.

```http
GET /api/v1/bid-notices/{bidNoticeId}/purchase-items?page=0&size=50
```

응답은 `CommonResponse`로 감싼다.

```json
{
  "bidNoticeId": 42,
  "businessType": "GOODS",
  "status": "HAS_ROWS",
  "sourceVersionAt": "2026-08-07T10:00:00+09:00",
  "lastSuccessfulCollectedAt": "2026-08-07T10:03:21+09:00",
  "summary": {
    "itemCount": 2,
    "totalQuantity": 30,
    "totalAmount": 108266400,
    "minUnitPrice": 54133200,
    "maxUnitPrice": 54133200
  },
  "items": [],
  "page": 0,
  "size": 50,
  "totalElements": 2,
  "totalPages": 1
}
```

- 상태 행 없음: `UNKNOWN`, 빈 목록
- `HAS_ROWS`: 현재 활성 목록
- `NO_ROWS`: 빈 목록
- `FETCH_FAILED`: 마지막 정상 목록을 그대로 반환하고 실패 상태를 함께 표시
- 공사 공고: 구매품목 section 비지원 입력 오류
- 삭제되거나 없는 공고: 기존 공고 조회 오류 계약

`totalAmount` 등 합계는 nullable source 값을 안전하게 집계하며 값이 불완전하면 거짓 0을 만들지 않는다.

## 11. 관리자 재수집

화면 구현과 알림은 제외하지만 실제 재수집 command는 이번 범위에 포함한다. 기존 기초금액 수동 수집의 요청 저장, AFTER_COMMIT Airflow trigger와 claim 패턴을 재사용하되, purchase-item PENDING trigger recovery는 Backend가 소유한다.

```http
POST /api/v1/admin/nara/purchase-item-collection-requests
```

요청은 bidNoticeId와 idempotencyKey를 받으며 관리자 actor를 감사 정보로 저장한다. Backend는 물품·용역 공고를 검증하고 `MANUAL_REPAIR` Run, `PURCHASE_ITEM` operation, 단일 target을 생성한 뒤 `202 Accepted`를 반환한다.

응답은 `requestId`, `manualExecutionId`, `status`, `collectionRunId`, `collectionTargetId`, `duplicate`를 반환한다. 같은 idempotencyKey의 같은 공고 요청과 같은 공고의 활성 요청은 기존 요청으로 멱등 응답하고, 같은 idempotencyKey를 다른 공고에 사용하면 충돌로 거부한다.

```text
request transaction commit
-> AFTER_COMMIT listener
-> Airflow REST API로 purchase item 전용 manual DAG 제출
-> transient trigger 실패 시 PENDING과 nextRetryAt 유지
-> Backend trigger recovery scheduler가 최대 50개 제출 가능 request ID snapshot 조회
-> DB transaction과 row lock 밖에서 같은 Airflow trigger client로 재제출
```

manual DAG는 `schedule=None`을 유지한다. Airflow DAG Run ID는 `mate-purchase-item-manual-{requestId}-g{triggerGeneration}`이고 DAG conf는 `{"requestId": requestId, "triggerGeneration": triggerGeneration}`다. 같은 generation 재제출은 같은 DAG Run ID를 사용하며 Airflow `409 Conflict`는 기존 제출 성공으로 취급한다. 연결 오류, 408, 429와 5xx 등 일시 실패는 요청을 `PENDING`과 `nextRetryAt`으로 보존하고, 영구 4xx는 요청과 operation을 `FAILED`로 확정한다. stale PROCESSING 복구만 generation을 증가시킨다. 다중 Backend 서버의 중복 scheduler 실행은 기존 DB time 기반 ShedLock으로 제한한다. base-amount와 purchase-item은 기능별 DAG ID와 request contract를 분리한다.

PENDING trigger recovery와 stale PROCESSING recovery는 별도 scheduler 메서드와 lock을 사용한다. 전자는 비잠금 ID snapshot 조회와 외부 제출만 담당하고, 후자는 30분 이상 stale한 현재 token을 row lock으로 검증해 Job/target 상태에 따라 complete, failure 또는 PENDING 복구를 수행한다.

수동 요청 상태는 `PENDING`, `PROCESSING`, `SUCCEEDED`, `NO_DATA`, `FAILED`다. purchase-item은 여러 페이지 Job을 만들 수 있으므로 수동 요청은 단일 target과 연결하고 processing Job과 1:1로 연결하지 않는다. 원문은 감사용 `manualCollectionRequestId`만 저장하며 과거 manual token을 저장하거나 Backend finalizer fencing에 사용하지 않는다.

Airflow가 사용하는 내부 계약은 기존 기초금액 수동 수집 모양을 따르되 pending 목록 조회는 제공하지 않는다. 제출과 재제출은 Backend 책임이며 Pipeline은 DAG conf의 `requestId`와 `triggerGeneration`으로 claim한다.

```http
POST /internal/v1/nara/purchase-item-collection-requests/{requestId}/claim
POST /internal/v1/nara/purchase-item-collection-requests/{requestId}/complete
POST /internal/v1/nara/purchase-item-collection-requests/{requestId}/failure
```

claim body는 `{"triggerGeneration": 1}` 형식이다. 현재 generation이고 trigger 상태가 `SUBMITTED`일 때만 processing token을 발급한다. claim 성공 응답은 `triggerGeneration`, `collectionRunId`, `collectionMode=MANUAL_REPAIR`, `collectionOperation=PURCHASE_ITEM`, `collectionTargetId`, 공고번호·차수, `businessType`, 공식 `sourceOperation`, `directRequestKey`, `processingToken`을 반환한다. 과거 generation 또는 미제출 DAG는 `claimed=false`와 nullable 실행 필드를 반환한다.

Airflow의 새 원문 접수, target 외부 실패, 수동 complete와 orchestration failure에는 `manualCollectionRequestId`와 현재 `manualProcessingToken`을 요구한다. stale token 명령은 어떤 상태도 바꾸지 않는다. 현재 token으로 접수된 immutable raw/Job은 이후 요청이 재claim되더라도 공통 Job `processingToken`만 검증해 staging과 Job terminal까지 완료한다. 새 token으로 같은 page requestKey를 다시 보내면 같은 수동 요청·Run·target·page 계약을 검증하고 기존 raw/Job을 멱등 반환한다.

수동 complete는 token 검증 후 같은 transaction에서 readiness, target 완결성, whole-set reconcile, operation terminal과 manual request terminal을 확정한다. `HAS_ROWS`는 `SUCCEEDED`, 정상 0건은 `NO_DATA`, 외부 실패나 item 실패로 기존 목록을 유지하면 `FAILED`다. target 외부 실패를 먼저 보고한 뒤 수동 complete를 호출한다. orchestration failure는 수동 failure endpoint가 operation과 request를 원자적으로 `FAILED` 처리한다. Job finalizer는 manual request terminal을 직접 변경하지 않고 Job/target 결과까지만 저장하며, Job 최종 실패는 현재 worker의 failure callback 또는 recovery가 정리한다. FCM/toast 완료 알림은 MAT-70 후속 범위다.

## 12. 오류와 보안

- 지원하지 않는 business type/source operation/query type: 입력 오류
- requestKey를 다른 논리 요청에 재사용: C006
- Window 원문에 targetId 존재 또는 단건 원문에 targetId 누락: 입력 오류
- target과 공고번호·차수·업무 유형 불일치: item failure 또는 요청 정합성 오류
- 같은 source key의 서로 다른 정규화 결과: operation complete 거부
- 원문 전체 envelope 파싱 불가: Job 최종 실패
- item 일부 오류: 정상 staging 보존, target은 기존 목록 유지, operation 부분 실패 가능
- Processing Job 최종 실패: complete 불가
- processing token 불일치: 어떤 결과도 저장하지 않음
- serviceKey, Airflow token, raw payload와 전체 외부 URL은 일반 로그·응답에 노출하지 않음
- 관리자 재수집은 기존 ADMIN 권한과 actor 감사 기록을 사용

## 13. 구현 Slice

### Slice 1: `mat-61-purchase-item-automatic-section`

DB, operation과 Job type, target snapshot, 원문 접수, handler/parser/staging, 두 단계 readiness, 미해결 target, complete reconciliation과 사용자 section 조회까지 자동 수집 수직 흐름을 완성한다.

이 Slice는 Pipeline MAT-62 자동 수집이 연결될 수 있는 실행 가능한 Backend 계약으로 끝난다. Job type만 추가하거나 staging만 저장하고 complete할 수 없는 중간 상태를 완료로 인정하지 않는다.

### Slice 2: `mat-61-purchase-item-manual-recollection`

관리자 요청 저장, 멱등성, Airflow trigger/recovery, 내부 claim 계약을 기존 자동 target과 연결한다. Slice 1의 처리 흐름을 재사용하며 별도 정규화 경로를 만들지 않는다.

두 Slice는 각각 컴파일되고 Spring context가 시작되는 상태로 종료한다.

## 14. 변경 예상 영역

- Flyway V31과 jOOQ 생성 모델
- Collection Run operation/readiness/complete
- 공통 Job payload type, business/query type 제약과 policy registry
- `application/service/bid/purchaseitem` vertical
- 원문·target·staging·현재 품목 persistence adapter
- 사용자 구매품목 section query controller/use case/read model
- 관리자 수동 재수집 controller/service/Airflow adapter 확장
- Airflow 설정의 기능별 manual DAG ID 분리

## 15. 구현 검증

구현 workflow에서는 Flyway와 jOOQ 정합성, Kotlin 컴파일, Spring context, 기존 공통 Job registry와 recovery, HTTP 계약 로드, 저장소 형식 검사와 전체 회귀 실행으로 각 Slice가 실행 가능한지 확인한다. 구체적인 테스트 시나리오와 테스트 매트릭스는 이 계획에서 선결하지 않는다.

## 16. Cross-repo 계약과 배포 순서

MAT-62 Pipeline은 다음 Backend 계약을 사용한다.

- `PURCHASE_ITEM` operation 등록
- target snapshot 생성과 business별 count
- 구매품목 원문 접수와 target 실패 보고
- Window Job 처리 대기용 readiness
- 미해결 target 조회
- 최종 readiness와 complete
- 관리자 수동 요청 claim

Backend MAT-61을 먼저 배포한 뒤 Pipeline MAT-62를 활성화한다. Pipeline이 아직 배포되지 않은 동안 `PURCHASE_ITEM` operation을 생성하지 않으므로 기존 DAG 동작은 유지된다.

## 17. Review correction addendum

- snapshot 이후 공고가 soft-delete되면 target은 `outcome=NOTICE_DELETED`, `applyResult=SKIPPED`로 종결한다.
- 미해결 조회는 Window Job readiness 확인 후 짧은 쓰기 transaction에서 `PENDING` target을 ID 순으로 잠그고 삭제 공고 target을 먼저 종결한 뒤 남은 `PENDING`만 반환한다.
- operation complete는 미해결 조회 이후의 삭제 race를 막기 위해 같은 종결 절차를 transaction 안에서 다시 수행한다.
- `NOTICE_DELETED`는 미도착이나 실패가 아닌 성공적으로 제외된 terminal target이다. section state와 현재 품목은 변경하지 않으며 Run 완료를 막지 않는다.
- `missingTargetCount`는 selected 기반 차감식이 아니라 `outcome=PENDING` 직접 집계다.
- 공통 Job DB 제약은 `PURCHASE_ITEM` payload와 `PURCHASE_ITEM` operation의 양방향 결합만 강제하고, 다른 payload의 기존 nullable operation 계약은 유지한다.

### Manual trigger generation correction

- 수동 DAG conf는 `requestId`와 `triggerGeneration`을 전달하며 DAG Run ID는 `mate-purchase-item-manual-{requestId}-g{triggerGeneration}`이다.
- claim API는 request body의 `triggerGeneration`이 현재 generation이고 DB trigger 상태가 `SUBMITTED`일 때만 processing token을 발급한다. 과거 generation과 미제출 DAG는 `claimed=false`로 종료한다.
- 같은 generation의 scheduler 재시도와 SUBMITTING timeout 복구는 같은 DAG Run ID를 사용하고, stale PROCESSING 복구만 generation을 증가시킨다.
- Airflow client 내부 재시도는 한 제출 attempt 안의 408, 429, 5xx와 연결 오류만 처리한다. 모두 소진되면 DB를 `PENDING`과 `nextRetryAt`으로 되돌려 background recovery가 새 attempt를 시작한다.
- 409는 같은 generation DAG의 멱등 제출 성공이다. 그 밖의 4xx는 request와 PURCHASE_ITEM operation을 원자적으로 `FAILED` 처리해 재시도를 끝낸다.
- processing token을 사용하는 원문 접수, 외부 실패, complete/failure callback 계약은 유지한다.

### Purchase-item batch finalization correction

- source payload finalizer는 target-source 연결, staging row, source failure를 각각 안정된 key 순으로 정렬해 jOOQ JDBC batch로 저장한다. source payload, Job과 target의 token/lock 기반 단건 상태 전이는 기존 경계를 유지한다.
- reconciliation은 target을 ID 순으로 한 번 잠근 뒤 notice도 ID 순으로 잠근다. 연결 payload/page 수, 연결 Job 상태, OPEN failure, staging, section state, 활성 current item은 각각 한 번의 집합 쿼리로 읽고 target별 결과는 메모리에서 계산한다.
- section state, current item soft-delete/update/insert와 target apply-result는 안정된 notice/품목/target key 순 batch로 반영한다. 실패 target은 기존 current item을 보존하며 `NOTICE_DELETED/SKIPPED`, `SUPERSEDED`, `HAS_ROWS`, `NO_ROWS`, `FETCH_FAILED` 계약은 유지한다.
- `selected = applied + superseded + failedRetained + skipped + missing`을 검증하고 `missing=0`, direct target page 수, 연결 Job terminal 상태와 모든 batch affected-row가 확정적이어야 한다. 불일치 또는 JDBC `SUCCESS_NO_INFO` 같은 해석 불가능한 결과는 C006으로 transaction 전체를 rollback한다.
- 외부 HTTP와 JSON parsing은 finalizer transaction 밖에 유지한다. transaction 안에서는 잠금, 집합 DB 조회, 순수 메모리 계산과 batch write만 수행한다.
- 이 correction은 public Pipeline 요청/응답 계약을 변경하지 않는다.

### Re-review finding addendum

- 삭제 공고 종결 대상은 `apply_result IS NULL`인 `PENDING`, `SOURCE_RECEIVED`, `EXTERNAL_FAILED` target 전체다. target을 ID 순으로 잠근 뒤 공고를 ID 순으로 잠그고 `NOTICE_DELETED/SKIPPED`로 종결한다.
- 삭제 종결은 target과 공고 상태만 바꾸며 이미 연결된 원문, 원문 item 실패와 외부 호출 실패 감사 근거를 보존한다. section state와 현재 품목은 변경하지 않는다.
- V35는 기존 미적용 `PENDING` 값을 `NULL`로 이행하고 target lifecycle CHECK를 같은 의미로 조정한다. `APPLIED`, `SUPERSEDED`, `FAILED_RETAINED`, `SKIPPED` target은 삭제 종결 대상이 아니다.
- target summary/readiness/complete HTTP 결과에 `skippedTargetCount`를 포함하고 Backend에서 `selectedTargetCount = sourcePayloadReceivedTargetCount + externalCallFailedTargetCount + skippedTargetCount + missingTargetCount`를 검증한다.
- V35는 `bid_notice_purchase_item_source_failures(collection_target_id) WHERE resolution_status = 'OPEN'` partial index를 추가한다.
- 구매품목 수동 DAG 기본 ID는 실제 DAG 이름인 `nara_bid_notice_purchase_item_manual`을 사용한다.
