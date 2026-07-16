# MAT-36 Collection Run Operation Readiness API

```yaml
status: approved
readiness: ready
active_track: MAT-36-collection-run-readiness-api
linear_issue: MAT-36
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

Backend에는 이미 collection run과 operation별 공통 Job 상태를 집계하는 기능이 있다. 이번 작업은 새 처리 엔진을 만들지 않고, 이 집계 결과를 Airflow가 완료 요청 전에 조회할 수 있는 read-only internal API로 노출한다.

```text
Airflow가 operation의 모든 원문 page 전달
-> readiness API 호출
-> Backend가 수집 실행/operation 등록 여부 확인
-> 공통 Job 상태와 item 수 집계
-> operation별 0건 규칙 적용
-> pending/failed/readyToComplete 응답

Airflow 판단
-> pending > 0: Sensor 대기
-> pending = 0, failed > 0: DAG 실패, complete 호출 안 함
-> pending = 0, failed = 0, readyToComplete = true: complete 호출
```

`readyToComplete`는 성공 여부가 아니라 모든 비동기 처리가 끝나 최종 판단이 가능한지를 뜻한다. 유효한 수집 범위에서는 전체 실패 Job이 있어도 모든 Job이 terminal이면 `readyToComplete=true`이며, Airflow는 별도의 `failedPayloadCount`를 보고 DAG를 실패시킨다. 다만 기준 공고가 0건인 보강 operation에 Job이 존재하면 정상 수집 범위가 아니라 데이터 흐름 불변식 위반이므로 C006으로 거부한다.

## 1. 해결하려는 문제

`BID_NOTICE_LIST`, `LICENSE_LIMIT`, `PARTICIPATION_REGION` 원문 접수는 공통 Job worker가 비동기로 처리한다. 원문 저장 HTTP 응답의 `RECEIVED`는 안전한 접수만 뜻하며 정규화 완료를 뜻하지 않는다.

현재 Airflow가 원문 전달 직후 complete API를 호출하면 Backend는 내부 readiness 검사를 통과하지 못한 요청을 HTTP 400으로 거부한다. 이 응답을 polling 신호로 사용하면 실제 입력 오류와 정상적인 처리 대기가 섞인다.

따라서 Airflow는 complete API와 분리된 조회 API로 상태를 확인해야 한다. complete API는 계속 최종 상태 확정과 동시성 방어의 권위 있는 경계로 남는다.

## 2. 범위

### 포함

- collection run + operation 기준 readiness 조회 internal API
- `BID_NOTICE_LIST`, `LICENSE_LIMIT`, `PARTICIPATION_REGION` 공통 지원
- 기존 `NaraSourcePayloadJobReadinessPort`와 jOOQ 집계 재사용
- 수집 실행 존재 여부와 operation 등록 여부 확인
- operation별 정상 0건 규칙 반영
- 기준 공고 0건인 보강 operation의 Job 존재를 readiness와 complete 모두 C006으로 거부
- pending, processed, partially processed, failed Job 수 응답
- 전체 item 수와 실패 item 수 응답
- application service에서 `readyToComplete` 계산
- controller, service, persistence 계약 테스트
- 실제 PostgreSQL 기반 집계 회귀 테스트

### 포함하지 않음

- Airflow Sensor 구현: MAT-45
- 공통 Job 선점, 재시도, 복구 변경
- complete API의 기존 멱등 응답 계약 변경
- operation 자동 완료
- DB 테이블 또는 Flyway migration 추가
- 관리자 재처리 UI
- 기초금액 등 아직 공통 Job 유형이 아닌 operation 추가

## 3. 기존 동작에서 재사용할 것

### 3.1 공통 Job 집계

`NaraSourcePayloadProcessingJobPersistenceAdapter.findReadiness()`가 이미 다음 값을 계산한다.

- `totalCount`
- `pendingCount`
- `processedCount`
- `partiallyProcessedCount`
- `failedCount`
- `terminalCount`
- `itemCount`
- `failedItemCount`

`pendingCount`는 `RECEIVED`, `PROCESSING`, `RETRY_WAIT`를 포함한다. `terminalCount`는 `PROCESSED`, `PARTIALLY_PROCESSED`, `FAILED`를 포함한다.

이번 작업에서는 이 SQL을 복제하지 않는다. HTTP 응답 이름만 Airflow가 이해하기 쉬운 `sourcePayloadCount`, `pendingPayloadCount` 형태로 변환한다.

### 3.2 complete의 최종 방어

readiness 조회와 complete 호출 사이에 늦은 원문 접수가 생길 수 있으므로 readiness 응답은 snapshot이다. 기존 complete 흐름의 collection run/operation 잠금과 readiness 재검사를 제거하지 않는다.

```text
readiness=true
-> 늦은 원문 접수 또는 다른 상태 변화 가능
-> complete가 transaction 안에서 다시 검사
-> 조건이 달라졌으면 완료 거부
```

이중 확인은 중복이 아니라 조회와 상태 변경 사이의 경쟁 조건을 막는 방어다.

## 4. API 계약

### 4.1 Endpoint

```http
GET /internal/v1/nara/collection-runs/{collectionRunId}/operations/{operation}/readiness
```

- 성공 상태: `200 OK`
- 응답 wrapper: `CommonResponse<NaraCollectionRunOperationReadinessResponse>`
- request body 없음
- path variable의 `operation`은 기존 `NaraCollectionRunOperation` enum을 사용

### 4.2 Response

```json
{
  "isSuccess": true,
  "data": {
    "collectionRunId": 101,
    "operation": "BID_NOTICE_LIST",
    "sourcePayloadCount": 3,
    "pendingPayloadCount": 1,
    "processedPayloadCount": 2,
    "partiallyProcessedPayloadCount": 0,
    "failedPayloadCount": 0,
    "itemCount": 200,
    "failedItemCount": 0,
    "readyToComplete": false
  }
}
```

외부 응답에는 내부 검산용 `terminalCount`를 노출하지 않는다. application service에서 `pending + terminal == total`을 검산하는 데 사용한다.

### 4.3 상태 의미

| 상태 | API 의미 | Airflow 동작 |
|---|---|---|
| pending 1건 이상 | 아직 처리 중 | Sensor 대기 |
| pending 0, failed 1건 이상 | 처리는 끝났지만 page 전체 실패 존재 | DAG 실패, complete 호출 안 함 |
| pending 0, failed 0, partial 존재 | 정상 item과 실패 item이 모두 저장됨 | complete 호출 |
| pending 0, failed 0, 전부 processed | 정상 완료 준비 | complete 호출 |

## 5. Operation별 0건 규칙

### 5.1 BID_NOTICE_LIST

공고가 정상적으로 0건이어도 나라장터의 0건 원문 payload 한 건은 Backend에 전달된다.

```text
sourcePayloadCount = 0
-> 수집 자체가 수행되지 않았으므로 readyToComplete=false

