# MAT-37 공통 Source Payload Job 기반과 참가가능지역 복구 설계

```yaml
active_track: MAT-37-participation-region-payload-claim-recovery
linear_issue: MAT-37
parent_issue: MAT-15
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

나라장터 원본 JSON과 그 원본을 처리하는 실행 상태를 한 테이블에 섞지 않는다.

```text
Collection Run
  -> 이번 시간 범위의 수집 묶음

Source Payload Processing Job
  -> 누가 처리 중인지, 몇 번 시도했는지, 언제 재시도할지 관리하는 실행 장부

도메인별 Source Payload
  -> 나라장터에서 받은 요청 조건과 원본 JSON을 변형 없이 보존하는 증거

도메인 결과 테이블
  -> 서비스 조회, 필터, 추천에 사용하는 정규화 데이터
```

MAT-37에서는 공통 Job 기반을 만들고 `PARTICIPATION_REGION`을 첫 적용 대상으로 완성한다. 기존 일반 공고 원본 처리 구조를 같은 Job으로 옮기는 작업은 후속 이슈로 분리한다.

## 1. 해결하려는 문제

현재 참가가능지역 원본은 저장 후 이벤트를 통해 비동기로 처리하지만, 다음 상황을 안전하게 다루지 못한다.

- 서버가 여러 대일 때 같은 원본을 동시에 처리할 수 있다.
- 처리 중 서버가 종료되면 원본이 `RECEIVED` 또는 불완전한 상태로 방치될 수 있다.
- 예상하지 못한 예외를 바로 `FAILED`로 확정하여 일시적 DB 오류도 재시도하지 못한다.
- 앞으로 기초금액, 첨부파일 메타데이터 등 원본 종류가 추가되면 각 테이블에 선점·재시도 컬럼과 복구 스케줄러가 반복된다.
- 원본 보존 책임과 실행 제어 책임이 한 테이블에 섞여 있다.

최종 목표는 모든 나라장터 원본 처리 흐름이 같은 실행 원리를 공유하는 것이다.

```text
원본 저장
-> backend 비동기 정규화
-> Airflow가 처리 상태 확인
-> operation complete
```

## 2. 범위

### 포함

- 공통 처리 장부 `nara_source_payload_processing_jobs`
- 공통 처리 상태와 Job 종류
- DB 조건부 UPDATE 기반 작업권 선점
- `processing_token` 기반 오래된 작업자 차단
- 재시도 대기와 stale 작업 복구
- 공통 dispatcher, coordinator, recovery scheduler
- 플랫폼 스레드 4개와 bounded queue 100개의 전용 실행기
- 참가가능지역 원본 저장과 Job의 1:1 연결
- 참가가능지역 처리 결과의 원자적 확정
- 참가가능지역 기존 데이터의 Job 이관
- 이후 readiness API가 Job 상태를 집계할 수 있는 조회 포트

### 제외

- 일반 공고, 면허제한, 업종 원본을 공통 Job으로 옮기는 작업
- Airflow DAG 변경
- readiness HTTP API 구현(MAT-36)
- 업종 snapshot staging과 publish
- 기초금액, 첨부파일, AI 작업 구현
- 관리자 수동 재처리 UI
- 원본 보존 기간을 실제 삭제 배치로 구현하는 작업

## 3. 왜 Job과 원본을 분리하는가

### 3.1 Job은 실행 장부다

Job은 다음 질문에 답한다.

- 이 요청은 이미 접수됐는가?
- 지금 처리 가능한가?
- 어느 서버가 처리권을 가지고 있는가?
- 몇 번째 처리 시도인가?
- 다음 재시도 시각은 언제인가?
- 전체 몇 건 중 몇 건이 성공·실패했는가?
- Airflow가 다음 단계로 넘어가도 되는가?

Job에는 JSON 원문을 넣지 않는다. recovery scheduler는 작은 Job row만 읽고 처리할 ID만 실행기에 제출한다.

### 3.2 도메인 Source Payload는 외부 원본 증거다

참가가능지역 원본 테이블은 다음 내용을 보존한다.

- 어떤 나라장터 API operation을 호출했는가
- 어떤 요청 파라미터를 보냈는가
- 실제 응답 JSON은 무엇인가
- 언제 가져왔는가
- window 수집인지 공고 단건 repair인지
- 단건 요청이면 원본 공고번호와 차수는 무엇인가

원본에는 작업권, 재시도 횟수, 다음 재시도 시각을 저장하지 않는다.

### 3.3 결과 테이블은 서비스 데이터다

`bid_notice_participation_regions`는 원본을 매번 해석하지 않고 조회·필터·추천에 사용하는 결과다. 각 결과 row는 `source_payload_id`를 유지하여 어떤 원본에서 만들어졌는지 추적한다.

## 4. 실제 데이터 예시

Airflow가 10:00~10:29 참가가능지역 API 두 페이지를 수집했다고 가정한다.

### 4.1 수집 실행

`nara_collection_runs`

| id | collection_run_key | window_start | window_end | status |
|---:|---|---|---|---|
| 200 | `20260713_1000_1029` | 10:00 | 10:29 | RUNNING |

`nara_collection_run_operations`

| id | collection_run_id | operation | status | total_count |
|---:|---:|---|---|---:|
| 801 | 200 | PARTICIPATION_REGION | RUNNING | 0 |

### 4.2 처리 Job

`nara_source_payload_processing_jobs`

| id | payload_type | request_key | run_id | collection_operation | page_no | status | attempt |
|---:|---|---|---:|---|---:|---|---:|
| 5001 | PARTICIPATION_REGION | `pr:200:1` | 200 | PARTICIPATION_REGION | 1 | RECEIVED | 0 |
| 5002 | PARTICIPATION_REGION | `pr:200:2` | 200 | PARTICIPATION_REGION | 2 | RECEIVED | 0 |

`request_key`는 중복 접수를 막는 식별자다. 사람이 보기에 API와 실행 정보를 일부 포함할 수 있지만, 애플리케이션은 문자열을 파싱하지 않고 `payload_type`, `collection_run_id`, `collection_operation`, `page_no` 구조화 컬럼을 사용한다.

### 4.3 참가가능지역 원본

`bid_notice_participation_region_source_payloads`

| id | processing_job_id | source | operation | request_scope | payload_json |
|---:|---:|---|---|---|---|
| 7001 | 5001 | NARA | 참가가능지역조회 | WINDOW | `{ pageNo: 1, items: [...] }` |
| 7002 | 5002 | NARA | 참가가능지역조회 | WINDOW | `{ pageNo: 2, items: [...] }` |

Job 5001과 원본 7001은 1:1이다. Job이 실행 상태를 관리하고, 처리기는 Job ID로 참가가능지역 원본을 찾아 읽는다.

### 4.4 처리 결과

Job 5001 원본에 정상 99건과 형식 오류 1건이 있었다고 가정한다.

`bid_notice_participation_regions`

```text
정상 99건 저장
source_payload_id = 7001
```

`bid_notice_participation_region_failures`

```text
오류 1건 저장
source_payload_id = 7001
item_index = 37
error_code = REQUIRED_FIELD_MISSING
raw_item_json = {...}
```

Job 5001의 최종 상태:

```text
status = PARTIALLY_PROCESSED
item_count = 100
succeeded_item_count = 99
failed_item_count = 1
excluded_item_count = 0
```

WINDOW 응답에는 이번 collection run에 속하지 않는 공고가 포함될 수 있다. 이 경우 범위 밖 item은 성공이나 실패가 아니라 `excluded_item_count`로 기록한다.

```text
원문 item_count = 100
이번 run 정상 반영 = 20
데이터 오류 = 0
범위 밖 제외 = 80

