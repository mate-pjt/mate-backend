# Backend 테스트 작업표

status: active
track: MAT-22-industry-master-internal-bulk-upsert-api

이 문서는 `mate-backend` test workflow가 관리한다. 구현 작업표는 `tasks/implement.md`에 둔다.

현재 active track은 `MAT-22-industry-master-internal-bulk-upsert-api`다.
아래 `bid-notice-query-api`와 `MAT-7-industry-master-backend` 기록은 이전 track의 완료된 테스트 이력으로 보존한다.

## 운영 규칙

- 테스트 매트릭스 승인 전에는 테스트 코드를 작성하지 않는다.
- 구현 완료 기록은 `tasks/implement.md`의 현재 track slice를 기준으로 삼는다.
- 각 test slice는 focused Gradle 검증을 통과한 뒤 `[x]`로 변경한다.
- 전체 테스트 완료 시 `./gradlew test` 결과를 최종 검증으로 기록한다.

---

## Active. Q1/Q2 bid notice list query test workflow

### Matrix source

- Approval: user approved the Q1/Q2 matrix on 2026-06-25.
- Active track: `bid-notice-query-api`.
- Workboard: `../mate-docs/workboard/bid-notice-query-api.md` says Q1 and Q2 Implement Done and Test focused-pass status.
- Implementation slices: `tasks/implement.md` Q1 and Q2.
- Existing coverage:
  - `BidNoticeQueryServiceTest` verifies use case query delegation, empty page, detail mapping contract, and not-found conversion.
  - `BidNoticeQueryControllerTest` verifies list response shape, defaults, public access, and representative invalid query parameters.
  - `BidNoticeQueryPersistenceAdapterTest` verifies soft-delete exclusion, keyword target fields, KST date range, default sort, pagination, and empty page.
- Excluded: Q3 detail API and Q4 E2E/API document checks are not implemented yet.

### [x] Q1/Q2-T1. List controller validation, normalization, and nullable response regression

#### Goal

Verify query parameter boundary handling and nullable summary JSON response shape for the bid notice list endpoint.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryControllerTest.kt`

#### Scenarios

- Blank `keyword` is normalized to null before reaching the use case.
- `size=0` is rejected with 400 and does not call the use case.
- `size=100` is accepted and passed to the use case.
- Nullable date and amount fields in a summary item are serialized as JSON null.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryControllerTest'
```

#### Result

- `BidNoticeQueryControllerTest`: passed 11 tests.
- Added coverage for blank keyword normalization, `size=0` rejection, `size=100` acceptance, and nullable date/amount JSON response fields.

### [x] Q1/Q2-T2. List persistence keyword boundary regression

#### Goal

Verify persistence-level keyword boundary behavior for case-insensitive search and blank keyword normalization.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`

#### Scenarios

- Keyword search ignores case in PostgreSQL.
- Blank `keyword` is treated as no keyword condition and returns active rows with the default ordering.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryPersistenceAdapterTest'
```

#### Result

- `BidNoticeQueryPersistenceAdapterTest`: passed 10 tests.
- Added coverage for case-insensitive keyword search and persistence-level blank keyword normalization.

### Q1/Q2 final result

- `BidNoticeQueryControllerTest`: passed 11 tests.
- `BidNoticeQueryPersistenceAdapterTest`: passed 10 tests.
- Q1/Q2 query API coverage now includes service contract delegation, list controller validation/defaults/public access/nullable response shape, persistence keyword/date/pagination/sort/soft-delete boundaries, and new keyword normalization edge cases.

### [x] Q1/Q2-T3. Global validation response regression alignment

#### Goal

Align existing controller validation assertions with the current public error response policy introduced by the Q1/Q2 review fix.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/NaraSourcePayloadControllerTest.kt`

#### Scenarios

- Bean Validation errors still return 400 and `C001`.
- Public validation error message is the generic `INVALID_INPUT_VALUE` message.
- Field-level validation detail remains out of the public response.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*NaraSourcePayloadControllerTest'
```

#### Result

- `NaraSourcePayloadControllerTest`: passed 12 tests.
- Existing source payload validation tests now assert the generic public validation message and `C001` code after the Q1/Q2 global validation response review fix.

### Test workflow final validation

- PASS: `./gradlew test`

### [x] Q1/Q2-T4. Detail result placeholder coverage alignment

#### Goal

Cover Q1 detail result value objects that are intentionally prepared for Q3 but not yet populated by the Q1/Q2 list API flow.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/BidNoticeQueryServiceTest.kt`

#### Scenarios

- `Industry` preserves the industry name.
- `ParticipationRegion` preserves the region name.
- `Attachment` preserves the attachment name and URL.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryServiceTest'
```

