# MAT-38 공고 목록 원문 처리를 공통 비동기 Job으로 이전

```yaml
status: approved
readiness: ready
active_track: MAT-38-bid-notice-list-common-processing-job
linear_issue: MAT-38
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

일반 공고 목록 원문 처리에서 사용하던 전용 상태 관리, worker 선점, 재시도, 복구 코드를 제거하고 MAT-37에서 만든 공통 나라장터 원문 처리 Job을 사용한다.

```text
Airflow 원문 전달
-> 공통 Job + 공고 목록 원문을 같은 transaction에서 저장
-> HTTP 접수 완료
-> commit 이후 jobId를 공통 실행기에 제출
-> 공통 worker가 DB에서 처리권 선점
-> transaction 밖에서 JSON 파싱
-> 짧은 transaction에서 공고, 실패 기록, Job 상태를 함께 확정
-> Airflow는 Job 집계를 확인한 뒤 BID_NOTICE_LIST 완료 요청
```

이번 작업은 공고 파싱 규칙을 새로 만드는 작업이 아니다. 기존 공고 목록 처리에서 검증된 파서, 공고 upsert, 실패 기록, Collection Run 공고 연결 규칙을 그대로 보존하고 실행 장부만 공통 Job으로 이전한다.

## 1. 해결하려는 문제

현재 일반 공고 목록 원문 테이블 `bid_notice_source_payloads`는 다음 책임을 함께 가지고 있다.

- 나라장터 요청 조건과 원문 JSON 보존
- 처리 상태와 시도 횟수 관리
- 처리권 token과 시작 시각 관리
- 재시도 시각과 최종 처리 건수 관리

반면 참가가능지역은 이미 다음처럼 분리됐다.

```text
nara_source_payload_processing_jobs
-> 처리권, 상태, 재시도, 처리 건수

bid_notice_participation_region_source_payloads
-> 요청 조건과 나라장터 원문 JSON
```

공고 목록만 전용 실행 구조를 유지하면 기초금액, 첨부파일, AI 처리 같은 후속 작업이 추가될 때마다 claim, recovery, retry 코드를 반복하게 된다. MAT-38에서는 일반 공고 목록도 공통 Job 계약에 맞춘다.

## 2. 범위

### 포함

- 공통 Job 종류에 `BID_NOTICE_LIST` 추가
- `bid_notice_source_payloads`와 공통 Job의 1:1 연결
- Job과 원문을 하나의 짧은 transaction에서 멱등 저장
- 기존 공고 파서와 upsert를 공통 handler에서 재사용
- 공고 결과와 Job 최종 상태의 원자적 확정
- 공통 재시도, 처리권 token, stale recovery 적용
- BID_NOTICE_LIST 완료 판단을 공통 Job 집계 기준으로 변경
- 기존 일반 공고 전용 비동기 처리 및 복구 경로 제거

### 포함하지 않음

- Airflow DAG 변경
- MAT-36 readiness HTTP API
- 면허제한의 공통 Job 이전
- 관리자 수동 재처리 API와 repair DAG
- 나라장터 파싱 필드 추가 또는 공고 도메인 변경
- 물품·용역 수집 확대
- 동시 실행 수와 DB pool 기본값 변경

## 3. 반드시 유지할 기존 동작

### 3.1 중복 접수

`requestKey`가 처음이면 Job과 원문을 새로 저장한다. 같은 키가 다시 오면 기존 Job과 원문을 반환하고 `duplicate=true`로 응답한다.

```text
첫 요청  -> 201 Created, duplicate=false, 비동기 이벤트 발행
재요청   -> 200 OK, duplicate=true, 기존 결과 반환, 이벤트 미발행
```

중복 HTTP 요청은 수동 재처리 명령이 아니다. 최종 실패 Job도 같은 원문 접수 API로 자동 재실행하지 않는다.

### 3.2 파싱과 공고 저장

- `NaraBidNoticePayloadParser`의 envelope/item 파싱 규칙을 유지한다.
- 정상 공고는 기존 source key 기준으로 upsert한다.
- Collection Run 요청이면 정상 파싱된 공고를 `nara_collection_run_notices`에 기록한다.
- item 단위 오류는 기존 실패 테이블에 원문 item과 함께 기록한다.
- 동일 원문 재처리는 공고와 실패 기록을 중복 생성하지 않아야 한다.

### 3.3 오류 분류

- item 데이터 오류: 정상 item을 보존하고 최종 상태를 계산한다.
- envelope 전체 오류처럼 같은 원문을 다시 읽어도 해결되지 않는 오류: 즉시 `FAILED`로 확정한다.
- DB 연결 실패처럼 다시 시도하면 해결될 수 있는 오류: 공통 Job을 `RETRY_WAIT`로 전환한다.
- 최대 처리 시도 횟수는 기존 공통 정책대로 3회다.

## 4. 이번 이전에서 바로잡을 동작

### 4.1 정상 반영 0건은 부분 성공이 아니다

기존 `SourcePayloadPageWriter`는 item 실패가 하나라도 있으면 성공 건수와 관계없이 부분 성공으로 계산할 수 있다. 공통 Job의 표준 상태는 다음과 같다.

| 정상 반영 | item 실패 | Job 상태 |
|---:|---:|---|
| 100 | 0 | `PROCESSED` |
| 99 | 1 | `PARTIALLY_PROCESSED` |
| 0 | 100 | `FAILED` |

정상 반영 결과가 없는 페이지는 수집 누락으로 이어질 수 있으므로 BID_NOTICE_LIST 완료를 허용하지 않는다.

### 4.2 공고가 일부 저장돼도 모든 페이지 상태를 확인한다

현재 완료 코드는 `nara_collection_run_notices`에 공고가 한 건이라도 있으면 다른 페이지의 처리 상태를 확인하지 않고 완료할 수 있다. 변경 후에는 공고 수와 관계없이 해당 run의 BID_NOTICE_LIST Job 전체를 먼저 집계한다.

```text
RECEIVED / PROCESSING / RETRY_WAIT 존재
-> 아직 처리 중이므로 완료 거부