status = PROCESSED
succeeded_item_count = 20
failed_item_count = 0
excluded_item_count = 80
```

`20 + 0 <= 100`처럼 이유를 알 수 없는 차이를 허용하지 않고 `20 + 0 + 80 = 100`으로 모든 원본 item의 처리 결과를 설명한다.

## 5. DB 설계

### 5.1 공통 Job 테이블

새 Flyway migration에서 `nara_source_payload_processing_jobs`를 만든다.

주요 컬럼:

```text
id
payload_type
request_key
collection_run_id
collection_operation
page_no
status
processing_token
processing_started_at
processing_attempt_count
next_retry_at
item_count
succeeded_item_count
failed_item_count
excluded_item_count
processed_at
error_message
created_at
updated_at
deleted_at
```

`payload_type`은 공통 coordinator가 처리기를 선택하는 값이다.

```text
현재: PARTICIPATION_REGION
후속: BID_NOTICE_LIST, LICENSE_LIMIT, INDUSTRY_MASTER, BASE_AMOUNT 등
```

원본 테이블의 `operation`은 나라장터에서 호출한 API 종류를 뜻한다. Job의 `payload_type`과 의미가 다르므로 두 값을 구분한다.

### 5.2 처리 상태

공통 Job 상태는 다음 여섯 개다.

| 상태 | 의미 |
|---|---|
| RECEIVED | Job과 원본이 저장됐지만 처리권을 잡지 않은 상태 |
| PROCESSING | 한 worker가 token으로 처리권을 가진 상태 |
| RETRY_WAIT | 일시적 실패 후 다음 재시도 시각을 기다리는 상태 |
| PROCESSED | 모든 대상 item을 정상 반영한 상태 |
| PARTIALLY_PROCESSED | 정상 item과 데이터 오류 item이 함께 있는 상태 |
| FAILED | 정상 반영 item이 없거나 최대 재시도를 소진한 상태 |

지역명 매칭 결과인 `MATCHED_EXACT`, `UNMATCHED`, `NEEDS_REVIEW`와 Job 처리 상태는 별개다. 매칭되지 않은 지역도 원문 item을 정상적으로 처리한 결과일 수 있다.

### 5.3 DB 제약조건

- `request_key`는 UNIQUE, NOT NULL, blank 금지
- `processing_attempt_count`와 count 컬럼은 음수 금지
- `PROCESSING`이면 token과 시작 시각 필수
- `RETRY_WAIT`이면 `next_retry_at` 필수
- `PROCESSED`, `PARTIALLY_PROCESSED`이면 네 count가 모두 존재하고 `item_count = succeeded + failed + excluded`가 성립
- `PROCESSED`이면 실패 건수 0
- `PARTIALLY_PROCESSED`이면 성공·실패 건수가 모두 1 이상
- `collection_run_id`와 `collection_operation`은 함께 존재하거나 함께 null
- 참가가능지역 원본의 `processing_job_id`는 UNIQUE, NOT NULL
- 원본의 `processing_job_id`는 Job을 참조하고 `ON DELETE RESTRICT`
- window page Job은 `(collection_run_id, collection_operation, page_no)` 활성 row 기준 UNIQUE

`excluded_item_count`는 원문에는 있지만 현재 Job의 처리 범위에서 의도적으로 제외한 item 수다. `request_scope`를 Job에 복제하지 않으면서 WINDOW 범위 밖 item과 처리 누락을 구분한다.

Job과 원본은 같은 감사 수명을 가진다. 한쪽만 지우지 않으며, 삭제 정책을 구현할 때 Job과 원본을 같은 작업에서 정리한다.

DB FK는 `원본 없는 Job`까지 직접 막지는 못한다. 공통 Job 하나가 참가가능지역, 공고, 업종처럼 서로 다른 원본 테이블 중 하나와 연결되는 구조라 단일 FK로 반대 방향을 표현할 수 없기 때문이다.

따라서 보장 범위를 다음처럼 나눈다.

- DB: Job 없는 원본 금지, 한 Job에 같은 도메인 원본이 둘 이상 연결되는 것 금지
- ingest 트랜잭션: Job과 원본을 항상 함께 생성하고 어느 한쪽이 실패하면 전체 rollback
- handler: payload type에 해당하는 원본이 없으면 영구 처리 실패로 기록
- 검증 테스트: 정상 ingest 경로에서 orphan Job이 생성되지 않음을 확인

### 5.4 인덱스

용도별로 작은 partial index를 둔다.

```text
UNIQUE(request_key)

