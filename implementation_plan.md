# MAT-88 나라장터 개찰 결과 배열 envelope 처리

```yaml
status: approved
readiness: ready
active_track: MAT-88-bid-result-envelope
linear_issue: MAT-88
repo: mate-backend
workflow: implement
phase: approved
owner: implement
baseline: origin/main@82b6ad82f7f9247457a43a64fb26854263fb0246
approved_by: coordinator
approved_at: 2026-08-12
parent_issue: MAT-60
related_issues:
  - MAT-67
  - MAT-68
schema_change: none
api_change: behavior-only
pipeline_change: none
```

## 0. 결정 요약

나라장터 개찰·낙찰 결과의 실제 공식 JSON 응답은 `response.body.items`가 바로 배열이다.

```json
{
  "response": {
    "header": {
      "resultCode": "00",
      "resultMsg": "NORMAL SERVICE."
    },
    "body": {
      "items": [
        { "bidNtceNo": "..." }
      ],
      "pageNo": 1,
      "numOfRows": 999,
      "totalCount": 130
    }
  }
}
```

현재 Backend는 parser와 접수 시 item 수 계산기에서 아래 legacy wrapper만 해석한다.

```json
{
  "items": {
    "item": [
      { "bidNtceNo": "..." }
    ]
  }
}
```

MAT-88은 두 표현을 모두 명시적으로 지원하되, `items`의 임의 scalar나 wrapper가 아닌 객체를 item으로 추측하지 않는다. 공통 item container 판독기를 하나 두고 parser와 raw item counter가 같은 결과를 사용한다.

```text
response.body.items = JSON array
  -> 공식 배열 container로 해석

response.body.items.item = JSON array | JSON object
  -> 기존 wrapper container로 해석

그 외 정의되지 않은 구조
  -> parser는 INVALID_ENVELOPE
  -> 접수 단계는 원문을 보존하고 raw itemCount=0
```

DB schema, jOOQ 생성물, HTTP DTO와 공개 결과 API는 변경하지 않는다. 기존 로컬 E2E 실패 3건도 migration으로 고치거나 terminal 상태를 되돌리지 않는다. 수정 배포 후 새로운 `mate-bid-result-backfill` Run으로 검증한다.

## 1. 조사 결과

### 1.1 실패 경로

현재 실패는 같은 legacy 가정이 두 번 적용되면서 발생한다.

1. `BidNoticeResultSourcePayloadIngestionService`가 `BidNoticeResultRawItemCounter`로 item 수를 계산한다.
2. `BidNoticeResultRawItemCounter`는 `response.body.items.item`만 보고, 공식 배열에서는 `0`을 반환한다.
3. 원문 JSON은 그대로 저장되지만 Source Payload와 공통 Job에는 `item_count=0`이 저장된다.
4. 비동기 Job의 `BidNoticeResultPagePreparationService`는 `NaraBidResultEnvelopeParser`를 호출한다.
5. parser도 `response.body.items.item`만 허용하므로 공식 배열을 `INVALID_ENVELOPE`로 거부한다.
6. handler가 permanent failure를 던지고 공통 failure service가 Job을 `FAILED`로 종결한다.

parser만 고치면 준비 결과 item 수와 저장된 `item_count=0`이 달라져 handler의 count 불변식에서 다시 실패한다. raw item counter만 고치면 parser가 계속 `INVALID_ENVELOPE`를 반환한다. 따라서 두 경로를 같은 계약으로 함께 수정해야 한다.

### 1.2 `items.item` 가정의 전체 production 경로 감사

Backend의 BID_RESULT production 코드에서 원문 JSON의 `items` container를 직접 탐색하는 곳은 다음 두 곳뿐이다.

- `NaraBidResultEnvelopeParser`: envelope, resultCode, pagination과 item container를 해석한다.
- `BidNoticeResultRawItemCounter`: 접수 시 원문 저장 데이터와 공통 Job에 저장할 raw item 수를 계산한다.

그 밖의 관련 경로는 legacy JSON 위치를 공유하지 않는다.

