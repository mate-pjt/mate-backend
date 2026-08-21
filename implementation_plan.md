# MAT-129 관리자 공고 목록 분류 행 조회

status: approved
readiness: ready
active_track: MAT-129-admin-notice-classification-rows
linear_issue: MAT-129
repository: mate-backend
parent_issue: MAT-112
workflow: design
phase: approved
baseline: origin/main@e7a0764
dependency: MAT-115
deployment_pair: MAT-128
parallel_implementation_pair: MAT-128
contract_id: MAT-128-MAT-129/admin-bid-notice-flat-row/v1
product_contract_status: approved
database_migration: none

## 1. 목적

관리자 공고 목록을 공고 단위가 아니라 실제 화면 행 단위로 조회한다. 물품·용역의 입찰분류번호(`bidClsfcNo`)가 여러 개면 분류마다 독립 행을 반환하고, 분류가 없거나 하나면 화면에는 일반 공고 한 건으로 보이게 한다.

Backend는 Admin이 추가 API 호출, 분류번호 추론, client-side regrouping 없이 현재 page를 그대로 렌더링할 수 있는 사실을 제공한다. 공개 공고 목록과 상세 API의 동작은 변경하지 않는다.

## 2. 승인된 제품 규칙

| 알려진 canonical 분류 수 | Backend 행 | Admin 표시 |
|---|---|---|
| 0 | 공고당 NOTICE singleton 1개, `bidClsfcNo=null` | 원본 공고명, suffix 없음 |
| 1 | 실제 `bidClsfcNo`를 가진 CLASSIFICATION 행 1개 | 원본 공고명, suffix 없음 |
| 2 이상 | 실제 canonical `bidClsfcNo`마다 CLASSIFICATION 행 1개 | `원본 공고명 [bidClsfcNo분류]` |

- 부모 행, 하위 행, 접기·펼치기를 제공하지 않는다.
- 공고 공통 정보는 같은 공고의 각 분류 행에 반복한다.
- 구매품목명·업종명을 분류별 공고명으로 사용하지 않고 존재하지 않는 공식 분류명을 추론하지 않는다.
- 확인된 분류 행은 수집 중·부분 실패·실패 상태에서도 숨기지 않는다.
- `totalElements`, `totalPages`, `hasNext`, offset/limit은 펼쳐진 실제 행 기준이다.
- MAT-128 Admin과 같은 release에서 배포하고 함께 rollback한다.

## 3. 병렬 구현용 동결 API 계약

<!-- shared-contract:MAT-128-MAT-129/admin-bid-notice-flat-row/v1:start -->

`contract_id`는 `MAT-128-MAT-129/admin-bid-notice-flat-row/v1`, 상태는 `FROZEN`이다. MAT-128과 MAT-129의 fixture와 production code는 이 계약을 공통 기준으로 구현한다. 계약을 바꾸려면 두 계획서를 같은 내용으로 수정하고 사용자 승인 gate를 다시 통과해야 한다.

#### Endpoint와 envelope

```http
GET /api/v1/admin/bid-notices?page=0&size=20
```

- 새 query parameter를 추가하지 않는다. `granularity` opt-in 없이 기존 endpoint가 바로 펼쳐진 행을 반환한다.
- 기존 filter, repeatable filter, `amountType`, `sort`, `page`, `size`의 이름과 validation을 유지한다.
- 성공 응답은 HTTP 200과 `CommonResponse<AdminBidNoticeListResponse>`를 유지한다. Admin HTTP client는 `data`를 unwrap한다.
- `data.items[]`의 기존 `notice`와 `management` 계약은 유지하고, 각 item에 필수 non-null `row`를 추가한다.
- `row`의 nullable field도 JSON key를 생략하지 않고 `null`로 직렬화한다.

