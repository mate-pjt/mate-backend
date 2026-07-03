# Backend 기능 구현 작업표

## Handoff Summary

- Track: `MAT-23-industry-master-raw-ingest-refactor`
- Implemented slices: R1 업종 원문 snapshot 저장 기반, R2 원문 snapshot 저장 port/adapter, R3 나라장터 업종 raw payload parser, R4 raw ingest API 교체
- Changed files: migration, enum, jOOQ generated sources, 업종 source payload port/adapter, parser, raw ingest use case/service/controller/request/response
- Behavior changed: MAT-22 item bulk upsert API가 제거되고, 원문 snapshot 저장 후 즉시 정규화하는 raw ingest API로 교체됐다.
- Validation: `./gradlew jooqCodegen`, `./gradlew compileKotlin`, `./gradlew ktlintCheck`, `./gradlew test`
- Known gaps/risks: 새 raw ingest API의 세부 테스트 매트릭스는 test workflow가 독립적으로 판단한다.
- Next phase: test

track: MAT-23-industry-master-raw-ingest-refactor
status: completed

이 문서는 `mate-backend` implement workflow가 관리한다.

현재 문서는 `implementation_plan.md`의 `active_track: MAT-23-industry-master-raw-ingest-refactor`에 맞춘 기능 개발 명세다.
이전 track의 구현 이력은 Git history, GitHub PR, Linear에서 확인하고, 이 파일은 현재 개발할 기능만 유지한다.

## 현재 목표

MAT-22에서 만든 업종 마스터 item bulk upsert API를 나라장터 업종 API 원문 JSON을 받는 raw ingest API로 리팩터링한다.

```text
mate-pipelines / Airflow
-> 나라장터 업종 및 근거법규 API 호출
-> backend raw ingest API로 원문 JSON 전달
-> industry_source_payloads snapshot 저장
-> 같은 요청 안에서 payloadJson 파싱
-> IndustryMasterUseCase.upsertAll()
-> industries / industry_category_mappings 저장 또는 갱신
-> 처리 결과 응답
```

## 공통 구현 원칙

- 사용자 화면용 API가 아니라 내부 시스템 간 API다.
- 새 endpoint는 `/internal/v1/nara/industry-master/source-payloads/ingest`로 둔다.
- Airflow는 나라장터 업종 API 원문 JSON을 backend에 전달하고, 업종 item을 backend command 형태로 정규화하지 않는다.
- backend는 원문 snapshot 저장과 즉시 정규화를 같은 ingest 요청 안에서 처리한다.
- 업종은 공고 source payload처럼 별도 process API를 만들지 않는다.
- `requestKey`는 unique로 관리해 같은 batch 중복 전달을 멱등 처리한다.
- 상태는 1차로 `RECEIVED`, `PROCESSED`, `FAILED`만 사용한다.
- `PARTIALLY_PROCESSED`는 이번 track에서 사용하지 않는다.
- 정상 처리 결과는 source payload 저장 결과와 industry upsert count를 함께 반환한다.
- parser는 `indstrytyCd`, `indstrytyNm`을 필수로 본다.
- Mate 대분류는 나라장터 원문에 없으므로 기본 `ETC`로 정규화한다.
- 기존 MAT-22 `/internal/v1/industries/bulk-upsert` API는 새 raw ingest API로 교체한다.
- Airflow DAG/client, 사용자 업종 검색 API, 관리자 API, 공고 source payload 구조 변경은 이번 범위가 아니다.
- 구현 agent는 테스트나 리뷰를 위한 안내를 작성하지 않는다.

## 구현 Slice

### R1. 업종 원문 snapshot 저장 기반

#### Status

[x] Completed

#### Goal

나라장터 업종 API 원문 JSON을 저장할 `industry_source_payloads` 테이블과 상태 모델을 추가하고 jOOQ generated code를 갱신한다.

#### Expected files

- `mate-api/src/main/resources/db/migration/V7__industry_source_payloads.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/industry/entity/enums/IndustrySourcePayloadStatus.kt`
- jOOQ generated sources under `mate-api/build/generated-sources/jooq`

#### Acceptance criteria

- [ ] `industry_source_payloads` 테이블이 추가된다.
- [ ] `request_key`는 unique 제약을 가진다.
- [ ] `request_params`, `payload_json`은 JSONB로 저장할 수 있다.
- [ ] 상태는 `RECEIVED`, `PROCESSED`, `FAILED`를 표현할 수 있다.
- [ ] `fetched_at`, `processed_at`, count 필드, `error_message`, audit time을 저장할 수 있다.
- [ ] 주요 table/column/constraint에 한국어 SQL 주석을 남긴다.
- [ ] jOOQ generated table/record가 새 스키마를 반영한다.

