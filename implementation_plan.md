# MAT-57 기초금액 자동 재확인 Run 대상 snapshot과 부분 실패 집계

```yaml
status: approved
readiness: ready
active_track: MAT-57-base-amount-recheck-run-target-snapshot
linear_issue: MAT-57
parent_issue: MAT-40
related_issue: MAT-55
blocks_issue: MAT-42
repo: mate-backend
workflow: design
phase: approved
owner: design
baseline: origin/main@6a401c5538a9128520837d579333ce1a1501f75c
```

## 0. 한눈에 보는 결정

자동 재확인 Pipeline에 후보 목록을 먼저 반환한 뒤 같은 목록을 다시 등록받지 않는다.
Backend가 자동 재확인 전용 명령 하나에서 대상 선택, Collection Run 생성과 대상 snapshot 저장을 한 transaction으로 처리한다.

```text
POST 자동 재확인 Run 생성
-> 현재 재확인 대상 최대 100개 선택 및 잠금
-> 대상 0건이면 Run 없이 빈 결과 반환
-> 대상이 있으면 BASE_AMOUNT Collection Run 생성
-> Run별 대상 snapshot과 canonical requestKey 저장
-> 확정 대상 목록 반환
```

Pipeline은 확정 대상마다 나라장터 단건 호출을 수행하고, 성공 원문 또는 외부 호출 최종 실패를 Backend에 보고한다.
Backend는 snapshot을 기준으로 미도착 대상을 검출하고 공통 Processing Job과 외부 호출 실패를 함께 집계한다.

```text
전부 정상 처리                         -> COMPLETED
정상 처리 대상과 외부 호출 실패 혼재   -> PARTIALLY_FAILED
정상 처리 대상 없이 전부 외부 호출 실패 -> FAILED
미도착 대상 존재                       -> readiness false, complete 거부
```

`sourcePayloadReceivedTargetCount`는 원문 도착 수이지 처리 성공 수가 아니다.
원문 도착 검산 뒤 모든 Processing Job이 terminal인지 별도로 검산한다.

## 1. 목적과 비목표

### 1.1 목적

- 한 자동 재확인 Run이 실제로 선택한 `bidNoticeId + targetType` 목록을 immutable snapshot으로 보존한다.
- 대상 선택과 Run 생성 사이의 상태 변경 구간을 없앤다.
- 성공 원문 접수와 외부 호출 실패 보고를 정확한 snapshot 대상에 연결한다.
- 예정 대상, 원문 도착 대상, 외부 호출 실패 대상과 미도착 대상을 중복 없이 계산한다.
- 정상 데이터와 대상별 기술 실패 event를 함께 보존하면서 operation을 정확한 terminal 상태로 닫는다.
- MAT-42가 대상별 결과를 추측하지 않고 Backend 응답만으로 readiness와 최종 상태를 판단하게 한다.

### 1.2 비목표

- MAT-42 Airflow DAG 구현
- WINDOW 수집 API와 완료 정책 변경
- 수동 재수집 request, claim, processing token 계약 변경
- MAT-55의 연속 실패 횟수, 10분/30분/2시간 backoff, `NEEDS_REVIEW` 정책 변경
- 기초금액/A 원문 파싱과 최신성 규칙 변경
- `SOURCE_PAYLOAD_JOB` 최종 실패의 generic failure 정책 변경
- 다른 원문 operation에 Run 대상 snapshot을 일반화
- 범용 stale Run sweeper나 대상 lease 도입

## 2. 현재 코드와 문제

### 2.1 현재 흐름

- `GET /internal/v1/nara/bid-notices/base-amount-collection-targets`는 현재 운영 후보를 최대 100개까지 읽기만 한다.
- 범용 Collection Run 생성은 `collectionRunKey`, mode, window와 operation 목록만 저장한다.
- 자동 성공 원문은 Run ID, 대상 공고, 대상 유형, `nextCheckAt`으로 canonical requestKey를 검증한다.
- 자동 외부 실패 보고는 `NARA_CALL` failure event와 기술 상태를 저장하지만 operation을 닫지 않는다.
- BASE_AMOUNT readiness와 complete는 공통 Processing Job만 집계한다.

