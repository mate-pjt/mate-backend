# MAT-96 나라장터 공고 상세 표시 메타데이터 수집·조회 보강

status: approved
readiness: ready
active_track: MAT-96-bid-notice-display-metadata
linear_issue: MAT-96
repository: mate-backend
parent_issue: MAT-60
workflow: implement
phase: approved
baseline: origin/main@6f2e53c
database_migration: required

## 1. 목적

나라장터 공사·물품·용역 공고 목록 원문에 이미 포함되어 있지만 Backend가 저장하거나 정확한 의미로 조회하지 못하는 핵심 메타데이터를 보강한다.

이번 Slice는 다음 수직 흐름을 하나의 실행 가능한 Backend PR로 완성한다.

나라장터 공고 item
-> 공식 업무별 스키마에 따른 검증·정규화
-> 기존 sourceVersionAt 최신성 조건을 사용한 공고 저장
-> 기존 원문의 안전한 backfill
-> 공고 기본 상세 API의 의미별 응답

첨부파일, 구매품목, 개찰·낙찰 결과처럼 별도 수집 생명주기를 가진 기능은 기존 독립 API를 유지한다. 다만 한 화면에서 각 API를 함께 표시할 때 Admin이 nullable 값의 의미를 추측하지 않도록, 구매품목과 개찰·낙찰 조회 계약의 수집 상태·값 부재 사유를 이번 작업에서 함께 보강한다.

## 2. 확정된 원천 의미

근거는 저장소의 조달청 입찰공고정보서비스 1.2 공식 문서다.

### 2.1 금액

- 공사 예산금액: bdgtAmt
- 물품·용역 배정예산금액: asignBdgtAmt
- 추정가격: presmptPrce
- 부가가치세: VAT
- 사업금액: 추정가격 + 부가가치세로 계산한 표시값
- 예정가격 결정방법: prearngPrceDcsnMthdNm

추정가격은 공식 정의상 부가가치세와 조달수수료를 제외한 금액이다. 예산금액·배정예산금액과 사업금액을 같은 값으로 간주하지 않는다.

사업금액은 원천 독립 필드가 아니므로 DB에 중복 저장하지 않는다. 추정가격과 부가가치세가 모두 있을 때만 application 조회 결과에서 안전하게 계산한다.

### 2.2 입찰 절차

- 참조번호: refNo
- 낙찰방법 적용기준: sucsfbidMthdAppStd
- 국제입찰 여부: intrbidYn
- 재입찰 허용 여부: rbidPermsnYn
- 보증채권자명: crdtrNm

국제입찰 사유는 현재 실시간 공고 OpenAPI 원문에 없으므로 금액이나 국제입찰 여부로 추론하지 않는다.

### 2.3 참여 자격

- 실적경쟁 여부: arsltCmptYn
- 제조 자격 요구: mnfctYn
- 상호시장 진출 허용 여부: mtltyAdvcPsblYn

공식 업무별 스키마의 적용 범위는 다음과 같다.

| 항목 | 공사 | 용역 | 물품 |
| --- | --- | --- | --- |
| 국제입찰 여부 | 적용 | 적용 | 적용 |
| 재입찰 허용 여부 | 적용 | 적용 | 적용 |
| 실적경쟁 여부 | 적용 | 적용 | 해당 없음 |
| 제조 자격 요구 | 해당 없음 | 적용 | 적용 |
| 상호시장 진출 허용 | 적용 | 해당 없음 | 해당 없음 |
| 지역의무공동도급 | 적용 | 해당 없음 | 해당 없음 |

업무별 공식 스키마에 없는 항목은 NOT_APPLICABLE이다. 스키마에는 있지만 item이 값을 주지 않으면 NOT_PROVIDED다.

### 2.4 공동수급

- 공동수급 방식 코드: cmmnSpldmdMethdCd
- 공동수급 방식명: cmmnSpldmdMethdNm
- 공동수급협정서 접수방식: cmmnSpldmdAgrmntRcptdocMethd
- 공동수급협정서 마감일시: cmmnSpldmdAgrmntClseDt
- 지역의무공동도급: rgnDutyJntcontrctYn

