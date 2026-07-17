# MAT-48 Source Payload Job Package And Naming Refactor

```yaml
status: approved
readiness: ready
active_track: MAT-48-source-payload-job-package-refactor
linear_issue: MAT-48
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

현재 backend의 나라장터 원문 처리 코드는 공통 Job 실행 엔진과 원문 종류별 구현이 여러 package에 섞여 있다. 특히 `application/service/nara/sourcepayloadjob`에는 공통 실행기뿐 아니라 공고 목록, 면허제한과 참가가능지역의 구체 Policy까지 함께 있고, 각 Job의 Handler, PreparationService, PreparedResult와 Finalizer는 도메인 package의 루트에 놓여 있다.

이번 작업은 동작을 바꾸지 않고 다음 구조로 책임과 이름을 재정렬한다.

```text
공통 실행 엔진
application/service/nara/sourcepayloadjob
-> 선점, 실행, 실패, 복구, Registry와 공통 계약만 유지

원문 종류별 실행 코드
application/service/bid/bidnoticelist/job
application/service/bid/licenselimit/job
application/service/bid/participationregion/job
-> Policy, Handler, PreparationService, PreparedResult, Finalizer를 함께 배치
```

공고 목록에만 남아 있는 일반적인 `sourcepayload`, `NaraSourcePayload`, `SourcePayloadIngestion` 이름은 `bidnoticelist`, `BidNoticeListSourcePayload`로 명확하게 바꾼다. 면허제한과 참가가능지역도 Job 실행 클래스의 접두사를 전체 도메인 이름과 일치시킨다.

이번 작업에서는 DB와 외부 계약을 바꾸지 않는다.

- Flyway migration 없음
- jOOQ schema 변경 없음
- HTTP URI 변경 없음
- 요청/응답 JSON field 변경 없음
- Job 상태 전이, 처리 token, 재시도, 복구와 transaction 경계 변경 없음

## 1. 해결하려는 문제

### 1.1 공통 엔진과 구체 Job 구현이 섞여 있다

현재 `application/service/nara/sourcepayloadjob`에는 다음 두 종류가 함께 있다.

```text
공통 실행 엔진
- NaraSourcePayloadJobCoordinator
- NaraSourcePayloadJobDispatcher
- NaraSourcePayloadJobClaimService
- NaraSourcePayloadJobFailureService
- NaraSourcePayloadJobRecoveryService
- Handler/Policy Registry

구체 Job 정책
- BidNoticeListSourcePayloadJobPolicy
- LicenseLimitSourcePayloadJobPolicy
- ParticipationRegionSourcePayloadJobPolicy
```

면허제한 Job 하나의 전체 흐름을 읽으려면 공통 package에서 Policy를 찾고, `bid/licenselimit`에서 Handler, PreparationService, PreparedResult와 Finalizer를 다시 찾아야 한다.

### 1.2 도메인 package 루트에 접수와 worker 실행 코드가 섞여 있다

예를 들어 `bid/licenselimit` 루트에는 다음 책임이 평평하게 놓여 있다.

```text
HTTP 원문 접수
- SourcePayloadIngestionService
- SourcePayloadIngestionMapper

worker 실행
- JobHandler
- PreparationService
- PreparedResult
- JobFinalizer