### 2.2 실패 사례

```text
선택 대상 37
원문 도착 35
외부 호출 실패 1
미도착 1
```

현재 Backend는 선택 대상 37개를 모르므로 확인 가능한 36개만 보고 완료할 수 있다.
또한 99개 성공과 외부 호출 실패 1개가 있어도 complete는 Job 99개만 보고 `COMPLETED`로 끝낼 수 있다.

### 2.3 기존 계약과 재사용 경계

- 자동 requestKey 형식은 그대로 유지한다.

```text
BASE_AMOUNT_RECHECK:{collectionRunId}:{targetType}:{bidNoticeId}:{nextCheckAt instant}
```

- 실패 상세의 원천은 `bid_notice_base_amount_collection_failure_events`다.
- `NARA_CALL`만 외부 호출 실패 대상 수로 집계한다.
- `SOURCE_PAYLOAD_JOB` event는 대응 Processing Job과 중복 집계하지 않는다.
- operation 공통 테이블에 기초금액 전용 실패 수 컬럼을 추가하지 않는다.

## 3. 권장 API 계약

### 3.1 자동 재확인 Run 선택·생성

```http
POST /internal/v1/nara/base-amount-recheck-runs
Content-Type: application/json
```

요청 예시:

```json
{
  "collectionRunKey": "base-amount-recheck:2026-08-04T03:02:00Z",
  "windowStart": "2026-08-04T12:00:00+09:00",
  "windowEnd": "2026-08-04T12:04:59+09:00",
  "limit": 100
}
```

검증:

- `collectionRunKey`는 공백이 아니어야 한다.
- `windowStart <= windowEnd`여야 한다.
- `limit`은 1 이상 100 이하다.
- 전용 service가 `collectionMode=INCREMENTAL`, operation=`BASE_AMOUNT`를 고정한다.

응답 예시:

```json
{
  "collectionRunId": 101,
  "collectionRunKey": "base-amount-recheck:2026-08-04T03:02:00Z",
  "runStatus": "RUNNING",
  "operationStatus": "PENDING",
  "selectedTargetCount": 1,
  "targets": [
    {
      "bidNoticeId": 11,
      "bidNtceNo": "20260804001",
      "bidNtceOrd": "00",
      "targetType": "BASE_AMOUNT",
      "nextCheckAt": "2026-08-04T11:50:00+09:00",
      "requestKey": "BASE_AMOUNT_RECHECK:101:BASE_AMOUNT:11:2026-08-04T02:50:00Z"
    }
  ],
  "duplicate": false
}
```

대상 0건 응답:

- HTTP 200
- `collectionRunId`, `runStatus`, `operationStatus`는 `null`
- `selectedTargetCount=0`, `targets=[]`, `duplicate=false`
- DB에는 Run과 operation, snapshot을 남기지 않는다.

대상이 있는 최초 생성은 HTTP 201, 같은 정규화 `collectionRunKey`의 멱등 재요청은 HTTP 200으로 기존 Run과 동일 snapshot을 반환한다.
`collectionRunKey`는 앞뒤 공백을 제거한 값으로 잠금, 조회와 저장에 일관되게 사용한다.

기존 Run은 `INCREMENTAL` mode, 요청과 같은 window, 정확히 하나의 `BASE_AMOUNT` operation이라는 자동 재확인 전용 계약을 모두 만족해야 한다.
같은 키의 기존 Run이 다른 mode, window 또는 operation 계약이면 `RESOURCE_CONFLICT`로 거부한다.
기존 Run의 snapshot이 없거나 100개를 초과하고, 저장된 requestKey가 canonical 값과 다르는 등 저장 데이터 불변식이 깨졌다면 `INTERNAL_SERVER_ERROR`로 거부한다.