```ts
type AdminBidNoticeListRowKind = 'NOTICE' | 'CLASSIFICATION';

type BidNoticeValueAvailability =
	| 'PROVIDED'
	| 'NOT_EVALUATED'
	| 'SOURCE_NOT_PROVIDED'
	| 'NOT_APPLICABLE'
	| 'INCOMPLETE_INPUT'
	| 'INVALID_SOURCE';

interface AdminBidNoticeListResponse {
	items: Array<{
		notice: BidNoticeSummaryResponse;
		row: AdminBidNoticeListRowResponse;
		management: AdminBidNoticeManagementSummaryResponse;
	}>;
	page: number;
	size: number;
	totalElements: number;
	totalPages: number;
	hasNext: boolean;
}

interface AdminBidNoticeListRowResponse {
	kind: AdminBidNoticeListRowKind;
	bidClsfcNo: string | null;
	knownClassificationCount: number;
	observedAt: string | null;
	baseAmount: number | null;
	baseAmountAvailability: BidNoticeValueAvailability;
}
```

JSON number인 `baseAmount`는 Backend `Long`, Admin `number`로 매핑하는 0 이상의 정수다. `observedAt`은 ISO-8601 offset datetime 문자열 또는 null이며 행 이름이나 identity를 만드는 데 사용하지 않는다.

#### 필드 불변식

- 모든 item에 `notice`, `row`, `management`가 존재한다.
- `row.kind=NOTICE`와 `row.bidClsfcNo=null`은 항상 함께 나타난다.
- `row.kind=CLASSIFICATION`과 trim 후 빈 문자열이 아닌 실제 canonical `row.bidClsfcNo`는 항상 함께 나타난다.
- `row.knownClassificationCount`는 0 이상의 정수이며 같은 공고의 모든 행과 `management.knownClassificationCount`에서 동일하다.
- `row.kind=CLASSIFICATION`이면 `knownClassificationCount >= 1`이다.
- `row.baseAmountAvailability=PROVIDED`일 때만 `row.baseAmount`가 0 이상의 정수이고, 나머지 availability에서는 `row.baseAmount=null`이다.
- `notice.noticeName`은 저장된 원본 공고명이다. Backend는 suffix나 별도 분류 공고명을 합성하지 않는다.
- 표시 행 identity인 `row.kind`와 기초금액 도메인 범위인 `management.scope`는 독립된 필드다. 물품·용역 0분류 singleton의 `row.kind=NOTICE + management.scope=CLASSIFICATION`은 유효하다.
- `management.classificationCatalogAvailability`와 `management.displayState.baseAmount`는 기존 enum/nullability를 그대로 유지하며, 확정 0건과 미평가·수집 중·실패를 구분하는 근거다.

#### 0/1/2+ 행 생성과 Admin 표시

| 알려진 canonical 분류 수 | Backend `items[].row`                                                                              | Admin 제목                 | 상세 query                       |
| ------------------------ | -------------------------------------------------------------------------------------------------- | -------------------------- | -------------------------------- |
| 0                        | 공고당 `{ kind: 'NOTICE', bidClsfcNo: null, knownClassificationCount: 0 }` 1개                     | 원본 공고명                | `bidClsfcNo` 생략                |
| 1                        | 실제 번호를 가진 `{ kind: 'CLASSIFICATION', bidClsfcNo: actual, knownClassificationCount: 1 }` 1개 | 원본 공고명                | `bidClsfcNo=actual` 보존         |
| 2 이상                   | 실제 canonical 번호마다 `CLASSIFICATION` 1개, 모든 행에 같은 count                                 | `원본 공고명 [actual분류]` | 각 행의 `bidClsfcNo=actual` 보존 |

- `knownClassificationCount=0`만으로 정상 complete 0건이라고 추론하지 않는다. catalog availability와 collection state가 미평가·진행·실패인지 확정 0건인지 결정한다.
- canonical 번호를 숫자로 변환하거나 1부터 다시 매기지 않는다. 화면 suffix와 상세 query에는 Backend 문자열을 그대로 사용한다.
- Admin composite key는 `${notice.id}:${row.bidClsfcNo ?? 'NOTICE'}`이며 Svelte key, DOM identity와 interaction state가 같은 값을 사용한다.
- 동일 공고의 행들이 page 경계로 나뉠 수 있으므로 Admin은 현재 page에서 형제 행 전체가 존재한다고 가정하지 않는다.

