# Backend 리뷰 작업표

status: active
track: bid-notice-query-api

이 문서는 `mate-backend` review workflow가 관리한다.

## 사용 원칙

- 리뷰 workflow는 변경 파일을 먼저 확인한다.
- 발견사항은 심각도, 파일 위치, 수정 여부를 함께 기록한다.
- 리뷰에서 나온 수정은 사용자 승인 후 별도 구현/수정 slice로 진행한다.

## 현재 리뷰 대기

- 없음

---

## Review. Q4 bid notice query API documentation and workflow contract

### Context preflight

- `implementation_plan.md`, `tasks/implement.md`, `tasks/test.md`, and `../mate-docs/workboard/bid-notice-query-api.md` all point to active track `bid-notice-query-api`.
- Workboard says Q4 is Implement Done, Test Done, Review Pending, Inspect Pending.
- Actual backend diff contains workflow harness changes and task document updates. There are no current Kotlin production/test code changes in the backend repo.
- Actual `mate-docs` diff contains the new bid notice query API feature note, feature index/workboard updates, current workboard pointer, and domain/architecture wording changes around correction notice filtering.

### [x] P3. Q4 feature note leaves E2E decision as future work after test workflow already decided it

#### Finding

`../mate-docs/docs/features/backend/bid-notice-query-api.md` says that after Q4, the test workflow should decide whether a full API E2E test is needed. But `tasks/test.md` already records the Q4 test workflow result: Q4 has no new production behavior, existing controller/service/persistence tests cover the endpoint behavior, and a new `@SpringBootTest` E2E test was intentionally excluded.

Because the feature note is the long-lived document for follow-up agents, leaving the E2E decision as future work can make the next workflow reopen an already-decided Q4 test question.

#### Proposed fix

- Update the feature note test strategy to reflect the completed Q4 decision.
- Keep the residual risk explicit: inspect or a dedicated API documentation automation track may still verify Swagger UI/manual docs, but no duplicate `@SpringBootTest` E2E was added for Q4.

#### Fix status

- Updated the feature note test strategy to reflect the completed Q4 decision.
- Kept Swagger UI/document automation as an inspect or dedicated documentation automation concern.

### Review validation

- PASS: `git diff --check`; LF-to-CRLF conversion warnings remain.

## Review. Q3 bid notice detail query API

### Context preflight

- `implementation_plan.md`, `tasks/implement.md`, `tasks/test.md`, and `../mate-docs/workboard/bid-notice-query-api.md` all point to active track `bid-notice-query-api`.
- Workboard says Q3 is Implement Done, Test Pending, Review Pending. `tasks/test.md` also keeps Q3-T2 unchecked, so Q3 test workflow is not complete yet.
- Actual git status includes Q3 detail endpoint, detail response DTO, response/persistence mapper changes, controller/persistence tests, and Q3 task document updates.
- Context mismatch: `tasks/implement.md` marks Q3 acceptance and validation as fully passed, and says section nullability was verified at response and persistence mapper boundaries. However `tasks/test.md` still has Q3-T2 pending, and the persistence test does not yet cover nullable DB row/default boolean detail mapping.

### [x] P3. Q3 nullable persistence mapping test is still pending while implement record says verified

#### Finding

`tasks/implement.md` records Q3 as implemented with all acceptance criteria checked and says section-level nullable fields were verified at both response mapper and persistence mapper boundaries. But `tasks/test.md` still has Q3-T2 unchecked, and `BidNoticeQueryPersistenceAdapterTest` currently covers only the fully populated detail row, soft-deleted exclusion, and missing id.

This leaves `BidNoticeQueryPersistenceMapper.toDetailReadModel()` behavior for nullable agency/schedule/method/original notice fields and nullable boolean restriction flags unpinned at the DB row boundary. The controller nullable JSON test is useful, but it uses a mocked use case result, so it cannot catch a persistence mapper regression such as `has_a_value` or restriction flags no longer defaulting to `false`.

#### Proposed fix

- Add the Q3-T2 persistence test described in `tasks/test.md`.
- Insert an active detail row with nullable detail columns and nullable boolean flags, then assert nullable read model fields stay null and boolean flags default to false.
- Update `tasks/test.md`, `tasks/implement.md`, and the workboard only after the focused persistence test passes.

#### Fix status

