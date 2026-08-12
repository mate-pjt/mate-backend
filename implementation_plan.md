# MAT-67 공고 개찰·낙찰 결과 저장·조회 API

```yaml
status: approved
readiness: ready
active_track: MAT-67-bid-result-collection
linear_issue: MAT-67
repo: mate-backend
workflow: implement
phase: approved
owner: implement
baseline: origin/main@d4c9cd53acd6
cross_repo_issue: MAT-68
pipeline_change: required
```

## 0. 한눈에 보는 결정

Mate는 공고 한 건에 결과 한 건을 덮어쓰지 않는다. 나라장터가 실제로 제공하는 입찰분류와 재입찰 회차를 모두 보존한다.

```text
공고
└─ 입찰분류 bidClsfcNo
   └─ 재입찰 실행 rbidNo
      ├─ 개찰 요약과 결과 상태
      ├─ 전체 참여업체 순위
      ├─ 최종 낙찰업체
      ├─ 유찰·재입찰 상세
      └─ 복수예비가격과 추첨 결과
```

결과 실행의 식별자는 다음으로 고정한다.

```text
bid_notice_id + bid_clsfc_no + rbid_no
```

실제 검증 사례:

- `R26BK01645359-001`: `bidClsfcNo=4..8` 다섯 실행이 존재하고 분류별 참가업체와 1순위가 다르다.
- `R26BK01649062-000`: `bidClsfcNo=1..46`이 존재하며 같은 공고 안에서 개찰완료와 유찰이 섞인다.
- `R26BK01645359-001` 복수예비가격: 다섯 분류마다 15행, 총 75행이며 분류별 예정가격과 실제 추첨 결과가 다르다.

따라서 기본 공개 API는 공고 전체를 대표 결과 한 건으로 평탄화하지 않고, **입찰분류별 최신 `rbidNo` 결과를 배열로 반환**한다. 과거 `rbidNo`는 DB와 원문에 보존하되 기본 응답에서는 제외한다.

Collection Run operation은 하나다.

```text
BID_RESULT
```

그 아래 실제 나라장터 원천은 다음 source operation으로 구분한다.

```text
개찰 요약
전체 참여업체
최종 낙찰
유찰 상세
재입찰 상세
복수예비가격 상세
```

정기 운영과 과거 수집은 진입점만 다르고 이후 처리는 합류한다.

```text
정기 운영
Backend가 nextCheckAt 기준 대상 선택
-> 공고번호 단건 조회

수동 Backfill
운영자가 날짜 Window 지정
-> Window 개찰 요약에서 결과 실행 발견
-> 발견된 실행의 상세 원천을 단건 조회

공통 경로
원문 접수 -> 공통 Job -> parser -> finalizer -> 같은 결과 테이블
```

## 1. 목적과 비목표

### 1.1 목적

- 공사·물품·용역의 개찰·낙찰 원문을 requestKey 기준으로 멱등 보존한다.
- 모든 원문을 공통 Processing Job으로 비동기 처리하고 기존 token fencing, retry와 recovery를 재사용한다.
- 공고별 여러 입찰분류와 재입찰 회차의 결과를 손실 없이 저장한다.
- 개찰 1순위와 최종 낙찰자를 서로 다른 사실로 저장하고 조회한다.
- 결과 미공개, 개찰완료, 낙찰자 선정중, 최종낙찰, 유찰과 재입찰을 구분한다.
- 업무 결과 상태와 자동 재확인 상태를 분리한다.
- 전체 참여업체와 복수예비가격 목록을 완전한 원천 집합으로 검증한 뒤 원자적으로 교체한다.
- 기획 화면에 필요한 낙찰업체 카드와 참여업체 목록을 독립 section API로 제공한다.
- 장래 AI 입찰금액 추천을 위해 복수예비가격과 공식 추첨 결과를 지금부터 축적한다.
- 기존 공고 목록 원문에 이미 있는 공고기관 담당자, 수요기관 담당자 이메일과 나라장터 상세 URL을 의미에 맞게 저장·조회한다.

### 1.2 비목표

- AI 추천 모델, 추천 점수와 낙찰가 예측
- 계약체결 완료 상태와 계약 데이터
- 과거 `rbidNo` 공개 이력 API와 정정 이력 팝업
- 복수예비가격 사용자 화면과 분석용 공개 API
- 프론트 화면 구현
- 공고 담당부서 컬럼·모델·응답 placeholder 추가
- 기관 대표 연락처나 조달요청 담당자를 공고별 담당자로 대체
- 나라장터에 없는 값을 조합하거나 추론해 생성
- Pipeline이 공고 원문을 추가 가공해 담당자나 URL을 보내는 변경

## 2. 공식 원천 계약

공식 `ScsbidInfoService` 1.1과 2026-08-11 실제 JSON 응답을 기준으로 한다.

### 2.1 개찰·낙찰 원천

| 의미 | 공식 operation |
|---|---|
| 물품 개찰 요약 | `getOpengResultListInfoThng` |
| 공사 개찰 요약 | `getOpengResultListInfoCnstwk` |
| 용역 개찰 요약 | `getOpengResultListInfoServc` |
| 전체 참여업체 | `getOpengResultListInfoOpengCompt` |
| 물품 최종 낙찰 | `getScsbidListSttusThng` |
| 공사 최종 낙찰 | `getScsbidListSttusCnstwk` |
| 용역 최종 낙찰 | `getScsbidListSttusServc` |
| 유찰 상세 | `getOpengResultListInfoFailing` |
| 재입찰 상세 | `getOpengResultListInfoRebid` |
| 물품 복수예비가격 | `getOpengResultListInfoThngPreparPcDetail` |
| 공사 복수예비가격 | `getOpengResultListInfoCnstwkPreparPcDetail` |
| 용역 복수예비가격 | `getOpengResultListInfoServcPreparPcDetail` |

업무별 operation과 `BidType` 매핑은 하나의 `BidNoticeResultSourceOperation`에서 관리한다. 공통 참여업체·유찰·재입찰 API도 대상 공고의 `BidType`을 함께 보존해 Run 범위와 결과 공고를 검산한다.

### 2.2 참여업체와 최종 낙찰자

참여업체 원문은 다음 값을 보존한다.

```text
opengRank
prcbdrBizno
prcbdrNm
prcbdrCeoNm
bidprcAmt
bidprcrt
rmrk
drwtNo1, drwtNo2
bidprcDt
bidPrceEvlVal
techEvlNaturVal
techEvlVal
totalEvlAmtVal
```

최종 낙찰 원문은 다음 값을 보존한다.

```text
bidwinnrNm
bidwinnrBizno
bidwinnrCeoNm
bidwinnrAdrs
bidwinnrTelNo
sucsfbidAmt
sucsfbidRate
fnlSucsfDate
fnlSucsfCorpOfcl
```

공개 DTO는 원문 전체를 그대로 노출하지 않고 승인된 기획 범위를 따른다.

```text
최종 낙찰업체 카드
-> 업체명, 대표자명, 사업자등록번호, 주소, 연락처
-> 낙찰금액, 낙찰률, 낙찰일자

참여업체 목록
-> 순위, 업체명, 대표자명
-> 입찰일시, 입찰률, 입찰금액, 결과
```

개찰 1순위는 참여업체 순위의 첫 행이고 최종 낙찰자는 최종 낙찰 API의 결과다. 두 값이 같다고 가정하거나 한쪽으로 다른 쪽을 채우지 않는다.

### 2.3 복수예비가격

복수예비가격 한 행의 source key는 다음이다.

```text
bidResultId + compnoRsrvtnPrceSno
```

결과 실행 공통값:

```text
plnprc                    예정가격
bssamt                    기초금액
totRsrvtnPrceNum          공식 총 예비가격 수
bidwinrSlctnAplBssCntnts  낙찰자 선정 적용 기준 내용
rlOpengDt                 실제 개찰일시
bssamtBssUpNum            기초금액 기준 상위 건수
PrearngPrcePurcnstcst     예정가격 순공사비
inptDt                    원천 입력일시
```

후보별 값:

```text
compnoRsrvtnPrceSno       복수예비가격 순번
bsisPlnprc                후보 가격
drwtYn                    추첨 여부
drwtNum                   추첨 횟수
compnoRsrvtnPrceMkngDt    후보 작성일시
```

공식 응답의 `totRsrvtnPrceNum`은 실행 안에서 일관되어야 하고 허용 상한은 15다. 순번은 양의 정수이며 한 실행 안에서 중복될 수 없다. `drwtYn=Y`인 행의 가격·순번·추첨 횟수는 별도 계산으로 재구성하지 않고 공식 값을 저장한다.

### 2.4 공고기관·수요기관 담당자와 상세 URL

공식 `BidPublicInfoService` 1.2와 2026-08-10~11 공사·물품·용역 3,693건 응답을 기준으로 한다.

```text
ntceInsttOfclNm           공고기관 담당자명
ntceInsttOfclTelNo        공고기관 담당자전화번호
ntceInsttOfclEmailAdrs    공고기관 담당자이메일주소
dminsttOfclEmailAdrs      수요기관 담당자이메일주소
bidNtceDtlUrl             입찰공고 상세 URL
bidNtceUrl                입찰공고 URL
```

공고기관과 수요기관이 다른 실제 사례에서도 담당자명·전화는 공고기관 필드만 제공됐다. 수요기관 담당자 이메일은 공식 스키마에는 있지만 실측 3,693건에서 비어 있지 않은 사례가 없었으므로 nullable 희소 필드로 취급한다. 담당부서와 수요기관 담당자명·전화는 공식 스키마와 실제 response key에 없다. 따라서 담당부서는 값이 없는 nullable 속성이 아니라 **MAT-67 모델에 존재하지 않는 속성**으로 취급한다.

`UsrInfoService02/getDminsttInfo02`의 기관 대표 연락처와 `PrcrmntReqInfoService`의 조달요청 담당자·부서는 공고별 담당자와 다른 사실이므로 이번 수집에 합치지 않는다.

