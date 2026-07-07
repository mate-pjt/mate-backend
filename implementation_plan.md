# MAT-26 Collection Run과 면허제한 Window 정규화 설계안

status: approved
active_track: MAT-26-collection-run-license-window
linear_issue: MAT-26
parent_issue: MAT-25
repo: mate-backend
phase: ready-for-implement

## 0. 이번 Track의 목적

이번 track의 목표는 면허제한 수집을 "공고 1건씩 조회"하는 방식에서 "시간 범위(window) 단위로 수집하고, backend가 공고별 상태를 확정하는 방식"으로 바꾸는 것이다.

기존 구조는 다음 흐름이었다.

```text
Airflow가 backend에서 수집 대상 공고를 받음
-> 공고별 bidNtceNo + bidNtceOrd로 나라장터 면허제한 API 호출
-> backend에 원문 payload 저장
-> backend가 면허제한을 정규화
```

이 방식은 이해하기 쉽지만, 과거 공고를 많이 보강할 때 호출 수가 너무 커진다. 나라장터 면허제한 API는 기간 조건으로도 조회할 수 있으므로, 앞으로는 다음 흐름을 기본으로 한다.

```text
Airflow가 이번 수집 범위(window)를 정함
-> backend에 collection run 생성
-> Airflow가 공고 목록 API를 window로 호출하고 원문 저장
-> Airflow가 면허제한 API를 같은 window로 호출하고 원문 저장
-> Airflow가 면허제한 operation complete 호출
-> backend가 공고별 면허제한 상태를 확정
```

이번 track은 backend 쪽 기반만 만든다. Airflow DAG 변경은 MAT-27에서 진행한다.

## 1. 핵심 용어

### Collection Run

하나의 수집 실행 묶음이다.

예를 들어 Airflow가 2026-07-07 10:00부터 10:29까지의 나라장터 데이터를 수집했다면, 그 실행 전체가 하나의 collection run이다.

```text
collection run
  - windowStart: 2026-07-07 10:00
  - windowEnd:   2026-07-07 10:29
  - mode: INCREMENTAL
```

### Operation

collection run 안에서 실행되는 개별 원천 API 작업이다.

```text
BID_NOTICE_LIST       = 공고 목록 수집
LICENSE_LIMIT         = 면허제한 수집
PARTICIPATION_REGION  = 참가가능지역 수집
BASE_AMOUNT           = 기초금액 수집
```

MAT-26에서는 `BID_NOTICE_LIST`, `LICENSE_LIMIT` 중심으로 다룬다.

### 원문 JSON 저장 데이터

나라장터 API 응답 원문 JSON 한 페이지다.

예를 들어 면허제한 API가 3페이지를 반환하면 원문 JSON 저장 데이터도 3개 저장된다.

```text
page 1 -> 원문 JSON 저장 데이터 1
page 2 -> 원문 JSON 저장 데이터 2
page 3 -> 원문 JSON 저장 데이터 3
```

### Operation Complete

Airflow가 "이 operation은 끝까지 조회했다"고 backend에 알려주는 단계다.

```http
POST /internal/v1/nara/collection-runs/{runId}/operations/LICENSE_LIMIT/complete
```

원문 JSON 저장은 "원문 한 페이지를 받았다"는 뜻이고, complete는 "이 operation 전체를 끝까지 봤다"는 뜻이다.

## 2. 왜 Complete가 필요한가

면허제한 API에서 어떤 공고가 안 나왔을 때, backend는 혼자서는 이유를 알 수 없다.

```text
가능성 1. 아직 다음 페이지가 안 들어왔다.
가능성 2. Airflow가 중간에 실패했다.
가능성 3. 진짜 면허제한 row가 없는 공고다.
```

이 차이를 아는 쪽은 Airflow다. Airflow가 나라장터 API pagination을 끝까지 돌았기 때문이다.

그래서 Airflow가 complete를 호출하면 backend는 그때부터 다음 판단을 할 수 있다.

```text
이번 run에 들어온 공고: A, B, C, D
면허제한 API에서 나온 공고: A, C

complete 이후:
A -> LICENSE_LIMIT / HAS_ROWS
B -> LICENSE_LIMIT / NO_ROWS
C -> LICENSE_LIMIT / HAS_ROWS
D -> LICENSE_LIMIT / NO_ROWS
```