### 3.2 기존 내부 후보 조회 API 제거

Pipeline이 사용하던 `GET /internal/v1/nara/bid-notices/base-amount-collection-targets`는 제거한다.
새 POST만 자동 재확인의 대상 선택, Run 생성과 snapshot 확정을 수행하는 유일한 실행 진입점이다.
기존 대상 판정 로직은 외부 조회 계약으로 남기지 않고 새 POST의 잠금 가능한 persistence selection에서 재사용한다.

운영자가 사용하는 `GET /api/v1/admin/nara/base-amount-collection-targets`와 상세 조회 API는 제거하거나 변경하지 않는다.

### 3.3 readiness와 complete 응답

공통 Processing Job 집계와 별도로 자동 재확인 Run일 때만 다음 target summary를 제공한다.
다른 operation과 WINDOW·수동 BASE_AMOUNT에는 적용되지 않음을 `null`로 표현하고 의미 없는 0을 채우지 않는다.

```json
{
  "targetSummary": {
    "selectedTargetCount": 37,
    "sourcePayloadReceivedTargetCount": 35,
    "externalCallFailedTargetCount": 1,
    "missingTargetCount": 1
  }
}
```

`sourcePayloadReceivedTargetCount`는 자동 `BID_NOTICE` 원문이 snapshot에 연결된 대상 수다.
처리 성공 여부는 기존 `processedPayloadCount`, `partiallyProcessedPayloadCount`, `failedPayloadCount`, `pendingPayloadCount`로 판단한다.

## 4. 데이터 모델

### 4.1 새 snapshot 테이블

`bid_notice_base_amount_collection_run_targets`

| 컬럼 | 의미 |
|---|---|
| `id` | surrogate key |
| `collection_run_id` | 자동 재확인 Collection Run |
| `bid_notice_id` | 선택 공고 |
| `target_type` | `BASE_AMOUNT` 또는 `A_VALUE` |
| `selected_next_check_at` | 선택 시점 업무 재확인 시각 |
| `request_key` | Backend가 만든 canonical requestKey |
| `source_payload_id` | 성공적으로 도착한 자동 단건 원문, nullable |
| `external_failure_event_id` | `NARA_CALL` 최종 실패 event, nullable |
| `created_at`, `updated_at` | 감사 시각 |

snapshot은 Run 감사 근거이므로 soft delete하거나 대상 목록을 교체하지 않는다.

### 4.2 DB 제약

- FK: Run, 공고, 원문, failure event
- UNIQUE: `(collection_run_id, bid_notice_id, target_type)`
- UNIQUE: `request_key`
- partial UNIQUE: `source_payload_id WHERE source_payload_id IS NOT NULL`
- partial UNIQUE: `external_failure_event_id WHERE external_failure_event_id IS NOT NULL`
- CHECK: `target_type IN ('BASE_AMOUNT', 'A_VALUE')`
- CHECK: `source_payload_id`와 `external_failure_event_id` 동시 저장 금지
- CHECK: requestKey 공백 금지

### 4.3 application transaction 불변식

- 선택 대상은 1개 이상 100개 이하다.
- `(bidNoticeId, targetType)` 중복이 없다.
- 동일 공고가 기초금액과 A 적용 여부로 동시에 `BASE_AMOUNT` 호출 대상이면 한 대상으로 정규화한다.
- 대상 선택, Run/operation 생성과 snapshot 저장은 전체 성공 또는 전체 rollback이다.
- 기존 `collectionRunKey` 재요청은 저장된 snapshot을 그대로 반환하며 다시 선택하지 않는다.
- 자동 성공 원문과 `NARA_CALL` failure event는 같은 snapshot 대상에 동시에 연결될 수 없다.

## 5. 대상 선택 transaction

### 5.1 처리 순서