## 3. 상태 모델

공고 자체 상태, 시간 기반 입찰 단계와 결과 상태를 합치지 않는다.

```text
BidNoticeStatus
-> NORMAL, MODIFIED, CANCELLED, REBID

입찰 단계
-> 공고·투찰·개찰 시각으로 조회 시 계산

BidNoticeResultStatus
-> NOT_PUBLISHED, OPENED, AWARD_PENDING, AWARDED, UNSUCCESSFUL, REBID

BidNoticeResultRecheckStatus
-> ACTIVE, EXHAUSTED, COMPLETED
```

- `NOT_PUBLISHED`: 예정 개찰시각이 지났지만 아직 개찰 결과가 공개되지 않음
- `OPENED`: 개찰 결과가 공개됨
- `AWARD_PENDING`: 개찰은 끝났지만 최종 낙찰 결과는 아직 없음
- `AWARDED`: 최종 낙찰 결과가 존재함
- `UNSUCCESSFUL`: 공식 유찰 결과
- `REBID`: 공식 재입찰 결과
- `EXHAUSTED`: 자동 확인 기한 종료이며 업무 실패가 아님

입찰분류가 여러 개면 상태도 결과 실행마다 따로 보존한다. 공고 전체에 임의의 우선순위를 적용해 하나의 대표 결과 상태를 만들지 않는다. 공고 취소는 기존 결과를 삭제하지 않고 모든 자동 재확인만 종료한다.

상태 전이는 공식 결과를 기준으로만 수행한다.

```text
개찰 요약 없음
-> NOT_PUBLISHED 유지

개찰완료 요약 발견
-> OPENED

같은 조회 흐름에서 최종 낙찰 0건
-> AWARD_PENDING

최종 낙찰 발견
-> AWARDED

유찰 상세 발견
-> UNSUCCESSFUL

재입찰 상세 발견
-> 기존 실행 REBID
-> 새 rbidNo와 개찰시각을 알 수 있으면 새 실행의 확인 시작
```

재입찰 응답의 전이 정보는 두 결과 실행에 나누어 저장한다. 기존 실행은 `REBID` 상태와 그 전이를 설명하는 재입찰 사유·입찰마감·개찰시각을 소유한다. 응답에서 새로 발견한 `rbidNo` 실행은 `NOT_PUBLISHED` 상태와 다음 확인 기준인 `plannedOpenAt`만 소유한다. 새 실행에 이전 실행의 전이 사유를 복사하지 않는다.

정상 0건과 외부 호출 실패를 구분한다. 최종 낙찰 정상 0건은 Job 성공이며 `AWARD_PENDING` 재확인 대상이다. timeout, HTTP 오류와 나라장터 업무 오류는 Job 또는 target 실패다.

## 4. 재확인 정책

시간 계산은 주입된 `Clock`과 `Asia/Seoul` 기준을 사용한다. 간격과 기한은 `BidNoticeResultRecheckProperties`로 관리하고 코드 상수로 숨기지 않는다.

### 4.1 개찰 결과 미공개

예정 개찰시각을 기준으로 다음처럼 계산한다.

| 구간 | 재확인 간격 |
|---|---|
| 개찰 10분 후 | 최초 확인 |
| 최초 2시간 | 10분 |
| 2시간 초과~3일 | 1시간 |
| 4일~7일 | 6시간 |
| 8일~30일 | 1일 |
| 30일 초과 | `EXHAUSTED`, `nextCheckAt=NULL` |

### 4.2 최종 낙찰 대기

개찰 완료 후 `AWARD_PENDING`이면 실제 개찰일 기준 하루 간격으로 확인한다. 90일 뒤에도 최종 낙찰 결과가 없으면:

```text
resultStatus=AWARD_PENDING
recheckStatus=EXHAUSTED
nextCheckAt=NULL
```

### 4.3 종료 조건

- `AWARDED`: `COMPLETED`
- `UNSUCCESSFUL`이며 재입찰 정보 없음: `COMPLETED`
- `REBID`: 기존 실행은 `COMPLETED`, 새 실행은 새 개찰시각 10분 후 확인
- 공고 `CANCELLED`: 관련 discovery와 결과 재확인 모두 `COMPLETED`
- 기한 초과: `EXHAUSTED`

`EXHAUSTED`는 Collection Run 실패 건수에 포함하지 않는다. 관리자가 수동 Backfill 또는 repair를 실행해 결과를 발견하면 최신 공식 결과를 저장하고 상태를 정상적으로 종결할 수 있다.

## 5. DB 계약

현재 최신 `V39__authentication_foundation` 다음 migration을 사용한다.

### 5.1 V40 공고기관·수요기관 담당자와 상세 URL

`bid_notices`에 다음 nullable 컬럼을 추가한다.

```text
notice_agency_officer_name  VARCHAR(35)
notice_agency_officer_phone VARCHAR(25)
notice_agency_officer_email VARCHAR(100)
demand_agency_officer_email VARCHAR(100)
```

공고기관 담당자명·전화·이메일은 `ntceInsttOfcl*` 필드이고, 수요기관에서 공식적으로 제공하는 공고별 담당자 정보는 `dminsttOfclEmailAdrs` 하나뿐이다. 서로 의미가 다르므로 한쪽 값으로 다른 쪽을 채우지 않는다.

기존 `notice_url VARCHAR(1000)`은 유지한다. 공식 상세 URL 최대 길이 512를 수용하며 기존 외부 계약을 깨지 않는다. 기존 데이터는 추측 backfill하지 않는다.

V40에는 `department_name` 또는 같은 의미의 담당부서 컬럼을 만들지 않는다. 수요기관 담당자명·전화 컬럼도 공식 공고 원천에 없으므로 추가하지 않는다.

### 5.2 V41 BID_RESULT 공통 계약

- `NaraCollectionRunOperation.BID_RESULT`
- `NaraSourcePayloadType.BID_RESULT`
- `nara_collection_run_operations` operation CHECK 확장
- `nara_source_payload_processing_jobs` payload type/operation 결합 CHECK 확장
- BID_RESULT Job은 기존 `query_type`과 `business_type`을 억지로 재사용하지 않고 원문 테이블의 request scope, source operation과 business type을 단일 원천으로 둔다.
- 기존 다른 page unique index에서 BID_RESULT를 제외하고, BID_RESULT의 논리 페이지 중복은 아래 원문/target 제약으로 막는다.

### 5.3 결과 실행

`bid_notice_results`

- `id`
- `bid_notice_id`
- `bid_clsfc_no`
- `rbid_no`
- `result_status`
- 예정·실제 개찰시각, 참가업체 수
- 개찰 요약의 안전한 표시 필드
- 최종 낙찰업체명, 사업자등록번호, 대표자명, 주소, 전화번호
- 최종 낙찰금액·낙찰률·낙찰일자
- 유찰 사유와 재입찰 사유·마감·개찰시각
- 생성·수정·삭제 시각
- 활성 unique: `(bid_notice_id, bid_clsfc_no, rbid_no)`

`bid_notice_result_source_states`

- `bid_result_id + source_operation` unique
- 마지막 적용 원천의 공식 source version 또는 observedAt
- 같은 version의 결정적 tie-break용 sourcePayloadId/targetId
- 마지막 정상 관측 시각과 `HAS_ROWS`, `NO_ROWS`, `FETCH_FAILED`

원천 종류마다 최신성 시간이 다르므로 결과 전체에 source version 하나를 두지 않는다. 개찰 요약, 참여업체, 낙찰, 유찰, 재입찰과 복수예비가격이 서로의 최신성 판단을 막지 않게 projection별 상태를 둔다.

source별 최신성 판정과 결과 실행 상태 전이는 별도 규칙이다. 각 source state에서 최신·동일·과거 version을 먼저 판정한 뒤, 적용 가능한 관측만 상태 전이 정책을 통과시킨다. 개찰 요약, 참여업체, 복수예비가격과 정상 0건은 이미 확정된 `AWARDED`, `UNSUCCESSFUL`, `REBID`를 약화시키지 않는다. 늦은 `OPENED` 개찰 요약은 terminal 상태뿐 아니라 참가업체 수·개찰 시각·표시 메시지 같은 공유 projection도 덮어쓰지 않고 source 관측만 기록한다. 최종 낙찰 정상 0건의 `AWARD_PENDING`도 비종결 실행에만 적용한다.

상태 전이는 다음 비대칭 표를 따른다.

- `OPENED`, `AWARD_PENDING`, `NOT_PUBLISHED`에서 공식 terminal 상태로의 전이는 허용한다.
- 같은 terminal 상태의 재관측은 멱등으로 허용한다.
- `UNSUCCESSFUL -> REBID`는 유찰 확인 뒤 재입찰 상세가 후속 도착하는 정상 전이이므로 허용한다.
- `REBID -> UNSUCCESSFUL`, `AWARDED -> UNSUCCESSFUL/REBID`, `UNSUCCESSFUL/REBID -> AWARDED`처럼 이미 확정된 공식 사실과 충돌하거나 역행하는 전이는 거부한다.
- terminal에서 `OPENED`, `AWARD_PENDING`, `NOT_PUBLISHED`로의 강등은 거부하거나 기존 상태를 보존한다.

서로 다른 공식 terminal source가 허용되지 않은 상태를 요구하면 source version끼리 비교하거나 마지막 쓰기를 선택하지 않고 불변식 오류로 처리한다.

### 5.4 재확인 상태

`bid_notice_result_recheck_states`

- 초기 공고 결과 발견용 notice-level state
- 결과 발견 후 `bid_result_id`별 state
- phase: `OPENING_RESULT`, `FINAL_AWARD`
- recheckStatus, nextCheckAt, 기준 개찰시각
- lastCheckedAt, exhaustedAt, completedAt
- 활성 공고 discovery 한 건과 결과 실행별 state 한 건을 partial unique로 강제