이번 결정은 면허제한에만 적용하지 않는다. 앞으로 모든 source API operation은 같은 흐름을 따른다.

```text
원문 JSON 저장 = 원문 페이지 저장
operation complete = 해당 원천 API 작업 완료 선언
```

이렇게 해야 공고 목록, 면허제한, 참가가능지역, 기초금액, 첨부파일 수집이 모두 같은 운영 모델로 추적된다.

## 3. 전체 흐름

```text
1. Airflow가 collection run 생성 요청
   POST /internal/v1/nara/collection-runs

2. Airflow가 나라장터 공고 목록 API를 window로 호출
   getBidPblancListInfoCnstwkPPSSrch

3. Airflow가 공고 목록 원문 JSON을 backend에 저장 요청
   POST /internal/v1/nara/bid-notices/source-payloads

4. backend가 공고 목록 원문 JSON을 정규화
   - bid_notices upsert
   - 이번 run에 포함된 공고를 nara_collection_run_notices에 기록

5. Airflow가 BID_NOTICE_LIST complete 호출
   POST /internal/v1/nara/collection-runs/{runId}/operations/BID_NOTICE_LIST/complete

6. Airflow가 나라장터 면허제한 API를 같은 window로 호출
   getBidPblancListInfoLicenseLimit

7. Airflow가 면허제한 원문 JSON을 backend에 저장 요청
   POST /internal/v1/nara/bid-notice-license-limits/source-payloads

8. backend가 면허제한 원문 JSON을 정규화
   - 제한그룹 저장
   - 제한순번별 요구조건 저장
   - 허용업종 저장
   - bid_notice_industries 검색 색인 생성
   - 면허제한 row가 있는 공고는 LICENSE_LIMIT / HAS_ROWS

9. Airflow가 LICENSE_LIMIT complete 호출
   POST /internal/v1/nara/collection-runs/{runId}/operations/LICENSE_LIMIT/complete

10. backend가 이번 run의 공고 목록과 면허제한 row를 비교
    - 면허제한 row가 없는 공고는 LICENSE_LIMIT / NO_ROWS
```

## 4. 이번 Track에서 하는 것

- collection run 생성 API를 만든다.
- collection run operation 상태를 관리한다.
- 공고 원문 JSON 저장 데이터와 면허제한 원문 JSON 저장 데이터를 collection run에 연결할 수 있게 한다.
- 공고 목록 정규화 시 이번 run에 포함된 공고를 기록한다.
- 면허제한 원문 JSON을 window 범위 응답으로 받을 수 있게 한다.
- 단건 공고 원문 JSON과 window 범위 원문 JSON을 함께 지원한다.
- `LICENSE_LIMIT` enrichment 상태를 공고별로 기록한다.
- `LICENSE_LIMIT` operation complete API를 만든다.
- complete 시 면허제한 row가 없는 공고를 `NO_ROWS`로 확정한다.

## 5. 이번 Track에서 하지 않는 것

- Airflow DAG를 수정하지 않는다. 이 작업은 MAT-27에서 한다.
- 참가가능지역 window 수집은 구현하지 않는다.
- 기초금액 window 수집은 구현하지 않는다.
- 첨부파일 수집이나 AI 파싱은 구현하지 않는다.
- 사용자용 공고 목록/상세 API를 수정하지 않는다.
- 관리자 UI를 만들지 않는다.
- 면허제한 AND/OR 도메인 규칙을 새로 해석하지 않는다. 기존 MAT-8/MAT-9에서 정한 구조를 사용한다.

## 6. 데이터 모델

### 6.1 nara_collection_runs

하나의 Airflow 수집 실행을 저장한다.

| column | 의미 |
|---|---|
| `id` | 내부 PK |
| `collection_run_key` | Airflow가 만든 멱등 키 |
| `collection_mode` | `INCREMENTAL`, `BACKFILL`, `MANUAL_REPAIR` |
| `window_start` | 이번 수집 시작 시각 |
| `window_end` | 이번 수집 종료 시각 |
| `status` | `RUNNING`, `COMPLETED`, `PARTIALLY_FAILED`, `FAILED` |
| `started_at` | run 시작 시각 |
| `completed_at` | run 완료 시각 |
| `error_message` | run 단위 오류 메시지 |

`collection_run_key`는 unique다. Airflow retry가 같은 요청을 다시 보내도 같은 run을 재사용할 수 있어야 한다.