```text
collectionRunKey 정규화
-> 정규화한 collectionRunKey로 transaction advisory lock 획득
-> collectionRunKey 기존 Run 조회
-> 기존 자동 재확인 Run이면 저장된 snapshot 멱등 반환
-> 만료 업무 상태 정리
-> 현재 후보를 readyAt, bidNoticeId, targetType 순서로 조회
-> (bidNoticeId, targetType)으로 중복 제거 후 최대 limit 선택
-> 관련 기초금액/A 상태 행을 ID 순서로 잠금
-> 잠근 상태에서 업무 상태, nextCheckAt, 기술 backoff와 활성 공고 조건 재검증
-> 미완료 자동 snapshot 또는 non-terminal 단건 Job 대상 제외
-> 대상 0건이면 아무것도 저장하지 않고 반환
-> 범용 port로 Run과 BASE_AMOUNT operation 생성
-> Run ID로 canonical requestKey 생성
-> snapshot 일괄 저장
```

잠금 뒤 조건에서 빠진 대상은 다른 후보로 무리하게 채우지 않는다. 최종 검증을 통과한 대상만 최대 100개로 확정한다.
모든 DB 작업은 짧은 transaction 안에서 수행하고 나라장터 외부 호출은 transaction 밖의 Pipeline이 담당한다.
범용 Collection Run `saveIfAbsent`도 같은 정규화와 advisory lock을 사용하여 전용 POST와 다른 생성 경로가 같은 키로 경쟁하지 못하게 한다.

### 5.2 동시 변경 처리

- 같은 정규화 `collectionRunKey` 요청은 advisory lock으로 직렬화하고, 잠금을 획득한 뒤 기존 Run을 조회한다.
- 응답 유실로 같은 요청이 재전송되면 새 대상을 조회하지 않고 최초 Run과 snapshot을 그대로 반환한다.
- 서로 다른 Run key가 같은 대상을 경쟁하면 대상 상태 행 잠금 뒤 활성 snapshot과 non-terminal Job 조건을 다시 검사하여 한 Run만 대상을 확정한다.
- WINDOW, 수동 재수집과 늦은 Backend worker가 먼저 상태 행을 갱신하면 변경된 상태를 기준으로 선택한다.
- 자동 재확인 service가 먼저 상태 행을 잠그면 다른 writer는 snapshot commit까지 기다린다.
- snapshot commit 이후의 더 최신 데이터는 기존 최신성 규칙으로 처리하며 Run 대상 목록은 변경하지 않는다.
- 자동 재확인 DAG의 `max_active_runs=1`을 전제로 하되 Backend 불변식은 Pipeline 동시성 설정만 신뢰하지 않는다.

## 6. 결과 연결과 멱등성

### 6.1 자동 성공 원문 접수

기존 `BID_NOTICE` 자동 원문 ingest transaction을 다음 순서로 강화한다.

```text
Run 잠금
-> BASE_AMOUNT operation 잠금
-> requestKey snapshot 대상 잠금
-> 동일 원문 재전송이면 기존 연결 검증 후 멱등 응답
-> snapshot에 external failure가 있으면 충돌
-> Processing Job과 원문 저장
-> snapshot.source_payload_id 연결
```

등록되지 않은 대상, Run/대상/유형/nextCheckAt과 맞지 않는 requestKey, terminal operation의 신규 원문은 거부한다.

### 6.2 자동 외부 호출 실패 보고

```text
Run 잠금
-> BASE_AMOUNT operation 잠금
-> requestKey snapshot 대상 잠금
-> 동일 failure event 재전송이면 연결 검증 후 멱등 응답
-> snapshot에 source payload가 있으면 충돌
-> MAT-55 technical failure event와 backoff 저장
-> snapshot.external_failure_event_id 연결
```

operation 종료 뒤 동일 requestKey 재전송은 기존 결과를 반환하지만 새로운 requestKey 결과는 거부한다.
`SOURCE_PAYLOAD_JOB` event는 source payload가 이미 연결된 뒤 생기므로 snapshot의 external failure 연결에 사용하지 않는다.

### 6.3 잠금 순서