- `BidNoticeResultPagePreparationService`는 parser가 반환한 `NaraBidResultEnvelope.items: List<JsonNode>`만 순서대로 소비한다.
- 6개 semantic normalizer는 item 객체 한 건만 받으며 container 구조를 알지 못한다.
- `BidNoticeResultPreparedItemsFactory`는 정규화 결과를 semantic group별 타입으로 분류할 뿐 원문 envelope를 읽지 않는다.
- `BidNoticeResultSourcePayloadJobHandler`는 저장된 `itemCount`와 준비 결과의 성공·실패·제외 합계를 비교한다.
- `BidNoticeResultSourcePayloadJobFinalizer`는 Job, 원문, 준비 결과의 count와 target context를 다시 검산하고 projection을 저장한다.
- whole-set, readiness와 completion persistence adapter는 DB에 저장된 count와 observation만 읽는다.
- HTTP request DTO는 `payloadJson`의 최상위가 JSON object인지 검증할 뿐 nested `items` 표현을 강제하지 않는다.
- persistence adapter는 전달받은 전체 `payloadJson`을 JSONB로 저장하며 `items`를 재구성하거나 평탄화하지 않는다.

승인 시점의 production 검색 결과도 직접 탐색 위치가 위 두 파일뿐임을 확인했다.

```bash
rg -n --glob '*.kt' \
  'path\("items"\)|get\("items"\)|findPath\("items"\)|at\("/response/body/items|path\(ITEMS\)|path\(ITEM\)' \
  mate-api/src/main/java/kr/co/mate/mate_api \
  | rg 'bidresult|BidNoticeResult|NaraBidResult'
```

Pipeline의 공통 `count_nara_response_items`는 이미 공식 배열과 legacy wrapper를 모두 인식하고 원문을 변경하지 않는다. MAT-88에서 Pipeline 변경은 필요하지 않다.

### 1.3 저장된 원문에 대한 현재 계약

- `bid_notice_result_source_payloads.payload_json`은 HTTP에서 받은 전체 JSON tree를 JSONB로 보존한다.
- `item_count`는 원문과 별도의 파생 metadata이며 원문 저장 데이터와 공통 Processing Job 양쪽에 같은 값으로 저장된다.
- DB는 `item_count >= 0`과 Job terminal count 불변식을 강제하지만 JSON 내부 경로는 schema로 제한하지 않는다.
- item 단위 오류가 생기면 해당 배열 index와 `raw_item_json`이 별도 failure evidence로 저장된다.
- 같은 `requestKey`의 duplicate 접수는 기존 원문 저장 데이터와 Job을 반환하며 원문이나 count를 재계산하지 않는다.

따라서 기존 로컬 실패 3건은 duplicate 전송으로 고쳐지지 않는다. 실패 증거로 유지하거나 로컬 DB를 초기화할 수 있고, 실제 기능 검증은 새 Run과 새 request identity로 수행한다.

## 2. 목적과 비목표

### 목적

- 공식 `response.body.items: []` 표현을 BID_RESULT의 정상 envelope로 지원한다.
- 기존 `response.body.items.item` 배열·단건 객체 표현의 호환성을 유지한다.
- parser와 raw item counter가 하나의 container 판독 규칙을 사용하게 한다.
- 원문 배열의 순서, item index와 item JSON을 변경하지 않는다.
- resultCode, body, pagination, totalCount와 container type의 기존 엄격 검증을 유지한다.
- 12개 BID_RESULT source operation과 6개 semantic subtype 모두가 공통 envelope 계약을 통과하게 한다.
- 새 Run에서 올바른 `receivedItemCount`, Job count, 결과·참가업체·재확인 projection을 MAT-67 계약대로 저장한다.

### 비목표