FAILED 존재
-> 빠진 페이지가 있을 수 있으므로 완료 거부

PROCESSED / PARTIALLY_PROCESSED만 존재
-> 완료 가능
```

개별 item 실패만 있는 `PARTIALLY_PROCESSED`는 완료를 허용하되 Collection Run operation은 `PARTIALLY_FAILED`로 기록한다.

### 4.3 공고 0건 실행 규칙은 유지한다

공고 목록이 비어 있다는 사실만으로는 실제 API 결과가 0건이었는지 원문 전달을 빠뜨렸는지 알 수 없다.

따라서 BID_NOTICE_LIST 0건 완료는 다음을 모두 만족해야 한다.

- 이번 run에 연결된 공고 목록 Job이 한 건 이상 존재
- 모든 Job이 `PROCESSED`
- 모든 Job의 `item_count` 합계가 0

보강 작업의 빈 실행 규칙과 혼동하지 않는다. 참가가능지역과 면허제한은 기반 공고가 0건이면 원문 없이 완료할 수 있지만 BID_NOTICE_LIST는 정상 처리된 빈 원문이 필요하다.

## 5. 목표 데이터 구조

### 5.1 공통 Job

기존 `nara_source_payload_processing_jobs`를 그대로 사용하고 `payload_type`에 `BID_NOTICE_LIST`를 허용한다.

Job에는 다음 실행 정보가 있다.

- `request_key`
- `collection_run_id`, `collection_operation`, `page_no`
- `status`
- `processing_token`, `processing_started_at`
- `processing_attempt_count`, `next_retry_at`
- `item_count`, 성공·실패·제외 건수
- `processed_at`, `error_message`

BID_NOTICE_LIST는 원문 item을 다른 run 범위 때문에 제외하지 않으므로 정상 처리에서는 `excluded_item_count=0`을 사용한다.

### 5.2 공고 목록 원문 테이블

`bid_notice_source_payloads`에는 원문 보존에 필요한 값만 남긴다.

유지:

- source, operation, collection mode
- request key와 request params
- payload JSON과 fetched time
- 원문에서 계산한 item count
- Collection Run 연결 정보
- 생성·수정·삭제 시각

최종 구조에 추가:

- `processing_job_id BIGINT NOT NULL`
- 공통 Job FK와 1:1 unique 제약

제거:

- `status`, `processed_at`, `error_message`
- `processing_token`, `processing_started_at`
- `processing_attempt_count`, `next_retry_at`
- `succeeded_item_count`, `failed_item_count`
- 위 컬럼에 딸린 index와 check constraint

처리 상태의 유일한 원천은 공통 Job이다. 다만 이 최종 구조는 한 번에 적용하지 않는다. 첫 migration에서는 `processing_job_id`를 nullable로 추가하고 기존 실행 상태 컬럼을 유지한다. 애플리케이션이 공통 Job만 사용하도록 전환된 뒤 마지막 migration에서 `NOT NULL`로 강화하고 기존 컬럼을 제거한다.

### 5.3 단계적 migration

DB 구조는 `Expand -> Migrate -> Contract` 순서로 전환한다. 각 단계가 끝날 때 애플리케이션은 컴파일되고 해당 단계의 테스트를 통과해야 한다.

```text
V17 Expand
-> 공통 Job DB 제약에 BID_NOTICE_LIST 허용
-> bid_notice_source_payloads.processing_job_id nullable 추가
-> FK와 1:1 unique 제약 추가
-> 기존 실행 상태 컬럼과 기존 코드는 유지

