# MAT-33 공고 0건 Collection Run 정상 완료 설계

```yaml
active_track: MAT-33-empty-collection-run
linear_issue: MAT-33
parent_issue: MAT-15
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 한눈에 보는 처리 흐름

Airflow가 30분 단위로 공고를 수집했지만 신규 공고가 한 건도 없을 수 있다. 이는 장애가 아니라 정상적인 빈 실행이다.

```text
1. Airflow가 collection run 생성
2. 나라장터 공고 목록 API 호출
3. 빈 응답 원문을 backend에 저장
4. backend가 원문을 정상 처리하고 공고 0건으로 확정
5. Airflow가 BID_NOTICE_LIST complete 호출
6. backend가 성공한 빈 원문을 확인하고 목록 작업을 COMPLETED 처리
7. Airflow는 면허제한·참가가능지역 외부 API 호출을 생략
8. Airflow가 LICENSE_LIMIT, PARTICIPATION_REGION complete를 각각 호출
9. backend가 두 작업을 0건 COMPLETED 처리
10. 등록된 모든 operation이 끝나면 collection run을 COMPLETED 처리
```

핵심은 공고 목록과 보강 작업의 증명 기준이 다르다는 점이다.

```text
BID_NOTICE_LIST
-> 실제로 나라장터 목록을 조회했다는 성공한 빈 source payload가 필요

LICENSE_LIMIT / PARTICIPATION_REGION
-> 공고 목록이 0건이면 대상 자체가 없으므로 source payload가 없어도 완료 가능
```

## 1. 목표

- 신규 공고가 없는 window를 실패가 아닌 정상 빈 실행으로 완료한다.
- 공고 목록 API를 호출하지 않았거나 처리에 실패한 상황을 정상 빈 실행과 구분한다.
- 공고가 0건이면 보강 외부 API를 호출하지 않아도 각 operation을 명시적으로 완료할 수 있게 한다.
- 기존 non-empty run과 operation complete 재호출 멱등성을 유지한다.

## 2. 범위

### 포함

- `BID_NOTICE_LIST`의 공고 0건 완료 조건
- 빈 공고 목록 source payload 검증
- 공고 0건인 `LICENSE_LIMIT` 완료 처리
- 공고 0건인 `PARTICIPATION_REGION` 완료 처리
- 빈 operation의 count와 collection run 최종 상태
- 중복 complete 회귀 테스트

### 제외

- Airflow DAG의 실제 short-circuit 구현(MAT-11에서 연결)
- 나라장터 API client 변경
- 기초금액 operation
- source payload 비동기 복구(MAT-32)
- non-empty 공고 목록의 기존 부분 실패 정책 재설계

## 3. 확정 정책

### 3.1 공고 목록 0건은 성공한 빈 원문으로 증명한다

단순히 `nara_collection_run_notices`가 0건이라는 이유만으로 목록 작업을 완료하지 않는다. 공고가 없어서 0건인지, 원문 처리 실패로 0건인지 구분해야 한다.

빈 목록 완료 조건은 모두 만족해야 한다.

1. 이번 run의 `BID_NOTICE_LIST` source payload가 한 건 이상 존재한다.
2. 해당 source payload가 모두 `PROCESSED`다.
3. source payload들의 `item_count` 합계가 0이다.
4. `nara_collection_run_notices`가 0건이다.

```text
payload 없음
-> 목록 API를 호출했다는 근거 없음
-> 완료 거부

payload RECEIVED / PROCESSING / RETRY_WAIT
-> 아직 처리 중
-> 완료 거부

payload FAILED / PARTIALLY_PROCESSED
-> 정상 빈 응답이 아님
-> 완료 거부

payload PROCESSED + item_count > 0 + run notice 0건
-> 원문과 정규화 결과 불일치
-> 완료 거부