```text
Collection Run
-> BASE_AMOUNT operation
-> collection run target snapshot
-> Processing Job 또는 failure event
-> 대상 기술 상태
```

모든 신규 자동 결과 경로가 같은 순서를 사용한다. 수동 claim/token 경로는 기존 순서를 변경하지 않는다.

## 7. readiness와 완료 상태

### 7.1 대상 결과 도착 검산

```text
selectedTargetCount
= sourcePayloadReceivedTargetCount
 + externalCallFailedTargetCount
 + missingTargetCount
```

각 snapshot은 source payload와 external failure 중 최대 하나만 연결되므로 세 집계는 겹치지 않는다.
`missingTargetCount > 0`이면 readiness는 `false`이고 complete는 거부한다.

### 7.2 Processing Job 검산

`missingTargetCount=0`이어도 원문 Job이 처리 중이면 완료할 수 없다.

- `pendingPayloadCount > 0`: readiness false, complete 거부
- `failedPayloadCount > 0`: readiness는 최종 판단 가능 상태지만 complete는 기존처럼 거부하고 generic failure 사용
- terminal item count 등식 불일치: 일관성 오류
- 원문 내부 일부 item 실패: 정상 item 보존, operation 부분 실패 후보

### 7.3 최종 상태 행렬

Processing Job 최종 실패가 없고 미도착 대상도 없다는 전제다.

| 원문 처리 가능한 대상 | 외부 호출 실패 대상 | 내부 item 일부 실패 | operation |
|---:|---:|---:|---|
| 1 이상 | 0 | 0 | `COMPLETED` |
| 1 이상 | 0 | 1 이상 | `PARTIALLY_FAILED` |
| 1 이상 | 1 이상 | 무관 | `PARTIALLY_FAILED` |
| 0 | 전체 대상 | 0 | `FAILED` |

전부 외부 실패인 `FAILED` operation에는 개별 오류를 대표값으로 복사하지 않는다.

```text
error_code = BASE_AMOUNT_EXTERNAL_CALL_ALL_FAILED
error_message = 기초금액 자동 재확인 대상의 나라장터 호출이 모두 실패했습니다.
```

대상별 실제 오류와 `externalCallFailedTargetCount`는 snapshot과 failure event 집계에서 확인한다.
부분 실패 operation은 기존처럼 `error_code=null`을 유지하고 안전한 집계 요약만 `error_message`에 저장한다.

### 7.4 operation snapshot

기존 의미를 유지한다.

- `source_payload_count`: Processing Job 수
- `total_count`: 원문 전체 item 수
- `fetched_count`: 정상 처리 item 수

기초금액 전용 외부 실패 컬럼은 `nara_collection_run_operations`에 추가하지 않는다.

100개 대상이 모두 나라장터 호출에 최종 실패한 경우에도 operation 공통 count의 의미를 바꾸지 않는다.

```text
selectedTargetCount = 100
sourcePayloadReceivedTargetCount = 0
externalCallFailedTargetCount = 100
source_payload_count = 0
operation = FAILED
```

`externalCallFailedTargetCount=100`은 호출에 실패한 snapshot 대상 수이고, `source_payload_count=0`은 저장된 원문과 Processing Job이 없다는 사실을 그대로 나타낸다.

## 8. 예외와 엣지 케이스

- 선택 결과 0건: Run 없음, 정상 빈 응답
- 선택 결과 100건 초과 요청: 입력 오류
- 후보 중복: `(bidNoticeId, targetType)`으로 정규화하고 limit 적용 전에 제거
- 기존 Run 응답 유실: 같은 `collectionRunKey`로 기존 snapshot 반환
- 같은 `collectionRunKey`의 mode, window 또는 operation 불일치: `RESOURCE_CONFLICT`
- 기존 Run의 snapshot 누락, 대상 수 불변식 위반 또는 non-canonical requestKey: `INTERNAL_SERVER_ERROR`
- 성공 원문 후 같은 requestKey 실패 보고: 충돌
- 실패 보고 후 같은 requestKey 성공 원문: 충돌
- 동일 성공 또는 동일 실패 재전송: 건수 증가 없이 멱등 응답
- 등록되지 않은 자동 결과: 충돌
- 일부 결과 미도착: readiness false, complete 거부
- 원문 0 item 정상 응답: 원문 도착 대상이며 Job `PROCESSED`; 호출 성공으로 취급
- operation 종료 후 늦은 신규 결과: 거부
- WINDOW와 수동 BASE_AMOUNT Run: snapshot 집계 미적용, 기존 계약 유지
- DB 집계가 선택 수 등식을 위반: operation을 추측해 닫지 않고 일관성 오류

