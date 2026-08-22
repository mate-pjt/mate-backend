# MAT-132 공고 상세 분류 identity·개찰결과 계약 보강

status: approved
readiness: ready
active_track: MAT-132-bid-notice-classification-identity
linear_issue: MAT-132
repository: mate-backend
parent_issue: MAT-112
workflow: design
phase: approved
baseline: origin/main@eb94672
admin_consumer: MAT-126
related_issue: MAT-129
database_migration: additive-nullable

## 1. 목적

Admin 공고 상세가 새로고침·직접 진입에서도 물품·용역의 실제 전체 `bidClsfcNo`와 선택 분류를 복원하게 한다. 개찰·낙찰 section은 전체 실제 회차와 분류별 availability를 반환하고, 과거 `bidResultId`의 참가업체도 정확한 회차 identity로 조회하게 한다.

공고 전체 수집 상태는 전체 경고와 기존 호환 필드로 유지한다. 분류 행의 상태는 공고 전체 상태를 복사하지 않고 현재 분류에 적용되는 성공·결과·실패 근거를 조합해 계산한다.

MAT-132는 MAT-126 Admin이 이미 고정한 상세 소비 계약을 한 번에 완성하는 하나의 Backend PR slice다. 세 endpoint가 같은 canonical catalog와 result identity를 공유하므로 일부만 merge하면 Admin 상세를 정상 구성할 수 없어 별도 child/PR로 더 나누지 않는다.

## 2. 승인된 제품 규칙

- Backend는 원본 `header.noticeName`을 유지하고 `[N분류]` 같은 화면명을 합성하지 않는다.
- 물품·용역은 section row 존재 여부와 무관하게 canonical 전체 분류 목록을 반환한다.
- 단일 분류도 실제 `bidClsfcNo`를 유지한다. query 생략 시 첫 분류를 임의 선택하지 않는다.
- 공사는 NOTICE scope이며 `bidClsfcNo` query와 분류 context를 사용하지 않는다.
- 없는 분류·다른 공고 분류·다른 공고 result로 fallback하지 않는다.
- 결과가 있는 분류는 모든 실제 `rbidNo` 회차를 반환한다.
- 결과가 없는 분류는 `NOT_PUBLISHED`와 `NOT_EVALUATED`을 구분하고, `NOT_EVALUATED`의 수집 단계·실패는 분류별 `SectionCollectionState`로 설명한다.
- 분류에 귀속된 실패는 다른 분류로 전파하지 않는다. 실제 notice-wide 요청 실패만 해당 요청이 덮는 모든 분류의 근거가 될 수 있다.
- 기존 top-level 결과 상태와 참가업체 page envelope는 호환 필드로 유지한다.

## 3. HTTP 계약

모든 성공 응답은 기존 `CommonResponse<T>` envelope와 HTTP 200을 유지한다.

### 3.1 공고 상세 분류 context

```http
GET /api/v1/bid-notices/{bidNoticeId}?bidClsfcNo={optional}
```

기존 상세 payload 최상위에 필수 `classificationContext`를 추가한다.

```ts
interface ClassificationContext {
  scope: 'NOTICE' | 'CLASSIFICATION';
  selectedBidClsfcNo: string | null;
  knownClassificationCount: number;
  classifications: Array<{ bidClsfcNo: string }>;
}
```

불변식:

- `CONSTRUCTION`: `NOTICE`, selected null, count 0, 빈 classifications.
- `GOODS | SERVICE`: `CLASSIFICATION`; query가 없어도 canonical 전체 목록을 숫자 의미 오름차순으로 반환한다.
- `knownClassificationCount === classifications.length`다.
- query 생략 시 selected는 null이다. 유효 query가 있으면 전체 목록은 유지하고 selected만 해당 번호다.
- 공사에 query를 주면 `INVALID_INPUT_VALUE`/400이다.
- 물품·용역에 비정규 query를 주면 `INVALID_INPUT_VALUE`/400, 소유하지 않은 canonical 번호면 `RESOURCE_NOT_FOUND`/404다.

### 3.2 개찰결과 분류별 availability와 전체 회차

```http
GET /api/v1/bid-notices/{bidNoticeId}/bid-results?bidClsfcNo={optional}
```

기존 `bidNoticeId`, `sectionCollectionState`, `completeness`, `noticeLevelState`, `results`를 유지하고 필수 `classificationStates`를 추가한다.