payload PROCESSED + item_count 합계 0 + run notice 0건
-> 정상 빈 실행
-> COMPLETED
```

이번 track은 공고가 한 건 이상인 기존 완료 흐름을 바꾸지 않는다.

### 3.2 보강 operation은 source payload 없이 완료할 수 있다

`LICENSE_LIMIT`, `PARTICIPATION_REGION`은 먼저 `BID_NOTICE_LIST`가 완료됐는지 확인한다.

목록 작업이 완료됐고 run 공고가 0건이면 다음처럼 바로 완료한다.

```text
operation_status = COMPLETED
total_count = 0
fetched_count = 0
source_payload_count = 실제 존재하는 payload 수(보통 0)
error_message = null
```

공고별 대상이 없으므로 `bid_notice_enrichment_statuses`에는 `HAS_ROWS`, `NO_ROWS`, `FETCH_FAILED` row를 만들지 않는다.

### 3.3 빈 run에서 불필요하게 생긴 보강 payload는 run 성공을 막지 않는다

기존 DAG나 운영 실수로 공고 0건인 run에서 보강 API를 호출했을 수 있다. 이때 보강 payload가 존재하거나 처리 중·실패 상태여도 operation은 정상 완료한다.

이유는 이번 operation의 목표가 `이번 run 공고를 보강하는 것`이고 대상 공고가 0건이기 때문이다.

- source payload 자체의 상태와 원문은 그대로 보존한다.
- `source_payload_count`에는 실제 존재하는 수를 기록한다.
- 공고 0건 branch에서는 pending/failed payload 검사를 수행하지 않는다.
- run 공고가 한 건 이상이면 기존 payload 검증과 실패 정책을 그대로 적용한다.

### 3.4 각 operation은 Airflow가 명시적으로 완료한다

`BID_NOTICE_LIST` 완료 시 backend가 다른 operation을 자동 완료하지 않는다.

```text
Airflow -> BID_NOTICE_LIST complete
Airflow -> LICENSE_LIMIT complete
Airflow -> PARTICIPATION_REGION complete
```

Airflow는 공고 목록 complete 응답의 `totalNoticeCount=0`을 보고 보강 외부 API 호출은 생략할 수 있다. 그래도 backend complete API는 operation별로 호출한다.

이 방식은 각 작업의 상태 전이를 명확하게 남기고, 나중에 보강 operation이 추가돼도 같은 흐름을 유지한다.

### 3.5 Collection Run 최종 상태

현재 `refreshRunStatus` 규칙을 유지한다.

- 등록된 operation이 모두 `COMPLETED`면 run은 `COMPLETED`다.
- 아직 완료되지 않은 operation이 있으면 run은 `RUNNING`이다.
- 빈 run이라는 이유로 `FAILED`나 `PARTIALLY_FAILED`를 사용하지 않는다.

예:

| 호출 직후 | BID_NOTICE_LIST | LICENSE_LIMIT | PARTICIPATION_REGION | Run |
|---|---|---|---|---|
| 목록 완료 | COMPLETED | PENDING | PENDING | RUNNING |
| 면허 완료 | COMPLETED | COMPLETED | PENDING | RUNNING |
| 지역 완료 | COMPLETED | COMPLETED | COMPLETED | COMPLETED |

### 3.6 중복 완료 요청

이미 완료된 operation에 같은 complete 요청이 다시 들어오면 기존처럼 상태를 다시 계산하거나 row를 중복 생성하지 않고 `duplicate=true` 결과를 반환한다.

## 4. API 계약

기존 endpoint와 request/response를 유지한다. 새 API는 만들지 않는다.

```http
POST /internal/v1/nara/collection-runs/{collectionRunId}/operations/{operation}/complete
```

빈 run 완료 응답 예:

```json
{
  "collectionRunId": 101,
  "runStatus": "RUNNING",
  "operation": "BID_NOTICE_LIST",
  "operationStatus": "COMPLETED",
  "totalNoticeCount": 0,
  "hasRowsCount": 0,
  "noRowsCount": 0,
  "failedCount": 0,
  "duplicate": false
}
```

마지막 operation 완료 응답에서는 `runStatus=COMPLETED`가 된다.

## 5. 구현 전략

주요 구현 위치:

- `NaraCollectionRunPersistenceAdapter.completeBidNoticeList`
- `NaraCollectionRunPersistenceAdapter.completeLicenseLimit`
- `NaraCollectionRunPersistenceAdapter.completeParticipationRegion`
- 공고 목록 source payload 상태/count 조회 helper
- `NaraCollectionRunPersistenceAdapterTest`

### 5.1 공고 목록 빈 실행 판별 helper

공고 0건일 때만 호출할 작은 검증 로직을 둔다.

필요한 조회 정보:

- 이번 run의 `BID_NOTICE_LIST` payload 수
- 상태별 payload 수 또는 모든 payload 상태
- `item_count` 합계

구현 방식은 여러 count query보다 한 번의 집계 query를 우선 검토한다. 다만 읽기 어려운 복합 SQL이 되면 의미가 분명한 작은 조회 여러 개를 허용한다.

검증 실패는 기존 operation complete 입력 오류 방식에 맞춰 `MateException`으로 반환한다. 메시지는 payload 없음, 처리 미완료/실패, item count 불일치를 구분한다.

### 5.2 보강 operation의 빈 run 조기 완료

두 보강 메서드는 공통적으로 다음 순서를 따른다.

```text
1. BID_NOTICE_LIST 완료 확인
2. run notice 조회
3. notice가 0건이면 count 0으로 operation 완료 후 return
4. notice가 있으면 기존 검증·상태 확정 흐름 실행
```

`PARTICIPATION_REGION`의 source payload 존재, pending payload 검사와 stale region 삭제는 4번 이후에만 수행한다.

`LICENSE_LIMIT`도 공고 0건 branch에서는 enrichment status upsert를 호출하지 않는다.

### 5.3 스키마 변경 여부

새 테이블과 컬럼은 필요 없다. 현재 source payload 상태, item count, collection run operation count로 정책을 표현할 수 있다.

## 6. 논리적 구현 순서

### Slice 1. 공고 목록 0건 완료

- 성공한 빈 source payload 검증 추가
- `completeBidNoticeList`의 정상 빈 완료 지원
- 빈 payload 없음/처리 실패/불일치 테스트
- 기존 공고 존재 완료 회귀 테스트

### Slice 2. 면허제한·참가가능지역 0건 완료

- `LICENSE_LIMIT` 빈 run 조기 완료
- `PARTICIPATION_REGION` 빈 run 조기 완료
- source payload 없이 count 0 완료 검증
- 불필요한 payload가 있어도 대상 0건이면 완료되는 테스트

### Slice 3. Run 상태와 멱등성 검증

- operation별 명시 완료 순서에 따른 run 상태 검증
- 마지막 operation에서 run `COMPLETED` 검증
- complete 재호출 `duplicate=true` 검증
- non-empty 기존 흐름 회귀 검증

## 7. 테스트 시나리오

1. `PROCESSED`, `item_count=0`인 목록 payload가 있고 공고가 0건이다.
   - `BID_NOTICE_LIST`가 `COMPLETED`다.
   - count는 모두 0이며 source payload count만 실제 수다.

2. 공고 0건이고 목록 payload가 없다.
   - 완료 요청을 거부한다.

3. 공고 0건이고 목록 payload가 처리 중 또는 실패 상태다.
   - 완료 요청을 거부한다.

4. 목록 payload의 item count는 1 이상인데 run notice가 0건이다.
   - 원문·정규화 불일치로 완료 요청을 거부한다.

5. 목록이 완료됐고 run 공고가 0건이며 면허제한 payload가 없다.
   - `LICENSE_LIMIT`을 0건 `COMPLETED` 처리한다.

6. 목록이 완료됐고 run 공고가 0건이며 참가가능지역 payload가 없다.
   - `PARTICIPATION_REGION`을 0건 `COMPLETED` 처리한다.

7. 빈 run에 보강 payload가 처리 중 또는 실패 상태로 존재한다.
   - payload 상태는 유지한다.
   - operation은 0건 `COMPLETED` 처리한다.

8. 등록된 모든 빈 operation을 순서대로 완료한다.
   - 마지막 operation 완료 후 run이 `COMPLETED`다.

9. 완료 요청을 재호출한다.
   - `duplicate=true`이고 상태/row가 중복 변경되지 않는다.

10. 공고가 존재하는 기존 run을 완료한다.
    - 기존 `HAS_ROWS / NO_ROWS / FETCH_FAILED` 정책이 유지된다.

권장 최종 검증:

```bash
./gradlew test
./gradlew ktlintCheck
```

## 8. 완료 조건

- 정상 빈 공고 목록과 목록 수집 실패가 구분된다.
- 공고 0건인 보강 operation이 source payload 없이 완료된다.
- 빈 run에서도 operation별 명시 완료와 최종 run 상태가 일관된다.
- 기존 non-empty run과 중복 완료 동작이 회귀하지 않는다.
- Airflow가 MAT-11에서 빈 run의 외부 보강 호출을 안전하게 생략할 수 있다.