(status, created_at, id)
WHERE status = 'RECEIVED' AND deleted_at IS NULL

(status, next_retry_at, id)
WHERE status = 'RETRY_WAIT' AND deleted_at IS NULL

(status, processing_started_at, id)
WHERE status = 'PROCESSING' AND deleted_at IS NULL

(collection_run_id, collection_operation, status)
WHERE collection_run_id IS NOT NULL AND deleted_at IS NULL
```

복구 스케줄러와 readiness 집계가 전체 원본 JSON 테이블을 훑지 않도록 하기 위한 인덱스다.

### 5.5 기존 참가가능지역 데이터 이관

기존 원본 row마다 Job을 한 건 생성한 뒤 `processing_job_id`로 연결한다.

- 기존 `request_key`, collection run, operation, 상태, count, 오류 정보는 Job으로 이동
- 기존 terminal row의 `excluded_item_count`는 `item_count - succeeded_item_count - failed_item_count`로 backfill
- `request_params`, `payload_json`, `fetched_at`, request scope, 원본 공고번호는 원본 테이블에 유지
- 기존 terminal 상태는 같은 공통 상태로 보존
- 연결되지 않은 원본이 0건인지 migration 마지막에 검증
- 검증 후 원본 테이블에서 실행 상태용 중복 컬럼을 제거

과거 데이터가 존재하는 환경에서도 중간에 Job 없는 원본이 노출되지 않도록 하나의 migration 트랜잭션으로 수행한다.

## 6. 처리 흐름과 트랜잭션 경계

### 6.1 원본 접수 트랜잭션

```text
BEGIN
1. request_key로 Job INSERT ON CONFLICT DO NOTHING
2. 신규 Job이면 참가가능지역 원본 INSERT
3. 중복이면 기존 Job과 연결 원본 조회
COMMIT
4. 신규 Job만 AFTER_COMMIT 이벤트 발행
```

Job만 저장되고 원본이 없는 상태 또는 원본만 저장되고 Job이 없는 상태를 만들지 않는다. 동시에 같은 `request_key`가 들어오면 DB UNIQUE 제약이 한 요청만 신규로 만든다.

API 응답은 기존 계약을 유지한다.

- `sourcePayloadId`: 도메인 원본 ID
- `status`: 연결된 Job 상태
- `duplicate`: 기존 request key 여부

외부 호출자가 공통 Job ID를 알아야 할 요구가 없으므로 응답에 Job ID는 추가하지 않는다.

### 6.2 실행기 제출

commit 이후 실행기에는 JSON이 아니라 `jobId` 하나만 제출한다.

```text
HTTP 요청 thread
-> commit
-> AFTER_COMMIT listener
-> bounded queue에 jobId를 가진 작은 Runnable 제출
```

queue가 가득 차거나 서버가 commit 직후 종료돼도 Job은 `RECEIVED`로 DB에 남는다. recovery scheduler가 다시 제출한다.

`TaskRejectedException`은 AFTER_COMMIT listener 경계에서 잡아 로그와 metric으로 남긴다. 원본과 Job 저장은 이미 성공했으므로 HTTP 요청을 저장 실패처럼 응답하지 않는다.

### 6.3 작업권 선점

worker가 실행을 시작한 시점에 DB에서 Job을 선점한다.

```sql
UPDATE nara_source_payload_processing_jobs
SET status = 'PROCESSING',
    processing_token = :newToken,
    processing_started_at = :now,
    processing_attempt_count = processing_attempt_count + 1,
    next_retry_at = NULL
