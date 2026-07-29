# MAT-50 공고 목록 조회 기준과 최신성 계약

```yaml
status: approved
readiness: ready
active_track: MAT-50-bid-notice-query-type-freshness
linear_issue: MAT-50
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 결정

나라장터 공고 목록은 같은 시간 범위를 등록일시와 변경일시로 각각 조회한다. 두 응답은 같은 Collection Run과 같은 페이지 번호를 가질 수 있으므로 공통 Job이 조회 기준까지 식별해야 한다.

```text
등록일시 기준 1페이지
-> REGISTERED_AT

공고번호 기준 1페이지
-> BID_NOTICE_NO

변경일시 기준 1페이지
-> CHANGED_AT
```

공통 Job의 페이지 식별 기준을 다음처럼 확장한다.

```text
현재
collectionRun + operation + pageNo

변경
collectionRun + operation + queryType + pageNo
```

같은 공고번호와 공고차수의 원문은 나라장터 원본 버전 시각을 비교해 더 최신인 경우에만 `bid_notices`를 갱신한다.

```text
공고 식별
-> bidNtceNo + bidNtceOrd

원본 버전
-> chgDt가 있으면 chgDt
-> 없으면 rgstDt
```

같은 식별키에 대해 더 오래됐거나 같은 버전의 원문은 정상적인 no-op으로 처리한다. 공고차수가 다르면 기존 공고를 덮어쓰지 않고 별도 `bid_notices` 행으로 저장한다.

## 1. 현재 문제

### 1.1 등록 조회와 변경 조회의 페이지 충돌

Pipeline은 이미 `requestParams.inqryDiv`와 `requestKey`에 조회 구분을 포함한다.

```text
inqryDiv=1
-> 등록일시 기준

inqryDiv=2
-> 공고번호 기준

inqryDiv=3
-> 변경일시 기준
```

Backend 원문 테이블도 `request_params` JSON에 이 값을 보존한다. 그러나 공통 Job은 `page_no`만 구조화해 저장하며, 활성 페이지 고유성은 다음 기준이다.

```text
collection_run_id + collection_operation + page_no
```

따라서 같은 Run의 등록일시 1페이지와 변경일시 1페이지는 `requestKey`가 서로 달라도 페이지 고유 인덱스에서 충돌한다.

### 1.2 오래된 원문이 최신 공고를 덮어쓸 수 있음

`BidNoticePersistenceAdapter`는 현재 같은 `bidNtceNo + bidNtceOrd`가 존재하면 도메인 컬럼을 조건 없이 갱신한다.

비동기 Worker 처리 순서는 원문 수집 순서와 다를 수 있다.

```text
변경일시 10:15 원문을 먼저 처리
-> 최신 공고 저장

등록일시 09:00 원문을 나중에 처리
-> 현재 구현에서는 과거 내용으로 다시 덮어쓸 수 있음
```

Airflow의 `fetchedAt`은 원본 버전으로 사용할 수 없다. 오래된 응답을 늦게 재시도하면 실제 내용은 과거인데 `fetchedAt`만 최신이 될 수 있기 때문이다.

### 1.3 공고차수는 원본 버전을 대신하지 않음

나라장터 공식 정의상 `bidNtceOrd`는 재공고 또는 재입찰이 발생할 때 증가하는 입찰공고차수다.

```text
같은 bidNtceNo + 같은 bidNtceOrd
-> 같은 공고차수 안의 수정일 수 있음
-> source version 비교 필요

