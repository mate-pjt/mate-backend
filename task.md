# Airflow 기반 나라장터 원본 수집 기능 태스크

이 문서는 `implementation_plan.md`를 기능 구현 단위로 나눈 실행 태스크다.

테스트 코드는 별도 테스트 에이전트가 각 기능 태스크 완료 후 작성/검증한다. 따라서 이 문서의 각 태스크에는 구현 범위와 함께 테스트 에이전트에게 넘길 검증 포인트를 적는다.

## Current Backend Handoff. Airflow raw payload ingestion API

## Status

Ready for mate-backend implement workflow

## Why this is next

`mate-pipelines`는 현재 아래 흐름까지 구현되어 있다.

```text
Airflow DAG
-> 나라장터 입찰공고 목록 API 호출
-> requestKey 생성
-> source payload request 생성
-> POST /internal/v1/nara/source-payloads 호출
```

따라서 지금 backend의 최우선 작업은 `bid_notices` 정규화/upsert가 아니라, Airflow가 보낸 원본 payload를 안정적으로 받는 내부 API를 여는 것이다.

이번 구현의 1차 완료 기준은 아래 흐름이 로컬에서 한 번 성공하는 것이다.

```text
mate-pipelines Airflow
-> mate-backend internal API
-> bid_notice_source_payloads JSONB 저장
-> 같은 requestKey 재호출 시 중복 저장 없이 duplicate 응답
```

`bid_notices` upsert, 상세 API 수집, 면허/업종/지역 수집, 첨부파일/AI 파싱은 이번 slice에서 제외한다.

## Implement workflow instruction

구현 에이전트는 작업 전 먼저 수정 전략을 보고해야 한다.

보고에 포함할 것:

- 어떤 파일을 만들거나 수정할지
- 왜 그 파일이 필요한지
- 이번 slice에서 하지 않을 일
- 테스트 에이전트에게 넘길 검증 포인트

작업은 임의의 파일 개수 제한이 아니라 논리적으로 작은 slice 기준으로 진행한다. 단, 하나의 기능이 여러 레이어를 지나야 하면 controller/service/dto/entity/migration을 한 slice에서 함께 수정할 수 있다.

## Backend contract expected by mate-pipelines

### Endpoint

```http
POST /internal/v1/nara/source-payloads
```

### Request body

`mate-pipelines`는 현재 아래 형태로 요청한다.

```json
{
  "source": "NARA",
  "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
  "collectionMode": "INCREMENTAL",
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "requestParams": {
    "inqryDiv": "1",
    "inqryBgnDt": "202606131000",
    "inqryEndDt": "202606131029",
    "pageNo": 1,
    "numOfRows": 100
  },
  "payloadJson": {
    "response": {
      "header": {
        "resultCode": "00",
        "resultMsg": "NORMAL SERVICE."
      },
      "body": {
        "items": {
          "item": []
        },
        "numOfRows": 100,
        "pageNo": 1,
        "totalCount": 0
      }
    }
  },
  "fetchedAt": "2026-06-13T10:30:00+09:00"
}
```

### Response body

신규 저장:

```json
{
  "id": 1,
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "status": "RECEIVED",
  "duplicate": false
}
```

중복 `requestKey`:

```json
{
  "id": 1,
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "status": "RECEIVED",
  "duplicate": true
}
```

중복 응답의 `status`는 기존 row의 현재 상태를 반환해도 된다. 예를 들어 이미 처리된 row라면 `PROCESSED`일 수 있다. 이 경우 `mate-pipelines` client는 `duplicate=true`를 idempotent success로 보도록 후속 조정한다.

권장 HTTP status:

- 신규 저장: `201 Created`
- 중복 요청: `200 OK`
- 잘못된 enum/request: `400 Bad Request`
- internal token 불일치: `401 Unauthorized` 또는 `403 Forbidden`

## Slice B1. source payload 모델에 collectionMode 추가

## Status

Ready

## What to build

Airflow가 보내는 `collectionMode`를 backend 원본 payload row에 운영 메타데이터로 보존한다.

`collectionMode`는 사용자에게 직접 보여주는 도메인 필드는 아니지만, 운영에서 아래를 구분하는 데 필요하다.

```text
BACKFILL     과거/전체 데이터 수동 수집
INCREMENTAL  30분 주기 운영 증분 수집
```

## Expected files

- `mate-api/src/main/resources/db/migration/V4__create_bid_notice_source_payloads.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayload.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/enums/SourceCollectionMode.kt`

## Implementation notes

- `SourceCollectionMode` enum을 별도 파일로 둔다.
- DB 컬럼명은 `collection_mode`.
- DB 타입은 `VARCHAR(30) NOT NULL`.
- Entity에서는 `@Enumerated(EnumType.STRING)`을 사용한다.
- 현재 `V4__create_bid_notice_source_payloads.sql`은 아직 개발 중인 migration으로 보고 수정해도 된다. 이미 공유 DB에 적용된 상황이면 새 `V5` migration으로 분리해야 한다.

## Acceptance criteria

- [ ] `BidNoticeSourcePayload`에 `collectionMode`가 있다.
- [ ] `bid_notice_source_payloads.collection_mode`이 존재한다.
- [ ] `BACKFILL`, `INCREMENTAL` 값을 문자열 enum으로 저장할 수 있다.
- [ ] 기존 `request_key` unique 제약은 유지된다.

## Test handoff

- Entity 생성 시 `collectionMode`가 보존되는지 확인한다.
- Repository/JPA 통합 테스트에서 `collection_mode` 컬럼에 enum 문자열이 저장되는지 확인한다.
- DB metadata 기준 `collection_mode`가 `NOT NULL`, 길이 30인지 확인한다.

---

## Slice B2. internal ingestion DTO 추가

## Status

Ready after B1

