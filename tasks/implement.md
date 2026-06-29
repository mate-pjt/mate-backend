# Backend 기능 구현 작업표

track: bid-notice-query-api
status: slice-approved

이 문서는 `mate-backend` implement workflow가 관리한다.

현재 문서는 `implementation_plan.md`의 `active_track: bid-notice-query-api`에 맞춘 기능 개발 명세다.
이전 track의 구현 이력은 Git history와 llm-wiki workboard에서 확인하고, 이 파일은 현재 개발할 기능만 유지한다.

## 현재 목표

이미 적재된 `bid_notices` 데이터를 사용자 화면에서 조회할 수 있게 만드는 1차 API를 구현한다.

```text
나라장터 수집
-> source payload 저장
-> bid_notices 정규화 적재
-> 공고 목록 API
-> 공고 상세 API
```

이번 track은 공고 추천, 업종/면허 필터, 참가가능지역 필터, 첨부파일 다운로드, AI 자격조건 파싱을 포함하지 않는다.

## 공통 구현 원칙

- jOOQ-only 방향을 유지한다.
- jOOQ generated record는 persistence adapter 밖으로 노출하지 않는다.
- Controller DTO는 외부 API 계약으로 둔다.
- UseCase query/result와 persistence read model을 분리한다.
- 모든 Controller 응답은 `CommonResponse<T>`로 감싼다.
- 목록 조회는 조건에 맞는 데이터가 없어도 200 + empty page를 반환한다.
- 상세 조회에서 id가 없으면 404 도메인 예외로 처리한다.
- 현재 `bid_notices`에 없는 업종/지역/첨부파일/원문 미리보기 데이터는 빈 값으로 둔다.

## 구현 Slice

### Q1. Query use case와 read model 뼈대

#### Status

Implemented

#### Goal

공고 목록/상세 조회의 application 계약을 먼저 고정한다.

Controller와 persistence 구현 전에 service가 사용할 input query, use case, output port, read model, page result 구조를 만든다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/BidNoticeQueryUseCase.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/query/BidNoticeListQuery.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/query/BidNoticeDetailQuery.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/result/BidNoticeListResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/result/BidNoticeDetailResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/BidNoticeQueryPort.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/query/BidNoticePageQuery.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/result/BidNoticePageResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/result/BidNoticeSummaryReadModel.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/result/BidNoticeDetailReadModel.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/BidNoticeQueryService.kt`
- 관련 service unit test

#### Acceptance criteria

- [x] 목록 조회 use case 계약이 keyword/date/page/size/sort를 표현한다.
- [x] 상세 조회 use case 계약이 내부 `id` 기반 조회를 표현한다.
- [x] service는 persistence port에만 의존하고 jOOQ type을 모른다.
- [x] 목록 결과는 items/page/size/totalElements/totalPages/hasNext를 표현한다.
- [x] 상세 결과는 화면 섹션 구조로 확장 가능한 내부 result를 가진다.
- [x] service unit test로 query 전달과 not-found 처리 경계를 검증한다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/BidNoticeQueryUseCase.kt`
  - 공고 목록/상세 조회 use case 진입점을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/query/BidNoticeListQuery.kt`
  - keyword, 투찰 마감일 범위, page/size, 1차 sort 계약을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/query/BidNoticeDetailQuery.kt`
  - 내부 공고 id 기반 상세 조회 query를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/result/BidNoticeListResult.kt`
  - 목록 items와 pagination metadata 결과를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/result/BidNoticeDetailResult.kt`
  - 상세 화면 섹션 구조를 표현하는 application result를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/BidNoticeQueryPort.kt`
  - 조회 전용 output port를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/query/BidNoticePageQuery.kt`
  - persistence 목록 조회 조건과 offset 계산을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/query/BidNoticeDetailQuery.kt`
  - persistence 상세 조회 조건을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/result/BidNoticePageResult.kt`
  - persistence 목록 조회 결과를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/result/BidNoticeSummaryReadModel.kt`
  - 목록 row read model을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/result/BidNoticeDetailReadModel.kt`
  - 상세 row read model을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/BidNoticeQueryService.kt`
  - 조회 use case 구현체를 추가하고 read model을 application result로 변환했다.
  - 상세 조회 대상이 없으면 `MateException(GlobalErrorCode.RESOURCE_NOT_FOUND)`로 변환한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/BidNoticeQueryServiceTest.kt`
  - 목록 query 전달, empty page, 상세 섹션 mapping, not-found 변환을 검증한다.

#### Behavior changed