- 나라장터가 정의하지 않은 scalar/object envelope를 관대한 방식으로 추측해 허용하지 않는다.
- direct `items` 객체를 단건 item으로 해석하지 않는다. 단건 호환은 `items.item` 객체에만 적용한다.
- 개별 normalizer의 필드 매핑, 결과 상태 전이, whole-set 교체 또는 재확인 정책을 변경하지 않는다.
- 공개 개찰 결과 API나 내부 원문 접수 endpoint의 request/response schema를 변경하지 않는다.
- 기존 local E2E 원문 저장 데이터, Job, Run을 data migration으로 수정하거나 다시 연다.
- V42 migration 또는 schema/jOOQ 변경을 추가하지 않는다.
- 독립 test workflow의 test matrix를 설계 단계에서 확정하지 않는다.

## 3. 공통 item container 계약

### 3.1 새 판독 경계

`application.service.bid.bidresult.parser`에 순수한 공통 판독기를 추가한다.

```kotlin
class NaraBidResultItemContainerReader {
    fun read(body: JsonNode): NaraBidResultItemContainerReadResult
}

sealed interface NaraBidResultItemContainerReadResult {
    data class Resolved(val items: List<JsonNode>) : NaraBidResultItemContainerReadResult
    data object Invalid : NaraBidResultItemContainerReadResult
}
```

이 타입은 envelope 전체의 정상 여부나 `totalCount`를 판단하지 않는다. 오직 `body.items`가 지원되는 container 표현인지와, 지원된다면 원문 순서를 유지한 `List<JsonNode>`만 반환한다.

Spring bean으로 등록해 `NaraBidResultEnvelopeParser`와 `BidNoticeResultRawItemCounter`에 같은 type 계약을 주입한다. 두 소비자가 각각 경로 판독 코드를 다시 갖지 않게 한다.

### 3.2 지원 표현

| 원문 `body.items` | 판독 결과 | 의미 |
|---|---|---|
| JSON array | 배열 원소를 같은 순서로 반환 | 실제 공식 표현 |
| `{ "item": [...] }` | `item` 배열 원소를 같은 순서로 반환 | 기존 wrapper 다건 표현 |
| `{ "item": {...} }` | 단건 list로 반환 | 기존 wrapper 단건 표현 |
| 누락, `null`, blank string | 빈 list | 기존 정상 0건 호환 |
| `{}` 또는 정확한 wrapper의 `item`이 `null`·blank인 경우 | 빈 list | 기존 정상 0건 호환 |
| `item` 없이 알 수 없는 field가 들어간 객체 | `Invalid` | 깨진 envelope를 정상 0건으로 숨기지 않음 |
| scalar `items` | `Invalid` | 정의되지 않은 container |
| scalar `items.item` | `Invalid` | 정의되지 않은 wrapper item |

JSON array 안의 각 원소가 객체인지 여부는 container 판독기의 책임이 아니다. 기존처럼 preparation 단계가 non-object 원소를 `ITEM_NOT_OBJECT` item failure로 격리한다. 이 구분으로 envelope 구조 오류와 개별 item 품질 오류를 섞지 않는다.

### 3.3 엄격성 보존

- direct `items: {}`와 `item` 값이 `null`·blank·빈 배열인 정확한 legacy wrapper만 빈 container로 해석한다.
- `items: { "bidNtceNo": "..." }`처럼 `item` 없이 알 수 없는 field가 들어간 객체는 direct 단건이나 빈 container로 추측하지 않고, `totalCount`와 무관하게 `Invalid`로 해석한다.
- `items: "..."`, `items: 1`, `items: true`는 `Invalid`다.
- `items.item`의 scalar도 `Invalid`다.
- direct array와 wrapper를 동시에 표현하는 별도 새 형태는 만들지 않는다.
- container 판독기는 resultCode나 pagination을 보정하지 않는다.
- item을 복사·수정·wrapper 변환하지 않고 원래 `JsonNode` reference와 순서를 유지한다.

## 4. Envelope parser 계약

`NaraBidResultEnvelopeParser`의 private `extractItems`를 공통 판독기 호출로 교체한다. 그 외 검증 순서와 오류 분류는 유지한다.

### `resultCode=00`

