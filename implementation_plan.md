# MAT-89 사용자 공고 목록·상세 조회 계약 완성

```yaml
status: approved
readiness: ready
active_track: MAT-89-public-bid-query-contract
linear_issue: MAT-89
repo: mate-backend
workflow: design
phase: approved
owner: design
baseline: origin/main@a3b1003
database_migration: required
```

## 1. 목표

실제로 수집한 공사·물품·용역 공고를 기준으로 사용자 목록과 상세 API를 완성한다.

- 원문에 존재하지만 저장되지 않는 공고일시, 참가자격등록 마감일시, 계약방법, 낙찰자 결정방법을 검증해 저장한다.
- 목록에서 업무구분, 공고상태, 진행상태, 지역, 업종, 계약방법, 금액, 기간을 필터링한다.
- 기획 화면에 필요한 공고일, 계약방법, 대표 업종, 진행상태, 최소 개찰결과 요약을 제공한다.
- 상세의 기본정보, 금액, 입찰조건, 기관, 일정을 실제 저장 값과 일치시킨다.
- 지원하지 않는 query parameter를 조용히 무시하지 않고 C001로 거부한다.

## 2. 실제 데이터와 기존 구조

- 현재 활성 공고 93건 모두 `bidNtceDt`, 90건이 `bidQlfctRgstDt`를 제공한다.
- 계약방법은 `일반경쟁`, `제한경쟁`, `수의계약` 세 값으로 관찰됐으며 기존 `ContractMethod`와 정확히 대응한다.
- `sucsfbidMthdNm`은 자유 문자열이며 기존 `successful_bid_method VARCHAR(100)`에 저장할 수 있다.
- 참가가능지역은 이미 정규화 테이블에 저장된다.
- 업종 마스터가 아직 비어 있는 로컬 데이터에서도 면허제한 정규화 결과의 `parsed_license_code/name`은 존재한다.
- 첨부파일, 구매품목, 개찰·낙찰 상세는 이미 독립 section API를 갖는다.

## 3. 비목표

- 추천 탭과 개인화 순위
- 첨부파일·구매품목·개찰결과를 기본 상세 응답에 합치는 작업
- 업종·지역 마스터 수집 흐름 변경
- 기존 원문 JSON 역산 backfill
- frontend 화면 구현

## 4. 데이터 계약

### 4.1 V43

`bid_notices`에 다음 nullable 컬럼을 추가한다.

- `notice_published_at TIMESTAMPTZ`
- `bid_qualification_registration_deadline_at TIMESTAMPTZ`

기존 `contract_method`, `successful_bid_method`는 재사용한다. 기존 행은 시각을 추정하지 않고 null로 보존하며, 신규·재수집 원문부터 정상 값을 저장한다.

활성 목록의 공고일 정렬과 필터에 필요한 partial index를 추가한다.

### 4.2 원문 정규화

별도의 순수 normalizer가 다음 값을 검증한다.

- `bidNtceNm`: 필수, blank 불가, DB 길이 이내
- `bidNtceDt`: 필수, `yyyy-MM-dd HH:mm:ss`
- `bidQlfctRgstDt`: 선택, 값이 있으면 같은 형식
- `cntrctCnclsMthdNm`: 필수, `ContractMethod.description`과 정확히 일치
- `sucsfbidMthdNm`: 선택, blank는 null, 100자 이하

검증된 값은 `NaraBidNoticeListParsedItem`에 담아 mapper로 전달한다. 저장 mapper가 원문 JSON을 다시 읽어 조용히 null로 바꾸지 않는다. 개별 item 계약 위반은 기존 실패 행으로 격리하고 나머지 공고는 계속 처리한다.

## 5. 공개 목록 API

```http
GET /api/v1/bid-notices
```

### 5.1 Query

- `keyword`
- `bidTypes`
- `statuses`
- `progressStates`
- `regionCodes`
- `industryCodes`
- `contractMethods`
- `noticePublishedFrom`, `noticePublishedTo`
- `bidCloseFrom`, `bidCloseTo`
- `estimatedPriceMin`, `estimatedPriceMax`
- `page`, `size`, `sort`

복수 값은 반복 query parameter 또는 Spring의 표준 collection binding으로 받는다. 코드 목록은 blank·허용 길이 초과를 거부하고, 금액과 날짜 범위는 최솟값이 최댓값보다 클 수 없다.

지원 정렬은 다음으로 제한한다.

- `bidCloseAt,asc`
- `noticePublishedAt,desc`
- `estimatedPrice,asc`
- `estimatedPrice,desc`

명시하지 않은 query parameter는 Web 경계의 전용 allowlist validator가 C001로 거부한다. Controller는 request 변환과 validator/use case 호출만 담당한다.

### 5.2 진행상태