rgnDutyJntcontrctYn의 공식 의미는 다음과 같다.

- Y: 지역의무공동도급 적용
- N: 공고서에 의함
- 누락·blank: 원천 미제공
- 용역·물품: 공식 스키마에 없으므로 해당 없음

따라서 현재 isJointVentureMandatory Boolean에 연결된 의미를 제거한다. 일반 공동수급 방식과 지역의무공동도급도 서로 다른 사실로 저장·조회한다.

## 3. 범위와 제외

### 포함

- 공사·물품·용역 원문 필드 검증과 정규화
- 공고 저장 모델과 DB 컬럼 보강
- 현재 source version과 일치하는 보존 원문 backfill
- GET /api/v1/bid-notices/{id} 기본 상세 응답 보강
- 기초금액·순공사비의 기존 수집 상태와 값 부재 사유 정합성 보강
- GET /api/v1/bid-notices/{id}/purchase-items의 합계·단가 availability 보강
- GET /api/v1/bid-notices/{id}/bid-results의 섹션 수집 상태 보강
- GET /api/v1/admin/bid-notices 목록의 수집·값 상태 축약 projection과 필터 정합성 보강
- 잘못된 기존 공동수급·실적경쟁·상호시장 의미 교정

### 제외

- 계약구분 별도 수집: MAT-98
- 업종 포함관계 보강: MAT-95
- 국제입찰 사유 파일데이터 연계
- 동가입찰 자동추첨 여부
- 연구개발물품 여부
- 나라장터 홈페이지 내부 API 의존
- 원문 JSON 공개
- mate-admin 화면 구현: MAT-106
- mate-frontend 수정
- 구매품목·개찰결과의 수집 실행, 재확인 주기, 상태 전이 변경

## 4. 저장 모델

신규 Flyway migration V71을 추가한다.

### 4.1 신규 컬럼

- reference_number VARCHAR(105) NULL
- vat_amount BIGINT NULL
- price_decision_method_name VARCHAR(20) NULL
- successful_bid_method_standard VARCHAR(500) NULL
- international_bid BOOLEAN NULL
- rebid_allowed BOOLEAN NULL
- bid_security_creditor_name VARCHAR(200) NULL
- joint_supply_method_code VARCHAR(15) NULL
- joint_supply_agreement_receipt_method VARCHAR(500) NULL
- joint_supply_agreement_deadline_at TIMESTAMPTZ NULL
- manufacturing_restriction_required BOOLEAN NULL
- regional_mandatory_joint_contract_rule VARCHAR(30) NULL

regional_mandatory_joint_contract_rule에는 APPLICABLE, REFER_TO_NOTICE만 저장한다. 원천 미제공과 해당 없음은 null과 bid_type으로 조회 시 계산한다.

### 4.2 기존 컬럼 의미 교정

- joint_venture_method를 joint_supply_method_name으로 교정한다.
- is_performance_record_required를 performance_competition으로 교정하고 nullable로 변경한다.
- is_cross_market_allowed를 mutual_market_entry_allowed로 교정하고 nullable로 변경한다.
- is_joint_venture_mandatory는 더 이상 올바른 사실을 표현하지 않으므로 신규 지역의무공동도급 규칙으로 대체한 뒤 제거한다.
- budget_amount와 BidNotice/BidNoticeUpsertCommand의 0원 기본값을 제거한다.

금액 컬럼은 null 또는 0 이상만 허용한다. 문자 길이를 초과한 값을 자르지 않는다.

업무별 적용 불변식은 DB에서도 방어한다.

- GOODS의 performance_competition은 null
- CONSTRUCTION의 manufacturing_restriction_required는 null
- SERVICE·GOODS의 mutual_market_entry_allowed는 null
- SERVICE·GOODS의 regional_mandatory_joint_contract_rule은 null

