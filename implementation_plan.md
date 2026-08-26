# MAT-151 사용자 공고 목록 분류 행·개인 필터 완성

status: approved
readiness: ready
active_track: MAT-151-user-bid-list
linear_issue: MAT-151
repository: mate-backend
parent_issue: MAT-89
baseline: origin/main@2b5b48c

## 목적

사용자 공고 목록을 Admin과 같은 표시 행 의미로 제공하고, 로그인 사용자가 회사 정보로 시작해 독립적으로 관리하는 개인 필터를 저장한다.

목록 조회는 공고 단위가 아니라 실제 화면 행 단위로 filter, count, page를 적용한다. 회사 주소와 업종은 공고 조회 때 임의 해석하지 않고 회사 프로필에 확정된 값을 사용한다.

## 제품 계약

### 목록 종류

- `ALL`: 입찰 시작 전 또는 진행 중이며 아직 참여할 수 있는 공고. 종료·취소·결과 발표 공고는 제외한다.
- `CLOSING_SOON`: `ALL` 대상 중 현재부터 7일 안에 입찰마감하는 공고. 저장된 개인 기간 필터는 적용하지 않는다.
- `RESULT`: 결과 상태가 `OPENED`, `AWARD_PENDING`, `AWARDED`, `UNSUCCESSFUL`, `REBID`인 공고. `NOT_PUBLISHED`는 제외한다.
- 추천 목록과 추천 점수는 이번 범위가 아니다.

전체·곧 마감은 입찰마감 오름차순, 결과는 실제 개찰일 내림차순으로 정렬한다. 실제 개찰일이 없으면 예정 개찰일을 사용한다. 같은 값은 공고 ID와 분류번호 `1 → 2 → 10` 순으로 안정화한다.

### 분류 표시 행

- 공사는 `NOTICE` 한 행이다.
- 물품·용역에 확인된 분류가 없으면 `NOTICE` fallback 한 행이다.
- 확인된 분류가 하나면 해당 분류 한 행이며 제목에 접미사를 붙이지 않는다.
- 두 개 이상이면 분류별 행을 만들고 제목에 `[N분류]`를 붙인다.
- 세 수집 projection에 같은 분류가 중복 관측되어도 한 행만 만든다.
- 행을 펼친 뒤 모든 행별 조건, count, offset/limit을 적용한다.
- 각 행은 분류번호, 확인된 분류 수, 행별 기초금액, 분류별 최신 개찰 결과를 가진다.
- 상세 이동에 `bidClsfcNo`를 사용할 수 있어야 한다.
- Admin의 수집·보강·관리 상태와 관리용 필드는 공개 응답에 포함하지 않는다.

### 참가 지역과 업종

- 사용자가 선택한 지역은 현재 지역 master와 승인된 상하위·이력 mapping을 통해 실제 공고 제한과 비교한다.
- `지역 업체만=false`이면 선택 지역에 참가할 수 있는 공고와 지역 제한 없는 공고를 포함한다.
- `지역 업체만=true`이면 선택 지역 제한이 있는 공고만 포함한다.
- 업종은 사용자/회사 자신의 active 업종 코드만 입력으로 받고, 대체·포함 허용 관계는 최종 업종 포함 relation에서 판단한다.
- 지역·업종 수집이 정상 완료된 `NO_ROWS`와 아직 미확정·실패인 상태를 같은 의미로 취급하지 않는다.
- 화면 표시를 위해 대표 제한명, 제한 수와 `HAS_ROWS`, `NO_ROWS`, 진행 중, 실패 상태를 구분해 응답한다.

### 공동도급

- `ALL`: 조건 없음.
- `REQUIRED`: 지역의무공동도급이 적용되는 공고.
- `AVAILABLE`: 공동수급 방식이 제공되지만 지역의무공동도급은 아닌 공고.
- 회사 정보로 필터를 만들 때 공동도급 값은 자동 선택하지 않는다.

### 날짜·금액·기타 조건

