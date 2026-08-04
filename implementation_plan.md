# MAT-55 기초금액 단건 재확인 기술 실패와 운영 복구

```yaml
status: approved
readiness: ready
active_track: MAT-55-base-amount-technical-failure-recovery
linear_issue: MAT-55
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

기초금액과 A값의 업무 공개 상태와 수집 시스템의 기술 상태를 분리한다.

```text
업무 상태
-> 나라장터에 값이 공개됐는가
-> UNCHECKED / PUBLISHED / RECHECK_EXHAUSTED 등

기술 상태
-> 우리 시스템이 나라장터 확인을 정상적으로 수행할 수 있는가
-> ACTIVE / NEEDS_REVIEW
```

나라장터 단건 호출 실패와 Backend 원문 처리 Job 최종 실패는 발생 위치가 다르지만, 같은 대상별 기술 실패 정책을 정확히 한 번 적용한다.

```text
기술 실패 1회 -> 10분 뒤 자동 재시도
기술 실패 2회 -> 30분 뒤 자동 재시도
기술 실패 3회 -> 2시간 뒤 자동 재시도
기술 실패 4회 -> NEEDS_REVIEW
```

정상 데이터 또는 정상 0건을 확인하면 연속 기술 실패를 초기화한다. timeout, 연결 오류, HTTP 오류와 Backend 처리 실패는 업무 미공개로 해석하지 않으며 업무 `next_check_at`을 전진시키지 않는다.

단건 재확인의 `requestKey`는 Collection Run 단위 수집 시도를 식별한다.

```text
BASE_AMOUNT_RECHECK:{collectionRunId}:{targetType}:{bidNoticeId}:{nextCheckAt}
```

같은 Collection Run의 재전송은 같은 키로 멱등 처리하고, 새로운 Collection Run의 복구 시도는 새 Job과 원문 이력으로 보존한다.

운영자는 상태와 관계없이 활성 공고의 `BASE_AMOUNT` 또는 `A_VALUE`를 수동 재수집할 수 있다. 수동 요청은 DB에 먼저 저장하고 commit 후 Airflow REST API를 호출해 즉시 실행한다. Airflow 호출이 유실되면 5분 주기 Pipeline이 `PENDING` 요청을 회수한다.

## 1. 현재 문제

### 1.1 정상 0건과 기술 실패의 상태 전이가 다르다

정상 0건은 나라장터 확인 자체는 성공한 결과다.

```text
정상 0건
-> last_checked_at 갱신
-> 마감 전 10분 뒤
-> 마감 후 30일까지 하루 뒤
-> 30일 후 RECHECK_EXHAUSTED
```

기술 실패는 공개 여부를 확인하지 못한 결과다.

```text
timeout / 연결 실패 / Backend 처리 실패
-> 업무 상태 유지
-> last_checked_at과 next_check_at 유지
-> 별도 기술 backoff 적용
```

기술 실패를 업무 상태에 섞으면 네트워크 장애를 "나라장터에 값이 없음"으로 잘못 기록하게 된다.

### 1.2 현재 requestKey는 최종 실패 후 새 Job을 만들 수 없다

현재 대상 조회 API는 다음 키를 반환한다.

```text
BASE_AMOUNT_RECHECK:{targetType}:{bidNoticeId}:{nextCheckAt}
```

정상 0건이면 `nextCheckAt`이 바뀌므로 다음 키도 바뀐다. 반면 Job이 최종 `FAILED`가 되면 `nextCheckAt`이 유지되어 다음 Run도 같은 키를 사용한다.

```text
기존 FAILED Job이 전역 request_key를 소유
-> 다음 Collection Run에서 같은 대상 조회
-> 새 Job 생성 불가
-> 원문 저장과 worker 실행도 불가
```

### 1.3 나라장터 호출 실패는 Backend가 알 수 없다

Airflow가 나라장터 응답 자체를 받지 못하면 원문 JSON과 Backend Job이 존재하지 않는다.

```text
Airflow -> 나라장터 timeout
-> Backend 원문 없음
-> 공통 Job 없음
-> Backend가 대상의 기술 실패 횟수를 갱신할 근거 없음
```

따라서 Airflow가 재시도를 소진한 뒤 대상별 호출 실패를 Backend에 보고하는 계약이 필요하다.

### 1.4 Job FAILED 경로가 하나가 아니다

Backend 공통 Job은 다음 두 경로로 `FAILED`가 될 수 있다.

```text
예외 발생
-> 공통 재시도 소진 또는 영구 오류
-> NaraSourcePayloadJobFailureService
-> FAILED