#### Changed files

- `mate-api/src/main/resources/db/migration/V7__industry_source_payloads.sql`
  - 나라장터 업종 원문 응답을 저장할 `industry_source_payloads` 테이블을 추가했다.
  - `request_key` unique, JSONB 원문 저장, 처리 상태/count/error/audit 필드를 추가했다.
  - 원문 snapshot 테이블의 책임과 주요 제약에 한국어 SQL 주석을 남겼다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/industry/entity/enums/IndustrySourcePayloadStatus.kt`
  - 업종 source payload 처리 상태 `RECEIVED`, `PROCESSED`, `FAILED`를 추가했다.
  - 업종 ingest가 원문 저장과 즉시 정규화를 함께 처리한다는 상태 모델의 이유를 KDoc으로 남겼다.
- `mate-api/build/generated-sources/jooq/kr/co/mate/mate_api/generated/jooq/tables/IndustrySourcePayloads.kt`
  - `industry_source_payloads` 테이블에 대한 jOOQ generated table이 생성됐다.
- `mate-api/build/generated-sources/jooq/kr/co/mate/mate_api/generated/jooq/tables/records/IndustrySourcePayloadsRecord.kt`
  - `industry_source_payloads` 테이블에 대한 jOOQ generated record가 생성됐다.
- `mate-api/build/generated-sources/jooq/kr/co/mate/mate_api/generated/jooq/tables/references/Tables.kt`
  - 새 테이블 reference가 추가됐다.
- `tasks/implement.md`
  - R1 완료 상태와 검증 결과를 기록했다.

#### Behavior changed

- backend DB schema가 업종 마스터 원문 snapshot을 별도 테이블에 저장할 수 있게 됐다.
- 업종 source payload는 `RECEIVED`, `PROCESSED`, `FAILED`의 단순 상태 모델을 사용한다.
- 같은 `requestKey`는 unique 제약으로 중복 저장되지 않도록 DB에서 보장한다.
- 이후 R2 persistence adapter가 jOOQ generated table/record로 `industry_source_payloads`를 타입 안전하게 사용할 수 있다.

#### Acceptance criteria result

- PASS: `industry_source_payloads` 테이블이 추가됐다.
- PASS: `request_key`는 unique 제약을 가진다.
- PASS: `request_params`, `payload_json`은 JSONB로 저장할 수 있다.
- PASS: 상태는 `RECEIVED`, `PROCESSED`, `FAILED`를 표현할 수 있다.
- PASS: `fetched_at`, `processed_at`, count 필드, `error_message`, audit time을 저장할 수 있다.
- PASS: 주요 table/column/constraint에 한국어 SQL 주석을 남겼다.
- PASS: jOOQ generated table/record가 새 스키마를 반영한다.

#### Validation run

- PASS: `./gradlew jooqCodegen`
- PASS: `./gradlew compileKotlin`
- PASS: `./gradlew ktlintCheck`

### R2. 원문 snapshot 저장 port/adapter

#### Status

[x] Completed

#### Goal

업종 원문 snapshot을 requestKey 기준으로 멱등 저장하고, 처리 성공/실패 상태를 갱신할 persistence 계약을 추가한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/sourcepayload/...`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/sourcepayload/...`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustrySourcePayloadPersistenceAdapter.kt`
- 필요 시 mapper 파일

#### Acceptance criteria

- [ ] application input command/result가 raw ingest 의미를 표현한다.
- [ ] output port는 source payload insert-if-absent, find-by-requestKey, mark-processed, mark-failed를 표현한다.
- [ ] persistence adapter는 jOOQ generated type을 application으로 노출하지 않는다.
- [ ] 같은 requestKey 재전송은 새 row를 만들지 않고 기존 결과를 반환할 수 있다.
- [ ] source payload 저장/상태 변경 책임에 한국어 KDoc을 남긴다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/sourcepayload/IndustrySourcePayloadPort.kt`
  - 업종 원문 snapshot 저장, requestKey 조회, 성공/실패 상태 갱신 output port를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/sourcepayload/command/IndustrySourcePayloadInsertCommand.kt`
  - 업종 원문 snapshot insert command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/sourcepayload/command/IndustrySourcePayloadMarkProcessedCommand.kt`
  - 정규화 성공 상태 갱신 command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/sourcepayload/command/IndustrySourcePayloadMarkFailedCommand.kt`
  - 정규화 실패 상태 갱신 command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/sourcepayload/result/IndustrySourcePayloadResult.kt`
  - 저장/조회된 업종 원문 snapshot result를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustrySourcePayloadPersistenceAdapter.kt`
  - jOOQ 기반 requestKey 멱등 저장, requestKey 조회, 성공/실패 상태 갱신 adapter를 추가했다.