공고 목록 async finalizer는 기존 `REQUIRES_NEW` transaction에서 실제 insert/update된 `appliedNoticeKeys`에 해당하는 command만 골라 application 계층의 recheck lifecycle port에 전달한다. persistence adapter가 다른 업무 lifecycle을 orchestration하지 않는다. 이후 다른 공고 저장 use case가 생기면 같은 application orchestration을 명시적으로 재사용한다.

유효한 `openAt`이 있고 취소 상태가 아닌 최신 적용 공고는 notice-level discovery state를 멱등 생성한다. 미래 개찰은 `openAt + initialDelay`, 개찰시각은 지났지만 `openAt + initialDelay` 전이면 여전히 미래의 최초 slot을 사용한다. 최초 slot까지 지났고 자동 확인 기한 안이면 현재 시각 이하의 가장 최근 고정 slot을 저장해 즉시 due로 만든다. 자동 확인 기한을 이미 넘은 오래된 공고는 처음부터 `EXHAUSTED`로 저장하고 정식 과거 수집은 수동 Backfill 경계가 담당한다.

공고 최신 원문이 개찰시각을 변경하면 아직 결과가 없는 ACTIVE discovery의 기준 시각과 nextCheckAt만 최신 공고 버전에 맞춰 갱신한다. 실제 적용되지 않은 동일·과거 버전은 state를 다시 열지 않는다. `CANCELLED`는 관련 ACTIVE state를 `COMPLETED`로 종결한다.

### 5.5 참여업체와 복수예비가격

`bid_notice_result_participants`

- `bid_result_id`
- 순위, 업체 사업자등록번호, 업체명, 대표자명
- 입찰금액·입찰률·입찰일시·결과 비고
- 추첨번호 1·2와 공식 평가점수
- 안정된 source row order
- 활성 목록은 결과 실행 하나에 귀속

`bid_notice_result_reserve_prices`

- `bid_result_id`
- `sequence_no` (`compnoRsrvtnPrceSno`)
- 후보 가격, 추첨 여부, 추첨 횟수, 작성일시
- 활성 unique: `(bid_result_id, sequence_no)`
- sequence `1..15`, 추첨 횟수 음수 금지

복수예비가격의 실행 공통값인 예정가격, 기초금액, 총 건수, 낙찰자 선정 기준, 실제 개찰일시, 기준 상위 건수와 예정가격 순공사비는 최종 공개 projection에서는 `bid_notice_results`에 한 번만 저장한다. 다만 전체 page 확정 전의 staging에서는 page 사이의 공통값 모순을 검증할 수 있도록 각 원문 item의 정규화 증거에 함께 보존한다.

### 5.6 원문, target, staging과 실패

`bid_notice_result_source_payloads`

- processingJobId 1:1
- requestKey unique
- source operation, request scope `WINDOW|BID_NOTICE`, businessType
- requestParams, payloadJson, fetchedAt
- collectionRunId, collectionOperation=`BID_RESULT`, pageNo
- direct targetId와 targetPageCount
- itemCount

`bid_notice_result_source_payload_observations`

- 정상적으로 envelope 정규화가 끝난 source payload와 1:1
- `HAS_ROWS`, `NO_ROWS`만 허용하고 malformed envelope는 observation을 만들지 않은 채 Job 실패로 확정
- 응답 `numOfRows`, `totalCount`와 성공·실패·제외 item count
- 정상 0건은 `NO_ROWS`, `totalCount=0`, 세 item count 모두 0
- 각 count의 nonnegative와 상태별 lifecycle은 DB CHECK로 강제
- `succeeded + failed + excluded = source_payload.item_count`는 cross-table 불변식이므로 finalizer가 검산
- 원문 JSON은 외부 증거, observation은 검증된 page 처리 산출물이라는 책임을 분리

`bid_notice_result_source_failures`

- sourcePayloadId + itemIndex 멱등 key
- 가능한 경우 bidNoticeId와 bidResultId
- errorCode, errorField, errorMessage, rawItemJson
- OPEN/RESOLVED 상태와 해결 시각

`bid_notice_result_collection_targets`

- Run, source operation, 대상 공고와 선택적인 bidResultId
- immutable canonical requestKey
- expectedPayloadCount
- outcome: `PENDING`, `SOURCE_RECEIVED`, `NO_DATA`, `EXTERNAL_FAILED`, `NOTICE_DELETED`
- resolvedAt와 externalFailureEventId
- notice-level source와 result-level source의 partial unique

`bid_notice_result_detail_target_snapshots`

- `collection_run_id + collection_operation` unique이며 operation은 `BID_RESULT`만 허용
- `finalized_at`
- `selected_target_count` (`0` 이상)
- 해당 Run의 detail target 집합을 확정했다는 명시적 marker
- target이 0건이어도 marker 한 행을 저장해 "미확정"과 "0건 확정"을 구분
- Collection Run operation을 잠근 transaction에서 detail target 저장과 marker 저장을 함께 수행
- marker가 이미 있으면 현재 결과를 다시 조회해 target을 재선정하지 않고 저장된 count를 멱등 반환

`bid_notice_result_target_payloads`

- targetId + sourcePayloadId
- 여러 page가 한 target에 속한다는 실행 증거

`bid_notice_result_participant_staging_rows`

`bid_notice_result_reserve_price_staging_rows`

- source payload page를 처리하며 바로 현재 목록을 교체하지 않고 target별로 누적
- sourcePayloadId + itemIndex 멱등
- participant row에는 page `fetchedAt`에서 선택한 effective source version을 함께 보존
- reserve row에는 공식 `inptDt` 또는 승인된 fallback으로 선택한 effective source version과 실행 공통값을 함께 보존
- reserve 실행 공통값은 예정가격, 기초금액, 선언 건수, 낙찰자 선정 기준, 실제 개찰일시, 기준 상위 건수와 예정가격 순공사비다.
- staging에서는 cross-page 모순을 판정하기 위해 공통값을 원문 item별 증거로 보존하고, 최종 공개 projection에서만 결과 실행 한 건으로 정규화한다.
- operation/target 완료 전 전체 page, source key, version과 공통값을 검산하는 근거
- reserve sequence의 cross-page unique는 두지 않는다. 중복·누락은 모든 page가 모인 뒤 구조화된 target 실패로 판정한다.

`bid_notice_result_collection_failure_events`

- 나라장터 최종 호출 실패를 target과 canonical requestKey에 연결
- URL, serviceKey와 원문 전체를 저장하지 않고 안전한 오류 분류만 저장
- 같은 실패 보고는 멱등

## 6. 공고 기본정보 보완

공식 입찰공고정보서비스 1.2의 다음 필드를 기존 공고 목록 parser에서 읽는다.

```text
ntceInsttOfclNm
ntceInsttOfclTelNo
ntceInsttOfclEmailAdrs
dminsttOfclEmailAdrs
bidNtceDtlUrl
bidNtceUrl
```

선택 문자열은 누락·null·blank를 `NULL`로 정규화하고 바깥 공백만 제거한다. 이름·전화·이메일은 공식 최대 길이를 넘으면 자르지 않고 item 데이터 오류로 처리한다. 전화번호를 E.164로 추측 변환하거나 이메일을 다른 값으로 보정하지 않는다. 제어문자와 HTTP 응답에 안전하지 않은 값은 거부한다.

공식 스키마와 2026-08-10~11 공사·물품·용역 3,693건 실측을 기준으로 의미를 다음처럼 고정한다.

- `ntceInsttOfclNm`, `ntceInsttOfclTelNo`, `ntceInsttOfclEmailAdrs`: 해당 공고의 공고기관 담당자
- `dminsttOfclEmailAdrs`: 수요기관 담당자 이메일. 실측에서는 비어 있지 않은 사례가 0건이었지만 공식 필드이므로 nullable로 보존
- 공고기관과 수요기관이 다르더라도 공고기관 담당자명·전화를 수요기관 담당자로 복제하지 않음
- `UsrInfoService02/getDminsttInfo02`의 기관 대표 전화·팩스·주소는 공고별 담당자가 아니므로 대체값으로 사용하지 않음
- `PrcrmntReqInfoService`의 조달요청 담당자·부서는 다른 업무 의미이고 모든 공고에 존재하지 않으므로 추가 호출하거나 공고 담당자로 사용하지 않음
- 공식 공고 응답에 없는 담당부서, 수요기관 담당자명·전화는 추측하지 않음

검증된 parsed item부터 저장·조회 경계까지 허용하는 기관 연락 필드는 다음으로 닫는다.

```text
noticeAgencyName
noticeAgencyOfficerName
noticeAgencyOfficerPhone
noticeAgencyOfficerEmail
demandAgencyName
demandAgencyOfficerEmail
noticeUrl
```

`departmentName`은 parser 결과, upsert command, domain entity, persistence read model, application result와 Web response DTO 어디에도 추가하지 않는다. null이나 `-`를 내리기 위한 placeholder도 만들지 않는다.

URL 선택 규칙:

```text
유효한 bidNtceDtlUrl 존재
-> noticeUrl로 사용

bidNtceDtlUrl 누락/blank + 유효한 bidNtceUrl 존재
-> fallback 허용

두 값 모두 없음
-> noticeUrl=NULL

우선 필드가 존재하지만 잘못됨
-> fallback으로 숨기지 않고 item 오류
```

`NaraBidNoticeDetailUrlPolicy`는 두 공식 URL 필드의 의미를 구분해 검증한다.

- HTTPS
- host는 정확히 `www.g2b.go.kr`
- `bidNtceDtlUrl`과 fallback `bidNtceUrl`은 서로 다른 원천 필드로 취급하고 우선순위와 fallback 정책을 분리
- 공식 문서와 2026-08-10~11 공사·물품·용역 2,903건 실측에서 두 필드는 모두 `/link/PNPE027_01/single/` path와 같은 query 계약을 사용
- 두 필드의 `Source`와 `Rule`은 독립적으로 유지하고, 향후 공식 계약이 달라지는 경우 해당 필드의 allowlist만 변경
- userinfo와 fragment 없음
- 각 URL 종류가 제공하는 공고번호·차수 query가 현재 item과 일치
- 중복 query key와 인코딩 우회 거부
- 임의 URL 조합 금지