같은 bidNtceNo + 다른 bidNtceOrd
-> 재공고/재입찰로 생긴 별도 공고차수
-> 별도 bid_notices 행
```

## 2. 목표와 비목표

### 2.1 목표

- 공통 Job이 공고 목록의 공식 조회 기준 세 가지를 구조화해 저장한다.
- 같은 Run의 등록일시·공고번호·변경일시 페이지를 서로 다른 Job으로 저장한다.
- 기존 `requestKey` 멱등성을 유지한다.
- 조회 기준과 원문 `requestParams.inqryDiv`의 정합성을 Backend가 검증한다.
- 등록일시와 변경일시 Job을 readiness에서 하나의 `BID_NOTICE_LIST` operation으로 집계한다.
- 같은 공고차수에 대해 더 최신인 나라장터 원문만 도메인 데이터를 변경한다.
- 오래됐거나 같은 버전의 원문이 늦게 도착해도 최신 공고를 보존한다.
- 같은 공고번호의 새 공고차수는 별도 공고로 저장한다.
- 기존 DB 데이터에 가짜 원본 시각을 부여하지 않는다.
- 비동기 Worker가 동시에 같은 공고를 저장해도 DB 조건으로 최신성을 보장한다.

### 2.2 비목표

- Pipeline DAG에서 등록일시·변경일시 조회를 실제로 연결하는 작업
- 기존 증분 DAG 제거
- 공고차수 사이의 부모·자식 관계 테이블
- 이전 공고차수 삭제 또는 자동 비활성화
- 사용자 조회에서 대표 공고차수를 선택하는 정책
- 면허제한·참가가능지역·기초금액에 공고 목록용 `queryType`을 적용하는 작업
- 공통 Job token, recovery, readiness 알고리즘 변경
- Collection Run operation의 `PENDING -> RUNNING` 상태 전이 리팩토링

## 3. 용어와 데이터 단위

### 3.1 조회 기준

애플리케이션 enum은 나라장터 공식 `inqryDiv`를 명시적인 의미로 바꾼다.

| 나라장터 값 | Backend query type | 의미 |
|---|---|---|
| `1` | `REGISTERED_AT` | 등록일시 범위 조회 |
| `2` | `BID_NOTICE_NO` | 공고번호 조회 |
| `3` | `CHANGED_AT` | 변경일시 범위 조회 |

### 3.2 공고 식별키와 버전

```text
BidNoticeSourceKey
-> bidNtceNo + bidNtceOrd
```

`bidNtceOrd`가 다르면 서로 다른 공고다. 같은 키의 데이터만 원본 버전 시각을 비교한다.

```text
sourceVersionAt
-> chgDt가 유효하면 chgDt
-> chgDt가 없으면 rgstDt
```

`chgDt`와 `rgstDt`가 모두 없거나 유효하지 않으면 최신성을 증명할 수 없으므로 해당 item을 정규화 실패로 기록한다.

## 4. DB 변경

신규 Flyway migration은 현재 최신 V25 다음 번호를 사용한다.

```text
V26__bid_notice_query_type_and_freshness.sql
```

### 4.1 공통 Job 조회 기준

`nara_source_payload_processing_jobs`에 다음 컬럼을 추가한다.

```sql
query_type VARCHAR(30)
```

DB 계약은 다음과 같다.

```text
payload_type = BID_NOTICE_LIST
-> query_type 필수
-> REGISTERED_AT | BID_NOTICE_NO | CHANGED_AT