```ts
interface ClassificationResultState {
  bidClsfcNo: string;
  completeness: 'NOT_EVALUATED' | 'NOT_PUBLISHED' | 'RESULTS_AVAILABLE';
  sectionCollectionState: SectionCollectionState;
}
```

불변식:

- 공사는 `classificationStates=[]`이며 NOTICE 결과 의미를 유지한다.
- query가 없으면 상세 `classificationContext.classifications`의 모든 번호에 정확히 한 row를 반환한다.
- query가 있으면 선택 번호의 state 한 개와 그 분류의 results만 반환한다.
- `RESULTS_AVAILABLE`이면 같은 response에 해당 분류 result가 한 개 이상 있다.
- `NOT_PUBLISHED + SUCCEEDED + CURRENT_RESULT_NOT_CONFIRMED`는 현재 source 확인이 성공했고 공개 결과가 없다는 뜻이다.
- `NOT_EVALUATED`은 결과 없음이 아니라 미요청·대기·처리·실패·불완전을 뜻하며 collection state로 세부 원인을 구분한다.
- `results`는 최신 한 건으로 축약하지 않는다. 전체 요청은 모든 분류의 모든 active 정규화 회차, 선택 요청은 해당 분류의 모든 회차를 반환한다.
- 정렬은 `bidClsfcNo` 숫자 의미 오름차순, 같은 분류에서는 `rbidNo` 숫자 의미 내림차순, 동일 identity 이상 상태에서는 ID 내림차순을 최종 tie-break로 사용한다.
- 기존 result의 `bidResultId`, `bidClsfcNo`, `rbidNo`, 상태·가격·일정·recheck DTO 의미는 변경하지 않는다.
- top-level 상태는 기존 notice/selected section 호환 의미를 유지하고 Admin의 분류 행 판정 근거로 사용하지 않는다.

### 3.3 과거 회차 참가업체

```http
GET /api/v1/bid-notices/{bidNoticeId}/bid-results/{bidResultId}/participants?page={page}&size={size}
```

- 해당 active notice가 소유한 active result면 최신 여부와 무관하게 정확한 `bidResultId`를 조회한다.
- 과거 result를 최신 result로 치환하지 않는다.
- 다른 notice의 result와 존재하지 않는 result는 `RESOURCE_NOT_FOUND`/404다.
- response의 notice/result/classification/rebid identity는 요청한 실제 회차와 일치한다.
- 기존 `page >= 0`, `size in 1..100`, overflow 검증과 page metadata를 유지한다.

### 3.4 변경하지 않는 API

- `GET /api/v1/bid-notices/{id}/base-amounts`
- `GET /api/v1/bid-notices/{id}/purchase-items`
- 공개 목록과 관리자 목록 API
- 기존 result 내부 수집 endpoint path와 command API

## 4. 현재 구조에서 확인한 출발점

- `BidNoticeClassificationCatalogQueryPort`는 active 기초금액·구매품목·분류별 최신 결과 observation의 중복 제거 합집합을 canonical catalog로 제공한다.
- `BidNoticeClassificationSelectionResolver`는 공사/물품/용역 scope, canonical 형식, 소유권과 `1/2/10` 숫자 의미 정렬을 이미 검증한다.
- 공고 상세 service는 아직 `bidClsfcNo`를 입력받지 않고 classification context를 반환하지 않는다.
- 결과 service는 selection resolver를 사용하지만 persistence가 분류별 최신 result 한 건만 읽는다.
- 결과 service validation도 같은 분류 result가 둘 이상이면 오류로 처리해 회차 history를 막는다.
- 참가업체 persistence는 공고의 최신 result 집합에서만 요청 ID를 찾는다.
- `BidNoticeResultCollectionFactsReader`는 최신 run의 target/job 결과를 notice 단위로 집계한다.
- item failure evidence에는 notice/result FK와 raw JSON은 있지만 nullable `bidClsfcNo`·`rbidNo` 후보가 구조화되어 있지 않다.
- 기존 result/result source state/target/payload/failure schema로 성공·실패·회차 facts를 읽을 수 있으나, 파싱 실패 item의 분류 귀속을 안전하게 질의하려면 구조화된 nullable identity가 필요하다.

## 5. 아키텍처와 책임

### 5.1 상세 context