검증된 값은 parsed item에 넣고 mapper는 다시 원문 JSON을 읽지 않는다.

```text
NaraBidNoticeListPayloadParser
-> NaraBidNoticeListParsedItem
-> BidNoticeUpsertCommand
-> BidNotice / BidNoticePersistenceAdapter
-> BidNoticeDetailReadModel
-> BidNoticeDetailResult.Agencies / OriginalNotice
-> BidNoticeDetailResponse
```

공고기관 담당자, 수요기관 담당자 이메일과 URL은 공고의 다른 본문 필드와 같은 조건부 upsert에 포함한다.

```sql
source_version_at IS NULL
OR source_version_at < incoming_source_version_at
```

따라서 오래된 원문은 최신 담당자와 URL을 덮어쓰지 않는다. Pipeline은 이미 원문 전체를 보내므로 변경이 없다.

## 7. 정기 재확인 Run과 target snapshot

정기 Airflow DAG는 Backend에 대상 선정을 요청한다.

```http
POST /internal/v1/nara/bid-result-recheck-runs
```

요청은 기존 recheck Run 패턴에 맞춰 `collectionRunKey`, windowStart, windowEnd와 limit을 받는다. Backend는 `nextCheckAt <= now`인 ACTIVE state를 잠그고 같은 공고의 due state를 한 target으로 그룹화해 `INCREMENTAL` Run, `BID_RESULT` operation과 immutable target snapshot을 한 transaction에서 생성한다.

`limit`은 state 수가 아니라 공고 target 수다. 공고별 가장 이른 `nextCheckAt`, `bidNoticeId` 순으로 후보를 확인하고, `bid-result-recheck-notice` 전용 advisory lock namespace와 seed로 서로 다른 Run key의 동시 선정을 직렬화한다. 잠금 뒤 ACTIVE, due, 미예약 상태를 다시 검증하고 같은 공고의 due state를 모두 ID 순서로 잠근다. 이미 다른 Run이 예약한 state는 unique 위반에 의존하지 않고 제외한다.

한 공고에 `OPENING_RESULT` state가 하나라도 있으면 target phase는 `OPENING_RESULT`, 전부 `FINAL_AWARD`이면 `FINAL_AWARD`다. `selectedNextCheckAt`은 모든 선택 state 중 가장 이른 값이고, `selectedBaseOpenAt`은 null이 아닌 기준 개찰시각 중 가장 이른 값이며 모두 null이면 null이다. 두 값은 target과 reservation에 snapshot으로 저장하고 멱등 응답에서 현재 state를 다시 읽어 계산하지 않는다.

`bid_notice_result_recheck_run_snapshots`는 요청 limit, 선택 target 수와 state 수를 저장한다. target이 0건이어도 Run, BID_RESULT operation과 marker를 생성해 같은 key 재요청이 새 due 대상을 재선정하지 않게 한다. `bid_notice_result_recheck_state_reservations`는 Run, SUMMARY target, 공고, state/target phase와 선정 시각을 composite FK와 CHECK로 검증하며, 같은 state에는 미해제 reservation이 하나만 존재할 수 있다. 후보 조회와 공고 전용 advisory lock 획득 후 재검산에서는 해당 공고에 미해제 reservation이 하나라도 있으면 공고 전체를 제외한다. reservation이 모두 release된 뒤에만 그 공고의 현재 due state를 새 Run이 다시 선정할 수 있다. target의 기존 result 집합도 immutable target-result snapshot으로 함께 저장한다.

응답은 원문 JSON 없이 다음 실행 정보만 반환한다.

- collectionRunId와 operation
- targetId, bidNoticeId, 공고번호·차수, businessType
- 확인 phase와 canonical requestKey
- 기준 개찰시각과 nextCheckAt

신규 Run은 201, 같은 `collectionRunKey`의 멱등 재호출은 200이며 기존 `CommonResponse`를 사용한다.

```json
{
  "isSuccess": true,
  "data": {
    "collectionRunId": 1201,
    "operation": "BID_RESULT",
    "duplicate": false,
    "targets": [
      {
        "targetId": 8001,
        "bidNoticeId": 42,
        "businessType": "GOODS",
        "phase": "OPENING_RESULT",
        "requestKey": "backend-issued-canonical-key"
      }
    ]
  }
}
```

같은 `collectionRunKey` 재요청은 기존 Run의 window, mode와 limit 등 논리 요청이 일치하면 현재 due 대상을 다시 선정하지 않고 저장된 immutable target snapshot을 `duplicate=true`로 반환한다. 같은 key에 다른 논리 요청을 보내면 충돌로 거부한다. 공고 취소 또는 soft delete는 신규 target에서 제외하고 이미 snapshot된 공고가 이후 삭제되면 `NOTICE_DELETED`로 종결한다.

활성 reservation은 다음 recheck schedule 또는 `COMPLETED`/`EXHAUSTED` 상태 확정과 같은 transaction에서만 해제한다. 정상 성공, 부분 처리 실패, Job 실패, 외부 호출 실패, `NO_DATA`, `NOTICE_DELETED`와 operation 중단·복구를 후속 recheck policy/readiness/complete 경계가 모두 처리해야 한다. 이번 snapshot Slice는 reservation을 생성하지만 임의 timeout으로 해제하지 않으며, 미완료 Run은 같은 `collectionRunKey`로 재개한다.

## 8. 수동 Window Backfill

Backfill은 자동 상시 스케줄이 아니다. 운영자가 기간과 업무 유형을 지정해 Pipeline을 실행한다.

```text
Window 개찰 요약 페이지 수집
-> Backend 원문/Job 저장
-> 결과 실행 key 발견
-> 부모 공고와 연결
-> 같은 Run의 직접 상세 target 확정
-> 참여업체·낙찰·유찰·재입찰·복수예비가격 단건 조회
```

Window 페이지와 단건 상세는 같은 `bid_notice_result_source_payloads`, parser와 finalizer를 사용한다. 별도 Backfill 저장 모델이나 느슨한 parser를 만들지 않는다.

### 8.1 부모 공고가 없는 결과

결과 원문은 부모 공고 조회 전에 저장한다.

```text
부모 bid_notice 존재
-> 결과 정규화 저장

부모 bid_notice 없음
-> 임시 공고 생성 금지
-> 조용한 skip 금지
-> BID_NOTICE_NOT_FOUND item failure
```

- 정상 결과와 누락 결과가 섞인 페이지: Job `PARTIALLY_PROCESSED`
- 모든 item의 부모 공고가 없음: Job `FAILED`
- Collection Run: 성공·실패 비율에 따라 `PARTIALLY_FAILED` 또는 `FAILED`

운영 복구 순서:

```text
1. 해당 과거 기간의 BID_NOTICE_LIST Backfill
2. 누락 공고 저장 확인
3. 동일 결과 기간을 새 BID_RESULT Backfill Run으로 재실행
4. requestKey·결과 key·source version으로 멱등 수렴
```

Pipeline은 `BID_NOTICE_NOT_FOUND`를 나라장터 일시 오류로 분류해 같은 결과 호출만 반복하지 않는다.

## 9. 원문 접수와 공통 Job

하나의 내부 endpoint에서 source operation을 명시적으로 받는다.

```http
POST /internal/v1/nara/bid-result-source-payloads
```

요청은 기존 원문 envelope를 따른다.

```text
source=NARA
sourceOperation
requestScope=WINDOW|BID_NOTICE
businessType
requestKey
requestParams
payloadJson
fetchedAt
collectionRunId
collectionOperation=BID_RESULT
pageNo
targetId/targetPageCount (direct만)
```

접수 순서:

```text
문자열·enum·page·scope·target 검증
-> BID_RESULT operation 잠금
-> requestKey 기존 Job 조회
-> 중복이면 논리 요청 전체 일치 검증
-> 신규 BID_RESULT Job과 원문 JSON 저장
-> commit
-> AFTER_COMMIT Job ID dispatch
```

HTTP 성공은 원문과 Job의 안전한 접수만 의미한다. 정상 중복은 기존 Job snapshot과 `duplicate=true`를 반환한다. 같은 requestKey를 다른 operation, 공고, 분류, 회차, page 또는 target에 재사용하면 C006이다.

duplicate 검산은 요청 identity만 비교한다. 최초 저장 뒤 HTTP 응답만 유실되면 Pipeline이 같은 canonical requestKey로 나라장터를 다시 조회할 수 있으므로 재전송된 `payloadJson`, `fetchedAt`, raw `itemCount`는 기존 원문과 비교하지 않는다. 최초 저장 원문과 Job count snapshot을 이 논리 요청의 증거로 유지한다. `requestParams`에는 serviceKey, URL, 호출 시각과 같은 비밀·비결정적 값 없이 공식 호출에 사용한 canonical 요청 조건만 저장한다. Backend는 scope와 target binding별 허용 key 집합을 완전 일치로 검증하고 `type=json`, Window `inqryDiv=1`, notice-level 예비가격 `inqryDiv=2`, 그 외 notice-level `inqryDiv=4`를 강제한다. 알 수 없는 추가 key는 원문 metadata 저장 전에 거부한다.

신규 원문 접수는 201, 멱등 중복은 200이며 기존 `CommonResponse` 안에 `processingJobId`, `status`, item count snapshot과 `duplicate`를 반환한다. 원문 JSON과 원천 URL은 응답하지 않는다.

```json
{
  "isSuccess": true,
  "data": {
    "processingJobId": 9101,
    "status": "RECEIVED",
    "receivedItemCount": 20,
    "duplicate": false
  }
}
```

Window 원문은 targetId가 없어야 한다. Direct 원문은 Backend가 발급한 targetId와 canonical requestKey를 사용한다. 여러 page이면 `${directRequestKey}:page=${pageNo}`처럼 Backend가 정의한 결정적 page key를 사용하고 모든 page의 targetPageCount가 같아야 한다.

