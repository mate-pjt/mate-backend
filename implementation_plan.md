# MAT-35 공사·물품·용역 공고 목록 공통 처리

```yaml
status: approved
readiness: ready
active_track: MAT-58-backend-business-type
linear_issue: MAT-58
repo: mate-backend
workflow: design
phase: approved
owner: design
baseline: origin/main@b4c2bab
```

## 0. 한눈에 보는 결정

나라장터의 공사·물품·용역 목록 API는 서로 다른 source operation을 사용하지만, Mate에서는 하나의 `BID_NOTICE_LIST` Collection Run operation으로 관리한다.

```text
GET_BID_PBLANC_LIST_INFO_CNSTWK -> CONSTRUCTION
GET_BID_PBLANC_LIST_INFO_THNG   -> GOODS
GET_BID_PBLANC_LIST_INFO_SERVC  -> SERVICE
```

HTTP 요청에 `businessType`을 중복해서 추가하지 않는다. 기존 `operation`을 업무 유형의 원천으로 사용하고, 공통 Job에는 operation에서 파생한 `business_type`을 실행 범위로 저장한다.

```text
HTTP operation
-> BidType 결정
-> 공통 Job business_type 저장
-> 원문 operation과 Job 업무 유형 검산
-> item.bsnsDivNm 검산
-> BidNoticeUpsertCommand.bidType
-> bid_notices.bid_type
```

기존 token fencing, retry, recovery, dispatcher, finalizer, readiness와 complete 상태 전이는 변경하지 않는다.

## 1. 목적과 비목표

### 1.1 목적

- 공사·물품·용역 공고 목록 원문을 같은 비동기 Job 엔진으로 안전하게 접수한다.
- 같은 Run의 같은 query type과 page 번호라도 업무 유형이 다르면 서로 다른 Job으로 저장한다.
- source operation을 기준으로 `CONSTRUCTION`, `GOODS`, `SERVICE`를 정확하게 저장한다.
- 나라장터 row의 `bsnsDivNm`을 보조 검산 값으로 사용해 잘못 섞인 item을 격리한다.
- 세 업무 유형의 Job을 하나의 `BID_NOTICE_LIST` readiness와 complete에서 집계한다.
- Airflow를 우회하는 Backend 공고 목록 직접 스케줄러를 제거해 수집 경로를 하나로 만든다.
- 물품·용역 기초금액 수집이 연결되기 전까지 공사용 기초금액 API가 비공사 공고를 선택하지 않게 한다.

### 1.2 비목표

- 물품·용역 구매 품목 API 수집과 정규화
- 물품·용역 기초금액 API 구현
- 첨부파일, 정정 이력, 개찰·낙찰 결과 정규화
- 공고 상세 section API 구현
- 추천 정책 변경
- `BID_NOTICE_LIST`를 업무 유형별 Collection Run operation으로 분리
- 공통 Job의 token, retry, recovery 정책 변경

## 2. 공통 데이터 흐름

```text
Airflow가 업무별 나라장터 목록 API 호출
-> 기존 source payload HTTP API에 operation과 원문 JSON 전달
-> operation에서 BidType 결정
-> 짧은 접수 transaction
   -> Collection Run operation 잠금
   -> 공통 Job 저장
   -> 원문 JSON 저장
-> commit 이후 Job ID dispatch
-> worker가 token으로 Job 선점
-> transaction 밖에서 원문 파싱과 업무 유형 검산
-> 짧은 finalizer transaction
   -> 현재 token과 PROCESSING 상태 확인
   -> 공고와 item 실패 저장
   -> Collection Run 공고 연결
   -> Job terminal 상태 확정
-> Airflow가 세 업무 유형 전체 전달 후 BID_NOTICE_LIST readiness 조회
```

## 3. HTTP와 업무 유형 계약

기존 endpoint와 요청 모양을 유지한다.

```http
POST /internal/v1/nara/source-payloads
```

허용 source operation을 확장한다.

| source operation | 저장 BidType | 공식 업무명 |
|---|---|---|
| `GET_BID_PBLANC_LIST_INFO_CNSTWK` | `CONSTRUCTION` | 공사 |
| `GET_BID_PBLANC_LIST_INFO_THNG` | `GOODS` | 물품 |
| `GET_BID_PBLANC_LIST_INFO_SERVC` | `SERVICE` | 용역 |