- 전체 목록은 입찰개시일, 참가마감, 입찰마감 중 하나와 날짜 범위를 선택할 수 있다.
- 결과 목록의 기간은 개찰일 기준이다.
- 금액은 기초금액 또는 추정가격과 최소·최대 범위를 선택한다.
- 기초금액 조건은 분류 행을 펼친 후 현재 행의 기초금액에 적용한다.
- 회사 희망 금액 구간은 `1억 미만`, `1억~5억 미만`, `5억~10억 미만`, `10억~50억 미만`, `50억 이상`, `전체`를 정확히 반영하며 회사 기본값은 추정가격 기준이다.
- 공고 유형, 계약방법 복수 선택을 지원한다.
- 검색은 공고명, 공고번호, 공고기관, 수요기관을 대상으로 한다.

### 결과 표시

- `AWARDED`는 실제 낙찰업체, 실제 낙찰률, 실제 낙찰금액을 제공한다.
- `OPENED`, `AWARD_PENDING`은 낙찰자 결정 전으로 표시할 수 있는 상태를 제공한다.
- `UNSUCCESSFUL`은 유찰, `REBID`는 재입찰 상태를 제공한다.
- 분류별 가장 최신 재입찰 차수의 결과를 사용한다.
- 실제 값이 없으면 nullable로 반환하며 추정가격 등으로 낙찰금액이나 낙찰률을 계산하지 않는다.

## 회사 지역 확정

- `companies`에 nullable한 현재 지역 참조를 추가하고 `regions` master를 외래키 원천으로 사용한다.
- 회사는 법적 소재지 한 곳만 가지므로 이번 범위에서 회사-지역 다대다 중간 테이블은 만들지 않는다.
- 회사 등록 또는 실제 주소 변경 시 주소에서 가장 구체적인 시·도/시·군·구를 찾아 지역을 확정해 함께 저장한다.
- 주소 해석은 공고 query adapter가 담당하지 않는다. 주소 정규화와 지역 master 조회를 분리한 회사 프로필 경계가 담당한다.
- 정확하게 확정할 수 없는 주소는 추측하지 않고 지역을 비워 둔다.
- 기존 회사는 주소가 현재 master에 결정적으로 대응하는 경우만 backfill하고 나머지는 비워 둔다.
- 회사 정보로 필터를 만들 때는 이 확정된 지역만 사용한다. 원본 주소 문자열을 목록 조회 중 다시 parsing하지 않는다.

## 개인 필터 계약

개인 필터는 계정 단위이며 회사 프로필과 별개다.

- 저장된 개인 필터가 없고 현재 회사가 있으면 회사 지역, active 보유 업종, 희망 금액 구간을 기본값으로 계산해 반환한다.
- 저장된 개인 필터가 없고 회사도 없으면 빈 필터를 반환한다.
- 기본값 조회 자체는 DB write를 만들지 않는다.
- 사용자가 수정하면 전체 개인 필터 snapshot을 저장하며 이후 조회에서 회사보다 우선한다.
- `필터 초기화`는 row 삭제가 아니라 명시적인 빈 snapshot 저장이다.
- `회사 정보로 필터 가져오기`는 현재 회사 정보에서 다시 계산한 snapshot으로 개인 필터를 덮어쓴다.
- 회사 정보가 바뀌어도 이미 저장된 개인 필터를 자동 변경하지 않는다.
- 검색어, 목록 종류, 정렬, page, size는 저장하지 않는다.
- 회사 기본값은 공동도급, 계약방법, 기간, 지역 업체만을 선택하지 않는다.
- 회사가 없으면 가져오기 action은 사용할 수 없다는 결정적인 결과를 반환한다.
- 비로그인 사용자는 공개 목록 query만 사용할 수 있고 개인 필터 API는 사용할 수 없다.

개인 필터 조회 응답은 최소한 다음 의미를 구분한다.

- 적용된 필터 값
- 원천: 저장값 / 회사 기본값 / 빈 기본값
- 현재 회사에서 다시 가져올 수 있는지

## HTTP 계약

### 공개 공고 목록