Direct `requestParams`는 공식 API 호출에 실제로 사용한 값만 저장한다. notice-level인 개찰요약·최종낙찰·복수예비가격은 pagination과 `bidNtceNo`만 요청 identity로 사용하며 `bidNtceOrd`를 인위적으로 추가하지 않는다. result-level인 참여업체·유찰·재입찰은 pagination과 `bidNtceNo`, `bidNtceOrd`, `bidClsfcNo`, `rbidNo`를 모두 사용한다. notice-level target의 공고차수는 immutable target context와 응답 item 정합성 검증에 계속 사용한다.

외부 호출이 최종 실패하면 `POST /internal/v1/nara/bid-result-targets/{targetId}/failures`로 target을 종결한다. Backend가 발급한 canonical requestKey, 안전한 원격 오류 분류와 retryable 여부만 받으며 serviceKey, URL과 응답 body는 받지 않는다. 같은 failure 보고는 200 멱등 성공, target과 requestKey 불일치나 이미 반대 결과가 연결된 경우는 충돌로 거부한다. 정상 API 응답의 0건은 failure endpoint가 아니라 itemCount=0 원문으로 접수한다.

다중 page target에서 일부 page 원문이 저장된 뒤 다음 page 외부 호출이 최종 실패할 수 있다. 따라서 후속 external failure는 target이 `PENDING`이면 partial source payload가 있어도 `EXTERNAL_FAILED`로 종결할 수 있고, 이미 저장된 원문은 삭제하지 않는다. `SOURCE_RECEIVED`, `NO_DATA`, `EXTERNAL_FAILED`, `NOTICE_DELETED`에는 반대 결과를 연결하지 않는다. failure event는 target 단위로 한 건이며 누락 page context가 필요하면 serviceKey, URL과 body를 제외한 안전한 context만 저장한다.

direct target은 page 1에서 `expectedPayloadCount`를 확정하고 이후 page가 같은 값을 사용한다. 활성 page 집합이 정확히 `1..N`이면 원문 저장 transaction에서 `PENDING -> SOURCE_RECEIVED`와 `resolvedAt`을 함께 확정한다. 일부 page만 있으면 `PENDING`을 유지한다. raw `itemCount=0`만으로 `NO_DATA`를 만들지 않는다. worker가 정상 `NO_ROWS` observation을 확정한 경우에만 같은 finalizer transaction에서 `SOURCE_RECEIVED -> NO_DATA`로 전이한다. malformed, `FAILED`, `PARTIALLY_PROCESSED`는 원문 도착 사실과 처리 실패 의미를 분리해 `SOURCE_RECEIVED`와 Job/failure evidence를 유지한다. duplicate는 target outcome과 시각을 다시 쓰지 않는다.

## 10. 비동기 처리와 트랜잭션

`application/service/bid/bidresult` 아래 `parser`, `job`, `event`, `recheck` 책임을 나눈다.

```text
공통 dispatcher
-> coordinator가 UUID processing token으로 Job 선점
-> BID_RESULT handler가 processingJobId로 원문 조회
-> transaction 밖에서 현재 worker의 page만 envelope·item·source key·숫자·시각 정규화
-> 짧은 REQUIRES_NEW finalizer
   -> Job row와 현재 token 잠금·재검증
   -> 결과 실행과 Run 연결
   -> 정상 page observation과 scalar projection 또는 staging 저장
   -> target/source payload 연결
   -> item failure 저장
   -> Job terminal 상태 확정
   -> target lock 아래 DB의 모든 page observation, staging과 Job 상태 재집계
   -> target page가 모두 terminal이면 DB evidence만으로 whole-set 적용
```

현재 token을 잃은 worker는 결과, observation, staging, target, 실패 행과 Job 상태를 어떤 것도 변경하지 못한다. JSON 파싱과 외부 호출은 DB transaction 밖에 둔다. 잠금과 DB 반영은 결과 key와 target ID의 안정된 순서를 사용한다.

worker가 transaction 밖에서 다른 page까지 모아 메모리 aggregate를 만들지는 않는다. 다른 worker가 새 page를 저장하기 전에 준비한 불완전 aggregate를 마지막 terminal worker가 들고 있을 수 있기 때문이다. 각 worker는 자기 page의 정규화 증거만 저장하고, 현재 Job을 terminal로 바꾼 뒤 같은 transaction에서 durable DB evidence를 다시 집계한다. 따라서 어느 page worker가 마지막으로 terminal이 되더라도 별도 event 제출 없이 whole-set finalization을 시도할 수 있다.

target 완결성은 다음 durable evidence로 판정한다.

- source payload의 immutable page identity, `fetchedAt`과 processingJobId
- source payload별 정상 observation 한 행과 reported page metadata
- participant/reserve staging row와 source failure
- target-payload 연결과 공통 Job terminal 상태

malformed envelope는 observation을 저장하지 않고 Job 실패로 확정한다. 정상 `HAS_ROWS`와 `NO_ROWS`만 observation을 만들 수 있다. finalizer는 target lock 아래 `1..targetPageCount`, observation 존재, Job terminal, item count 등식과 blocking failure 부재를 검산한다. raw JSON은 finalizer transaction 안에서 다시 파싱하지 않는다.

`terminal`이라는 사실만으로 whole-set을 적용하지 않는다. 모든 기대 page의 Job이 `PROCESSED`이고 observation과 item count 등식이 완전해야 한다. `FAILED`, `PARTIALLY_PROCESSED`, item failure가 있는 page는 실행 종료 사실은 만족하지만 whole-set 적용 가능 상태는 아니므로 기존 participant/reserve 목록을 유지한다. target, observation, staging, source failure와 Job 상태는 operation의 부분 실패 또는 실패 집계 근거로 남긴다. scalar source는 item 단위로 독립적이므로 정상 item projection을 보존할 수 있다.

projection 또는 whole-set의 same-version conflict가 발생하면 현재 `REQUIRES_NEW` finalizer transaction 전체를 rollback하고 `NaraSourcePayloadJobPermanentException`을 공통 coordinator까지 전파한다. coordinator의 failure service는 별도 `REQUIRES_NEW` transaction에서 동일 processing token으로 Job을 다시 잠근 뒤 BID_RESULT terminal failure handler와 `markFailed()`를 호출한다. 따라서 conflict를 삼키거나 Job을 `PROCESSING`에 남기지 않는다.

Job item 등식은 기존 계약을 유지한다.

```text
itemCount = succeededItemCount + failedItemCount + excludedItemCount
```

현재 Window의 부모 공고가 아닌 row를 범위 밖으로 볼 수 있는 원천은 `excluded`, 식별 가능한 부모 공고 누락이나 잘못된 결과 값은 `failed`다.

## 11. 결과 최신성·멱등성과 whole-set 교체

### 11.1 Scalar projection

개찰 요약·최종 낙찰·유찰·재입찰은 공식 `inptDt`, `rgstDt`, 개찰시각 등 해당 source가 제공하는 최신성 값을 우선 사용한다. 공식 version이 없는 source는 원문 `fetchedAt`을 observedAt으로 사용한다.

같은 result key와 source operation에 대해:

- 더 최신 source version: 적용
- 더 오래된 source version: `SUPERSEDED`, 현재 projection 유지
- 같은 version + 같은 정규화 결과: 멱등
- 같은 version + 다른 정규화 결과: 임의 선택 금지, 영구 원문 계약 오류

서로 다른 source operation은 각자의 source state를 사용한다.

### 11.2 참여업체 목록

여러 page를 target staging에 모은 뒤 다음 조건을 모두 만족할 때만 현재 목록을 교체한다.

- `1..targetPageCount` 모든 원문 도착
- 모든 원문에 정상 page observation 존재
- 연결 Job 모두 terminal이고 적용 가능한 상태
- 응답 `totalCount`와 고유 참여업체 row 수 일치
- 모든 row가 같은 공고번호·차수·분류·재입찰 회차
- 같은 source key의 서로 다른 정규화 결과 없음

participant target의 logical version은 완결된 page staging에 저장된 effective source version의 최댓값으로 결정한다. 이 source는 공식 수정 version이 없으므로 각 page의 immutable `fetchedAt`이 effective version이 된다. 정상 0건은 staging row가 없으므로 observation과 source payload `fetchedAt`으로 `NO_DATA` 관찰 version을 결정한다.

participant의 최종 `sourceRowOrder`는 page별 `numOfRows` 산술식으로 미리 만들지 않는다. staging에는 `sourcePageNo`, `sourceItemIndex`와 staging ID를 증거로 보존한다. whole-set 확정 시 `(sourcePageNo ASC, sourceItemIndex ASC, stagingId ASC)`로 정렬한 뒤 최종 순번 `1..N`을 새로 부여한다. 동일 page/item 위치에 서로 다른 정규화 결과가 있으면 임의 순서를 선택하지 않고 conflict로 처리한다.

Scalar source의 정상 0건도 명시적인 정상 관측이다. result-level target은 직접 연결된 result, notice-level target은 detail snapshot 확정 시 저장한 immutable target-result 연결 집합에만 `NO_ROWS` source state를 기록한다. 연결된 result가 없으면 placeholder를 만들지 않는다. 최종 낙찰 0건은 연결된 result 중 비종결 상태만 `AWARD_PENDING`으로 전환하며 `AWARDED`, `UNSUCCESSFUL`, `REBID`를 약화시키지 않는다.

whole-set finalization 결과는 완료 순서에 의존하지 않도록 원인을 구분한다. 아직 도착하지 않았거나 처리 중인 page가 있으면 `WAITING`이다. 다른 page가 이미 `FAILED` 또는 `PARTIALLY_PROCESSED`이면 `BLOCKED_BY_PAGE_FAILURE`로 반환하여 현재 정상 page의 observation/staging과 `PROCESSED` 상태는 커밋한다. 이미 존재하는 실패 Job과 failure evidence가 operation 부분 실패 또는 실패 집계 근거가 되며, 현재 정상 page까지 연쇄 실패시키지 않는다.