`NaraSourceOperation`이 operation과 `BidType`의 단일 매핑 원천이다. Controller request, ingestion service, parser가 별도 문자열 매핑을 중복 소유하지 않는다.

`requestKey`와 `requestParams`, `payloadJson`, `collectionRunId`, `collectionOperation` 계약은 유지한다. 같은 requestKey 재요청은 기존 Job과 원문을 반환하되, 기존 Job의 `businessType`과 현재 operation에서 파생한 유형까지 일치해야 한다.

## 4. 공통 Job과 DB 계약

다음 Flyway migration에서 `nara_source_payload_processing_jobs`에 nullable `business_type VARCHAR(20)`을 추가한다.

공통 테이블의 다른 Job 종류 때문에 컬럼 자체는 nullable이지만 DB CHECK로 의미를 강제한다.

```text
payload_type = BID_NOTICE_LIST
-> business_type IN (CONSTRUCTION, GOODS, SERVICE)

payload_type <> BID_NOTICE_LIST
-> business_type IS NULL
```

기존 `BID_NOTICE_LIST` Job은 연결된 `bid_notice_source_payloads.operation`을 기준으로 backfill한다.

- Job과 원문이 1:1이 아니면 migration 중단
- 알려진 세 operation이 아니면 migration 중단
- 값을 추측하거나 기본값으로 덮지 않음

기존 목록 페이지 partial unique index를 교체한다.

```text
기존:
collection_run_id + collection_operation + query_type + page_no

변경:
collection_run_id + collection_operation + business_type + query_type + page_no
```

다른 payload type의 페이지 unique index는 변경하지 않는다. 전역 `request_key` unique와 원문 테이블의 `operation`도 유지한다.

Job insert command, insert result, claim result와 persistence adapter는 `BidType?`을 저장·복원한다. Claim 이후 handler는 Job 업무 유형과 연결 원문의 source operation이 같은지 다시 확인한다.

## 5. 파싱과 공고 저장

`NaraBidNoticeListPayloadParser`는 기대 `BidType`을 입력받는다.

`bsnsDivNm` 처리 규칙:

```text
누락 또는 blank
-> source operation에서 결정한 BidType 사용

기대 유형과 같은 공식 문자열
-> 정상 item

비어 있지 않지만 다른 유형 또는 알 수 없는 값
-> BUSINESS_TYPE_MISMATCH item failure
-> errorField=bsnsDivNm
```

한 item의 불일치는 페이지 전체를 실패시키지 않는다. 정상 item은 저장하고 실패 item은 기존 실패 테이블에 남기며 Job 상태는 기존 건수 정책에 따라 `PARTIALLY_PROCESSED` 또는 `FAILED`가 된다.

검산된 `BidType`은 `NaraBidNoticeListParsedItem`에 포함하고 mapper가 이를 `BidNoticeUpsertCommand.bidType`으로 전달한다. 현재의 `BidType.CONSTRUCTION` 하드코딩을 제거한다.

공고의 도메인 식별키는 기존처럼 `bidNtceNo + bidNtceOrd`다. 같은 식별키의 기존 활성 공고와 incoming 업무 유형이 다르면 최신 버전이라는 이유로 `bid_type`을 변경하지 않는다. 이를 데이터 계약 위반으로 확정해 해당 Job을 영구 실패 경로로 보낸다.

업무별로 없는 선택 필드는 기존 mapper의 nullable/default 정책을 사용한다. 모든 업무별 원문 필드를 이번 작업에서 도메인 컬럼으로 추가하지 않는다.

## 6. 기초금액과 A 상태 안전장치

현재 공고 query는 기초금액과 A 상태 행이 존재한다고 가정하므로 물품·용역에도 두 상태 행을 만든다. 다만 물품·용역 기초금액 API가 구현되기 전에는 자동 수집 대상으로 노출하지 않는다.

```text
CONSTRUCTION base amount
-> publicationStatus=UNCHECKED
-> nextCheckAt=공고 저장 시각

GOODS / SERVICE base amount
-> publicationStatus=UNCHECKED
-> nextCheckAt=null
```