#### Behavior changed

- application service가 업종 원문 snapshot을 저장하고 처리 상태를 바꿀 persistence 경계가 생겼다.
- 같은 requestKey는 `ON CONFLICT DO NOTHING`으로 예외 없이 기존 row를 duplicate 결과로 반환할 수 있다.
- 정규화 성공/실패 시 count, 완료 시각, 오류 메시지를 갱신할 수 있다.

#### Acceptance criteria result

- PASS: application input command/result가 raw ingest 의미를 표현한다.
- PASS: output port는 source payload insert-if-absent, find-by-requestKey, mark-processed, mark-failed를 표현한다.
- PASS: persistence adapter는 jOOQ generated type을 application으로 노출하지 않는다.
- PASS: 같은 requestKey 재전송은 새 row를 만들지 않고 기존 결과를 반환할 수 있다.
- PASS: source payload 저장/상태 변경 책임에 한국어 KDoc을 남겼다.

#### Validation run

- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew compileKotlin`

### R3. 나라장터 업종 raw payload parser

#### Status

[x] Completed

#### Goal

나라장터 업종 및 근거법규서비스 원문 JSON에서 업종 item을 추출해 `IndustryMasterUpsertCommand`로 변환할 수 있는 parser를 추가한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterPayloadParser.kt`
- parser result/model 파일
- 필요 시 error code/model 파일

#### Acceptance criteria