WHERE id = :jobId
  AND 처리 가능한 상태
RETURNING *;
```

처리 가능한 상태:

- `RECEIVED`
- 재시도 시각이 지난 `RETRY_WAIT`
- timeout을 넘긴 stale `PROCESSING`

여러 서버가 동시에 같은 Job을 제출해도 한 UPDATE만 row를 반환한다. row를 받지 못한 worker는 아무 작업 없이 종료한다.

### 6.4 파싱과 계산

원본 JSON 파싱과 지역명 매칭은 긴 DB 트랜잭션 밖에서 수행한다.

```text
Job claim
-> 참가가능지역 handler 선택
-> processing_job_id로 원본 조회
-> JSON 파싱
-> collection run 대상 공고 필터링
-> 지역명 매칭
-> 저장할 결과와 실패 목록 생성
```

외부 API 호출은 하지 않는다. DB connection을 잡은 채 JSON 파싱과 계산을 수행하지 않는다.

### 6.5 결과 확정 트랜잭션

```text
BEGIN
1. Job ID + processing_token + PROCESSING 조건으로 row lock
2. 조건이 맞으면 참가가능지역 결과 upsert
3. item 실패 기록 upsert
4. Job을 PROCESSED / PARTIALLY_PROCESSED / FAILED로 변경
5. token과 processing_started_at 제거
COMMIT
```

결과 저장과 Job 최종 상태는 같은 트랜잭션이다. 결과는 저장됐는데 Job이 `PROCESSING`으로 남거나, Job은 완료됐는데 결과가 없는 상태를 만들지 않는다.

stale Job을 다른 worker가 새 token으로 가져갔다면 이전 worker는 1번 검증에 실패한다. 이전 worker는 결과를 쓰지 않고 종료한다.

## 7. 실패와 재시도

### 7.1 item 데이터 오류

필수 필드 누락이나 잘못된 형식처럼 같은 원본을 다시 처리해도 결과가 달라지지 않는 오류는 재시도하지 않는다.

- 정상 item은 결과 테이블에 저장
- 잘못된 item은 참가가능지역 failure 테이블에 저장
- 이번 collection run 범위 밖 item은 failure를 만들지 않고 `excluded_item_count`로 집계
- 정상 item이 있으면 `PARTIALLY_PROCESSED`
- 정상 item이 하나도 없으면 `FAILED`

### 7.2 일시적 시스템 오류

DB 일시 장애, lock timeout 등 다시 시도할 가치가 있는 오류는 현재 시도 횟수를 확인한다.

```text
attempt < maxAttempts
-> RETRY_WAIT
-> next_retry_at = now + retryDelay