## 5. 원문 정규화

대형 mapper에 원천 해석을 추가하지 않는다. 신규 순수 normalizer가 다음 책임을 가진다.

- 업무 유형에 맞는 budget 원천 필드 선택
- nullable 금액과 VAT 검증
- Y/N 값의 엄격한 nullable Boolean 변환
- 지역의무공동도급 Y/N의 전용 규칙 변환
- 문자열 trim, blank-to-null, 최대 길이 검증
- 공동수급협정서 마감일시의 Asia/Seoul 해석

공식 마감일시 표본에는 초가 있는 값과 없는 값이 모두 존재하므로 yyyy-MM-dd HH:mm:ss와 yyyy-MM-dd HH:mm 두 형식만 엄격히 허용한다.

다음 값은 해당 item 실패로 격리한다.

- Y/N 이외의 비어 있지 않은 선택값
- 음수 또는 Long 범위를 벗어난 금액
- 추정가격 + VAT의 overflow
- 길이 제한 초과
- 비어 있지 않지만 형식이 잘못된 협정서 마감일시
- 업무별 비적용 필드에 의미 있는 값이 들어온 원천 모순

NaraBidNoticeUpsertCommandMapper는 검증된 값 객체를 command로 조립할 뿐 원문 의미를 다시 판단하지 않는다.

같은 공고 key와 같은 sourceVersionAt에 서로 다른 신규 메타데이터가 **같은 준비 batch 안에 함께 들어오면** 기존 same-version conflict 계약으로 영구 실패한다.

이 계약은 한 원문 준비 결과 안에서 배열 순서에 따라 임의의 내용을 선택하지 않기 위한 규칙이다. 별도 Job 또는 재호출에서 DB에 이미 같은 sourceVersionAt이 저장되어 있으면 기존 멱등 계약대로 `unchanged`로 처리한다. DB 저장 행과 incoming command의 전체 내용을 다시 비교해 충돌시키는 것은 이번 Slice의 계약이 아니다. 더 오래된 sourceVersionAt도 기존 최신 행을 보존하고 `unchanged`로 처리한다.

## 6. Application·Domain 책임

BidNotice와 BidNoticeUpsertCommand에 신규 primitive 필드를 평면으로 계속 추가하지 않는다.

다음 의미 단위의 값 객체를 사용한다.

- procedure: 참조번호, 낙찰방법 적용기준, 국제입찰, 재입찰, 보증채권자
- eligibility metadata: 실적경쟁, 제조 자격, 상호시장 진출
- joint supply: 방식 코드·명, 협정서 접수·마감, 지역의무공동도급 원천 규칙

vatAmount는 기존 amount 정보와 함께 둔다.

일반 optional fact의 조회 상태는 BidNoticeMetadataAvailability로 표현한다.

- PROVIDED
- NOT_PROVIDED
- NOT_APPLICABLE

일반 Boolean 결과는 value와 availability를 함께 가진다. 다음 불변식을 유지한다.

- PROVIDED이면 value는 null이 아니다.
- NOT_PROVIDED 또는 NOT_APPLICABLE이면 value는 null이다.

지역의무공동도급 조회 상태는 별도 enum을 사용한다.

- APPLICABLE
- REFER_TO_NOTICE
- NOT_PROVIDED
- NOT_APPLICABLE

availability와 지역의무공동도급 최종 상태는 application의 순수 policy가 bidType과 저장값으로 계산한다. Persistence, Controller, Admin이 원천 필드 의미를 다시 해석하지 않는다.

### 6.1 독립 섹션 조회 상태 계약

한 화면에서 독립 API를 조합하더라도 다음 두 상태를 섞지 않는다.

- 섹션 수집 상태: `NOT_REQUESTED`, `PENDING`, `PROCESSING`, `SUCCEEDED`, `PARTIALLY_FAILED`, `FAILED`
- 값 availability: 제공됨, 아직 평가되지 않음, 원천 미제공, 해당 없음, 입력 불완전, 원천 오류