#### Pagination, filter와 sort

- `items`, `totalElements`, `totalPages`, `hasNext`, offset/limit은 공고가 아니라 filter 적용 후 펼쳐진 행 기준이다. `size=20`은 최대 행 20개다.
- Admin은 regrouping, client-side 재filter, 재sort, 재pagination 또는 total 재계산을 하지 않는다.
- `amountType=BASE_PRICE`의 min/max/presence와 `sort=AMOUNT_DESC`는 각 `row.baseAmount`에 적용해 조건을 만족한 분류 행만 반환한다.
- `BUDGET`, `ESTIMATED_PRICE`와 공고 공통 filter는 같은 공고의 각 분류 행에 동일하게 적용한다.
- Backend는 기존 주 정렬 뒤 notice ID와 canonical `bidClsfcNo` 숫자 의미 순서를 tie-break로 사용해 page 경계를 안정화한다.

#### 양쪽 fixture와 통합 gate

- MAT-129 Backend controller test는 0개, 실제 번호 1개, 실제 번호 `1/2/10` 다중 분류의 JSON field·enum·nullability와 펼쳐진 pagination을 고정한다.
- MAT-128 Admin mapper fixture는 Backend controller fixture와 같은 `items[].row` payload를 사용하며, 0/1/2+ 제목, composite key, 상세 `bidClsfcNo`, `returnTo`를 고정한다.
- 병렬 구현 중 한쪽에서 field 이름, enum, nullability 또는 pagination 의미를 임의 변경하지 않는다.
- 두 구현의 Test/Review가 끝난 뒤 Backend 실제 JSON과 Admin fixture를 대조한다. 불일치가 있으면 한쪽에 compatibility 추론을 추가하지 않고 이 동결 계약 기준으로 수정한다.
- MAT-128과 MAT-129는 같은 release에서 동시에 배포하고 동시에 rollback한다. 구 계약과 신 계약을 장기간 혼합 운영하는 fallback은 제공하지 않는다.

<!-- shared-contract:MAT-128-MAT-129/admin-bid-notice-flat-row/v1:end -->

## 4. 최신 baseline에서 확인한 현재 구조

아래는 구현 선택이 아니라 현재 코드에서 검증한 출발점이다.

- `AdminBidNoticeListQueryService`는 현재 `BidNoticeQueryPort`로 공고 단위 page를 읽고, page의 distinct 공고 ID로 facts와 기초금액 summary를 결합한다.
- `BidNoticeQueryPort`에는 이미 `findPage(BidNoticePageQuery): BidNoticePageResult`가 있다.
- `BidNoticeQueryPersistenceAdapter`는 위 공개 조회 port를 구현하며 관리자 filter가 있을 때도 현재 page cardinality는 공고 단위다.
- 관리자 query는 `BidNoticePageQuery.adminQuery`를 통해 기존 공통 조건과 관리자 확장 조건을 persistence에 전달한다.
- `AdminBidNoticeQueryServicesTest.kt`가 `AdminBidNoticeListQueryService` constructor를 직접 생성한다.
- 현재 `AdminBidNoticeListItemResponse`에는 `notice`, `management`만 있고 필수 `row`는 없다.

따라서 구현은 다음 제약을 만족해야 한다.

- 공개 목록의 공고 단위 `findPage` 결과와 관리자 펼쳐진 행 결과를 같은 의미로 취급하지 않는다.
- 동일한 구현체에 메서드명과 parameter type이 같고 반환 타입만 다른 Kotlin 메서드를 만들지 않는다.
- service constructor 또는 port 의존성이 바뀌면 실제 constructor 호출부와 Spring wiring을 함께 검증한다.
- 계획서에 없는 새 내부 이름을 먼저 고정하지 않고 coding step 전략에서 현재 코드와 대안을 제시한다.