반대로 모든 page Job이 `PROCESSED`인데 observation, count, page 집합, key, 공통값 또는 sequence가 모순되면 `CONTRACT_CONFLICT`다. 이 경우에만 permanent failure로 처리하여 현재 finalizer transaction의 마지막 page observation/staging과 Job 완료를 rollback하고, 공통 failure service가 같은 processing token을 다시 잠가 원문은 유지한 채 현재 Job `FAILED`와 target 실패 근거를 별도 transaction으로 확정한다. 따라서 실패 page가 먼저 끝났는지 정상 page가 먼저 끝났는지와 무관하게 정상 page와 실패 page의 최종 상태가 동일하다.

정상 완전 목록이면 기존 활성 참여업체를 같은 transaction에서 교체한다. 정상 0건은 해당 조회의 `NO_DATA`로 기록하지만 이미 저장된 비어 있지 않은 공식 결과를 일시적인 0건으로 삭제하지 않는다. 불완전 page, item 오류와 외부 실패는 기존 정상 목록을 유지한다.

### 11.3 복수예비가격 목록

API pagination이 실행의 15행을 중간에서 자를 수 있으므로 page별로 교체하지 않는다. 실제 `numOfRows=20` 호출에서 한 분류의 순번 1~5가 1페이지, 6~15가 2페이지로 나뉘는 것을 확인했다.

복수예비가격 정상 0건은 notice-level target의 immutable target-result 연결 집합에 속한 기존 result에만 해당 source의 `NO_ROWS` state를 기록한다. 기존 복수예비가격 목록은 삭제하지 않고 result placeholder도 생성하지 않는다. snapshot에 연결된 result가 0개이면 page observation과 target 완료 사실만 남기고 projection/source-state 행을 만들지 않는다.

모든 target page를 모은 뒤 실행별로 그룹화한다.

```text
bidNoticeId + bidClsfcNo + rbidNo
```

각 그룹에서:

- staging의 effective source version이 승인된 공식 version 선택 규칙과 일치
- `totRsrvtnPrceNum`이 모든 행에서 같음
- declared count가 `1..15`
- 실제 고유 sequence 수가 declared count와 같음
- sequence 중복·누락 없음
- 실행 공통값이 모든 행에서 같음

조건을 모두 만족할 때만 기존 후보 목록을 전체 교체한다. 일부 page 실패, 불완전 집합 또는 공통값 모순이면 기존 목록을 유지하고 target/operation 실패에 반영한다. 정상 0건은 아직 예비가격 상세가 없는 관측이며 기존 정상 집합을 삭제하지 않는다.

reserve target의 logical version은 실행별 staging row에 보존된 effective source version으로 결정한다. 공식 `inptDt`가 있는 row는 이를 사용하고, 공식 계약상 값이 없는 경우에만 source payload `fetchedAt`을 사용한다. 같은 실행의 모든 row는 동일한 effective version과 공통값이어야 한다. 이 증거를 staging에 보존하므로 finalizer가 raw payload를 다시 파싱하지 않고도 최신성, same-version 충돌과 cross-page 모순을 판정할 수 있다.

source state에는 안정된 정규화 결과의 소문자 SHA-256 fingerprint를 저장한다. `HAS_ROWS`, `NO_ROWS`에는 정확히 64자리 소문자 hex fingerprint가 필수이고 `FETCH_FAILED`에는 fingerprint를 저장하지 않는 lifecycle을 DB CHECK로 강제한다. canonical encoding은 nullable 여부, 문자열 길이, 숫자 scale 정규화, 날짜·시각 타입 경계를 구분하며 source별 안정된 정렬을 먼저 적용한다.

## 12. 상세 target 확정과 readiness

정기 단건과 Window summary Job이 모두 terminal이 된 뒤 Backend가 같은 Run에서 발견된 결과 실행을 기준으로 상세 target snapshot을 확정한다. target 생성 명령과 미처리 target 조회를 한 GET 요청에 섞지 않는다. summary Job의 `FAILED`, `PARTIALLY_PROCESSED`는 실패 건수를 보존하는 terminal 상태이므로 snapshot 확정을 막지 않는다. 성공한 summary item에서 발견된 결과만 detail target 후보로 사용한다.

이번 Run에서 발견한 result 실행은 `bid_notice_result_summary_discoveries`에 source payload와 item index 기준으로 보존한다. 부모 공고 확인과 정규화에 성공한 summary item이면 projection이 `APPLIED`, `DUPLICATE`, `SUPERSEDED` 중 어느 결과여도 이번 Run의 발견 증거로 기록한다. 실패·제외 item은 기록하지 않으며 finalizer token 소유권, page evidence와 Job terminal 확정이 적용되는 같은 transaction에서 저장한다.

```http
POST /internal/v1/nara/collection-runs/{collectionRunId}/operations/BID_RESULT/detail-targets
```

이 명령은 요청 body 없이 collectionRunId와 고정 operation을 사용하며, 한 transaction에서 다음을 수행한다.

```text
개찰 요약 Job pending 없음 확인
-> 정기 Run의 summary target 미도착 없음 확인
-> 발견된 result 실행과 source 상태 검증
-> 필요한 notice-level/result-level 상세 target 멱등 생성
-> detail target snapshot marker 저장
-> 확정된 target 집계 반환
```

신규 snapshot을 만들면 target과 `bid_notice_result_detail_target_snapshots` marker를 같은 transaction에서 저장하고 201을 반환한다. 선택된 target이 0건이어도 `selected_target_count=0` marker를 저장한다. 이미 marker가 있는 같은 Run의 멱등 재호출이면 현재 결과를 다시 조회하거나 target을 재선정하지 않고 저장된 count와 200, `duplicate=true`를 반환한다. snapshot 확정 뒤 처리된 늦은 summary가 새로운 결과 실행을 만들더라도 기존 snapshot을 바꾸지 않고 다음 Run에서 수렴한다.

```json
{
  "isSuccess": true,
  "data": {
    "collectionRunId": 1201,
    "operation": "BID_RESULT",
    "selectedTargetCount": 12,
    "duplicate": false
  }
}
```

확정 후 Pipeline은 순수 조회 API로 아직 결과가 연결되지 않은 target만 페이지 단위로 읽는다.

snapshot 이후 공고가 soft delete되면 순수 GET은 해당 PENDING target을 조용히 숨기지 않고 명시적 충돌을 반환한다. 다음 readiness/complete Slice에서는 detail snapshot POST의 신규·멱등 경계와 complete 최종 검산에서 operation을 잠근 뒤 삭제된 공고의 PENDING target을 `NOTICE_DELETED`로 원자 전환한다. Pipeline은 각 unresolved scan 직전에 snapshot POST를 멱등 호출하고, snapshot 이후 삭제 경쟁으로 GET이 충돌하면 같은 POST부터 재시도한다. 이 전이는 기존 원문·Job·failure evidence를 변경하지 않으며 recheck reservation 정리와 같은 후속 transaction 책임으로 완성한다.

```http
GET /internal/v1/nara/collection-runs/{collectionRunId}/operations/BID_RESULT/unresolved-targets?afterTargetId={lastId}&limit=1000
```

GET은 target을 생성·수정하거나 snapshot을 재계산하지 않는다. `targetId` 오름차순 keyset pagination으로 unresolved target과 호출에 필요한 canonical requestKey만 반환한다. `afterTargetId`는 최초 요청에서 생략할 수 있고, limit은 양수와 설정된 상한을 검증한다.

- 참여업체·유찰·재입찰은 `bidResultId`별 target
- 최종 낙찰과 복수예비가격은 공식 API 호출 단위에 맞춰 공고별 target을 만들고 응답 row를 여러 `bidResultId`에 연결
- 이미 terminal인 source와 불필요한 source는 다시 target으로 만들지 않음
- 같은 Run에서 target 집합 확정 후 새 결과가 나타나면 현재 snapshot을 변경하지 않고 다음 Run에서 수렴

기존 readiness API에 `BID_RESULT` target 집계와 단계 정보를 추가한다. 다른 operation에는 의미 없는 값을 강제하지 않도록 BID_RESULT 전용 nullable `bidResultStage`를 두며, `operation=BID_RESULT` 응답에서는 반드시 존재해야 한다.

```text
selectedTargetCount
sourcePayloadReceivedTargetCount
noDataTargetCount
externalCallFailedTargetCount
missingTargetCount
pendingPayloadCount
failedPayloadCount
partiallyProcessedPayloadCount

bidResultStage.readyToFinalizeDetailTargets
bidResultStage.detailTargetsFinalized
bidResultStage.selectedDetailTargetCount
```

단계 계산은 다음 계약을 따른다.

```text
readyToFinalizeDetailTargets
= summary workload가 존재
  AND summary Job pending 없음
  AND 정기 summary target 미도착 없음
  AND detail target snapshot marker 없음

detailTargetsFinalized
= detail target snapshot marker 존재

readyToComplete
= detailTargetsFinalized
  AND marker.selectedTargetCount와 저장된 detail target 수 일치
  AND detail target 미도착 없음
  AND summary/detail 관련 pending Job 없음
  AND target별 expected page가 모두 terminal
```

정기 Run은 선택된 summary target이 workload 존재 근거이고, Window Backfill은 정상 0건 응답을 포함한 summary 원문 Job이 workload 존재 근거다. 따라서 operation만 생성되고 summary 접수가 시작되지 않은 상태를 snapshot 확정 가능 상태로 오인하지 않는다.

단, 정기 재확인 Run marker가 존재하고 `selectedTargetCount=0`이면 Backend가 due 선정을 정상 무작업으로 확정한 명시적 근거다. 이 경우 summary 단계는 즉시 종료해 detail target 0건 marker 확정으로 진행할 수 있다. recheck marker가 없는 일반 BID_RESULT operation의 target 0건·Job 0건은 시작되지 않았거나 모순된 상태이므로 정상 무작업으로 해석하지 않는다.