attempt >= maxAttempts
-> FAILED
```

예상하지 못한 RuntimeException은 로그를 남기고 제한된 횟수만 재시도한다. 무한 재시도하지 않는다.

### 7.3 처리 중 서버 종료

Job은 `PROCESSING`과 token, 시작 시각을 DB에 남긴다. 시작 시각이 payload type의 timeout을 넘으면 recovery scheduler가 후보로 다시 제출한다. 새 worker가 새 token으로 선점하며, 이전 token은 결과를 확정할 수 없다.

### 7.4 설정

참가가능지역은 현재 검증된 기본값을 사용한다.

```text
worker concurrency = 4
queue capacity = 100
processing timeout = 5분
retry delay = 1분 고정
max attempts = 3
recovery interval = 1분
recovery batch size = 100
```

값은 payload type별 정책 객체로 제공하여 이후 첨부파일이나 AI 작업이 다른 설정을 사용할 수 있게 한다.

## 8. 공통 처리 코드 구조

### 공통 영역

```text
NaraSourcePayloadJobCoordinator
-> claim
-> payload_type에 맞는 handler 선택
-> handler 실행
-> 결과 확정 또는 재시도 기록

NaraSourcePayloadJobHandler
-> supports(payloadType)
-> prepare(claim): 트랜잭션 밖 파싱·계산
-> finalize(claim, preparedResult): token 검증 후 도메인 결과 저장