원문 파싱 결과 전체 실패
-> BidNoticeBaseAmountSourcePayloadJobFinalizer
-> FAILED
```

두 경로 중 하나만 기술 실패 상태와 연결하면 같은 실패가 발생 위치에 따라 다르게 처리된다.

### 1.5 운영자가 조치하고 재수집할 경로가 없다

기술 실패를 `NEEDS_REVIEW`로 중단하면 목록·상세·재개 경로가 필요하다. 또한 `PUBLISHED`, `RECHECK_EXHAUSTED`, `NEEDS_REVIEW` 여부와 무관하게 운영자가 특정 공고를 일회성으로 다시 조회할 수 있어야 한다.

## 2. 목표와 비목표

### 2.1 목표

- 기초금액과 A값의 기술 수집 상태를 업무 공개 상태와 분리한다.
- `BASE_AMOUNT`와 `A_VALUE` 기술 상태를 공고별로 독립 관리한다.
- 나라장터 호출 실패와 Backend Job 최종 실패에 같은 backoff 정책을 적용한다.
- 같은 수집 시도의 중복 실패 보고가 실패 횟수를 두 번 증가시키지 않게 한다.
- 정상 데이터와 정상 0건으로 연속 기술 실패를 초기화한다.
- `NEEDS_REVIEW` 대상은 자동 단건 재확인에서 제외한다.
- 입찰마감 후 30일이 지나면 기존 업무 정책대로 자동 재확인을 종료한다.
- 30일 이후에도 운영자가 특정 공고를 일회성으로 강제 수집할 수 있게 한다.
- 이미 `PUBLISHED`인 공고도 운영자가 다시 수집할 수 있게 한다.
- 수동 요청을 DB에 먼저 보존하고 Airflow를 즉시 트리거한다.
- Airflow 장애와 중복 실행에도 수동 요청이 유실되거나 중복 처리되지 않게 한다.
- 현재 조치 대상과 수동 요청 이력을 목록·상세로 조회한다.
- 관리자 JWT가 추가되기 전에도 API가 공개되지 않게 기존 내부 권한으로 보호한다.

### 2.2 비목표

- 관리자 프로필과 관리자 화면 구현
- 사용자 JWT, HttpOnly 쿠키, refresh token, CSRF 구현
- 최종 `ADMIN` 역할과 member 권한 연결
- 정상 0건의 기존 업무 재확인 주기 변경
- 기초금액/A 파싱 규칙과 A 구성항목 정의 변경
- WINDOW 범위 수집 실패를 특정 공고의 기술 실패로 환산
- Airflow DAG 구현 자체
- 입찰마감 후 30일을 넘긴 공고의 자동 재확인 재개

## 3. 용어와 상태

### 3.1 수집 대상 종류

```text
BASE_AMOUNT
-> 공사 기초금액 API
-> 기초금액 공개 여부와 A 적용 여부 확인

A_VALUE
-> A 전용 API
-> 기초금액은 공개됐지만 A 구성정보가 불완전한 경우 확인
```

기술 상태는 `(bid_notice_id, target_type)` 단위로 한 행을 가진다. 같은 공고의 `BASE_AMOUNT` 성공과 `A_VALUE` 실패를 독립적으로 표현한다.

### 3.2 기술 상태

```text
ACTIVE
-> 자동 수집 가능
-> 실패 횟수가 1~3이면 technical_retry_at 이후 다시 대상

NEEDS_REVIEW
-> 연속 기술 실패 4회
-> 자동 수집 중단
-> 운영자가 재개하거나 강제 수집 가능
```

정상 결과를 받으면 다음으로 초기화한다.

```text
technical_status = ACTIVE
consecutive_failure_count = 0
technical_retry_at = NULL
마지막 실패 정보는 이력 테이블에 보존
```

### 3.3 수동 수집 요청 상태

```text
PENDING
-> DB 저장 완료, Airflow 처리권 미획득

PROCESSING
-> Airflow가 processingToken으로 처리권 획득

SUCCEEDED
-> 정상 데이터 확인 및 저장

NO_DATA
-> 정상 응답이지만 데이터 0건

FAILED
-> 나라장터 호출 또는 Backend 처리가 최종 실패
```

`PENDING`, `PROCESSING`만 활성 요청이다. 동일 공고와 동일 대상의 활성 수동 요청은 하나만 허용한다. terminal 요청이 끝난 뒤에는 상태와 관계없이 새 수동 요청을 만들 수 있다.

## 4. DB 모델

신규 Flyway migration은 Slice 책임에 맞춰 최신 V26 다음 두 번호로 분리한다.

```text
V27__base_amount_collection_recovery.sql
-> Slice 1
-> 대상별 기술 상태와 기술 실패 이력