별도 조회
- CollectionTargetService
```

원문 접수와 비동기 worker 실행의 경계가 파일 목록에서 드러나지 않는다.

### 1.3 공고 목록만 이름이 지나치게 일반적이다

공고 목록 원문에는 다음 이름이 남아 있다.

```text
NaraSourcePayloadController
NaraSourcePayloadIngestionService
SourcePayloadIngestionPort
SourcePayloadInsertCommand
NaraBidNoticePayloadParser
SourcePayloadReceivedEventListener
```

이 이름들은 면허제한, 참가가능지역, 향후 기초금액과 첨부파일 원문이 함께 존재하는 코드베이스에서 무엇을 담당하는지 단독으로 설명하지 못한다.

### 1.4 다음 Job을 추가할 표준 위치가 선명하지 않다

MAT-41 기초금액, 이후 첨부파일과 AI 분석이 공통 Job 엔진을 사용하려면 다음 질문의 답이 미리 고정돼 있어야 한다.

- 공통 엔진에 무엇을 추가하는가?
- 원문 종류별 Policy와 Handler는 어디에 두는가?
- 파싱과 저장 준비 결과는 어느 package가 소유하는가?
- 접수 Event와 Parser도 Job package에 넣는가?

이번 리팩토링은 이 확장 규칙을 코드 구조로 고정한다.

## 2. 목표와 비목표

### 2.1 목표

- 공통 원문 처리 엔진과 원문 종류별 실행 구현을 package 수준에서 분리한다.
- 각 Job의 Policy, Handler, PreparationService, PreparedResult와 Finalizer를 한곳에서 찾을 수 있게 한다.
- 공고 목록의 내부 Kotlin 언어를 `BidNoticeListSourcePayload`로 통일한다.
- 면허제한과 참가가능지역 Job 클래스 이름을 전체 도메인 이름과 일치시킨다.
- production과 기존 test source의 package와 이름을 같은 구조로 정렬한다.
- BASE_AMOUNT가 공통 엔진 수정 없이 같은 형식의 `job` package를 추가할 수 있게 한다.
- 리팩토링 전후의 실행 흐름, 상태, 데이터와 외부 계약을 동일하게 유지한다.

### 2.2 비목표

- 원문 파싱, 정규화, 매칭과 저장 규칙 변경
- Job 상태 또는 `NaraSourcePayloadType` 값 변경
- 선점 조건, processing token, stale 처리, 최대 시도 횟수와 retry delay 변경
- worker thread, queue와 executor 설정 변경
- transaction 전파 방식 또는 DB lock 순서 변경
- Controller URI 또는 JSON field 변경
- DB table, column, constraint, index와 sequence 이름 변경
- Flyway migration 추가 또는 jOOQ 재생성
- Industry 원문 접수 구조를 공통 Job으로 이전
- 기초금액 Job 구현
- 공통 인터페이스마다 `Impl` 구현체를 추가하는 형식적 추상화
- Coordinator, Dispatcher, Claim과 Recovery를 원문 종류마다 복제

## 3. 유지할 실행 흐름

리팩토링 전후의 데이터 흐름은 동일하다.

```text
Airflow가 나라장터 원문 JSON 전달
-> Controller
-> IngestionUseCase / IngestionService
-> 공통 Job과 도메인 원문을 짧은 transaction에서 저장
-> commit 후 ReceivedEventListener
-> 공통 Dispatcher에 jobId 제출
-> 공통 Coordinator가 Job 선점
-> payloadType으로 Job별 Handler 선택
-> transaction 밖에서 원문 조회, 파싱, 범위 필터와 결과 준비
-> Job별 Finalizer의 짧은 REQUIRES_NEW transaction
-> 현재 processing token 확인과 row lock
-> 도메인 결과와 Job 최종 상태를 원자적으로 저장
```

파일 위치와 클래스 이름만 바뀌고 위 순서와 각 단계의 소유권은 바뀌지 않는다.

## 4. 목표 package 구조

### 4.1 공통 Job 엔진

`application/service/nara/sourcepayloadjob`은 하위 package로 더 쪼개지 않고 공통 엔진만 평평하게 유지한다.

```text
application/service/nara/sourcepayloadjob/
├── NaraSourcePayloadJobClaimService
├── NaraSourcePayloadJobCoordinator
├── NaraSourcePayloadJobDispatcher
├── NaraSourcePayloadJobFailureService
├── NaraSourcePayloadJobHandler
├── NaraSourcePayloadJobHandlerRegistry
├── NaraSourcePayloadJobPermanentException
├── NaraSourcePayloadJobPolicy
├── NaraSourcePayloadJobPolicyRegistry
├── NaraSourcePayloadJobPreparedResult
└── NaraSourcePayloadJobRecoveryService
```

이 package에는 특정 `payloadType`의 구체 Policy, Handler, Parser와 저장 로직을 두지 않는다.

공통 package를 `contract`, `registry`, `execution`, `recovery`로 더 나누지 않는 이유는 남는 파일들이 하나의 실행 흐름을 설명하고, 1~3개 파일짜리 하위 package를 만들면 공통 흐름을 읽기 위해 다시 여러 폴더를 오가야 하기 때문이다.

### 4.2 공고 목록

기존 `bid/sourcepayload` package 전체를 `bid/bidnoticelist`로 바꾼다.

```text
application/service/bid/bidnoticelist/
├── BidNoticeListSourcePayloadIngestionMapper
├── BidNoticeListSourcePayloadIngestionService
├── event/
│   ├── BidNoticeListSourcePayloadReceivedEventListener
│   └── BidNoticeListSourcePayloadReceivedPayload
├── parser/
│   ├── NaraBidNoticeListBatchFailure
│   ├── NaraBidNoticeListParseErrorCode
│   ├── NaraBidNoticeListParseFailure
│   ├── NaraBidNoticeListParseResult
│   ├── NaraBidNoticeListParsedItem
│   └── NaraBidNoticeListPayloadParser
└── job/
    ├── BidNoticeListSourcePayloadJobPolicy
    ├── BidNoticeListSourcePayloadJobHandler
    ├── BidNoticeListSourcePayloadPreparationService
    ├── BidNoticeListSourcePayloadPreparedResult
    └── BidNoticeListSourcePayloadJobFinalizer
