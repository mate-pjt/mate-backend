# MAT-34 Window 보강 payload의 collection run 범위 제한 설계

```yaml
active_track: MAT-34-window-enrichment-run-scope
linear_issue: MAT-34
parent_issue: MAT-15
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. 구현자가 먼저 읽을 요약

나라장터의 면허제한·참가가능지역 기간 조회 API는 공사만 조회하는 조건을 제공하지 않는다. 따라서 공사 공고만 저장한 collection run이라도 원문 응답에는 물품·용역 공고가 함께 들어올 수 있다.

현재 backend는 응답 item의 공고번호·차수를 전체 `bid_notices`에서 찾고, 찾지 못하면 `BID_NOTICE_NOT_FOUND` 실패로 기록한다. 이 방식은 이번 run에서 수집하지 않은 정상 공고를 처리 실패로 오인할 수 있다.

이번 변경의 기준은 업무 종류 문자열이 아니라 `nara_collection_run_notices`다.

```text
이번 run 공고: A, B, C
기간 API 응답: A, B, D, E

A, B -> 이번 run에 있으므로 정규화
D, E -> 이번 run 밖이므로 원본에만 보존하고 정규화에서 제외
C    -> operation complete 시 정상 0건(NO_ROWS)으로 확정
```

`bsnsDivNm=공사` 같은 고정 필터를 넣지 않는다. 나중에 물품·용역 수집을 추가해도 같은 기준을 쓸 수 있도록 공고번호·공고차수의 run 소속 여부만 판단한다.

## 1. 목표

- WINDOW source payload를 정규화할 때 현재 collection run에 포함된 공고만 도메인 데이터로 반영한다.
- 현재 run 밖의 정상 item은 실패 row를 만들지 않는다.
- 실제 대상 공고의 파싱·매핑·저장 실패는 기존 정책대로 추적한다.
- 면허제한과 참가가능지역에 같은 범위 정책을 적용한다.
- 단건 `BID_NOTICE` 처리 동작은 유지한다.

## 2. 범위

### 포함

- collection run 공고번호·차수 조회 port 보강
- 면허제한 WINDOW 정규화의 run 범위 필터
- 참가가능지역 WINDOW 정규화의 run 범위 필터
- 범위 밖 item을 제외한 성공·실패 건수 및 payload 상태 계산
- 혼합 업무 응답과 단건 회귀 테스트
- 처리 결과를 확인할 수 있는 짧은 구조화 로그

### 제외

- Airflow DAG/client 수정
- 공사·물품·용역 전체 공고 수집 지원(MAT-35)
- 공고 0건 collection run 완료 지원(MAT-33)
- 참가가능지역 비동기 복구(MAT-32)
- 관리자 API/UI
- `out_of_scope_item_count` DB 컬럼

## 3. 확정 정책

### 3.1 원본과 정규화 범위를 분리한다

Airflow가 받은 나라장터 응답은 backend에 그대로 전달하고 source payload의 `payload_json`에 전부 저장한다. backend가 원문을 훼손하거나 범위 밖 item을 삭제하지 않는다.

정규화 단계에서만 다음처럼 분류한다.

```text
WINDOW + collectionRunId 있음
-> run 공고 key 집합 조회
-> 파싱된 item의 (bidNtceNo, bidNtceOrd)가 집합에 있으면 처리
-> 집합에 없으면 제외

BID_NOTICE 단건
-> 기존 처리 유지
```

### 3.2 범위 밖 item은 실패가 아니다

현재 run에 포함되지 않은 정상 item은 다음과 같이 처리한다.

- 면허제한 그룹·요건·업종을 저장하지 않는다.
- 참가가능지역 row를 저장하지 않는다.
- `BID_NOTICE_NOT_FOUND` failure를 생성하지 않는다.
- payload 원문에는 그대로 남긴다.
- 필요하면 처리 완료 로그에 제외 건수만 기록한다.

DB에 `out_of_scope_item_count`를 추가하지 않는다. 이 값은 도메인 상태가 아니고 지금은 운영 조회 요구도 없다. 원본, run 공고 목록, 성공·실패 기록이 근거 데이터다.

### 3.3 실제 item 실패 정책은 유지한다

다음은 기존처럼 failure 테이블에 저장한다.

- 공고번호·차수 누락
- 날짜·숫자 등 원본 형식 오류
- 이번 run 대상 공고의 지역명 처리 실패
- 이번 run 대상 공고의 면허제한 처리 실패

공고번호나 차수가 없어 run 소속을 판별할 수 없는 parser failure도 이번 변경에서 조용히 버리지 않는다. 원본 데이터 품질 문제로 기존 failure 정책을 유지한다.

응답 envelope 오류, 나라장터 오류 resultCode처럼 item 단위로 나눌 수 없는 실패는 source payload 전체를 `FAILED`로 처리한다.

### 3.4 성공·실패 건수의 의미

WINDOW payload에서는 성공·실패 건수를 이번 run 처리 대상 기준으로 계산한다.

```text
원본 item 100건
이번 run 대상 성공 25건
이번 run 대상 실패 5건
run 밖 정상 item 70건