기존 공개 목록 URI를 유지하고 다음 의미를 additive하게 확장한다.

- 목록 종류
- 분류 표시 행 기준 page
- 날짜 종류와 범위
- 금액 종류와 범위
- 지역 업체만
- 공동도급
- 기존 공고 유형·지역·업종·계약방법·검색·page·size

새 Web은 목록 종류를 명시해 분류 행 계약을 요청한다. 목록 종류가 없는 기존 호출은 현재의 공고 1건당 1행 계약을 유지해 기존 소비자에게 중복 행이나 page 의미 변경을 만들지 않는다.

미지원 enum이나 서로 모순되는 query는 validation error로 거절하고 조용히 무시하지 않는다. Backend page는 기존처럼 0부터 시작한다.

응답 행은 기존 공개 요약 정보에 다음 의미를 추가한다.

- 분류번호와 확인된 분류 수
- 행별 기초금액
- 분류별 최신 결과와 결과 상태
- 지역·업종 제한의 대표 표시값, 수, 수집 상태

### 공개 지역 선택지

- 사용자 필터가 실제 지역 코드를 선택할 수 있도록 active·미삭제 지역 master를 읽는 공개 metadata API를 제공한다.
- 응답은 최소한 지역 코드, 표시명/전체명, 상위 지역 식별자, depth를 제공해 Web이 시·도와 시·군·구 계층을 구성할 수 있어야 한다.
- 안정된 계층 순서로 반환하며 지역 이름을 query code로 대신 사용하지 않는다.

### 개인 필터

- 현재 적용할 개인 필터 조회
- 개인 필터 전체 저장 또는 명시적 초기화
- 현재 회사 정보로 필터 재생성

세 동작은 인증 계정 본인에게만 허용한다. 클라이언트가 회사 ID나 회사 업종·지역을 임의로 제출해 회사 기본값을 만들지 못하게 하고, Backend가 현재 active membership의 회사를 조회한다.

## 책임 분리

### 회사 지역

- 주소 해석 정책은 가장 구체적인 행정구역 후보를 만들고 모호성을 거절한다.
- 지역 lookup port는 region master에서 정확한 후보를 찾는다.
- 회사 등록·주소 변경 application은 확정된 region ID를 company write와 함께 저장한다.
- migration backfill은 같은 결정 규칙을 재현할 수 있는 값만 갱신한다.

### 개인 필터

- application은 저장값, 회사 기본값, 빈 기본값의 우선순위와 import/reset 의미를 결정한다.
- 회사 기본값 projector는 회사 지역·업종·금액을 필터 값으로 변환한다.
- persistence는 계정별 snapshot 저장과 동시 갱신만 담당한다.
- web adapter는 request 검증과 response mapping을 담당하며 회사 기본값을 계산하지 않는다.

### 공고 목록

- 기존 분류 observation과 Admin 표시 행 relation을 공통 원천으로 재사용한다. 공개 서비스나 HTTP mapper가 분류를 사후 복제하지 않는다.
- 공개 query policy가 목록 종류별 상태·날짜 의미를 결정한다.
- SQL condition/order 경계가 행별 filter, count, page와 안정 정렬을 한 relation에 적용한다.
- application projector가 공개 행과 결과·제한 표시 의미를 조합한다.
- persistence adapter가 개인 필터 정책이나 HTTP 표시 문구를 결정하지 않는다.

## 동시성·보안·실패

- 개인 필터 저장은 account별 단일 snapshot과 version 또는 동등한 낙관적 충돌 방어를 사용한다.
- 같은 저장 요청 재시도는 같은 최종 snapshot을 만든다.
- 회사 정보 가져오기는 transaction 안에서 현재 active membership과 회사 snapshot을 다시 확인한다.
- 수집 중인 지역·업종 projection을 직접 읽지 않고 마지막으로 발행된 current snapshot만 목록에 사용한다.
- 목록 조회 중 부분 보강이 진행되어도 500이 발생하지 않아야 한다.
- 개인정보, 회사 주소 원문, 필터 전체 값을 로그에 남기지 않는다.
- 공개 목록 응답은 사용자별 저장 필터를 자동 결합하지 않는다. 클라이언트가 조회한 필터 값을 명시적인 query로 전달한다.