```

Input/Output Port도 같은 도메인 이름을 사용한다.

```text
application/port/input/bid/bidnoticelist
application/port/out/bid/bidnoticelist
application/port/out/bid/bidnoticelist/command
application/port/out/bid/bidnoticelist/result
```

### 4.3 면허제한

접수, Parser와 조회 서비스는 기존 위치에 유지하고 worker 실행 코드만 `job`으로 묶는다.

```text
application/service/bid/licenselimit/
├── BidNoticeLicenseLimitCollectionTargetService
├── BidNoticeLicenseLimitSourcePayloadIngestionMapper
├── BidNoticeLicenseLimitSourcePayloadIngestionService
├── event/
├── parser/
└── job/
    ├── BidNoticeLicenseLimitSourcePayloadJobPolicy
    ├── BidNoticeLicenseLimitSourcePayloadJobHandler
    ├── BidNoticeLicenseLimitSourcePayloadPreparationService
    ├── BidNoticeLicenseLimitSourcePayloadPreparedResult
    └── BidNoticeLicenseLimitSourcePayloadJobFinalizer
```

### 4.4 참가가능지역

Matcher, 접수와 Parser는 기존 도메인 위치에 유지하고 worker 실행 코드만 `job`으로 묶는다.

```text
application/service/bid/participationregion/
├── BidNoticeParticipationRegionMatcher
├── BidNoticeParticipationRegionMatchResult
├── BidNoticeParticipationRegionSourcePayloadIngestionMapper
├── BidNoticeParticipationRegionSourcePayloadIngestionService
├── event/
├── parser/
└── job/
    ├── BidNoticeParticipationRegionSourcePayloadJobPolicy
    ├── BidNoticeParticipationRegionSourcePayloadJobHandler
    ├── BidNoticeParticipationRegionSourcePayloadPreparationService
    ├── BidNoticeParticipationRegionSourcePayloadPreparedResult
    └── BidNoticeParticipationRegionSourcePayloadJobFinalizer
```

### 4.5 Port, Adapter와 Domain 경계

Port, Adapter와 Domain을 편의를 위해 `job` package 안으로 옮기지 않는다.

```text
application/port/input
-> Controller와 Scheduler가 호출하는 application 경계

application/port/out
-> 원문, Job, 수집 실행과 도메인 결과 저장을 위한 출력 경계

adapter/input
-> HTTP Controller와 recovery scheduler

adapter/out/persistence
-> jOOQ와 PostgreSQL 구현

