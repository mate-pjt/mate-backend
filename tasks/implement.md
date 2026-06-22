# Backend 기능 구현 작업표

이 문서는 `implementation_plan.md`를 backend 기능 구현 단위로 나눈 실행 태스크다.

테스트 매트릭스, 테스트 slice, 리뷰 finding, 최종 QC 기록은 각각 별도 workflow 문서에서 관리한다.
이 문서에는 기능 개발 agent가 실행할 구현 slice, acceptance criteria, test handoff, review focus, validation 결과만 기록한다.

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

## Slice B3. NaraSourcePayloadIngestionService 구현

## Status

Implemented, superseded by Slice J2 jOOQ persistence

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

- [x] 신규 `requestKey`는 새 row로 저장된다.
- [x] 같은 `requestKey`는 새 row를 만들지 않고 기존 row를 반환한다.
- [x] 중복 요청은 예외가 아니라 성공 응답이다.
- [x] `itemCount`가 payload 구조에 따라 계산된다.
- [x] `requestParams`, `payloadJson`은 원본 구조를 유지한다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`

## Behavior changed

- `requestKey` 기준으로 나라장터 원본 payload 저장이 멱등 처리된다.
- 기존 row가 있으면 새 저장 없이 `duplicate=true` 응답을 반환한다.
- soft-deleted row가 있으면 운영자 삭제 의도를 보존하기 위해 복구하지 않고 `duplicate=true` 응답을 반환한다.
- 신규 row 저장 중 unique 충돌이 발생하면 기존 row를 재조회해 duplicate 성공 응답으로 복구한다.
- `payloadJson.response.body.items.item` 구조에서 `itemCount`를 계산한다.
- `fetchedAt`은 application `Clock` zone 기준 `LocalDateTime`으로 변환해 저장한다.

## Review focus

- Slice J2에서 JPA `DataIntegrityViolationException` 복구 경로를 jOOQ `ON CONFLICT DO NOTHING`으로 대체했다.
- soft-deleted row를 자동 복구하지 않는 정책이 운영자 삭제 의도와 맞는지 확인한다.
- `Clock` zone 기반 `OffsetDateTime` 변환이 운영 시간 정책과 맞는지 확인한다.
- `itemCount` 계산이 raw ingestion 책임 범위 안에 머무는지 확인한다.

## Validation run

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
```

## Test handoff

- 신규 저장 service 테스트.
- 중복 requestKey service 테스트.
- 배열 item/object item/missing item 각각의 `itemCount` 계산 테스트.
- 동시에 같은 requestKey가 들어오는 경우에 대한 최소 통합 테스트 또는 repository unique constraint 테스트.

## Slice J1. jOOQ codegen 기반 준비

## Status

Implemented, pending next jOOQ migration slice

## What to build

Flyway migration이 적용된 실제 PostgreSQL 스키마를 기준으로 jOOQ Kotlin 코드를 생성할 수 있는 기반을 만든다.

## Changed files

- `mate-api/build.gradle.kts`
- `mate-api/src/jooqCodegen/java/kr/co/mate/codegen/jooq/JooqCodegenRunner.java`

## Behavior changed

- `./gradlew jooqCodegen` 실행 시 Testcontainers PostgreSQL 16 컨테이너를 띄운다.
- 빈 컨테이너 DB에 `src/main/resources/db/migration`의 Flyway migration을 적용한다.
- migration이 끝난 DB 스키마를 jOOQ가 읽어서 `build/generated-sources/jooq` 아래 Kotlin 코드를 생성한다.
- 생성된 jOOQ 코드는 `main` Kotlin source set에 포함된다.
- 코드 생성 실행기 패키지는 `.gitignore`의 `build/` 규칙과 충돌하지 않도록 `kr.co.mate.codegen.jooq`를 사용한다.

## Review focus

- Testcontainers 기반 codegen이 local DB 상태에 의존하지 않는지 확인한다.
- 생성 코드 위치가 커밋 대상이 아닌 `build/generated-sources/jooq`로 유지되는지 확인한다.
- `compileKotlin` 자동 연결 여부는 다음 slice에서 개발 편의성과 Docker 의존성을 비교해 결정한다.

## Validation run

```bash
cd mate-api
./gradlew jooqCodegen
```

결과:

- Flyway V1~V4 migration 적용 성공.
- jOOQ Kotlin 코드 생성 성공.
- `build/generated-sources/jooq/kr/co/mate/mate_api/generated/jooq` 아래 생성 파일 확인.

## Test handoff

- 별도 테스트 추가 없이 build/codegen 검증으로 우선 확인한다.
- 다음 jOOQ migration slice에서 생성된 `Tables`, `Record` 타입을 실제 repository 구현에 연결한다.

## Slice J2. source payload 저장을 jOOQ ON CONFLICT로 전환

## Status

Implemented, pending broader regression validation

## What to build

JPA `saveAndFlush` 후 unique 예외를 복구하던 원본 payload 저장 흐름을 PostgreSQL `ON CONFLICT DO NOTHING RETURNING` 기반 jOOQ 저장 흐름으로 바꾼다.

## Changed files

- `mate-api/build.gradle.kts`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadIngestionRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadInsertResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadUniqueConflictIntegrationTest.kt`

## Behavior changed

- `compileKotlin` 전에 `jooqCodegen`이 실행되도록 연결했다.
- 서비스는 JPA repository와 `TransactionTemplate` 대신 `BidNoticeSourcePayloadIngestionRepository` interface에 의존한다.
- 실제 저장 구현은 `BidNoticeSourcePayloadJooqRepository`가 담당한다.
- 신규 row는 `INSERT ... ON CONFLICT (request_key) DO NOTHING RETURNING *` 흐름으로 저장한다.
- `request_key`가 이미 있으면 예외를 던지지 않고 soft-deleted row까지 포함해 기존 row를 조회한 뒤 `duplicate=true`를 반환한다.
- `itemCount` 계산과 `fetchedAt`의 application `Clock` zone 변환은 서비스 책임으로 유지한다.
- `created_at`, `updated_at`은 애플리케이션에서 직접 만들지 않고 DB default에 맡긴다.

## Review focus

- jOOQ repository가 JPA `@SQLRestriction("deleted_at IS NULL")`에 영향받지 않고 soft-deleted row를 멱등성 대상으로 조회하는지 확인한다.
- `ON CONFLICT DO NOTHING RETURNING`에서 insert 결과가 없을 때 기존 row 재조회가 항상 duplicate 성공으로 이어지는지 확인한다.
- 서비스가 persistence interface에만 의존하는 구조가 과한 추상화가 아닌지 확인한다.
- `fetchedAt`은 서비스에서 변환하고 audit timestamp는 DB default에 맡기는 책임 분리가 적절한지 확인한다.

## Validation run

```bash
cd mate-api
./gradlew compileKotlin
./gradlew compileTestKotlin
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
```

결과:

- 앱 컴파일 성공.
- 테스트 컴파일 성공.
- 서비스 단위 테스트 성공.
- PostgreSQL 저장 통합 테스트 성공.
- 같은 requestKey 동시 요청 통합 테스트 성공.

## Test handoff

- jOOQ repository 자체의 SQL 생성/결과 매핑 단위는 통합 테스트로 우선 검증한다.
- controller slice 이후 HTTP 응답 기준 `201 Created`, `200 OK duplicate=true` 검증을 추가한다.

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

## Slice J4. JaCoCo generated jOOQ coverage exclude

## Status

Implemented

## What changed

inspect workflow의 `jacocoTestCoverageVerification`에서 jOOQ generated classes가 클래스별 80% 커버리지 검증 대상으로 포함되어 실패하던 문제를 수정했다.

## Changed files

- `mate-api/build.gradle.kts`
  - `jacocoTestReport` classDirectories exclude에 `**/generated/jooq/**`를 추가했다.
  - `jacocoTestCoverageVerification` excludes에 `kr.co.mate.mate_api.generated.jooq.*`를 추가했다.

## Behavior changed

- jOOQ generated source는 JaCoCo 리포트와 커버리지 verification 대상에서 제외된다.
- 비즈니스 코드, repository 구현, 테스트 코드는 변경하지 않았다.
- source payload jOOQ persistence 검증은 기존 repository/service 테스트로 유지한다.

## Acceptance criteria result

- [x] generated jOOQ classes가 coverage gate를 깨지 않는다.
- [x] application/source payload production coverage gate는 유지된다.
- [x] inspect QC 3단계가 모두 통과한다.

## Test handoff

- 추가 테스트 코드는 없다.
- build configuration 변경이므로 Gradle QC gate로 검증한다.

## Review focus

- JaCoCo exclude 패턴이 `kr.co.mate.mate_api.generated.jooq` generated package로 충분히 좁게 제한되어 있는지 확인한다.
- 실제 application package coverage가 의도치 않게 제외되지 않는지 확인한다.

## Validation run

- `2026-06-22 10:54 KST` `./gradlew jacocoTestCoverageVerification` - pass
- `2026-06-22 10:55 KST` `./gradlew clean build -x test` - pass
- `2026-06-22 10:56 KST` `./gradlew test` - pass
- `2026-06-22 10:57 KST` `./gradlew jacocoTestCoverageVerification` - pass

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

아래 작업들은 `mate-backend` 구현 작업이 아니라 `mate-pipelines` 구현 작업이므로 이 문서에서 제거하고, `mate-pipelines/tasks/implement.md`를 기준으로 관리한다.

```text
Former Task 1-G. mate-pipelines Airflow 최소 DAG 추가
-> moved to /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/tasks/implement.md
-> current DAG names:
   - nara_bid_backfill_sync
   - nara_bid_incremental_sync

Former Task 1-H. 로컬 실행 문서와 학습 튜토리얼 정리
-> moved to /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/docs/nara-local-runbook.md
-> backend에는 internal API 구현과 DB 저장 확인 지점만 남긴다.
```

---

## Slice J3. source payload JPA 잔재 제거

## Status

Implemented, pending next-slice approval

## What changed

원본 payload 저장 경로를 jOOQ 기준으로 고정하고, 더 이상 production에서 쓰지 않는 source payload JPA entity/repository를 제거했다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayload.kt`
  - 삭제. source payload는 JPA entity가 아니라 jOOQ repository가 직접 저장한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepository.kt`
  - 삭제. `request_key` 멱등성 처리는 `BidNoticeSourcePayloadJooqRepository`가 담당한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`
  - `IllegalStateException` 직접 throw를 `MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, ...)`로 교체했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
  - `ingest()`에 Spring transaction 경계를 명시했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayloadTest.kt`
  - 삭제. JPA entity 행위 테스트는 더 이상 유효하지 않다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepositoryTest.kt`
  - 삭제. Spring Data JPA repository 테스트는 더 이상 유효하지 않다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepositoryTest.kt`
  - 추가. jOOQ 저장, 중복 멱등성, soft-delete duplicate 정책, DB 스키마 제약을 검증한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceIntegrationTest.kt`
  - JPA repository/EntityManager 검증을 제거하고 JdbcTemplate 기반 row 검증으로 전환했다.

## Behavior changed

- `bid_notice_source_payloads` 저장은 jOOQ `ON CONFLICT DO NOTHING` 경로만 사용한다.
- soft-delete된 `request_key`가 재수신되어도 row를 복구하지 않고 `duplicate=true`로 응답한다.
- source payload 테스트 기준은 JPA 매핑이 아니라 jOOQ 저장 계약과 DB 제약으로 바뀌었다.

## Acceptance criteria result

- [x] source payload production JPA entity를 제거했다.
- [x] source payload Spring Data JPA repository를 제거했다.
- [x] jOOQ repository가 신규 저장과 duplicate 성공을 담당한다.
- [x] soft-delete row 포함 duplicate 정책을 테스트로 고정했다.
- [x] production 코드에서 직접 `IllegalStateException`을 던지지 않는다.

## Test handoff

- test workflow는 source payload에 대해 JPA 매핑 테스트를 만들지 않는다.
- `BidNoticeSourcePayloadJooqRepositoryTest`를 기준으로 JSONB, unique, check constraint, soft-delete duplicate 정책을 보강한다.
- 이후 payload 처리 상태 변경(`PROCESSED`, `FAILED`)이 필요해지면 jOOQ update repository slice로 별도 테스트를 추가한다.

## Review focus

- jOOQ repository가 DB row shape을 서비스로 직접 누출하지 않는지 확인한다.
- `MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, ...)` 사용이 현재 예외 정책에 맞는지 확인한다.
- `@Transactional` 경계가 ingestion API 흐름에 충분한지 확인한다.

## Validation run

- `2026-06-21 17:17 KST` `./gradlew compileKotlin compileTestKotlin` - pass
- `2026-06-21 17:18 KST` `./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'` - pass

## Blocked by

None