## 5. 고정된 아키텍처·데이터 제약

- 관리자 목록의 count/page는 DB에서 펼쳐진 행 relation에 filter를 적용한 뒤 계산한다. 공고 page를 먼저 자르고 application 또는 Admin에서 펼치지 않는다.
- count query와 page query는 같은 derived row 집합과 condition을 사용한다.
- canonical identity는 active 기초금액·구매품목·최신 분류별 개찰결과에서 관찰된 실제 `bidClsfcNo`의 중복 제거 합집합이다.
- canonical 분류가 없으면 active 공고를 보존하는 NOTICE singleton을 만든다.
- 공사는 NOTICE scope 기초금액, 물품·용역 분류 행은 해당 CLASSIFICATION scope 기초금액을 사용한다.
- page 이후 facts·지역·업종·결과·management 조회는 distinct 공고 ID를 이용한 set-based batch여야 하며 행별 query를 만들지 않는다.
- jOOQ `Record`, generated table, derived field는 persistence adapter 밖으로 노출하지 않는다.
- `row.kind`와 기존 `management.scope`는 서로 다른 의미로 유지한다.
- 새 table, column, index, migration, backfill은 없다.

## 6. 기초금액 availability 계약

- 값이 있고 정상적인 row identity에 연결되면 `PROVIDED`와 실제 `baseAmount`를 반환한다.
- complete snapshot 전이거나 해당 identity가 마지막 complete snapshot보다 새로 관찰됐으면 `NOT_EVALUATED`, `baseAmount=null`이다.
- 정상 complete 결과가 해당 값을 제공하지 않았으면 `SOURCE_NOT_PROVIDED`, `baseAmount=null`이다.
- 물품·용역 0분류 singleton은 catalog availability와 같은 complete snapshot 증거를 사용한다.
- `knownClassificationCount=0`만으로 확정 0건이라고 판단하지 않는다.
- 수집 미요청·대기·처리 중·부분 실패·실패는 기존 `management.displayState.baseAmount`의 status/reason/freshness로 구분한다.
- 이전 정상 데이터가 stale 상태로 남는 기존 정책은 유지하며 실패를 이유로 확인된 행을 숨기거나 0원으로 만들지 않는다.
- row identity, count, scope, availability와 값이 모순되면 조용히 보정하지 않고 내부 일관성 오류로 처리한다.

## 7. Filter·sort·pagination 계약

- 공고 공통 조건은 펼쳐진 각 행에 동일하게 적용한다.
- `amountType=BASE_PRICE`의 min/max/presence와 `AMOUNT_DESC`는 행별 `baseAmount`에 적용한다. 한 분류만 조건을 만족하면 그 행만 반환한다.
- `BUDGET`, `ESTIMATED_PRICE` 조건은 공고 공통 값에 적용한다.
- 관리자 quick filter 중 BASE_PRICE 존재 여부를 사용하는 조건도 행 field를 기준으로 한다.
- 기본 정렬과 기존 sort 의미는 유지하되 같은 정렬값에서는 공고 ID와 canonical `bidClsfcNo`의 숫자 의미 순서로 page 경계를 안정화한다.
- `2`, `10`의 순서는 숫자 의미로 `2`, `10`이다. overflow 정수 변환에 의존하지 않는다.
- 정상 empty page는 HTTP 200과 빈 `items`, 펼쳐진 행 기준 pagination metadata를 반환한다.

## 8. Application·transaction·실패 경계