V28__base_amount_manual_collection_requests.sql
-> Slice 2
-> 수동 수집 요청과 원문 연결
```

V27만 적용한 상태에서도 자동 단건 재확인의 실패·복구 흐름은 완성되어야 한다. 수동 요청 테이블이나 수동 요청 FK를 V27에 미리 만들지 않는다. V28은 V27의 기술 상태 계약을 재사용하며 수동 실행에 필요한 구조만 추가한다.

### 4.1 대상별 기술 상태

신규 테이블:

```text
bid_notice_base_amount_collection_target_states
```

주요 컬럼:

```text
id
bid_notice_id
target_type                  BASE_AMOUNT | A_VALUE
technical_status             ACTIVE | NEEDS_REVIEW
consecutive_failure_count
technical_retry_at
last_failure_at
last_failure_code
last_failure_message
last_failure_request_key
needs_review_at
last_resumed_at
created_at
updated_at
```

제약:

- `bid_notice_id + target_type` unique
- `ACTIVE`이면 실패 횟수는 0~3
- 실패 횟수 0인 `ACTIVE`이면 `technical_retry_at`은 NULL
- 실패 횟수 1~3인 `ACTIVE`이면 `technical_retry_at`은 필수
- `ACTIVE`이면 `needs_review_at`은 NULL
- `NEEDS_REVIEW`이면 실패 횟수는 4 이상이고 `technical_retry_at`은 NULL
- `NEEDS_REVIEW`이면 `needs_review_at`은 필수
- 공고 삭제 시 기술 상태도 함께 삭제

기존 공고 전체에 두 행을 미리 만들지 않는다. 기술 실패 또는 운영 조치가 처음 발생할 때 필요한 대상 행만 upsert한다. 대상 조회에서는 행이 없으면 `ACTIVE`, 실패 횟수 0으로 해석한다.

### 4.2 기술 실패 이력과 멱등 키

신규 테이블:

```text
bid_notice_base_amount_collection_failure_events
```

주요 컬럼:

```text
id
request_key                  UNIQUE
collection_run_id
bid_notice_id
target_type
failure_source              NARA_CALL | SOURCE_PAYLOAD_JOB
processing_job_id           nullable
error_code
error_message
failed_at
created_at
```

같은 `requestKey`의 첫 실패 기록만 대상 상태의 실패 횟수를 증가시킨다. 이후 같은 키가 Airflow와 Backend 양쪽에서 다시 보고되면 기존 이력과 대상·Run 정합성을 확인하고 `duplicate=true`로 반환한다. `failureSource`와 `processingJobId`는 최초 기록의 발생 경로를 보존한다. 중복 보고에서 두 값이 달라졌다는 이유만으로 실패 횟수를 다시 증가시키거나 C006을 반환하지 않는다.

오류에는 URL, serviceKey, Authorization, 원문 JSON을 저장하지 않는다. 운영에 필요한 분류 코드와 제한된 메시지만 보존한다.

### 4.3 수동 수집 요청

신규 테이블:

```text
bid_notice_base_amount_manual_collection_requests
```

주요 컬럼:

```text
id
bid_notice_id
target_type
status
collection_run_id            UNIQUE
request_key                  UNIQUE
processing_job_id            nullable UNIQUE
processing_token             nullable UUID
processing_started_at
requested_by_principal
requested_by_member_id       nullable
completed_at
last_error_code
last_error_message
created_at
updated_at
```

현재 요청자는 내부 인증 principal인 `internal-api`를 저장하고 `requested_by_member_id`는 NULL로 둔다. 향후 관리자 JWT가 도입되면 같은 컬럼에 member ID를 연결한다.

부분 unique index:

```text
bid_notice_id + target_type
WHERE status IN (PENDING, PROCESSING)
```

같은 대상의 동시 활성 요청을 DB에서 막는다. 동일 요청의 재호출은 기존 요청을 `duplicate=true`로 반환한다.

### 4.4 원문과 수동 요청 연결

`bid_notice_base_amount_source_payloads`에 nullable FK를 추가한다.

```text
manual_collection_request_id
```

자동 WINDOW와 자동 단건 재확인은 NULL이다. 관리자 수동 요청은 해당 요청 ID와 연결한다. 하나의 수동 요청은 하나의 원문과 Job만 연결하도록 unique를 적용한다.

운영 데이터가 없는 전제를 사용하지 않는다. 신규 테이블과 nullable 연결을 추가하는 Expand migration으로 기존 기초금액 데이터와 Job을 보존한다.

## 5. requestKey와 접수 계약

### 5.1 자동 단건 재확인

대상 조회 API는 더 이상 완성된 `requestKey`를 만들지 않는다. Collection Run 생성 전에는 `collectionRunId`를 알 수 없기 때문이다.

응답에는 다음 식별 정보만 제공한다.

```text
bidNoticeId
bidNtceNo
bidNtceOrd
bidEndDate
targetType
nextCheckAt
```

Pipeline은 Collection Run 생성 후 다음 canonical key를 만든다.

```text
BASE_AMOUNT_RECHECK:{collectionRunId}:{targetType}:{bidNoticeId}:{nextCheckAt}
```

`nextCheckAt`은 `Instant`로 변환한 뒤 `ISO_INSTANT` 형식으로 canonical key에 넣는다. Backend는 요청 문자열을 그대로 비교하지 않고 같은 규칙으로 key를 다시 만들어 검증한다. 따라서 같은 시각을 `+09:00`과 `Z`처럼 다른 offset으로 표현해도 의미가 같으면 동일한 canonical key가 된다.

Backend 원문 접수는 `BID_NOTICE` 범위에서 키 구성요소와 request body의 Run·대상·예정 시각이 일치하는지 DB 잠금 전에 검증한다. `WINDOW` 요청에는 이 key 규칙을 적용하지 않는다.

### 5.2 수동 강제 수집

수동 요청 생성 transaction에서 Collection Run과 `BASE_AMOUNT` operation을 함께 생성한 뒤 Run ID를 사용해 키를 확정한다.

```text
BASE_AMOUNT_MANUAL:{collectionRunId}:{targetType}:{bidNoticeId}
```

수동 요청 한 건이 Collection Run 한 건을 소유한다. Airflow API 호출이 실패해도 같은 Run과 같은 키를 사용해 복구한다.

### 5.3 원문 접수 확장

수동 요청 원문에는 다음 선택 필드를 추가한다.

```text
manualCollectionRequestId
manualProcessingToken
```

둘은 함께 존재하거나 함께 NULL이어야 한다. 존재하면 Backend가 현재 `PROCESSING` 요청과 token을 잠근 뒤 Run, 대상, requestKey 정합성을 확인하고 Job과 원문을 저장한다.

자동 단건과 WINDOW 계약은 기존처럼 이 필드를 전달하지 않는다.

## 6. 자동 재확인 대상 조회

기존 대상 조회는 업무 `next_check_at`과 함께 기술 상태를 적용한다.

자동 대상 조건:

```text
기존 업무 대상 조건 충족
AND technical_status가 없거나 ACTIVE
AND technical_retry_at이 NULL 또는 현재 시각 이하
AND NEEDS_REVIEW가 아님
```

입찰마감 후 30일이 지나면 업무 상태를 `RECHECK_EXHAUSTED`로 전환한다. 기술 상태와 실패 이력은 보존하지만 자동 대상에서는 제외한다. 일반 재개 API도 30일 이후에는 거부한다.

`limit`과 정렬은 기존 계약을 유지한다.

```text
nextCheckAt
technicalRetryAt
bidNoticeId
targetType
```

실제 대상 시각은 업무와 기술 시각 중 더 늦은 시각이다.

## 7. 기술 실패 기록

### 7.1 공통 application service

Airflow failure API와 Backend Job 최종 실패는 하나의 대상별 기술 실패 service를 사용한다.

개념적 입력:

```text
requestKey
collectionRunId
bidNoticeId
targetType
failureSource
processingJobId
errorCode
errorMessage
failedAt
```

처리 transaction:

```text
failure event insertIfAbsent
-> duplicate면 기존 정합성 검증 후 종료
-> 대상 기술 상태 row lock/upsert
-> 연속 실패 횟수 증가
-> 1회: +10분
-> 2회: +30분
-> 3회: +2시간
-> 4회: NEEDS_REVIEW
-> 수동 요청이면 FAILED 확정
```

시간은 주입된 `Clock`의 Backend 시각을 권위로 사용한다. Airflow가 전달한 발생 시각은 감사 정보로만 사용할 수 있으며 backoff 계산 기준으로 신뢰하지 않는다.

### 7.2 Airflow 나라장터 호출 실패

신규 internal endpoint:

```http
POST /internal/v1/nara/bid-notices/base-amount-collection-failures
```

요청:

```text
requestKey
collectionRunId
bidNoticeId
targetType
nextCheckAt
manualCollectionRequestId nullable
manualProcessingToken nullable
errorCode
errorMessage
```

Airflow의 외부 호출 재시도를 모두 소진한 경우에만 호출한다. Backend Job이 생성된 뒤의 처리 실패는 이 API로 다시 보고하지 않는다.

### 7.3 Backend Job 최종 실패

`BASE_AMOUNT` Job의 다음 terminal 실패 경로를 모두 연결한다.

- 공통 예외 재시도 소진
- 영구 오류
- 준비 결과의 전체 batch 실패
- 정규화 결과에서 단건 대상 전체 실패

공통 Job 엔진은 기초금액 테이블을 직접 알지 않는다. payload type별 terminal failure hook을 추가하고 `BASE_AMOUNT` handler가 Job과 연결된 원문에서 대상 정보를 읽어 공통 기술 실패 service를 호출한다.

terminal failure handler 등록은 선택적 extension point다. `BASE_AMOUNT`에는 정확히 하나의 handler가 있어야 하지만, 다른 payload type은 handler가 없어도 기존처럼 정상 동작해야 한다. handler가 없는 payload type을 위해 임시 no-op handler를 만들거나 애플리케이션 시작을 실패시키지 않는다.

Backend Job 최종 실패는 다음 단일 순서로 확정한다.

```text
Job row lock + 현재 processing token 확인
-> BASE_AMOUNT terminal failure handler
-> 기술 실패 event와 대상 상태 변경
-> Job FAILED
-> commit
```

handler와 기술 실패 service는 호출자의 transaction에 참여한다. finalizer 또는 Job failure transaction 안에서 별도의 `REQUIRES_NEW` transaction을 열어 기술 상태만 먼저 commit하지 않는다. 중간 단계가 실패하면 기술 상태와 Job 상태를 모두 rollback한다.

준비 결과의 `BatchFailure`와 단건 대상 `FAILURE`도 위 terminal handler 한 경로만 사용한다. finalizer가 기술 실패 service를 직접 호출한 뒤 terminal handler를 다시 호출하는 이중 경로를 만들지 않는다. `request_key` unique는 정상 제어 흐름을 대신하는 장치가 아니라 예상하지 못한 중복 보고를 막는 최종 방어다.

다음은 대상별 기술 실패로 계산하지 않는다.

- `request_scope = WINDOW`
- `PARTIALLY_PROCESSED`이지만 단건 대상 확인 자체는 정상 완료
- stale processing token으로 결과 확정에 실패한 오래된 worker

### 7.4 성공과 정상 0건

단건 원문의 실제 대상 확인 결과를 기준으로 기술 상태를 초기화한다.

```text
정상 데이터
-> 기술 상태 초기화
-> 수동 요청 SUCCEEDED