- `response`와 `header`는 object여야 한다.
- `body`는 object여야 한다.
- `pageNo`와 `numOfRows`는 요청값과 일치하는 양의 정수여야 한다.
- `totalCount`는 0 이상의 정수여야 한다.
- 공통 판독 결과가 `Invalid`면 `INVALID_ENVELOPE`, field는 `response.body.items`다.
- `totalCount=0`이면 item list가 비어 있어야 한다.
- `totalCount>0`이면 현재 page item list가 비어 있지 않아야 한다.
- page item 수는 `numOfRows`와 `totalCount`를 초과하지 않아야 한다.
- 성공 시 기존 `HAS_ROWS` 또는 `NO_ROWS` observation을 반환한다.

### `resultCode=03`

- body 누락·`null`은 기존처럼 정상 `NO_ROWS`다.
- body가 있으면 object여야 한다.
- 선택적으로 존재하는 pagination은 요청값 및 `totalCount=0`과 일치해야 한다.
- 공식 `items: []`와 빈 legacy wrapper는 정상 0건이다.
- non-empty item list 또는 invalid container는 `INVALID_ENVELOPE`다.

### 그 밖의 resultCode

- 기존처럼 `NARA_RESULT_ERROR`다.
- container를 해석해 성공으로 우회하지 않는다.

## 5. Raw item count와 원문 증거 계약

`BidNoticeResultRawItemCounter`도 같은 `NaraBidResultItemContainerReader`를 사용한다.

```text
Resolved(items) -> items.size
Invalid         -> 0
```

접수 단계에서 invalid container를 HTTP 오류로 거부하지 않는 현재 정책은 유지한다. 외부 응답이 malformed여도 원문과 요청 context를 먼저 저장하고, 비동기 parser가 batch failure를 확정해야 진단 증거가 남기 때문이다.

정상 공식 배열에서는 아래 불변식이 성립해야 한다.

```text
source_payload.item_count
= processing_job.item_count
= response.body.items array size

처리 완료 시
item_count
= succeeded_item_count + failed_item_count + excluded_item_count
```

원문 보존 규칙은 다음과 같다.

- `payload_json`은 direct array를 legacy wrapper로 변환하지 않는다.
- 배열 원소 순서와 index를 유지한다.
- item failure의 `raw_item_json`은 해당 원소 자체를 유지한다.
- malformed container도 `payload_json`은 그대로 남고, 파생 count만 0이다.
- duplicate 요청은 기존 저장 evidence를 권위로 반환하며 재계산하지 않는다.

## 6. BID_RESULT subtype 적용 범위

공통 reader와 envelope parser는 `sourceOperation` 분기 전에 실행된다. 따라서 아래 12개 source operation이 모두 같은 container 계약을 사용한다.

| Semantic subtype | Source operation |
|---|---|
| 개찰 요약 | `GET_OPENG_RESULT_LIST_INFO_THNG` |
| 개찰 요약 | `GET_OPENG_RESULT_LIST_INFO_CNSTWK` |
| 개찰 요약 | `GET_OPENG_RESULT_LIST_INFO_SERVC` |
| 참여업체 | `GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT` |
| 최종 낙찰 | `GET_SCSBID_LIST_STTUS_THNG` |
| 최종 낙찰 | `GET_SCSBID_LIST_STTUS_CNSTWK` |
| 최종 낙찰 | `GET_SCSBID_LIST_STTUS_SERVC` |
| 유찰 | `GET_OPENG_RESULT_LIST_INFO_FAILING` |
| 재입찰 | `GET_OPENG_RESULT_LIST_INFO_REBID` |
| 복수예비가격 | `GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL` |
| 복수예비가격 | `GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL` |
| 복수예비가격 | `GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL` |

기존 `BidNoticeResultPagePreparationService`의 normalizer registry 완전성 검사는 6개 `BidNoticeResultSemanticGroup`이 모두 등록됐는지 시작 시점에 확인한다. MAT-88은 이 dispatch와 normalizer 구현을 변경하지 않는다. 공식 배열에서 추출한 item이 기존과 같은 `JsonNode` list로 전달되므로 각 subtype의 필드 검증과 저장 command는 그대로 재사용된다.