summary `FAILED`와 `PARTIALLY_PROCESSED`는 terminal 사실이므로 pending이 0이면 `readyToFinalizeDetailTargets=true`가 될 수 있다. 이 경우 성공한 summary item에서 발견된 결과로 snapshot을 확정하고, summary 실패 건수는 없어지지 않은 채 최종 `PARTIALLY_FAILED` 또는 `FAILED` 계산에 포함한다.

`FAILED` Job과 명시적인 external failure는 terminal 사실로 집계하되 최종 operation 상태 계산에 실패로 반영한다. snapshot 전의 `readyToComplete`는 항상 false다. marker가 0건 확정을 나타내면 detail target이 없어도 다른 terminal 조건을 만족하는 즉시 `readyToComplete=true`가 될 수 있다.

Readiness는 쓰기와 행 잠금이 없는 `REPEATABLE_READ` snapshot이다. snapshot 이후 상태가 바뀔 수 있으므로 `readyToComplete=true`는 complete 성공 보장이 아니며 complete transaction이 같은 불변식을 잠금 아래 다시 검산한다.

공고가 snapshot 뒤 soft delete된 PENDING target은 unresolved GET에서 외부 호출 대상으로 노출하지 않는다. readiness에서는 persisted PENDING에서 제외하고 terminal 예정 `NOTICE_DELETED`로 집계해 Sensor가 영구 대기하지 않게 한다. 실제 outcome 전이는 complete transaction에서 target과 공고를 잠근 뒤 수행한다. 현재 production에는 공고 soft-delete use case가 없으므로, 향후 경로는 같은 transaction에서 recheck lifecycle hook을 호출해야 한다. 방어적으로 due selector는 미예약 ACTIVE state의 공고가 삭제됐으면 후보 선정 전에 `COMPLETED`로 수렴시킨다.

## 13. BID_RESULT complete

기존 Collection Run과 operation row lock을 유지한다. complete transaction은 readiness, detail target snapshot marker와 target count를 다시 검증한 뒤 상태를 계산한다. `detailTargetsFinalized=false`, marker 부재, marker count와 실제 detail target 수 불일치 중 하나라도 있으면 operation 상태를 변경하지 않고 완료 요청을 거부한다. target 0건도 marker 없이는 정상 완료할 수 없다.

```text
durable business evidence가 있고 실패 없음
-> COMPLETED

durable business evidence와 item/target/Job 실패가 함께 존재
-> PARTIALLY_FAILED

durable business evidence 없이 실제 workload가 실패
-> FAILED

정상 0건 또는 아직 결과 미공개·낙찰 대기
-> 현재 조회는 COMPLETED
-> recheckStatus=ACTIVE와 nextCheckAt으로 다음 Run 예약

EXHAUSTED
-> 업무 실패 건수에 포함하지 않음
```

`PROCESSED` page Job과 staging row 자체는 정상 업무 증거가 아니다. durable business evidence는 이번 Run summary discovery, 정상 적용·멱등·과거버전으로 확인된 source state `HAS_ROWS`/`NO_ROWS`, 정상 `NO_DATA` target, target 없는 WINDOW summary의 정상 `NO_ROWS` observation, 명시적 0건 recheck/detail marker로만 계산한다. whole-set은 target의 모든 기대 page와 Job이 적용 가능한 상태이고 최종 source state가 존재할 때만 정상 증거다. `NOTICE_DELETED`는 성공이나 실패로 세지 않는 중립 종결이다.

공식 source 성공만 결과와 recheck 업무 상태를 전이한다. target-level 외부 호출 또는 Job 최종 실패는 결과 상태를 바꾸지 않고 recheck state를 다음 고정 slot로 전진시켜 과거 due 값의 반복 선정을 막는다. 기한을 넘으면 결과 상태를 바꾸지 않은 채 recheck만 `EXHAUSTED`로 끝낸다. generic operation failure는 어떤 target을 실제 확인했는지 확정할 수 없으므로 schedule과 `lastCheckedAt`을 바꾸지 않고 reservation만 해제한다.

Job·target이 pending이거나 direct page가 일부만 도착한 경우 operation 상태를 바꾸지 않는다. terminal operation 재호출은 기존 결과를 `duplicate=true`로 반환하고 projection을 다시 계산하거나 덮어쓰지 않는다.

공통 operation row의 `totalCount`, `fetchedCount`, `sourcePayloadCount`는 레거시 운영 호환 필드다. BID_RESULT의 권위 있는 운영 의미는 nullable `bidResultSummary`에 Long 집계로 제공하며 operation INTEGER와 기존 Int 응답으로 축소할 때 overflow를 명시적으로 거부한다. terminal duplicate는 저장된 operation status와 counter를 권위로 반환하고 recheck scheduling을 다시 실행하지 않는다.

## 14. 공개 결과 section API

기존 공고 상세 본문에 전체 참여업체를 포함하지 않는다.

두 공개 endpoint는 기존 `CommonResponse`를 사용한다. Controller는 path/query 변환과 response mapping만 담당하고, application use case가 공고·결과 소유 관계와 페이지 경계를 검증한다. Persistence read port는 활성 공고·활성 결과·활성 참여업체만 조회하며 Web DTO를 직접 반환하지 않는다.

### 14.1 결과 요약

```http
GET /api/v1/bid-notices/{bidNoticeId}/bid-results
```

응답은 입찰분류별 최신 `rbidNo` 결과를 `results` 배열로 반환한다.

`rbidNo`는 저장과 원문 정규화 양쪽에서 정확한 3자리 숫자로 제한한다. 최신 회차는 application에서 전체 결과를 가져와 재그룹화하지 않고, persistence query가 `bidClsfcNo`별 `rbidNo DESC, id DESC` window 순위로 한 건만 선택한다. 결과 배열은 `bidClsfcNo`, `bidResultId` 순으로 안정 정렬한다.

각 결과 요약:

- `bidResultId`, `bidClsfcNo`, `rbidNo`
- `resultStatus`, `recheckStatus`, `nextCheckAt`
- 실제 개찰일시와 참가업체 수
- 개찰 1순위 요약
- 최종 낙찰업체 카드
- 유찰 또는 재입찰 표시 정보

`participantCount`는 결과 원문이 제공한 공식 집계값이며 활성 참여업체 테이블의 현재 행 수와 같은 의미가 아니다. 값이 없으면 `null`, 공식 0건이면 `0`이다. 개찰 1위는 양의 정수로 해석되는 `openingRank=1` 행만 인정하고, 동률은 `sourceRowOrder`, ID 순으로 안정적으로 한 건을 고른다. 순위를 해석할 수 없는 참여업체는 1위 후보가 아니며 전체 참여업체 정렬에서는 숫자 순위 뒤에 둔다.

최종 낙찰업체 카드 공개 범위:

```text
업체명
대표자명
사업자등록번호
주소
연락처
낙찰금액
낙찰률
낙찰일자
```

결과가 아직 없으면 오류나 가짜 result row를 만들지 않고 정상 빈 `results`와 notice-level `NOT_PUBLISHED` 재확인 정보를 반환한다. 입찰분류가 하나이면 프론트가 기존 단일 카드처럼 표현할 수 있고, 여러 개이면 요약 목록 또는 선택 UI를 구성할 수 있다. API는 특정 UI를 강제하지 않는다.

notice-level 활성 recheck 행이 있으면 `noticeLevelState.recheck`에 phase, status, nextCheckAt을 제공한다. 행이 없으면 `recheck=null`이며 완료나 활성 상태를 추측하지 않는다. 결과가 한 건이라도 있으면 `noticeLevelState=null`이고 result row와 notice-level 가상 row를 섞지 않는다.

결과별 단일 recheck 정보는 현재 업무 상태에 맞는 phase를 선택한다. `NOT_PUBLISHED`는 `OPENING_RESULT`, `OPENED`·`AWARD_PENDING`·`AWARDED`는 `FINAL_AWARD`, `UNSUCCESSFUL`·`REBID`는 `OPENING_RESULT`를 사용한다. 해당 durable state가 아직 없으면 `recheck=null`이다. 최신 재입찰 실행에는 직전 `REBID` 실행의 전이 사유·마감·개찰시각만 문맥으로 제공하고 과거 실행 전체를 결과 배열에 추가하지 않는다.

### 14.2 전체 참여업체

```http
GET /api/v1/bid-notices/{bidNoticeId}/bid-results/{bidResultId}/participants?page=0&size=50
```

결과 실행의 소유 관계를 검증하고 현재 활성 참여업체를 순위와 안정된 source order로 정렬해 페이지네이션한다.

공개 참가자 조회는 결과 요약과 동일한 최신 회차 SQL 기준을 통과한 result만 허용한다. `page`는 0 이상, `size`는 기본 50이며 1..100만 허용한다. 숫자로 해석되는 양의 순위를 먼저 오름차순으로 배치하고, 그 밖의 값은 뒤로 보낸 뒤 `sourceRowOrder`, ID 순으로 안정 정렬한다. 응답의 `totalElements`는 활성 참여업체 행 수이며 결과 row의 공식 `participantCount`와 별도 사실이다.

공개 필드:

```text
순위
업체명
대표자명
입찰일시
입찰률
입찰금액
결과
```

공고나 결과가 없거나 다른 공고의 `bidResultId`면 404다. 참여업체 0건은 정상 빈 페이지다. 과거 `rbidNo` 참여업체 조회 endpoint는 이번 범위에 추가하지 않는다.

복수예비가격은 저장하지만 현재 사용자 화면 요구가 없으므로 공개 API를 추가하지 않는다. DB와 application read port는 후속 분석이 `bidResultId`를 기준으로 접근할 수 있는 구조를 유지한다.

## 15. 공고 상세 agencies 보완

기존 `GET /api/v1/bid-notices/{id}`의 `agencies`는 기관별 의미가 섞이지 않도록 다음 구조로 보완한다.