다른 payload_type
-> query_type는 NULL
```

공통 Job 테이블이 원문 JSON을 중복 저장하지 않는다. 실제 공식 요청값은 계속 `bid_notice_source_payloads.request_params.inqryDiv`에 보존한다.

### 4.2 기존 공고 목록 Job backfill

기존 `BID_NOTICE_LIST` Job은 1:1로 연결된 `bid_notice_source_payloads`에서 `request_params.inqryDiv`를 읽어 `query_type`을 채운다.

```text
"1" -> REGISTERED_AT
"2" -> BID_NOTICE_NO
"3" -> CHANGED_AT
```

다음 상태가 한 건이라도 있으면 migration을 중단한다.

- 공고 목록 Job과 연결된 원문을 찾을 수 없음
- `inqryDiv` 누락
- boolean, 객체, 배열 등 허용하지 않는 JSON 타입
- 공식 값 `1`, `2`, `3` 이외의 값
- 한 Job과 원문의 연결이 1:1 계약과 다름

기존 데이터를 삭제하거나 조회 기준을 추측하지 않는다.

### 4.3 페이지 고유성

기존 `uq_nara_source_payload_jobs_run_operation_page`를 교체한다.

공고 목록 Job:

```text
collection_run_id
+ collection_operation
+ query_type
+ page_no
```

그 밖의 Job:

```text
collection_run_id
+ collection_operation
+ page_no
```

`query_type=NULL`을 하나의 값으로 취급하지 않는 PostgreSQL 일반 unique 특성 때문에 다른 Job의 중복 방어가 약화되지 않도록, 공고 목록용과 비공고 목록용 partial unique index를 분리한다.

### 4.4 공고 원본 버전

`bid_notices`에 다음 컬럼을 추가한다.

```sql
source_version_at TIMESTAMPTZ
```

기존 행에는 임의의 `created_at`, `updated_at` 또는 현재 시각을 넣지 않는다.

```text
기존 source_version_at=NULL
-> 다음 유효한 원문이 최초 source version을 설정
```

신규 공고 목록 정규화 경로는 유효한 `source_version_at` 없이 `bid_notices`를 저장하지 않는다. 컬럼 자체는 기존 데이터의 안전한 점진 이관을 위해 이번 migration에서 nullable로 유지한다.

## 5. 원문 접수 계약

### 5.1 외부 HTTP 요청

공고 목록 원문 접수 HTTP 요청 shape은 변경하지 않는다.

```json
{
  "collectionRunId": 100,
  "collectionOperation": "BID_NOTICE_LIST",
  "requestKey": "...",
  "requestParams": {
    "inqryDiv": "3",
    "pageNo": 1
  },
  "payload": {}
}
```

별도의 top-level `queryType`을 받지 않는다. 같은 사실을 두 필드로 받아 서로 어긋날 가능성을 만들지 않기 위해 Backend가 공식 요청 파라미터에서 직접 도출한다.

### 5.2 조회 기준 변환

`BidNoticeListSourcePayloadIngestionMapper`가 `requestParams.inqryDiv`를 읽어 공통 Job insert command의 `queryType`으로 변환한다.

허용 입력:

- JSON 문자열 `"1"`, `"2"`, `"3"`
- 숫자 `1`, `2`, `3`

거부 입력:

- 누락 또는 null
- 빈 문자열
- boolean `true`, `false`
- 소수
- 배열 또는 객체
- 공식 범위 밖 값

잘못된 조회 기준은 원문과 Job을 일부만 저장하지 않고 접수 transaction 전체를 입력 오류로 종료한다.

### 5.3 공통 Job 계약 전파

다음 공통 Job command/result와 persistence mapping에 nullable query type을 추가한다.

- Job insert command/result
- requestKey 중복 조회 결과
- claim 결과에서 필요한 경우의 조회 메타데이터
- jOOQ insert와 read mapping

공고 목록 ingestion의 기존 Job 일치 검증에 `queryType`을 포함한다. 같은 `requestKey`로 조회 기준이 다른 요청을 다시 보내면 기존 Job을 정상 중복으로 반환하지 않고 데이터 정합성 오류로 처리한다.

다른 payload type은 `queryType=null`을 유지한다.

## 6. 공고 원본 버전 파싱

### 6.1 파싱 위치

공고 목록 parser가 각 raw item에서 다음 필드를 읽고 검증한다.

```text
chgDt
rgstDt
```

파싱된 item인 `NaraBidNoticeListParsedItem`에 `sourceVersionAt`을 포함한다. 저장 adapter가 raw JSON을 다시 해석하지 않는다.

### 6.2 시각 정책

나라장터 문서 형식:

```text
YYYY-MM-DD HH:MM:SS
```

나라장터 시각은 `Asia/Seoul`로 해석하고 application 경계에서는 timezone을 잃지 않는 값으로 전달한다.

선택 순서:

```text
chgDt가 존재하고 유효
-> chgDt

chgDt가 비어 있고 rgstDt가 유효
-> rgstDt

