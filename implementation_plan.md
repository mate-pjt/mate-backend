# 공고 면허제한 수집 대상 조회 API 설계안

status: approved
active_track: MAT-24-bid-notice-license-limit-collection-targets
linear_issue: MAT-24
parent_issue: MAT-16
repo: mate-backend
phase: ready-for-implement

## 0. 이번 Track의 목적

이번 track의 목표는 Airflow가 공고별 면허제한 API를 호출할 수 있도록, backend가 "면허제한 수집 대상 공고 목록"을 제공하는 internal API를 만드는 것이다.

이미 완료된 MAT-9는 다음 역할을 한다.

```text
Airflow가 면허제한 원문 JSON을 backend에 보냄
-> backend가 원본 저장
-> backend가 제한그룹/요구조건/허용업종 정규화
-> backend가 bid_notice_industries 검색 색인 생성
```

하지만 Airflow가 이 ingest API를 호출하려면 먼저 알아야 할 것이 있다.

```text
"어떤 공고의 면허제한을 호출해야 하지?"
```

이번 track은 이 질문에 답하는 backend API를 만든다.

## 1. 전체 흐름

최종 운영 흐름은 다음과 같다.

```text
1. Airflow가 공고 목록을 수집한다.
2. backend가 bid_notices를 저장/정규화한다.
3. Airflow가 backend에 면허제한 수집 대상 공고를 요청한다.
4. backend가 아직 면허제한 수집이 필요한 공고 목록을 반환한다.
5. Airflow가 각 공고의 bidNtceNo + bidNtceOrd로 나라장터 면허제한 API를 호출한다.
6. Airflow가 응답 원문을 MAT-9 ingest API로 보낸다.
7. backend가 원본 저장/정규화/검색 색인 생성을 수행한다.
```

이번 track은 3~4번만 다룬다.

## 2. 이번 Track에서 하는 것

- 면허제한 수집 대상 조회 internal API 추가
- `bid_notices`와 면허제한 수집/정규화 상태를 기준으로 대상 공고를 고른다.
- recent/backfill 양쪽에서 쓸 수 있는 query parameter를 설계한다.
- Airflow가 바로 나라장터 API를 호출할 수 있도록 `bidNtceNo`, `bidNtceOrd`, `businessType`을 반환한다.
- 이미 면허제한 수집이 완료된 공고는 기본적으로 제외한다.
- 실패/부분 실패 공고를 재수집 대상으로 포함할 수 있는 옵션을 둔다.

## 3. 이번 Track에서 하지 않는 것

- 나라장터 면허제한 API를 직접 호출하지 않는다. 그 역할은 Airflow다.
- 면허제한 원문 ingest/정규화 로직을 수정하지 않는다. 그 역할은 MAT-9에서 처리했다.
- 참가가능지역/기초금액 수집 대상 API는 만들지 않는다.
- 공고 목록 공개 API를 수정하지 않는다.
- 사용자 추천 API를 만들지 않는다.
- API quota 계산이나 Airflow throttling은 pipelines track에서 다룬다.

## 4. API 설계

### 4.1 Endpoint

```http
GET /internal/v1/nara/bid-notices/license-limit-collection-targets
```

이 API는 public 사용자 API가 아니라 Airflow가 호출하는 internal API다.

### 4.2 Query Parameters

| parameter | 필수 | 기본값 | 설명 |
|---|---:|---|---|
| `mode` | no | `RECENT` | 대상 선정 모드. `RECENT`, `BACKFILL`, `RETRY_FAILED` |
| `businessType` | no | `공사` | 공사/용역/물품 등 업무구분 필터 |
| `fromBidNoticeDate` | no | null | 공고일 시작일 |
| `toBidNoticeDate` | no | null | 공고일 종료일 |
| `onlyOpen` | no | `true` for RECENT | 마감 전 공고만 볼지 여부 |
| `includeFailed` | no | `false` | 실패/부분 실패 이력을 재수집 대상으로 포함할지 |
| `limit` | no | `100` | 반환 개수 |

초기 구현에서는 모든 파라미터를 완벽하게 지원하지 않아도 된다.

하지만 다음 세 가지는 1차에 필요하다.

```text
mode
businessType
limit
```

### 4.3 Response