정상 0건
-> 기술 상태 초기화
-> 수동 요청 NO_DATA
```

기술 상태 초기화는 다음 값을 변경한다.

```text
technical_status = ACTIVE
consecutive_failure_count = 0
technical_retry_at = NULL
needs_review_at = NULL
```

기존 failure event는 감사 이력으로 보존한다. 대상 상태의 `last_failure_*`도 마지막 장애 정보로 보존하고, 현재 연속 실패 여부는 `consecutive_failure_count`와 `technical_retry_at`으로 판단한다.

Job status만 보고 정상 0건을 추측하지 않는다. 정규화 결과가 단건 대상의 관찰 결과를 명시적으로 반환하고 finalizer가 업무 상태, 기술 상태, 수동 요청과 Job을 같은 transaction에서 확정한다.

수동 정상 0건은 기존 `PUBLISHED` 데이터를 삭제하거나 업무 상태를 낮추지 않는다. `RECHECK_EXHAUSTED`도 유지하며 자동 재확인을 다시 시작하지 않는다. 정상 데이터가 있으면 종료 상태에서도 기존 정책대로 `PUBLISHED`로 복구할 수 있다.

## 8. 수동 강제 수집

### 8.1 관리자 요청 생성

신규 API:

```http
POST /api/v1/admin/nara/base-amount-collection-requests
```

요청:

```text
idempotencyKey
bidNoticeId
targetType
```

`idempotencyKey`는 클라이언트가 생성하는 필수 멱등 키다. 네트워크 오류 등으로 같은 버튼 요청을 재전송할 때는 같은 키를 사용해 기존 요청을 반환받는다. 운영자가 실제로 새 수집을 요청할 때는 새로운 키를 사용한다.

응답은 `202 Accepted`와 다음 정보를 반환한다.

```text
requestId
status
collectionRunId
duplicate
```

허용:

- 활성 공고
- `BASE_AMOUNT`, `A_VALUE`
- `UNCHECKED`, `PUBLISHED`, `RECHECK_EXHAUSTED`
- `ACTIVE`, `NEEDS_REVIEW`
- 입찰마감 후 30일 경과

거부:

- 존재하지 않거나 삭제된 공고
- 허용하지 않는 대상 종류
- 요청과 DB 상태의 구조적 불일치
- 같은 `idempotencyKey`를 다른 공고 또는 대상 종류에 재사용한 요청

같은 `idempotencyKey`의 동일 요청 또는 동일 대상의 활성 요청이 있으면 새 요청과 Run을 만들지 않고 기존 요청을 `duplicate=true`로 반환한다. 같은 `idempotencyKey`를 다른 공고 또는 대상 종류에 재사용하면 내부 정합성 오류 `C006`으로 거부한다.

### 8.2 transaction과 즉시 Airflow 실행

요청 생성 transaction:

```text
공고 확인
-> 활성 요청 확인
-> Collection Run과 BASE_AMOUNT operation 생성
-> 수동 요청 PENDING 저장
-> commit
```

commit 후 application event listener가 Airflow REST API를 호출한다.

```text
POST {baseUrl}/api/v2/dags/{manualDagId}/dagRuns
dag_run_id = mate-base-amount-manual-{requestId}
logical_date = null
conf.manualRequestId = requestId
```

Airflow의 동일 dagRunId 충돌 응답은 이미 제출된 것으로 간주한다. timeout, 429와 5xx는 제한된 전송 재시도 후 로그를 남기고 요청을 `PENDING`으로 유지한다. DB transaction 안에서 Airflow를 호출하지 않는다.

Airflow 설정은 properties로 분리한다.

```text
baseUrl
manualDagId
auth token
connect timeout
read timeout
```

로그에는 Airflow token과 전체 응답 body를 남기지 않는다.

### 8.3 처리권

Airflow는 나라장터 호출 전에 수동 요청 처리권을 획득한다.

```http
POST /internal/v1/nara/base-amount-collection-requests/{requestId}/claim
```

조건부 갱신:

```text
PENDING
-> PROCESSING
-> 새 UUID processingToken
-> processingStartedAt
```

응답에는 나라장터 호출과 Backend 접수에 필요한 Run, 공고, 대상, requestKey와 token만 반환한다.

즉시 실행 DAG와 5분 주기 안전망이 동시에 요청해도 한쪽만 처리권을 얻는다.

### 8.4 stale 복구

`PROCESSING` 시작 후 30분이 지난 요청은 복구 후보지만 상태를 무조건 되돌리지 않는다.

```text
연결 Job이 pending/processing/retry_wait
-> 공통 Job 복구에 맡김