item_count = 100
succeeded_item_count = 25
failed_item_count = 5
status = PARTIALLY_PROCESSED
```

범위 밖 item은 성공에도 실패에도 포함하지 않는다.
`item_count`는 원문 응답 item 수를 유지하며, WINDOW에서는 성공·실패 합계가 `item_count`보다 작을 수 있다.

상태 규칙:

| 대상 성공 | 대상 실패 | 범위 밖 | payload 상태 |
|---:|---:|---:|---|
| 30 | 0 | 70 | `PROCESSED` |
| 25 | 5 | 70 | `PARTIALLY_PROCESSED` |
| 0 | 30 | 70 | `FAILED` |
| 0 | 0 | 100 | `PROCESSED` |

마지막 경우는 원본 페이지에 이번 run 공고가 없었지만 API 요청과 원문 저장·분류는 정상 완료됐다는 뜻이다.

### 3.5 operation complete의 공고별 상태

operation complete는 계속 `nara_collection_run_notices`를 기준으로 판단한다.

```text
run 공고 A -> 정규화 row 있음                  -> HAS_ROWS
run 공고 B -> 정상 수집 완료, 정규화 row 없음 -> NO_ROWS
run 공고 C -> 대상 item 실패 있음             -> FETCH_FAILED
```

run 밖의 D·E는 공고별 enrichment 상태를 만들지 않는다.

## 4. 구현 전략

### 4.1 collection run 공고 key 조회

기존 `NaraCollectionRunNoticePort`는 run 공고를 기록하는 기능만 제공한다. 같은 경계에서 특정 run의 공고 key를 조회할 수 있도록 보강한다.

권장 반환값은 persistence record가 아니라 기존 `BidNoticeSourceKey(bidNtceNo, bidNtceOrd)` 집합이다.

```kotlin
fun findNoticeKeys(collectionRunId: Long): Set<BidNoticeSourceKey>
```

구현은 `nara_collection_run_notices`의 활성 row만 읽는다. 업무 종류를 조건으로 넣지 않는다.

주요 대상:

- `NaraCollectionRunNoticePort`
- `NaraCollectionRunNoticePersistenceAdapter`
- 필요한 port result/model

### 4.2 면허제한 WINDOW 처리

`BidNoticeLicenseLimitSourcePayloadPersistenceAdapter.normalize`의 처리 대상을 다음 순서로 제한한다.

1. command의 request scope가 `WINDOW`인지 확인한다.
2. `collectionRunId`가 없으면 기존 입력 검증 정책으로 거부한다.
3. run 공고 key 집합을 조회한다.
4. 파싱 성공 item을 `inScopeItems`, `outOfScopeItems`로 나눈다.
5. 공고번호·차수가 있는 파싱 실패도 같은 run 범위를 적용하고, 소속을 판별할 수 없는 실패만 유지한다.
6. `inScopeItems`만 공고 조회, 그룹·요건·허용업종·검색 색인 저장 대상으로 넘긴다.
7. 범위 밖 item으로 failure를 만들지 않는다.
8. `BID_NOTICE` scope는 기존 경로를 그대로 사용한다.

### 4.3 참가가능지역 WINDOW 처리

`BidNoticeParticipationRegionSourcePayloadPersistenceAdapter.normalize`에도 동일한 순서를 적용한다.

1. WINDOW이면 run 공고 key 집합을 조회한다.
2. 파싱 성공 item을 run 소속 여부로 분리한다.
3. 공고번호·차수가 있는 파싱 실패도 같은 run 범위를 적용하고, 소속을 판별할 수 없는 실패만 유지한다.
4. 대상 item만 `bid_notices`와 연결하고 `bid_notice_participation_regions`에 upsert한다.
5. 범위 밖 item은 failure를 만들지 않는다.
6. 대상 item의 `UNMATCHED`, `NEEDS_REVIEW` 등 지역 매핑 상태는 기존 정책을 유지한다.
7. `BID_NOTICE` scope는 기존 동작을 유지한다.

### 4.4 중복 제거와 조회 횟수

- run 공고 key는 payload 처리 한 번에 한 번만 조회한다.
- 비교는 `Set<BidNoticeSourceKey>`로 수행한다.
- 같은 공고의 여러 제한 row·지역 row는 모두 처리해야 하므로 item 자체를 공고 key로 `distinct` 처리하지 않는다.
- DB 조회 조건에는 in-scope 공고 key만 전달한다.

### 4.5 로그

정상 처리 완료 시 로그가 필요하다면 다음 정도만 남긴다.

```text
sourcePayloadId, collectionRunId, requestScope,
rawItemCount, inScopeItemCount, outOfScopeItemCount,
succeededItemCount, failedItemCount
```

범위 밖 각 item을 개별 로그로 남기지 않는다. 페이지가 크면 로그만 불필요하게 증가한다.

## 5. 논리적 구현 순서

### Slice 1. Run 공고 범위 조회

- `NaraCollectionRunNoticePort`에 key 조회 계약 추가
- jOOQ adapter 구현
- 없는 run 또는 공고 0건일 때 빈 집합 반환
- 조회 단위 테스트/통합 테스트

### Slice 2. 면허제한 범위 제한

- WINDOW 파싱 성공 item을 run key로 분리
- in-scope item만 기존 정규화 경로에 전달
- 범위 밖 item을 failure에서 제외
- 단건 동작 회귀 테스트

### Slice 3. 참가가능지역 범위 제한

- 면허제한과 같은 범위 규칙 적용
- 지역 매핑 결과와 failure 정책 유지
- 단건 동작 회귀 테스트

### Slice 4. 상태·통합 검증

- 성공·실패 count와 payload 상태 검증
- operation complete의 `HAS_ROWS / NO_ROWS / FETCH_FAILED` 검증
- 두 adapter의 중복된 범위 판별이 과도하면 작은 공통 helper 추출 검토
- 전체 관련 테스트 실행

구현 agent는 위 순서를 바탕으로 리뷰 가능한 작은 slice를 다시 확정할 수 있다. 단, 면허제한과 참가가능지역 중 한쪽만 수정한 상태로 track을 완료하면 안 된다.

## 6. 테스트 시나리오

### 필수

1. WINDOW 응답에 run 대상 공고와 run 밖 공고가 섞여 있다.
   - 대상 공고만 저장된다.
   - run 밖 공고 failure가 생성되지 않는다.

2. WINDOW 응답이 모두 run 밖 공고다.
   - 도메인 row와 failure가 생성되지 않는다.
   - payload는 `PROCESSED`다.

3. run 대상 공고 item의 형식 또는 매핑이 실패한다.
   - 해당 failure가 공고번호·차수와 함께 저장된다.
   - payload 상태가 기존 부분/전체 실패 규칙과 일치한다.

4. 공고번호가 누락된 item이 있다.
   - run 소속을 판별할 수 없어도 기존 parser failure가 보존된다.

5. `BID_NOTICE` 단건 요청에서 공고를 찾지 못한다.
   - 기존 `BID_NOTICE_NOT_FOUND` 동작을 유지한다.

6. 같은 payload를 재처리한다.
   - 기존 upsert/unique 정책에 따라 중복 row가 생기지 않는다.

7. 면허제한과 참가가능지역 모두 같은 run 범위 규칙을 따른다.

### 권장 검증 명령

구현 agent가 실제 테스트 클래스 경로를 확인한 뒤 관련 테스트부터 실행하고 마지막에 전체 backend 검증을 수행한다.

```bash
./gradlew test
./gradlew ktlintCheck
```

## 7. 완료 조건

- WINDOW payload에서 현재 run 공고만 정규화된다.
- run 밖 정상 item이 failure와 `FETCH_FAILED`를 만들지 않는다.
- 실제 대상 item 실패는 기존 failure 테이블에서 추적된다.
- 면허제한과 참가가능지역이 동일한 범위 의미를 사용한다.
- 단건 처리와 기존 공고 정규화가 회귀하지 않는다.
- 물품·용역 지원을 추가해도 업무 종류 고정 조건을 제거할 필요가 없다.

## 8. 후속 작업

- MAT-33: 공고 0건 collection run 정상 완료
- MAT-11: Airflow 참가가능지역 기간 수집
- MAT-32: 참가가능지역 source payload 비동기 복구
- MAT-35: 공사·물품·용역 공통 공고 수집 구조 확장