- [ ] 나라장터 `response.header.resultCode/resultMsg`를 확인한다.
- [ ] `response.body.items`에서 item 목록을 추출한다.
- [ ] `indstrytyCd`는 `code`, `indstrytyNm`은 `name`으로 해석한다.
- [ ] 필수 업종 코드/명이 없으면 batch 실패로 표현한다.
- [ ] 원천 필드와 Mate 의미가 다른 값에는 한국어 KDoc 또는 주석을 남긴다.
- [ ] categoryCodes는 기본 `ETC`로 만든다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterPayloadParser.kt`
  - 나라장터 업종 원문 envelope와 item 목록을 파싱하는 component를 추가했다.
  - `indstrytyCd`, `indstrytyNm` 필수 검증과 기본 대분류 `ETC` 보정을 구현했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterParseResult.kt`
  - parser 성공/실패 결과를 표현하는 result를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterParsedItem.kt`
  - 업종 item 하나를 Mate 업종 마스터 의미로 읽은 결과를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterBatchFailure.kt`
  - batch 전체 실패 정보를 표현하는 모델을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterParseErrorCode.kt`
  - parser 오류 코드를 추가했다.

#### Behavior changed

- backend가 나라장터 업종 원문 JSON에서 업종 item 목록을 추출할 수 있게 됐다.
- 나라장터 `resultCode`가 정상 코드가 아니거나 envelope가 깨진 경우 batch 실패로 표현한다.
- 업종 코드/명이 누락된 item이 있으면 batch 실패로 표현한다.
- 나라장터 공식 필드명과 Mate 내부 의미를 분리한 parser result를 만든다.

#### Acceptance criteria result

- PASS: 나라장터 `response.header.resultCode/resultMsg`를 확인한다.
- PASS: `response.body.items`에서 item 목록을 추출한다.
- PASS: `indstrytyCd`는 `code`, `indstrytyNm`은 `name`으로 해석한다.
- PASS: 필수 업종 코드/명이 없으면 batch 실패로 표현한다.
- PASS: 원천 필드와 Mate 의미가 다른 값에는 한국어 KDoc 또는 주석을 남겼다.
- PASS: categoryCodes는 기본 `ETC`로 만든다.

#### Validation run

- PASS: `./gradlew compileKotlin`
- PASS: `./gradlew ktlintCheck`

### R4. raw ingest API로 MAT-22 API 교체

#### Status

[x] Completed

#### Goal

MAT-22의 item bulk upsert API를 제거하고, raw source payload ingest endpoint에서 snapshot 저장과 즉시 정규화를 수행한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/...`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/...`
- 기존 MAT-22 request/response/mapper/controller 파일 정리

#### Acceptance criteria

- [ ] `/internal/v1/industries/bulk-upsert` 계약이 제거되거나 새 raw ingest 계약으로 교체된다.
- [ ] `POST /internal/v1/nara/industry-master/source-payloads/ingest` endpoint가 추가된다.
- [ ] controller 응답은 `CommonResponse<T>`로 감싼다.
- [ ] request DTO는 `source`, `operation`, `requestKey`, `requestParams`, `payloadJson`, `fetchedAt`을 검증한다.
- [ ] ingest service는 snapshot 저장 후 parser와 `IndustryMasterUseCase.upsertAll()`을 연결한다.
- [ ] 성공 시 `PROCESSED`, 실패 시 `FAILED`와 errorMessage가 저장된다.
- [ ] response에는 `sourcePayloadId`, `requestKey`, `status`, item/count 정보가 포함된다.
- [ ] Swagger/OpenAPI 설명이 새 raw ingest 계약을 반영한다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/sourcepayload/IndustrySourcePayloadIngestionUseCase.kt`
  - 업종 원문 ingest application 진입점을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/sourcepayload/IndustrySourcePayloadIngestCommand.kt`
  - web request에서 application service로 전달할 원문 ingest command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/sourcepayload/IndustrySourcePayloadIngestResult.kt`
  - 원문 저장과 즉시 정규화 결과를 표현하는 result를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionService.kt`
  - 원문 snapshot 저장, parser, 업종 upsert, 성공/실패 상태 갱신 흐름을 연결했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustrySourcePayloadController.kt`
  - `POST /internal/v1/nara/industry-master/source-payloads/ingest` endpoint를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/request/IndustrySourcePayloadIngestRequest.kt`
  - Airflow가 전달하는 원문 ingest request DTO를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/response/IndustrySourcePayloadIngestResponse.kt`
  - Airflow에 반환할 원문 ingest response DTO를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustryMasterInternalController.kt`
  - MAT-22 item bulk upsert controller를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/request/IndustryMasterBulkUpsertRequest.kt`
  - MAT-22 item bulk upsert request DTO를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/response/IndustryMasterBulkUpsertResponse.kt`
  - MAT-22 item bulk upsert response DTO를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/industry/mapper/IndustryMasterInternalWebMapper.kt`
  - MAT-22 item bulk upsert mapper를 제거했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustryMasterInternalControllerTest.kt`
  - 제거된 MAT-22 API를 참조하던 낡은 controller test를 제거했다.

#### Behavior changed

- Airflow는 정규화된 업종 item 목록이 아니라 나라장터 업종 API 원문 JSON을 backend에 전달한다.
- backend는 원문 snapshot을 `industry_source_payloads`에 저장한다.
- 신규 requestKey는 parser와 `IndustryMasterUseCase.upsertAll()`로 즉시 정규화된다.
- parser 실패는 source payload를 `FAILED`로 기록하고 실패 결과를 반환한다.
- 업종 저장 중 시스템 예외가 발생하면 `FAILED`를 기록한 뒤 예외를 다시 전파한다.
- 같은 requestKey 재전송은 새 snapshot을 만들지 않고 기존 결과를 duplicate 응답으로 반환한다.

#### Acceptance criteria result

- PASS: `/internal/v1/industries/bulk-upsert` 계약이 제거됐다.
- PASS: `POST /internal/v1/nara/industry-master/source-payloads/ingest` endpoint가 추가됐다.
- PASS: controller 응답은 `CommonResponse<T>`로 감싼다.
- PASS: request DTO는 `source`, `operation`, `requestKey`, `requestParams`, `payloadJson`, `fetchedAt`을 검증한다.
- PASS: ingest service는 snapshot 저장 후 parser와 `IndustryMasterUseCase.upsertAll()`을 연결한다.
- PASS: 성공 시 `PROCESSED`, 실패 시 `FAILED`와 errorMessage가 저장된다.
- PASS: response에는 `sourcePayloadId`, `requestKey`, `status`, item/count 정보가 포함된다.
- PASS: Swagger/OpenAPI 설명이 새 raw ingest 계약을 반영한다.

#### Validation run

- PASS: `./gradlew compileKotlin`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`