연결 Job이 terminal
-> Job 결과로 수동 요청 정합화

원문과 Job이 없음
-> Airflow 호출 도중 유실로 판단
-> 기존 token 폐기
-> 같은 요청을 PENDING으로 복구
```

복구는 같은 `requestId`, `collectionRunId`, `requestKey`를 사용한다. 오래된 token의 원문 접수와 실패 보고는 결과를 변경하지 않는다.

## 9. 운영 조회와 재개 API

### 9.1 조치 대상 목록

```http
GET /api/v1/admin/nara/base-amount-collection-targets
```

필터:

```text
technicalStatus
businessStatus
targetType
bidNoticeNo or keyword
lastFailureFrom / lastFailureTo
page / size / sort
```

한 행은 현재 `(bidNoticeId, targetType)` 상태를 나타낸다.

```text
공고 식별과 공고명
targetType
업무 상태
technicalStatus
consecutiveFailureCount
technicalRetryAt
lastFailureAt
lastFailureCode
lastFailureMessage
needsReviewAt
```

상세 API는 최근 기술 실패 이력과 현재 상태를 함께 반환한다.

```http
GET /api/v1/admin/nara/base-amount-collection-targets/{bidNoticeId}/{targetType}
```

### 9.2 NEEDS_REVIEW 재개

```http
POST /api/v1/admin/nara/base-amount-collection-targets/{bidNoticeId}/{targetType}/resume
```

입찰마감 후 30일 이내만 허용한다.

```text
technicalStatus = ACTIVE
consecutiveFailureCount = 0
technicalRetryAt = now
lastResumedAt = now
```

기존 업무 `next_check_at`은 변경하지 않는다. 이미 도래한 업무 일정과 현재 기술 시각을 함께 만족하면 다음 자동 대상 조회에 즉시 포함된다.

### 9.3 수동 요청 목록과 상세

```http
GET /api/v1/admin/nara/base-amount-collection-requests
GET /api/v1/admin/nara/base-amount-collection-requests/{requestId}
```

필터:

```text
status
targetType
bidNoticeNo or keyword
requestedFrom / requestedTo
requestedBy
page / size / sort
```

상세:

```text
요청 정보
공고와 targetType
Collection Run
Job과 원문 연결
processing 시작·완료 시각
최종 상태
오류 코드와 제한된 메시지
요청자 principal/memberId
```

## 10. 임시 관리자 접근 경계

API 경로는 향후 관리자 화면이 사용할 최종 `/api/v1/admin/**`로 만든다.

현재:

```text
/api/v1/admin/**
-> ROLE_INTERNAL_API 필요
-> 기존 internal token으로만 호출 가능
```

향후 관리자 인증 구현 후:

```text
/api/v1/admin/**
-> ROLE_ADMIN 필요
-> HttpOnly JWT principal에서 memberId 추출
```

Controller, application use case, persistence 계약은 변경하지 않고 Security configurer와 actor resolver를 교체할 수 있게 한다.

Internal token filter는 `/internal/**`와 관리자 임시 경로를 명시적으로 구분해 적용한다. 일반 인증 사용자에게 관리자 API를 임시로 개방하지 않는다.

## 11. 동시성, 멱등성과 transaction

### 11.1 실패 보고

- `failure_events.request_key` unique가 동일 시도 중복 증가를 막는다.
- failure event insert와 대상 상태 row lock/update는 한 transaction이다.
- 기존 event가 있으면 Run, 공고, targetType 정합성을 검증한다.
- 중복 event의 failureSource와 processingJobId는 최초 기록을 유지하며 정합성 비교의 필수 동일 항목으로 사용하지 않는다.
- Airflow와 Backend가 실수로 같은 실패를 모두 보고해도 한 번만 증가한다.

### 11.2 수동 요청

- 부분 unique index가 같은 대상의 동시 활성 요청을 막는다.
- 요청 생성과 Collection Run 생성은 한 transaction이다.
- Airflow 외부 호출은 commit 후 수행한다.
- claim은 조건부 UPDATE와 새 token 발급을 한 짧은 transaction에서 처리한다.
- 나라장터 호출 중 DB transaction을 열지 않는다.
- 원문 접수와 최종 결과는 현재 token을 검증한다.

### 11.3 Job 최종 확정

- 원문 파싱과 준비는 transaction 밖에서 수행한다.
- Job token 잠금, 업무 결과, 기술 상태, 수동 요청 상태와 Job 완료는 짧은 `REQUIRES_NEW` transaction에서 확정한다.
- 예외 재시도 소진으로 Job을 `FAILED` 처리할 때도 terminal failure hook과 같은 transaction에서 대상 실패를 기록한다.
- terminal failure handler와 기술 실패 service는 이 transaction에 참여하며 내부에서 새 transaction을 시작하지 않는다.
- `BatchFailure`, 단건 대상 `FAILURE`, 예외 재시도 소진과 stale 복구 소진은 각 확정 경로에서 terminal failure handler를 정확히 한 번 호출한다.
- stale worker와 stale 수동 요청 token은 아무 결과도 변경하지 않는다.

## 12. 오류 계약

입력 오류:

- 양수가 아닌 ID
- 잘못된 targetType
- canonical requestKey 불일치
- 수동 요청 ID와 token의 한쪽만 전달
- 삭제되거나 존재하지 않는 공고

충돌·중복:

- 동일 활성 수동 요청은 기존 결과와 `duplicate=true`
- 같은 실패 event는 기존 결과와 `duplicate=true`
- stale processing token은 결과 변경 없이 명시적인 충돌 결과

내부 정합성 오류:

- requestKey가 같은데 Run·공고·targetType이 다름
- 수동 요청과 Collection Run/Job/원문 연결 불일치
- 기술 상태 제약과 실패 횟수 불일치
- terminal Job과 수동 요청 상태 불일치

외부 Airflow 오류:

- 즉시 trigger 실패는 관리자 요청 생성 HTTP 응답을 되돌리지 않는다.
- 요청은 `PENDING`에 남고 구조화 로그를 남긴다.
- 5분 주기 Pipeline이 durable fallback 역할을 한다.

오류 응답은 기존 `CommonResponse<T>`, `MateException`, 도메인 `ErrorCode` 계약을 따른다.

## 13. 패키지와 주요 책임

기존 기초금액 패키지 아래에 책임별로 둔다.

```text
application/port/input/bid/baseamount
-> 기술 상태 조회·재개
-> 실패 보고
-> 수동 요청 생성·조회·claim

application/port/out/bid/baseamount
-> 기술 상태와 실패 event
-> 수동 요청
-> 운영 조회

application/service/bid/baseamount
-> BidNoticeBaseAmountTechnicalFailureService
-> BidNoticeBaseAmountCollectionTargetRecoveryService
-> BidNoticeBaseAmountManualCollectionService
-> 조회 service

application/service/bid/baseamount/event
-> 수동 요청 commit 후 Airflow trigger

adapter/input/web/bid
-> internal Airflow API
-> 임시 내부 권한으로 보호된 admin API

adapter/out/persistence/bid
-> 기술 상태, 실패 event, 수동 요청과 조회

adapter/out/airflow
-> Airflow DAG Run REST adapter
```

공통 Job 엔진에는 payload별 terminal failure extension point만 추가한다. 기초금액 대상 상태, 관리자 요청과 Airflow 세부 계약은 공통 Job 패키지에 넣지 않는다.

## 14. 구현 순서

각 Slice는 컴파일과 Spring context가 가능한 실행 경계로 끝낸다.

### Slice 1. 기술 상태와 자동 실패 복구

- V27 기술 상태·실패 event schema만 적용
- 대상 조회의 기술 backoff 반영
- 공통 기술 실패 service
- Airflow 단건 호출 실패 internal API
- Job terminal failure extension point
- 기초금액 finalizer의 전체 실패·성공·0건 연결
- Collection Run 단위 자동 requestKey 계약

이 Slice가 끝나면 자동 단건 재확인이 실패 횟수, backoff와 `NEEDS_REVIEW`를 일관되게 관리할 수 있다.

### Slice 2. 수동 요청과 Airflow 즉시 실행

- V28 수동 요청 schema와 원문 연결
- 요청 생성과 Collection Run 원자적 생성
- commit 후 Airflow REST trigger
- 처리권 claim과 token 검증
- 수동 결과 `SUCCEEDED`, `NO_DATA`, `FAILED`
- 30분 stale 정합화·복구

이 Slice가 끝나면 상태와 기한에 관계없이 운영자가 특정 공고를 일회성으로 재수집할 수 있다.

### Slice 3. 운영 조회와 임시 관리자 API

- 조치 대상 목록·상세
- `NEEDS_REVIEW` 재개
- 수동 요청 목록·상세
- page/size/filter/sort
- `/api/v1/admin/**` 임시 내부 권한
- 향후 member actor 연결을 위한 요청자 계약

이 Slice가 끝나면 관리자 화면이 필요한 기능 계약이 준비되고, 관리자 JWT 구현 전에는 내부 토큰으로만 접근할 수 있다.

## 15. 구현 검증

구현 workflow는 코드 작성 후 다음 실행 가능성만 확인한다.

```bash
./gradlew clean compileKotlin
./gradlew ktlintCheck
./gradlew test
git diff --check
.agents/bin/workflow check
```

Flyway와 jOOQ 생성 코드가 V27 schema와 일치해야 한다. Spring context에서 terminal failure hook, Airflow adapter와 보안 configurer가 중복 또는 누락 없이 등록되어야 한다.

구체적인 테스트 파일과 시나리오 목록은 이 설계 문서에 미리 고정하지 않는다.

## 16. 장기 문서 갱신 후보

설계 승인 후 Wiki Update Check에서 다음 문서의 정합성을 갱신한다.

- `mate-docs/docs/architecture/base-amount-processing.md`
- `mate-docs/docs/domain/bid-notice-base-amount.md`
- 공통 원문 Job의 terminal failure extension point를 설명하는 관련 아키텍처 문서

장기 문서에는 다음 원칙을 남긴다.

- 업무 미공개와 기술 실패 분리
- 단건 재확인 requestKey의 Collection Run 단위
- target별 backoff와 `NEEDS_REVIEW`
- 수동 강제 수집이 자동 30일 정책을 재개하지 않는다는 점
- Backend가 요청을 먼저 보존하고 commit 후 Airflow를 트리거한다는 점