- HTTP adapter가 optional query를 `BidNoticeDetailQuery`에 전달한다.
- `BidNoticeQueryService`가 같은 read transaction에서 상세 read model과 `BidNoticeClassificationSelectionResolver` 결과를 조합한다.
- application result는 transport와 독립된 `ClassificationContext` read model을 가진다.
- web response mapper가 동일 구조의 wire DTO로 변환한다.
- 상세 service의 다중 read가 하나의 snapshot을 보도록 read-only `REPEATABLE_READ` 경계를 사용한다.

### 5.2 결과 query

- application은 selection에서 요청 scope의 정확한 분류 목록을 만든다: NOTICE는 빈 목록, all은 catalog 전체, selected는 한 번호다.
- output port condition은 검증된 업무유형, 선택 scope와 분류 목록만 persistence에 전달한다.
- persistence는 모든 active result 회차와 각 요청 분류의 collection facts를 set-based로 읽는다.
- application의 분류 전용 display policy가 facts를 `completeness + SectionCollectionState`로 투영한다.
- web adapter는 application result를 기존 response에 `classificationStates`로 추가한다.
- jOOQ record, generated table, JSONB와 SQL 정렬 field는 persistence adapter 밖으로 노출하지 않는다.

### 5.3 분류별 상태 계산

| 현재 분류에 적용되는 근거 | completeness | collection state 의미 |
|---|---|---|
| active result 한 회차 이상, 현재 실패 없음 | `RESULTS_AVAILABLE` | `SUCCEEDED/CURRENT` 또는 실제 최신 성공 facts |
| 현재 분류를 덮는 source 확인 성공, result 0건 | `NOT_PUBLISHED` | `SUCCEEDED/CURRENT/CURRENT_RESULT_NOT_CONFIRMED` |
| 요청 없음 | `NOT_EVALUATED` | `NOT_REQUESTED/NO_SUCCESS` |
| 대기·처리 중 | `NOT_EVALUATED` | `PENDING` 또는 `PROCESSING` |
| 현재 분류 실패, 과거 성공 없음 | `NOT_EVALUATED` | `FAILED/NO_SUCCESS` |
| 현재 분류 성공과 실패가 함께 있음 | result 유무에 따름 | `PARTIALLY_FAILED`, 과거/일부 성공이면 `STALE` |

귀속 규칙:

- result/source-state가 가진 `(bidNoticeId, bidClsfcNo, rbidNo)`는 해당 분류에만 적용한다.
- target이 `bidResultId`에 묶였으면 result FK로 class/round를 찾는다.
- item failure의 안전하게 추출된 nullable class/round 후보는 해당 분류에만 적용한다.
- 분류 identity가 없는 notice-wide request/target 실패는 그 요청이 실제로 덮는 모든 분류에 적용한다. 이는 notice 집계값 복사가 아니라 실패 evidence 자체의 scope가 notice-wide이기 때문이다.
- 과거 nullable identity가 없는 failure를 임의 분류로 추론하거나 raw JSON query로 재해석하지 않는다.
- catalog row 수와 classification state row 수/identity가 다르면 조용히 보정하지 않고 내부 정합성 오류로 처리한다.

## 6. 실패 identity 저장과 DB 계약

새 migration은 `bid_notice_result_source_failures`에 다음 nullable column을 추가한다.

```text
bid_clsfc_no varchar(50) null
rbid_no      varchar(50) null
```

- non-null 값은 trim된 비공백이고, `rbid_no`는 기존 결과 identity와 같은 3자리 숫자 형식을 만족한다.
- 현재 분류 facts 조회를 위한 notice/classification 중심 index를 추가한다.
- 기존 row는 null을 유지하며 backfill하지 않는다. raw JSON의 alias·오류 상태를 나중에 추론하면 잘못된 귀속을 만들 수 있기 때문이다.
- parser/preparation은 정상화 실패 전에 source operation별 알려진 key에서 identity 후보를 보수적으로 추출한다.
- canonical/업무유형 검증을 통과한 후보만 command와 persistence evidence에 기록한다. 불완전하거나 모순된 후보는 null이며 fallback하지 않는다.
- 이미 정상화된 item에서 parent/business type 결합 실패가 나면 normalized key의 class/round를 evidence에 기록한다.
- 기존 unique key `(source_payload_id, item_index)`와 idempotent insert 의미는 유지한다.

Migration은 additive nullable이므로 구 application도 새 schema에서 동작한다. application rollback 시 column은 남겨 두고 후속 forward migration으로만 제거한다.

## 7. transaction·동시성·재시도·운영