### 6.2 nara_collection_run_operations

run 안의 operation별 진행 상태를 저장한다.

| column | 의미 |
|---|---|
| `id` | 내부 PK |
| `collection_run_id` | collection run FK |
| `operation` | `BID_NOTICE_LIST`, `LICENSE_LIMIT` 등 |
| `status` | `PENDING`, `RUNNING`, `COMPLETED`, `PARTIALLY_FAILED`, `FAILED` |
| `total_count` | 나라장터 응답의 총 row 수 |
| `fetched_count` | 실제 받은 row 수 |
| `source_payload_count` | 저장한 원문 JSON 페이지 수 |
| `started_at` | operation 시작 시각 |
| `completed_at` | operation 완료 시각 |
| `error_message` | operation 단위 오류 메시지 |

하나의 run 안에서 operation은 한 번만 존재한다.

```text
unique(collection_run_id, operation)
```

### 6.3 nara_collection_run_notices

이번 run의 공고 목록 API에서 실제로 들어온 공고를 저장한다.

| column | 의미 |
|---|---|
| `id` | 내부 PK |
| `collection_run_id` | collection run FK |
| `bid_notice_id` | 정규화된 bid_notices FK |
| `bid_ntce_no` | 나라장터 공고번호 |
| `bid_ntce_ord` | 나라장터 공고차수 |
| `source_payload_id` | 이 공고가 나온 공고 목록 원문 JSON 저장 데이터 |

이 테이블이 있어야 complete 시점에 "이번 run에서 봐야 하는 공고 전체"를 알 수 있다.

### 6.4 bid_notice_enrichment_statuses

공고별 보강 데이터 수집 상태를 저장한다.

| column | 의미 |
|---|---|
| `id` | 내부 PK |
| `bid_notice_id` | 공고 FK |
| `enrichment_type` | `LICENSE_LIMIT`, `PARTICIPATION_REGION`, `BASE_AMOUNT` |
| `status` | `UNKNOWN`, `HAS_ROWS`, `NO_ROWS`, `FETCH_FAILED` |
| `collection_run_id` | 마지막으로 상태를 확정한 run |
| `source_payload_id` | 상태 근거가 된 원문 JSON 저장 데이터 |
| `processed_at` | 상태 처리 시각 |
| `error_message` | 실패 이유 |

하나의 공고는 enrichment type별 최신 상태를 하나 가진다.

```text
unique(bid_notice_id, enrichment_type)
```

이력은 원문 JSON 저장 데이터와 collection run에 남기고, 이 테이블은 "현재 상태"를 빠르게 보기 위한 용도다.

## 7. 기존 테이블 변경

### 7.1 bid_notice_source_payloads

공고 목록 원문 payload가 어느 collection run에 속하는지 알 수 있어야 한다.

추가 후보:

```text
collection_run_id nullable
collection_operation nullable
```

기존 공고 원문 저장 흐름도 깨지지 않아야 하므로 nullable로 시작한다.

### 7.2 bid_notice_license_limit_source_payloads

기존 MAT-9 구조는 단건 공고 조회를 염두에 두고 `raw_bid_ntce_no`, `raw_bid_ntce_ord`를 추가했다.

window 기반 payload는 한 payload 안에 여러 공고가 들어갈 수 있다. 따라서 payload 자체가 하나의 공고번호를 대표하지 않는다.

추가 또는 변경 후보:

```text
collection_run_id nullable
collection_operation nullable
request_scope not null default 'BID_NOTICE'
```

`request_scope` 의미:

| value | 의미 |
|---|---|
| `BID_NOTICE` | 특정 공고 1건을 조회한 payload |
| `WINDOW` | 기간 조건으로 여러 공고를 조회한 payload |

규칙:

```text
request_scope = BID_NOTICE
-> raw_bid_ntce_no, raw_bid_ntce_ord가 있어야 한다.

request_scope = WINDOW
-> raw_bid_ntce_no, raw_bid_ntce_ord는 null일 수 있다.
-> collection_run_id가 있어야 한다.
```

DB constraint는 처음부터 과하게 걸지 않고, application validation을 먼저 둔다. 기존 데이터와 마이그레이션 위험을 줄이기 위해서다.

## 8. API 설계

### 8.1 Collection Run 생성

```http
POST /internal/v1/nara/collection-runs
```

Request:

```json
{
  "collectionRunKey": "nara-20260707-1000-1029-incremental",
  "collectionMode": "INCREMENTAL",
  "windowStart": "2026-07-07T10:00:00+09:00",
  "windowEnd": "2026-07-07T10:29:59+09:00",
  "operations": [
    "BID_NOTICE_LIST",
    "LICENSE_LIMIT"
  ]
}
```

Response:

```json
{
  "isSuccess": true,
  "data": {
    "collectionRunId": 1,
    "collectionRunKey": "nara-20260707-1000-1029-incremental",
    "status": "RUNNING",
    "operations": [
      {
        "operation": "BID_NOTICE_LIST",
        "status": "PENDING"
      },
      {
        "operation": "LICENSE_LIMIT",
        "status": "PENDING"
      }
    ]
  }
}
```

같은 `collectionRunKey`로 다시 요청하면 기존 run을 반환한다. Airflow retry를 안전하게 만들기 위해서다.

### 8.2 공고 원문 JSON 저장

기존 공고 원문 JSON 저장 요청에 collection run 정보를 추가한다.

```json
{
  "collectionRunId": 1,
  "collectionOperation": "BID_NOTICE_LIST",
  "requestKey": "...",
  "requestParams": {},
  "payloadJson": {}
}
```

backend는 기존처럼 원문 저장과 정규화를 수행하되, 정규화된 공고를 `nara_collection_run_notices`에도 기록한다.

### 8.3 면허제한 원문 JSON 저장

기존 면허제한 원문 JSON 저장 요청에 collection run 정보를 추가한다.

```json
{
  "collectionRunId": 1,
  "collectionOperation": "LICENSE_LIMIT",
  "requestScope": "WINDOW",
  "requestKey": "...",
  "requestParams": {
    "inqryDiv": "1",
    "inqryBgnDt": "202607071000",
    "inqryEndDt": "202607071029",
    "pageNo": 1,
    "numOfRows": 999
  },
  "payloadJson": {}
}
```

단건 repair는 기존 구조를 유지할 수 있다.

```json
{
  "requestScope": "BID_NOTICE",
  "rawBidNtceNo": "R25BK00932003",
  "rawBidNtceOrd": "000",
  "requestParams": {
    "bidNtceNo": "R25BK00932003",
    "bidNtceOrd": "000"
  },
  "payloadJson": {}
}
```

### 8.4 Operation Complete

```http
POST /internal/v1/nara/collection-runs/{runId}/operations/{operation}/complete
```

MAT-26에서 반드시 지원할 operation:

```text
BID_NOTICE_LIST
LICENSE_LIMIT
```

Request:

```json
{
  "totalCount": 1240,
  "fetchedCount": 1240,
  "sourcePayloadCount": 2
}
```

Response:

```json
{
  "isSuccess": true,
  "data": {
    "collectionRunId": 1,
    "operation": "LICENSE_LIMIT",
    "status": "COMPLETED",
    "hasRowsCount": 840,
    "noRowsCount": 400,
    "failedCount": 0
  }
}
```

## 9. Complete 처리 규칙

### 9.1 BID_NOTICE_LIST complete

공고 목록 complete는 이번 run의 기준 공고 목록이 준비됐다는 뜻이다.

처리:

```text
1. nara_collection_run_notices row가 있는지 확인한다.
2. operation 상태를 COMPLETED로 바꾼다.
3. expected operation이 모두 끝났다면 run 상태도 갱신할 수 있다.
```

### 9.2 LICENSE_LIMIT complete

면허제한 complete는 다음 일을 한다.

```text
1. 같은 run의 BID_NOTICE_LIST가 complete인지 확인한다.
2. nara_collection_run_notices에서 이번 run 공고 전체를 읽는다.
3. 면허제한 정규화 결과가 있는 공고를 HAS_ROWS로 본다.
4. 이번 run 공고 중 면허제한 결과가 없는 공고를 NO_ROWS로 본다.
5. bid_notice_enrichment_statuses를 upsert한다.
6. operation 상태를 COMPLETED 또는 PARTIALLY_FAILED로 바꾼다.
```

중요한 점:

```text
NO_ROWS는 "이 공고에 면허제한이 없다"는 법적 확정이 아니라,
"이 수집 window의 면허제한 API 응답에는 해당 공고 row가 없었다"는 수집 상태다.
```