## 7. Preparation과 finalizer 영향

### Preparation

production code 변경은 필요하지 않다.

- parser가 공식 배열을 반환하면 기존 `forEachIndexed`가 원문 index를 유지한다.
- object item은 operation의 semantic normalizer로 전달된다.
- non-object item은 `ITEM_NOT_OBJECT` failure가 된다.
- 성공·실패·제외 합계는 추출된 page item 수와 일치한다.
- 저장된 raw item count가 공식 배열 크기로 교정되므로 handler count 검증도 통과한다.

### Finalizer

production code 변경은 필요하지 않다.

- `validateLockedContext`의 Job/원문 저장 데이터 count 동등성은 유지된다.
- `validateCounts`의 성공·실패·제외 합계 검증은 유지된다.
- scalar projection, summary discovery, participant/reserve whole-set staging과 source state 전이는 기존 MAT-67 계약을 그대로 따른다.
- 공식 배열 지원이 target, version, source key 또는 projection conflict 검증을 우회하지 않는다.

즉, preparation/finalizer는 legacy 경로에 의존하지 않으며 MAT-88에서 완화하거나 분기할 계약이 없다. 변경 효과는 parser가 제공하는 item list와 접수 시 저장 count가 서로 일치하게 되는 데 한정된다.

## 8. Transaction과 실패 흐름

### 원문 접수 transaction

기존 transaction 경계를 유지한다.

```text
command 검증
-> BID_RESULT operation lock
-> direct target lock/검증
-> requestKey 및 논리 page 멱등 검증
-> 공통 reader 기반 raw itemCount 계산
-> 공통 Job insert
-> 전체 payloadJson과 같은 itemCount로 원문 저장 데이터 insert
-> Job/원문 저장 결과 동등성 검산
-> target page 수신 상태 갱신
-> after-commit event 발행
```

외부 호출은 이 transaction 안에서 수행하지 않는다. reader는 in-memory JSON 판독만 하며 새 DB lock이나 transaction을 만들지 않는다.

### 비동기 processing/finalizer

```text
Job claim
-> 저장된 전체 원문 조회
-> 공통 reader를 사용하는 envelope parser
-> subtype normalizer
-> source item count와 준비 합계 검산
-> REQUIRES_NEW finalizer
-> page evidence/projection/whole-set/Job terminal 원자 확정
```

실패 의미도 유지한다.

- invalid container, pagination 불일치, 잘못된 resultCode: batch failure 후 permanent `FAILED`
- object가 아닌 배열 원소 또는 item 필드 오류: item failure로 격리
- 일부 item만 실패: `PARTIALLY_PROCESSED`
- 모든 item이 유효: `PROCESSED`
- DB/동시성 오류: 기존 retry/terminal failure 정책

## 9. API 영향

### 변경하지 않는 계약

- `POST /internal/v1/nara/bid-result-source-payloads`
- request DTO field와 validation
- `payloadJson` 최상위 object 요구
- `201 Created` 신규 접수와 `200 OK` duplicate 응답
- `CommonResponse<T>` wrapper
- 공개 개찰 결과·참가업체 조회 API의 URI와 응답 DTO
- readiness, detail target, complete API
- ErrorCode와 HTTP error schema

### 관찰 가능한 behavior correction

공식 배열을 담은 신규 접수 응답의 `receivedItemCount`가 더 이상 `0`이 아니라 실제 배열 길이다. 이후 readiness와 complete 집계도 같은 교정된 Job count를 사용한다.

기존 requestKey의 local 실패 행을 다시 전송하면 duplicate 응답은 저장된 `receivedItemCount=0`과 `FAILED` 상태를 그대로 반환한다. 이는 멱등·증거 보존 계약이며 MAT-88에서 과거 행을 암묵적으로 수정하지 않는다.

새 endpoint, API version 또는 Pipeline payload 변경은 없다.

## 10. DB와 migration 영향