- 사용자 공고 목록/상세 조회를 위한 application 계약이 생겼다.
- 목록 조회는 service 단계에서 pagination metadata를 계산해 `totalPages`, `hasNext`를 제공한다.
- 상세 조회는 내부 `id` 기준으로 조회하며, 없는 id는 404 공통 예외로 전환된다.
- 실제 jOOQ 조회 SQL과 web controller는 Q2/Q3 end-to-end slice에서 추가한다.

#### Test handoff

- service가 list query를 page query로 변환하는지 검증한다.
- service가 detail id를 port에 전달하는지 검증한다.
- port가 null을 반환하면 404 예외로 전환되는지 검증한다.
- 아직 controller JSON shape와 jOOQ SQL 조건은 후속 slice에서 검증한다.
- Q2는 `BidNoticePageQuery`를 그대로 받아 목록 조회 jOOQ, controller, response DTO를 end-to-end로 구현하면 된다.
- Q3는 상세 조회 jOOQ, controller, response DTO를 end-to-end로 구현하면 된다.

#### Review focus

- input port와 output port의 책임이 섞이지 않았는지 확인한다.
- Controller DTO나 jOOQ generated type이 application 계약에 새지 않는지 확인한다.
- 상세 응답 섹션 구조를 너무 이르게 web DTO에 고정하지 않았는지 확인한다.

#### Validation

```bash
cd mate-api
./gradlew compileKotlin compileTestKotlin
./gradlew test --tests '*BidNoticeQueryServiceTest'
```

#### Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin test --tests '*BidNoticeQueryServiceTest'`
- PASS: `./gradlew ktlintCheck`
- PASS: `rg -n "jakarta.persistence|JpaRepository|EntityManager|LocalDateTime\.now\(\)|Instant\.now\(\)|ThreadLocal|synchronized" ...` returned no matches.

### Q2. 공고 목록 조회 API end-to-end

#### Status

Implemented

#### Goal

사용자 화면이 호출할 `GET /api/v1/bid-notices` 목록 API를 끝까지 구현한다.

request parameter validation, application query 변환, jOOQ 목록 조회, pagination metadata, response DTO mapping을 한 vertical slice로 완성한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/mapper/BidNoticeQueryPersistenceMapper.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryController.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/request/BidNoticeListRequest.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeListResponse.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeSummaryResponse.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeQueryResponseMapper.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryControllerTest.kt`

#### Acceptance criteria

- [x] `GET /api/v1/bid-notices`가 `CommonResponse<BidNoticeListResponse>`로 응답한다.
- [x] `page`는 0 이상이어야 한다.
- [x] `size`는 기본 20, 최대 100을 따른다.
- [x] `bidCloseFrom > bidCloseTo`는 400으로 거절한다.
- [x] 지원하지 않는 sort는 400으로 거절한다.
- [x] `deleted_at IS NULL`인 공고만 목록에 나온다.
- [x] `keyword`는 공고명, 공고기관명, 수요기관명, 공고번호에 부분 검색으로 적용된다.
- [x] `bidCloseFrom`, `bidCloseTo`는 KST 날짜 기준 투찰 마감 범위로 적용된다.
- [x] 기본 정렬은 `bid_end_date ASC NULLS LAST`, `id DESC`다.
- [x] page/size 기반 limit/offset과 total count가 정확하다.
- [x] persistence adapter는 jOOQ record를 read model로 변환해 반환한다.
- [x] Swagger/OpenAPI 설명이 query parameter와 응답 예시를 포함한다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeAuthorizationConfigurer.kt`
  - 공개 공고 조회용 `GET /api/v1/bid-notices/**` 인가 규칙을 도메인 configurer로 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryController.kt`
  - `GET /api/v1/bid-notices` 목록 조회 endpoint를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/request/BidNoticeListRequest.kt`
  - query parameter와 목록 조회 validation, use case query 변환을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeListResponse.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeSummaryResponse.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeQueryResponseMapper.kt`
  - 목록 API response DTO와 application result 변환을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapter.kt`
  - `BidNoticeQueryPort.findPage()`를 jOOQ 조회로 구현했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/mapper/BidNoticeQueryPersistenceMapper.kt`
  - `BidNoticesRecord`를 목록 read model로 변환하는 확장 함수를 추가했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryControllerTest.kt`
  - 목록 API 성공, 기본값, 공개 인가, validation 실패 응답을 검증한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`
  - 목록 조회의 soft-delete 제외, keyword, 날짜 범위, 정렬, pagination, empty page를 검증한다.

#### Behavior changed

- 사용자는 인증 없이 `GET /api/v1/bid-notices`로 공고 목록을 조회할 수 있다.
- 목록 API는 `keyword`, `bidCloseFrom`, `bidCloseTo`, `page`, `size`, `sort` query parameter를 받는다.
- invalid query parameter는 `GlobalErrorCode.INVALID_INPUT_VALUE` 기반 400 응답으로 처리된다.
- 목록 조회는 active 공고만 반환하고, 마감일 오름차순과 id 내림차순으로 정렬한다.
- `bidCloseFrom`/`bidCloseTo`는 KST 날짜 기준으로 DB `TIMESTAMPTZ` 조건에 반영된다.

#### Test handoff

- controller JSON shape를 검증한다.
- validation 실패별 400 응답을 검증한다.
- service로 전달되는 query 변환을 검증한다.
- keyword 검색 대상 필드별 hit/miss 테스트가 필요하다.
- date range는 시작일 00:00:00 KST, 종료일 23:59:59.999999 KST 경계를 검증한다.
- pagination metadata와 empty page를 검증한다.
- soft-deleted row 제외를 검증한다.
- Q3 상세 API에서는 기존 `BidNoticeQueryController`, response mapper, persistence adapter에 상세 조회를 이어 붙이면 된다.
- 현재 공통 예외 핸들러는 `MateException` detail 대신 `ErrorCode` 기본 메시지를 내려준다. 상세 API 404 테스트도 이 정책을 기준으로 작성한다.

#### Review focus

- Controller가 persistence/read model을 직접 알지 않는지 확인한다.
- Swagger 코드가 controller 본문 가독성을 과하게 해치지 않는지 확인한다.
- response mapper가 확장 함수 기반으로 충분히 단순한지 확인한다.
- 동적 condition 조립이 읽기 쉬운지 확인한다.
- count query와 page query의 조건이 동일하게 유지되는지 확인한다.
- 정렬 필드가 추후 sort 확장에 과하게 닫혀 있지 않은지 확인한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeQueryControllerTest'
```

#### Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin test --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeQueryControllerTest'`
- PASS: `./gradlew ktlintCheck`
- PASS: `rg -n "jakarta.persistence|JpaRepository|EntityManager|LocalDateTime\.now\(\)|Instant\.now\(\)|ThreadLocal|synchronized" ...` returned no matches.

### Q3. 공고 상세 조회 API end-to-end

#### Status

Implemented

#### Goal

사용자 화면이 호출할 `GET /api/v1/bid-notices/{id}` 상세 API를 끝까지 구현한다.

내부 공고 PK `id` 기준으로 jOOQ 상세 조회를 구현하고, 현재 `bid_notices`에 있는 값으로 상세 화면 섹션 response를 구성한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/result/BidNoticeDetailReadModel.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/result/BidNoticeDetailResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/BidNoticeQueryService.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryController.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeDetailResponse.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeQueryResponseMapper.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/BidNoticeQueryServiceTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryControllerTest.kt`

#### Acceptance criteria

- [x] `GET /api/v1/bid-notices/{id}`가 `CommonResponse<BidNoticeDetailResponse>`로 응답한다.
- [x] active 공고 id로 상세를 조회할 수 있다.
- [x] soft-deleted 공고는 상세 조회에서 제외된다.
- [x] 없는 id는 service에서 404 도메인 예외로 변환된다.
- [x] 상세 read model은 sourceKey/header/amount/agencies/eligibility/schedule/originalNotice 구성을 표현한다.
- [x] response는 sourceKey/header/amount/agencies/eligibility/schedule/attachments/originalNotice 섹션을 가진다.
- [x] 업종/지역은 후속 수집 전까지 빈 컬렉션으로 내려간다.
- [x] `attachments`는 1차에서 빈 배열로 내려간다.
- [x] `originalNotice.available`은 1차에서 false로 내려간다.
- [x] 없는 id는 404 공통 예외 응답으로 내려간다.
- [x] Swagger/OpenAPI 설명이 path variable과 상세 응답 schema를 포함한다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryController.kt`
  - `GET /api/v1/bid-notices/{id}` 상세 조회 endpoint를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeDetailResponse.kt`
  - 상세 화면 섹션 구조를 표현하는 web response DTO를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeQueryResponseMapper.kt`
  - `BidNoticeDetailResult`를 `BidNoticeDetailResponse`로 변환하는 확장 함수를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapter.kt`
  - `BidNoticeQueryPort.findDetail()`을 jOOQ 상세 조회로 구현했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/mapper/BidNoticeQueryPersistenceMapper.kt`
  - `BidNoticesRecord`를 상세 read model로 변환하는 확장 함수를 추가했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeQueryControllerTest.kt`
  - 상세 API 성공 JSON shape, 공개 접근, 404 공통 예외 응답을 검증한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`
  - 상세 조회 성공 mapping, soft-delete 제외, missing id null 반환을 검증한다.