#### Result

- `BidNoticeQueryServiceTest`: passed 5 tests.
- Q1 detail result placeholder value objects for Q3 extension now have focused coverage.

---

## Active. Q3 bid notice detail query test workflow

### Matrix source

- Approval: user approved the Q3 matrix on 2026-06-29.
- Active track: `bid-notice-query-api`.
- Workboard: `../mate-docs/workboard/bid-notice-query-api.md` said Q3 Implement Done and Test Pending before this test workflow.
- Implementation slice: `tasks/implement.md` Q3. 공고 상세 조회 API end-to-end.
- Existing coverage:
  - `BidNoticeQueryControllerTest` verifies detail success JSON, public access, and missing id 404.
  - `BidNoticeQueryPersistenceAdapterTest` verifies active detail row mapping, soft-deleted exclusion, and missing id null.
- Excluded for this workflow slice:
  - Full API E2E `@SpringBootTest`; defer to Q4 or inspect if the controller/persistence slices expose a remaining integration gap.
  - Swagger UI rendering; defer to Q4 API documentation checks.

### [x] Q3-T1. Detail controller invalid id and nullable JSON contract regression

#### Goal

Verify HTTP boundary behavior for the bid notice detail endpoint, including path variable conversion failure and nullable detail section response shape.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryControllerTest.kt`

#### Scenarios

- Non-numeric `{id}` is rejected with 400 `C001` and does not call the use case.
- Nullable detail amount, agencies, schedule, eligibility method, and original notice fields are serialized as JSON null.
- Detail `industries`, `participationRegions`, and `attachments` remain empty arrays when no source data exists.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryControllerTest'
```

#### Result

- `BidNoticeQueryControllerTest`: passed.
- Added coverage for non-numeric detail id 400 response without use case invocation.
- Added coverage for nullable detail section JSON nulls and empty arrays.

### [x] Q3-T2. Detail persistence nullable DB row read model regression

#### Goal

Verify persistence-level nullable row handling for bid notice detail read models.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`

#### Scenarios

- Active detail row with nullable agency, schedule, amount, eligibility method, and original notice fields maps to null read model fields.
- Boolean restriction flags preserve false defaults on sparse detail rows.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryPersistenceAdapterTest'
```

#### Result

- `BidNoticeQueryPersistenceAdapterTest`: passed.
- Added coverage for nullable DB row detail mapping across schedule, agencies, amount, eligibility method, original notice URL, and false restriction defaults.

### Q3 final result

- `BidNoticeQueryControllerTest`: passed.
- `BidNoticeQueryPersistenceAdapterTest`: passed.
- Focused Q3 validation passed:

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryControllerTest' --tests '*BidNoticeQueryPersistenceAdapterTest'
```

- Q3 detail API coverage now includes controller success/public access/404/invalid id/nullable JSON shape and persistence active detail/soft-delete/missing/nullable DB row boundaries.

### Test workflow final validation

- PASS: `./gradlew test`
- Workboard updated: Q3 Test Done.

---

## Active. Q4 bid notice query API documentation and final verification test workflow

### Matrix source

- Approval: user approved the Q4 matrix on 2026-06-29.
- Active track: `bid-notice-query-api`.
- Workboard: `../mate-docs/workboard/bid-notice-query-api.md` says Q4 Implement Done and Test Pending.
- Implementation slice: `tasks/implement.md` Q4. API 문서와 E2E 확인.
- Production code delta: none in Q4. Q4 changed task/workboard/feature documentation and manual endpoint examples.
- Existing coverage:
  - Q1/Q2 cover list controller, service, and persistence boundaries.
  - Q3 covers detail controller and persistence boundaries.
  - `OpenApiConfigTest` covers global OpenAPI customizer policy.
- Excluded:
  - New `@SpringBootTest` E2E test; no production behavior changed in Q4 and endpoint behavior is covered by existing focused tests.
  - Swagger UI rendering automation; defer to inspect or a dedicated API documentation automation track if needed.

### [x] Q4. Documentation/manual endpoint consistency and full regression verification

#### Goal

Verify that Q4 documentation and workboard state match the implemented bid notice query API, without adding duplicate tests for already-covered controller/service/persistence behavior.

#### Target files

- `tasks/implement.md`
- `tasks/test.md`
- `../mate-docs/workboard/bid-notice-query-api.md`
- `../mate-docs/docs/features/backend/bid-notice-query-api.md`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryController.kt`

#### Scenarios

- Q4 manual endpoint examples match the actual controller mapping:
  - `GET /api/v1/bid-notices`
  - `GET /api/v1/bid-notices?keyword=...&bidCloseFrom=...&bidCloseTo=...&page=...&size=...&sort=bidCloseAt,asc`
  - `GET /api/v1/bid-notices/{id}`