domain
-> 상태와 도메인 의미
```

`job` package는 application service의 비동기 실행 흐름만 소유한다.

## 5. 이름 통일 규칙

### 5.1 공통 규칙

원문 종류별 클래스는 다음 접두사를 사용한다.

| `NaraSourcePayloadType` | Kotlin 접두사 |
|---|---|
| `BID_NOTICE_LIST` | `BidNoticeListSourcePayload` |
| `LICENSE_LIMIT` | `BidNoticeLicenseLimitSourcePayload` |
| `PARTICIPATION_REGION` | `BidNoticeParticipationRegionSourcePayload` |

외부 나라장터 JSON 모양을 해석하는 Parser 계열은 `Nara`를 앞에 붙인다.

| 원문 종류 | Parser 접두사 |
|---|---|
| 공고 목록 | `NaraBidNoticeList` |
| 면허제한 | `NaraBidNoticeLicenseLimit` |
| 참가가능지역 | `NaraBidNoticeParticipationRegion` |

공통 실행 엔진, 공통 오류와 공통 설정은 특정 원문 종류 이름을 붙이지 않는다.

```text
NaraSourcePayloadJob...
NaraSourcePayloadErrorCode
SourcePayloadProperties
```

### 5.2 Job 실행 클래스 이름 변경표

| 현재 | 목표 |
|---|---|
| `BidNoticeListSourcePayloadJobPolicy` | 이름 유지, 공고 목록 `job` package로 이동 |
| `BidNoticeSourcePayloadJobHandler` | `BidNoticeListSourcePayloadJobHandler` |
| `BidNoticeSourcePayloadPreparationService` | `BidNoticeListSourcePayloadPreparationService` |
| `BidNoticeSourcePayloadPreparedResult` | `BidNoticeListSourcePayloadPreparedResult` |
| `BidNoticeSourcePayloadJobFinalizer` | `BidNoticeListSourcePayloadJobFinalizer` |
| `LicenseLimitSourcePayloadJobPolicy` | `BidNoticeLicenseLimitSourcePayloadJobPolicy` |
| `LicenseLimitSourcePayloadJobHandler` | `BidNoticeLicenseLimitSourcePayloadJobHandler` |
| `BidNoticeLicenseLimitPreparationService` | `BidNoticeLicenseLimitSourcePayloadPreparationService` |
| `BidNoticeLicenseLimitPreparedResult` | `BidNoticeLicenseLimitSourcePayloadPreparedResult` |
| `LicenseLimitSourcePayloadJobFinalizer` | `BidNoticeLicenseLimitSourcePayloadJobFinalizer` |
| `ParticipationRegionSourcePayloadJobPolicy` | `BidNoticeParticipationRegionSourcePayloadJobPolicy` |
| `ParticipationRegionSourcePayloadJobHandler` | `BidNoticeParticipationRegionSourcePayloadJobHandler` |
| `BidNoticeParticipationRegionPreparationService` | `BidNoticeParticipationRegionSourcePayloadPreparationService` |
| `BidNoticeParticipationRegionPreparedResult` | `BidNoticeParticipationRegionSourcePayloadPreparedResult` |
| `ParticipationRegionSourcePayloadJobFinalizer` | `BidNoticeParticipationRegionSourcePayloadJobFinalizer` |

### 5.3 공고 목록 접수와 Web 이름 변경표

| 현재 | 목표 |
|---|---|
| `NaraSourcePayloadController` | `BidNoticeListSourcePayloadController` |
| `NaraSourcePayloadIngestRequest` | `BidNoticeListSourcePayloadIngestRequest` |
| `NaraSourcePayloadIngestResponse` | `BidNoticeListSourcePayloadIngestResponse` |
| `NaraSourcePayloadIngestCommand` | `BidNoticeListSourcePayloadIngestCommand` |
| `NaraSourcePayloadIngestResult` | `BidNoticeListSourcePayloadIngestResult` |
| `NaraSourcePayloadIngestionUseCase` | `BidNoticeListSourcePayloadIngestionUseCase` |
| `NaraSourcePayloadIngestionMapper` | `BidNoticeListSourcePayloadIngestionMapper` |
| `NaraSourcePayloadIngestionService` | `BidNoticeListSourcePayloadIngestionService` |

Controller의 Kotlin 이름은 바꾸지만 기존 URI `/internal/v1/nara/source-payloads`와 request/response JSON field는 유지한다.

### 5.4 공고 목록 출력 Port와 Persistence 이름 변경표

| 현재 | 목표 |
|---|---|
| `SourcePayloadIngestionPort` | `BidNoticeListSourcePayloadPort` |
| `SourcePayloadInsertCommand` | `BidNoticeListSourcePayloadInsertCommand` |
| `SourcePayloadInsertResult` | `BidNoticeListSourcePayloadResult` |
| `BidNoticeSourcePayloadFailurePort` | `BidNoticeListSourcePayloadFailurePort` |
| `SourcePayloadFailureSaveCommand` | `BidNoticeListSourcePayloadFailureSaveCommand` |
| `SourcePayloadIngestionPersistenceAdapter` | `BidNoticeListSourcePayloadPersistenceAdapter` |
| `BidNoticeSourcePayloadFailurePersistenceAdapter` | `BidNoticeListSourcePayloadFailurePersistenceAdapter` |
| `SourcePayloadFailureResolutionStatus` | `BidNoticeListSourcePayloadFailureResolutionStatus` |

DB table과 jOOQ generated type은 유지한다.

```text
bid_notice_source_payloads
bid_notice_source_payload_failures
BID_NOTICE_SOURCE_PAYLOADS
BID_NOTICE_SOURCE_PAYLOAD_FAILURES
```

따라서 Persistence Adapter의 Kotlin 이름만 바뀌고 jOOQ 참조는 기존 generated table을 계속 사용한다.

### 5.5 Event 이름 변경표

Event는 각 도메인 `event` package에 유지하되 이름을 명확하게 한다.

| 현재 | 목표 |
|---|---|
| `SourcePayloadReceivedEventListener` | `BidNoticeListSourcePayloadReceivedEventListener` |
| `SourcePayloadReceivedPayload` | `BidNoticeListSourcePayloadReceivedPayload` |
| `LicenseLimitSourcePayloadReceivedEventListener` | `BidNoticeLicenseLimitSourcePayloadReceivedEventListener` |
| `LicenseLimitSourcePayloadReceivedPayload` | `BidNoticeLicenseLimitSourcePayloadReceivedPayload` |
| `ParticipationRegionSourcePayloadReceivedEventListener` | `BidNoticeParticipationRegionSourcePayloadReceivedEventListener` |
| `ParticipationRegionSourcePayloadReceivedPayload` | `BidNoticeParticipationRegionSourcePayloadReceivedPayload` |

Event가 전달하는 값과 AFTER_COMMIT 시점은 변경하지 않는다.

### 5.6 공고 목록 Parser 이름 변경표

| 현재 | 목표 |
|---|---|
| `NaraBidNoticePayloadParser` | `NaraBidNoticeListPayloadParser` |
| `NaraBidNoticeParseResult` | `NaraBidNoticeListParseResult` |
| `NaraBidNoticeParsedItem` | `NaraBidNoticeListParsedItem` |
| `NaraBidNoticeParseFailure` | `NaraBidNoticeListParseFailure` |
| `NaraBidNoticeBatchFailure` | `NaraBidNoticeListBatchFailure` |
| `NaraBidNoticeParseErrorCode` | `NaraBidNoticeListParseErrorCode` |

면허제한과 참가가능지역 Parser는 이미 원문 종류가 이름에 있으므로 이름과 package를 유지한다.

### 5.7 이름을 유지할 항목

다음은 공통 책임이거나 외부/DB 계약이므로 바꾸지 않는다.

```text
NaraSourcePayloadJobStatus
NaraSourcePayloadType
NaraSourcePayloadJob...
NaraSourcePayloadErrorCode
SourcePayloadProperties
nara_source_payload_processing_jobs
bid_notice_source_payloads
bid_notice_source_payload_failures
sourcePayloadId JSON field
requestKey JSON field
```

`NaraBidNoticeUpsertCommandMapper`는 직접 나라장터 공고 DTO와 공고 목록 Parser 결과를 함께 변환하는 공통 공고 저장 mapper이므로 이름을 유지하고 Parser type import만 변경한다.

## 6. 공통 엔진과 구체 Job의 의존 방향

공통 엔진은 구체 Job 클래스를 직접 import하지 않는다.

```text
NaraSourcePayloadJobCoordinator
-> NaraSourcePayloadJobHandlerRegistry
-> NaraSourcePayloadJobHandler interface