```json
{
  "agencies": {
    "noticeAgency": {
      "name": "조달청 대전지방조달청",
      "officerName": "홍길동",
      "officerPhone": "042-000-0000",
      "officerEmail": "officer@example.go.kr"
    },
    "demandAgency": {
      "name": "한국농어촌공사 충남지역본부 서천지사",
      "officerEmail": null
    },
    "orderingRegionName": "충청남도"
  }
}
```

- `noticeAgency`는 공고기관명과 해당 공고 담당자명·전화·이메일을 제공한다.
- `demandAgency`는 수요기관명과 공식 응답에 존재할 때만 담당자 이메일을 제공한다.
- 수요기관 담당자 이메일이 희소하더라도 공고기관 담당자나 기관 대표 연락처로 대체하지 않는다.
- 기관 연락 응답은 위 두 객체의 승인된 필드로 닫는다. `departmentName`, 수요기관 담당자명·전화와 같은 원천 없는 속성은 Response DTO에 존재하지 않으며 null이나 `-` placeholder도 반환하지 않는다.
- 프론트는 응답에 실제로 존재하고 값이 있는 연락 정보만 렌더링한다.

기존 `header.noticeUrl`과 `originalNotice.noticeUrl`은 검증된 `bidNtceDtlUrl` 우선값을 사용한다. 값이 없을 때만 검증된 `bidNtceUrl`을 fallback하며, 둘 다 없으면 `null`이다. Backend가 나라장터 URL을 임의로 조합하지 않는다.

현재 공고 상세 production 모델에는 담당부서 필드가 없음을 확인했다. MAT-67 구현은 기존에 없는 필드를 새로 만들지 않으며, 별도 회사 회원 도메인의 `department` 속성에는 영향을 주지 않는다.

## 16. 오류와 불변식

- 지원하지 않는 source operation, business type, request scope: 입력 오류
- 공고·분류·회차와 target 불일치: 원문 item 오류 또는 C006
- 부모 공고 없음: `BID_NOTICE_NOT_FOUND`, 임시 공고 생성 금지
- 같은 result key의 공고 업무 유형 충돌: 영구 오류
- 같은 source version의 다른 정규화 결과: 영구 오류
- 정상 결과 0건: source별 `NO_DATA`, 외부 실패로 취급하지 않음
- malformed envelope·resultCode 오류: Job 실패
- 일부 item 오류: 정상 결과 보존, Job `PARTIALLY_PROCESSED`
- 모든 item 실패: Job `FAILED`
- 복수예비가격 declared count·sequence·공통값 모순: 해당 target 실패, 기존 목록 유지
- stale processing token: 어떤 결과도 반영하지 않음
- serviceKey, raw payload, 전체 외부 URL: 일반 로그와 공개 응답에 노출 금지
- 원문 전체 공식 필드는 source payload JSON에 보존하고 공개 DTO는 승인된 필드만 노출

## 17. 구현 Slice

### Slice 1: `mat-67-bid-notice-contact-url`

V40, 공고 목록 parser, validated prepared item, upsert/domain/persistence와 공고기관·수요기관을 분리한 상세 agencies/URL 응답을 한 수직 흐름으로 완성한다. 구현 diff에서 DB, command, domain, read model, application result와 response DTO에 담당부서 속성이 추가되지 않았는지 함께 확인한다. Pipeline과 공통 Job 동작은 바꾸지 않는다.

상태: **완료 (2026-08-11)**

- 공식 문서와 실제 응답을 재검증해 `bidNtceDtlUrl`, `bidNtceUrl`의 현재 path/query 계약이 같음을 확인
- 두 원천 필드의 `Source`/`Rule`, 우선순위와 fallback 정책은 독립 유지
- V40부터 parser, 조건부 upsert, domain/read model과 상세 agencies 응답까지 연결 완료
- 담당부서 및 수요기관 담당자명·전화 placeholder 미도입 확인
- Kotlin 컴파일, Spring Context, 관련 회귀, 전체 테스트, ktlint, diff와 workflow 검사 통과

### Slice 2: `mat-67-bid-result-collection`

V41, BID_RESULT operation과 공통 Job, 재확인 state/target, 명시적인 detail target snapshot marker, 모든 결과 source ingest, parser/handler/finalizer, staging과 whole-set 교체, 2단계 readiness/complete, 공개 결과·참여업체 API를 하나의 실행 가능한 수직 Slice로 완성한다.

내부 구현은 DB, ingestion, normalization, query 순으로 나눌 수 있지만 Slice 완료 시점에는 MAT-68이 정기 재확인과 Backfill을 실제 연결할 수 있어야 한다. source type만 활성화하고 handler가 없는 상태, summary 종료와 detail 완료를 구분할 수 없는 상태, snapshot marker 없이 complete할 수 있는 상태를 완료로 인정하지 않는다.

## 18. 변경 예상 영역

- Flyway V40/V41과 jOOQ 생성 모델
- 공고 목록 parser/prepared item/upsert/domain/detail query
- `NaraCollectionRunOperation`, `NaraSourcePayloadType`와 공통 Job DB 제약
- `application/service/bid/bidresult` vertical
- result/recheck/target/source/staging persistence adapter와 ports
- Run별 detail target snapshot marker persistence와 readiness stage result
- Collection Run readiness/complete의 BID_RESULT 분기
- internal recheck Run, detail target snapshot command, unresolved target query, source ingest와 failure API
- public result summary와 participant section API
- result recheck 설정 properties와 `application-api.yml`

## 19. 구현 검증 경계

구현 workflow에서는 다음 경계를 확인한다.

- Flyway 전체 이력과 jOOQ 생성 모델 정합성
- Kotlin main/test source 컴파일과 Spring context 시작
- 공식 source operation과 enum/DB CHECK의 일치
- token fencing, source payload/Job 1:1과 target/page 불변식 유지
- 공고 최신성 upsert에 승인된 공고기관 담당자, 수요기관 담당자 이메일과 URL이 포함됨
- 담당부서가 DB/Application/Web 모델과 공개 JSON에 추가되지 않음
- 결과 source별 최신성·멱등성과 whole-set 반영의 원자성
- readiness/complete와 기존 operation 회귀
- public DTO가 승인 범위만 노출하고 원문·serviceKey·외부 URL을 노출하지 않음
- repository style, ktlint, 전체 회귀, diff와 workflow 검사

구체적인 테스트 파일, 테스트 시나리오와 테스트 매트릭스는 이 설계안에 선결하지 않는다.

## 20. MAT-68 Pipeline 계약

Pipeline은 다음 순서를 보장한다.

### 정기 재확인

```text
Backend recheck Run 생성
-> due notice target별 개찰 요약 단건 호출
-> 원문 접수
-> 같은 readiness endpoint에서 bidResultStage.readyToFinalizeDetailTargets=true 대기
-> Backend detail target snapshot 확정 POST
-> unresolved detail target 순수 조회 GET
-> source operation별 공식 API 호출과 모든 page 원문 전달
-> 같은 readiness endpoint에서
   bidResultStage.detailTargetsFinalized=true
   AND readyToComplete=true 대기
-> BID_RESULT complete
```

### 수동 Backfill

```text
운영자 지정 기간과 businessType
-> Window 개찰 요약 전체 page 수집
-> 원문 접수
-> 같은 readiness endpoint에서 bidResultStage.readyToFinalizeDetailTargets=true 대기
-> 발견 result의 detail target snapshot 확정 POST
-> unresolved detail target 순수 조회 GET
-> 참여업체·낙찰·유찰·재입찰·복수예비가격 호출
-> 같은 readiness endpoint에서
   bidResultStage.detailTargetsFinalized=true
   AND readyToComplete=true 대기
-> BID_RESULT complete
```

두 Sensor는 HTTP 오류나 complete 오류를 정상 대기 신호로 사용하지 않는다. 정상 200 readiness 응답의 명시적 boolean만 판정한다.

- summary Sensor: `readyToFinalizeDetailTargets=false`이고 summary pending/missing이 남아 있으면 reschedule
- summary Sensor: `readyToFinalizeDetailTargets=true`이면 detail-targets POST 진행
- detail-targets POST가 `selectedTargetCount=0`을 반환해도 marker가 저장됐으므로 final Sensor로 진행
- final Sensor: `detailTargetsFinalized=true`이고 `readyToComplete=true`일 때만 complete 호출
- BID_RESULT인데 `bidResultStage`가 없거나 marker/count 불변식이 모순되면 정상 대기가 아니라 계약 오류로 즉시 실패
- summary/Detail의 `FAILED`, `PARTIALLY_PROCESSED` count는 대기 조건이 아니라 terminal 실패 집계이며 complete 결과 계산에 사용

Pipeline 사전조건과 복구 순서:

- 과거 결과 Backfill 전에 같은 범위의 공고 목록 Backfill을 먼저 완료한다.
- `BID_NOTICE_NOT_FOUND`는 인증·timeout 같은 재시도 가능 원격 오류가 아니다.
- 부모 공고 누락 Run은 실패 근거를 보존하고 공고 Backfill 후 새 결과 Run으로 재실행한다.
- 원문 페이지 body를 XCom에 저장하지 않는다.
- operation당 readiness Sensor를 사용하고 page별 Sensor를 만들지 않는다.
- 모든 page task와 동적 detail task가 끝나기 전에 readiness/complete로 진행하지 않는다.
- source별 정상 0건은 성공 callback, 실제 외부 실패는 target failure callback으로 구분한다.
- 공고기관 담당자, 수요기관 담당자 이메일과 상세 URL 보완은 기존 공고 원문 JSON 전체 전송으로 충족되므로 MAT-68 변경이 없다.

배포는 MAT-67 Backend를 먼저 배포한 뒤 MAT-68 Pipeline을 활성화한다. Backend 배포 전 Pipeline이 `BID_RESULT` operation이나 신규 source payload를 전송하지 않는다.

## 21. 남은 사용자 제품 결정

없음.

공식 명세와 기존 코드로 결정할 수 있는 URL allowlist, 문자열 길이, page 완결성, source version 선택, DB index와 batch 저장 방식은 구현 상세로 남기며 추가 제품 질문으로 올리지 않는다.
