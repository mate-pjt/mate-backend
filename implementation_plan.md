# MAT-39 면허제한 원문 처리를 공통 비동기 Job으로 이전

```yaml
status: approved
readiness: ready
active_track: MAT-39-license-limit-common-processing-job
linear_issue: MAT-39
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

면허제한 원문을 HTTP 요청 안에서 즉시 정규화하는 기존 흐름을 제거하고, MAT-37에서 만든 공통 나라장터 원문 처리 Job을 사용한다.

```text
Airflow가 면허제한 원문 전달
-> 공통 Job + 면허제한 원문을 같은 짧은 transaction에서 저장
-> HTTP는 접수 결과를 즉시 응답
-> commit 이후 jobId를 공통 실행기에 제출
-> worker가 DB에서 처리권을 선점
-> transaction 밖에서 원문 파싱과 WINDOW 범위 필터 계산
-> 짧은 transaction에서 제한그룹, 요건, 허용업종, 공고-업종 색인과 Job 상태를 함께 확정
-> Airflow가 LICENSE_LIMIT 완료 요청
-> backend가 모든 Job의 완료 여부를 확인한 뒤 공고별 HAS_ROWS / NO_ROWS / FETCH_FAILED 확정
```

이번 작업은 면허제한 도메인을 다시 설계하지 않는다. 기존 제한그룹 OR, 그룹 내부 요건 AND, 허용업종 OR, 업종 매칭과 공고-업종 색인 규칙은 그대로 유지한다.

## 1. 해결하려는 문제

현재 `BidNoticeLicenseLimitSourcePayloadIngestionService`는 한 HTTP 요청에서 다음 작업을 모두 수행한다.

1. 원문 JSON 저장
2. JSON 파싱
3. Collection Run 대상 공고 필터링
4. 제한그룹·요건·허용업종 저장
5. 공고-업종 검색 색인 갱신
6. 원문 테이블에 최종 상태와 처리 건수 저장
7. 최종 정규화 건수를 Airflow에 응답

이 구조에서는 DB 쓰기와 파싱 시간이 HTTP 응답 시간에 포함되고, 서버가 처리 중 종료되면 공통 복구 흐름을 사용할 수 없다. 또한 원문 보존 테이블이 처리 상태와 재시도 책임까지 함께 가진다.

목표 구조에서는 책임을 다음처럼 나눈다.

```text
nara_source_payload_processing_jobs
-> 처리 상태, 처리권 token, 시도 횟수, 재시도 시각, 처리 건수

bid_notice_license_limit_source_payloads
-> 나라장터 요청 조건과 원문 JSON 보존

면허제한 정규화 테이블
-> 제한그룹, 요건, 허용업종, 실패 항목, 공고-업종 색인
```

## 2. 범위

### 포함

- 공통 Job 종류에 `LICENSE_LIMIT` 추가
- 면허제한 원문과 공통 Job의 1:1 연결
- Job과 원문을 하나의 transaction에서 멱등 저장
- 신규 Job만 commit 이후 공통 실행기에 제출
- 기존 면허제한 parser와 WINDOW 범위 필터 재사용
- 기존 제한그룹·요건·허용업종·공고-업종 색인 저장 규칙 재사용
- 면허제한 결과와 Job 최종 상태를 같은 transaction에서 확정
- 공통 처리권 token, 최대 3회 재시도, stale Job 복구 적용
- `LICENSE_LIMIT complete`를 공통 Job 집계 기준으로 변경
- 원문 테이블의 중복 처리 상태 컬럼과 동기 처리 경로 제거
- 비동기 접수 계약에 맞게 응답 단순화

### 포함하지 않음

- Airflow DAG와 readiness HTTP API 변경
- 관리자 수동 재처리와 repair DAG
- 면허제한 파싱 규칙이나 AND/OR 도메인 규칙 변경
- 업종 마스터 또는 업종 대분류 정책 변경
- 참가가능지역과 공고 목록 공통 Job 구조 재설계
- 기초금액·첨부파일·AI 처리 추가
- worker 수, 대기열 크기, DB pool 기본값 변경

## 3. 반드시 유지할 기존 동작

### 3.1 BID_NOTICE와 WINDOW 요청

- `BID_NOTICE`는 특정 공고번호와 차수의 면허제한을 처리한다.
- `WINDOW`는 Airflow가 조회한 시간 범위의 여러 공고를 한 페이지로 전달한다.
- WINDOW 원문에 현재 Collection Run 대상이 아닌 공고가 섞여 있을 수 있다.
- 범위 밖 정상 item은 원문에는 남기되 성공이나 실패로 세지 않는다.

```text
원문 item 100건
현재 run 대상 정상 item 20건
대상 item 실패 2건
범위 밖 item 78건