물품·용역도 기초금액이 존재할 수 있으므로 `NOT_APPLICABLE`로 거짓 확정하지 않는다. 후속 물품·용역 기초금액 작업에서 지원 유형의 `nextCheckAt`을 활성화한다.

A 상태 행은 기존 불변식을 유지해 `WAITING_BASE_AMOUNT`, `nextCheckAt=null`로 생성한다. 기초금액 처리 결과가 들어오기 전에는 독립 A값 수집 대상으로 선택되지 않는다.

## 7. 레거시 Backend 직접 수집 제거

`BidNoticeSyncScheduler`가 5분마다 공사 API를 직접 호출하는 경로는 제거한다.

이 경로는 다음 책임을 우회한다.

- Airflow 수집 일정과 재시도
- 원문 JSON 증거 보존
- Collection Run과 operation
- 공통 Processing Job과 token
- readiness와 complete

공고 목록의 운영 수집 원천은 Airflow 하나로 통일한다. 직접 수집 경로에만 사용되는 service, input port, mapper overload와 테스트는 참조를 확인한 뒤 함께 제거한다. 나라장터 client의 다른 기능까지 무관하게 삭제하지 않고 실제 참조가 없는 직접 공고 목록 vertical만 정리한다.

## 8. 트랜잭션과 오류 경계

- operation과 request 값 검증은 DB 잠금 전에 수행한다.
- Job과 원문 저장은 기존 짧은 접수 transaction을 유지한다.
- JSON 파싱과 item 검산은 transaction 밖에서 수행한다.
- 공고·실패·Run 연결·Job 완료는 기존 `REQUIRES_NEW` finalizer transaction에서 원자적으로 확정한다.
- 현재 processing token을 소유하지 않은 worker는 어떤 결과도 저장하지 않는다.
- `bsnsDivNm` 불일치는 item failure다.
- Job과 원문 업무 유형 불일치, 동일 공고 key의 기존 업무 유형 충돌은 재시도로 해결되지 않는 영구 오류다.
- 외부 API 호출은 Backend transaction에 포함하지 않는다.

## 9. 구현 Slice

### 단일 수직 Slice: `mat-35-backend-business-type`

DB migration, Job 모델, HTTP operation, ingestion 정합성, parser, mapper, 공고 저장 안전장치와 레거시 직접 스케줄러 제거를 한 번에 완성한다.

중간 Slice에서 물품·용역 operation만 허용하고 mapper는 공사로 저장하는 실행 불가능한 상태를 만들지 않는다. 내부 구현 순서는 나눌 수 있지만 Slice 완료 시점에는 신규 세 operation이 접수부터 공고 저장까지 모두 동작해야 한다.

## 10. 변경 예상 영역

- `NaraSourceOperation`, `BidType` 매핑
- 공고 목록 ingest request 문서와 mapper/service
- 공통 Job insert/claim/result 모델과 persistence adapter
- Flyway V30과 jOOQ 생성 모델
- 공고 목록 parser, parsed item, parse error code
- 공고 upsert command mapper와 persistence 불변식
- 공고 기본 기초금액/A 상태 초기화
- 공고 목록 Job handler/preparation/finalizer 경계
- 레거시 `BidNoticeSyncScheduler` 직접 수집 vertical

## 11. 구현 검증

구현 workflow에서는 Flyway/jOOQ 정합성, Kotlin 컴파일, Spring context, 저장소 형식 검사와 기존 전체 회귀 실행으로 Slice의 실행 가능성을 확인한다. 구체적인 테스트 시나리오와 테스트 매트릭스는 이 계획에서 선결하지 않는다.

## 12. Cross-repo 계약과 배포 순서

Pipeline은 다음을 보장해야 한다.

- 공사·물품·용역 각각의 등록일·변경일 전체 페이지 전달
- 모든 page task 종료 전 readiness 호출 금지
- readiness 통과 전 complete와 보강 수집 시작 금지

두 저장소 구현은 병렬로 진행할 수 있다. 배포는 새 source operation과 Job 업무 유형을 먼저 수용하는 Backend를 배포한 뒤 Pipeline을 배포한다.