NaraSourcePayloadJobClaimService / FailureService / RecoveryService
-> NaraSourcePayloadJobPolicyRegistry
-> NaraSourcePayloadJobPolicy interface
```

구체 Job은 공통 계약을 구현한다.

```text
BidNoticeLicenseLimitSourcePayloadJobHandler
-> NaraSourcePayloadJobHandler

BidNoticeLicenseLimitSourcePayloadJobPolicy
-> NaraSourcePayloadJobPolicy

BidNoticeLicenseLimitSourcePayloadPreparedResult
-> NaraSourcePayloadJobPreparedResult
```

Spring component scan이 각 구현체를 Bean으로 찾고 Registry가 `payloadType`으로 조립한다. package 이동 후에도 다음 불변식을 유지한다.

- 지원하는 payload type마다 Policy가 정확히 하나 존재한다.
- 지원하는 payload type마다 Handler가 정확히 하나 존재한다.
- 중복 또는 누락 시 애플리케이션 시작이 실패한다.
- 지원 대상은 `NaraSourcePayloadType.entries`에서 자동으로 계산한다.
- 새 payload type을 enum에 추가하면 Policy와 Handler 누락을 애플리케이션 시작 시 검증한다.

공통 엔진이 구체 `bid.*.job` package를 import하게 만들지 않는다. Registry는 Spring이 주입한 공통 interface 목록만 본다.

## 7. 접수, Parser와 Job package 경계

### 7.1 `job` package에 포함

- 구체 Policy: timeout, retry delay, max attempts, recovery batch size를 payload type에 연결
- Handler: 선점 결과에서 도메인 원문을 찾고 prepare/finalize를 연결
- PreparationService: transaction 밖에서 원문 파싱, 범위 필터, 매칭과 저장 command 준비
- PreparedResult: DB 쓰기 직전 계산 결과
- Finalizer: processing token 검증과 도메인 결과/Job 상태의 짧은 원자적 저장

### 7.2 `job` package에 포함하지 않음

- IngestionService/Mapper: HTTP 접수와 Job/원문 저장 조합
- ReceivedEventListener/Payload: commit 후 Dispatcher 제출
- Parser: 나라장터 응답 형식 해석
- Matcher: 지역명 등 도메인 규칙
- CollectionTargetService: Airflow 수집 대상 조회
- Port와 Adapter: application 경계와 외부 구현

Parser는 Job이 사용하더라도 나라장터 응답 형식 해석이라는 독립 책임이므로 `parser`에 유지한다. Event는 Job 실행 구현이 아니라 접수 transaction과 비동기 제출을 잇는 입력 흐름이므로 `event`에 유지한다.

## 8. 데이터, API와 DB 계약

### 8.1 HTTP 계약

기존 endpoint를 유지한다.

```text
POST /internal/v1/nara/source-payloads
POST /internal/v1/nara/bid-notice-license-limits/source-payloads
POST /internal/v1/nara/bid-notice-participation-regions/source-payloads
```

Controller와 DTO의 Kotlin 이름이 바뀌어도 URI, HTTP method, status code, `CommonResponse`, request/response JSON field와 enum 문자열은 바꾸지 않는다.

### 8.2 DB와 jOOQ 계약

DB 이름과 구조는 유지한다.

- `bid_notice_source_payloads`
- `bid_notice_source_payload_failures`
- `bid_notice_license_limit_source_payloads`
- `bid_notice_participation_region_source_payloads`
- `nara_source_payload_processing_jobs`

새 migration을 만들지 않고 jOOQ를 재생성하지 않는다. generated table 이름도 그대로 사용한다.

### 8.3 Application 계약

Port, Command와 Result의 Kotlin type 이름과 package는 변경할 수 있지만 field, nullable 규칙과 method 의미는 유지한다. Adapter는 이름이 바뀐 Port를 같은 SQL로 구현한다.

## 9. Transaction, 동시성과 오류 처리 불변식

이번 리팩토링은 다음 운영 계약을 변경하지 않는다.

### 9.1 접수 transaction

```text
공통 Job insert-if-absent
도메인 원문 insert
둘의 연결 정합성 확인
commit
AFTER_COMMIT event
```

Job 저장 후 원문 저장이 실패하면 둘 다 rollback되는 기존 경계를 유지한다.

### 9.2 worker 선점

- 조건부 DB update로 한 worker만 processing token을 획득한다.
- 다른 worker가 같은 jobId를 받아도 claim 결과가 없으면 종료한다.
- package 이동은 claim query와 token 조건을 건드리지 않는다.

### 9.3 준비와 결과 확정

- 원문 JSON 파싱과 계산 중에는 긴 쓰기 transaction을 열지 않는다.
- Finalizer의 `REQUIRES_NEW`를 유지한다.
- Finalizer는 현재 token으로 Job row를 잠근 후에만 결과를 저장한다.
- 도메인 결과 저장과 Job terminal 상태 저장은 같은 transaction에서 확정한다.
- stale token이면 결과를 쓰지 않는다.

### 9.4 실패와 복구

- permanent 오류와 retryable runtime 오류의 분류를 바꾸지 않는다.
- 최대 시도 횟수와 retry wait 계산을 바꾸지 않는다.
- recovery scheduler와 후보 조회를 바꾸지 않는다.
- Dispatcher가 대기열 제출에 실패하면 Job이 DB에 남아 recovery 대상이 되는 흐름을 유지한다.

## 10. Test Source와 기타 참조 정리 원칙

기존 test source는 production의 package와 클래스 이동을 따라간다.

- Job Handler, PreparationService와 Finalizer 관련 test source는 각 도메인의 `job` package로 이동한다.
- Parser 관련 test source는 각 도메인의 `parser` package에 유지한다.
- 접수, event, transaction과 concurrency 관련 test source는 해당 도메인 위치에 유지한다.
- 공통 Coordinator, Claim, Failure, Recovery와 Dispatcher 관련 test source는 공통 `sourcepayloadjob` package에 유지한다.
- 공통 엔진 test에서 구체 Policy를 직접 생성하는 참조는 새 Job package import를 사용한다.
- 파일명, class declaration과 package declaration을 함께 맞춘다.

구현 중 production 동작을 기존 기대값에 맞추거나 기존 기대값을 새 package 구조에 맞춘다는 이유로 의미까지 바꾸지 않는다. 변경은 package, symbol과 import 정리에 한정한다.

## 11. 구현 Slice

두 Slice는 각각 완료 시 production과 test source가 컴파일 가능한 상태여야 한다.

### Slice 1. 공통 엔진과 원문 종류별 Job 실행 구조 분리

목표:

- 공통 `sourcepayloadjob`에서 세 구체 Policy 제거
- 공고 목록, 면허제한과 참가가능지역의 `job` package 생성
- 세 종류의 Policy, Handler, PreparationService, PreparedResult와 Finalizer 이동
- 5.2의 Job 실행 클래스 이름으로 통일
- 대응 test source package, class와 import 이동
- 공통 Registry와 엔진의 구체 Job package 의존이 없는지 확인

Slice 1 완료 후 구조:

```text
nara/sourcepayloadjob
-> 공통 엔진과 공통 계약만 존재