애플리케이션 Migrate
-> 접수, 비동기 처리, 완료 판단을 공통 Job 기준으로 이전
-> 기존 컬럼이 물리적으로 남아 있어도 실행 상태의 원천으로 읽지 않음

V18 Contract
-> processing_job_id가 없는 원문이 있는지 검사
-> 있으면 migration 중단 후 별도 이관
-> 모두 연결됐으면 processing_job_id NOT NULL 적용
-> 기존 실행 상태 컬럼, index, check constraint 제거
```

현재 환경에는 기존 원문 데이터가 없으므로 별도 backfill은 구현하지 않는다. 그렇더라도 V17은 기존 행의 존재만으로 실패하지 않으며 기존 구조를 파괴하지 않는다. 실제 데이터 유실 가능성이 생기는 검사는 기존 컬럼을 제거하는 V18에서 수행한다.

## 6. 애플리케이션 처리 흐름

### 6.1 접수 transaction

```text
BEGIN
requestKey 기준 공통 Job insert-if-absent
신규 Job이면 processing_job_id를 포함해 공고 목록 원문 저장
중복 Job이면 연결된 기존 원문 조회
Job과 원문의 신규/중복 결과가 어긋나면 내부 오류
COMMIT
신규 Job만 AFTER_COMMIT 이벤트 발행
```

WINDOW 요청은 `collectionRunId`, `collectionOperation=BID_NOTICE_LIST`, 양의 `pageNo`를 필수로 검증한다. 같은 run의 같은 operation/page를 다른 request key로 중복 저장하지 못하게 공통 Job unique index를 그대로 사용한다.

기존 외부 응답의 `id`, `requestKey`, `status`, `duplicate` 모양은 유지한다. 응답의 상태는 공통 Job 상태를 사용한다.

### 6.2 비동기 실행과 처리권

공통 dispatcher에는 JSON이 아니라 `jobId`만 제출한다. 공통 coordinator가 다음 순서로 실행한다.

```text
jobId 수신
-> DB 조건부 UPDATE로 processing token 획득
-> BID_NOTICE_LIST handler 선택
-> 원문 조회와 JSON 파싱
-> 결과 확정기 호출
```

처리 가능한 상태는 공통 정책을 그대로 따른다.

- `RECEIVED`
- 재시도 시각이 지난 `RETRY_WAIT`
- 처리 제한 시간 5분을 넘긴 `PROCESSING`

### 6.3 transaction 밖에서 결과 준비

BID_NOTICE_LIST handler의 준비 단계에서는 긴 transaction을 열지 않는다.

```text
processing_job_id로 원문 조회
-> 기존 parser 실행
-> 정상 공고 upsert command 준비
-> item failure command 준비
-> Collection Run 공고 key 준비
-> 최종 상태 계산에 필요한 건수 준비
```

이 단계에서는 공고, 실패 기록, Job 상태를 DB에 쓰지 않는다. 오래된 worker가 처리권을 잃은 뒤 결과를 먼저 써버리는 것을 방지하기 위해 실제 쓰기는 확정 단계에서만 한다.

### 6.4 짧은 결과 확정 transaction

별도 finalizer Bean에 `REQUIRES_NEW` transaction을 둔다.

```text
현재 jobId + processingToken으로 Job row lock
-> token이 다르면 아무 결과도 쓰지 않고 종료
-> 정상 공고 upsert
-> Collection Run 공고 연결 기록
-> item 실패 기록
-> 공통 Job 최종 상태와 처리 건수 저장
-> COMMIT
```

어느 쓰기든 실패하면 공고 결과와 Job 완료가 함께 rollback된다. coordinator는 rollback 이후 공통 실패 서비스로 `RETRY_WAIT` 또는 `FAILED`를 별도 transaction에서 기록한다.

## 7. 완료 판단

BID_NOTICE_LIST 완료 처리는 원문 테이블의 상태 컬럼을 읽지 않는다. `collection_run_id + BID_NOTICE_LIST`로 공통 Job을 집계한다.

필요한 집계:

- 전체 Job 수
- pending: `RECEIVED + PROCESSING + RETRY_WAIT`
- processed
- partially processed
- failed
- item count와 failed item count 합계

완료 규칙:

| 조건 | 결과 |
|---|---|
| pending > 0 | 완료 거부 |
| failed > 0 | 완료 거부 |
| 정상 공고 0건이고 Job 0건 | 완료 거부 |
| 정상 공고 0건이고 모든 Job이 정상 빈 원문 | `COMPLETED` |
| 부분 성공 Job 존재 | 완료 허용, operation `PARTIALLY_FAILED` |
| 모두 정상 | operation `COMPLETED` |

`source_payload_count`는 공통 Job 전체 건수를 사용한다. 공고 수는 기존 `nara_collection_run_notices` 기준을 유지한다.

## 8. 제거할 구식 경로

공통 handler 연결과 회귀 검증이 끝나면 일반 공고 전용 실행 구성요소를 제거한다.

- 전용 claim service와 처리 port/command/result
- 전용 processing service와 dispatcher/listener
- 전용 recovery service와 scheduler
- 전용 실패 상태 recorder
- 원문 테이블 상태 enum과 상태 변경 쿼리

기존 파서, 공고 persistence port, Collection Run 공고 기록, 실패 row 저장 기능은 삭제 대상이 아니다. 공통 handler와 finalizer에서 재사용하거나 책임에 맞게 이름과 위치만 정리한다.

구식 경로와 공통 경로가 동시에 같은 공고 원문을 처리할 수 있는 상태를 남기지 않는다.

## 9. 구현 Slice

### Slice 1. DB와 공통 Job 계약 확장

- V17 Expand migration으로 공통 Job DB 제약에 `BID_NOTICE_LIST` 허용
- `processing_job_id`를 nullable로 추가하고 공통 Job FK와 1:1 unique 제약 구성
- 원문 테이블의 기존 실행 상태 컬럼, index, check constraint 유지
- 기존 행이 있어도 V17이 적용되고 데이터와 기존 컬럼이 보존되는지 검증
- jOOQ 모델을 갱신한 뒤 기존 애플리케이션 전체 컴파일 유지

### Slice 2. 멱등 접수 경로 이전

- 애플리케이션의 공통 Job 유형에 `BID_NOTICE_LIST` 추가
- Job과 원문을 한 transaction에서 저장
- 중복이면 기존 Job과 원문 반환
- 신규 Job만 commit 이후 공통 dispatcher에 제출
- WINDOW page 번호와 Collection Run 문맥 검증
- 기존 HTTP 응답 계약 유지
- 전환 중인 기존 DB 컬럼에 필요한 초기값은 스키마 호환을 위해서만 기록하고 처리 상태 판단에는 사용하지 않음

### Slice 3. 공고 목록 공통 handler와 finalizer

- `BID_NOTICE_LIST` 정책과 handler 등록
- 기존 파서 결과를 준비 결과로 변환
- token 검증 뒤 공고·실패·Job 상태 원자 저장
- 0건 성공/부분 성공/전체 실패 상태 계산
- 공통 retry와 stale recovery 연결

### Slice 4. Collection Run 완료 판단 이전

- BID_NOTICE_LIST 공통 Job readiness 집계
- pending/최종 실패가 있으면 완료 거부
- 부분 성공 operation 상태와 오류 요약 반영
- 정상적인 빈 공고 실행 규칙 보존

### Slice 5. 구식 처리 경로 제거와 회귀 정리

- 일반 공고 전용 dispatcher, claim, recovery 제거
- 남은 참조와 중복 상태 모델 제거
- V18 Contract migration에서 연결되지 않은 원문이 있으면 명시적으로 실패
- 모든 원문의 Job 연결을 확인한 뒤 `processing_job_id NOT NULL` 적용
- 원문 테이블의 기존 실행 상태 컬럼, 관련 index와 check constraint 제거
- 문서와 KDoc을 공통 Job 기준으로 정리
- 전체 테스트와 정적 검증

각 Slice의 구체적인 클래스 분할과 파일 목록은 구현자가 현재 코드 구조를 확인해 제안한다. 다만 승인된 상태 의미, transaction 경계, 완료 정책은 변경하지 않는다. 구현 중 jOOQ 생성 모델 변경으로 다음 Slice까지 컴파일을 미루는 방식은 허용하지 않는다. Slice 경계가 컴파일 가능한 단위를 만들지 못하면 인접한 작업을 같은 Slice로 합쳐서라도 해당 Slice 종료 시 컴파일과 집중 테스트가 통과해야 한다.

## 10. 테스트 기준

### 접수와 DB 제약

- 첫 요청은 Job과 원문을 각각 한 건 저장하고 `duplicate=false`
- 동일 requestKey 재요청은 같은 Job과 원문을 반환하고 `duplicate=true`
- 동시 중복 요청도 DB row 하나로 수렴
- 원문 저장 실패 시 Job도 rollback
- Job과 원문의 신규/중복 결과 불일치 시 내부 오류
- WINDOW page 번호 누락, 문자열, 0, 음수 거부
- 같은 run/operation/page 중복 방지
- V17 적용 전 기존 원문이 있어도 행과 기존 실행 상태 컬럼 보존
- V17 이후 `processing_job_id`가 없는 기존 원문을 일시적으로 허용
- V18 적용 시 연결되지 않은 원문이 있으면 파괴적 변경 전 migration 거부
- 모든 원문이 Job과 연결됐으면 V18에서 `NOT NULL` 적용과 기존 실행 상태 컬럼 제거

### 처리와 상태

- 모든 item 성공 -> `PROCESSED`
- 정상/실패 혼합 -> `PARTIALLY_PROCESSED`
- 정상 반영 0건 -> `FAILED`
- envelope 전체 오류 -> 재시도 없이 `FAILED`
- 일시적인 시스템 오류 -> `RETRY_WAIT`, 최대 3회
- 오래된 `PROCESSING`은 새 token으로 재선점
- 이전 token은 공고와 Job 상태를 변경하지 못함
- 결과 저장 중 오류가 나면 공고·실패·Job 완료가 함께 rollback

### 완료 판단

- pending Job이 있으면 BID_NOTICE_LIST 완료 거부
- FAILED Job이 있으면 완료 거부
- 일부 공고가 이미 저장돼도 다른 페이지 실패를 놓치지 않음
- 부분 성공만 있으면 완료 허용, operation `PARTIALLY_FAILED`
- Job 없이 공고 0건 완료 요청은 거부
- 성공한 빈 원문 Job이 있고 item 합계 0이면 완료
- 완료 요청 재호출은 기존 terminal operation을 멱등 반환

### 회귀와 전체 검증

- 기존 공고 parser 테스트 유지
- 공고 upsert와 실패 기록 테스트 유지
- Controller 응답과 보안 테스트 유지
- 공통 Job claim/recovery 동시성 테스트 재사용
- 각 Slice에서 `./gradlew clean compileKotlin`
- `./gradlew ktlintCheck`
- 관련 집중 테스트
- `./gradlew test`
- `git diff --check`

## 11. 구현 완료 조건

- 일반 공고 원문 처리 상태가 공통 Job 한 곳에만 존재한다.
- 공고 목록 원문 테이블은 원문 보존 책임만 가진다.
- 기존 파싱과 공고 저장 결과가 회귀하지 않는다.
- 정상 반영 0건과 페이지 전체 실패가 Collection Run 완료를 막는다.
- 개별 item 실패는 정상 공고를 보존하고 부분 실패로 추적된다.
- queue 제출 유실, 서버 재시작, stale worker를 공통 recovery와 token이 처리한다.
- 구식 일반 공고 전용 worker/recovery 경로가 남아 있지 않다.