```json
{
  "isSuccess": true,
  "data": {
    "items": [
      {
        "bidNoticeId": 1,
        "bidNtceNo": "R25BK00937461",
        "bidNtceOrd": "000",
        "businessType": "공사",
        "bidNoticeName": "문성고등학교 비탈면공사 수의계약 안내공고",
        "bidNoticeDate": "2025-07-01T10:00:00+09:00",
        "bidCloseDate": "2025-07-10T10:00:00+09:00",
        "collectionReason": "LICENSE_LIMIT_NOT_COLLECTED"
      }
    ],
    "totalCandidateCount": 1280,
    "returnedCount": 100
  }
}
```

`totalCandidateCount`는 1차 구현에서 비용이 크면 생략할 수 있다. 다만 운영자가 backlog 규모를 이해하는 데 유용하므로 가능하면 포함한다.

## 5. 대상 선정 정책

### 5.1 기본 원칙

면허제한 수집 대상은 `bid_notices` 기준으로 고른다.

```text
bid_notices에 저장된 공고
AND bidNtceNo/bidNtceOrd가 있는 공고
AND 면허제한 수집이 아직 완료되지 않은 공고
```

공고명으로 조회하지 않는다. 나라장터 면허제한 API는 `bidNtceNo + bidNtceOrd`로 호출한다.

### 5.2 이미 수집된 공고 제외

기본적으로 다음 공고는 제외한다.

```text
해당 bid_notice_id에 대해
bid_notice_license_limit_source_payloads가 PROCESSED
또는 bid_notice_license_limit_groups / requirements가 존재하는 공고
```

구현에서는 기존 MAT-9 스키마를 보고 더 안정적인 기준을 선택한다.

추천 기준:

```text
bid_notice_license_limit_groups에 active row가 존재하면 수집 완료로 본다.
```

단, 면허제한 API가 정상 응답했지만 items가 0건인 공고도 "조회 완료"로 남길 수 있어야 한다. 이 경우 groups가 없을 수 있으므로 source payload 상태도 함께 봐야 한다.

이를 위해 면허제한 source payload에 `raw_bid_ntce_no`, `raw_bid_ntce_ord` 컬럼을 추가한다. `request_params` JSON은 원본 파라미터 보존용이고, 수집 완료 여부 판단은 전용 컬럼을 기준으로 한다.

따라서 정확한 완료 기준은 다음이 좋다.

```text
같은 bidNtceNo + bidNtceOrd의 source payload가 PROCESSED이고 failed_item_count = 0
OR
license limit group/requirement가 존재
```

### 5.3 RECENT 모드

RECENT는 운영 배치에서 최근 공고를 보강할 때 쓴다.

추천 정렬:

```text
마감 전 공고 우선
마감일 빠른 순
공고일 최신순
id 오름차순
```

기본 조건:

```text
businessType = 공사
bidCloseDate >= now
면허제한 미수집
limit = 100
```

### 5.4 BACKFILL 모드

BACKFILL은 과거 공고를 점진 보강할 때 쓴다.

추천 정렬:

```text
공고일 최신순
id 오름차순
```

기간 파라미터가 있으면 해당 기간 안에서만 고른다.

```http
GET /internal/v1/nara/bid-notices/license-limit-collection-targets
    ?mode=BACKFILL
    &fromBidNoticeDate=2025-01-01
    &toBidNoticeDate=2025-01-31
    &limit=500
```

### 5.5 RETRY_FAILED 모드

RETRY_FAILED는 실패/부분 실패한 면허제한 수집을 다시 시도할 때 쓴다.

대상:

```text
source payload status = FAILED
또는 PARTIALLY_PROCESSED
또는 failure row가 OPEN 상태인 공고
```

1차 구현에서 이 기준이 복잡하면 `includeFailed=true` 정도로만 열어도 된다.

## 6. Application 설계

새 use case를 둔다.

```kotlin
interface BidNoticeLicenseLimitCollectionTargetUseCase {
    fun getTargets(query: BidNoticeLicenseLimitCollectionTargetQuery): BidNoticeLicenseLimitCollectionTargetResult
}
```

query:

```kotlin
data class BidNoticeLicenseLimitCollectionTargetQuery(
    val mode: CollectionTargetMode,
    val businessType: String?,
    val fromBidNoticeDate: LocalDate?,
    val toBidNoticeDate: LocalDate?,
    val onlyOpen: Boolean?,
    val includeFailed: Boolean,
    val limit: Int,
)
```