- Flyway migration 없음
- V42 생성 없음
- table/column/index/check constraint 변경 없음
- jOOQ code generation 없음
- data backfill 없음
- 기존 terminal Job/Run 상태 전이 없음

V41의 `JSONB payload_json`과 non-negative `item_count`는 공식 배열을 이미 저장할 수 있다. 문제는 schema가 아니라 애플리케이션의 파생 count와 parser 판독 규칙이다.

기존 3개 local E2E 실패 행은 다음 중 운영자가 선택할 수 있다.

- parser 결함의 진단 evidence로 그대로 보존
- 로컬 개발 DB 전체 또는 해당 Run을 개발 환경 절차로 초기화

어느 경우에도 production migration에 local row 식별자나 보정 SQL을 넣지 않는다. 수정 후 검증은 반드시 새 collectionRunKey/requestKey를 가진 Run으로 수행한다.

## 11. 파일 범위

### Production 변경

1. `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/bidresult/parser/NaraBidResultItemContainerReader.kt` 신규
   - 공식 배열과 legacy wrapper를 판독하는 단일 계약
   - `Resolved`/`Invalid` 결과 타입

2. `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/bidresult/parser/NaraBidResultEnvelopeParser.kt`
   - private `extractItems` 제거
   - 공통 reader 주입 및 사용
   - resultCode/pagination/count 검증 유지

3. `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/bidresult/BidNoticeResultRawItemCounter.kt`
   - 직접 `path("items").path("item")` 탐색 제거
   - 공통 reader 결과로 count 계산

### 구현 검증용 test 변경

1. `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidresult/parser/NaraBidResultEnvelopeParserTest.kt`
   - 공식 배열 계약을 parser 수준에서 고정
   - legacy wrapper와 기존 엄격 실패 계약 유지 확인

2. `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidresult/BidNoticeResultRawItemCounterTest.kt` 신규
   - parser와 같은 container 표현을 count가 공유함을 고정

3. `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidresult/BidNoticeResultSourcePayloadIngestionServiceTest.kt`
   - reader 의존성 반영
   - 공식 배열 길이가 Job과 원문 저장 데이터 insert command에 동일하게 전달됨을 확인

4. `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/bidresult/job/BidNoticeResultPagePreparationServiceTest.kt`
   - 기존 6개 semantic subtype의 원문 fixture를 공식 배열 표현으로 통과시켜 common parser 이후 dispatch 계약을 확인

필요하면 constructor 변경으로 직접 인스턴스화가 깨지는 인접 test만 기계적으로 조정한다. 독립 test workflow가 추가 범위를 판단하며, 이 설계는 별도 test matrix를 선결하지 않는다.

### 변경하지 않을 production 파일

- `BidNoticeResultPagePreparationService.kt`
- `BidNoticeResultSourcePayloadJob.kt`
- `BidNoticeResultSourcePayloadJobFinalizer.kt`
- 6개 semantic normalizer
- BID_RESULT persistence adapter와 ports/models
- `V41__bid_result_collection.sql` 및 전체 migration
- HTTP controller/request/response DTO
- 공개 결과 조회 서비스와 DTO
- mate-pipelines

## 12. 구현 순서

MAT-88은 하나의 논리 slice로 구현한다.

1. 공통 item container reader와 결과 타입을 추가한다.
2. envelope parser의 item 추출을 공통 reader로 교체한다.
3. raw item counter를 같은 reader로 교체한다.
4. 직접 생성하는 test fixture/constructor를 새 dependency에 맞춘다.
5. 공식 배열이 ingestion count부터 preparation까지 같은 item list를 유지하는지 검증한다.
6. 기존 legacy wrapper, resultCode, pagination, invalid scalar/object 검증이 그대로인지 확인한다.
7. 정적 검사와 전체 test를 통과시킨다.
8. 새 Backfill Run으로 실제 나라장터 응답을 수집해 summary/detail 흐름과 MAT-67 projection을 확인한다.

## 13. 구현 검증 계약