NaraSourcePayloadJobRecoveryScheduler
-> payload type별 policy로 후보 조회
-> 공통 dispatcher에 jobId 제출
```

### 참가가능지역 영역

기존 parser, matcher, collection run 범위 필터, 도메인 upsert 로직은 유지한다. 다음 책임만 공통 구조로 옮긴다.

- 상태 확인
- 작업권 선점
- processing token 검증
- 재시도 시각과 시도 횟수
- stale recovery
- 최종 Job 상태 확정

처리기 선택은 거대한 `when` 문 대신 Spring이 주입한 handler 목록을 `payload_type`으로 찾는다. 같은 type handler가 0개 또는 2개 이상이면 명확한 내부 오류로 실패시킨다.

## 9. 실행기 설계

현재 virtual-thread `SimpleAsyncTaskExecutor`를 source payload 전용 `ThreadPoolTaskExecutor`로 교체한다.

```text
core pool size = 4
max pool size = 4
queue capacity = 100
task = jobId를 가진 작은 Runnable
```

이 대기열은 네트워크 connection 대기열이 아니라 JVM 내부의 처리 작업 대기열이다. 대기 중인 task는 DB connection을 잡지 않는다. worker가 실제로 task를 꺼낸 뒤 claim할 때만 짧게 DB를 사용한다.

queue 제출 거부는 데이터 실패가 아니다. Job을 `RECEIVED`로 유지하고 recovery가 다시 제출한다.

## 10. Readiness와 operation complete 연결

MAT-37은 readiness HTTP API를 만들지 않지만, MAT-36이 다음 집계를 공통 Job에서 읽을 수 있게 조회 포트를 제공한다.

```text
collection_run_id = 200
collection_operation = PARTICIPATION_REGION
```

집계 기준:

- pending: RECEIVED + PROCESSING + RETRY_WAIT
- processed: PROCESSED
- partiallyProcessed: PARTIALLY_PROCESSED
- failed: FAILED
- terminal: PROCESSED + PARTIALLY_PROCESSED + FAILED

Airflow는 pending이 0이 될 때까지 기다린다.

- `PARTIALLY_PROCESSED`만 존재하면 operation complete를 호출할 수 있다. 정상 결과와 item 실패가 모두 보존된다.
- `FAILED`가 하나라도 존재하면 readiness는 처리 종료 사실과 실패 count를 함께 반환한다. Airflow는 operation complete를 호출하지 않고 DAG를 실패시킨다.

## 11. 논리적 구현 순서

### Slice 1. Job 스키마와 참가가능지역 데이터 이관

- 공통 Job enum과 데이터 모델
- Job 테이블, 제약조건, partial index
- 참가가능지역 원본 `processing_job_id` 1:1 연결
- 기존 참가가능지역 row의 Job backfill
- backfill count와 orphan 검증

### Slice 2. 공통 claim과 recovery 기반

- Job claim port와 jOOQ adapter
- conditional UPDATE RETURNING
- token 소유권 검증
- retry wait, failed, terminal 상태 변경
- payload type별 policy
- 공통 recovery candidate 조회

### Slice 3. 공통 실행 흐름과 참가가능지역 handler

- `ThreadPoolTaskExecutor` 4/100 구성
- 공통 dispatcher와 coordinator
- 현재 지원 종류의 handler 등록 검증
- 기존 parser·scope filter·matcher를 재사용한 참가가능지역 처리
- token 검증, 참가가능지역 결과, 실패 item, Job 완료의 원자적 확정
- 결과 확정 rollback 뒤 별도 짧은 transaction에서 retry wait 또는 failed 기록
- queue rejection은 commit 이후 event 경계에서 로그를 남기고 DB recovery에 맡김

### Slice 4. 참가가능지역 ingest 연결

- 공통 Job의 request key만 멱등성 기준으로 사용
- 신규 Job과 연결 원문 JSON을 같은 transaction에서 저장
- 중복 Job은 processing job id로 기존 원문 JSON을 조회
- 삭제된 Job의 request key 재사용 거부
- 기존 request key 응답 멱등성 유지
- AFTER_COMMIT 이벤트의 payload를 jobId로 변경
- API 응답 계약 유지

### Slice 5. 제거

- 실행 가능한 세로 흐름을 만들기 위해 기존 범위를 Slice 3에 통합한다.

### Slice 6. 복구, 집계, 회귀 검증

- 공통 recovery scheduler
- readiness용 Job 상태 집계 port
- 기존 collection run complete 조회가 Job 기준을 사용할 수 있도록 준비
- 다중 인스턴스 선점, stale worker, 중복 ingest, queue rejection 테스트
- jOOQ code generation과 전체 회귀 테스트

## 12. 테스트 계획

### DB와 동시성

- 같은 request key 동시 ingest 시 Job 1건, 원본 1건만 생성
- 같은 jobId 동시 claim 시 한 worker만 token 획득
- stale Job을 새 worker가 선점한 뒤 이전 token으로 결과 저장 불가
- 잘못된 상태·token 조합을 DB CHECK가 거부
- 같은 run operation page 중복 생성 거부
- DB가 Job 없는 원본과 동일 Job의 중복 참가가능지역 원본을 거부
- 정상 ingest 서비스 경로에서 원본 없는 Job이 남지 않음
- handler가 원본 없는 Job을 영구 실패로 확정
- terminal 데이터 처리 결과에서 `성공 + 실패 + 제외 = 원문 item 수`가 항상 성립

### 트랜잭션

- 원본 insert 실패 시 Job도 rollback
- 결과 upsert 실패 시 Job terminal 변경도 rollback
- Job terminal 변경 실패 시 결과와 failure 저장도 rollback
- duplicate ingest는 새 이벤트를 발행하지 않음

### 상태 전이

- 정상 전부 성공: PROCESSED
- WINDOW 원문 중 일부만 처리 대상: 제외 건수를 명시하고 PROCESSED
- 정상과 데이터 오류 혼합: PARTIALLY_PROCESSED
- 정상 0건과 데이터 오류: FAILED
- 일시적 오류와 남은 시도: RETRY_WAIT
- 최대 시도 소진: FAILED
- terminal Job 재제출: skipped

### 복구와 실행기

- RECEIVED Job recovery 제출
- retry 시각 전 RETRY_WAIT 제외
- retry 시각이 지난 RETRY_WAIT 제출
- timeout 전 PROCESSING 제외
- stale PROCESSING 제출
- queue가 가득 차도 Job 상태와 원본 보존

### 회귀

- 참가가능지역 window 범위 필터 유지
- 지역 exact/alias/unmatched 결과 유지
- item failure 원본과 index 유지
- 기존 ingest HTTP response shape 유지
- collection run 참가가능지역 완료 흐름 회귀

## 13. 구현 중 보고할 기술 결정

각 slice 구현 전후에 다음 내용을 사용자에게 설명한다.

- 실제 추가·변경할 파일과 책임
- 적용한 DB 제약조건과 사용되는 인덱스
- 트랜잭션 시작·종료 지점
- 동시 요청에서 한 worker만 성공하는 이유
- 실패·재시도·복구 데이터 예시
- 테스트로 증명할 불변식
- 블로그/학습 기록으로 남길 가치가 있는 판단

## 14. 후속 이슈

공통 Job 기반이 참가가능지역에서 검증된 뒤 별도 child issue로 진행한다.

1. 일반 공고 원본을 공통 Job으로 이전
2. 면허제한 원본을 비동기 Job 처리로 이전
3. 업종 snapshot을 Job + staging + publish 구조로 이전
4. 기초금액과 첨부파일 수집 추가
5. MAT-36 readiness API를 공통 Job 집계에 연결

## 15. 블로그/학습 기록 후보

이번 설계는 다음 글의 핵심 사례가 된다.

```text
외부 API 원본 보존과 비동기 실행 상태를 왜 분리했는가
-> 관계형 DB로 durable job queue를 만드는 방법
-> UPDATE RETURNING으로 다중 서버 작업권을 선점하는 방법
-> processing token으로 늦게 끝난 worker를 차단하는 방법
-> 긴 JSON 처리와 짧은 트랜잭션을 분리하는 방법
-> 부분 성공, 재시도, stale recovery를 하나의 상태 모델로 표현한 방법
```