HTTP 요청 자체의 loading/error는 Admin의 원격 요청 상태이며 Backend 수집 상태와 별개다.

`SKIPPED`와 `ABORTED`는 공통 collection status에서는 `FAILED`로 축소하되 안정적인 reason code
`UPSTREAM_SKIPPED`, `COLLECTION_ABORTED`로 구분한다. reason code에는 원천 exception이나 error message를 노출하지 않는다.

collection state는 freshness를 별도 축으로 제공한다. 성공 이력이 없으면 `NO_SUCCESS`, 현재 시도와 표시 projection이
일치하면 `CURRENT`, 이전 성공 projection을 유지한 채 최신 시도가 대기·처리·부분 실패·실패이면 `STALE`이다.

공통 application 조회 계약은 web DTO나 domain aggregate에 넣지 않는다. `application/port/input/bid/display` 아래의 조회 전용 타입으로 두고, 각 기능의 실제 domain 상태를 application policy가 손실 없이 변환한다.

공개 상세은 admin 전용 port/read model을 역참조하지 않는다. 최소 공통 facts는 `application/port/out/bid/notice`의
`BidNoticeDisplayFactsPort`가 소유하며, 공개 상세 조회는 core·면허제한·참가지역·기초금액·A값 facts만 읽는다.
관리자 목록은 같은 display facts 판정에 page batch로 구매품목·개찰낙찰·quality facts를 추가 조합한다.

같은 공고의 목록과 상세는 서로 다른 상태 판정 코드를 갖지 않는다. 하나의 application policy가 동일한 저장 사실을 판정하고 다음 projection만 분리한다.

- 목록: 배지·필터·빠른 점검에 필요한 상태와 대표 값
- 상세: 섹션 상태, 값 availability, 마지막 시도·성공·원천 버전

값 availability는 다음 의미를 사용한다.

- PROVIDED: 값이 존재함
- NOT_EVALUATED: 해당 섹션 수집이 아직 성공적으로 끝나지 않아 값을 판정할 수 없음
- SOURCE_NOT_PROVIDED: 수집은 성공했지만 공식 원천이 값을 제공하지 않음
- NOT_APPLICABLE: 업무 유형이나 원천 계약상 해당 없음
- INCOMPLETE_INPUT: 파생값 계산에 필요한 일부 입력이 없음
- INVALID_SOURCE: 해당 값의 원천 형식이 잘못되어 사용할 수 없음

공고 row가 정상 저장된 뒤 null 의미가 공식 원천 미제공 하나로 확정되는 기관·일정·절차 일반 텍스트는 별도 wrapper로
감싸지 않는다. 수집 실패는 field availability에 넣지 않고 section collection state로만 표현한다.

기초금액은 기존 `BidNoticeBaseAmountPublicationStatus`, A값은 기존 `BidNoticeAValueAcquisitionStatus`를 최종 권위로 유지한다. 같은 의미의 신규 범용 상태로 덮어쓰지 않는다. 순공사비처럼 기존 상태만으로 값의 부재 사유를 확정할 수 없는 필드에 availability를 추가한다.

구매품목은 기존 section status와 수집 시각을 유지하고 다음을 명시한다.

- summary.totalAmount availability
- summary.unitPriceRange availability
- item.unitPrice availability

일부 품목의 단가가 없어서 합계를 계산하지 못한 경우 `INCOMPLETE_INPUT`이며, 전체 품목 응답이 없거나 수집 자체가 실패한 경우와 구분한다.

개찰·낙찰은 업무 결과 상태(`NOT_PUBLISHED`, `OPENED`, `AWARD_PENDING`, `AWARDED`, `UNSUCCESSFUL`, `REBID`)와 별도로 섹션 수집 상태를 제공한다. `noticeLevelState=null`만으로 수집 전·처리 중·실패를 표현하지 않는다. 기존 Job·target·recheck 상태에서 조회 시 계산하고 Admin이 개찰시각이나 빈 배열로 진행 상태를 추정하지 않게 한다.