- 상세과 결과 조회는 read-only `REPEATABLE_READ`에서 catalog, results와 facts를 같은 snapshot으로 조합한다.
- 참가업체 count와 page도 기존 result ownership read transaction 안에서 수행한다.
- 외부 API 호출, 새로운 lock, write retry 또는 command idempotency 정책은 추가하지 않는다.
- failure identity는 기존 source payload 처리 transaction과 idempotent evidence insert에 함께 저장한다.
- 진행·부분 실패·실패는 정상 표시 상태이며 HTTP 500으로 승격하지 않는다.
- duplicate result identity, 잘못된 정렬, catalog/state 불일치, result와 notice 소유권 모순은 내부 정합성 오류다.
- 새 로그에 raw payload, 원천 오류 전문, SQL, token 또는 secret을 남기지 않는다.

## 8. 보안 검산

- 기존 공개 GET endpoint의 인증·인가 범위를 바꾸지 않는다.
- `bidNoticeId`, `bidResultId`, page/size와 `bidClsfcNo` validation을 application 경계에서 유지한다.
- 다른 notice의 classification/result 소유권을 404로 차단해 cross-notice data exposure를 막는다.
- 모든 persistence 조건은 기존 jOOQ bind query를 사용한다.
- 응답에는 이미 승인된 결과·참가업체 public DTO만 포함하고 raw failure JSON과 내부 오류 문구를 노출하지 않는다.
- secret, dependency, external network와 권한 변경은 N/A다.

## 9. PR slice 내부 coding steps

### `mat132-step1-detail-classification-context`

- 상세 controller/query/use case에 optional `bidClsfcNo`를 연결한다.
- selection resolver 결과를 application `classificationContext`로 투영한다.
- 공사, 물품·용역 0/1/다중, query 없음/유효/비정규/미소유 사례를 고정한다.
- response DTO, mapper, OpenAPI와 controller JSON을 함께 갱신한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*BidNoticeQueryServiceTest' --tests '*BidNoticeQueryControllerTest' --tests '*BidNoticeClassificationSelectionPolicyTest'
```

### `mat132-step2-result-failure-classification-evidence`

- nullable failure class/round column과 index migration을 추가한다.
- parse failure candidate, normalized-item failure와 persistence command/evidence를 연결한다.
- 최신 run/target/payload/source-state/failure를 분류별 facts로 읽는 persistence 책임을 추가한다.
- class-specific failure, notice-wide failure, mixed success/failure와 legacy null identity를 검증한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*BidNoticeResultPagePreparationServiceTest' --tests '*BidNoticeResultPersistenceCommandMapperTest' --tests '*BidNoticeResultPageEvidencePersistenceAdapterTest' --tests '*BidNoticeResultCollectionFactsReaderTest'
.agents/bin/gradle-safe migrationTest --tests '*BidNoticeResultMigrationTest'
```

### `mat132-step3-classification-states-and-result-history`

- result output port/read model을 전체 회차와 분류별 facts 계약으로 확장한다.
- 분류 전용 display policy와 catalog/state/result 불변식 검증을 추가한다.
- persistence의 latest-only 조건을 제거하고 승인된 class/round 정렬을 적용한다.
- response에 정확한 `classificationStates`와 요청 scope의 모든 results를 제공한다.
- 공사 NOTICE, 0/1/다중 분류, 선택 query, 결과 있음/미공개/처리/실패/혼합 상태를 고정한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*BidNoticeResultDisplayPolicyTest' --tests '*BidNoticeResultPublicQueryServiceTest' --tests '*BidNoticeResultPublicQueryPersistenceAdapterTest' --tests '*BidNoticeResultQueryControllerTest'
```

### `mat132-step4-exact-result-participants`

- 참가업체 ownership을 latest 집합이 아니라 active notice가 소유한 exact active result로 검증한다.
- 최신·과거 회차의 동일 page 계약과 다른 notice/없는/deleted result 404를 고정한다.
- MAT-126 fixture와 상세 context/result/participant JSON의 field·enum·nullability를 최종 대조한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*BidNoticeResultPublicQueryServiceTest' --tests '*BidNoticeResultPublicQueryPersistenceAdapterTest' --tests '*BidNoticeResultQueryControllerTest'
```

모든 step 이후 implementation self-audit에서 승인 계약과 production diff를 PASS/FAIL/N/A 근거로 대조한다. 미해결 FAIL이 있으면 test workflow로 넘기지 않는다.