## 호환성과 회귀

- 기존 공개 목록 URI와 기존 query의 의미를 유지한다.
- 목록 종류를 명시하지 않은 기존 notice 단위 호출은 기존 page/count 의미를 유지한다. 새 목록 종류를 명시한 호출만 분류 표시 행 기준 page/count를 사용한다.
- Admin 목록과 상세의 분류 행, 관리 필드, 정렬을 변경하지 않는다.
- 공개 상세 URL의 기존 동작을 유지하며 선택적인 `bidClsfcNo`가 같은 행을 찾게 한다.
- migration은 기존 company의 주소나 업종을 삭제·재해석하지 않는다.

## 제외 범위

- 추천 목록·추천 점수·AI 추천
- 회사 프로필을 개인 필터 수정으로 변경하는 기능
- 여러 사업장 또는 회사-지역 다대다 모델
- 회사 주소 편집 화면 자체의 신규 개발
- Admin 관리 API 변경
- `mate-frontend` 변경
- 운영 배포·모니터링 구성

## 완료 조건

- 세 목록 종류가 승인된 상태·날짜·정렬 규칙으로 분류 표시 행을 반환한다.
- 0/1/2+ 분류, 공사, 중복 관측, page 경계에서 행 수와 `totalElements`가 일치한다.
- 지역 제한 없음 포함 여부, 지역 업체만, 업종 허용 관계, 공동도급, 날짜와 행별 금액 조건이 각각 검증된다.
- 저장 필터 없음, 회사 기본값, 명시적 빈 필터, 사용자 저장값이 서로 구분된다.
- 회사 정보 가져오기가 회사 프로필을 변경하지 않고 현재 회사 지역·업종·금액만 개인 필터로 복사한다.
- 회사 주소가 확정 가능한 경우 `regions` 참조로 저장되고 모호한 주소는 임의 매핑되지 않는다.
- 공개 HTTP 응답과 OpenAPI가 분류 행, 제한 상태, 결과 상태를 일관되게 설명한다.
- 공개 지역 metadata가 Web에 실제 지역 code/name/parent/depth를 제공한다.
- Admin 목록·상세와 기존 공개 상세가 회귀하지 않는다.
- 수집 current snapshot 전환 중에도 목록 조회가 500 없이 마지막 정상 발행값으로 응답한다.

## 허용 변경 경로

- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/companyprofile/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/company*/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/**`
- 위 production 변경을 직접 검증하는 대응 test 경로와 생성된 jOOQ schema 산출물

구현 중 다른 package가 반드시 필요하면 coding step 전략에서 이유와 최소 범위를 먼저 제시해 승인받는다. 하네스, CI, 다른 repository는 이 slice에서 변경하지 않는다.

## 위험 검산

- 회사 주소 문자열의 부분 일치가 다른 동명 지역으로 잘못 매핑되지 않는가.
- 명시적 빈 필터가 저장 row 없음으로 되돌아가 회사 기본값이 다시 나타나지 않는가.
- 공개 분류 행 구현이 기존 Admin relation을 복제해 두 규칙이 갈라지지 않는가.
- 행을 펼치기 전에 기초금액 조건이나 pagination을 적용하지 않는가.
- 지역·업종 수집 중간 table 또는 실패 상태를 `제한 없음`으로 해석하지 않는가.
- 공동수급 방식 미제공과 지역의무공동도급 비적용을 혼동하지 않는가.
- 결과가 없는 공고의 낙찰금액·낙찰률을 계산하거나 이전 차수 값으로 채우지 않는가.
- 인증 없는 공개 목록과 인증 필수 개인 필터의 security 경계가 섞이지 않는가.
- 한 application service나 persistence adapter에 주소 해석, 개인 필터 정책, 행 query, HTTP mapping 책임이 몰리지 않는가.

## 검증 명령

구현 step에서는 관련 test만 `.agents/bin/gradle-safe`로 실행한다. 새 test class 이름은 step 상세 전략에서 확정한다.

```bash
.agents/bin/gradle-safe test --tests '*Company*Region*'
.agents/bin/gradle-safe test --tests '*BidNotice*PersonalFilter*'
.agents/bin/gradle-safe test --tests '*BidNoticeQueryPersistenceAdapterTest'
.agents/bin/gradle-safe test --tests '*BidNoticeQueryControllerTest'
git diff --check
```

최종 inspect에서만 다음 전체 QC를 한 번 실행한다.

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification
git diff --check
```

## Coding steps

각 step은 시작 전에 구현 에이전트가 정확한 변경 경계, 핵심 타입·데이터 흐름, 대안과 focused validation을 제시하고 별도 승인을 받는다. 승인된 step label 범위만 편집하고, focused validation 후 step을 완료해 승인을 만료한다. 전체 Backend 검증은 inspect에서만 수행한다.

### `mat151-step1-company-region`

회사 주소가 region master의 현재 지역으로 확정되어 저장되고, 기존 주소는 결정적으로 대응하는 경우에만 backfill되는 기능 단위다.

- 신규·인증 전환·미인증 등록 등 실제 company 주소 write 경로가 같은 규칙을 사용한다.
- 모호한 주소를 추측하지 않는 단위·persistence 검증을 포함한다.
- 기존 회사 등록 흐름과 company profile provenance를 회귀 검증한다.

### `mat151-step2-personal-filter`

저장값 없음, 회사 기본값, 명시적 빈 값, 사용자 저장값을 구분하는 개인 필터 lifecycle과 HTTP API를 완성한다.

- 회사 지역·active 보유 업종·희망 추정가격 구간 projector
- 회사 업종 master에는 공고 유형을 신뢰할 수 있게 대응하는 필드가 없으므로 이름이나 분류명으로 유형을 추론하지 않고 `bidTypes`는 비워 둔다.
- 회사 희망 금액이 `ANY`이면 금액 종류와 상·하한을 모두 비우며, 그 외 구간만 `ESTIMATED_PRICE`의 inclusive 범위로 바꾼다.
- 일반 저장의 업종은 회사 보유 여부가 아니라 현재 active 업종 master 존재 여부로 검증한다.
- 조회 시 무변경, 수정·초기화·회사 가져오기 시 snapshot 저장
- 회사나 master가 바뀌어도 기존 사용자 snapshot을 자동으로 덮어쓰거나 삭제하지 않는다.
- 계정 소유권, 회사 없음, 회사 변경 후 저장값 보존, 동시 갱신과 같은 값 재시도 검증

### `mat151-step3-active-classification-page`

전체·곧 마감 목록이 Admin과 같은 분류 표시 행을 만들고 행 기준으로 filter/count/page하는 기능 단위다.

- 0/1/2+ 분류, 공사 NOTICE, 중복 observation 제거와 분류번호 순서
- 지역 제한 없음 포함 여부, 지역 업체만, 최종 업종 포함 관계
- 기간·계약·공동도급·행별 기초금액·추정가격 조건
- 필터가 실제 region code를 선택할 수 있는 공개 지역 metadata 조회
- page boundary, empty page, 안정 정렬과 기존 공개 목록 회귀 검증

### `mat151-step4-result-page-http`

개찰 발표 목록과 공개 HTTP 행 계약을 완성한다.

- 분류별 최신 결과 차수와 결과 상태
- 실제 낙찰업체·금액·낙찰률 nullable 계약
- 지역·업종 수집 상태와 대표 표시 정보
- 공개 DTO/OpenAPI, controller·service 검증과 Admin 비회귀

## 승인 gate

전체 strategy label은 `mat151-user-bid-list-v1`이다. 2026-08-26 사용자 승인을 받았다. strategy 승인을 기록하고 Step 1 상세 전략 승인을 받기 전에는 runtime 코드를 편집하지 않는다.