## 7. 저장과 트랜잭션

원문 파싱과 메타데이터 정규화는 기존처럼 DB transaction 밖에서 끝낸다.

기존 Finalizer의 REQUIRES_NEW transaction에서는 다음 순서를 유지한다.

Job token 검증
-> sourceVersionAt 조건부 공고 upsert
-> 적용된 공고의 첨부파일 whole-set 처리
-> Collection Run 연결과 item failure 저장
-> Job terminal 확정

신규 컬럼은 기존 공고 INSERT와 조건부 UPDATE에 함께 포함한다.

source_version_at IS NULL
OR source_version_at < incoming_source_version_at

동일하거나 오래된 원문은 신규 메타데이터도 덮어쓰지 않는다.

## 8. 기존 원문 backfill

재수집 없이 보존된 bid_notice_source_payloads.payload_json을 사용한다. 일반 조회는 원문 JSON을 읽지 않는다.

backfill 대상 item은 다음 조건을 모두 만족해야 한다.

- 공고번호와 공고차수가 현재 bid_notices와 일치
- sourceVersionAt이 null이 아닌 현재 공고는 raw chgDt 또는 rgstDt에서 계산한 버전이 정확히 일치
- payload와 Collection Run 연결이 active

같은 source version의 원문이 여러 개면 fetched_at과 payload id로 결정적인 한 건을 선택하되, 정규화 결과가 다르면 migration을 중단한다.

sourceVersionAt이 null이거나 같은 버전의 신뢰 가능한 원문을 찾지 못한 공고는 추측해서 채우지 않는다.

backfill은 신규 값뿐 아니라 기존의 거짓 기본값도 교정한다.

- 누락을 false로 저장한 실적경쟁·상호시장 값은 null로 복원
- 잘못된 지역의무공동도급 Boolean은 전용 규칙으로 변환
- 공사 budget는 bdgtAmt, 물품·용역 budget는 asignBdgtAmt로 복구
- missing amount를 0으로 만든 기존 값은 신뢰 가능한 원문이 있을 때 null 또는 실제 값으로 교정

## 9. HTTP API 계약

기존 endpoint를 유지한다.

GET /api/v1/bid-notices/{id}

첨부파일 endpoint는 변경하지 않는다. 구매품목과 개찰·낙찰은 endpoint 경계와 지연 조회 방식을 유지하되 응답 상태 계약을 보강한다.

기본 상세 응답은 같은 공고 핵심 메타데이터를 다음 의미 단위로 제공한다.

### header

- 기존 필드
- referenceNumber

### amount

- budgetAmount
- estimatedPrice
- vatAmount
- projectAmount
- priceDecisionMethod
- 기존 기초금액·A값·낙찰하한율·순공사비

projectAmount는 estimatedPrice와 vatAmount가 모두 있을 때만 계산한다.

### procedure

- bidMethod
- contractMethod
- successfulBidMethod
- successfulBidMethodStandard
- internationalBid: value + availability
- rebidAllowed: value + availability
- bidSecurityCreditorName

기존 eligibility에 있던 bidMethod, contractMethod, successfulBidMethod는 procedure로 이동한다.

### eligibility

- 기존 지역·업종·PQ 등 자격 정보
- performanceCompetition: value + availability
- manufacturingRestriction: value + availability
- mutualMarketEntry: value + availability

기존 isPerformanceRecordRequired와 isCrossMarketAllowed 응답은 제거한다.

### jointSupply

- methodCode
- methodName
- agreementReceiptMethod
- agreementReceiptType
- agreementDeadlineAt
- agreementDeadlineAvailability
- regionalMandatoryStatus

기존 isJointVentureMandatory와 jointVentureMethod 응답은 제거한다.

agreementReceiptType은 공식 설명과 실제 표본의 표현 차이를 흡수한다.