## 10. 허용 파일 (`allowed_files`)

- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V75__bid_result_failure_classification_identity.sql`
- 공고 상세의 controller/request-query/application result/service/response/mapper 파일
- `application/service/bid/classification/**` 중 context 투영에 필요한 파일
- `application/{port,service}/**/bidresult/**` 중 public query, display policy, failure evidence 파일
- `adapter/out/persistence/bidresult/**` 중 public query, facts reader, failure evidence 파일
- 위 production 변경과 직접 대응하는 `mate-api/src/test/**`의 focused test 파일
- migration/generated jOOQ 검증에 필요한 build configuration 또는 test fixture는 실제 compile 필요성이 증명될 때만 상세 전략 승인 후 허용한다.

## 11. 위험 검산 (`risk_checks`)

- 분류 `1/2/10`과 회차 `001/002/010`의 숫자 의미 정렬이 문자열 사전식 정렬로 회귀하지 않는다.
- 같은 분류의 여러 회차를 중복 분류 오류로 오판하지 않는다.
- 결과 없는 catalog 분류도 state row에서 누락되지 않는다.
- 한 분류의 item/result failure가 형제 분류로 전파되지 않는다.
- notice-wide failure만 실제 scope에 따라 여러 분류에 적용된다.
- `NOT_PUBLISHED`가 미요청·처리 중·실패와 섞이지 않는다.
- stale 과거 result가 current 실패 때문에 사라지지 않고 `RESULTS_AVAILABLE + stale/failed state`로 설명된다.
- selected query는 state와 results를 같은 한 분류로 제한한다.
- 공사 상세/result 의미와 기존 base-amount/purchase-item endpoint가 회귀하지 않는다.
- 과거 참가업체 조회가 다른 notice result를 노출하지 않는다.
- nullable migration이 기존 데이터와 구 application에 호환된다.
- 분류별 facts/result/first-place/recheck 조회에 행별 N+1이 없다.
- MAT-126 fixture와 JSON field, enum, nullability, 정렬이 일치한다.

## 12. 완료 조건 (`done_when`)

- 공사와 물품·용역 0/1/다중 분류 상세 context가 승인 계약을 만족한다.
- 잘못된/미소유 분류가 fallback 없이 400/404로 실패한다.
- 전체 결과 응답에 catalog의 모든 classification state와 모든 active 회차가 안정 정렬로 제공된다.
- 선택 결과 응답에는 정확히 한 state와 해당 분류의 모든 회차만 제공된다.
- 결과 있음, 정상 확인 후 미공개, 미요청/대기/처리, class-specific failure, notice-wide failure와 mixed 상태가 구분된다.
- 한 분류 실패가 형제 분류 상태에 전파되지 않는다.
- 최신과 과거 active `bidResultId` 참가업체를 조회하고 cross-notice/없는 result를 404로 차단한다.
- 기존 top-level 결과 필드, page envelope와 변경하지 않는 endpoint가 회귀하지 않는다.
- focused validation, implementation self-audit, test workflow matrix가 통과한다.
- inspect에서 아래 full QC와 final diff 검사가 통과한다.

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe ktlintCheck
```

## 13. 제외 범위 (`non_goals`)

- mate-admin, mate-frontend, mate-pipelines 코드 수정
- Admin의 `[N분류]` formatter, URL/returnTo, modal과 회차 선택 UI
- canonical 분류 catalog 재설계 또는 새 분류 master table
- 기존 base-amount/purchase-item section API 재설계
- 공개 목록·관리자 목록 pagination/행 계약 변경
- 과거 raw failure JSON 추론 backfill
- cursor pagination, 새 endpoint version 또는 GraphQL
- 결과 수집 operation 자체의 source 호출·retry 정책 변경
- commit, push, PR 생성

## 14. rollback·Wiki Update Check

- API 변경은 additive이고 migration column은 nullable이므로 Backend application rollback이 가능하다.
- rollback 시 새 column은 유지하고, destructive down migration은 실행하지 않는다.
- MAT-126 Admin은 Backend 계약을 필요로 하므로 배포 순서는 Backend 후 Admin 또는 같은 release다.
- canonical classification/result identity와 per-class state 규칙은 반복 사용될 장기 계약이므로 구현 완료 후 `../mate-docs`의 관련 공고 상세 문서에 반영할지 Wiki Update Check에서 결정한다.