그 외
-> item 정규화 실패
```

유효하지 않은 시각을 `null`로 조용히 바꾼 뒤 저장하지 않는다. 실패 항목은 기존 `bid_notice_source_payload_failures`에 원문 item과 오류 필드를 보존한다.

### 6.3 직접 동기화 경로

현재 `BidNoticeSyncService`가 사용하는 `NaraBidNoticeDto`와 `NaraBidNotice`에도 `chgDt`, `rgstDt`를 추가한다. 공통 원문 처리 경로와 직접 동기화 경로가 서로 다른 최신성 규칙으로 `bid_notices`를 저장하지 않도록 동일한 변환 함수를 사용한다.

직접 동기화 경로를 이번 작업에서 제거하지 않는다.

## 7. 공고 저장 최신성

### 7.1 저장 command

`BidNoticeUpsertCommand`에 다음 값을 추가한다.

```text
sourceVersionAt
```

공고 목록과 직접 동기화 mapper 모두 같은 원본 버전 선택 규칙을 사용한다.

### 7.2 같은 batch 내부 중복

현재 `associateBy(key)`로 마지막 항목을 선택하는 방식 대신 같은 `BidNoticeSourceKey`별로 가장 큰 `sourceVersionAt`을 가진 항목을 선택한다.

같은 키와 같은 버전이 한 batch에 반복되면 하나만 저장 대상으로 사용한다. 응답 배열의 우연한 순서를 최신성 근거로 사용하지 않는다.

### 7.3 DB upsert 조건

공고 식별키는 계속 다음 unique constraint를 사용한다.

```text
bid_ntce_no + bid_ntce_ord
```

충돌 시 UPDATE는 DB에서 원자적으로 다음 조건을 검사한다.

```text
기존 source_version_at IS NULL
OR incoming source_version_at > existing source_version_at
```

결과:

| 상태 | 처리 |
|---|---|
| 기존 키 없음 | 새 공고 insert |
| 같은 키, incoming이 더 최신 | 기존 공고 update |
| 같은 키, 같은 버전 | no-op |
| 같은 키, incoming이 더 오래됨 | no-op |
| 같은 공고번호, 다른 공고차수 | 별도 공고 insert |

애플리케이션에서 먼저 읽은 버전만 믿지 않는다. 같은 트랜잭션에서 먼저 `INSERT ... ON CONFLICT DO NOTHING`을 실행해 신규 공고와 충돌 공고를 실제 영향 행 수로 구분한다. 충돌한 공고만 `source_version_at` 조건이 있는 `UPDATE ... WHERE ...`로 처리하며, 이 조건이 최종 저장 시점의 DB 버전을 다시 비교한다. 두 batch의 실제 영향 행 수로 `insertedCount`, `updatedCount`, `unchangedCount`를 계산한다.

### 7.4 soft delete

이번 작업은 삭제된 공고를 자동 복구하는 정책을 추가하지 않는다. 기존 soft-delete 처리와 unique key 계약을 유지하며 최신성 조건이 삭제 복구를 암묵적으로 수행하지 않게 한다.

## 8. 저장 결과와 Job 처리 건수

`BidNoticeUpsertResult`는 실제 DB 반영 결과를 구분한다.

```text
insertedCount
updatedCount
unchangedCount
```

`unchangedCount`는 같은 버전 또는 오래된 버전이라 DB를 변경하지 않은 정상 item 수다.

```text
totalCount
= insertedCount + updatedCount + unchangedCount
```

공고 목록 Job 관점에서는 최신성 비교를 정상 수행한 no-op도 성공이다.

```text
오래된 item을 무시함
-> succeededItemCount에 포함
-> failedItemCount에 포함하지 않음
```

Collection Run에는 이번 원문에서 관찰한 공고를 기록해야 하므로 DB 변경이 없던 정상 item도 `nara_collection_run_notices`에 연결한다.

실제 버전 시각을 읽지 못해 정규화에 실패한 item만 기존 item failure와 Job 실패 건수에 포함한다.

## 9. readiness와 완료 판단

공통 Job readiness는 기존대로 다음 기준으로 집계한다.

```text
collection_run_id + collection_operation
```

`queryType`별 readiness API나 operation을 새로 만들지 않는다.

예:

```text
REGISTERED_AT Job 3개
CHANGED_AT Job 1개
-> BID_NOTICE_LIST totalPayloadCount=4
```

네 Job이 모두 terminal이어야 공고 목록 operation이 완료 준비 상태가 된다. 어느 조회 기준에서든 최종 FAILED Job이 있으면 기존 완료·실패 계약을 그대로 따른다.

## 10. 트랜잭션과 동시성

### 10.1 원문 접수

기존 짧은 접수 transaction을 유지한다.

```text
operation 잠금과 접수 가능 상태 확인
-> query type 검증
-> 공통 Job 저장
-> 원문 JSON 저장
-> commit
-> AFTER_COMMIT 이벤트
```

Job과 원문 중 하나만 저장되는 상태를 허용하지 않는다.

### 10.2 원문 준비

JSON envelope 파싱, item 검증과 원본 버전 시각 계산은 기존처럼 결과 확정 transaction 밖에서 수행한다.

### 10.3 결과 확정

기존 finalizer transaction을 유지한다.

```text
Job row와 processing token 확인
-> 최신성 조건부 공고 upsert
-> Collection Run 공고 연결
-> item 실패 저장
-> Job 최종 상태 저장
-> commit
```

stale Worker는 현재 token 검증에서 결과 확정 자체가 거부된다. 서로 다른 유효 Job이 같은 공고를 동시에 처리하는 경우에는 `source_version_at`을 포함한 DB upsert 조건이 오래된 덮어쓰기를 방지한다.

## 11. 오류와 엣지 케이스

### 11.1 원문 접수 전체 거부

- `inqryDiv` 누락 또는 미지원 값
- 공고 목록이 아닌 Job에 query type 지정
- 동일 requestKey의 기존 Job과 query type 불일치
- 페이지 고유성 충돌

이 경우 원문과 Job을 일부 저장하지 않는다.

### 11.2 item 단위 실패

- `chgDt`가 존재하지만 형식이 잘못됨
- `chgDt`가 없고 `rgstDt`도 없거나 형식이 잘못됨

원문 응답 묶음은 보존하고 해당 item만 failure로 기록한다. 정상 item이 함께 있으면 Job은 기존 계약에 따라 `PARTIALLY_PROCESSED`, 전부 실패하면 `FAILED`다.

### 11.3 정상 no-op

- 기존 DB보다 오래된 원본 버전
- 기존 DB와 같은 원본 버전

오류나 재시도 대상으로 만들지 않는다. 현재 최신 데이터가 이미 보존된 정상 결과다.

### 11.4 새 공고차수

`bidNtceNo`가 같아도 `bidNtceOrd`가 다르면 버전 비교 대상이 아니다. 새 공고 행과 해당 공고의 기초금액/A 기본 상태 행을 기존 계약대로 생성한다.

## 12. 구현 단위

이번 작업은 하나의 실행 가능한 수직 Slice로 구현한다.

```text
DB query_type/source_version_at 확장과 기존 Job backfill
-> 공통 Job command/result/persistence 확장
-> 공고 목록 접수 query type 변환과 정합성 검증
-> 공고 item 원본 버전 파싱
-> 직접 동기화 DTO와 mapper 정렬
-> 조건부 최신성 upsert와 정확한 결과 건수
-> 전체 애플리케이션 컴파일과 회귀 검증
```

DB만 먼저 바꾸면 생성된 jOOQ 모델과 애플리케이션 계약이 어긋나고, 애플리케이션만 먼저 바꾸면 필요한 컬럼과 unique index가 없다. 조회 기준만 적용하고 최신성 저장을 미루면 변경일시 수집을 활성화하는 순간 오래된 원문 덮어쓰기 위험이 남는다. 따라서 이 세 계약을 같은 구현 단위에서 완성한다.

## 13. 주요 변경 대상

### 13.1 Migration

- `V26__bid_notice_query_type_and_freshness.sql`

### 13.2 공통 Job

- 공통 Job query type enum
- Job insert command/result
- Job claim/read model 중 조회 기준이 필요한 계약
- `NaraSourcePayloadProcessingJobPersistenceAdapter`

### 13.3 공고 목록 접수와 처리

- `BidNoticeListSourcePayloadIngestionMapper`
- `BidNoticeListSourcePayloadIngestionService`
- `NaraBidNoticeListPayloadParser`
- `NaraBidNoticeListParsedItem`
- 공고 목록 준비 결과와 finalizer의 기존 연결부

### 13.4 공고 저장

- `BidNoticeUpsertCommand`
- `BidNoticeUpsertResult`
- `NaraBidNoticeUpsertCommandMapper`
- `BidNoticePersistenceAdapter`

### 13.5 직접 동기화 경로

- `NaraBidNoticeDto`
- `NaraBidNotice`
- DTO 변환 mapping
- `BidNoticeSyncService`의 기존 저장 계약

## 14. 구현 검증 기준

- Flyway가 기존 공고 목록 Job의 공식 조회 기준을 손실 없이 backfill한다.
- 알 수 없는 기존 조회 기준이 있으면 migration이 명시적으로 중단된다.
- 공고 목록 Job은 query type 없이 저장되지 않는다.
- 다른 payload type의 기존 페이지 고유성이 유지된다.
- 같은 Run의 등록일시 1페이지와 변경일시 1페이지가 함께 저장된다.
- requestKey 멱등성과 query type 정합성 검증이 함께 유지된다.
- 같은 공고차수의 최신 원문만 DB 값을 변경한다.
- 동시 실행 순서와 관계없이 최종 공고 버전이 동일하다.
- 같은 버전과 오래된 버전은 성공 no-op으로 처리된다.
- 다른 공고차수는 별도 공고와 기본 상태 행을 가진다.
- readiness는 모든 query type Job을 공고 목록 operation 하나로 집계한다.
- 직접 동기화와 공통 원문 처리 경로가 같은 source version 정책을 사용한다.
- 전체 Kotlin compile, jOOQ 생성, Flyway migration, 스타일 검사와 기존 전체 회귀가 통과한다.

## 15. 장기 문서 반영

이 작업이 구현되고 검증되면 `mate-docs`의 나라장터 원문 처리 아키텍처에 다음 장기 계약을 반영한다.

- API 호출 한 번의 원문 응답 묶음과 공통 Job의 1:1 관계
- 공고 목록 조회 기준이 페이지 식별에 포함되는 이유
- 공고번호·공고차수는 식별키이고 변경일시·등록일시는 버전이라는 구분
- 수집 시각이 아니라 원천 데이터 버전으로 stale write를 차단하는 정책

구현 진행 기록이나 특정 테스트 목록은 장기 문서에 남기지 않는다.