사용자 추천 로직에서는 이 상태를 참고하되, 최종 법적 판단처럼 표현하지 않는다.

## 10. 실패와 재시도

### 10.1 원문 JSON 저장 실패

원문 저장 자체가 실패하면 Airflow task retry에 맡긴다.

```text
requestKey unique
collectionRunKey unique
```

두 키를 이용해 retry가 중복 저장으로 이어지지 않게 한다.

### 10.2 Payload 일부 row 처리 실패

기존 MAT-9 정책을 유지한다.

```text
정상 row -> 정규화 저장
실패 row -> failure table 기록
원문 JSON 저장 데이터 -> PARTIALLY_PROCESSED
```

operation complete는 실패 row가 있으면 `PARTIALLY_FAILED`로 남길 수 있다.

### 10.3 Complete 호출 시 기준 공고가 없는 경우

`LICENSE_LIMIT complete`는 `BID_NOTICE_LIST complete` 이후에만 가능하다.

기준 공고가 없으면 409 계열 비즈니스 오류로 막는다.

```text
"이번 run의 공고 목록이 아직 확정되지 않았으므로 LICENSE_LIMIT complete를 할 수 없다."
```

### 10.4 같은 Run을 다시 Complete하는 경우

complete는 멱등해야 한다.

같은 run과 operation에 대해 다시 호출되면 같은 결과를 만들거나, 이미 완료된 결과를 반환한다.

## 11. 구현 Slice 제안

기능 구현 agent는 필요하면 더 작게 나눌 수 있다. 여기서는 리뷰하기 좋은 논리 단위만 제안한다.

### Slice 1. Collection Run 스키마와 모델

- `nara_collection_runs`
- `nara_collection_run_operations`
- `nara_collection_run_notices`
- `bid_notice_enrichment_statuses`
- jOOQ generated code 갱신

### Slice 2. Collection Run 생성 API

- `POST /internal/v1/nara/collection-runs`
- `collectionRunKey` 멱등 처리
- operation 초기 row 생성

### Slice 3. 공고 원문 JSON 저장 데이터와 Run 연결

- 공고 원문 JSON 저장 요청에 `collectionRunId`, `collectionOperation` 추가
- 공고 정규화 성공 시 `nara_collection_run_notices` upsert
- 기존 호출과 호환 유지

### Slice 4. 면허제한 원문 JSON 저장 데이터의 Window 지원

- 면허제한 원문 JSON 저장 요청에 `collectionRunId`, `collectionOperation`, `requestScope` 추가
- `WINDOW` 원문 JSON 저장 데이터에서 `rawBidNtceNo/rawBidNtceOrd` 필수 요구 제거
- 기존 단건 repair 호출은 유지

### Slice 5. Operation Complete API

- `POST /internal/v1/nara/collection-runs/{runId}/operations/{operation}/complete`
- `BID_NOTICE_LIST complete`
- `LICENSE_LIMIT complete`
- `LICENSE_LIMIT / HAS_ROWS`, `LICENSE_LIMIT / NO_ROWS` 상태 upsert

## 12. 구현 Agent에게 전달할 핵심 문장

```text
이번 MAT-26은 "Airflow가 window 단위로 수집한 원문 payload들을 하나의 collection run에 묶고,
operation complete 시 backend가 공고별 보강 상태를 확정하는 기반"을 만드는 작업이다.

면허제한은 더 이상 공고 1건씩 수집하는 흐름을 기본으로 보지 않는다.
단건 수집은 repair/debug 용도로만 남긴다.

원문 JSON 저장과 operation complete는 역할이 다르다.
원문 JSON 저장은 원문 페이지 저장이고,
complete는 Airflow가 해당 operation을 끝까지 조회했다는 선언이다.
```

## 13. 아직 구현 전에 확인할 점

- 기존 공고 원문 JSON 저장 endpoint 이름과 request DTO를 확인한 뒤 정확한 확장 지점을 잡는다.
- 기존 면허제한 원문 JSON 저장 endpoint가 MAT-9 이후 어떤 DTO 이름을 쓰는지 확인한다.
- `collection_operation`을 원문 JSON 저장 테이블에 문자열로 둘지, operation enum을 공통으로 둘지 구현 시 결정한다.
- run 전체 status는 MAT-26에서 최소 구현만 한다. 상세 운영 대시보드용 집계는 후속 작업으로 둔다.