- Added Q3-T2 persistence coverage for nullable optional detail columns and false boolean defaults.
- Updated `tasks/test.md` and workboard so Q3 Test is Done.

### Review validation

- PASS: `./gradlew test --tests '*BidNoticeQueryControllerTest' --tests '*BidNoticeQueryPersistenceAdapterTest'`
- PASS: `./gradlew ktlintCheck`
- PASS: `git diff --check`; LF-to-CRLF conversion warnings remain.
- No new Q3 architecture, security, QA, or refactoring findings.

## Review. Q1/Q2 bid notice list query API

### Context preflight

- `implementation_plan.md`, `tasks/implement.md`, `tasks/test.md`, and `../mate-docs/workboard/bid-notice-query-api.md` all point to active track `bid-notice-query-api`.
- `tasks/review.md` still pointed to previous track `source-payload-normalization`; the historical review entries below are preserved and this header was rolled forward to the current track.
- Workboard says Q1 and Q2 are Implement Done, Test Done, Review Pending, Inspect Pending. Q3 and Q4 remain pending and are outside this review scope.
- Actual git status includes Q1/Q2 query API production/test files as untracked files, plus `implementation_plan.md`, `tasks/implement.md`, and `tasks/test.md` rewrites for the new active track.

### [x] P2. 목록 query DTO가 `@Valid` 검증 흐름을 타지 않음

#### Finding

`BidNoticeQueryController.getBidNotices` receives `BidNoticeListRequest` through `@ModelAttribute`, but the parameter is not annotated with `@Valid`. `BidNoticeListRequest` also does not use Bean Validation annotations such as `@Min` and `@Max` for `page` and `size`.

The current code calls `request.toQuery()` and manually validates already-bound values, so `page=-1`, `size=101`, and date range reversal are covered. However, controller input DTO validation is not expressed at the web boundary, and malformed request values such as `page=abc`, `size=abc`, or an invalid date can fail during Spring MVC model binding before `toQuery()` runs.

`GlobalExceptionHandler` currently handles `MateException`, `MethodArgumentNotValidException`, unreadable request bodies, method-not-allowed, no-resource, and the generic `Exception` fallback, but it does not explicitly handle MVC binding/type mismatch exceptions for query parameters. In that path, invalid public API query parameters can be reported as `500 INTERNAL_SERVER_ERROR` instead of the Q2 API contract's `400 INVALID_INPUT_VALUE`.

#### Proposed fix

- Add `@Valid` to the `@ModelAttribute BidNoticeListRequest` parameter.
- Add Bean Validation annotations to simple field constraints, for example `@Min(0)` on `page`, `@Min(1)` and `@Max(100)` on `size`.
- Keep cross-field validation such as `bidCloseFrom <= bidCloseTo` and sort support validation in explicit code or move it to a class-level validator.
- Add a focused controller test for malformed query values such as `page=abc` and invalid `bidCloseFrom`.
- Add a global handler for query/model binding failures, for example Spring MVC `BindException` / type mismatch exceptions used by the current Spring version, and map them to `GlobalErrorCode.INVALID_INPUT_VALUE`.
- Keep response detail safe and consistent with existing validation responses.

#### Fix status

- Added `@Valid @ModelAttribute` to `BidNoticeQueryController.getBidNotices`.
- Added `@Min` / `@Max` constraints to `BidNoticeListRequest.page` and `size`.
- Kept date range, sort, and offset overflow policies in explicit request validation.
- Added query binding error handling for `BindException` and `MethodArgumentTypeMismatchException`.
- Added controller tests for non-numeric page and invalid date format.
- Standardized validation responses to return the public `INVALID_INPUT_VALUE` message while logging field-level detail.

### [x] P3. large page values can overflow offset calculation

#### Finding

`BidNoticePageQuery.offset` is calculated as `page * size` using `Int`. The controller only validates `page >= 0` and `size <= 100`, so very large `page` values can overflow to a negative or otherwise incorrect offset before `BidNoticeQueryPersistenceAdapter` passes it to jOOQ.

This is unlikely in normal UI use, but the endpoint is public and the API should reject impossible pagination requests instead of producing DB-level errors or incorrect pages.

#### Proposed fix

- Add an upper bound for page or calculate offset with `Long` plus a checked max before passing to jOOQ.
- Add controller or query-level tests for an overflow-sized page value.