- application은 이미 pagination된 행과 distinct 공고 facts를 조합하고 같은 공고의 management metadata를 재사용한다.
- HTTP adapter가 raw row facts를 추론하거나 persistence 세부사항을 알지 않게 한다.
- 기존 관리자 인증·인가, request binding과 `CommonResponse` envelope를 유지한다.
- 기존 `@Transactional(readOnly = true, isolation = REPEATABLE_READ)` 안에서 count, page와 후속 facts를 같은 DB snapshot으로 읽는다.
- 외부 API 호출, write, lock, retry, idempotency command를 추가하지 않는다.
- 미수집·진행·부분 실패·실패는 정상 업무 상태이며 목록 전체 HTTP 500으로 승격하지 않는다.
- malformed canonical identity, row/count/scope 불일치, page 공고 facts 누락은 내부 일관성 오류다.
- 원천 exception, payload ID, 내부 SQL, secret을 응답이나 새 로그에 노출하지 않는다.

## 9. 구현 에이전트가 결정할 사항

다음은 승인된 제품 계약이 아니라 최신 코드를 확인한 구현 선택이다. 구현 에이전트는 각 coding step 전에 선택안과 이유를 제시하고 사용자 승인을 받는다.

- 관리자 펼쳐진 행 조회 책임을 표현할 port·query·read model의 구성과 이름
- 기존 persistence adapter에 책임을 추가할지 관리자 전용 adapter로 분리할지
- derived row relation과 filter condition을 재사용·분리하는 구체적 방법
- application service constructor와 mapper를 변경하는 정확한 방식
- production 함수·helper·파일 분리와 이름
- 기존 테스트를 확장할지 새 focused test class를 만들지
- 각 coding step의 정확한 수정 파일과 focused validation command

선택안은 공개 목록 계약 비변경, 컴파일 가능한 interface 구성, 책임 응집도, N+1 방지와 testability를 근거로 비교한다.

## 10. PR slice 내부 coding step 결과

coding step은 기술 계층이나 사전 scaffolding이 아니라 하나의 명확한 동작과 focused validation을 기준으로 나눈다. 구조 변경은 해당 동작을 완성하는 내부 작업으로 포함한다. 정확한 함수·타입·파일은 각 step 상세 전략에서 확정하며, 모든 checkpoint는 컴파일 가능하고 focused validation으로 증명할 수 있어야 한다.

1. **`mat129-step1-classification-row-page` — 분류 행 page 조회**
   - 공개 공고 page와 관리자 펼쳐진 행 page를 컴파일 가능한 별도 application↔persistence 경계로 분리한다.
   - DB에서 canonical 분류 observation을 중복 제거하고 0분류 NOTICE singleton, 1/2+ 실제 CLASSIFICATION 행을 만든다.
   - 같은 derived row 집합에 count와 page를 적용해 펼쳐진 행 기준 pagination을 제공한다.
   - focused persistence 검증으로 0/1/2+, duplicate observation, empty page와 page boundary를 고정한다.
2. **`mat129-step2-row-filter-sort` — 행별 filter와 안정 정렬**
   - BASE_PRICE min/max/presence와 `AMOUNT_DESC`를 현재 분류 행 값에 적용해 조건을 만족하지 않는 형제 행을 제외한다.
   - BUDGET, ESTIMATED_PRICE와 기존 공통 공고 조건은 같은 공고의 각 행에 동일하게 적용한다.
   - 기존 주 정렬 뒤 공고 ID와 canonical `bidClsfcNo`의 `1/2/10` 숫자 의미 순서로 page 경계를 안정화한다.
   - focused filter·persistence 검증으로 형제 행 누출, null ordering과 기존 filter 의미의 회귀를 막는다.
3. **`mat129-step3-admin-list-contract` — 관리자 목록 API 계약 완성**
   - pagination된 행과 현재 page의 distinct 공고 facts·management를 set-based로 결합하고 공고별 결과를 행마다 재사용한다.
   - 각 행의 baseAmount availability와 collection state를 일관되게 해석해 필수 `notice + row + management` 응답으로 매핑한다.
   - 실제 service constructor 호출부, Spring wiring, controller JSON과 OpenAPI 계약을 함께 갱신한다.
   - focused service·controller·OpenAPI 검증으로 availability, JSON field·enum·nullability, 공개 목록 비회귀와 MAT-128 fixture 정합성을 확인한다.