- Q4 remains a documentation/final-verification slice with no new production behavior.
- Existing full regression suite passes.
- ktlint passes after workflow/task/documentation updates.

#### Validation

```bash
cd mate-api
./gradlew test
./gradlew ktlintCheck
```

#### Result

- Q4 manual endpoint examples match the actual `BidNoticeQueryController` mapping.
- Confirmed Q4 has no new production behavior requiring duplicate test code.
- PASS: `./gradlew test`
- PASS: `./gradlew ktlintCheck`

### Q4 final result

- Q4 test workflow completed without adding new test code.
- Existing Q1~Q3 automated coverage remains the source of behavior verification.
- Q4 final verification confirms documentation/manual endpoint consistency and full regression/format checks.

---

## Active. MAT-7 industry master backend test workflow

### Matrix source

- Approval: user approved the MAT-7 matrix on 2026-07-02.
- Active track: `MAT-7-industry-master-backend`.
- Linear issue: `MAT-7`.
- Implementation slices: `tasks/implement.md` M1, M2, M3.
- Context rollover: previous `bid-notice-query-api` test records are preserved above because they were still present in the same task document.
- Existing coverage:
  - `IndustryTest`, `CompanyIndustryTest`, and `BidNoticeIndustryTest` cover the domain entity package move and basic association behavior.
  - `IndustryMasterServiceTest` covers service validation, port delegation, result mapping, empty bulk handling, and query helpers.
  - `IndustryMasterPersistenceAdapterTest` covers insert, update, soft-delete skip, official inactive flag, duplicate command collapse, category mapping sync, unknown category rejection, active lookup, and category lookup.
  - `IndustryMasterServiceIntegrationTest` covers rollback on invalid category and transaction proxy presence.

### [x] MAT-7-T1. Industry master use case integration happy path

#### Goal

Verify that the real Spring `IndustryMasterUseCase` can store a Nara industry master command, read it back by code with the same application meaning, and expose seeded Mate industry categories.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceIntegrationTest.kt`

#### Scenarios

- `IndustryMasterUseCase.upsertAll()` stores a sample industry with official classification, base law, related regulation, included license, active flag, source timestamps, and category code.
- `IndustryMasterUseCase.getIndustryByCode(code)` returns the same application fields and `GENERAL_CONSTRUCTION` category code.
- `IndustryMasterUseCase.getCategories()` returns the seeded `GENERAL_CONSTRUCTION` category with expected display fields.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*IndustryMasterServiceIntegrationTest'
```

#### Result

- `IndustryMasterServiceIntegrationTest`: passed.
- Added use case integration happy path coverage for `upsertAll()` -> `getIndustryByCode()`.
- Added seed category lookup coverage for `getCategories()` and `GENERAL_CONSTRUCTION`.

### [x] MAT-7-T2. Industry master regression suite verification

#### Goal

Verify the existing MAT-7 domain, service, persistence, and integration regression suite after the use case integration gap is closed.

#### Target test files

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/industry/entity/IndustryTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/company/entity/CompanyIndustryTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeIndustryTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceIntegrationTest.kt`

#### Scenarios

- Domain association tests keep passing after the package move to `domain.industry`.
- Service unit tests keep validating input, port delegation, empty bulk no-op, and mapping behavior.
- Persistence integration tests keep validating upsert, soft-delete, mapping sync, lookup, and category policies.
- Full MAT-7 focused regression command passes.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*Industry*Test'
```

#### Result

- MAT-7 industry focused regression suite passed.
- Covered domain association tests, service unit tests, persistence adapter integration tests, and use case integration tests.

### [x] MAT-7-T3. Final full regression validation

#### Goal

Verify the full backend test suite after MAT-7 test workflow changes.

#### Validation

```bash
cd mate-api
./gradlew test
```

#### Result

- PASS: `./gradlew test`

### MAT-7 final result

- `IndustryMasterServiceIntegrationTest`: passed.
- MAT-7 focused regression suite passed.
- Full backend test suite passed.
- Wiki Update Check: no new long-lived lesson or architecture document needed. This workflow added test coverage and updated `tasks/test.md`.
- Linear update: MAT-7 moved to `In Progress + phase:review` after test workflow completion.
- Finish Gate: validation passed, no new dependency added, no new lesson/architecture note needed.

---

## Active. MAT-22 industry master internal bulk upsert API test workflow

### Matrix source

