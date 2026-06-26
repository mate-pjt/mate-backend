# Backend 테스트 작업표

status: active
track: bid-notice-query-api

이 문서는 `mate-backend` test workflow가 관리한다. 구현 작업표는 `tasks/implement.md`에 둔다.

## 운영 규칙

- 테스트 매트릭스 승인 전에는 테스트 코드를 작성하지 않는다.
- 구현 handoff는 `tasks/implement.md`의 현재 track slice를 기준으로 삼는다.
- 각 test slice는 focused Gradle 검증을 통과한 뒤 `[x]`로 변경한다.
- 전체 테스트 완료 시 `./gradlew test` 결과를 최종 검증으로 기록한다.

---

## Active. Q1/Q2 bid notice list query test workflow

### Matrix source

- Approval: user approved the Q1/Q2 matrix on 2026-06-25.
- Active track: `bid-notice-query-api`.
- Workboard: `../mate-docs/workboard/bid-notice-query-api.md` says Q1 and Q2 Implement Done and Test focused-pass handoff.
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