세 coding step이 끝나면 별도 coding step을 만들지 않고 implementation self-audit으로 승인 계약과 실제 diff를 검산한다. 전체 Backend test와 `ktlintCheck`는 inspect final QC에서 한 번 실행한다.

## 11. 완료 조건 (`done_when`)

- 0/1/2+ 분류가 승인된 행 생성 규칙대로 반환된다.
- 같은 공고의 여러 분류 행에 원본 공고 공통 정보와 각각의 실제 `bidClsfcNo`, 기초금액 사실이 제공된다.
- 펼쳐진 행 기준 `items`, `totalElements`, `totalPages`, `hasNext`, offset/limit이 일치한다.
- BASE_PRICE filter/sort가 형제 분류를 잘못 포함하지 않는다.
- 공통 filter와 BUDGET/ESTIMATED_PRICE 의미가 회귀하지 않는다.
- 확정 0건과 미평가·진행·부분 실패·실패 상태가 구분된다.
- 확인된 분류와 stale 정상 값을 숨기거나 0원으로 만들지 않는다.
- 공고별 N+1 query가 없다.
- 관리자 목록 응답에 필수 `row`가 OpenAPI와 JSON test에 노출된다.
- 공개 공고 목록과 상세 API가 회귀하지 않는다.
- MAT-128의 동결 fixture와 field·enum·nullability·pagination 의미가 일치한다.
- 각 coding step의 focused validation과 최종 implementation self-audit이 통과한다.
- inspect에서 전체 Backend test, `ktlintCheck`와 final diff QC가 통과한다.

## 12. 제외 범위 (`non_goals`)

- mate-admin, mate-frontend, mate-pipelines 수정
- Admin table, mobile UI, 상세 화면 구현
- 분류별 공식 공고명 수집 또는 이름 추론
- 추천 API와 공개 공고 목록 의미 변경
- 상세 section API 재설계
- 새 DB schema, migration, backfill, 수집 payload·상태 전이 변경
- cursor pagination 또는 endpoint version 추가
- 운영 혼합 버전을 위한 구 응답 fallback

## 13. 허용 경로 (`allowed_files`)

정확한 파일 선택은 coding step 전략에서 승인받되 아래 경계를 넘지 않는다.

### Production