#### Fix status

- Added request validation that rejects `page * size > Int.MAX_VALUE`.
- Added controller coverage for overflow-sized page/size combinations.

### [x] P3. ktlintCheck fails on Q2 controller test import order

#### Finding

`./gradlew ktlintCheck` fails on `BidNoticeQueryControllerTest.kt:3` because the imports are not in ktlint lexicographic order. `tasks/implement.md` records ktlint as passed for Q2, but the current working tree fails the style gate.

#### Proposed fix

- Reorder imports in `BidNoticeQueryControllerTest`.
- Rerun `./gradlew ktlintCheck`.

#### Fix status

- Reordered imports and cleaned ktlint issues introduced during review fixes.

### [x] P3. query API 코드에 의도 설명 주석이 부족함

#### Finding

Q1/Q2 query API introduces several policy-heavy details: `@ModelAttribute` query DTO binding, service-level read model/result mapping, KST date boundary conversion, count query and page query condition reuse, public read authorization, and Q3 detail placeholder behavior. Most code is readable, but there are too few comments around the non-obvious policy points.

This makes future Q3/Q4 work more likely to accidentally change API semantics, especially date filtering and count/page condition consistency.

#### Proposed fix

- Add short comments only around policy-bearing code, not line-by-line narration.
- Candidate locations:
  - `BidNoticeQueryController.getBidNotices`: why `@ModelAttribute` is used for GET query parameters.
  - `BidNoticeListRequest`: which validation stays in Bean Validation vs cross-field/manual validation.
  - `BidNoticeQueryService`: service owns use case orchestration and delegates shape conversion to mapper helpers.
  - `BidNoticeQueryPersistenceAdapter.findPage`: count/page query must share the same condition.
  - `BidNoticeQueryPersistenceAdapter.startOfDay` / `nextDayStart`: KST date range is inclusive by date and exclusive at next-day start.
  - `BidNoticeAuthorizationConfigurer`: public GET scope is intentional and limited to read endpoints.

#### Fix status

- Added short policy comments for GET query binding, validation responsibility, service boundary, count/page condition reuse, and KST date range conversion.

### [x] P3. service 내부 확장 함수가 use case 흐름을 가림

#### Finding

`BidNoticeQueryService` contains the use case methods and multiple private extension mapping functions in the same class. The mapping code is currently longer than the orchestration logic, so the main service flow is harder to scan.

This will get worse in Q3 when detail response mapping grows. Keeping all conversion helpers inside the service makes the class look like a mapper plus service combined, even though the service responsibility should be query orchestration, not DTO/read-model shape conversion.

#### Proposed fix

- Move application mapping helpers out of `BidNoticeQueryService` into a focused mapper file in the application service package, for example `BidNoticeQueryResultMapper.kt`.
- Keep the service methods short and readable:
  - `findPage(query.toPageQuery()).toListResult()`
  - `findDetail(...).toDetailResultOrThrow(...)` or equivalent small helper
- Add short service comments for the orchestration boundary, especially that web DTOs and jOOQ records must not cross into the service.
- Avoid moving these mappers to web or persistence packages; they convert between output port read models and input port results, so application layer is the right owner.

#### Fix status

- Moved read-model/result conversion helpers from `BidNoticeQueryService` to `BidNoticeQueryResultMapper`.
- Kept `BidNoticeQueryService` focused on use case orchestration and not-found conversion.

