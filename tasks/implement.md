# Backend 기능 구현 작업표

track: bid-notice-query-api
status: implemented

이 문서는 `mate-backend` implement workflow가 관리한다.

현재 문서는 `implementation_plan.md`의 `active_track: bid-notice-query-api`에 맞춘 기능 개발 명세다.
이전 track의 구현 이력은 Git history, GitHub PR, Linear에서 확인하고, 이 파일은 현재 개발할 기능만 유지한다.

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

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeQueryServiceTest' --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeQueryControllerTest'
```

#### Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin test --tests '*BidNoticeQueryServiceTest' --tests '*BidNoticeQueryPersistenceAdapterTest' --tests '*BidNoticeQueryControllerTest'`
- PASS: `./gradlew ktlintCheck`

### Q4. API 문서와 E2E 확인

#### Status

Implemented

#### Goal

구현된 목록/상세 API를 로컬 적재 데이터 기준으로 확인하고, 구현 완료 상태와 수동 확인 정보를 정리한다.

이 slice는 큰 기능 추가보다 문서/검증 정합성을 맞추는 마감 slice다.

#### Expected files

- `tasks/implement.md`
- `../mate-docs/workboard/bid-notice-query-api.md` (archived workboard)
- 필요 시 `../mate-docs/docs/features/backend/bid-notice-query-api.md`

#### Acceptance criteria

- [x] 당시 archived workboard의 Implement 상태가 Q1~Q4 완료 상태와 일치한다.
- [x] 구현 agent는 구현 사실과 검증 결과만 남긴다.
- [x] 로컬 수동 확인이 가능하도록 endpoint와 대표 query 예시가 남는다.
- [x] 후속 track 후보가 상세/첨부/추천 쪽으로 분리된다.

#### Changed files

- `tasks/implement.md`
  - Q4 마감 결과, 전체 validation, 수동 확인 API 예시를 기록했다.
- `../mate-docs/workboard/bid-notice-query-api.md` (archived workboard)
  - 당시 Q4 Implement 상태와 다음 workflow 안내를 갱신했다.
- `../mate-docs/docs/features/backend/bid-notice-query-api.md`
  - 공고 목록/상세 조회 API의 목적, 정책, 흐름, 테스트 전략, 후속 확장 후보를 장기 문서로 남겼다.
- `../mate-docs/docs/features/README.md`
  - Bid Notice Query API feature note 링크를 추가했다.

#### Behavior changed

- `bid-notice-query-api` track의 implement workflow가 완료 상태가 됐다.
- 코드 동작 변경은 없고, 당시 구현 결과를 다음 workflow가 이어받을 수 있도록 문서와 진행판을 정리했다.
- 공고 목록/상세 API의 수동 확인 endpoint와 후속 track 후보가 명시됐다.

#### Manual check examples

```http
GET /api/v1/bid-notices?page=0&size=20&sort=bidCloseAt,asc
GET /api/v1/bid-notices?keyword=환경개선&bidCloseFrom=2026-07-01&bidCloseTo=2026-07-31&page=0&size=20&sort=bidCloseAt,asc
GET /api/v1/bid-notices/{id}
```

#### Follow-up track candidates

- 공고 업종/면허 제한 수집과 필터
- 공고 참가가능지역 수집과 필터
- 회사 프로필 기반 추천 후보 API
- 첨부파일 다운로드와 텍스트 추출
- AI 자격조건 파싱

#### Validation

```bash
cd mate-api
./gradlew compileKotlin compileTestKotlin
./gradlew test
./gradlew ktlintCheck
```

#### Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin test ktlintCheck`

#### Wiki Update Check

- Updated: `../mate-docs/workboard/bid-notice-query-api.md` (archived workboard)
- Added: `../mate-docs/docs/features/backend/bid-notice-query-api.md`
- Updated: `../mate-docs/docs/features/README.md`
- Reason: 공고 목록/상세 조회 API는 후속 추천, 업종/지역, 첨부파일 track의 기반 기능이므로 목적과 1차 범위, 빈 섹션 정책, 테스트 전략을 장기 문서로 남길 가치가 있다.

## 다음 액션

모든 구현 slice가 완료됐다.

다음 단계는 사용자가 선택한 후속 workflow가 독립적으로 판단한다.