- `implementation_plan.md`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/adminnotice/list/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/adminnotice/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/**` 중 기존 공개 조회와의 연결 경계
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/adminnotice/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/BidNoticeQueryResultMapper.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/AdminBidNoticeQueryController.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/AdminBidNoticeList*.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQuerySpecFactory.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/adminfilter/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/adminlist/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/classification/**`

### Test

- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/bid/AdminBidNoticeQueryControllerTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/adminnotice/**`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/adminfilter/**`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/adminlist/**`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/bid/classification/**`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/OpenApiConfigTest.kt`

경계 밖 production 또는 test 변경이 필요하면 이유와 대안을 먼저 제시하고 계획 승인을 갱신한다.

## 14. 위험 검산 (`risk_checks`)

- 동일 구현체에 반환 타입만 다른 동일 Kotlin 시그니처를 만들지 않는가
- 실제 service constructor 호출부와 Spring wiring을 빠뜨리지 않는가
- 존재하지 않는 테스트 파일이나 실행되지 않는 test pattern을 계획·증거에 사용하지 않는가
- 분류 observation의 다중 projection join이 Cartesian duplicate를 만들지 않는가
- 0분류 공고가 inner join으로 사라지지 않는가
- count와 page가 다른 row 집합을 사용하지 않는가
- 공고를 먼저 page 처리한 뒤 application에서 펼치지 않는가
- 한 분류의 BASE_PRICE 일치로 형제 분류가 노출되지 않는가
- `2`, `10` 정렬이 문자열 사전식 또는 overflow 변환으로 뒤집히지 않는가
- `knownClassificationCount=0`을 complete snapshot 없이 확정 0건으로 판단하지 않는가
- 부분 실패·실패에서 확인된 행과 stale 값을 숨기지 않는가
- 같은 공고 facts·management를 행마다 다시 조회하지 않는가
- `row.kind`와 `management.scope`를 합치지 않는가
- 공개 목록·상세 API, 인증·인가, 안전한 query binding이 회귀하지 않는가
- MAT-128과 MAT-129 한쪽만 운영에 배포되는 혼합 버전을 만들지 않는가

## 15. Validation

모든 Backend Gradle 명령은 repository root의 공통 wrapper로 순차 실행한다.

현재 존재하는 focused command:

```bash
.agents/bin/gradle-safe test --tests '*AdminBidNoticeQueryControllerTest'
.agents/bin/gradle-safe test --tests '*AdminBidNoticeQueryServicesTest'
.agents/bin/gradle-safe test --tests '*AdminBidNoticeFilterConditionFactoryTest'
.agents/bin/gradle-safe test --tests '*BidNoticeQueryPersistenceAdapterTest'
.agents/bin/gradle-safe test --tests '*OpenApiConfigTest'
```

구현 중 새 focused test class를 선택하면 해당 coding step 전략에서 정확한 class pattern을 추가한다. 각 step에서는 해당 동작의 focused command만 실행하고, implementation 종료 시 self-audit과 다음 diff 검산을 수행한다.

```bash
git diff --check
git diff --name-only
```

inspect final QC에서는 Linear validation, 실제 변경 경로와 위험에 맞춰 다음 전체 검증을 한 번 실행한다.

```bash
.agents/bin/gradle-safe test
.agents/bin/gradle-safe ktlintCheck
git diff --check
```

PR CI는 clean environment에서 Backend full Gradle QC를 다시 수행한다.

필수 test matrix:

- 0/1/2+/중복 observation 행 identity와 count
- `1/2/10` canonical 순서와 page boundary
- BASE_PRICE min/max/presence/desc와 형제 행 제외
- BUDGET/ESTIMATED/common filter의 형제 행 동일 적용
- no snapshot, complete zero, observed-after-snapshot, provided, stale, partial/failed availability
- malformed identity, count/scope/facts 불일치의 내부 일관성 실패
- 공개 목록·상세와 unknown query 400 계약 비회귀
- Backend controller JSON과 MAT-128 mapper fixture 정합성

## 16. 배포·rollback

- MAT-129 branch와 PR은 독립적으로 test, review, revert할 수 있다.
- 운영 배포는 MAT-128 Admin과 같은 release에서 함께 수행한다.
- 새 Admin 또는 새 Backend 한쪽만 사용하는 장기 혼합 버전을 허용하지 않는다.
- rollback도 두 저장소를 같은 배포 창에서 이전 계약으로 되돌린다.
- schema와 저장 데이터 변경이 없으므로 MAT-129 rollback에는 데이터 복구가 없다.

## 17. Wiki Update Check

Backend와 Admin 연동이 merge된 뒤 `mate-docs` 별도 slice에서 다음 장기 계약을 갱신한다.

- canonical classification identity와 active projection 합집합
- 관리자 목록의 분류 기준 표시 행과 pagination
- 0/1/다중 분류와 complete snapshot availability 의미

MAT-129 구현 PR에는 다른 repository 문서 수정을 섞지 않는다.

## 18. 승인 gate

0/1/2+ 행 규칙과 `MAT-128-MAT-129/admin-bid-notice-flat-row/v1` 제품·API 계약은 기존 사용자 승인을 유지한다. 이번 승인본은 내부 구현 추측을 제거하고 최신 코드 제약, coding-step 판단 경계, 실제 테스트 경로를 바로잡았다.

사용자가 재작성된 계획을 승인했다. `status: approved`, `readiness: ready`, `phase: approved`로 기록하며, implement workflow에서는 첫 coding step의 구체적인 파일·타입·메서드·검증 전략을 먼저 제시하고 해당 step 승인을 받은 뒤 편집을 시작한다.