#### Behavior changed

- 사용자는 인증 없이 `GET /api/v1/bid-notices/{id}`로 공고 상세를 조회할 수 있다.
- 상세 조회는 내부 공고 `id` 기준으로 active row만 반환한다.
- soft-deleted row는 상세 조회에서도 목록과 동일하게 제외된다.
- 없는 공고는 service에서 `GlobalErrorCode.RESOURCE_NOT_FOUND` 기반 404 예외로 전환된다.
- 상세 response는 화면 섹션 구조를 따라 `sourceKey`, `header`, `amount`, `agencies`, `eligibility`, `schedule`, `attachments`, `originalNotice`를 내려준다.
- 후속 수집 전까지 업종/지역/첨부파일은 빈 배열이고, 원문 미리보기 가능 여부는 `false`다.

#### Test handoff

- 상세 조회 성공 mapping을 검증했다.
- soft-delete row 제외를 검증했다.
- service not-found 예외 전환은 Q1 service test에서 검증돼 있고, controller 404 응답도 Q3에서 검증했다.
- section별 null 허용 필드는 response mapper와 persistence mapper 경계에서 검증했다.
- 상세 controller JSON shape를 검증했다.
- 빈 섹션 기본값을 검증했다.
- not-found 예외 응답을 검증했다.
- `/test` workflow에서는 전체 API 통합 관점의 추가 E2E 필요 여부를 판단하면 된다.

#### Review focus

- 목록 summary와 상세 read model의 중복이 허용 가능한 수준인지 확인한다.
- 상세 section 구조가 현재 DB 컬럼과 후속 확장 사이에서 균형 있는지 확인한다.
- not-found 예외가 프로젝트 ErrorCode 정책에 맞는지 확인한다.
- response DTO가 화면 섹션 구조를 잘 반영하는지 확인한다.
- null, 빈 객체, 빈 배열 정책이 설계안과 일치하는지 확인한다.
- 목록/상세 DTO mapper가 과하게 커지지 않았는지 확인한다.
- 상세 DTO가 한 파일 안에서 너무 커졌는지, 후속 첨부/업종/지역 수집 시 분리 기준이 필요한지 확인한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryServiceTest' --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeQueryControllerTest'
```

#### Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin test --tests '*BidNoticeQueryServiceTest' --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeQueryControllerTest'`
- PASS: `./gradlew ktlintCheck`

### Q4. API 문서와 E2E 확인 handoff

#### Status

Approved, pending start

#### Goal

구현된 목록/상세 API를 로컬 적재 데이터 기준으로 확인하고, test/review/inspect workflow로 넘길 handoff를 정리한다.

이 slice는 큰 기능 추가보다 문서/검증 정합성을 맞추는 마감 slice다.

#### Expected files

- `tasks/implement.md`
- `../mate-docs/workboard/bid-notice-query-api.md`
- 필요 시 `../mate-docs/docs/features/backend/bid-notice-query-api.md`

#### Acceptance criteria

- [ ] workboard의 Implement 상태가 Q1~Q3 완료 상태와 일치한다.
- [ ] test workflow가 이어받을 누락 테스트 후보가 정리된다.
- [ ] review workflow가 집중해서 볼 architecture/security/QA 포인트가 정리된다.
- [ ] 로컬 수동 확인이 가능하도록 endpoint와 대표 query 예시가 남는다.
- [ ] 후속 track 후보가 상세/첨부/추천 쪽으로 분리된다.

#### Test handoff

- 전체 목록/상세 API에 대한 controller/persistence/service 테스트 coverage를 점검한다.
- `/test` workflow에서 E2E 성격의 SpringBootTest 또는 MockMvc 통합 테스트 필요 여부를 판단한다.

#### Review focus

- 구현 task, llm-wiki workboard, 실제 코드 상태가 서로 같은 완료 상태를 말하는지 확인한다.
- API 1차 범위와 후속 범위가 섞이지 않았는지 확인한다.

#### Validation

```bash
cd mate-api
./gradlew compileKotlin compileTestKotlin
./gradlew test
./gradlew ktlintCheck
```

## 다음 액션

Q4부터 시작한다.

Q4 구현 전에 workflow 규칙에 따라 아래 내용을 먼저 사용자에게 보고한다.

- 이번 slice 목표
- 생성/수정할 파일 목록
- 각 파일을 왜 건드리는지
- 구현 방식
- 대안과 선택 이유
- 예상 리스크
- 검증 명령

그 다음 사용자가 직접 코드를 작성할지, agent가 파일에 적용할지 다시 확인한다.