## 9. 코드 구조와 구현 순서

### Slice 1. 자동 재확인 대상 선택과 Run snapshot 생성

- Flyway migration과 jOOQ 생성 코드
- 전용 HTTP request/response DTO
- input command/result/use case
- target snapshot output port와 jOOQ adapter
- 대상 선택, 잠금, Run 생성과 snapshot 저장 application service
- 정규화 `collectionRunKey` advisory lock과 기존 Run 멱등 반환
- 같은 키의 Run 계약 충돌과 snapshot 손상 오류 구분
- 범용 Collection Run `saveIfAbsent`의 동일 advisory lock 적용
- 기존 Pipeline용 내부 GET endpoint 제거
- 대상 0건, 1건, 100건, 101 limit, rollback과 동시 선택 검증

V29 snapshot 테이블은 Slice 2가 사용할 nullable `source_payload_id`, `external_failure_event_id`와 상호 배타 제약을 함께 준비할 수 있다.
Slice 1의 port와 adapter는 결과 연결 mutation이나 완료 집계를 노출하지 않는다.

Slice 1에서 새 POST API는 생성되지만 MAT-42 Pipeline은 Slice 2 완료 전까지 이 API를 실행 진입점으로 사용하지 않는다.

### Slice 2. 대상 결과 연결과 operation 집계

- 자동 성공 ingest와 snapshot 연결
- 자동 `NARA_CALL` failure event와 snapshot 연결
- 반대 결과 충돌과 terminal 멱등 처리
- readiness target summary
- missing/pending 검산과 complete 상태 행렬
- 전부 외부 실패 aggregate error

Slice 2가 끝나면 새 API로 만든 Run은 성공 원문 또는 외부 실패를 snapshot에 연결하고 readiness와 complete까지 끝낼 수 있다.
이때부터 MAT-42가 새 POST를 실제 자동 재확인 실행 진입점으로 사용할 수 있다.

예상 패키지:

```text
adapter/input/web/bid
adapter/input/web/bid/request|response
adapter/out/persistence/bid
application/port/input/bid/baseamount
application/port/out/bid/baseamount
application/service/bid/baseamount
```

### Slice 3. 문서와 계약 정합성

- `base-amount-processing.md`에 원자적 선택·Run snapshot·2단계 readiness 반영
- `bid-notice-base-amount.md`에 Run 대상과 응답 item 용어 구분
- MAT-42 handoff에 새 POST와 응답 계약 연결
- 같은 혼동이 반복될 가능성을 Wiki Update Check에서 판단

## 10. 검증 전략

### 10.1 application service

- 대상 0건이면 Run과 snapshot을 만들지 않는다.
- 1건과 100건 경계에서 Run과 snapshot을 원자적으로 만든다.
- 101 limit 요청과 중복 대상 불변식을 거부한다.
- 같은 collectionRunKey 재요청은 같은 Run, snapshot과 requestKey를 반환한다.
- advisory lock을 획득한 뒤 기존 Run을 조회한다.
- 같은 키의 mode, window 또는 operation 불일치는 `RESOURCE_CONFLICT`다.
- snapshot 누락과 non-canonical requestKey는 `INTERNAL_SERVER_ERROR`다.
- Run 생성 또는 snapshot 저장 실패 시 전체 rollback한다.
- 같은 공고·유형 후보를 한 대상으로 정규화한다.
- 기존 Pipeline용 내부 GET endpoint는 더 이상 제공하지 않는다.