## What to build

Airflow 요청/응답 계약을 backend DTO로 고정한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestRequest.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestResponse.kt`

## Request DTO shape

```kotlin
data class NaraSourcePayloadIngestRequest(
    val source: String,
    val operation: NaraSourceOperation,
    val collectionMode: SourceCollectionMode,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
)
```

## Response DTO shape

```kotlin
data class NaraSourcePayloadIngestResponse(
    val id: Long,
    val requestKey: String,
    val status: SourcePayloadStatus,
    val duplicate: Boolean,
)
```

## Implementation notes

- `fetchedAt`은 Airflow가 timezone offset 포함 문자열로 보내므로 `OffsetDateTime`으로 받는 것을 우선 추천한다.
- Entity 저장 시 현재 `LocalDateTime`을 쓰고 있다면 KST 또는 application 기본 정책에 맞춰 변환한다. 단, timezone 손실 가능성을 구현 보고에 명시한다.
- DTO에는 도메인 로직을 넣지 않는다.

## Acceptance criteria

- [ ] Airflow request body가 Jackson으로 deserialize된다.
- [ ] enum 값이 잘못되면 400 계열 오류로 드러난다.
- [ ] response에는 `id`, `requestKey`, `status`, `duplicate`가 포함된다.

## Test handoff

- request JSON deserialize 테스트를 추가한다.
- 잘못된 `operation`, `collectionMode` 요청이 실패하는지 controller 테스트에서 확인한다.

## B2 test workflow slices

### [x] B2-T1. DTO 및 Hibernate JSON mapper 단위 테스트

#### Goal

Spring context와 DB 없이 B2 DTO의 필드 계약과 `Jackson3JsonFormatMapper`의 양방향 변환 및 실패 동작을 검증한다.

#### Expected test files

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestDtoTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/Jackson3JsonFormatMapperTest.kt`

#### Scenarios

- Request DTO 직접 생성 시 enum, 중첩 JSON, timezone offset 포함 `fetchedAt`이 보존된다.
- Response DTO 직접 생성 시 신규 요청의 `duplicate=false`와 중복 요청의 `duplicate=true`가 각각 보존된다.
- Hibernate JSON mapper가 중첩 `JsonNode`를 JSON 문자열로 직렬화한다.
- Hibernate JSON mapper가 JSON 문자열의 객체와 배열을 `JsonNode`로 복원한다.
- 잘못된 JSON 문자열은 parsing 예외로 실패한다.

#### Why

- Kotlin DTO 필드와 Airflow 계약의 구조적 변경을 조기에 발견한다.
- Jackson 3 전환 후 Hibernate JSONB 저장/조회 양방향이 독립적으로 동작하는지 확인한다.
- 손상된 JSON이 빈 객체나 정상 데이터처럼 처리되는 회귀를 방지한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.dto.NaraSourcePayloadIngestDtoTest' \
  --tests 'kr.co.mate.mate_api.global.config.Jackson3JsonFormatMapperTest'
```

### [x] B2-T2. Spring Jackson 요청/응답 계약 통합 테스트

#### Goal

Spring Boot가 실제 구성한 Jackson 3 `JsonMapper`로 Airflow 요청을 역직렬화하고 backend 응답을 직렬화하는 계약을 검증한다.

#### Expected test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestJsonTest.kt`

#### Scenarios

- 완전한 `INCREMENTAL` 요청 JSON이 모든 필드를 가진 Request DTO로 변환된다.
- `BACKFILL` 요청 JSON이 `SourceCollectionMode.BACKFILL`로 변환된다.
- `requestParams`, `payloadJson`의 중첩 객체와 배열 구조가 보존된다.
- 잘못된 `operation`, 잘못된 `collectionMode`, 소문자 enum 계약값은 각각 역직렬화에 실패한다.
- 필수 필드 7종을 하나씩 누락하면 각각 역직렬화에 실패한다.
- 일반 필수 필드 5종에 `null`을 하나씩 전달하면 각각 역직렬화에 실패한다.
- `requestParams`, `payloadJson`의 JSON `null`은 Jackson `NullNode`로 변환됨을 확인하고 B4 validation 대상으로 남긴다.
- `+09:00`과 UTC `Z`를 포함한 `fetchedAt`은 offset을 보존한다.
- offset 없는 시각과 존재하지 않는 날짜는 각각 역직렬화에 실패한다.
- Response DTO는 `id`, `requestKey`, enum 이름 `status`, boolean `duplicate`를 JSON으로 출력한다.
- 신규 및 중복 응답은 `duplicate=false/true`로 구분된다.

#### Why

- 단순 `JsonMapper`가 아니라 운영 Spring 설정, Kotlin module, 날짜 module의 결합을 검증한다.
- 잘못된 Airflow 입력이 Service나 DB까지 전달되기 전에 JSON binding 단계에서 차단되는지 확인한다.
- enum ordinal, 문자열 boolean, timezone 손실 같은 API 계약 회귀를 방지한다.

#### Deferred

- 실제 HTTP 400 응답은 production controller가 추가되는 B4에서 `MockMvc`로 검증한다.
- 빈 `source`, 빈 `requestKey` 정책은 validation annotation과 함께 B4에서 결정한다.
- `requestParams`, `payloadJson`의 `NullNode` 차단도 B4 request validation에서 결정한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.dto.NaraSourcePayloadIngestJsonTest'
```

### [x] B2-T3. Jackson 3 JSONB 및 전체 회귀 검증

#### Goal

새 DTO/Jackson 테스트 통과 후 기존 JSONB 저장 계약과 전체 backend 테스트에 회귀가 없는지 확인한다.

#### Existing tests reused

- `BidNoticeSourcePayloadRepositoryTest`: PostgreSQL JSONB 저장/조회, enum 문자열, DB 제약
- `CommonResponseTest`: Jackson 3 기반 공통 응답 JSON

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest' \
  --tests 'kr.co.mate.mate_api.global.common.CommonResponseTest'
./gradlew ktlintCheck
./gradlew test
```