- Approval: user approved the MAT-22 matrix on 2026-07-02.
- Active track: `MAT-22-industry-master-internal-bulk-upsert-api`.
- Linear issue: `MAT-22`.
- Parent issue: `MAT-14`.
- Depends on: `MAT-7`.
- Implementation slice: `tasks/implement.md` I1. Internal bulk upsert API contract.
- Context rollover: previous `bid-notice-query-api` and `MAT-7-industry-master-backend` test records are preserved above.
- Existing coverage:
  - `IndustryMasterServiceIntegrationTest` verifies `IndustryMasterUseCase.upsertAll()` -> `getIndustryByCode()` application meaning and seeded category lookup.
  - `IndustryMasterServiceTest` and `IndustryMasterPersistenceAdapterTest` cover application and persistence industry master policies.
  - `NaraSourcePayloadControllerTest` provides the internal controller `@WebMvcTest` pattern used for MAT-22.
- New production surface:
  - `IndustryMasterInternalController`
  - `IndustryMasterBulkUpsertRequest`
  - `IndustryMasterInternalWebMapper`
  - `IndustryMasterBulkUpsertResponse`

### [x] MAT-22-T1. Internal bulk upsert success contract and command mapping

#### Goal

Verify that the internal HTTP API accepts a valid Nara industry master bulk request, delegates to `IndustryMasterUseCase.upsertAll()`, preserves application field meaning in commands, applies the default `ETC` category for empty category codes, and returns the expected `CommonResponse` count contract.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustryMasterInternalControllerTest.kt`

#### Scenarios

- A valid bulk request returns 200 OK with `requestKey`, `receivedCount`, `insertedCount`, `updatedCount`, and `skippedCount`.
- Request item fields map to `IndustryMasterUpsertCommand` with the same application meaning.
- `active` maps to `isActive`.
- Nullable `registeredAt` and `changedAt` remain null when omitted.
- Empty `categoryCodes` maps to `ETC`.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*IndustryMasterInternalControllerTest'
```

#### Result

- `IndustryMasterInternalControllerTest`: passed.
- Added internal bulk upsert success contract coverage.
- Added command mapping coverage for application fields, `active` -> `isActive`, nullable source timestamps, and empty `categoryCodes` -> `ETC`.
- Wiki Update Check: no new long-lived lesson or architecture document needed. This slice added test coverage for the MAT-22 web adapter contract.

### [x] MAT-22-T2. Internal bulk upsert request validation failures

#### Goal

Verify that invalid internal bulk upsert requests fail at the HTTP boundary and never call the use case.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustryMasterInternalControllerTest.kt`

#### Scenarios

- Unsupported `source` returns 400 `C001` and does not call `upsertAll`.
- Unsupported `operation` returns 400 `C001` and does not call `upsertAll`.
- Empty `items` returns 400 `C001` and does not call `upsertAll`.
- Blank item `code` returns 400 `C001` and does not call `upsertAll`.
- Blank item `name` returns 400 `C001` and does not call `upsertAll`.
- Malformed JSON returns 400 `C001` and does not call `upsertAll`.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*IndustryMasterInternalControllerTest'
```

#### Result

- `IndustryMasterInternalControllerTest`: passed.
- Added validation failure coverage for unsupported `source`, unsupported `operation`, empty `items`, blank item `code`, blank item `name`, and malformed JSON.
- Verified validation failures return 400 `C001` and do not call `IndustryMasterUseCase.upsertAll()`.
- Wiki Update Check: no new long-lived lesson or architecture document needed. This slice added HTTP validation coverage for the MAT-22 web adapter contract.

### [x] MAT-22-T3. Industry internal API focused and full regression

#### Goal

Verify MAT-22 tests together with the existing industry regression suite and then the full backend test suite.

#### Target test files

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/industry/IndustryMasterInternalControllerTest.kt`
- Existing `*Industry*Test` suite

#### Scenarios

- MAT-22 internal controller tests keep passing.
- Existing MAT-7 industry master domain, service, persistence, and integration tests keep passing.
- Full backend regression suite passes.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*Industry*Test'
./gradlew test
```

#### Result

- PASS: `./gradlew test --tests '*Industry*Test'`
- PASS: `./gradlew test`

### MAT-22 final result

- `IndustryMasterInternalControllerTest`: passed.
- MAT-22 internal API tests now cover success response contract, web DTO to application command mapping, `ETC` default category fallback, nullable timestamps, and validation failure boundaries.
- Industry focused regression suite passed.
- Full backend test suite passed.
- Wiki Update Check: no new long-lived lesson or architecture document needed. This workflow added HTTP adapter test coverage and updated `tasks/test.md`.
- Finish Gate: validation passed, scope limited to MAT-22 test workflow and existing MAT-22 implementation surface, no new dependency added, no secret/logging exposure identified.