sourcePayloadCount >= 1
itemCount = 0
모든 Job terminal
-> 정상 빈 공고 실행, readyToComplete=true
```

### 5.2 LICENSE_LIMIT / PARTICIPATION_REGION

기준 공고가 0건이면 보강할 대상도 없으므로 원문 payload와 공통 Job이 모두 없어야 한다. 같은 collection run과 operation에 활성 Job이 하나라도 존재하면 호출 경로나 데이터 연결이 잘못된 모순 상태다. Job이 `PROCESSING`, `FAILED`, `PARTIALLY_PROCESSED`, `PROCESSED` 중 어떤 상태인지는 이 판단을 바꾸지 않는다.

```text
기준 공고 0건 + sourcePayloadCount 0
-> readyToComplete=true

기준 공고 0건 + sourcePayloadCount 1건 이상
-> readiness 조회 C006
-> complete 호출도 operation 상태 변경 전에 C006

기준 공고 1건 이상 + sourcePayloadCount 0
-> 외부 보강 API 수집이 수행되지 않음
-> readyToComplete=false

기준 공고 1건 이상 + sourcePayloadCount 1건 이상
-> 모든 Job이 terminal일 때 readyToComplete=true
```

`BID_NOTICE_LIST`의 item 0건 원문 Job은 실제 공고 목록 조회가 수행됐음을 증명하는 정상 데이터이므로 이 불변식의 대상이 아니다.

## 6. Application 구조

### 6.1 Input boundary

`application/port/input/bid/collectionrun`에 다음 계약을 둔다.

- `NaraCollectionRunOperationReadinessQuery`
  - `collectionRunId`
  - `operation`
- `NaraCollectionRunOperationReadinessResult`
  - API 응답에 필요한 집계값과 `readyToComplete`
- `NaraCollectionRunOperationReadinessUseCase`
  - `getReadiness(query)`

### 6.2 Output boundary

수집 실행과 operation 존재 여부, 기준 공고 수를 읽는 전용 read port를 둔다.

- `NaraCollectionRunOperationReadinessContextPort`
- `NaraCollectionRunOperationReadinessContext`
  - `collectionRunId`
  - `operation`
  - `noticeCount`

`NaraCollectionRunPersistenceAdapter`가 이 port를 구현한다. 공통 Job 상태는 기존 `NaraSourcePayloadJobReadinessPort`를 그대로 사용한다.

### 6.3 Service

`NaraCollectionRunService`가 readiness use case를 함께 구현한다.

```text
query 검증
-> readiness context 조회
-> 공통 Job 집계 조회
-> 집계 불변식 검증
-> operation별 0건 규칙 적용
-> result 반환
```

조회 전용이므로 기존 클래스의 `@Transactional(readOnly = true)` 경계를 사용하며 새 쓰기 transaction을 만들지 않는다.

## 7. 예외와 불변식

- `collectionRunId <= 0`: `C001 INVALID_INPUT_VALUE`
- 존재하지 않는 collection run: 기존 internal collection run 계약과 동일하게 `C001`
- 해당 run에 등록되지 않은 operation: `C001`
- path enum으로 해석할 수 없는 operation: Spring 입력 변환 오류를 기존 global handler가 `C001`로 변환
- `pendingCount + terminalCount != totalCount`: 저장 상태 계약이 깨진 내부 오류이므로 `C006`
- 음수 집계 또는 `failedItemCount > itemCount`: 내부 오류 `C006`

FAILED Job은 조회 API의 HTTP 오류가 아니다. 유효한 상태 조회 결과이므로 `200 OK`와 집계값을 반환한다.

## 8. DB와 jOOQ 전략

Flyway migration은 없다.

기존 Job 집계 SQL을 재사용하고, readiness context 조회에서는 다음만 확인한다.

1. 활성 collection run 존재
2. 해당 operation이 run에 등록됨
3. 해당 run에 연결된 기준 공고 수

soft-delete된 run, operation, Job, 공고 연결은 집계에서 제외한다. jOOQ generated record를 application 경계 밖으로 노출하지 않는다.

## 9. 테스트 계획

### Controller

- 세 operation path가 같은 response 계약으로 `200 OK`를 반환
- 응답이 `CommonResponse`로 감싸짐
- 잘못된 ID와 operation 입력 오류

### Service

- pending이 있으면 `readyToComplete=false`
- 모든 Job terminal이면 FAILED 포함 여부와 무관하게 `readyToComplete=true`
- FAILED와 PARTIALLY_PROCESSED 수를 구분
- BID_NOTICE_LIST source payload 0건은 false
- BID_NOTICE_LIST 성공한 item 0건 payload는 true
- 기준 공고 0건의 보강 operation은 payload 없이 true
- 기준 공고 0건인데 같은 보강 operation Job이 존재하면 상태와 관계없이 C006
- 기준 공고가 있는데 보강 payload가 없으면 false
- 집계 불변식 위반은 내부 오류

### Persistence

- run/operation/기준 공고 context 조회
- 다른 run과 다른 operation Job 제외
- soft-delete된 row 제외
- 상태별 Job 수와 item 합계 기존 회귀 검증

### 통합 회귀

- readiness가 false일 때 기존 complete가 계속 완료를 거부
- readiness가 true이고 실패 Job이 없을 때 complete 성공
- terminal FAILED가 있으면 readiness 조회는 성공하지만 complete는 계속 거부
- 기준 공고 0건이고 보강 Job도 0건이면 기존 정상 완료 규칙 유지
- 기준 공고 0건인데 보강 Job이 존재하면 readiness와 complete 모두 C006

## 10. 구현 순서

### 구현 Slice. Readiness 조회 수직 흐름

Slice label은 `mat-36-readiness-query-api`로 사용한다.

```text
GET readiness
-> query 검증
-> collection run/operation/기준 공고 context 조회
-> 기존 공통 Job readiness 집계
-> 집계 불변식 검증
-> operation별 0건 규칙 적용
-> CommonResponse 반환
```

이 Slice 안에서 다음을 함께 완성한다.

- query/result/use case 추가
- response DTO와 mapper 추가
- controller GET endpoint 추가
- collection run readiness context port/result 추가
- persistence adapter 조회 구현
- 기존 Job readiness port와 application service 조합
- operation별 0건 규칙과 불변식 검증
- complete의 공고 0건 보강 operation 최종 방어를 같은 불변식으로 통일
- Swagger/KDoc 정리
- 컴파일, Spring context와 기존 관련 테스트 회귀 확인

Controller만 먼저 만들고 실제 use case bean을 뒤 Slice에 추가하는 계층별 분리는 사용하지 않는다. Slice 종료 시 애플리케이션이 컴파일되고 실행 가능한 상태여야 한다.

별도 test workflow는 구현 결과를 독립적으로 분석하여 Controller, Service, Persistence, complete 회귀 시나리오를 보강한다. 장기 문서 정합성은 design/검토 단계의 Wiki Update Check에서 관리하며 구현 Slice 수를 늘리는 용도로 사용하지 않는다.

큰 기능은 여러 Slice로 나눌 수 있지만, 각 Slice는 다음 Slice의 bean이나 DB 구조가 있어야만 실행되는 상태를 남기지 않는다.

## 11. 검증

```bash
./gradlew clean compileKotlin
./gradlew test --tests '*NaraCollectionRun*Readiness*'
./gradlew test --tests '*NaraSourcePayloadProcessingJobPersistenceAdapterTest'
./gradlew ktlintCheck
./gradlew test
git diff --check
.agents/bin/workflow check
```

## 12. 완료 조건

- Airflow가 complete API를 polling 용도로 사용하지 않고 상태를 조회할 수 있다.
- 세 operation이 같은 HTTP 응답 계약을 사용한다.
- 기존 상태 집계 SQL과 complete 최종 방어가 유지된다.
- 공고 목록과 보강 operation의 서로 다른 0건 규칙이 테스트로 고정된다.
- 기준 공고 0건인 보강 operation에 활성 Job이 존재하면 readiness와 complete 모두 C006을 반환한다.
- FAILED는 조회 오류가 아니라 명시적인 상태값으로 전달된다.
- MAT-45 Airflow Sensor 구현에 필요한 필드가 모두 제공된다.