bid/bidnoticelist/job
bid/licenselimit/job
bid/participationregion/job
-> 각 원문 종류의 실행 흐름이 한 package에 존재
```

Slice 1에서는 접수 Service, Port, Web DTO, Parser와 DB 이름을 바꾸지 않는다. 이동된 Job 코드가 기존 이름의 collaborator를 import하는 중간 상태는 허용하되 전체 컴파일은 유지한다.

### Slice 2. 공고 목록 내부 package와 전체 Kotlin 언어 통일

목표:

- `application/service/bid/sourcepayload`를 `application/service/bid/bidnoticelist`로 변경
- Input/Output Port package를 `bid/bidnoticelist`로 변경
- 공고 목록 Controller, DTO, IngestionService/Mapper, Event, Parser, Port, Command, Result, Adapter와 failure enum 이름 통일
- 면허제한과 참가가능지역 Event 이름을 전체 도메인 이름으로 통일
- production과 test source의 package, file, class와 import 정리
- 이전 공고 목록 package와 대상 Kotlin symbol 참조 제거

Slice 2에서는 HTTP URI/JSON, DB/jOOQ와 실행 동작을 변경하지 않는다.

### Slice를 두 개로 나누는 이유

- Slice 1은 Job 실행 구조라는 독립된 목표를 완성한다.
- Slice 2는 공고 목록에 남은 일반적인 내부 언어를 정리한다.
- 각 Slice에서 컴파일 가능한 상태를 유지할 수 있다.
- 하나의 거대한 rename으로 실패 원인을 숨기지 않는다.
- Job별로 세 Slice를 반복하는 것보다 동일한 구조 변경을 한 번에 검토할 수 있다.

## 12. 구현 방법

구현 agent가 package와 symbol 이동을 수행한다. 사용자가 IntelliJ에서 이름을 하나씩 수동 변경하지 않는다.

구현 순서는 다음 원칙을 따른다.

1. Slice의 현재 파일과 모든 production/test 참조를 먼저 확정한다.
2. package declaration, 파일 경로, class 이름과 import를 같은 변경 단위에서 수정한다.
3. 저장소 전체를 대상으로 한 무차별 문자열 치환은 사용하지 않는다.
4. `NaraSourcePayload`처럼 공통 엔진에도 쓰이는 이름은 공고 목록 경계에 속한 symbol만 바꾼다.
5. 각 Slice 종료 시 이전 대상 package와 Kotlin symbol이 남았는지 검색한다.
6. DB migration의 과거 table 이름과 유지하기로 한 공통 이름은 오래된 symbol 잔존으로 오판하지 않는다.

## 13. 예상 위험과 대응

### 13.1 Spring Bean 누락 또는 중복

파일 이동 자체는 component scan 범위 안이지만, Policy나 Handler annotation이 빠지거나 이전 구현이 남으면 Registry 시작 검증이 실패한다.

대응:

- 이전 구체 Policy/Handler 파일이 남지 않게 한다.
- 새 클래스의 Spring annotation을 유지한다.
- Registry는 기존 interface 목록과 `payloadType`으로 그대로 조립한다.

### 13.2 동일 이름의 공통 type 오변경

`NaraSourcePayloadJob...`, `NaraSourcePayloadErrorCode`, `SourcePayloadProperties`는 모든 원문 종류가 공유한다. 공고 목록의 기존 `NaraSourcePayload...` 이름을 바꾸면서 공통 type까지 변경하면 안 된다.

대응:

- rename 대상을 5장의 명시적 목록으로 제한한다.
- package와 import를 기준으로 symbol 소유권을 확인한다.

### 13.3 API 또는 DB 계약의 우발적 변경

Controller와 Persistence Adapter 이름을 바꾸는 과정에서 URI, JSON annotation, jOOQ table 참조까지 바꾸면 별도 계약 변경이 된다.

대응:

- endpoint 문자열과 DTO field는 그대로 유지한다.
- 기존 generated jOOQ table을 그대로 import한다.
- migration을 만들지 않는다.

### 13.4 test source만 이전 이름을 유지

production이 컴파일돼도 test source의 package, 파일명과 import가 이전 구조를 남길 수 있다.

대응:

- production symbol마다 대응 test 참조를 함께 찾는다.
- package 이동 대상 test와 기존 위치 유지 대상을 10장의 원칙으로 구분한다.

### 13.5 MAT-41과의 충돌

MAT-41 기초금액이 동시에 공통 Job 클래스를 추가하면 package와 migration 번호 충돌이 생길 수 있다.

대응:

- MAT-48을 MAT-41 구현 전에 병합한다.
- MAT-41은 병합 후 최신 main에서 `bid/baseamount/job` 구조를 사용한다.
- MAT-48은 DB migration을 만들지 않으므로 migration 번호는 소비하지 않는다.

## 14. 검증 방법

각 Slice는 다음 기본 검증을 통과해야 한다.

```bash
cd mate-api
./gradlew clean compileKotlin
./gradlew compileTestKotlin
./gradlew ktlintCheck
./gradlew test
git diff --check
../.agents/bin/workflow check
```

추가로 저장소 검색을 통해 다음 구조 계약을 확인한다.

- `application/service/nara/sourcepayloadjob`에 구체 payload type Policy가 남지 않음
- 이전 `application/service/bid/sourcepayload` package declaration이 남지 않음
- 대상이 된 이전 Kotlin class 이름이 production/test source에 남지 않음
- DB table 이름과 유지하기로 한 공통 type은 변경되지 않음

## 15. Wiki Update Check

이 작업은 장기적인 공통 Job 확장 구조를 명확하게 하므로 승인 후 다음 문서를 확인한다.

- `mate-docs/docs/architecture/nara-source-payload-processing-jobs.md`

문서가 실행 책임과 도메인 원문 분리를 이미 설명하고 있으므로, package 구조를 오래 참고할 가치가 있을 때만 공통 엔진과 Job별 `job` package 원칙을 짧게 추가한다. 단순 파일 이동 목록이나 진행 기록은 장기 문서에 남기지 않는다.

## 16. 완료 기준

- 공통 `sourcepayloadjob` package에는 공통 실행 엔진과 계약만 존재한다.
- 세 원문 종류의 Job 실행 코드가 각각 하나의 `job` package에 모인다.
- 공고 목록 package와 내부 Kotlin 이름이 `BidNoticeListSourcePayload` 언어로 통일된다.
- 면허제한과 참가가능지역 Job/Event 이름이 전체 도메인 이름과 일치한다.
- Port, Adapter와 Domain 경계가 유지된다.
- Handler와 Policy가 지원 payload type마다 정확히 하나씩 등록된다.
- HTTP URI와 JSON 계약이 변경되지 않는다.
- DB schema와 jOOQ generated type이 변경되지 않는다.
- transaction, 동시성, 오류와 복구 동작이 변경되지 않는다.
- production과 test source에 대상 이전 package/class 참조가 남지 않는다.
- 각 Slice가 독립적으로 컴파일 가능하고 전체 회귀 검증을 통과한다.
- MAT-41이 공통 엔진을 수정하지 않고 `bid/baseamount/job`을 추가할 수 있다.