Job item_count              = 100
Job succeeded_item_count    = 20
Job failed_item_count       = 2
Job excluded_item_count     = 78
```

### 3.2 도메인 저장

- 서로 다른 제한그룹은 OR이다.
- 같은 제한그룹 안의 제한순번은 AND다.
- 한 요건의 허용업종 목록은 OR 후보다.
- 업종 코드를 우선 매칭하고, 코드가 없을 때 이름을 사용한다.
- 매칭하지 못한 원문 조건도 버리지 않는다.
- 정상 매칭된 업종은 `bid_notice_industries`에 `LICENSE_LIMIT` 출처로 연결한다.
- 같은 원문을 재처리해도 정규화 row와 실패 row가 중복 생성되지 않는다.

### 3.3 오류 의미

| 상황 | 처리 결과 |
|---|---|
| 모든 대상 item 정상 반영 | `PROCESSED` |
| 정상 item과 item 단위 오류가 함께 존재 | `PARTIALLY_PROCESSED` |
| 정상 반영 item이 0건 | `FAILED` |
| envelope 구조 오류처럼 같은 원문으로 해결되지 않는 오류 | 즉시 `FAILED` |
| DB 연결 오류처럼 다시 시도하면 해결될 수 있는 오류 | `RETRY_WAIT` |

개별 item 오류는 정상 데이터를 버리지 않는다. 반면 페이지 전체가 `FAILED`이면 빠진 데이터가 있을 수 있으므로 Collection Run 완료를 허용하지 않는다.

## 4. 확정한 API 계약

기존 URL과 HTTP 200 응답은 유지한다.

```http
POST /internal/v1/nara/bid-notice-license-limits/source-payloads/ingest
```

응답은 정규화 완료 결과가 아니라 접수 결과를 의미한다.

유지:

- `sourcePayloadId`
- `requestKey`
- `status`
- `receivedItemCount`
- `succeededItemCount`
- `failedItemCount`
- `duplicate`

제거:

- `normalizedGroupCount`
- `normalizedRequirementCount`
- `normalizedAllowedIndustryCount`
- `indexedIndustryCount`

신규 요청은 일반적으로 다음처럼 응답한다.

```json
{
  "sourcePayloadId": 41,
  "requestKey": "nara-license-limit:window:202607151000:page=1",
  "status": "RECEIVED",
  "receivedItemCount": 100,
  "succeededItemCount": 0,
  "failedItemCount": 0,
  "duplicate": false
}
```

중복 요청이면 새 이벤트를 발행하지 않고 기존 Job과 원문을 반환한다. 내부 Job이 `PROCESSING` 또는 `RETRY_WAIT`이면 외부 응답에서는 아직 처리 중이라는 의미의 `RECEIVED`로 표현한다. 완료된 Job은 기존 최종 상태와 처리 건수를 반환한다.

## 5. 데이터 구조와 migration

운영 면허제한 원문 데이터는 없다고 확정했다. 기존 행을 임의 변환하거나 삭제하는 backfill은 만들지 않는다.

### 5.1 Expand migration

첫 migration은 현재 코드가 계속 컴파일되고 실행될 수 있는 구조만 추가한다.

- 공통 Job의 `payload_type` 제약에 `LICENSE_LIMIT` 허용
- `bid_notice_license_limit_source_payloads.processing_job_id BIGINT NULL` 추가
- 공통 Job FK `ON DELETE RESTRICT`
- 원문 한 건과 Job 한 건의 1:1 unique 제약 추가
- 기존 상태와 처리 건수 컬럼은 유지

이 단계에서 애플리케이션 enum에 `LICENSE_LIMIT`을 먼저 추가하면 handler가 없는 유형 때문에 registry 시작 검증이 실패할 수 있다. enum, policy, handler는 실행 경로가 완성되는 같은 Slice에서 추가한다.

### 5.2 Contract migration

애플리케이션이 공통 Job만 사용하도록 전환된 뒤 최종 migration을 적용한다.

먼저 `processing_job_id IS NULL`인 원문이 있는지 검사한다. 한 건이라도 있으면 명시적인 오류로 migration을 중단한다.

그다음:

- `processing_job_id NOT NULL`
- 기존 `status`, `processed_at`, `error_message` 제거
- 기존 `succeeded_item_count`, `failed_item_count` 제거
- 위 컬럼의 index와 check constraint 제거
- 원문 자체의 `item_count`는 snapshot metadata로 유지
- request key, Collection Run 연결, 요청 조건, 원문 JSON, 실패 row는 유지

최종 상태의 유일한 원천은 공통 Job이다.

## 6. 접수 흐름

접수 service는 하나의 짧은 transaction에서 다음 순서로 실행한다.

```text
입력값 검증
-> WINDOW이면 LICENSE_LIMIT operation row 잠금
-> operation이 PENDING인지 확인
-> requestKey로 기존 Job 확인
-> 신규면 공통 Job 저장
-> 같은 transaction에서 면허제한 원문 저장 + processing_job_id 연결
-> Job과 원문의 신규/중복 결과 정합성 확인
-> 신규 Job ID 이벤트 발행
-> commit
-> AFTER_COMMIT listener가 공통 dispatcher에 jobId 제출
```

### 6.1 입력 검증

- `BID_NOTICE`: `bidNtceNo`, `bidNtceOrd` 필수
- `WINDOW`: `collectionRunId`, `collectionOperation=LICENSE_LIMIT` 필수
- `WINDOW`: `requestParams.pageNo`는 1 이상의 정수 필수
- collection run ID와 operation은 항상 함께 전달
- 완료된 operation에는 새 원문 접수 거부

`pageNo` 검증은 같은 run과 operation의 같은 페이지를 다른 request key로 중복 저장하는 일을 막기 위해 필요하다.

### 6.2 멱등성과 불일치 방어

- `requestKey`의 소유자는 공통 Job이다.
- 처음 요청만 Job과 원문을 생성하고 이벤트를 발행한다.
- 중복 요청은 기존 Job에 연결된 원문을 조회한다.
- Job만 있고 원문이 없거나, 원문이 다른 Job을 가리키면 내부 정합성 오류로 중단한다.
- soft-delete된 Job의 request key는 자동으로 되살리거나 재사용하지 않는다.
- 실행 대기열 제출이 거부돼도 HTTP 접수는 성공으로 유지한다. Job은 `RECEIVED`로 남고 공통 recovery가 다시 제출한다.

## 7. 비동기 처리 흐름

### 7.1 공통 policy

`LicenseLimitSourcePayloadJobPolicy`를 등록하고 기존 공통 설정을 사용한다.

- 처리 제한 시간: 5분
- 재시도 간격: 1분
- 최대 처리 시도: 3회
- 한 번의 복구 조회: 100건

값은 기존 `SourcePayloadProperties`를 사용하며 이번 작업에서 기본값을 바꾸지 않는다.

### 7.2 prepare 단계

worker가 Job 처리권을 얻은 뒤 transaction 없이 다음을 준비한다.

1. `processing_job_id`로 면허제한 원문 조회
2. 원문 envelope와 item 파싱
3. WINDOW이면 현재 Collection Run 공고 키 조회
4. 대상 정상 item, 대상 실패 item, 범위 밖 item 분리
5. finalizer에 넘길 정규화 command 또는 batch failure 결과 생성

원문이 없거나 handler가 다른 결과 종류를 받으면 재시도로 해결되지 않으므로 영구 실패로 분류한다.

### 7.3 finalize 단계

별도 Bean의 `REQUIRES_NEW` transaction에서 다음을 원자적으로 처리한다.

```text
jobId + processingToken으로 Job row 잠금
-> 현재 worker의 처리권이 유효한지 확인
-> 제한그룹·요건·허용업종·실패 row 저장
-> 공고-업종 색인 갱신
-> 성공·실패·제외 건수 검증
-> 같은 transaction에서 Job 최종 상태 저장
-> commit
```

이미 timeout 후 새 worker가 Job을 재선점했다면 이전 token의 worker는 아무 결과도 저장하지 않고 종료한다. 도메인 결과 저장이나 Job 완료 중 하나라도 실패하면 transaction 전체를 rollback하고 공통 failure service가 별도 transaction에서 재시도 상태를 기록한다.

기존 persistence의 DB 조회와 upsert SQL은 최대한 재사용하되, 원문 테이블 상태를 갱신하는 책임은 제거한다.

## 8. 완료 처리

### 8.1 기반 공고가 있는 실행

Airflow가 `LICENSE_LIMIT complete`를 호출하면 먼저 공통 Job을 집계한다.

| Job 집계 | 완료 요청 |
|---|---|
| Job 0건 | 거부 |
| `RECEIVED`, `PROCESSING`, `RETRY_WAIT` 존재 | 거부 |
| `FAILED` 존재 | 거부 |
| `PROCESSED`만 존재 | 완료 |
| `PARTIALLY_PROCESSED` 존재, `FAILED` 없음 | 부분 실패로 완료 |

readiness를 통과한 뒤에만 공고별 상태를 확정한다.

- 제한그룹 row 존재: `HAS_ROWS`
- 해당 공고의 실패 row 존재: `FETCH_FAILED`
- row와 실패가 모두 없음: `NO_ROWS`
- 같은 공고에 정상 row와 실패가 함께 있으면 정상 결과를 보존하고 `HAS_ROWS` 우선

operation 결과:

- 모든 Job `PROCESSED`: `COMPLETED`
- `PARTIALLY_PROCESSED` 존재: `PARTIALLY_FAILED`
- `sourcePayloadCount`: 공통 Job 수
- `failedCount`: 공통 Job의 실패 item 합계

### 8.2 기반 공고가 0건인 실행

공고 목록 operation이 정상적으로 0건 완료됐다면 보강 대상도 없다. 면허제한 원문이나 Job을 요구하지 않고 `totalCount=0`, `fetchedCount=0`으로 완료한다.

## 9. transaction과 동시성 경계

### 접수 transaction

Job, 원문, Collection Run operation 잠금만 포함한다. JSON 파싱과 정규화는 포함하지 않는다.

### 준비 단계

원문 파싱과 범위 계산을 수행한다. DB connection을 오래 점유하는 transaction을 열지 않는다.

### 최종 확정 transaction

현재 processing token을 검증하고 도메인 결과와 Job 최종 상태를 함께 저장한다. DB 읽기와 쓰기만 포함하며 외부 API 호출은 하지 않는다.

### 중복 worker

여러 worker가 같은 jobId를 받아도 조건부 UPDATE로 한 worker만 token을 얻는다. timeout 후 재선점된 Job은 새 token만 완료할 수 있다.

### 완료와 신규 접수의 경쟁

WINDOW 원문 접수와 operation complete가 같은 operation row를 잠근다. 완료가 확정된 뒤 늦게 도착한 원문을 받아들이거나, 접수 중인 원문을 누락한 채 완료하는 경쟁을 막는다.

## 10. 구현 순서

### Slice 1. DB 확장 계약

- 공통 Job DB 유형에 `LICENSE_LIMIT` 허용
- 면허제한 원문에 nullable `processing_job_id` 추가
- FK와 1:1 unique 제약 추가
- PostgreSQL migration 계약 테스트 추가
- 기존 코드와 전체 컴파일 유지

### Slice 2. 실행 가능한 공통 Job 경로 완성

registry가 불완전한 상태로 시작되지 않도록 아래 항목을 한 Slice에서 완성한다.

- 애플리케이션 `NaraSourcePayloadType.LICENSE_LIMIT`
- 면허제한 Job policy
- prepared result와 preparation service
- handler와 token 기반 finalizer
- Job + 원문 멱등 접수 service
- commit 이후 이벤트 listener와 공통 dispatcher 연결
- WINDOW pageNo 및 operation 잠금 검증
- 비동기 접수 응답 단순화

### Slice 3. 완료 판단을 공통 Job으로 이전

- `LICENSE_LIMIT` readiness 조회 추가
- pending·최종 실패 Job이 있으면 완료 거부
- 부분 성공 Job은 `PARTIALLY_FAILED`로 완료
- 공고별 `HAS_ROWS`, `NO_ROWS`, `FETCH_FAILED` 기존 규칙 유지
- 공고 0건 보강 작업 정상 완료 유지
- 완료 재호출의 기존 멱등 응답 유지

### Slice 4. 구식 상태와 동기 경로 제거

- 연결되지 않은 원문 존재 시 중단하는 Contract migration
- `processing_job_id NOT NULL`
- 원문 상태·처리 건수 컬럼과 관련 제약·index 제거
- 동기 parsing/normalize 호출 경로 제거
- 원문 상태 갱신 port와 중복 상태 모델 정리
- 기존 parser, 정규화 SQL, 실패 row 저장은 유지

### Slice 5. 통합 검증과 문서 정합성

- 실제 PostgreSQL migration 검증
- HTTP 응답이 worker 완료 전에 반환되는 비동기 경계 검증
- 동시 중복 접수와 operation 잠금 검증
- 같은 Job의 다중 worker 선점 검증
- token 만료 worker의 결과 저장 방지 검증
- 부분 성공, 전체 실패, 범위 밖 item 건수 검증
- 공통 recovery와 최대 3회 재시도 검증
- Collection Run 완료 판단 회귀 검증
- Swagger/KDoc과 장기 문서의 동기 처리 표현 최신화

## 11. 테스트 기준

### 접수

- 신규 요청은 Job과 원문을 하나씩 저장하고 이벤트 한 번 발행
- 중복 요청은 기존 결과를 반환하고 이벤트 미발행
- Job 또는 원문 한쪽만 존재하면 오류
- 원문 저장 실패 시 Job도 rollback
- soft-delete된 request key 재사용 거부
- WINDOW pageNo 누락·문자열 오류·0·음수 거부
- 완료된 LICENSE_LIMIT operation에 신규 원문 접수 거부
- worker를 멈춰도 HTTP 응답이 먼저 반환됨

### 처리와 복구

- 모든 item 성공은 `PROCESSED`
- 일부 item 실패는 `PARTIALLY_PROCESSED`
- 정상 반영 0건은 `FAILED`
- batch failure는 재시도 없이 `FAILED`
- 일시적 DB 실패는 `RETRY_WAIT`
- 최대 3회 이후 `FAILED`
- 오래 멈춘 Job 재선점
- 이전 token의 결과 저장 거부
- 범위 밖 item은 excluded count로 기록

### 완료

- Job 0건, pending Job, FAILED Job에서 완료 거부
- 일부 공고 결과가 있어도 다른 페이지 Job이 FAILED면 완료 거부
- 부분 성공 Job은 정상 결과를 보존하고 operation `PARTIALLY_FAILED`
- 모든 Job 성공 시 `COMPLETED`
- 기반 공고 0건이면 Job 없이 0건 완료
- terminal operation 재호출은 기존 결과와 `duplicate=true`

### 회귀

- 제한그룹 OR, 그룹 내부 AND, 허용업종 OR 유지
- 코드·이름 기반 업종 매칭 유지
- 공고-업종 색인 멱등성 유지
- 참가가능지역과 공고 목록 공통 Job 처리 회귀 없음
- 전체 테스트와 coverage 기준 통과

## 12. 검증 명령

구현 단계에서는 변경 범위에 맞는 집중 테스트를 먼저 실행한 뒤 전체 검증으로 확장한다.

```bash
./gradlew clean compileKotlin
./gradlew test --tests '*LicenseLimit*'
./gradlew test --tests '*NaraSourcePayloadJob*'
./gradlew ktlintCheck
./gradlew test
./gradlew jacocoTestCoverageVerification
git diff --check
.agents/bin/workflow check
```

## 13. 참고 문서

- `mate-docs/docs/domain/bid-notice-license-limit.md`
- `mate-docs/docs/architecture/nara-source-payload-processing-jobs.md`
- `mate-docs/docs/architecture/source-payload-policy.md`
- `mate-docs/docs/decisions/ADR-0005-window-collection-run-pattern.md`
- `mate-docs/docs/decisions/ADR-0006-backend-owned-async-source-payload-processing.md`
- MAT-37 공통 Job 구현
- MAT-38 공고 목록 공통 Job 이전 구현과 테스트

## 14. 승인 결과

이 계획은 다음 결정을 반영해 승인됐다.

- 면허제한 정규화 규칙은 유지하고 실행 구조만 공통 Job으로 이전
- 운영 원문 데이터가 없으므로 backfill 없이 orphan 검증 후 Contract 적용
- 접수 응답에서 정규화 상세 건수 4개 제거
- 개별 item 일부 실패는 결과를 보존하고 완료 가능
- 페이지 전체 실패는 Collection Run 완료 불가

2026-07-15 사용자 승인을 받았으며, 구현 workflow는 이 계획을 기준으로 Slice별 상세 구현 전략을 제시한 뒤 구현한다.