- ELECTRONIC: 전자, 전자문서
- MANUAL: 수기
- NOT_REQUIRED: 없음
- REFER_TO_NOTICE: 공고서참고, 공고서참조
- OTHER: 비어 있지 않은 그 밖의 원문 값
- NOT_PROVIDED: 누락·blank

agreementReceiptMethod에는 trim한 원문 표시값을 함께 보존한다. agreementDeadlineAvailability는 다음처럼 Backend에서 계산한다.

- 마감일시 존재: PROVIDED
- 접수유형 NOT_REQUIRED이고 마감일시 없음: NOT_APPLICABLE
- 그 밖에 마감일시 없음: NOT_PROVIDED

Admin이 접수방식 문자열로 마감일시 의미를 다시 추론하지 않게 한다.

### purchase-items section

- 기존 status, sourceVersionAt, lastSuccessfulCollectedAt 유지
- totalAmount, unitPriceRange, item unitPrice에 Backend가 판정한 availability 추가
- nullable 값만 보고 Admin이 원천 미제공이나 일부 단가 누락을 추측하지 않음

### bid-results section

- 기존 resultStatus와 recheck는 업무 결과·재확인 상태로 유지
- 별도 section collection state와 안정적인 reason code 제공
- 수집 전·대기·처리 중·성공·부분 실패·실패를 Backend가 기존 실행 사실로 판정
- 이전 성공 데이터를 반환한다면 stale 여부와 마지막 성공 시각을 함께 제공

### admin bid-notice list

- 기존 목록 endpoint와 pagination을 유지
- 상세과 같은 application 상태 policy를 사용한 축약 상태 제공
- 면허제한·참가지역·기초금액·A값뿐 아니라 구매품목·개찰낙찰 collection/completeness 상태도 축약 projection에 포함
- `UNKNOWN`이나 nullable 대표 값을 Admin이 수집 전·처리 중·실패로 재해석하지 않음
- 목록 상태 필터는 응답 상태와 동일한 enum 의미를 사용
- 신규 목록 필터 파라미터를 추가하지 않고 기존 quick filter와 status filter의 판정만 공통 application policy 의미에 맞춘다.
- page 내 공고 ID 집합의 raw facts를 feature별 batch query로 읽으며 목록 item별 추가 조회를 허용하지 않는다.
- 상세 데이터를 행마다 추가 조회하는 N+1 구조를 만들지 않고 목록 query에서 필요한 상태만 집계

API 응답은 원천 필드명이나 raw JSON을 노출하지 않는다.

## 10. 책임과 의존 방향

- parser/normalizer: 나라장터 형식과 업무별 스키마 검증
- command mapper: 검증된 모델을 저장 command로 조립
- persistence adapter: 정규화된 DB 컬럼 저장·조회
- application availability policy: nullable 값과 bidType으로 표시 상태 계산
- query result mapper: read model을 의미별 application result로 구성
- web response mapper: application result를 HTTP DTO로 단순 변환
- controller: path 입력과 use case 호출만 담당

Controller, web mapper, persistence adapter에는 Y/N 또는 업무 적용성 해석 분기를 두지 않는다.

## 11. 오류·복구·보안

- item 단위 원천 오류는 기존 source payload failure에 필드와 raw item을 내부 보존하고 다른 정상 item 처리를 계속한다.
- 같은 버전의 상이한 정규화 결과는 기존 영구 Job 실패 경로를 사용한다.
- DB 제약 또는 projectAmount overflow 같은 내부 불변식 위반은 C006이다.
- raw JSON과 원천 전체 응답은 사용자·관리자 API와 일반 로그에 노출하지 않는다.
- DB migration 실패 시 애플리케이션 배포를 중단하고 일부 backfill 상태로 계속하지 않는다.
- 기존 sourceVersionAt 최신성 조건이 rollback과 재처리의 최종 권위다.

## 12. PR Slice

Slice label: mat-96-bid-notice-display-metadata

유형: Backend 수직 Slice

