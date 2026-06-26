# 공고 목록/상세 조회 API 설계안

status: approved
active_track: bid-notice-query-api

## 0. 목적

이번 track의 목표는 이미 적재된 `bid_notices` 데이터를 사용자 화면에서 조회할 수 있게 만드는 것이다.

현재 Mate는 나라장터 목록 payload를 수집하고, backend에서 원본 JSON을 저장한 뒤, 공고 단위로 `bid_notices`에 정규화하는 1차 적재 흐름을 갖췄다.

다음 제품 단계는 사용자가 이 데이터를 실제로 보는 것이다.

```text
나라장터 수집
-> Source Payload 저장
-> bid_notices 적재
-> 공고 목록 API
-> 공고 상세 API
```

이 track은 추천, 업종/면허 필터, 참가가능지역 필터, 첨부파일 원문 미리보기, AI 자격조건 파싱까지 한 번에 만들지 않는다.

1차에서는 "적재된 공고 기본 정보를 목록과 상세 화면에 안정적으로 내려주는 것"에 집중한다.

## 1. 사용자 화면 기준

### 1.1 공고 목록

공고 목록은 사용자가 여러 공고를 훑어보는 탐색 화면이다.

목록 API는 상세 화면에 필요한 모든 값을 내려주지 않는다. 목록 카드나 행에서 필요한 최소 정보를 빠르게 내려준다.

예상 화면 정보:

- 공고 id
- 공고번호
- 공고차수
- 공고명
- 공고기관
- 수요기관
- 입찰 시작일
- 투찰 마감일
- 개찰일시
- 추정가격 또는 배정예산
- 낙찰하한율
- 공고 상태

### 1.2 공고 상세

공고 상세는 목록에서 공고 하나를 클릭했을 때 들어가는 판단 화면이다.

사용자가 준 기획 이미지를 기준으로 상세 화면은 다음 섹션으로 나뉜다.

```text
1. 공고 헤더
2. 입찰금액 요약
3. 발주기관 정보
4. 참여자격
5. 일시정보
6. 제재/특기사항
7. 첨부파일
8. 공고원문
9. 오른쪽 CTA
```

하지만 1차 backend API는 현재 `bid_notices`에 적재된 값으로 채울 수 있는 섹션만 제공한다.

## 2. 명시적 비범위

이번 track에서 하지 않는다.

- 정정공고 제외 필터
- 업종/면허 필터
- 참가가능지역 필터
- 회사 프로필 기반 추천
- 첨부파일 다운로드
- 첨부파일 목록/원문 미리보기
- AI 자격조건 파싱
- 메이트 찾기 CTA 동작
- 관심공고/알림/공유 기능
- 관리자용 원본 payload 조회

정정공고는 원본 추적과 공고 차수 이해에는 중요하지만, 1차 목록/상세 API의 사용자 필터로 제공하지 않는다.

## 3. API 목록

### 3.1 공고 목록 조회

```http
GET /api/v1/bid-notices
```

Query parameters:

| 이름 | 타입 | 필수 | 설명 |
|---|---|---|---|
| `keyword` | string | N | 공고명, 공고기관, 수요기관 부분 검색 |
| `bidCloseFrom` | date | N | 투찰 마감일 시작일. KST 날짜 기준 |
| `bidCloseTo` | date | N | 투찰 마감일 종료일. KST 날짜 기준 |
| `page` | int | N | 0-based page. 기본 0 |
| `size` | int | N | page size. 기본 20, 최대 100 |
| `sort` | string | N | 1차는 `bidCloseAt,asc` 기본 |

1차 기본 정렬:

```text
bid_end_date ASC NULLS LAST
id DESC
```

마감일이 가까운 공고를 먼저 보여주기 위한 기본값이다. 같은 마감일이면 최근 저장된 공고가 뒤섞이지 않도록 id를 보조 정렬로 사용한다.

### 3.2 공고 상세 조회

```http
GET /api/v1/bid-notices/{id}
```

Path variable:

| 이름 | 타입 | 설명 |
|---|---|---|
| `id` | long | backend 내부 공고 PK |

1차에서는 내부 `id` 기반 상세 조회만 제공한다.

추후 원본키 기반 공유 URL이 필요하면 아래 API를 별도 추가할 수 있다.

```http
GET /api/v1/bid-notices/by-nara-key?bidNtceNo=...&bidNtceOrd=...
```

## 4. 목록 응답 구조

응답은 기존 프로젝트의 `CommonResponse<T>` 정책을 따른다.

목록 payload 후보:

```json
{
  "items": [
    {
      "id": 123,
      "bidNtceNo": "R25BK01252718",
      "bidNtceOrd": "00",
      "noticeName": "대전보건대학교 혁신지원사업 학과 환경개선공사",
      "bidType": "CONSTRUCTION",
      "status": "OPEN",
      "noticeAgencyName": "대전보건대학교",
      "demandAgencyName": "대전보건대학교",
      "bidBeginAt": "2026-06-25T10:00:00+09:00",
      "bidCloseAt": "2026-07-01T10:00:00+09:00",
      "openAt": "2026-07-01T11:00:00+09:00",
      "budgetAmount": 83100000,
      "estimatedPrice": 80900909,
      "basePrice": null,
      "lowerBoundRate": 87.745
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 132,
  "totalPages": 7,
  "hasNext": true
}
```

목록 응답에는 상세 화면의 모든 섹션을 넣지 않는다.

## 5. 상세 응답 구조

상세 응답은 화면 섹션 구조를 반영한다.

```json
{
  "id": 123,
  "sourceKey": {
    "bidNtceNo": "R25BK01252718",
    "bidNtceOrd": "00"
  },
  "header": {
    "noticeName": "대전보건대학교 혁신지원사업 학과 환경개선공사",
    "bidType": "CONSTRUCTION",
    "status": "OPEN",
    "noticeUrl": "https://..."
  },
  "amount": {
    "budgetAmount": 83100000,
    "estimatedPrice": 80900909,
    "basePrice": null,
    "lowerBoundRate": 87.745,
    "pureConstructionCost": 10355375,
    "hasAValue": false
  },
  "agencies": {
    "noticeAgencyName": "대전보건대학교",
    "demandAgencyName": "대전보건대학교",
    "orderingRegionName": null
  },
  "eligibility": {
    "isLocalRestricted": false,
    "isIndustryRestricted": false,
    "isSiteExplanationRequired": false,
    "isJointVentureMandatory": false,
    "isPqRequired": false,
    "isPerformanceRecordRequired": false,
    "isCrossMarketAllowed": false,
    "isDetailedBid": false,
    "bidMethod": null,
    "contractMethod": null,
    "successfulBidMethod": null,
    "jointVentureMethod": null,
    "industries": [],
    "participationRegions": []
  },
  "schedule": {
    "bidBeginAt": "2026-06-25T10:00:00+09:00",
    "bidCloseAt": "2026-07-01T10:00:00+09:00",
    "openAt": "2026-07-01T11:00:00+09:00"
  },
  "attachments": [],
  "originalNotice": {
    "available": false,
    "noticeUrl": "https://..."
  }
}
```

### 5.1 1차에서 실제로 채우는 섹션

현재 `bid_notices` 테이블만으로 안정적으로 채울 수 있는 섹션:

- `sourceKey`
- `header`
- `amount`
- `agencies`
- `eligibility`의 boolean/method 요약 필드
- `schedule`
- `originalNotice.noticeUrl`

### 5.2 1차에서 비워두는 섹션

후속 수집 전에는 빈 배열 또는 `available=false`로 둔다.

- `eligibility.industries`
- `eligibility.participationRegions`
- `attachments`
- `originalNotice`의 본문 미리보기

프론트는 빈 섹션을 숨기거나 "아직 수집 전" 상태로 처리할 수 있다.

## 6. DB와 조회 모델

1차 조회는 `bid_notices` 중심이다.

사용할 컬럼:

| DB 컬럼 | 목록 | 상세 | 설명 |
|---|---|---|---|
| `id` | Y | Y | 내부 식별자 |
| `bid_ntce_no` | Y | Y | 나라장터 공고번호 |
| `bid_ntce_ord` | Y | Y | 공고 차수 |
| `notice_name` | Y | Y | 공고명 |
| `bid_type` | Y | Y | 업무 구분 |
| `status` | Y | Y | 공고 상태 |
| `bid_begin_date` | Y | Y | 입찰 시작 |
| `bid_end_date` | Y | Y | 투찰 마감 |
| `open_date` | Y | Y | 개찰일시 |
| `order_agency_name` | Y | Y | 공고기관명 |
| `demand_agency_name` | Y | Y | 수요기관명 |
| `ordering_region_name` | N | Y | 발주/기관 지역 후보 |
| `budget_amount` | Y | Y | 배정예산 |
| `estimated_price` | Y | Y | 추정가격 |
| `base_price` | N | Y | 기초금액 |
| `contract_method` | N | Y | 계약방법 |
| `successful_bid_method` | N | Y | 낙찰자 결정 방식 |
| `lower_bound_rate` | Y | Y | 낙찰하한율 |
| `has_a_value` | N | Y | A값 존재 여부 |
| `pure_construction_cost` | N | Y | 순공사원가 |
| `is_*` 자격 boolean | N | Y | 자격조건 요약 |
| `bid_method` | N | Y | 입찰 방식 |
| `joint_venture_method` | N | Y | 공동수급 방식 |
| `notice_url` | N | Y | 원문 URL |

## 7. Backend 구조

jOOQ-only 전환 방향을 유지한다.

추천 패키지:

```text
adapter/input/web/bid/
  BidNoticeQueryController.kt
  response/
    BidNoticeListResponse.kt
    BidNoticeSummaryResponse.kt
    BidNoticeDetailResponse.kt

application/port/input/bid/notice/
  BidNoticeQueryUseCase.kt
  BidNoticeListQuery.kt
  BidNoticeDetailQuery.kt

application/port/out/bid/notice/
  BidNoticeQueryPort.kt
  query/
    BidNoticePageQuery.kt
  result/
    BidNoticeSummaryReadModel.kt
    BidNoticeDetailReadModel.kt
    BidNoticePageResult.kt

application/service/bid/
  BidNoticeQueryService.kt

adapter/out/persistence/bid/
  BidNoticeQueryPersistenceAdapter.kt
```

Controller DTO는 외부 API 계약이다.

ReadModel은 repository/service 내부 조회 결과다.

jOOQ generated record는 persistence adapter 밖으로 노출하지 않는다.

## 8. Query 정책

### 8.1 Keyword

`keyword`는 1차에서 아래 필드에 부분 검색한다.

```text
notice_name
order_agency_name
demand_agency_name
bid_ntce_no
```

PostgreSQL `ILIKE` 또는 `lower(field) LIKE lower(:keyword)` 방식 중 프로젝트 jOOQ 스타일에 맞춘다.

1차는 단순 검색으로 충분하다. Full-text search나 trigram index는 데이터량과 검색 품질을 보고 후순위로 판단한다.

### 8.2 Date range

`bidCloseFrom`, `bidCloseTo`는 KST 날짜 입력이다.

서버 내부 조회 조건:

```text
bid_end_date >= bidCloseFrom 00:00:00 KST
bid_end_date <= bidCloseTo 23:59:59.999999 KST
```

DB 컬럼은 `TIMESTAMPTZ`이므로 repository에서 `OffsetDateTime` 또는 프로젝트 표준 시간 타입으로 변환한다.

### 8.3 Pagination

1차는 offset pagination을 사용한다.

```text
LIMIT size
OFFSET page * size
```

목록 화면이 커지고 성능 문제가 보이면 keyset pagination을 검토한다.

## 9. Error 정책

상세 조회에서 id가 없으면 404에 해당하는 도메인 예외를 반환한다.

목록 조회는 조건에 맞는 데이터가 없어도 200 + empty page를 반환한다.

잘못된 query parameter:

- `size`가 최대값 초과
- `page`가 음수
- `bidCloseFrom > bidCloseTo`
- 지원하지 않는 sort

위 경우는 400으로 처리한다.

## 10. 테스트 전략

필수 테스트:

- 목록 query parameter validation
- keyword 검색
- bid close date range 검색
- pagination metadata
- 기본 정렬
- 상세 조회 성공
- 상세 조회 404
- 상세 응답 섹션 mapping
- persistence adapter jOOQ query 조건
- Controller JSON 응답 shape

후순위 테스트:

- 대량 데이터 성능 테스트
- full-text search 실험
- attachment/industry/region join 확장 테스트

## 11. 구현 slice 제안

구현 agent는 이 설계안을 기준으로 작은 논리 slice로 진행한다.

### Slice 1. Query use case와 read model 뼈대

- input query/result/read model 정의
- service 인터페이스 흐름 구성
- 아직 controller와 persistence는 최소 형태

### Slice 2. 목록 조회 persistence

- jOOQ 목록 query 구현
- keyword/date/pagination/sort
- repository integration test

### Slice 3. 목록 API controller

- `GET /api/v1/bid-notices`
- request parameter validation
- response DTO mapping
- controller test

### Slice 4. 상세 조회 persistence/service

- id 기반 상세 조회
- 없는 id 처리
- section read model 구성
- service/persistence test

### Slice 5. 상세 API controller

- `GET /api/v1/bid-notices/{id}`
- 상세 section response mapping
- controller JSON test

### Slice 6. 문서와 E2E 확인

- API 예시 문서
- 로컬 DB 적재 데이터로 목록/상세 수동 확인
- 후속 track handoff 정리

## 12. 승인 후 첫 구현 지시

이 설계가 승인되면 backend implement workflow는 다음을 먼저 수행한다.

```text
1. tasks/implement.md track을 bid-notice-query-api로 전환
2. slice를 위 제안 기준으로 더 작게 확정
3. 각 slice마다 사용자가 직접 코드를 칠지, agent가 적용할지 확인
4. 테스트 workflow로 넘길 handoff를 slice마다 기록
```

## 13. 아직 열어둘 질문

- 목록 기본 정렬을 마감일 오름차순으로 확정할지
- `keyword` 검색 대상에 공고번호를 포함할지
- 상세 화면에서 비어 있는 섹션을 `null`, 빈 객체, 빈 배열 중 무엇으로 줄지
- 1차 API 문서화를 README에 둘지, Swagger/OpenAPI를 바로 붙일지