### 10.2 persistence integration

- Run·공고·유형 unique와 requestKey unique를 검증한다.
- source payload와 external failure 동시 연결을 DB가 거부한다.
- nullable FK partial unique를 검증한다.
- 같은 collectionRunKey 요청과 범용 Run 생성 경로가 같은 advisory lock으로 직렬화되는지 검증한다.
- 서로 다른 Run key가 같은 대상을 경쟁해도 한 Run만 snapshot을 저장하는지 검증한다.
- 선택 transaction과 경쟁 writer가 같은 상태 행에서 직렬화되는지 검증한다.

### 10.3 결과와 readiness

- 37 selected, 35 payload received, 1 external failed, 1 missing은 readiness false다.
- missing 0이어도 pending Job이 있으면 readiness false다.
- 100 성공은 COMPLETED다.
- 99 성공과 외부 실패 1은 PARTIALLY_FAILED다.
- 외부 실패 100은 FAILED다.
- 원문 내부 item 일부 실패와 외부 실패 원인을 별도 집계하면서 operation은 PARTIALLY_FAILED다.
- 중복 성공/실패 보고가 대상 수를 부풀리지 않는다.
- 반대 결과 보고와 등록되지 않은 결과를 거부한다.
- WINDOW와 수동 재수집 회귀 테스트를 유지한다.

### 10.4 실행 명령

```bash
cd mate-api
./gradlew test --tests '*BaseAmount*'
./gradlew test --tests '*NaraCollectionRun*'
./gradlew test
./gradlew ktlintCheck
```

## 11. Linear와 장기 문서 보완안

### 11.1 MAT-57

현재 Goal과 부분 실패 계약은 유지하고 Scope와 acceptance criteria에 다음을 추가해야 한다.

- Backend 전용 POST가 대상 선택, Run 생성과 snapshot 저장을 원자적으로 수행
- Run별 `(bidNoticeId, targetType, selectedNextCheckAt, requestKey)` 보존
- 성공 원문과 외부 호출 실패의 상호 배타 연결
- selected, source-payload-received, external-call-failed, missing 집계
- missing 0과 모든 Job terminal의 2단계 완료 검산
- target 0이면 Run 미생성, 한 Run 최대 100개
- 동일 collectionRunKey 재실행의 snapshot 멱등성

이 계약은 MAT-57 외부 실패 집계의 정확성을 위한 필수 기반이므로 별도 issue로 분리하지 않는다.
MAT-57은 계속 MAT-42를 block하고 MAT-55를 related issue로 유지한다.

### 11.2 MAT-42 handoff

MAT-42는 MAT-57 Slice 2가 완료된 뒤 기존 `GET targets -> POST generic Run create` 대신 다음 계약을 사용해야 한다.

```text
POST automatic recheck Run
-> 빈 targets면 종료
-> 응답 targets로 mapped call
-> 성공 원문 또는 외부 실패 보고
-> readiness
-> complete 또는 generic failure
```

Linear와 장기 문서의 실제 수정은 이 계획 승인 뒤 Wiki Update Check와 함께 수행한다.

## 12. 승인 조건

다음 항목이 합의되면 `status: approved`, `readiness: ready`로 전환한다.

- 자동 재확인 전용 POST API 경로와 요청/응답
- Run별 snapshot 테이블과 outcome 연결 방식
- 대상 선택 transaction과 잠금 경계
- 2단계 readiness 및 상태 행렬
- 기존 Pipeline용 내부 GET 후보 조회 API 제거와 관리자 조회 API 유지
- 정규화 collectionRunKey advisory lock과 기존 Run 오류 분류
- 구현 Slice 1의 snapshot 생성과 Slice 2의 결과 집계 경계
- MAT-57과 MAT-42 Linear 보완 범위

승인 전에는 구현, migration, generated jOOQ 수정, Linear 변경을 시작하지 않는다.