---

## Slice B3. NaraSourcePayloadIngestionService 구현

## Status

Ready after B1, B2

## What to build

`requestKey` 기준 idempotent 저장 서비스를 구현한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
- 필요 시 `BidNoticeSourcePayloadRepository.kt` 보강

## Business flow

```text
1. requestKey로 기존 payload 조회
2. 기존 row가 있으면 duplicate=true response 반환
3. 없으면 itemCount 계산
4. BidNoticeSourcePayload 생성
5. repository.save
6. duplicate=false response 반환
```

## itemCount policy

`itemCount`는 Airflow가 아니라 backend가 `payloadJson`에서 계산한다.

나라장터 목록 응답 기준 후보 경로:

```text
payloadJson.response.body.items.item
```

계산 규칙:

- `item`이 배열이면 배열 길이
- `item`이 객체 하나면 `1`
- `item`이 없거나 `items`가 없으면 `0`

이 로직은 "공고 도메인 파싱"이 아니라 저장 메타데이터 산출로 본다. 따라서 이번 raw ingestion slice에 포함한다.

## Race condition note

동일한 `requestKey`가 동시에 들어올 수 있다.

1차 구현은 아래 중 하나를 택한다.

- 저장 전 `findByRequestKey` 후 save, unique constraint 충돌 시 재조회해서 duplicate 응답
- PostgreSQL upsert를 별도 repository로 구현

현재 프로젝트 단순성을 고려하면 전자를 우선 추천한다.

## Acceptance criteria

- [ ] 신규 `requestKey`는 새 row로 저장된다.
- [ ] 같은 `requestKey`는 새 row를 만들지 않고 기존 row를 반환한다.
- [ ] 중복 요청은 예외가 아니라 성공 응답이다.
- [ ] `itemCount`가 payload 구조에 따라 계산된다.
- [ ] `requestParams`, `payloadJson`은 원본 구조를 유지한다.

## Test handoff

- 신규 저장 service 테스트.
- 중복 requestKey service 테스트.
- 배열 item/object item/missing item 각각의 `itemCount` 계산 테스트.
- 동시에 같은 requestKey가 들어오는 경우에 대한 최소 통합 테스트 또는 repository unique constraint 테스트.

---

## Slice B4. internal API controller 추가

## Status

Ready after B2, B3

## What to build