진행상태는 DB에 중복 저장하지 않고 조회 시점에 계산한다.

- `CANCELLED`: 공고상태가 취소
- `RESULT_AVAILABLE`: 활성 개찰결과가 `OPENED`, `AWARD_PENDING`, `AWARDED`, `UNSUCCESSFUL`, `REBID` 중 하나
- `UPCOMING`: 입찰 시작일시가 조회 시점보다 늦음
- `OPEN`: 투찰 마감일시가 없거나 조회 시점보다 늦음
- `CLOSED`: 위 상태가 아니고 투찰 마감이 지남

하나의 `requestedAt`을 주입된 `Clock`에서 생성해 count, page row, 응답 계산이 같은 시점을 사용한다.

### 5.3 지역·업종 필터

- 지역은 활성 `bid_notice_participation_regions.region_id -> regions.code`로 필터링한다.
- 업종은 기존 업종 필터 API가 내려주는 나라장터 `industry code`를 받는다.
- 매핑된 업종은 활성 `bid_notice_industries -> industries.code`로, 아직 매핑되지 않은 업종은 면허제한 정규화 결과의 parsed code로 필터링한다.
- 목록과 상세의 업종 표시는 현재 공고의 면허제한 정규화 결과를 distinct 처리해 사용한다. 마스터 매핑이 있으면 마스터 code/name을, 없으면 parsed code/name을 사용한다.

### 5.4 목록 응답 확장

기존 페이지 계약을 유지하며 각 item에 다음을 추가한다.

- `noticePublishedAt`
- `bidQualificationRegistrationDeadlineAt`
- `progressState`
- `contractMethod`
- `representativeIndustry`, `industryCount`
- `resultSummary`

`resultSummary`는 활성 결과를 개찰일시와 ID 기준으로 정렬한 최신 한 건의 `bidResultId`, `status`, 낙찰자명, 낙찰금액, 낙찰률, 참가자 수만 제공한다. 전체 순위와 결과 상세는 기존 section API에서 조회한다.

## 6. 공개 상세 API

```http
GET /api/v1/bid-notices/{bidNoticeId}
```

기존 section 구조를 유지하며 다음을 보강한다.

- `schedule.noticePublishedAt`
- `schedule.bidQualificationRegistrationDeadlineAt`
- `eligibility.industries[]`: code, name, master mapping 여부
- 실제 저장된 `contractMethod`, `successfulBidMethod`

첨부파일, 구매품목, 개찰·낙찰 결과는 상세 응답에 포함하지 않고 기존 독립 API를 유지한다.

## 7. Persistence와 transaction

- 원문 정규화는 기존처럼 DB transaction 밖에서 수행한다.
- 신규 표시 필드는 기존 Job token을 잠그는 finalizer `REQUIRES_NEW` transaction에서 공고 본문과 같이 조건부 upsert한다.
- 목록·상세는 기존 read-only transaction을 유지하고, 공고 page row 조회 후 해당 page ID만 대상으로 지역·업종·결과 요약을 batch 조회한다.
- count query에서 조인 중복으로 공고 건수가 부풀지 않도록 지역·업종·결과 필터는 `EXISTS` 조건을 사용한다.

## 8. 오류와 경계값

- 원문 표시 필드 누락·타입·형식·허용값 위반: item failure, 나머지 item 계속
- 알 수 없는 enum, sort, query parameter: C001
- 음수 금액, 뒤집힌 금액·날짜 범위, 비정상적으로 큰 collection 필터: C001
- 없거나 soft-delete된 상세 공고: 404
- DB에 저장된 enum·집계·소유 관계 모순: C006
- 상세 0건 업종·지역·결과: 정상 null/빈 목록

## 9. 구현 Slice

### Slice 1: `mat-89-source-display-contract`

V43, 원문 표시 필드 정규화, 공고 조건부 upsert, 목록·상세 표시 필드와 업종 read model을 한 번에 연결한다.

### Slice 2: `mat-89-public-query-filters`

목록 query 입력 계약, 엄격한 parameter allowlist, `EXISTS` 필터, 진행상태, 정렬, 결과 요약을 하나의 수직 흐름으로 완성한다.

두 Slice는 각각 compile과 Spring Context를 통과하는 실행 가능한 단위로 유지한다.

## 10. 구현 검증

- Flyway V1..V43과 jOOQ 생성 모델 정합성
- Kotlin production/test compile, Spring Context, 관련 기존 회귀, 전체 테스트와 JaCoCo
- 실제 수집 원문 재처리 후 93건의 표시 필드 채움 여부
- 로컬 HTTP로 목록 필터·정렬·페이지·상세·독립 section API 조합 확인
- 원문 JSON·Job·내부 URL이 공개 응답과 로그에 노출되지 않는지 확인
- ktlint, `git diff --check`, workflow check