이 작업은 하나의 PR로 진행한다. 모든 변경이 같은 공고 item, bid_notices row, 조건부 upsert, 기본 상세 응답을 관통하므로 DB만 먼저 또는 API만 먼저 분리하면 main에 사용할 수 없는 중간 계약이 남는다.

### Coding steps

1. V71 DB 계약과 신뢰 가능한 원문 backfill
2. 공식 필드 normalizer와 준비 결과
3. command/domain 값 객체와 조건부 persistence 연결
4. application availability policy와 상세 read model
5. 기본 상세 API 의미별 응답 정리
6. 구매품목 합계·단가 availability와 개찰·낙찰 섹션 수집 상태 보강
7. 관리자 목록의 동일 상태 policy 기반 축약 projection·필터 보강
8. 기존 fixture의 생성자·계약 정합성 보완

### 구현 순서

- Slice A: 공통 조회 타입/policy, 기본 상세 amount·면허제한·참가지역 상태, 관리자 목록 축약 projection과 기존 필터 정합성
- Slice B: 구매품목 availability, 개찰·낙찰 section collection state와 결과 completeness

Slice A와 B 모두 같은 공통 enum과 application policy를 사용한다. DB migration, 수집 실행·스케줄·상태 전이 변경은 없다.

## 13. Allowed files

- mate-api/src/main/resources/db/migration/V71__*.sql
- mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/purchaseitem/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/bidresult/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/adminnotice/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/display/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/adminnotice/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/notice/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/purchaseitem/**
- mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/bidresult/**
- mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/**
- mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/**
- mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/**
- mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bidresult/**
- mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/businessidentity/AccountBusinessConnectionEnrichmentStateTransitionPersistenceTest.kt
- 해당 production 변경의 컴파일 정합성에 필요한 기존 fixture
- implementation_plan.md

별도 수집 실행·스케줄·상태 전이, 인증, 업종 포함관계 파일은 수정하지 않는다. 구매품목과 개찰·낙찰은 조회 상태 계약을 완성하는 파일만 수정한다.

## 14. Risk checks

- missing Y/N이 false로 다시 축소되지 않는가
- rgnDutyJntcontrctYn=N이 공동수급 불필요로 오해되지 않는가
- 공사 budget가 asignBdgtAmt 0원으로 저장되지 않는가
- 물품·용역의 비적용 값이 false로 표시되지 않는가
- 오래된 원문 backfill이 현재 source version을 오염시키지 않는가
- 같은 버전 충돌이 배열 순서로 결정되지 않는가
- projectAmount가 예산금액과 혼합되거나 DB에 중복 저장되지 않는가
- Controller와 web mapper가 원천 의미를 해석하지 않는가
- Backend 변경 후 MAT-106 Admin 계약이 일치하는가
- 섹션 수집 실패가 개별 값의 원천 미제공으로 축소되지 않는가
- 구매품목 합계 null의 원인을 일부 단가 누락으로 임의 추측하지 않는가
- 개찰결과 빈 응답을 개찰 전이나 결과 미공개로 임의 추측하지 않는가
- 이전 성공 데이터가 있다면 현재 수집 실패와 최신성이 함께 드러나는가
- 목록과 상세이 같은 저장 사실을 서로 다른 상태로 판정하지 않는가
- 목록 화면에 행마다 추가 API 호출이나 query N+1을 만들지 않는가

## 15. Focused implementation validation

- ./gradlew clean compileKotlin
- ./gradlew compileTestKotlin
- ./gradlew test --tests '*NaraBidNotice*'
- ./gradlew test --tests '*BidNoticePersistenceAdapterTest'
- ./gradlew test --tests '*BidNoticeQuery*'
- ./gradlew test --tests '*MateApiApplicationTests'
- ./gradlew ktlintCheck
- git diff --check
- .agents/bin/workflow check

최종 전체 회귀, 독립 테스트 판단과 구조 리뷰는 후속 workflow가 수행한다.