mode enum:

```kotlin
enum class CollectionTargetMode {
    RECENT,
    BACKFILL,
    RETRY_FAILED,
}
```

result:

```kotlin
data class BidNoticeLicenseLimitCollectionTargetResult(
    val items: List<BidNoticeLicenseLimitCollectionTargetItem>,
    val totalCandidateCount: Long?,
)
```

## 7. Persistence 설계

Port:

```kotlin
interface BidNoticeLicenseLimitCollectionTargetPort {
    fun findTargets(query: BidNoticeLicenseLimitCollectionTargetQuery): BidNoticeLicenseLimitCollectionTargetResult
}
```

jOOQ query는 다음 기준을 만족해야 한다.

- `bid_notices.deleted_at IS NULL`
- `bid_ntce_no`, `bid_ntce_ord`가 비어 있지 않음
- 업무구분 필터 적용
- 기간 필터 적용
- limit 적용
- 이미 수집 완료된 공고 제외
- 실패 재시도 옵션 반영

성능을 위해 처음부터 복잡한 exact count에 집착하지 않는다.

1차에서는:

```text
items만 정확히 반환
totalCandidateCount는 null 허용
```

## 8. Controller 설계

패키지는 기존 bid internal API 구조를 따른다.

추천 controller:

```text
adapter/input/web/bid/BidNoticeLicenseLimitCollectionTargetController.kt
```

추천 request/response:

```text
adapter/input/web/bid/request/BidNoticeLicenseLimitCollectionTargetRequest.kt
adapter/input/web/bid/response/BidNoticeLicenseLimitCollectionTargetResponse.kt
```

Controller는 `CommonResponse`로 감싼다.

## 9. Validation 정책

초기 validation:

- `mode`는 `RECENT`, `BACKFILL`, `RETRY_FAILED`만 허용
- `limit`은 1~1000 사이
- `fromBidNoticeDate`가 `toBidNoticeDate`보다 늦으면 400
- `businessType`은 blank면 null처럼 처리

기본값:

```text
mode = RECENT
businessType = 공사
limit = 100
includeFailed = false
```

## 10. 구현 Slice 권장

### Slice 1. Application 계약과 controller DTO

- mode enum
- query/result
- use case interface
- request/response DTO
- controller skeleton

검증:

- request default/validation 테스트

### Slice 2. jOOQ target query

- target port 추가
- persistence adapter 구현
- 미수집 공고 필터
- RECENT/BACKFILL 기본 정렬

검증:

- 면허제한 미수집 공고만 반환
- 이미 처리된 공고 제외
- limit 적용

### Slice 3. Use case 연결과 통합 테스트

- service 구현
- controller 연결
- internal endpoint 테스트

검증:

- `GET /internal/v1/nara/bid-notices/license-limit-collection-targets`
- 기본값으로 공사/RECENT/limit 100 반환
- BACKFILL 기간 조회

## 11. 구현자가 먼저 확인할 파일

```text
mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/BidNoticeLicenseLimitSourcePayloadController.kt
mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeLicenseLimitSourcePayloadPersistenceAdapter.kt
mate-api/src/main/resources/db/migration/V8__bid_notice_license_limits.sql
mate-docs/docs/domain/bid-notice-license-limit.md
```

## 12. 설계상 확정

- Airflow는 공고명으로 면허제한 API를 호출하지 않는다.
- Airflow는 backend가 준 `bidNtceNo + bidNtceOrd`로 나라장터 면허제한 API를 호출한다.
- backend가 수집 대상 선정의 source of truth다.
- 수집 완료 여부도 backend가 판단한다.
- 과거 backfill도 저장된 `bid_notices` 기준으로 대상 공고를 뽑는다.
- API 호출량 제어와 throttling은 pipelines가 담당하되, 대상 우선순위는 backend query가 제공한다.

## 13. 남은 질문

구현 전에 Linear issue key를 확정해야 한다.

추천 issue:

```text
backend: 면허제한 수집 대상 조회 internal API
```

이 issue는 MAT-16 또는 면허제한 수집 parent의 child issue로 두는 것이 좋다.