구현 단계의 검증은 다음 사실을 입증해야 한다.

- 공식 direct array와 기존 wrapper가 동일한 item 순서와 개수를 만든다.
- raw item counter와 parser가 서로 다른 container 판독 코드를 갖지 않는다.
- malformed scalar/object가 새 지원 형태로 오인되지 않는다.
- `resultCode=00/03`, 요청 pagination과 `totalCount` 검증은 기존보다 느슨해지지 않는다.
- 배열 원소의 item-level 오류는 원문 index와 JSON evidence를 유지한다.
- 12개 source operation이 공통 parser를 거쳐 기존 6개 semantic normalizer로 dispatch된다.
- 원문 저장 데이터와 공통 Job에 같은 실제 배열 길이가 저장된다.
- preparation과 finalizer의 count 불변식이 수정 없이 통과한다.
- 새 Run의 개찰 결과, 참가업체 whole-set과 재확인 상태가 MAT-67 저장 계약대로 확정된다.
- 기존 local terminal 실패는 자동으로 재처리되거나 변경되지 않는다.

## 14. 검증 명령

구현자가 `mate-api`에서 먼저 관련 계약을 검증한다.

```bash
cd /Users/sanghoon/Desktop/shoon/project/mate/mat-88-bid-result-envelope/mate-api

./gradlew test \
  --tests 'kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeParserTest' \
  --tests 'kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRawItemCounterTest' \
  --tests 'kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourcePayloadIngestionServiceTest' \
  --tests 'kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultPagePreparationServiceTest' \
  --tests 'kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultSourcePayloadJobHandlerTest' \
  --tests 'kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultSourcePayloadJobFinalizerTest'

./gradlew ktlintCheck
./gradlew test
```

실제 E2E는 기존 실패 Run을 재사용하지 않고 새 시간 범위와 collectionRunKey가 생성되도록 실행한다.

```bash
cd /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines

docker compose exec airflow-scheduler \
  airflow dags trigger mate-bid-result-backfill \
  --conf '{"window_start":"<KST ISO-8601>","window_end":"<KST ISO-8601>"}'
```

새 Run에서 확인할 운영 결과:

- 공사·물품·용역 summary 원문의 `receivedItemCount`가 실제 `items` 배열 길이와 일치한다.
- `INVALID_ENVELOPE` 때문에 summary Job이 일괄 `FAILED`가 되지 않는다.
- summary readiness가 detail target snapshot 단계로 진행한다.
- 발견된 subtype의 detail Job이 같은 공식 배열 계약으로 처리된다.
- operation complete 결과와 공개 결과/참가업체/재확인 상태가 MAT-67 계약과 일치한다.

## 15. 문서와 Linear 정합성

이 결정은 모든 BID_RESULT source operation에 적용되는 장기 외부 envelope 계약이다. 구현 또는 inspect 단계의 Wiki Update Check에서 `mate-docs/docs/features/data/bid-result-collection.md`에 공식 배열과 legacy wrapper의 지원 범위를 짧게 기록한다.

MAT-88은 MAT-67 capability의 후속 bug fix지만 독립 실행 단위이므로 `active_track: MAT-88-bid-result-envelope`을 사용한다. 별도 child issue나 Pipeline issue를 만들 필요는 없다. Linear MAT-88의 repo, parent, related issue와 현재 `Ready` 상태는 범위와 일치한다.

## 16. 승인 상태

Coordinator가 2026-08-12에 아래 설계를 명시적으로 승인했다.

- 공식 direct array + 기존 `items.item` wrapper만 지원한다.
- 공통 container reader를 parser와 raw item counter가 공유한다.
- preparation/finalizer, API schema와 DB schema는 변경하지 않는다.
- V42/data repair/requeue 없이 새 Run으로 검증한다.
- 위 파일 범위와 단일 implementation slice로 진행한다.

계획 metadata는 `status: approved`, `readiness: ready`다. design workflow의 plan approval을 기록한 뒤 구현은 이 worktree의 별도 `/implement` workflow에서 시작한다.
