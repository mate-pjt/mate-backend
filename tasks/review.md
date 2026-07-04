# Backend 리뷰 작업표

## Handoff Summary

- Track: `MAT-23-industry-master-raw-ingest-refactor`
- Review scope: raw ingest controller/request/response, source payload ingestion service, parser, source payload persistence adapter, migration, and focused tests
- Findings summary: 2 review findings fixed; 1 inspect QC coverage issue fixed
- Fixes applied: duplicate `RECEIVED` snapshots are reprocessed from saved raw payload; parser failure results preserve raw item count; parser result factory no longer emits an unused Kotlin default-argument method
- Remaining risks: no unresolved P0/P1/P2 review findings; concurrent duplicate `RECEIVED` requests may still race until a future PROCESSING/claim model exists
- Validation reviewed: PASS `./gradlew test --tests '*NaraIndustryMasterPayloadParserTest' --tests '*IndustrySourcePayloadIngestionServiceTest'`; PASS `./gradlew test --tests '*Industry*Test'`; PASS `./gradlew ktlintCheck`; PASS `./gradlew test`
- Next phase: inspect

status: active
track: MAT-23-industry-master-raw-ingest-refactor

이 문서는 `mate-backend` review workflow가 관리한다.

## 사용 원칙

- 리뷰 workflow는 변경 파일을 먼저 확인한다.
- 발견사항은 심각도, 파일 위치, 수정 여부를 함께 기록한다.
- 리뷰에서 나온 수정은 사용자 승인 후 별도 구현/수정 slice로 진행한다.

## 현재 리뷰 대기

- 없음

---

## Review. MAT-23 industry master raw ingest refactor

### Context preflight

- Linear issue `MAT-23` is identified from branch `feat/MAT-23-industry-master-raw-ingest-refactor`.
- Linear issue `MAT-23` was `In Progress` with `phase:review` at review start and is moved to `In Review` with `phase:inspect` after review fixes passed.
- `implementation_plan.md`, `tasks/implement.md`, and `tasks/test.md` point to `MAT-23-industry-master-raw-ingest-refactor`.
- Previous `tasks/review.md` was for `MAT-22-industry-master-internal-bulk-upsert-api`; it had no pending review item and is rolled over to this track.
- Actual git status includes MAT-22 bulk endpoint deletions, MAT-23 raw ingest production/test additions, migration, generated jOOQ sources, and task document updates.

### [x] P2. `RECEIVED` duplicate snapshot은 재시도해도 정규화되지 않음

#### Finding

`IndustrySourcePayloadIngestionService.ingest()`는 `insertIfAbsent()` 결과가 duplicate이면 저장된 snapshot 상태를 확인하지 않고 즉시 반환한다. 이 구조에서는 첫 요청이 `industry_source_payloads` row를 `RECEIVED`로 저장한 뒤 parser/upsert/markProcessed 또는 markFailed 전에 프로세스가 중단되면, 같은 `requestKey` 재시도도 duplicate로 판단되어 정규화를 다시 실행하지 않는다.

그 결과 Airflow 재시도가 와도 source payload는 `RECEIVED`에 머무르고 `industries`/mapping 정규화가 영구히 누락될 수 있다. 특히 이번 track의 핵심이 "원문 snapshot 저장 후 즉시 정규화"이고 `requestKey`를 멱등 재시도 키로 쓰는 구조라, duplicate 처리에서 미완료 상태를 구분해야 한다.

#### Evidence

- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionService.kt:31-35`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/sourcepayload/result/IndustrySourcePayloadResult.kt:8-17`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionServiceTest.kt:75-101`

#### Proposed fix

- duplicate snapshot의 상태가 `PROCESSED` 또는 `FAILED`일 때만 기존 결과를 그대로 반환한다.
- duplicate snapshot이 `RECEIVED`이면 재처리 정책을 명시한다.
  - 추천: port result에 `requestParams`, `payloadJson`, `fetchedAt` 또는 재처리에 필요한 raw snapshot 값을 포함해 기존 snapshot을 다시 parser/upsert 대상으로 처리한다.
  - 대안: `RECEIVED` duplicate를 명시적 복구 필요 상태로 보고 `MateException`으로 실패시킨 뒤 운영자가 별도 reprocess API에서 처리하게 한다. 다만 이 경우 Airflow 자동 재시도만으로는 복구되지 않는다.
- service test에 duplicate `RECEIVED` row 재시도 시 parser/upsert가 실행되거나 명시 오류로 떨어지는 정책 테스트를 추가한다.

#### Fix status

- Fixed.
- `IndustrySourcePayloadResult`가 저장된 `requestParams`, `payloadJson`, `fetchedAt`을 함께 반환하도록 확장했다.
- `IndustrySourcePayloadPersistenceAdapter`가 DB JSONB snapshot을 `JsonNode`로 복원해 application result에 포함하도록 수정했다.
- `IndustrySourcePayloadIngestionService`는 duplicate snapshot이 `PROCESSED`/`FAILED`일 때만 기존 결과를 반환하고, duplicate `RECEIVED`이면 저장된 raw payload로 parser/upsert/markProcessed 흐름을 다시 실행한다.
- `IndustrySourcePayloadIngestionServiceTest`에 duplicate `RECEIVED` 재처리 회귀 테스트를 추가했다.

### [x] P3. item-level parser 실패가 raw item count를 0으로 덮어씀

#### Finding

parser는 `items.item` 목록을 순회하다가 non-object item, missing `indstrytyCd`, missing `indstrytyNm` 같은 item-level 오류를 만나면 `batchFailure()`를 반환한다. 그런데 `NaraIndustryMasterParseResult.itemCount`는 `parsedItems.size`로 계산되고, batch failure factory는 `parsedItems = emptyList()`로 만든다. 그래서 원문에 item이 여러 개 있어도 실패 결과의 `itemCount`가 0이 된다.

이 값은 service에서 `markFailed(itemCount = parseResult.itemCount, failedItemCount = parseResult.itemCount)`로 저장되므로, 실제로 100개 item 중 1개가 잘못된 batch도 DB와 응답에는 `receivedItemCount=0`, `failedItemCount=0`처럼 기록될 수 있다. 원문 snapshot의 운영 추적용 count가 사라진다.

#### Evidence

- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterPayloadParser.kt:58-75`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryMasterParseResult.kt:6-21`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionService.kt:37-49`

#### Proposed fix

- `NaraIndustryMasterParseResult`가 `itemCount`를 `parsedItems.size`에서만 계산하지 말고 raw item count를 별도 값으로 보존하게 한다.
- `parseItems(items)`가 batch failure를 만들 때도 `itemCount = items.size`를 유지한다.
- parser/service/integration test에 "2개 item 중 1개 필수값 누락 -> FAILED snapshot itemCount/failedItemCount=2" 같은 boundary를 추가한다.

#### Fix status

- Fixed.
- `NaraIndustryMasterParseResult`에 raw `itemCount`를 명시 필드로 추가했다.
- `NaraIndustryMasterPayloadParser`가 item-level batch failure를 만들 때도 원문 item 개수를 유지하도록 수정했다.
- parser/service tests에 item 필수값 누락 시 `itemCount`와 `failedItemCount`가 raw item 수로 남는 회귀 테스트를 추가했다.

### Review validation

- Static review performed across MAT-23 raw ingest controller, request/response DTOs, input/output ports, ingestion service, parser, persistence adapter, migration, and focused tests.
- PASS: `./gradlew test --tests '*NaraIndustryMasterPayloadParserTest' --tests '*IndustrySourcePayloadIngestionServiceTest'`
- PASS: `./gradlew test --tests '*Industry*Test'`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`
- Inspect QC fix: removed the unused default value from `NaraIndustryMasterParseResult.batchFailure(...)` so Jacoco does not generate and check an uncovered Kotlin `batchFailure$default` method. PASS: `./gradlew test --tests '*NaraIndustryMasterPayloadParserTest'`; PASS: `./gradlew test`; PASS: `./gradlew jacocoTestCoverageVerification`.
- Wiki Update Check: no new long-lived doc or lesson needed. The retry/count issues are now covered by focused regression tests in this track.
- Linear Update Check: no unresolved P0/P1/P2 findings remain; move `MAT-23` to `In Review + phase:inspect`.