Airflow가 호출할 내부 HTTP API를 추가한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadController.kt`

## Endpoint

```http
POST /internal/v1/nara/source-payloads
```

## Controller responsibility

- request body 검증/역직렬화
- service 호출
- 신규 저장이면 `201 Created`
- 중복이면 `200 OK`

Controller는 `Repository`를 직접 호출하지 않는다.

## Acceptance criteria

- [ ] 신규 payload 요청에 `201 Created`와 `duplicate=false`를 반환한다.
- [ ] 중복 payload 요청에 `200 OK`와 `duplicate=true`를 반환한다.
- [ ] response `requestKey`는 request `requestKey`와 동일하다.

## Test handoff

- MockMvc 또는 WebMvcTest로 신규 저장 응답 확인.
- 중복 저장 응답 확인.
- 필수 필드 누락/잘못된 enum에 대한 실패 응답 확인.

---

## Slice B5. internal API 보안 최소 구조

## Status

Ready after B4

## What to build

로컬 E2E를 막지 않는 선에서 내부 API 보호 구조를 준비한다.

## Recommended policy

1차:

```text
mate.internal-api.ingestion-token 설정값이 있으면 Authorization: Bearer <token> 검사
설정값이 비어 있으면 local/dev에서는 통과
운영 profile에서는 token 필수로 전환 가능하게 설계
```

`mate-pipelines`는 이미 `MATE_BACKEND_INGESTION_TOKEN`이 있을 때 Bearer token을 보낸다.

## Expected files

구현 방식에 따라 달라진다.

- `global/config/SecurityConfig.kt`
- 또는 internal API 전용 filter/interceptor
- application 설정 파일

## Acceptance criteria

- [ ] token이 비어 있는 local/dev 설정에서는 로컬 E2E가 가능하다.
- [ ] token이 설정되어 있으면 올바른 Bearer token만 통과한다.
- [ ] 잘못된 token은 401 또는 403으로 실패한다.
- [ ] `/internal/**` 외 사용자 API 보안 정책과 충돌하지 않는다.

## Test handoff

- token 비활성 local 테스트.
- token 활성 성공 테스트.
- token 활성 실패 테스트.

---

## Slice B6. mate-pipelines E2E handoff

## Status

Ready after B1-B5

## What to verify with mate-pipelines

backend 구현이 끝나면 `mate-pipelines` 쪽에서 아래를 확인한다.

```text
1. mate-backend local 실행
2. Airflow local 실행
3. nara_bid_backfill_sync 수동 실행
4. bid_notice_source_payloads row 저장 확인
5. 같은 conf로 재실행
6. duplicate=true 응답 또는 중복 저장 없음 확인
```

## Pipeline client compatibility note

현재 `mate-pipelines`의 backend client는 `status == RECEIVED`를 성공 조건으로 본다.

backend가 중복 요청에서 기존 row의 현재 상태를 그대로 반환할 경우, 기존 row가 `PROCESSED`이면 pipeline client가 실패할 수 있다.

후속 조정 방향:

```text
if duplicate == true:
    success, regardless of status
else:
    status must be RECEIVED
```

이 조정은 backend API 구현 후 `mate-pipelines`에서 진행한다.

---

## 전체 흐름

```text
Airflow
-> 나라장터 공고 목록 API 호출
-> Spring internal API로 원본 JSON 전달
-> Spring이 원본 JSONB 저장
-> Spring이 원본 payload를 파싱
-> bid_notices에 공고 기본 정보 upsert
```

Airflow는 스케줄, 재시도, 백필, 외부 API 호출을 담당한다.
Spring은 원본 저장, 도메인 정규화, DB 쓰기 규칙을 담당한다.

---

## Task 1-A. 로컬 DB 구조 준비

## Status

Done

## What to build

로컬 PostgreSQL 컨테이너를 운영 구조와 비슷하게 `mate_app`, `mate_airflow` 논리 DB로 나누고, Spring local profile이 `mate_app`을 바라보게 한다.

## Acceptance criteria

- [x] PostgreSQL 컨테이너 초기화 시 `mate_app` DB가 생성된다.
- [x] PostgreSQL 컨테이너 초기화 시 `mate_airflow` DB가 생성된다.
- [x] Spring local datasource가 `mate_app`으로 연결된다.
- [x] 기존 데이터 유실 가능성이 있는 경우 사용자가 인지할 수 있게 설명한다.

## Test handoff

- Spring local profile이 `mate_app`에 연결되는지 확인한다.
- Flyway migration이 `mate_app`에 적용되는지 확인한다.
- Airflow metadata DB는 `mate_airflow`로 분리되어야 한다.

## Blocked by

None

---

## Task 1-B. 원본 JSON 저장 모델 추가

## Status

Implemented, pending test-agent verification

## What to build

나라장터 API 원본 batch를 재처리 가능한 JSONB payload로 저장할 `bid_notice_source_payloads` 테이블과 JPA Entity/Repository를 추가한다.

## Files

- `mate-api/src/main/resources/db/migration/V4__create_bid_notice_source_payloads.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayload.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/enums/NaraSourceOperation.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/enums/SourcePayloadStatus.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepository.kt`

## Acceptance criteria

- [x] Flyway migration으로 `bid_notice_source_payloads`가 생성된다.
- [x] `request_key`는 unique 제약을 가진다.
- [x] `request_params`, `payload_json`은 PostgreSQL JSONB로 저장된다.
- [x] Entity는 public setter 없이 비즈니스 메서드로 상태를 변경한다.
- [x] `operation`, `status` enum은 별도 파일로 분리한다.

## Test handoff

- `JsonNode` 기반 `request_params`, `payload_json` 저장/조회가 동작해야 한다.
- 같은 `request_key`를 두 번 저장하면 unique constraint가 동작해야 한다.
- `markProcessed(clock)` 호출 후 `status`, `processedAt`, `errorMessage`가 올바르게 반영되어야 한다.
- `markFailed(message)` 호출 후 `status`, `errorMessage`가 올바르게 반영되어야 한다.
- `errorMessage`는 1000자를 넘지 않아야 한다.

## Test workflow slices

- [x] Entity 단위 테스트: `BidNoticeSourcePayloadTest`
  - 기능/도메인: 나라장터 원본 JSON source payload 엔티티 상태 모델
  - 레이어: Entity
  - 테스트 타입: 단위 테스트
  - 기존 테스트 여부: 없음. `BidNoticeSourcePayload`, `SourcePayloadStatus`, `NaraSourceOperation` 관련 테스트가 아직 없다.
  - 필요한 이유: 원본 payload row의 초기 상태와 처리 상태 전이가 이후 ingestion, parsing, upsert 흐름의 기준이 되며, `Clock` 기반 시간 규칙과 실패 메시지 길이 정책을 조기에 고정해야 한다.
  - 검증 시나리오:
    - 필수 값으로 생성하면 `status`가 `RECEIVED`이고 `processedAt`, `errorMessage`가 `null`이다.
    - `itemCount`를 생략하면 기본값 `0`이 적용된다.
    - `itemCount`를 명시하면 해당 값이 보존된다.
    - `markProcessed(clock)` 호출 시 `status`가 `PROCESSED`로 바뀌고 `processedAt`이 고정 Clock 기준 시각으로 설정된다.
    - 실패 상태에서 `markProcessed(clock)`를 호출하면 기존 `errorMessage`가 제거된다.
    - `markFailed(message)` 호출 시 `status`가 `FAILED`로 바뀌고 실패 메시지가 저장된다.
    - 1000자 실패 메시지는 그대로 저장되고 1001자 실패 메시지는 1000자로 잘린다.
    - `NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK`와 `SourcePayloadStatus` 3종 계약값이 존재한다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayloadTest.kt`
  - 검증 명령: `./gradlew test --tests *BidNoticeSourcePayloadTest`

- [x] Repository/JPA 통합 테스트: `BidNoticeSourcePayloadRepositoryTest`
  - 기능/도메인: 나라장터 원본 JSON source payload PostgreSQL JSONB 저장 모델
  - 레이어: Repository/JPA/DB migration
  - 테스트 타입: 통합 테스트
  - 기존 테스트 여부: 없음. 유사한 Testcontainers 기반 repository 테스트로 `BidNoticeBulkRepositoryImplTest`만 존재한다.
  - 필요한 이유: Task 1-B의 핵심은 PostgreSQL JSONB 원본 보존, `request_key` 중복 방지, enum 문자열 매핑, soft delete 필터, Flyway DDL 적용이 실제 DB에서 동작하는지 확인하는 것이다.
  - 검증 시나리오:
    - nested `requestParams`, `payloadJson`을 저장하고 조회하면 JSON 구조와 값이 유지된다.
    - 저장 후 조회 시 `operation`, `status`, `fetchedAt`, `itemCount`가 유지된다.
    - raw SQL 기준 `operation`, `status`가 enum 문자열로 저장된다.
    - `findByRequestKey`는 존재하는 key를 조회하고 없는 key는 `null`을 반환한다.
    - `existsByRequestKey`는 존재/부재를 true/false로 반환한다.
    - 동일 `requestKey`를 두 번 저장하면 unique constraint 위반이 발생한다.
    - `request_params`, `payload_json` 컬럼이 PostgreSQL `jsonb` 타입으로 생성된다.
    - `request_key` unique constraint와 `operation`, `status`, `fetched_at` index가 존재한다.
    - `softDelete(clock)` 처리된 row는 `@SQLRestriction`에 의해 일반 조회에서 제외된다.
    - 저장된 row의 `createdAt`, `updatedAt` auditing 필드가 설정된다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepositoryTest.kt`
  - 검증 명령: `./gradlew test --tests *BidNoticeSourcePayloadRepositoryTest`

- [x] 최종 검증
  - 테스트 타입: 전체 회귀 테스트
  - 필요한 이유: 새 테스트가 기존 bid 도메인, Flyway, architecture 테스트와 충돌하지 않는지 확인해야 한다.
  - 검증 명령: `./gradlew test`

## Additional test workflow slices - Member boolean column mapping

- [x] Member Entity 단위 테스트 보강: `MemberTest`
  - 기능/도메인: 회원 이메일 인증/2FA boolean 상태 생성 모델
  - 레이어: Entity
  - 테스트 타입: 단위 테스트
  - 기존 테스트 여부: 있음. `MemberTest`에 기본값 false 테스트는 있으나 명시값 true 보존 테스트는 없다.
  - 필요한 이유: `isEmailVerified`, `isTwoFactorEnabled` 생성자 인자가 객체 상태에 반영되는지 고정해야 JPA 매핑 통합 테스트와 책임이 분리된다.
  - 검증 시나리오:
    - `isEmailVerified = true`로 생성하면 `member.isEmailVerified`가 true이다.
    - `isTwoFactorEnabled = true`로 생성하면 `member.isTwoFactorEnabled`가 true이다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberTest.kt`
  - 검증 명령: `./gradlew test --tests *MemberTest`

- [x] Member JPA 매핑 통합 테스트: `MemberJpaMappingTest`
  - 기능/도메인: 회원 boolean 필드와 `members` 테이블 컬럼 매핑
  - 레이어: Entity/JPA/DB migration
  - 테스트 타입: 통합 테스트
  - 기존 테스트 여부: 없음. `MemberTest`는 객체 레벨만 검증하며 `email_verified`, `two_factor_enabled` DB 컬럼 매핑은 검증하지 않는다.
  - 필요한 이유: Kotlin boolean property 이름과 DB snake_case 컬럼명이 불일치하면 운영 DB 저장/조회가 깨진다.
  - 검증 시나리오:
    - true 값으로 저장한 Member의 `email_verified`, `two_factor_enabled` 컬럼이 true로 저장된다.
    - 기본값으로 저장한 Member의 `email_verified`, `two_factor_enabled` 컬럼이 false로 저장된다.
    - `information_schema.columns`에 `email_verified`, `two_factor_enabled` 컬럼이 존재하고 NOT NULL이다.
    - 잘못된 boolean 파생 컬럼명인 `is_email_verified`, `is_two_factor_enabled`는 존재하지 않는다.
    - Member 저장 시 `company_id` FK가 정상 설정된다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberJpaMappingTest.kt`
  - 검증 명령: `./gradlew test --tests *MemberJpaMappingTest`

- [x] Member 매핑 테스트 최종 검증
  - 테스트 타입: 전체 회귀 테스트
  - 필요한 이유: 새 Member 테스트가 기존 도메인, Flyway, architecture 테스트와 충돌하지 않는지 확인해야 한다.
  - 검증 명령: `./gradlew test`

## Additional test workflow slices - Gap closure

- [x] Local DB configuration 정적 테스트: `LocalDatabaseConfigurationTest`
  - 기능/도메인: 로컬 PostgreSQL 논리 DB 분리 설정
  - 레이어: Configuration
  - 테스트 타입: 단위/정적 검증
  - 기존 테스트 여부: 없음. local datasource와 Docker init SQL을 직접 검증하는 테스트가 없다.
  - 필요한 이유: Task 1-A의 `mate_app`, `mate_airflow` 분리 요구사항이 설정 변경으로 깨져도 현재 테스트가 잡지 못한다.
  - 검증 시나리오:
    - local profile datasource URL이 `mate_app` DB를 바라본다.
    - local profile에서 Flyway가 켜져 있고 JPA DDL 모드가 `validate`이다.
    - `docker-compose.yml`의 기본 Postgres DB가 `mate_app`이다.
    - init SQL이 `mate_airflow` DB를 생성한다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/global/config/LocalDatabaseConfigurationTest.kt`
  - 검증 명령: `./gradlew test --tests *LocalDatabaseConfigurationTest`

- [x] BidNoticeSourcePayload Entity 단위 테스트 보강: `BidNoticeSourcePayloadTest`
  - 기능/도메인: 나라장터 원본 JSON source payload 엔티티 경계값/상태 전이
  - 레이어: Entity
  - 테스트 타입: 단위 테스트
  - 기존 테스트 여부: 있음. 생성/기본 상태/음수 itemCount/MateException/주요 전이는 검증되어 있으나 명시 0 경계값, 재처리 시간 갱신, 빈 오류 메시지, 성공 후 실패 전이가 부족하다.
  - 필요한 이유: payload 재처리 흐름에서 상태와 시간 필드는 파서/upsert 단계의 기준이므로 경계값과 재호출 동작을 고정해야 한다.
  - 검증 시나리오:
    - `itemCount = 0`을 명시해도 0으로 보존된다.
    - `markProcessed(clock)`를 다시 호출하면 최신 Clock 기준으로 `processedAt`이 갱신된다.
    - `markFailed("")`는 빈 오류 메시지를 그대로 저장한다.
    - 성공 처리된 payload에 `markFailed(message)`를 호출하면 `FAILED`와 메시지가 반영된다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayloadTest.kt`
  - 검증 명령: `./gradlew test --tests *BidNoticeSourcePayloadTest`

- [x] BidNoticeSourcePayload Repository/JPA 통합 테스트 보강: `BidNoticeSourcePayloadRepositoryTest`
  - 기능/도메인: 나라장터 원본 JSON source payload 저장 상태/DDL 제약
  - 레이어: Repository/JPA/DB
  - 테스트 타입: 통합 테스트
  - 기존 테스트 여부: 있음. JSONB, unique, enum, index, check constraint, auditing, soft delete findAll은 검증되어 있으나 상태 변경 flush/reload, soft-delete requestKey 조회, 컬럼 nullability/length 검증이 부족하다.
  - 필요한 이유: 엔티티 상태 전이가 실제 DB 저장/재조회 후에도 유지되는지와 운영 DDL 제약이 엔티티 정책을 지키는지 확인해야 한다.
  - 검증 시나리오:
    - `markProcessed(clock)` 후 저장/재조회하면 `PROCESSED`, `processedAt`, `errorMessage = null`이 유지된다.
    - `markFailed(longMessage)` 후 저장/재조회하면 `FAILED`와 1000자 메시지가 유지된다.
    - soft-delete된 row는 `findByRequestKey`, `existsByRequestKey`에서도 제외된다.
    - 주요 컬럼의 NOT NULL과 문자열 길이 제약이 migration에 존재한다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepositoryTest.kt`
  - 검증 명령: `./gradlew test --tests *BidNoticeSourcePayloadRepositoryTest`

- [x] Member Entity/JPA 테스트 보강: `MemberTest`, `MemberJpaMappingTest`
  - 기능/도메인: 회원 생성 상태값과 boolean DB hydrate/default 매핑
  - 레이어: Entity/JPA/DB
  - 테스트 타입: 단위 + 통합 테스트
  - 기존 테스트 여부: 있음. boolean 기본/명시 저장 및 컬럼 존재는 검증되어 있으나 status 명시값, 두 boolean 동시 true, JPA 재조회 hydrate, DB default 메타데이터 검증이 부족하다.
  - 필요한 이유: Kotlin boolean property와 DB snake_case 컬럼 매핑은 저장뿐 아니라 재조회에서도 깨질 수 있고, DB default가 migration에서 사라지면 raw insert/운영 데이터 보정에 영향을 준다.
  - 검증 시나리오:
    - `status` 명시값이 보존된다.
    - `isEmailVerified`, `isTwoFactorEnabled`를 동시에 true로 생성하면 모두 true이다.
    - 저장 후 persistence context를 비우고 JPA로 재조회해도 boolean true/false가 hydrate된다.
    - `email_verified`, `two_factor_enabled` 컬럼 default가 false이다.
  - 예상 테스트 파일:
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberTest.kt`
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberJpaMappingTest.kt`
  - 검증 명령:
    - `./gradlew test --tests *MemberTest`
    - `./gradlew test --tests *MemberJpaMappingTest`

## Additional test workflow slices - Coverage gap closure

- [x] Money VO 단위 테스트 보강: `MoneyTest`
  - 기능/도메인: 금액 값 객체와 Kotlin 확장 프로퍼티
  - 레이어: VO
  - 테스트 타입: 단위 테스트
  - 기존 테스트 여부: 있음. Long/BigDecimal factory, ZERO, 일부 equals/hashCode는 있으나 Int 확장 프로퍼티, toString, equals 분기 일부와 scale 정규화/DB round-trip 계약이 부족하다.
  - 필요한 이유: `Money`, `MoneyKt` 커버리지 미달은 실제 값 객체 계약과 확장 프로퍼티 분기 누락에서 발생한다. 또한 BigDecimal scale 차이가 DB 저장/조회 후 equality를 바꾸지 않도록 canonical scale 정책을 고정해야 한다.
  - 검증 시나리오:
    - `Int.wons` 확장 프로퍼티로 Money를 생성한다.
    - `toString()`은 amount 문자열을 반환한다.
    - 자기 자신과 equals 비교 시 true이다.
    - null 또는 다른 타입과 equals 비교 시 false이다.
    - BigDecimal scale이 달라도 같은 금액이면 equals/hashCode가 동일하다.
    - Money는 내부 amount를 소수점 둘째 자리 scale로 정규화하되 DB Long 저장 계약에 맞춰 원 단위 정수 금액만 허용한다.
    - 소수점 둘째 자리까지 반올림 없이 표현할 수 없는 금액은 `MateException(INVALID_INPUT_VALUE)`를 던진다.
    - 원 단위가 아닌 소수 금액은 `MateException(INVALID_INPUT_VALUE)`를 던진다.
    - scale만 다른 같은 금액은 MoneyConverter round-trip 후에도 동일한 Money로 복원된다.
  - 예상 테스트 파일:
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/vo/MoneyTest.kt`
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/vo/MoneyConverterTest.kt`
  - 검증 명령:
    - `./gradlew test --tests *MoneyTest`
    - `./gradlew test --tests *MoneyConverterTest`

- [x] Bid relation Entity 단위 테스트 신규: `RegionTest`, `BidNoticeAttachmentTest`, `BidNoticeIndustryTest`, `BidNoticeParticipationRegionTest`
  - 기능/도메인: 입찰공고 지역/첨부/업종/참여지역 연관 엔티티
  - 레이어: Entity
  - 테스트 타입: 단위 테스트
  - 기존 테스트 여부: 없음. 해당 엔티티들은 커버리지 0%이다.
  - 필요한 이유: 생성자 필드 보존, 연관 객체 연결, boolean 기본값/명시값은 이후 parser/upsert 단계의 기본 계약이다.
  - 검증 시나리오:
    - Region root 생성 시 code/name/depth/parent/id가 올바르다.
    - Region child 생성 시 parent가 보존된다.
    - BidNoticeAttachment 생성 시 bidNotice/fileName/fileUrl/id가 올바르다.
    - BidNoticeIndustry 생성 시 bidNotice/industry/isMain 기본 false와 명시 true가 올바르다.
    - BidNoticeParticipationRegion 생성 시 bidNotice/region/id가 올바르다.
  - 예상 테스트 파일:
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/RegionTest.kt`
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeAttachmentTest.kt`
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeIndustryTest.kt`
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeParticipationRegionTest.kt`
  - 검증 명령: `./gradlew test --tests '*RegionTest' --tests '*BidNoticeAttachmentTest' --tests '*BidNoticeIndustryTest' --tests '*BidNoticeParticipationRegionTest'`

- [x] Bid relation JPA 통합 테스트 신규: `BidNoticeRelationJpaMappingTest`
  - 기능/도메인: 입찰공고 지역/첨부/업종/참여지역 DB 매핑
  - 레이어: JPA/DB
  - 테스트 타입: 통합 테스트
  - 기존 테스트 여부: 없음. BidNotice bulk insert 테스트는 bid_notices 저장만 검증하며 relation 테이블 FK/컬럼/soft-delete를 검증하지 않는다.
  - 필요한 이유: 연관 엔티티는 생성 테스트만으로 FK 컬럼, unique, soft-delete, NOT NULL/length migration 회귀를 잡을 수 없다.
  - 검증 시나리오:
    - Region parent-child 저장/재조회 시 self parent FK가 유지된다.
    - Region code unique 제약이 동작한다.
    - softDelete된 Region은 일반 JPA 조회에서 제외된다.
    - Attachment/Industry/ParticipationRegion 저장 후 raw SQL FK/컬럼 값이 맞다.
    - relation 테이블 주요 컬럼 NOT NULL/length 제약이 존재한다.
  - 예상 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeRelationJpaMappingTest.kt`
  - 검증 명령: `./gradlew test --tests *BidNoticeRelationJpaMappingTest`

- [x] Company Entity/JPA 테스트 보강: `CompanyTest`, `CompanyJpaMappingTest`
  - 기능/도메인: 회사 엔티티 생성/업력/DB 매핑
  - 레이어: Entity/JPA/DB
  - 테스트 타입: 단위 + 통합 테스트
  - 기존 테스트 여부: 단위 테스트 있음. JPA hydrate/DDL 검증은 없음.
  - 필요한 이유: Company 커버리지 미달 중 일부는 protected setter 산출물이지만, nullable optional field와 embedded/enum DB 매핑은 의미 있게 보강 가능하다.
  - 검증 시나리오:
    - optional 필드를 생략하면 null이다.
    - 미래 설립연도는 음수 업력이 되지 않도록 0년으로 보정한다.
    - 저장 후 재조회하면 enum, embedded address, optional 값들이 hydrate된다.
    - 주요 컬럼 NOT NULL/length/default nullable 계약이 migration에 존재한다.
  - 예상 테스트 파일:
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/company/entity/CompanyTest.kt`
    - `mate-api/src/test/java/kr/co/mate/mate_api/domain/company/entity/CompanyJpaMappingTest.kt`
  - 검증 명령:
    - `./gradlew test --tests *CompanyTest`
    - `./gradlew test --tests *CompanyJpaMappingTest`

- [x] JaCoCo Kotlin/JPA generated coverage exclude 조정
  - 기능/도메인: coverage verification 설정
  - 레이어: Build configuration
  - 테스트 타입: 설정 검증
  - 기존 테스트 여부: 없음. `MateApiApplication`만 exclude되어 top-level `MateApiApplicationKt`가 검증 대상에 남아 있고, `Member`, `Company`는 Kotlin/JPA `protected set` 산출물이 클래스별 80% 검증을 왜곡한다.
  - 필요한 이유: Kotlin top-level main wrapper는 애플리케이션 진입점 산출물이고, `Member`, `Company`의 미커버 라인은 의미 있는 도메인 분기가 아니라 JPA용 protected setter 산출물이므로 클래스별 80% 테스트 대상으로 부적절하다.
  - 검증 시나리오:
    - `jacocoTestReport` exclude에 `**/MateApiApplicationKt.class`가 포함된다.
    - `jacocoTestCoverageVerification` exclude에 `*.MateApiApplicationKt`가 포함된다.
    - `jacocoTestReport`에는 `Company`, `Member` entity class가 남아 리포트에서 도메인 로직 커버리지를 확인할 수 있다.
    - `jacocoTestCoverageVerification` exclude에는 현재 도메인 로직이 없는 `Member`만 유지하고, `Company`는 업력 계산 정책을 게이트가 보호하도록 제외하지 않는다.
  - 예상 수정 파일: `mate-api/build.gradle.kts`
  - 검증 명령: `./gradlew test jacocoTestCoverageVerification`

## Blocked by

- Task 1-A

---

## Historical task mapping

예전 `Task 1-C. 나라장터 원본 payload 수신 Internal API`는 이 문서 상단의 최신 handoff로 대체한다.

대체된 최신 구현 단위:

```text
Current Backend Handoff. Airflow raw payload ingestion API
-> Slice B1. source payload 모델에 collectionMode 추가
-> Slice B2. internal ingestion DTO 추가
-> Slice B3. NaraSourcePayloadIngestionService 구현
-> Slice B4. internal API controller 추가
-> Slice B5. internal API 보안 최소 구조
```

이유:

- `mate-pipelines`의 실제 구현이 `daily_nara_bid_sync`에서 `nara_bid_backfill_sync`, `nara_bid_incremental_sync`로 바뀌었다.
- request body에 `collectionMode`가 추가되었다.
- 중복 `requestKey`는 `duplicate=true` 응답으로 성공 처리하는 방향으로 계약이 구체화되었다.
- 따라서 backend 구현 에이전트는 오래된 Task 1-C가 아니라 문서 상단의 B1-B5를 기준으로 진행한다.

---

## Task 1-D. 나라장터 공고 목록 payload 파서 추가

## Status

Pending

## What to build

저장된 원본 JSON에서 나라장터 공고 item 목록을 꺼내 우리 도메인에서 사용할 입력 모델로 변환한다.

이 태스크는 "JSON 구조 해석"까지만 담당한다. DB upsert는 Task 1-E에서 한다.

## Implementation scope

- `payloadJson.response.body.items.item` 위치에서 공고 item을 추출한다.
- 나라장터 응답에서 `item`이 배열로 오는 경우와 단건 객체로 오는 경우를 모두 처리한다.
- 공고 원본키인 `bidNtceNo`, `bidNtceOrd`를 필수 값으로 다룬다.
- 공고명, 공고기관/수요기관, 입찰 기간, 금액, URL 등 1차 기본 필드를 파싱한다.
- 파싱 결과는 DB Entity가 아니라 command/result 형태로 분리한다.

## Acceptance criteria

- [ ] 배열 형태 item을 여러 개의 파싱 결과로 변환한다.
- [ ] 단건 객체 item을 하나의 파싱 결과로 변환한다.
- [ ] item이 없으면 빈 목록으로 처리한다.
- [ ] 필수 원본키가 없으면 해당 payload 처리를 실패시킬 수 있는 오류를 낸다.
- [ ] 파서는 Repository나 JPA Entity에 직접 의존하지 않는다.

## Test handoff

- item 배열 파싱 테스트
- item 단건 파싱 테스트
- item 없음 테스트
- `bidNtceNo` 누락 실패 테스트
- `bidNtceOrd` 누락 실패 테스트
- 날짜/금액 파싱 실패 정책 테스트

## Blocked by

- Current Backend Handoff B1-B5

---

## Task 1-E. `bid_notices` upsert 처리

## Status

Pending

## What to build

파싱된 나라장터 공고 목록을 `bid_notices` 테이블에 신규 저장하거나 기존 row를 갱신한다.

기준 원본키는 `bidNtceNo + bidNtceOrd`다.

## Implementation scope

- `bidNtceNo + bidNtceOrd` 기준으로 기존 공고를 조회한다.
- 기존 공고가 없으면 신규 생성한다.
- 기존 공고가 있으면 공고 기본 정보를 갱신한다.
- 같은 `bidNtceNo`라도 `bidNtceOrd`가 다르면 별도 row로 저장한다.
- source payload 처리 성공 시 `BidNoticeSourcePayload.markProcessed(clock)`을 호출한다.
- 처리 실패 시 `BidNoticeSourcePayload.markFailed(message)`를 호출한다.

## Acceptance criteria

- [ ] 신규 공고는 insert된다.
- [ ] 기존 공고는 같은 원본키 기준으로 update된다.
- [ ] `bidNtceNo`가 같고 `bidNtceOrd`가 다르면 별도 공고로 insert된다.
- [ ] 정상 처리된 source payload는 `PROCESSED`가 된다.
- [ ] 처리 실패한 source payload는 `FAILED`가 되고 실패 메시지를 가진다.

## Test handoff

- 신규 공고 insert 테스트
- 기존 공고 update 테스트
- 같은 공고번호/다른 차수 별도 저장 테스트
- payload 처리 성공 상태 변경 테스트
- payload 처리 실패 상태 변경 테스트
- 트랜잭션 롤백 정책 테스트

## Blocked by

- Task 1-D

---

## Task 1-F. 기존 Spring Scheduler feature flag 처리

## Status

Pending

## What to build

Airflow 수집 경로와 기존 Spring Scheduler가 동시에 돌아 중복 수집하지 않게 한다.

기존 `BidNoticeSyncScheduler`는 fallback 용도로 남기되, 설정값으로 켜고 끌 수 있게 한다.

## Implementation scope

- `BidNoticeSyncScheduler`에 enabled property를 적용한다.
- local 기본값은 Airflow 주 경로에 맞춰 비활성화한다.
- 필요 시 fallback으로 다시 켤 수 있게 property 이름을 명확히 한다.

## Acceptance criteria

- [ ] scheduler enabled=false일 때 스케줄 수집이 실행되지 않는다.
- [ ] scheduler enabled=true일 때 기존 스케줄 수집이 실행된다.
- [ ] 설정 이름이 Airflow 전환 의도를 드러낸다.
- [ ] 운영자가 설정만 보고 중복 수집 위험을 이해할 수 있다.

## Test handoff

- property false일 때 scheduler 비활성 테스트
- property true일 때 scheduler 활성 테스트
- 기본 local profile 설정 확인

## Blocked by

- Current Backend Handoff B4-B5

---

## Moved to mate-pipelines

아래 작업들은 `mate-backend` 구현 작업이 아니라 `mate-pipelines` 구현 작업이므로 이 문서에서 제거하고, `mate-pipelines/task.md`를 기준으로 관리한다.

```text
Former Task 1-G. mate-pipelines Airflow 최소 DAG 추가
-> moved to /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/task.md
-> current DAG names:
   - nara_bid_backfill_sync
   - nara_bid_incremental_sync

Former Task 1-H. 로컬 실행 문서와 학습 튜토리얼 정리
-> moved to /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/docs/nara-local-runbook.md
-> backend에는 internal API 구현과 DB 저장 확인 지점만 남긴다.
```