### Review validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryControllerTest' --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeQueryServiceTest'
./gradlew ktlintCheck
git diff --check
```

- focused Q1/Q2 tests: passed
- review-fix focused Q1/Q2 tests: passed
- `ktlintCheck`: passed
- `git diff --check`: passed; LF-to-CRLF conversion warnings remain

---

## Review. B5 internal API security

### Context preflight

- `tasks/implement.md`는 B5를 implemented로 기록하고, 실제 working tree도 `SecurityConfig`, internal API properties, internal API security configurer/filter, `application-api.yml`, controller security/property/OpenAPI tests 변경을 포함한다.
- `tasks/test.md`는 B5-T1~T3 통과를 기록하고, 실제 변경 범위의 token 성공/실패, local token-disabled pass-through, property binding, OpenAPI permit 경계를 포함한다.
- `git diff --name-only`는 untracked 신규 security/test 파일을 제외하므로, `global/security`, `global/config/properties/InternalApiProperties.kt`, `NaraSourcePayloadControllerSecurityTest`까지 함께 리뷰 범위에 포함했다.

### Review result

- 신규 correctness/security/QA finding 없음.
- `InternalApiTokenFilter`는 `/internal/**`에만 적용되고, token 값은 로그/응답에 노출하지 않는다.
- token 설정 시 올바른 `Authorization: Bearer ...` 요청만 controller까지 도달하고, 실패 시 service를 호출하지 않는다.
- token 미설정 + `tokenRequired=false` local/dev pass-through는 B5 설계와 일치한다.
- 운영에서 `MATE_INTERNAL_API_TOKEN_REQUIRED=true`와 `MATE_BACKEND_INGESTION_TOKEN` 설정을 빠뜨리면 fail-open이 될 수 있으므로, 이는 code finding이 아니라 배포/inspect 체크 리스크로 남긴다.

### Review validation

```bash
cd mate-api
./gradlew test --tests '*NaraSourcePayloadControllerSecurityTest' --tests '*NaraSourcePayloadControllerTest' --tests '*PropertiesBindingTest' --tests '*OpenApiConfigTest'
git diff --check
```

- focused B5 security/property/OpenAPI tests: passed
- `git diff --check`: passed; LF-to-CRLF conversion warnings remain

---

## Review. B4 internal ingestion controller

### Context preflight

- `tasks/implement.md`는 B4를 implemented/pending commit approval로 기록하고, 실제 working tree도 controller, request/response DTO, service command, validation, OpenAPI config, exception handler 변경을 포함한다.
- `tasks/test.md`는 B4-T1~T3 통과를 기록하고, B5 실제 token authentication/authorization 테스트는 제외 범위라고 명시한다.
- 실제 diff에는 tracked 파일 외 untracked controller/OpenAPI/validation/test 파일이 포함되어 있어 review 범위에 함께 포함했다.
- B4 문서상 실제 internal token 검증은 B5 책임이므로, token 미구현 자체는 이번 finding으로 보지 않는다.

### [x] P2. internal ingestion endpoint가 실제 Spring Security chain에서 막힘

#### Finding

`NaraSourcePayloadController`는 `/internal/v1/nara/source-payloads` endpoint를 추가했지만, 기존 `SecurityConfig`는 `/internal/**`를 permit하지 않고 `anyRequest().authenticated()`로 처리한다. 동시에 form login과 http basic은 비활성화되어 있고 B5 bearer token filter도 아직 없다.

B4 controller test는 `@AutoConfigureMockMvc(addFilters = false)`로 security filter를 끄고 HTTP success/validation만 검증한다. 따라서 테스트는 `201 Created`/`200 OK`를 통과하지만, 실제 애플리케이션 security chain에서는 Airflow가 이 endpoint를 호출해도 인증된 principal을 만들 경로가 없어 요청이 인증 단계에서 막힐 수 있다.

#### Proposed fix

- B5를 바로 이어서 구현해 `/internal/**`에 대한 bearer token filter와 설정 기반 token 정책을 붙인다.
- 또는 B5 전까지 B4 endpoint를 실제로 열어둘 의도라면 `SecurityConfig`에서 local/dev fallback 정책을 명시적으로 반영한다.
- 어느 쪽이든 filter가 켜진 Spring context/MockMvc 테스트로 `token 없음`, `잘못된 token`, `정상 token 또는 local fallback` 경계를 검증한다.

#### Fix status

- 사용자 확인에 따라 B5 전까지 source payload ingestion endpoint는 열어두는 정책으로 확정했다.
- `SecurityConfig`에서 `POST /internal/v1/nara/source-payloads`만 `permitAll`로 열었다. `/internal/**` 전체를 열지는 않았다.
- `NaraSourcePayloadControllerTest`가 security filter를 켠 상태로 실행되도록 바꿔 실제 Spring Security chain에서 B4 HTTP 계약이 통과하는지 검증하게 했다.

#### Review validation

```bash
cd mate-api
./gradlew test --tests '*NaraSourcePayloadControllerTest' --tests '*OpenApiConfigTest' --tests '*NaraSourcePayloadIngestionServiceTest'
```

- focused B4 controller/OpenAPI/service tests: passed
- review-fix focused tests: passed

---

## Review. B3 NaraSourcePayloadIngestionService

### [x] P2. Soft-deleted requestKey breaks duplicate success

#### Finding

`BidNoticeSourcePayload`는 `@SQLRestriction("deleted_at IS NULL")`로 soft-deleted row를 일반 JPA 조회에서 숨기지만, DB의 `request_key` unique 제약은 soft-deleted row에도 계속 적용된다.

따라서 같은 `requestKey`가 soft-delete된 뒤 재수신되면 일반 `findByRequestKey`는 `null`을 반환하고, 신규 insert는 unique 위반으로 실패할 수 있었다.

#### Decision

`requestKey`는 삭제 여부와 무관하게 전역 unique로 유지한다.

soft-deleted row가 같은 `requestKey`로 재수신되면 새 row를 만들지 않고, 운영자 삭제 의도를 보존하기 위해 `restore()`도 하지 않은 채 idempotent duplicate success로 처리한다.

#### Fix status

- 전용 native repository query 하나로 active/deleted row를 함께 조회한다.
- 서비스는 persistence 세부사항 대신 `findIdempotencyTargetByRequestKey`라는 정책 중심 메서드에 의존한다.
- deleted row가 있으면 restore 없이 기존 row 기준 `duplicate=true` 응답을 반환한다.
- unique 충돌 복구 경로에서도 같은 멱등성 조회 메서드로 재조회 후 duplicate 응답을 반환한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest'
./gradlew ktlintCheck
```

---

## Review. B3 follow-up transaction isolation

### [x] P2. 호출자 트랜잭션 참여 시 unique 충돌 복구가 깨질 수 있음

#### Finding

`NaraSourcePayloadIngestionService`는 주입된 기본 `TransactionTemplate`을 그대로 사용한다. 기본 propagation은 `REQUIRED`이므로 호출자 트랜잭션이 있으면 저장 블록이 독립 트랜잭션으로 제한되지 않고 기존 트랜잭션에 참여한다.

이 상태에서 `saveAndFlush`가 unique 위반을 내면 호출자 트랜잭션이 rollback-only 또는 PostgreSQL aborted 상태가 될 수 있어, catch 블록의 기존 row 재조회가 실패하거나 최종 커밋에서 `UnexpectedRollbackException`이 발생할 수 있다. 현재 실제 unique 충돌 통합 테스트는 외부 트랜잭션이 없는 경우만 검증한다.

#### Proposed fix

- 이 저장 블록 전용 `TransactionTemplate`에 `PROPAGATION_REQUIRES_NEW`를 명시하거나, 별도 트랜잭션 실행 컴포넌트로 분리해 저장 실패가 호출자 트랜잭션을 오염시키지 않게 한다.
- 외부 `TransactionTemplate` 또는 `@Transactional` 안에서 서비스를 호출해 실제 unique 충돌 후에도 duplicate 응답과 외부 트랜잭션 정상 완료를 검증하는 PostgreSQL 통합 테스트를 추가한다.

#### Review validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
./gradlew test
```

- focused tests: passed
- ktlintCheck: passed
- full test regression: passed

#### 2026-06-21 follow-up review result

Slice J2/J3에서 JPA `saveAndFlush` + `DataIntegrityViolationException` 복구 경로가 jOOQ `INSERT ... ON CONFLICT (request_key) DO NOTHING RETURNING` 경로로 대체되었다.

이제 duplicate 수렴은 unique 예외를 catch해서 복구하는 방식이 아니라 PostgreSQL upsert 문법으로 정상 결과를 만든다. 따라서 기존 `REQUIRES_NEW` finding은 현재 production 코드 기준으로 superseded 처리한다.

---

## Review. J2/J3 jOOQ source payload persistence

### [x] P3. jOOQ repository가 API request DTO에 직접 결합되어 있음

#### Finding

`BidNoticeSourcePayloadIngestionRepository.insertIfAbsent`와 구현체가 `NaraSourcePayloadIngestRequest`를 직접 인자로 받는다. 현재는 동작상 문제를 만들지는 않지만, repository 레이어가 HTTP/API request DTO shape에 묶이면서 이후 controller validation, API field rename, ingestion command 확장과 persistence contract 변경이 같이 흔들릴 수 있다.

#### Proposed fix

- service 레이어에서 `BidNoticeSourcePayloadInsertCommand` 같은 persistence 전용 command로 변환한다.
- repository interface는 DTO 대신 저장에 필요한 primitive/enum/JsonNode/OffsetDateTime만 담은 command를 받게 한다.
- 현재 응답용 `BidNoticeSourcePayloadInsertResult`는 service-facing 결과 DTO로 유지해도 된다.

#### Fix status

- `BidNoticeSourcePayloadInsertCommand`를 추가해 persistence 저장 계약을 분리했다.
- `NaraSourcePayloadIngestionService`가 API request DTO를 insert command로 변환한다.
- `BidNoticeSourcePayloadIngestionRepository`와 jOOQ 구현체는 API DTO 대신 insert command만 받는다.
- service unit test는 API request가 저장 command로 해석되는지 검증하도록 갱신했다.
- jOOQ repository integration test는 persistence command를 직접 사용하도록 갱신했다.

#### Validation

```bash
cd mate-api
./gradlew compileTestKotlin
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest' --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
./gradlew test
```

- compileTestKotlin: passed
- focused J2/J3 tests: passed
- ktlintCheck: passed
- full test regression: passed

### [x] P3. working tree 전체 `git diff --check` 실패

#### Finding

`git diff --check`가 `.agents/skills/to-issues/references/original-guidance.md:57` trailing whitespace 때문에 실패한다. mate-api Kotlin/Gradle 스타일 게이트는 통과하지만, 전체 working tree QC에서는 작은 포맷 오류로 남는다.

#### Proposed fix

- 해당 trailing whitespace 한 글자를 제거한다.

#### Fix status

- `.agents/skills/to-issues/references/original-guidance.md:57`의 trailing whitespace를 제거했다.
- `git diff --check` 통과를 확인했다.

#### Review validation

```bash
cd mate-api
./gradlew jooqCodegen --rerun-tasks
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
```

- jOOQ codegen rerun: passed
- service unit test: passed
- focused J2/J3 integration tests: passed
- ktlintCheck: passed
- `git diff --check`: failed only on `.agents/skills/to-issues/references/original-guidance.md:57` trailing whitespace

---

## Review. M2-M6 jOOQ-only migration foundation

### Context preflight

- `tasks/implement.md`는 M2-M6을 구현 완료로 기록하고 있고 실제 working tree도 bid domain/repository/service, company/member/auth/common model, global JPA 제거 변경을 포함한다.
- `tasks/test.md`는 M-T1부터 M-T4까지 focused/full regression 통과를 기록한다.
- 이번 리뷰 전 `tasks/review.md`에는 M2-M6 결과가 없었으므로 아래 findings를 신규 기록한다.
- staged 변경은 없으며 신규 `BidNoticeJooqRepository`와 command/result/test 파일은 untracked 상태다.

### [x] P2. `findByBidNtceNo`가 복수 차수 공고에서 단건 조회 예외를 낼 수 있음

#### Finding

`bid_notices`의 유일키와 upsert 기준은 `(bid_ntce_no, bid_ntce_ord)`이고, 같은 공고번호에 서로 다른 차수를 별도 row로 저장하는 동작도 integration test로 고정했다. 하지만 `BidNoticeRepository.findByBidNtceNo`는 공고번호만 받아 단건을 반환하며 jOOQ 구현은 조건에 맞는 row에 `fetchOne`을 호출한다.

같은 공고번호의 active 차수가 두 건 이상이면 이 메서드는 어떤 차수를 반환할지 결정할 수 없고 `TooManyRowsException`을 발생시킨다. 현재 테스트는 `findByBidNtceNo`를 호출할 때 항상 차수가 하나인 데이터만 준비해 이 경계를 놓친다.

#### Proposed fix

- 단건 조회 계약을 `findByBidNtceNoAndBidNtceOrd`처럼 composite key 기반으로 바꾼다.
- 공고번호만으로 조회할 실제 요구가 있다면 반환형을 `List<BidNotice>`로 바꾸거나 최신 차수 선택 규칙을 명시한다.
- 동일 공고번호/서로 다른 차수 두 건을 저장한 뒤 조회 계약을 검증하는 repository integration test를 추가한다.

#### Fix status

- RF1에서 단건 조회 계약을 `findByBidNtceNoAndBidNtceOrd`로 변경했다.
- jOOQ 조회 조건에 공고차수를 추가했다.
- 복수 차수, 존재하지 않는 차수, soft-delete 차수 경계 테스트를 추가했다.

### [x] P3. `BidNoticeJooqRepository.upsertAll`의 명시적 transaction 경계가 누락됨

#### Finding

M4 설계와 acceptance criteria는 외부 나라장터 API 호출을 transaction 밖에 두고 DB upsert만 짧은 transaction 안에서 수행하도록 정했다. 기존 구현도 페이지별 저장 블록을 `TransactionTemplate`로 감쌌다. 그러나 현재 service는 `upsertAll`을 직접 호출하고 repository/service 어디에도 `@Transactional` 또는 `TransactionTemplate` 경계가 없다.

이 때문에 기존 key 조회, batch upsert, insert/update count 산정이 하나의 명시적 Spring transaction 계약으로 묶이지 않는다. 문서에는 해당 기준이 완료로 체크되어 있어 구현과 acceptance result도 어긋난다. 동시 count 오차는 별도 결정으로 deferred되어 있더라도, 페이지 단위 DB 작업의 transaction 경계 자체는 설계대로 고정할 필요가 있다.

#### Proposed fix

- 외부 API 호출을 포함한 `syncNotices` 전체가 아니라 `BidNoticeJooqRepository.upsertAll` 또는 별도 persistence executor의 page 단위 저장 메서드에 `@Transactional`을 적용한다.
- repository integration test에서 중간 command가 DB 제약으로 실패할 때 같은 batch의 앞선 command도 남지 않는 rollback 동작을 검증한다.
- `tasks/implement.md`의 M4 acceptance result는 실제 transaction 검증 후 완료 상태를 유지한다.

#### Fix status

- RF1에서 `BidNoticeJooqRepository.upsertAll`에 `@Transactional`을 적용했다.
- insert/update 이후 후속 DB 제약 위반이 발생하면 앞선 변경도 롤백되는 통합 테스트를 추가했다.
- 외부 API를 호출하는 `BidNoticeSyncService.syncNotices`에는 transaction을 적용하지 않았다.

#### Review validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeJooqRepositoryTest' --tests '*BidNoticeSyncServiceTest' --tests '*ArchitectureTest'
```

- focused repository/service/architecture tests: passed
- 위 두 경계에 대한 테스트는 현재 없음
- security review: 신규 인증/인가, secret, 동적 SQL 문자열, 민감 로그 노출 finding 없음

---

## Review. RF1 composite-key lookup and transactional upsert

### Context preflight

- `tasks/implement.md`와 `tasks/test.md`의 RF1 production/test 범위는 실제 repository diff와 일치한다.
- `.idea/gradle.xml`의 Gradle JVM 변경은 RF1 Changed files에 기록되지 않은 별도 working-tree 변경이다.
- mandatory launcher와 skill shell scripts는 git index에서는 LF지만 현재 working tree에서는 CRLF다. `core.autocrlf=true`이고 EOL을 고정하는 attribute가 없어 workflow launcher를 직접 실행할 수 없다.

### [x] P2. mandatory workflow shell scripts가 CRLF로 checkout되어 직접 실행되지 않음

#### Finding

`.agents/bin/workflow`의 shebang이 working tree에서 `#!/usr/bin/env bash\r`가 되어 `.agents/bin/workflow review`가 `env: bash\r: No such file or directory`로 실패한다. 같은 상태의 executable/refresh shell script가 16개 확인되었다.

이 저장소는 모든 workflow 요청에서 launcher 직접 실행을 강제하므로, 현재 상태에서는 review/inspect를 포함한 표준 workflow 진입 자체가 깨진다. git index는 LF지만 `core.autocrlf=true`, `.gitattributes` EOL 정책 부재 조합으로 checkout된 script가 CRLF가 된 상태다.

#### Proposed fix

- 루트 `.gitattributes`에서 `*.sh`, `.agents/bin/*`, `gradlew` 같은 실행 스크립트를 `text eol=lf`로 고정한다.
- 현재 CRLF로 checkout된 executable shell scripts를 LF로 정규화한다.
- `.agents/bin/workflow check`와 대표 `refresh-rules.sh`를 직접 실행해 회귀를 검증한다.

#### Fix status

- 루트 `.gitattributes`에 `*.sh`, `.agents/bin/*`, `gradlew`의 `text eol=lf` 정책을 추가했다.
- CRLF였던 workflow/skill executable shell scripts 16개를 LF로 정규화했다.
- 우회 없이 `.agents/bin/workflow check`와 `mate-conventions-check/scripts/refresh-rules.sh`가 직접 실행되는 것을 확인했다.
- 대상 shell script CRLF scan 결과가 0건임을 확인했다.

### [x] P3. RF1 범위 밖 IntelliJ Gradle JVM 25 변경이 포함됨

#### Finding

`.idea/gradle.xml`의 `gradleJvm`이 `openjdk-21`에서 `openjdk-25`로 변경됐지만 RF1 작업 문서에는 이 변경이 없다. 프로젝트 Gradle Java toolchain은 21이므로 이 IDE 설정을 함께 커밋하면 JDK 25 SDK가 등록되지 않은 개발자의 Gradle import가 실패할 수 있다.

#### Proposed fix

- 의도하지 않은 로컬 IDE 변경이면 RF1 커밋에서 제외한다.
- 프로젝트 표준을 JDK 25로 올리려는 변경이면 Gradle toolchain과 CI 지원 범위를 별도 설계/검증한다.

#### Fix status

- 사용자 승인에 따라 IntelliJ Gradle JVM 설정을 프로젝트 표준과 같은 `openjdk-21`로 복원했다.
- `.idea/gradle.xml`의 content diff가 더 이상 남지 않는 것을 확인했다.

### Review result

- RF1 production code: 신규 correctness/security finding 없음.
- 복합키 조회는 DB unique key와 일치한다.
- repository transaction은 Spring proxy를 통해 적용되며 insert/update rollback 테스트가 통과한다.
- source payload 정규화 계획의 정책과도 일치한다: item 데이터 오류는 repository 호출 전에 분리하고, repository에 도달한 DB/SQL 시스템 오류는 page write transaction 전체를 rollback한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeJooqRepositoryTest' \
  --tests 'kr.co.mate.mate_api.domain.bid.service.BidNoticeSyncServiceTest' \
  --tests 'kr.co.mate.mate_api.architecture.ArchitectureTest'
```

- focused RF1 regression: passed
- `git diff --check`: passed; LF-to-CRLF conversion warnings remain

---

## Review. S8 source payload normalization

### Context preflight

- `implementation_plan.md`, `tasks/implement.md`, `tasks/test.md`, and `../mate-docs/workboard/source-payload-normalization.md` all point to active track `source-payload-normalization`.
- Before this review section, `tasks/review.md` still had the legacy `legacy-mixed-history` track header. The historical B/RF review contents were preserved and the review header was rolled forward to the current track.
- Review scope covered S8-1 through S8-7 changes: source payload eventing, async executor, processing claim/fencing, parser, mapper, page writer transaction, recovery scheduler, hexagonal package move, and related tests.

### [x] P3. source payload 운영 설정값 검증 누락

#### Finding

`SourcePayloadProperties` binds `asyncConcurrency`, processing/retry durations, `maxProcessingAttempts`, `recoveryBatchSize`, and recovery lock durations without validation.

If an operator sets `mate.source-payload.async-concurrency=0`, event-triggered processing can reject all work. If `recovery-batch-size=0`, recovery will keep scanning zero candidates. Zero or invalid retry/recovery durations can also create confusing retry/recovery behavior instead of failing fast at startup.

#### Fix status

- Added Bean Validation to `SourcePayloadProperties`.
- Enforced positive numeric values for async concurrency, max processing attempts, and recovery batch size.
- Enforced positive duration values for processing timeout, retry delay, recovery delay, and recovery lock windows.
- Enforced `recoveryLockAtMostFor >= recoveryLockAtLeastFor`.
- Added `PropertiesBindingTest` invalid binding cases for non-positive numbers, non-positive durations, and invalid recovery lock ranges.
- Fixed test-source ktlint formatting violations surfaced by inspect QC.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*PropertiesBindingTest'
./gradlew test --tests '*PropertiesBindingTest' --tests '*AsyncConfigTest' --tests '*SourcePayloadRecoveryServiceTest' ktlintCheck
```

- `PropertiesBindingTest`: passed
- focused properties/async/recovery tests: passed
- `ktlintTestSourceSetCheck`: passed after formatting S8 test sources
