# 공고 필터 도메인 용어집

이 문서는 공고 목록/상세 API를 설계하기 전에, **도메인 용어**, **실제 의미**, **나라장터 API 출처**, **현재 DB 스키마**, **추가로 필요한 스키마**를 함께 정리한 기준 문서다.

`implementation_plan.md`처럼 개발 단계에 따라 계속 바뀌는 실행 합의 문서가 아니라, 공고 도메인을 이해하기 위한 장기 기준 문서로 유지한다.

## 문서를 읽는 법

나라장터 입찰공고 데이터는 한 번에 깔끔한 도메인 모델로 내려오지 않는다. 같은 공고를 여러 operation으로 보강해야 하고, 어떤 값은 구조화된 필드로 오지만 어떤 값은 공고문 원문이나 첨부파일 안에 문장으로 들어간다.

따라서 이 문서는 데이터를 다음 네 층으로 나누어 설명한다.

| 층 | 이름 | 의미 | 대표 저장 방식 |
| --- | --- | --- | --- |
| 1층 | 원본 저장 | 나라장터 API가 준 응답을 그대로 보존한다. 나중에 재처리, 장애 추적, AI 분석에 쓴다. | `bid_notice_source_payloads.payload_json` |
| 2층 | 공고 기본 정보 | 목록/상세 화면에서 바로 쓰는 공고의 핵심 값이다. | `bid_notices` |
| 3층 | 검색용 색인 | 사용자가 빠르게 필터링하거나 회사 프로필과 매칭할 수 있게 만든 요약 테이블이다. | `bid_notice_industries`, `bid_notice_participation_regions` |
| 4층 | 자격조건 요약 | API로 확인 가능한 참가자격 조건을 구조화해 보존한다. 법적 최종 판정이 아니라 서비스 해석을 돕는 구조다. | `bid_notice_qualification_groups`, `bid_notice_qualification_requirements` |

중요한 원칙은 두 가지다.

1. 나라장터 원본은 JSONB로 보존한다. 모든 응답 필드를 DB 컬럼으로 만들지 않는다.
2. 서비스에서 자주 검색하고 조인해야 하는 값만 별도 테이블이나 컬럼으로 정규화한다.

## 0. 공식 데이터 출처

공고 데이터의 1차 출처는 공공데이터포털의 조달청 나라장터 입찰공고정보서비스다.

- 공식 서비스: [조달청_나라장터 입찰공고정보서비스](https://www.data.go.kr/data/15129394/openapi.do)
- 영문 상세/Swagger 노출 페이지: [Public Procurement Service_Nara Market Bidding Notice Information Service](https://www.data.go.kr/en/data/15129394/openapi.do)
- 제공 데이터: 입찰공고목록, 입찰공고상세정보, 기초금액정보, 면허제한정보, 참가가능지역정보, 변경이력, 첨부파일 등
- API 유형: REST
- 데이터 포맷: JSON, XML
- 업데이트 주기: 실시간
- 주의사항: 공사, 용역, 물품 등 업무구분별 operation이 나뉘어 있다. 공사 공고는 공사 operation을 사용해야 정상 응답된다.

현재 코드에서 사용하는 주요 operation은 다음과 같다.

| 목적 | 현재 코드 operation | 공식 요청 링크 구조 |
| --- | --- | --- |
| 공사 입찰공고 목록 | `getBidPblancListInfoCnstwk` | `/1230000/ad/BidPublicInfoService/getBidPblancListInfoCnstwk` |
| 공사 기초금액 | `getBidPblancListInfoCnstwkBsisAmount` | `/1230000/ad/BidPublicInfoService/getBidPblancListInfoCnstwkBsisAmount` |
| 참가가능지역 | `getBidPblancListInfoPrtcptPsblRgn` | `/1230000/ad/BidPublicInfoService/getBidPblancListInfoPrtcptPsblRgn` |

현재 코드의 base URL은 `https://apis.data.go.kr/1230000`이고, operation path는 `/getBidPblancListInfoCnstwk`처럼 붙어 있다. 공식 문서의 요청 링크에는 `/ad/BidPublicInfoService` 경로가 포함된다. 실제 구현 시 이 URL 차이는 별도로 검증해야 한다.

## 1. 현재 합의된 서비스 범위

- API 계약은 공사, 용역, 물품을 표현할 수 있게 열어둔다.
- 첫 구현과 데이터 수집은 공사 공고 중심으로 완성한다.
- 용역, 물품 수집과 매핑은 후속 구현 단위로 분리한다.

## 1.1 제품 방향: 공고 추천에서 메이트 추천까지

현재 MVP의 첫 목표는 **시공업체가 자기 회사와 관련 있는 공고를 빠르게 추천받는 것**이다. 여기서 말하는 추천은 단순히 나라장터 공고를 다시 보여주는 것이 아니다. 회사의 업종/면허, 참가가능지역, 공사 금액대, 관심 공종, 자격조건을 기준으로 “이 회사가 검토할 만한 공고”를 먼저 걸러주는 것이다.

이후 제품은 공고 추천에서 끝나지 않고, 입찰 준비 과정에서 자연스럽게 발생하는 다음 질문으로 확장한다.

```text
관련 공고 발견
  -> 이 공고에 우리 회사가 들어갈 수 있는지 확인
  -> 직접 입찰할지, 분석업체/전문가 도움이 필요한지 판단
  -> 적합한 분석업체/전문가 추천
  -> 상담, 견적, 전자계약, 진행 관리
```

따라서 장기적으로는 다음 세 단계의 제품 흐름을 가진다.

| 단계 | 제품 이름/기능 | 핵심 사용자 문제 | 1차 구현 여부 |
| --- | --- | --- | --- |
| 1단계 | 맞춤 공고 추천 | 내가 볼 만한 공고를 놓치지 않고 찾고 싶다. | 포함 |
| 2단계 | 자격조건 해석/체크리스트 | 이 공고에 우리 회사가 참가 가능한지 빠르게 알고 싶다. | 일부 포함 |
| 3단계 | 메이트 추천 | 입찰 분석이나 서류 준비를 맡길 믿을 만한 상대를 찾고 싶다. | 후순위 |
| 4단계 | 전자계약/진행 관리 | 추천받은 상대와 계약하고 진행 상태를 관리하고 싶다. | 후순위 |

`메이트 추천`은 시공업체와 입찰 분석업체 또는 입찰 전문가를 연결하는 기능이다. 단순 광고 목록이 아니라, 공고의 업종/지역/금액/자격조건과 시공업체의 프로필, 그리고 분석업체의 전문 분야를 함께 사용해 추천해야 한다.

예를 들어 전기공사업 면허를 가진 서울 소재 업체가 “서울 참가 가능, 전기공사업 제한, 추정가격 2억 원대” 공고를 저장하거나 도움 요청을 누르면, 이 행동은 나중에 다음 추천의 근거가 된다.

- 이 시공업체가 어떤 공고를 자주 보는지
- 어떤 업종/지역/금액대 공고에서 도움을 요청하는지
- 어떤 자격조건에서 막히는지
- 어떤 분석업체가 해당 유형의 공고를 잘 처리하는지

그래서 1차 MVP에서도 공고 추천 데이터는 후속 매칭을 막지 않도록 저장해야 한다. 다만 처음부터 전자계약, 정산, 분석업체 랭킹, 법적 참가 가능 판정을 모두 만들지는 않는다. 1차에서는 다음 정도를 목표로 한다.

- 회사 프로필 기반 공고 추천
- 업종/면허와 참가가능지역 기반 참가 가능 후보 판단
- 공고별 자격조건 요약
- 사용자의 저장, 조회, 관심 공고, 도움 요청 같은 행동 데이터 저장 가능성 확보

후순위로 둘 기능은 다음과 같다.

- 분석업체/전문가 검색과 추천
- 상담 요청, 견적 요청, 계약 요청
- 전자계약과 결제/정산
- 분석업체 성과 데이터 기반 랭킹
- 첨부파일과 공고문 본문까지 포함한 AI 기반 정밀 자격조건 해석

## 2. 도메인 전체 그림

공고 목록/상세 도메인은 다음 종류의 데이터로 나뉜다.

| 구분 | 설명 | 대표 테이블 |
| --- | --- | --- |
| 원본 응답 | 나라장터 API 응답을 재처리 가능한 형태로 보존 | `bid_notice_source_payloads` |
| 공고 본문 | 공고번호, 공고명, 기관, 일정, 금액, 계약 방식 등 | `bid_notices` |
| 검색용 색인 | 업종, 참가가능지역처럼 목록 필터와 회사 프로필 매칭에 쓰는 값 | `bid_notice_participation_regions`, `bid_notice_industries` |
| 참가 자격 요약 | 지역 제한, 업종/면허 제한, 공동도급, PQ, 실적 제한 등 API로 확인 가능한 자격 조건 | `bid_notice_qualification_groups`, `bid_notice_qualification_requirements`, 일부 `bid_notices` 필드 |
| 부가 자료 | 공고문, 첨부파일, 기초금액, 순공사원가 등 | `bid_notice_attachments`, 일부 `bid_notices` 필드 |
| 화면 표시값 | 관내, 제한, 정정, 만료 임박 같은 배지 | 저장 필드 + 계산 필드 조합 |

## 2.1 나라장터 API 수집 흐름

공고 데이터는 한 번의 API 호출로 완성되지 않는다. 목록 API는 공고의 큰 줄기를 주고, 나머지 API들이 금액, 지역, 업종, 첨부파일, 변경 이력을 보강한다.

추천 수집 흐름은 다음과 같다.

### 1단계. 공고 목록 수집

공사 1차 구현에서는 `getBidPblancListInfoCnstwk`를 먼저 호출한다.

```text
getBidPblancListInfoCnstwk
```

이 단계에서 수집하는 핵심 데이터:

| 도메인 | 나라장터 필드 | 저장 위치 |
| --- | --- | --- |
| 공고번호 | `bidNtceNo` | `bid_notices.bid_ntce_no` |
| 공고차수 | `bidNtceOrd` | `bid_notices.bid_ntce_ord` |
| 재공고 여부 | `reNtceYn` | 추가 검토 |
| 공고종류명 | `ntceKindNm` | 상태/태그 계산 후보 |
| 공고명 | `bidNtceNm` | `bid_notices.notice_name` |
| 공고기관코드 | `ntceInsttCd` | `agencies.code`, `order_agency_id` |
| 공고기관명 | `ntceInsttNm` | `agencies.name`, 원문 fallback |
| 수요기관코드 | `dminsttCd` | `agencies.code`, `demand_agency_id` |
| 수요기관명 | `dminsttNm` | `agencies.name`, 원문 fallback |
| 입찰방식 | `bidMethdNm` | `bid_notices.bid_method` |
| 계약체결방법 | `cntrctCnclsMthdNm` | `bid_notices.contract_method` |
| 입찰시작 | `bidBeginDt` | `bid_notices.bid_begin_date` |
| 투찰마감 | `bidClseDt` | `bid_notices.bid_end_date` |
| 개찰일시 | `opengDt` | `bid_notices.open_date` |
| 배정예산 | `asignBdgtAmt` | `bid_notices.budget_amount` |
| 추정가격 | `presmptPrce` | `bid_notices.estimated_price` |
| 낙찰하한율 | `sucsfbidLwltRate` | `bid_notices.lower_bound_rate` |
| 공고 URL | `bidNtceUrl` | `bid_notices.notice_url` |

이 단계에서 `bidNtceNo + bidNtceOrd`가 이미 존재하면 같은 버전 재수집이므로 update한다. `bidNtceNo`는 같지만 `bidNtceOrd`가 다르면 새 차수이므로 insert한다.

### 2단계. 기관 매핑과 발주지역 보강

공고 목록에서 `dminsttCd`와 `ntceInsttCd`를 받으면, 곧바로 외부 API를 다시 부르지 않는다. 먼저 우리 DB의 `agencies`에서 찾는다.

```text
1. dminsttCd가 있으면 agencies.code로 조회
2. 있으면 bid_notices.demand_agency_id 연결
3. 없으면 나라장터 사용자정보 서비스에서 수요기관 정보 조회
4. 주소와 지역을 agencies에 저장
5. bid_notices.demand_agency_id 연결
```

기관코드가 없으면 공고는 그대로 저장하되 기관 FK는 비워둔다.

```text
demand_agency_id = null
demand_agency_name = 원문 수요기관명
agency_mapping_status = UNRESOLVED
```

이 공고는 목록에 표시할 수 있다. 다만 발주지역은 아직 확정할 수 없으므로 지역 라인은 숨기거나 `지역 확인 중`으로 표시한다.

### 3단계. 기초금액 보강

공사 공고의 기초금액은 별도 operation에서 가져온다.

```text
getBidPblancListInfoCnstwkBsisAmount
```

수집 데이터:

| 도메인 | 나라장터 필드 | 저장 위치 |
| --- | --- | --- |
| 기초금액 | `bsisAmt` | `bid_notices.base_price` |
| 순공사원가 | `pureCnstwkCost` | `bid_notices.pure_construction_cost` |

목록 필터의 `amountType=BASE_PRICE`를 정확히 지원하려면 이 단계가 필요하다.

### 4단계. 면허제한/업종 보강

업종 필터는 목록 API만으로 완성하기 어렵다. 면허제한정보 operation을 호출해야 한다.

```text
getBidPblancListInfoLicenseLimit
```

명세 설명에 따르면 이 operation은 입찰공고번호, 입찰공고차수, 제한그룹번호, 제한순번, 면허제한명, 허용업종목록, 등록일시를 포함한 면허제한정보를 제공한다.

저장 대상:

```text
industries
bid_notice_industries
```

여기서는 단순 문자열 저장으로 끝내지 말고, 면허제한명과 허용업종목록을 우리 `industries` 마스터와 매핑해야 한다. 매핑되지 않은 업종명은 별도 미해결 상태로 남겨 관리자 검토가 가능해야 한다.

### 5단계. 참가가능지역 보강

지역 필터의 핵심은 발주지역보다 참가가능지역이다. 참가가능지역은 별도 operation에서 가져온다.

```text
getBidPblancListInfoPrtcptPsblRgn
```

명세 설명에 따르면 이 operation은 입찰공고번호, 입찰공고차수, 제한그룹번호, 참가가능지역명, 등록일시 등을 제공한다.

저장 대상:

```text
regions
bid_notice_participation_regions
```

이 데이터가 있어야 `participationRegionIds` 필터를 신뢰할 수 있다.

### 6단계. 첨부파일 보강

상세 화면의 첨부파일 영역은 별도 operation으로 보강한다.

```text
getBidPblancListInfoEorderAtchFileInfo
```

수집 데이터:

| 도메인 | 나라장터 필드 | 저장 위치 |
| --- | --- | --- |
| 첨부순번 | `atchSno` | `bid_notice_attachments` |
| 문서구분명 | `eorderDocDivNm` | 추가 컬럼 후보 |
| 파일명 | `eorderAtchFileNm` | `bid_notice_attachments.file_name` |
| 파일 URL | `eorderAtchFileUrl` | `bid_notice_attachments.file_url` |

현재 스키마에는 문서구분명이 없으므로, 상세 화면에서 문서 종류를 보여주려면 컬럼 추가를 검토한다.

### 7단계. 변경이력/정정공고 보강

정정, 변경, 취소를 정확히 보여주려면 변경이력 operation이 필요하다.

```text
getBidPblancListInfoChgHstryCnstwk
```

명세 설명에 따르면 변경일시와 입찰공고번호로 변경된 입찰공고번호, 공고차수, 변경항목명, 변경전후값 등을 조회한다.

저장 후보:

```sql
CREATE TABLE bid_notice_change_histories (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    changed_field_name VARCHAR(200),
    before_value TEXT,
    after_value TEXT,
    changed_at TIMESTAMPTZ
);
```

1차에서는 정정공고를 차수별로 보존하고 최신 차수만 목록에 노출한다. 변경 전후 비교 화면이 필요해지면 이 테이블을 추가한다.

### 8단계. 관리자 수동 매핑

기관코드가 없거나, 기관명이 모호하거나, 사용자정보 서비스에서 기관을 찾지 못하면 관리자가 직접 매핑할 수 있어야 한다.

관리자 화면에서 필요한 작업:

```text
1. UNRESOLVED 공고 목록 조회
2. 원문 수요기관명 확인
3. 기존 agencies 검색
4. 맞는 기관이 있으면 연결
5. 없으면 새 agency 생성
6. 주소/지역 입력 또는 수정
7. 공고의 demand_agency_id 연결
8. agency_mapping_status = RESOLVED
```

이 흐름이 있어야 외부 API가 놓친 공고도 서비스에서 점진적으로 정제할 수 있다.

## 2.2 목록 API 지원 단계의 의미

공고 목록 API를 단계로 나눈다는 것은 사용자에게 반쪽짜리 API를 제공한다는 뜻이 아니다. 데이터 신뢰도가 확보된 필터부터 열고, 별도 operation과 마스터 매핑이 필요한 필터는 수집 보강 후 열겠다는 뜻이다.

예를 들어 `keyword`, `BID_END`, `ESTIMATED_PRICE`는 목록 API만으로도 어느 정도 가능하다. 반면 `industryIds`, `participationRegionIds`, `BASE_PRICE`, `displayTags` 일부는 보강 API 호출이 필요하다.

## 3. 핵심 식별자

### 공고

입찰에 참여할 수 있는 하나의 게시 단위다.

나라장터 공고는 `bidNtceNo`와 `bidNtceOrd` 조합으로 식별한다.

| 항목 | 의미 |
| --- | --- |
| `bidNtceNo` | 입찰공고번호 |
| `bidNtceOrd` | 입찰공고차수 또는 순번 |
| 유니크 기준 | `(bid_ntce_no, bid_ntce_ord)` |

현재 스키마:

```sql
CREATE TABLE bid_notices (
    id BIGSERIAL PRIMARY KEY,
    bid_ntce_no VARCHAR(20) NOT NULL,
    bid_ntce_ord VARCHAR(10) NOT NULL,
    ...
    CONSTRAINT uq_bid_notice_no_ord UNIQUE (bid_ntce_no, bid_ntce_ord)
);
```

도메인 해석:

- 같은 `bidNtceNo`라도 차수나 정정 공고에 따라 `bidNtceOrd`가 달라질 수 있다.
- `bidNtceNo`는 같은 입찰 건의 묶음 키에 가깝고, `bidNtceOrd`는 그 묶음 안의 공고 버전 또는 차수에 가깝다.
- 따라서 `bidNtceOrd`가 다른 정정공고가 들어오면 기존 레코드를 덮어쓰기보다 새 레코드로 저장하는 편이 원본 추적에 안전하다.
- 반대로 `bidNtceNo + bidNtceOrd`가 같은 데이터가 다시 내려오면 같은 버전의 재수집이므로 기존 레코드를 갱신한다.
- 목록/상세 API의 URL 식별자는 내부 `id`를 쓸 수도 있고, 나라장터 원본키인 `bidNtceNo + bidNtceOrd`를 쓸 수도 있다.
- 외부 공유, 링크 안정성, 원본 추적을 생각하면 상세 조회는 `id`보다 원본키 기반도 고려할 만하다.

추천:

- 내부 DB PK는 `id` 유지.
- API 목록 응답에는 `id`, `bidNtceNo`, `bidNtceOrd` 모두 내려준다.
- 상세 API는 1차에서는 `/api/v1/bid-notices/{id}`로 단순화하고, 추후 `/api/v1/bid-notices/by-nara-key?bidNtceNo=...&bidNtceOrd=...`를 열 수 있다.

### 정정공고 저장 전략

정정공고를 기존 공고의 단순 수정으로 볼지, 새 버전으로 볼지 결정해야 한다.

추천은 **원본 버전 보존 + 목록 최신 버전 노출**이다.

예시:

| id | bid_ntce_no | bid_ntce_ord | 의미 | 목록 노출 |
| --- | --- | --- | --- | --- |
| 10 | `R25BK01252718` | `000` | 최초 공고 | 숨김 또는 이력으로만 노출 |
| 25 | `R25BK01252718` | `001` | 정정 공고 | 노출 |

이 방식에서는 정정공고가 들어왔을 때 `id=10`을 직접 덮어쓰지 않는다. `id=25`를 새로 만들고, 목록 API에서는 같은 `bidNtceNo` 그룹 중 최신 차수 또는 유효 차수만 보여준다.

장점:

- 최초 공고와 정정공고의 차이를 나중에 비교할 수 있다.
- 나라장터 원본을 그대로 추적할 수 있다.
- 이미 공유된 예전 상세 링크도 깨지지 않는다.
- 공고 변경 이력 API를 붙일 때 자연스럽게 확장된다.

단점:

- 목록 조회에서 같은 공고가 중복 노출되지 않도록 `최신 차수만 조회` 조건이 필요하다.
- 현재 스키마에는 `is_current`, `superseded_by_id`, `revision_reason` 같은 버전 관리 필드가 없다.

1차 구현에서는 `(bid_ntce_no, bid_ntce_ord)` 유니크 제약을 유지하고, 같은 키는 갱신하며, 다른 차수는 새 레코드로 저장한다. 이후 목록 조회에서는 최신 차수만 보여주는 쿼리 전략을 둔다.

후속 스키마 후보:

```sql
ALTER TABLE bid_notices
    ADD COLUMN is_current BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN superseded_by_id BIGINT,
    ADD COLUMN revision_reason VARCHAR(100);
```

단, 이 필드들은 정정/취소/변경 이력 API까지 설계할 때 추가하는 것이 좋다. 1차에서는 쿼리로 최신 차수를 계산하는 방식이 단순하다.

## 4. 업무구분

### 실제 의미

공고가 어떤 조달 업무에 속하는지 나타낸다.

기획 화면의 `공사`, `용역`, `물품` 필터다. 나라장터 API도 업무구분별 operation이 나뉜다.

### 서비스 용어

`업무구분`

### API 파라미터

`bidType`

### 값

| 화면 용어 | API 값 | 의미 | 1차 수집 여부 |
| --- | --- | --- | --- |
| 공사 | `CONSTRUCTION` | 건설공사 공고 | 예 |
| 용역 | `SERVICE` | 용역 공고 | 후속 |
| 물품 | `GOODS` | 물품 공고 | 후속 |

### 나라장터 출처

업무구분 자체가 응답 필드로 오는 구조라기보다, 호출하는 operation이 업무구분을 결정한다.

현재 공사 공고는 `getBidPblancListInfoCnstwk`에서 가져온다.

### 현재 스키마

```sql
bid_type VARCHAR(20) NOT NULL
```

현재 엔티티:

```kotlin
enum class BidType {
    CONSTRUCTION,
    SERVICE,
    GOODS,
}
```

### 설계 판단

1차 구현에서는 `CONSTRUCTION`만 실제 데이터가 안정적으로 들어온다. 그래도 API 계약은 `bidType`을 열어둔다. 이렇게 해야 프론트 화면의 필터 구조와 백엔드 확장 방향이 어긋나지 않는다.

## 5. 공고명과 검색어

### 공고명

입찰 제목이다. 사용자가 가장 많이 보고 검색하는 기본 텍스트다.

| 서비스 용어 | API 응답 필드 | 나라장터 필드 | DB 컬럼 |
| --- | --- | --- | --- |
| 공고명 | `noticeName` | `bidNtceNm` | `notice_name` |

### 검색어

사용자가 공고를 텍스트로 찾기 위한 키워드다.

기획 화면 placeholder는 `공고명, 공고번호, 발주처로 찾기`다.

추천 API 파라미터:

```http
keyword=대전보건대학교
```

검색 대상:

- `notice_name`
- `bid_ntce_no`
- `order_agency_name`
- `demand_agency_name`

### 스키마/성능 메모

현재 인덱스는 `bid_ntce_no`, `status`, `bid_end_date` 중심이다.

```sql
CREATE INDEX idx_bid_notices_bid_ntce_no ON bid_notices(bid_ntce_no);
```

검색 품질을 위해 후속 설계에서 다음 중 하나가 필요할 수 있다.

- 단순 `LIKE` 검색용 인덱스 추가
- PostgreSQL full-text search
- pg_trgm 기반 유사 검색
- 검색 전용 projection table

1차 구현은 단순 `LIKE` 또는 Querydsl 조건으로 시작해도 된다.

## 6. 기관 용어

나라장터에는 기관명이 여러 개 나온다. 화면에서는 대개 하나로 뭉뚱그려 `발주처`처럼 보이지만, 도메인에서는 구분해야 한다.

또한 기관은 공고마다 새로 생기는 데이터가 아니라 여러 공고에서 반복 사용되는 마스터 데이터에 가깝다. 따라서 공고 테이블에 기관명과 지역을 계속 복사하기보다, 기관 테이블을 분리하고 공고가 기관을 참조하는 구조가 더 자연스럽다.

### 공고기관

공고를 등록하거나 게시한 기관이다.

| 서비스 용어 | 나라장터 필드 | 현재 DTO | 추천 저장 위치 |
| --- | --- | --- | --- |
| 공고기관코드 | `ntceInsttCd` | 추가 필요 | `agencies.code` |
| 공고기관명 | `ntceInsttNm` | `ntceInsttNm` | `agencies.name` |

### 수요기관

실제로 해당 공사/물품/용역을 필요로 하는 기관이다.

| 서비스 용어 | 나라장터 필드 | 현재 DTO | 추천 저장 위치 |
| --- | --- | --- | --- |
| 수요기관코드 | `dminsttCd` | 추가 필요 | `agencies.code` |
| 수요기관명 | `dminsttNm` | `dminsttNm` | `agencies.name` |

현재 `NaraBidNoticeDto`는 기관명만 받고 있지만, `조달청_OpenAPI참고자료_나라장터_입찰공고정보서비스_1.2.docx`의 공사 입찰공고 목록 응답 명세에는 `ntceInsttCd`, `dminsttCd`가 포함되어 있다. 샘플 응답에도 두 코드가 실제로 들어 있다.

다만 공사조회 명세에서 두 코드의 `항목구분`은 `0`으로 표시되어 있다. 같은 표에서 `bidNtceNo`, `bidNtceOrd`, `bidNtceNm`처럼 공고 식별과 제목에 해당하는 필드는 `1`로 표시된다.

이 문서에서는 `항목구분=1`을 필수 또는 기본 제공 항목, `항목구분=0`을 선택 또는 nullable 항목으로 해석한다. 따라서 일반적인 응답에는 기관 코드가 내려오지만, 모든 공고에서 반드시 값이 있다고 단정하면 안 된다.

기관 코드가 내려온다면 기관 매핑은 이름이 아니라 코드 기준으로 한다.

```text
입찰공고 응답
  -> dminsttCd 확인
  -> agencies.code로 조회
  -> 있으면 bid_notices.demand_agency_id 연결
  -> 없으면 사용자정보 서비스로 기관 주소/지역 보강 후 agencies 저장
```

기관 코드가 없거나 일부 공고에서 비어 있으면 기관명으로 fallback 매핑하되, 이 경우에는 오매칭 가능성이 있으므로 자동 확정하지 않는다. 공고에는 원문 기관명을 보존하고, 기관 매핑 상태를 `UNRESOLVED` 또는 `NEEDS_REVIEW`로 둔다.

### 화면의 발주처

목록 화면 컬럼은 `발주처/지역`으로 보인다.

추천 표시 우선순위:

1. `demandAgency.name`
2. 없으면 `orderAgency.name`
3. 기관 FK 매핑 실패 시 원문 기관명 fallback

이유:

- 사용자는 “이 공사를 실제로 발주한 곳”을 알고 싶어 한다.
- 공고 등록기관보다 수요기관이 업무 실체에 가까운 경우가 많다.

### 추천 기관 스키마

```sql
CREATE TABLE agencies (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(50),
    name VARCHAR(200) NOT NULL,
    address VARCHAR(500),
    region_id BIGINT,
    source VARCHAR(30) NOT NULL,
    last_synced_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_agencies_region FOREIGN KEY (region_id) REFERENCES regions(id)
);

CREATE UNIQUE INDEX uq_agencies_code_not_null
    ON agencies(code)
    WHERE code IS NOT NULL;

ALTER TABLE bid_notices
    ADD COLUMN order_agency_id BIGINT,
    ADD COLUMN demand_agency_id BIGINT,
    ADD COLUMN order_agency_name VARCHAR(400),
    ADD COLUMN demand_agency_name VARCHAR(400),
    ADD COLUMN agency_mapping_status VARCHAR(30) NOT NULL DEFAULT 'UNRESOLVED',
    ADD CONSTRAINT fk_bid_notices_order_agency
        FOREIGN KEY (order_agency_id) REFERENCES agencies(id),
    ADD CONSTRAINT fk_bid_notices_demand_agency
        FOREIGN KEY (demand_agency_id) REFERENCES agencies(id);
```

`agencies.code`는 nullable로 둔다. PostgreSQL unique 제약은 `NULL`을 여러 개 허용하지만, 의도를 명확히 하기 위해 부분 unique index를 사용한다.

공고에는 원문 기관명을 보존한다.

| 컬럼 | 의미 |
| --- | --- |
| `order_agency_id` | 정규화된 공고기관 FK |
| `demand_agency_id` | 정규화된 수요기관 FK |
| `order_agency_name` | 입찰공고 API에서 받은 공고기관명 원문 |
| `demand_agency_name` | 입찰공고 API에서 받은 수요기관명 원문 |
| `agency_mapping_status` | 기관 FK 매핑 상태 |

기관 매핑 상태 예시는 다음과 같다.

| 값 | 의미 | 화면 표시 |
| --- | --- | --- |
| `RESOLVED` | 기관코드 또는 검증된 매칭으로 agency 연결 완료 | `demandAgency.name`, `demandAgency.region.name` |
| `UNRESOLVED` | 기관코드가 없거나 agency를 아직 찾지 못함 | 원문 `demand_agency_name`, 지역은 `null` 또는 `지역 확인 중` |
| `NEEDS_REVIEW` | 이름 기반 후보가 있으나 자동 확정이 위험함 | 원문 기관명 표시, 지역 미확정 |

데이터가 아직 쌓이지 않은 지금은 기존 `ordering_region_id`, `ordering_region_name` 중심 구조를 정리하고 위 구조로 가는 편이 낫다. 발주지역은 `bid_notices`가 직접 들고 있기보다 `demandAgency.region`에서 파생한다.

## 7. 지역 용어

지역은 반드시 나누어야 한다. 입찰공고에서 “지역”이라는 말은 하나의 의미가 아니다. 같은 화면에서 보이는 지역이라도 어떤 것은 발주처 소재지이고, 어떤 것은 실제 공사 현장이고, 어떤 것은 해당 지역 업체가 입찰에 참여할 수 있는지를 뜻한다.

서비스에서 특히 구분해야 하는 지역은 다음 세 가지다.

| 용어 | 한 문장 정의 | 1차 필터 여부 |
| --- | --- | --- |
| 발주지역 | 수요기관 또는 발주처가 속한 지역 | 기본 필터 아님 |
| 참가가능지역 | 해당 지역 소재 업체가 입찰에 참여 가능한 지역 | 기본 지역 필터 |
| 지역제한 | 지역 조건이 걸린 공고인지 나타내는 여부값 | 보조 필터 |

1차 목록 화면에서 사용자가 `지역=대전`을 선택할 때의 기본 의미는 `대전 소재 업체가 참가 가능한 공고`다. 즉 기본 지역 필터는 `발주지역`이 아니라 `참가가능지역`이다.

## 7.1 발주지역

### 실제 의미

발주지역은 발주처 또는 수요기관이 속한 지역이다. 여기서 발주처는 화면에서 사용자가 이해하는 업무 용어이고, 실제 데이터 모델에서는 보통 수요기관(`dminstt`)을 우선 기준으로 삼는다.

목록 화면의 `발주처/지역`에 표시되는 지역에 가깝다.

예를 들어 수요기관이 `대전보건대학교`이고 주소가 대전이면, 발주지역은 `대전`이다. 하지만 이 말은 대전 업체만 입찰할 수 있다는 뜻이 아니다. 발주지역은 기관 소재지이고, 참가 가능 여부는 별도 참가가능지역 조건으로 판단한다.

### 서비스 용어

`발주지역`

### API 파라미터

`orderingRegionIds`

이 파라미터는 고급 필터 또는 발주처 소재지 검색용이다. 1차 기본 지역 필터에는 `participationRegionIds`를 사용한다.

### 현재 DB

```sql
ordering_region_id BIGINT,
ordering_region_name VARCHAR(100),
CONSTRAINT fk_bid_notices_ordering_region FOREIGN KEY (ordering_region_id) REFERENCES regions(id)
```

### 추천 DB

기관 테이블을 분리하면 발주지역은 `bid_notices`가 직접 들고 있지 않아도 된다.

```text
bid_notice.demandAgency.region
```

즉 목록 화면의 `발주처/지역`은 다음처럼 조합한다.

```text
발주처 = demandAgency.name
지역 = demandAgency.region.name
```

공고기관 지역이 필요하면 `orderAgency.region`을 별도로 사용한다.

추천 기관 스키마는 다음 방향이다.

```sql
CREATE TABLE agencies (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(50),
    name VARCHAR(200) NOT NULL,
    address VARCHAR(500),
    region_id BIGINT,
    source VARCHAR(50) NOT NULL,
    last_synced_at TIMESTAMPTZ
);
```

`agencies.code`에는 나라장터 기관코드가 들어간다. 다만 나라장터 문서에서 `dminsttCd`, `ntceInsttCd`는 응답에 있을 수 있지만 모든 공고에서 항상 보장되는 필드는 아니다. 기관코드가 없으면 코드를 기준으로 자동 매핑할 수 없으므로 원문 기관명을 보존하고 미해결 상태로 남겨야 한다.

### 현재 문제

현재 `NaraBidNoticeDto`에는 발주지역 코드/명이 직접 매핑되어 있지 않다. `BidNoticeSyncService`도 `orderingRegionName`을 정확히 채우지 못하고 있다.

현재 코드:

```kotlin
orderingRegionName = if (dto.rgnDutyJntcontrctYn != null) "기타(API 추가조회 필요)" else null
```

이 값은 실제 지역명이 아니라 임시값에 가깝다.

또한 기관코드가 없거나 사용자정보 서비스에서 기관을 찾지 못한 경우 다음처럼 관리한다.

| 상태 | 의미 | 화면 표시 |
| --- | --- | --- |
| `RESOLVED` | 기관코드 또는 검증된 매핑으로 agency를 확정함 | 기관명과 지역 표시 |
| `UNRESOLVED` | 기관코드가 없거나 아직 매핑하지 못함 | 원문 기관명 표시, 지역은 숨김 또는 `지역 확인 중` |
| `NEEDS_REVIEW` | 이름 기반 후보는 있지만 자동 확정이 위험함 | 원문 기관명 표시, 관리자 검토 대상 |

### 가능한 보강 출처

공식 공공데이터포털에는 별도 서비스인 `조달청_나라장터 사용자정보 서비스`가 있다.

이 서비스는 나라장터에 등록된 조달업체와 수요기관 정보를 제공하며, 수요기관정보에는 수요기관코드, 소관구분, 주소, 최상위기관코드, 최상위기관명 등이 포함된다고 설명되어 있다.

따라서 발주지역은 입찰공고 목록 API 하나만으로 해결하기보다 다음 흐름으로 보강하는 것이 가장 현실적이다.

1. 입찰공고에서 수요기관코드 `dminsttCd`를 확보한다.
2. `agencies.code`로 먼저 조회한다.
3. 없으면 나라장터 사용자정보 서비스의 수요기관정보를 조회한다.
4. 사용자정보 서비스에서 받은 주소를 파싱하거나 행정구역 코드와 매핑한다.
5. `agencies.region_id`를 채운다.
6. 공고에는 `demand_agency_id`를 연결한다.

추가 후보로는 `조달청_나라장터 조달요청서비스`가 있다. 이 서비스는 조달요청번호, 계약체결형태명, 대표납품장소, 발주기관 내역 정보를 제공한다고 설명되어 있다. 다만 모든 입찰 또는 계약 건에 조달요청 정보가 반드시 존재하는 것은 아니므로, 발주지역의 주 출처로 삼기보다는 보조 출처로 보는 것이 안전하다.

### 추천

발주지역 필터는 `agencies` 분리와 사용자정보 서비스 연동까지 포함해 보강한다. 단, 화면 표시용 지역은 `bid_notices.ordering_region_name`에 복사하기보다 `demandAgency.region`에서 파생하는 것을 우선한다.

정리하면 발주지역은 “어디 기관이 낸 공고인가”를 설명하는 값이고, “내 지역 업체가 참여 가능한가”를 판단하는 값은 아니다.

## 7.2 참가가능지역

### 실제 의미

입찰에 참여할 수 있는 업체 소재지 제한이다.

예를 들어 `대전광역시`가 참가가능지역이면, 대전 소재 업체만 또는 대전 업체가 참여 가능한 공고라는 의미가 된다.

서비스에서 사용자가 일반적으로 기대하는 `지역 필터`는 이 값이다. 공고가 서울 기관에서 나왔더라도 참가가능지역이 전국이면 서울 업체만 가능한 공고가 아니다. 반대로 공고기관이 서울이 아니어도 참가가능지역에 대전이 있으면 대전 업체가 참여 가능한 공고로 검색되어야 한다.

### 서비스 용어

`참가가능지역`

### API 파라미터

`participationRegionIds`

1차 목록 API에서 기본 지역 필터는 이 파라미터로 통일한다.

### 나라장터 출처

현재 코드 기준으로는 참가가능지역 API에서 가져온다.

```text
getBidPblancListInfoPrtcptPsblRgn
```

현재 DTO:

```kotlin
data class NaraBidRegionDto(
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val prtcptPsblRgnNm: String?,
    val prtcptPsblRgnCd: String?,
)
```

| 서비스 용어 | 나라장터 필드 | DB |
| --- | --- | --- |
| 참가가능지역명 | `prtcptPsblRgnNm` | `regions.name` |
| 참가가능지역코드 | `prtcptPsblRgnCd` | `regions.code` |
| 제한그룹번호 | 공식 명세의 제한그룹번호 | 자격조건 그룹 또는 raw payload |
| 제한순번 | 공식 명세의 제한순번 | 자격조건 항목 또는 raw payload |

### 현재 DB

```sql
CREATE TABLE regions (
    id BIGSERIAL PRIMARY KEY,
    parent_id BIGINT,
    code VARCHAR(20) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    depth INTEGER NOT NULL
);

CREATE TABLE bid_notice_participation_regions (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    region_id BIGINT NOT NULL
);
```

### 도메인 판단

사용자가 화면에서 `지역=대전`을 선택할 때 가장 자연스러운 의미는 “대전 업체가 참가 가능한 공고”다.

따라서 기본 지역 필터는 `참가가능지역` 기준으로 확정한다. 발주지역은 별도 필터나 고급 필터로 분리한다.

`bid_notice_participation_regions`는 검색용 색인이다. 이 테이블은 “공고 100은 서울 필터에 걸린다”를 빠르게 찾기 위한 구조이지, 모든 참가자격 조건의 원본 의미를 완벽히 표현하는 테이블은 아니다.

예를 들어 원본 조건이 다음과 같다고 하자.

| 조건그룹 | 업종 | 지역 |
| --- | --- | --- |
| A | 전기공사업 | 서울 |
| B | 정보통신공사업 | 경기 |

검색용 테이블은 다음처럼 저장한다.

| 테이블 | 저장 내용 |
| --- | --- |
| `bid_notice_industries` | 공고 100은 전기공사업, 정보통신공사업 필터에 걸림 |
| `bid_notice_participation_regions` | 공고 100은 서울, 경기 필터에 걸림 |

이 구조만 보면 `전기공사업`이 `서울`과 묶였는지, `경기`와 묶였는지는 알 수 없다. 그 조합 의미는 4층 자격조건 요약 테이블에서 보존한다. 3층 검색용 색인은 빠른 필터와 회사 프로필 매칭을 위해 유지한다.

## 7.3 지역업체만

### 실제 의미

지역 제한이 걸린 공고만 볼 것인지 나타낸다.

이 값은 발주처가 특정 지역이라는 뜻이 아니다. 특정 지역 소재 업체만 참여 가능한지, 또는 지역 제한 조건이 있는지를 뜻한다.

### 서비스 용어

`지역제한`

### API 파라미터

`localRestricted`

### 나라장터 출처

현재 DTO 필드:

```kotlin
@JsonProperty("bidPrtcptLmtYn")
val bidPrtcptLmtYn: String?
```

현재 매핑:

```kotlin
isLocalRestricted = "Y" == dto.bidPrtcptLmtYn
```

### 현재 DB

```sql
is_local_restricted BOOLEAN NOT NULL DEFAULT FALSE
```

### 주의

`bidPrtcptLmtYn`은 이름상 “입찰참가제한여부”에 가까워 보인다. 반드시 지역 제한만 의미하는지, 다른 참가 제한까지 포괄하는지 공식 응답 필드 설명을 더 확인해야 한다.

따라서 `localRestricted=true`는 1차에서 보조 필터로만 다룬다. 실제 화면의 기본 지역 검색은 `participationRegionIds`로 처리한다.

## 8. 업종/면허 용어

## 8.1 업종

### 실제 의미

입찰 참가에 필요한 업종, 면허, 공종 조건이다.

화면에서는 `업종`이라고 표시하지만, 실제로는 “참가 자격 업종/면허”에 가깝다.

예:

- 토목
- 건축
- 금속창호
- 정보통신공사업
- 전기공사업

### 서비스 용어

`업종`

### API 파라미터

`industryIds`

### 현재 DB

```sql
CREATE TABLE industries (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(50) NOT NULL,
    parent_id BIGINT
);

CREATE TABLE bid_notice_industries (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    industry_id BIGINT NOT NULL,
    is_main BOOLEAN NOT NULL DEFAULT FALSE
);
```

`industries`는 업종 마스터 테이블이다. `전기공사업`, `정보통신공사업`, `소방시설공사업` 같은 업종/면허 이름을 한 번만 관리한다.

`bid_notice_industries`는 입찰공고-업종 검색용 연결 테이블이다. 공고 하나에 여러 업종이 붙을 수 있으므로 `bid_notices`에 문자열 배열처럼 넣지 않고 연결 테이블로 분리한다.

예를 들어 공고 100이 전기공사업과 정보통신공사업을 요구하면 다음처럼 저장한다.

| 테이블 | 예시 row | 사람이 읽으면 |
| --- | --- | --- |
| `industries` | `1, 전기공사업` | 업종 마스터에 전기공사업이 있음 |
| `industries` | `2, 정보통신공사업` | 업종 마스터에 정보통신공사업이 있음 |
| `bid_notice_industries` | `100, 1` | 공고 100은 전기공사업 필터에 걸림 |
| `bid_notice_industries` | `100, 2` | 공고 100은 정보통신공사업 필터에 걸림 |

### 현재 문제

공식 서비스 설명에는 면허제한정보가 제공된다고 되어 있지만, 현재 코드에는 면허제한정보 전용 DTO나 클라이언트 메서드가 없다.

즉 DB 테이블은 준비되어 있지만, 실제 나라장터에서 업종/면허 데이터를 가져와 `bid_notice_industries`에 적재하는 흐름은 아직 부족하다.

나라장터 면허제한정보 operation은 입찰공고번호, 입찰공고차수, 제한그룹번호, 제한순번, 면허제한명, 허용업종목록, 등록일시를 제공한다. 따라서 업종 필터를 실제 서비스 품질로 제공하려면 목록 API만으로 끝낼 수 없고, 면허제한정보를 별도 수집해야 한다.

### 추천

API 계약은 `industryIds` 기반으로 설계한다.

```http
GET /api/v1/bid-notices?industryIds=1,2,3
```

1차 구현에서 업종 데이터 적재가 부족하면 두 단계로 나눈다.

1. 목록 API는 `industryIds` 파라미터 구조를 갖춘다.
2. 나라장터 면허제한정보 수집과 업종 매핑은 별도 구현 단위로 보강한다.

현재 합의는 1차 필터에 업종을 포함하되, 면허제한정보 수집까지 함께 보강하는 것이다. 업종 필터가 화면에서 중요하기 때문이다.

다만 `bid_notice_industries`는 참가자격 전체 모델이 아니다. 이 테이블은 다음 두 기능을 위한 검색용 색인이다.

1. 사용자가 `업종=전기공사업`으로 목록을 필터링한다.
2. `내 업종/지역 기준 참가 가능 후보` 기능에서 회사 보유 업종과 공고 요구 업종을 비교한다.

## 8.2 주 업종과 부 업종

### 주 업종

공고에서 가장 핵심이 되는 업종이다.

현재 DB는 `bid_notice_industries.is_main`으로 표현할 수 있다.

### 부 업종

주 업종 외에 함께 요구되거나 표시되는 업종이다.

화면에서는 필터 선택값이 `전문 외 2건`처럼 요약될 수 있다.

### 목록 표시 추천

목록에서는 모든 업종을 길게 보여주기보다 다음 방식이 좋다.

```text
토목 / 건축 / 금속창호
```

업종이 많으면:

```text
토목 외 2개
```

## 9. 공동도급

### 실제 의미

여러 업체가 하나의 입찰에 함께 참여하는 방식이다.

예를 들어 지역 업체와 외부 업체가 공동으로 참여하거나, 특정 공고에서 공동수급을 의무로 요구할 수 있다.

공동도급은 자격 제한의 일부다. 다만 1차의 `내 업종/지역 기준 참가 가능 후보` 판정에는 포함하지 않는다. 회사가 실제로 공동수급을 구성할 수 있는지, 어떤 업체와 함께 들어갈 수 있는지까지 판단하려면 회사 전략과 파트너 정보가 필요하기 때문이다.

### 서비스 용어

`공동도급`

### API 파라미터

`jointVenture`

### 화면 선택지

| 화면 용어 | 추천 API 값 | 의미 |
| --- | --- | --- |
| 전체 | `ALL` | 공동도급 조건을 필터링하지 않음 |
| 의무 | `MANDATORY` | 공동도급이 의무인 공고 |
| 가능 | `ALLOWED` | 공동도급 참여가 가능한 공고 |

1차 필터에서 공동도급을 바로 노출할지는 후순위로 둔다. API로 확인 가능한 값은 저장하지만, 사용자의 `참가 가능 후보` 판정에는 업종과 참가가능지역만 사용한다.

### 나라장터 출처

현재 DTO 필드:

```kotlin
@JsonProperty("rgnDutyJntcontrctYn")
val rgnDutyJntcontrctYn: String?

@JsonProperty("cmmnSpldmdMethdCd")
val cmmnSpldmdMethdCd: String?
```

현재 매핑:

```kotlin
isJointVentureMandatory = "Y" == dto.rgnDutyJntcontrctYn
```

공식 문서 기준으로 공동도급과 관련해 확인할 수 있는 정보는 다음과 같다.

| 정보 | 의미 | 저장 판단 |
| --- | --- | --- |
| 공동수급방식코드/명 | 공동이행, 분담이행, 혼합, 공동수급불허 등 | 구조화 저장 가능 |
| 공동수급협정서 접수방식 | 전자, 수기, 없음, 공고서참고 등 | 구조화 저장 가능 |
| 공동수급협정 마감일시 | 공동수급협정서를 제출해야 하는 마감 | 구조화 저장 가능 |
| 지역의무공동도급 여부 | 지역 업체와 공동으로 참여해야 하는지 | 구조화 저장 가능 |
| 공동도급의무지역명1/2/3 | 의무 공동도급 대상 지역 | 구조화 저장 가능 |
| 지역의무공동도급비율 | 지역 업체 참여 하한 비율 | 구조화 저장 가능 |

### 현재 DB

```sql
is_joint_venture_mandatory BOOLEAN NOT NULL DEFAULT FALSE,
joint_venture_method VARCHAR(50)
```

### 추가 검토

`rgnDutyJntcontrctYn`은 이름상 “지역의무공동도급여부”에 가깝다. 전체 공동도급 가능 여부와는 다를 수 있다.

따라서 최종적으로는 다음처럼 분리될 수 있다.

| 필드 | 의미 |
| --- | --- |
| `is_joint_venture_mandatory` | 공동도급 의무 여부 |
| `is_regional_joint_venture_mandatory` | 지역의무공동도급 여부 |
| `joint_venture_method` | 공동수급 방식 코드/명 |

1차에서는 현재 필드 기준으로 `MANDATORY`만 정확히 필터링하고, `ALLOWED`는 공식 필드 확인 후 확정하는 것이 안전하다.

용어도 분리해서 사용한다.

| 용어 | 의미 |
| --- | --- |
| 공동수급방식 | 공동이행, 분담이행, 혼합, 불허 같은 참여 방식 |
| 지역의무공동도급 | 특정 지역 업체와 함께 참여해야 하는 조건 |
| 공동수급협정 마감 | 공동수급을 하려면 협정서를 제출해야 하는 시각 |

이 세 가지는 모두 공동도급 주변 정보지만 같은 의미가 아니다.

## 10. 기간 필터

기간 필터는 날짜 기준을 먼저 선택하고, 시작일과 종료일을 지정하는 구조다.

화면에는 `입찰일`, `참가마감`, `투찰마감`이 있다.

## 10.1 입찰시작일

### 실제 의미

입찰을 시작할 수 있는 시각이다.

### 서비스 용어

`입찰시작일`

### 추천 API 값

`dateType=BID_START`

### 나라장터 출처

```kotlin
@JsonProperty("bidBeginDt")
val bidBeginDt: String?
```

### 현재 DB

```sql
bid_begin_date TIMESTAMPTZ
```

## 10.2 투찰마감

### 실제 의미

입찰서 제출 마감 시각이다.

목록 화면에서 빨간색으로 강조되는 핵심 날짜에 해당한다.

### 서비스 용어

`투찰마감`

### 추천 API 값

`dateType=BID_END`

### 나라장터 출처

```kotlin
@JsonProperty("bidClseDt")
val bidClseDt: String?
```

### 현재 DB

```sql
bid_end_date TIMESTAMPTZ
```

### 현재 인덱스

```sql
CREATE INDEX idx_bid_notices_bid_end_date ON bid_notices(bid_end_date);
```

### 추천

1차 목록 기본 정렬은 `bidEndDate ASC`가 좋다. 사용자는 마감이 가까운 공고를 먼저 봐야 하기 때문이다.

## 10.3 개찰일

### 실제 의미

제출된 입찰을 개봉하는 시각이다.

### 서비스 용어

`개찰일`

### 추천 API 값

`dateType=OPEN`

### 나라장터 출처

```kotlin
@JsonProperty("opengDt")
val opengDt: String?
```

### 현재 DB

```sql
open_date TIMESTAMPTZ
```

## 10.4 참가마감

### 실제 의미

입찰 참가 신청 또는 참가 등록의 마감 시각이다.

### 서비스 용어

`참가마감`

### 추천 API 값

`dateType=PARTICIPATION_END`

### 현재 상태

기획 화면에는 `참가마감`이 있지만, 현재 DTO와 `bid_notices` 테이블에는 명확히 대응되는 필드가 없다.

### 추천 추가 스키마

```sql
ALTER TABLE bid_notices
    ADD COLUMN participation_end_date TIMESTAMPTZ;
```

### 설계 판단

공식 응답 필드에서 참가등록마감에 해당하는 값을 확인한 뒤 추가해야 한다. 확인 전에는 `참가마감` 필터를 API 계약에 포함하되, 1차 구현에서 지원 여부를 명확히 표시하는 것이 좋다.

## 11. 금액 필터

금액 필터는 기준 금액 종류를 선택하고, 최소/최대 금액을 지정하는 구조다.

## 11.1 기초금액

### 실제 의미

예정가격 산정의 기준이 되는 금액이다.

입찰에서 복수예비가격, 예정가격, 낙찰하한율 계산과 연결되는 핵심 금액이다.

### 서비스 용어

`기초금액`

### 추천 API 값

`amountType=BASE_PRICE`

### 나라장터 출처

기초금액 API:

```text
getBidPblancListInfoCnstwkBsisAmount
```

현재 DTO:

```kotlin
@JsonProperty("bsisAmt")
val bsisAmt: Long?
```

### 현재 DB

```sql
base_price BIGINT
```

## 11.2 추정가격

### 실제 의미

공사 또는 사업의 추정 가격이다.

부가세 포함/제외 여부 등 회계 기준은 공고별로 확인이 필요하지만, 목록 필터에서는 공고 규모를 판단하는 값으로 사용한다.

### 서비스 용어

`추정가격`

### 추천 API 값

`amountType=ESTIMATED_PRICE`

### 나라장터 출처

```kotlin
@JsonProperty("presmptPrce")
val presmptPrce: Long?
```

### 현재 DB

```sql
estimated_price BIGINT
```

## 11.2.1 회사 희망 금액대와 추천 소비 계약

회사가 마이페이지와 최초 등록에서 선택하는 희망 입찰공고 금액대는 법적 입찰 가능 금액이나 시공능력평가액이 아니다. 추천 후보를 만들 때 회사가 우선 검토하려는 공고 규모를 표현하는 선언적 선호다.

후속 추천은 나라장터 목록의 `presmptPrce`를 정규화한 `bid_notices.estimated_price`만 비교 원천으로 사용한다. `base_price`나 `budget_amount`로 값을 대체하지 않는다.

| 회사 선호 enum | 최소 포함 | 최대 미포함 |
| --- | ---: | ---: |
| `BELOW_100_MILLION` | 없음 | 100,000,000 |
| `FROM_100_MILLION_TO_500_MILLION` | 100,000,000 | 500,000,000 |
| `FROM_500_MILLION_TO_1_BILLION` | 500,000,000 | 1,000,000,000 |
| `FROM_1_BILLION_TO_5_BILLION` | 1,000,000,000 | 5,000,000,000 |
| `AT_LEAST_5_BILLION` | 5,000,000,000 | 없음 |
| `ANY` | 금액 비교 비활성화 | 금액 비교 비활성화 |

추천 소비 규칙:

- 특정 구간은 `estimated_price IS NOT NULL AND estimated_price > 0`인 공고만 비교한다.
- 구간 최소값은 포함하고 최대값은 포함하지 않는다.
- `estimated_price IS NULL OR estimated_price <= 0`은 `UNKNOWN`이며 특정 구간에 일치시키지 않는다.
- `ANY`는 금액 비교를 비활성화하므로 `UNKNOWN` 공고도 금액 조건을 통과한다.
- 회사의 선호 컬럼 `NULL`은 rollout 이전 또는 아직 선택하지 않은 `UNCONFIGURED`다. 명시적 `ANY`로 치환하지 않는다.
- 기초금액은 추정가격과 의미와 공개 시점이 다르므로 fallback으로 사용하지 않는다.

2026-07-15 00:00부터 2026-08-13 23:59까지 등록된 공사·물품·용역 공고 35,145건을 공식 API로 실측하고 기초금액은 2026-08-21 23:59까지 관찰했다. 추정가격 사용 불가 공고는 417건(1.187%)이었고, 그중 기초금액이 있는 공고는 24건이었다. 기초금액 fallback이 추가로 구제하는 비율은 전체의 0.068%에 불과해 서로 다른 금액 의미를 섞을 근거가 되지 않는다.

## 11.3 배정예산

### 실제 의미

발주기관이 해당 공고에 배정한 예산이다.

### 서비스 용어

`배정예산`

### 나라장터 출처

```kotlin
@JsonProperty("asignBdgtAmt")
val asignBdgtAmt: Long?
```

### 현재 DB

```sql
budget_amount BIGINT
```

### 설계 판단

화면의 1차 가격 필터에는 `기초금액`, `추정가격`만 보인다. 따라서 배정예산은 목록/상세 표시용 또는 후속 필터 후보로 둔다.

## 11.4 순공사원가

### 실제 의미

공사에서 실제 공사 수행에 필요한 순수 공사 원가 성격의 금액이다.

### 서비스 용어

`순공사원가`

### 나라장터 출처

기초금액 API:

```kotlin
@JsonProperty("pureCnstwkCost")
val pureCnstwkCost: Long?
```

### 현재 DB

```sql
pure_construction_cost BIGINT
```

## 12. 계약 방식과 낙찰 방식

## 12.1 계약 방식

### 실제 의미

입찰 경쟁 방식 또는 계약 체결 방식이다.

예:

- 일반경쟁
- 제한경쟁
- 지명경쟁
- 수의계약

### 서비스 용어

`계약방식`

### 나라장터 출처

```kotlin
@JsonProperty("cntrctCnclsMthdNm")
val cntrctCnclsMthdNm: String?
```

### 현재 DB

```sql
contract_method VARCHAR(30)
```

현재 enum:

```kotlin
enum class ContractMethod {
    GENERAL,
    LIMITED,
    NOMINATION,
    PRIVATE,
}
```

### 현재 문제

현재 `BidNoticeSyncService`는 `cntrctCnclsMthdNm`을 `ContractMethod`로 매핑하지 않는다.

### 추천

목록 태그의 `수의`, `제한`은 계약 방식에서 계산하는 것이 자연스럽다.

## 12.2 낙찰 방식

### 실제 의미

낙찰자를 결정하는 방식이다.

예:

- 적격심사
- 제한최저가
- 협상에 의한 계약

### 서비스 용어

`낙찰방식`

### 나라장터 출처

현재 DTO에는 명확한 낙찰 방식 필드가 없다. 현재 DB는 문자열 필드만 있다.

### 현재 DB

```sql
successful_bid_method VARCHAR(100)
```

### 추천

상세 화면에는 유용하지만, 1차 목록 필터에서는 제외한다.

## 13. 입찰 방식과 표시 태그

## 13.1 입찰 방식

### 실제 의미

입찰을 어떤 방식으로 진행하는지 나타낸다.

예:

- 전자입찰
- 직찰
- 우편입찰

### 나라장터 출처

```kotlin
@JsonProperty("bidMethdNm")
val bidMethdNm: String?
```

### 현재 DB

```sql
bid_method VARCHAR(50)
```

### 표시 태그

`bid_method`가 직찰 계열이면 목록 태그 `직찰`을 만들 수 있다.

## 13.2 현장설명

### 실제 의미

입찰 전 현장설명 참석이 필요한지 여부다.

화면 태그의 `현필`에 해당할 가능성이 높다.

### 나라장터 출처

```kotlin
@JsonProperty("ntceDscrptYn")
val ntceDscrptYn: String?
```

### 현재 DB

```sql
is_site_explanation_required BOOLEAN NOT NULL DEFAULT FALSE
```

### 현재 문제

현재 DTO에는 필드가 있지만, `BidNoticeSyncService`에서 DB로 매핑하지 않는다.

### 추천

상세와 목록 태그에 중요하므로 매핑 보강이 필요하다.

## 14. 참가 자격 제한

참가 자격 제한은 “이 공고에 누가 참여할 수 있는가”를 결정하는 조건이다. 목록의 일반 검색 조건과 구분해야 한다.

예를 들어 `마감일`, `예산`, `계약방법`은 공고 속성 또는 검색 조건이다. 반면 `전기공사업 면허 필요`, `서울 업체만 가능`, `PQ 심사 대상`, `최근 5년 실적 필요`는 참가 자격 제한이다.

1차 구현에서는 자격 제한 전체를 완전 자동 판정하지 않는다. API로 구조화되어 내려오는 값만 저장하고, 사용자에게는 `내 업종/지역 기준 참가 가능 후보` 수준으로 제공한다.

## 14.1 자격 제한 종류와 API 적용 가능성

| 자격 제한 | API 적용 수준 | 대표 출처/필드 | 1차 처리 |
| --- | --- | --- | --- |
| 업종/면허 제한 | API로 구조화 가능 | 면허제한정보 API, 면허제한명, 허용업종목록 | 포함 |
| 참가가능지역 제한 | API로 구조화 가능 | 참가가능지역정보 API, 참가가능지역명/코드 | 포함 |
| 공동수급 제한 | API로 구조화 가능 | 공동수급방식, 지역의무공동도급, 협정 마감 | 저장은 포함, 참가 가능 후보 판정에서는 제외 |
| 실적 제한 | 일부 가능 | `arsltCmptYn`, 실적신청서 접수방법/일시 | 여부 저장, 상세 조건 제외 |
| 시공능력 제한 | 일부 가능 | 시공능력평가금액목록 | 원본 보존, 파싱은 후순위 |
| PQ 심사 | API로 구조화 가능 | `pqEvalYn`, PQ 신청서 접수방법/일시 | 포함 |
| 적격심사 | 일부 가능 | `sucsfbidMthdNm` | 요약 저장, 세부 기준 제외 |
| 기업유형 제한 | 원문/첨부파일 필요 | 중소기업, 여성기업, 장애인기업 등 | 제외 |
| 현장설명 참가 조건 | 일부 가능 | `ntceDscrptYn`, 설명회 일시/장소 | 설명회 정보 저장, 필수 참석 판단은 후순위 |
| 기타 특수 조건 | 원문/첨부파일 필요 | 발주처별 참가자격 문장 | 제외 |

`API로 구조화 가능`은 나라장터 응답 필드만으로 비교적 안정적으로 저장할 수 있다는 뜻이다. `일부 가능`은 여부나 요약값은 저장할 수 있지만 세부 조건을 완전히 이해하려면 원문이 필요하다는 뜻이다. `원문/첨부파일 필요`는 API 필드만으로 자동 판정하면 위험하다는 뜻이다.

## 14.2 1차 참가 가능 후보 기준

1차의 `내가 참가 가능한 공고만 보기`는 정확한 법적 참가 가능 판정이 아니다. 회사 프로필과 공고의 검색용 색인을 비교해서 만드는 후보 필터다.

정의:

```text
내 업종/지역 기준 참가 가능 후보 =
    내 회사 보유 업종과 공고의 업종 제한이 하나 이상 겹치고
    내 회사 소재 지역과 공고의 참가가능지역이 하나 이상 겹치는 공고
```

예시 회사:

| 회사 | 소재 지역 | 보유 업종 |
| --- | --- | --- |
| 상훈전기 | 서울 | 전기공사업 |

예시 공고:

| 공고 | 요구 업종 | 참가가능지역 | 1차 후보 여부 |
| --- | --- | --- | --- |
| 공고 100 | 전기공사업 | 서울 | 후보 |
| 공고 101 | 정보통신공사업 | 서울 | 제외 |
| 공고 102 | 전기공사업 | 경기 | 제외 |

1차에서 제외하는 조건은 다음과 같다.

| 제외 항목 | 제외 이유 |
| --- | --- |
| PQ 세부 조건 | 회사의 PQ 심사 가능 상태와 세부 기준이 필요 |
| 실적 상세 조건 | 회사 실적 데이터와 원문 조건 해석이 필요 |
| 시공능력 제한 | 회사 시공능력평가액 데이터가 필요 |
| 공동수급 전략 | 공동수급 파트너와 구성 전략이 필요 |
| 현장설명 참석 필수 여부 | 참석 여부 또는 필수 문장 해석이 필요 |
| 기업유형 제한 | 중소기업, 여성기업 등 회사 인증 데이터와 원문 해석이 필요 |

따라서 화면 문구는 `참가 가능`처럼 단정하지 말고 `내 업종/지역 기준 가능` 또는 `참가 가능 후보`로 표현한다.

## 14.3 PQ 심사

### 실제 의미

입찰 전에 사전심사 또는 입찰참가자격 사전심사가 필요한지 여부다.

### 나라장터 출처

```kotlin
@JsonProperty("pqEvalYn")
val pqEvalYn: String?
```

### 현재 DB

```sql
is_pq_required BOOLEAN NOT NULL DEFAULT FALSE
```

### 현재 매핑

```kotlin
isPqRequired = "Y" == dto.pqEvalYn
```

## 14.4 실적 제한

### 실제 의미

참가 업체에게 과거 공사/용역 실적을 요구하는지 여부다.

### 나라장터 출처

```kotlin
@JsonProperty("arsltCmptYn")
val arsltCmptYn: String?
```

### 현재 DB

```sql
is_performance_record_required BOOLEAN NOT NULL DEFAULT FALSE
```

### 현재 문제

DTO에는 있지만 현재 매핑하지 않는다.

API로는 `실적경쟁여부`와 실적신청서 접수방법/일시 정도를 확인할 수 있다. 그러나 “최근 5년간 유사 공사 3억 이상” 같은 상세 조건은 보통 공고문 원문이나 첨부파일에 들어간다. 1차에서는 여부와 접수 정보만 구조화하고, 상세 실적 조건은 원문 보존 대상으로 둔다.

## 14.5 시공능력 제한

### 실제 의미

공사 업체의 시공능력평가금액이 일정 기준 이상이어야 하는 제한이다.

### 나라장터 출처

공식 문서에는 `시공능력평가금액목록`이 있으며, 형태는 다음처럼 제한그룹번호, 면허/지역 통합코드명, 코드, 금액이 묶여 내려온다.

```text
[제한그룹번호^면허지역통합코드명^면허지역통합코드^시공능력평가금액]
```

### 설계 판단

1차에서는 원본 JSON을 보존하고, 안정적으로 파싱 가능한 경우에만 자격조건 요약에 넣는다. 시공능력평가액을 실제 참가 가능 후보 판정에 쓰려면 회사별 시공능력평가액 데이터가 필요하므로 후순위다.

## 14.6 상세입찰 여부

### 실제 의미

상세입찰 또는 세부 입찰 조건이 존재하는지 여부로 보인다.

### 나라장터 출처

```kotlin
@JsonProperty("dtlsBidYn")
val dtlsBidYn: String?
```

### 현재 DB

```sql
is_detailed_bid BOOLEAN NOT NULL DEFAULT FALSE
```

### 현재 매핑

```kotlin
isDetailedBid = "Y" == dto.dtlsBidYn
```

## 14.7 물량내역서 또는 물량산출 관련 가능 여부

### 실제 의미

현재 필드명만으로는 정확한 업무 의미를 확정하기 어렵다.

### 나라장터 출처

```kotlin
@JsonProperty("mtltyAdvcPsblYn")
val mtltyAdvcPsblYn: String?
```

### 현재 DB

```sql
is_cross_market_allowed BOOLEAN NOT NULL DEFAULT FALSE
```

### 현재 문제

DTO 이름과 DB 이름이 의미상 정확히 대응되는지 불명확하다. 공식 필드 설명 확인 전에는 필터로 노출하지 않는 것이 안전하다.

## 14.8 자격조건 요약 저장 구조

업종과 참가가능지역은 3층 검색용 색인으로도 저장한다. 하지만 검색용 색인만으로는 원본 조건의 묶음 관계를 보존할 수 없다.

예를 들어 원본 참가 조건이 다음과 같다고 하자.

| 조건그룹 | 업종 | 지역 |
| --- | --- | --- |
| A | 전기공사업 | 서울 |
| B | 정보통신공사업 | 경기 |

검색용 색인만 보면 공고 100에 `전기공사업`, `정보통신공사업`, `서울`, `경기`가 있다는 사실만 알 수 있다. `전기공사업`이 `서울`과 묶였는지, `경기`와 묶였는지는 알 수 없다.

따라서 원본 의미를 보존하려면 다음 구조를 둔다.

### `bid_notice_qualification_groups`

입찰공고-자격조건 그룹 테이블이다. 하나의 그룹은 “이 공고에 참가할 수 있는 하나의 조건 묶음”이다.

| 컬럼 | 의미 |
| --- | --- |
| `id` | PK |
| `bid_notice_id` | 입찰공고 |
| `group_no` | 나라장터 제한그룹번호 |
| `raw_group_no` | 원본 그룹번호 문자열 |
| `source_operation` | 어떤 operation에서 온 조건인지 |

### `bid_notice_qualification_requirements`

입찰공고-자격조건 항목 테이블이다. 그룹 안의 개별 조건을 저장한다.

| 컬럼 | 의미 |
| --- | --- |
| `id` | PK |
| `group_id` | 자격조건 그룹 |
| `requirement_type` | 조건 타입 |
| `value_text` | 문자열 값 |
| `value_number` | 금액, 비율 같은 숫자 값 |
| `value_bool` | Y/N 여부 |
| `value_datetime` | 마감일시, 설명회 일시 |
| `raw_value` | 나라장터 원본 값 |
| `source_field` | 원본 필드명 |
| `payload_json` | 복잡한 원본 조각 |

`requirement_type`은 Kotlin/JPA에서는 enum으로 다루고, DB에는 문자열로 저장한다.

```kotlin
enum class QualificationRequirementType {
    INDUSTRY,
    PARTICIPATION_REGION,
    JOINT_SUPPLY_METHOD,
    REGIONAL_JOINT_SUPPLY_REQUIRED,
    REGIONAL_JOINT_SUPPLY_RATIO,
    PQ_REQUIRED,
    PERFORMANCE_COMPETITION,
    CONSTRUCTION_CAPACITY_AMOUNT,
    SITE_EXPLANATION,
    BID_PARTICIPATION_REGISTRATION_DEADLINE,
}
```

JPA 매핑은 `@Enumerated(EnumType.STRING)`을 사용한다. enum 이름은 DB 데이터가 되므로 한 번 저장한 이름을 쉽게 바꾸면 안 된다.

예시:

| group_id | requirement_type | value_text | value_bool | value_number | raw_value | source_field |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `INDUSTRY` | 전기공사업 | null | null | 전기공사업 | `lcnsLmtNm` |
| 1 | `PARTICIPATION_REGION` | 서울 | null | null | 서울특별시 | `prtcptPsblRgnNm` |
| 1 | `PQ_REQUIRED` | null | true | null | Y | `pqEvalYn` |
| 1 | `REGIONAL_JOINT_SUPPLY_RATIO` | null | null | 49 | 49 | `rgnDutyJntcontrctRt` |

1차 구현에서는 API로 확인 가능한 값까지만 단순하게 저장한다. 기업유형 제한, 실적 상세 조건, 기술/인증/특허 조건처럼 원문 해석이 필요한 값은 후순위다.

## 14.9 원본 JSON 저장 원칙

나라장터 API 응답은 원본 그대로 저장한다. 원본 저장은 서비스 조회의 중심 모델이 아니라 재처리와 검증을 위한 안전장치다.

추천 테이블:

```sql
CREATE TABLE bid_notice_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT,
    bid_ntce_no VARCHAR(100) NOT NULL,
    bid_ntce_ord VARCHAR(20) NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    payload_json JSONB NOT NULL,
    payload_hash VARCHAR(100),
    fetched_at TIMESTAMPTZ NOT NULL,
    parse_status VARCHAR(30) NOT NULL,
    schema_version VARCHAR(30)
);
```

이 테이블의 목적은 다음과 같다.

| 목적 | 설명 |
| --- | --- |
| 재처리 | 매핑 로직이 바뀌어도 API를 다시 부르지 않고 과거 데이터를 재해석 |
| 장애 추적 | 특정 시점에 나라장터가 어떤 응답을 줬는지 확인 |
| 필드 추가 | 새 필터가 필요할 때 과거 원본에서 다시 추출 |
| AI 분석 | Gemini 같은 모델로 원문/JSON을 후처리할 때 입력으로 사용 |
| 감사 가능성 | 우리가 만든 값이 어떤 원본에서 나왔는지 추적 |

모든 나라장터 필드를 컬럼으로 만들지 않는다. 지금 필요한 값만 `bid_notices`, 검색용 색인, 자격조건 요약 테이블에 정규화하고 나머지는 JSONB로 보존한다.

## 15. 첨부파일과 공고문

### 실제 의미

공고문, 시방서, 내역서, 입찰 관련 문서 등이다.

상세 화면의 `첨부파일`, `공고원문` 영역에 해당한다.

### 나라장터 출처

현재 목록 DTO에는 1번 첨부파일만 들어온다.

```kotlin
@JsonProperty("ntceSpecDocUrl1")
val ntceSpecDocUrl1: String?

@JsonProperty("ntceSpecFileNm1")
val ntceSpecFileNm1: String?
```

공식 서비스에는 e-발주 첨부파일 정보 조회 operation도 제공된다.

### 현재 DB

```sql
CREATE TABLE bid_notice_attachments (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    file_name VARCHAR(200) NOT NULL,
    file_url VARCHAR(1000) NOT NULL
);
```

### 현재 문제

현재 `BidNoticeSyncService`는 첨부파일을 별도 테이블에 적재하지 않는다.

### 추천

상세 API 1차 구현에서는 다음 중 하나를 선택해야 한다.

1. 목록 DTO의 `ntceSpecDocUrl1`, `ntceSpecFileNm1`만 저장한다.
2. 첨부파일 operation을 별도로 호출하여 `bid_notice_attachments`를 완성한다.

실제 서비스 품질을 생각하면 2번이 맞지만, 1차 범위가 커지므로 구현 slice를 분리하는 것이 좋다.

공고문과 첨부파일은 1차 자격 판정의 주 출처로 쓰지 않는다. 다만 기업유형 제한, 실적 상세 조건, 기술/인증/특허 조건처럼 API 필드만으로 확인하기 어려운 조건은 결국 공고문과 첨부파일을 봐야 한다. 따라서 첨부파일 수집은 후순위이지만 실제 서비스 품질을 위해 별도 구현 단위로 남긴다.

Gemini 같은 AI는 이 단계에서 후보 추출기로 사용할 수 있다. 단, AI 결과를 곧바로 최종 참가 가능 판정으로 쓰지 않는다.

권장 역할:

```text
AI = 원문에서 조건 후보 추출
원본 JSON/문서 = 진실의 출처
관리자 검토 = 위험 조건 확정
```

## 16. 공고 상태와 표시 태그

화면의 작은 배지는 전부 같은 성격이 아니다. DB 저장값, 원본 공고 상태, 계산값이 섞인다.

| 태그 | 추정 의미 | 추천 생성 방식 |
| --- | --- | --- |
| `관내` | 지역 제한 또는 관내 업체 제한 | 참가가능지역/지역제한 기반 계산 |
| `수의` | 수의계약 | `contractMethod=PRIVATE` |
| `제한` | 제한경쟁 또는 참가 제한 | `contractMethod=LIMITED` 또는 제한 필드 |
| `정정` | 정정 공고 | 공고 변경이력 또는 공고차수/종류 기반 |
| `직찰` | 직접 입찰 | `bidMethod` 기반 |
| `현필` | 현장설명 필수 | `isSiteExplanationRequired` |
| `만료 임박` | 마감이 가까움 | `bidEndDate`와 현재 시각 비교 |
| `공의+1` | 공동도급/공동수급 관련 추가 표시로 추정 | 추가 확인 필요 |

### 추천

DB에는 원천 사실을 저장하고, `displayTags`는 목록 응답에서 계산해서 내려준다.

예:

```json
{
  "displayTags": ["관내", "제한", "만료 임박"]
}
```

## 17. 추천 1차 필터 모델

아래 이름을 공고 목록 API의 필터 용어로 통일하는 것을 추천한다.

| 도메인 용어 | 추천 API 파라미터 | 의미 | 현재 구현 가능성 |
| --- | --- | --- | --- |
| 업무구분 | `bidType` | 공사, 용역, 물품 | 가능. 단 데이터는 공사 중심 |
| 업종 | `industryIds` | 참가 자격 업종/면허 | 1차 포함. 면허제한정보 수집 필요 |
| 참가가능지역 | `participationRegionIds` | 해당 지역 업체가 참여 가능한 공고 | 1차 기본 지역 필터 |
| 내 업종/지역 기준 가능 | `eligibleForMyCompany` | 회사 업종과 지역 기준 참가 가능 후보 | 1차 포함 후보 |
| 발주지역 | `orderingRegionIds` | 발주처 또는 수요기관 소재지 | 고급 필터 또는 후순위 |
| 지역제한 | `localRestricted` | 지역 제한 공고 여부 | 보조 필터 |
| 공동도급 | `jointVenture` | 공동도급 전체, 의무, 가능 | 저장은 가능, 1차 후보 판정에서는 제외 |
| 기간 기준 | `dateType` | 입찰시작, 투찰마감, 개찰 | 참가마감은 보강 전 제외 |
| 기간 시작 | `from` | 조회 시작일 | 가능 |
| 기간 종료 | `to` | 조회 종료일 | 가능 |
| 금액 기준 | `amountType` | 기초금액, 추정가격 | 가능. 기초금액 수집 보강 필요 |
| 최소 금액 | `minAmount` | 금액 하한 | 가능 |
| 최대 금액 | `maxAmount` | 금액 상한 | 가능 |
| 검색어 | `keyword` | 공고명, 공고번호, 기관 검색 | 가능 |

`eligibleForMyCompany=true`는 로그인 이후 회사 프로필이 있어야 정확히 동작한다. 로그인 없는 목록에서도 API 형태는 열어둘 수 있지만, 실제 적용은 회사의 `region_id`와 `company_industries`가 있는 경우에만 가능하다.

## 18. 추천 목록 API 쿼리 예시

```http
GET /api/v1/bid-notices
    ?bidType=CONSTRUCTION
    &keyword=대전
    &participationRegionIds=12
    &industryIds=3,8,21
    &eligibleForMyCompany=true
    &localRestricted=true
    &dateType=BID_END
    &from=2026-01-01
    &to=2026-02-01
    &amountType=BASE_PRICE
    &minAmount=100000000
    &maxAmount=500000000
    &page=0
    &size=20
    &sort=bidEndDate,asc
```

`jointVenture`는 API로 저장 가능한 값이지만, 1차 기본 목록 필터에서는 제외할 수 있다. 화면에서 공동도급 필터를 바로 노출하기로 결정하면 `jointVenture=MANDATORY` 같은 파라미터를 추가한다.

## 19. 추천 상세 API 응답 구성

상세 화면 기준으로 필요한 정보는 다음 그룹으로 내려주는 것이 좋다.

```json
{
  "id": 1,
  "bidNtceNo": "R25BK01252718",
  "bidNtceOrd": "000",
  "noticeName": "대전보건대학교 혁신지원사업 학과 환경개선공사",
  "bidType": "CONSTRUCTION",
  "displayTags": ["관내", "수의"],
  "amounts": {
    "budgetAmount": 10072092000,
    "estimatedPrice": 10072092000,
    "basePrice": 88100000,
    "pureConstructionCost": 75000000,
    "lowerBoundRate": 87.745
  },
  "agencies": {
    "orderAgencyName": "...",
    "demandAgencyName": "..."
  },
  "qualification": {
    "participationRegions": [],
    "industries": [],
    "eligibleByCompanyProfile": true,
    "eligibilityBasis": "INDUSTRY_AND_REGION",
    "contractMethod": "LIMITED",
    "jointVenture": "MANDATORY",
    "siteExplanationRequired": false,
    "pqRequired": false,
    "performanceRecordRequired": false,
    "qualificationRequirements": []
  },
  "schedule": {
    "bidBeginDate": "2026-01-16T14:00:00",
    "bidEndDate": "2026-01-22T17:00:00",
    "openDate": "2026-01-22T18:00:00",
    "participationEndDate": null
  },
  "attachments": []
}
```

`eligibleByCompanyProfile`은 로그인 또는 회사 선택이 있는 경우에만 내려준다. 이 값은 “내 업종/지역 기준 후보”이지, 실적, PQ, 시공능력, 기업유형까지 검증한 최종 참가 가능 판정이 아니다.

## 20. 현재 스키마에서 부족한 것

아래 항목은 화면/도메인에는 필요하지만 현재 구현이 부족하거나 의미 검증이 필요하다.

| 항목 | 현재 상태 | 추천 |
| --- | --- | --- |
| 원본 API 응답 저장 | 전용 테이블 없음 | `bid_notice_source_payloads`에 JSONB 저장 |
| 자격조건 원본 의미 보존 | 검색용 테이블만으로는 조합 의미 손실 | `bid_notice_qualification_groups`, `bid_notice_qualification_requirements` 추가 |
| 참가마감 | DB 필드 없음 | `participation_end_date` 추가 검토 |
| 업종/면허 제한 수집 | 테이블은 있으나 수집 로직 부족 | 면허제한정보 API 연동 |
| 참가가능지역 수집 | DTO/테이블은 있으나 sync 흐름 확인 필요 | 공고별 region 적재 구현 |
| 발주지역 | `orderingRegionName` 임시값 | 정확한 API 필드 확인 후 매핑 |
| 첨부파일 | 테이블은 있으나 sync 부족 | 첨부파일 operation 연동 |
| 계약방식 | enum/DB는 있으나 매핑 부족 | `cntrctCnclsMthdNm` 매핑 |
| 현장설명 필수 | DTO/DB는 있으나 매핑 부족 | `ntceDscrptYn` 매핑 |
| 실적 제한 | DTO/DB는 있으나 매핑 부족 | `arsltCmptYn` 매핑 |
| 정정 공고 | 상태 모델 부족 | 변경이력 API 또는 공고종류 필드 검토 |
| 기업유형/실적 상세/특수 조건 | API 필드만으로 자동 판정 어려움 | 원문/첨부파일 저장 후 AI 또는 관리자 검토로 후순위 처리 |

## 21. 아직 확정해야 할 질문

### 결정됨. 지역 필터의 기본 의미

사용자가 `지역=대전`을 선택했을 때의 기본 의미는 `대전 소재 업체가 참가 가능한 공고`로 확정한다.

API 파라미터는 `participationRegionIds`를 사용한다.

발주처가 대전에 있는 공고는 `발주지역`이라는 별도 의미로 분리한다.

### 결정됨. 업종 필터 출시 범위

업종 필터는 1차 필터에 포함한다. 다만 목록 API 하나만으로는 업종/면허 데이터를 완성할 수 없으므로 면허제한정보 API 수집을 함께 보강한다.

`bid_notice_industries`는 업종 필터와 회사 업종 매칭을 위한 검색용 색인이다. 원본 조건의 그룹 의미는 자격조건 요약 테이블에서 보존한다.

### 결정됨. 내가 참가 가능한 공고만 보기

1차에서는 `내 업종/지역 기준 참가 가능 후보`로 정의한다.

```text
내 회사 업종과 공고 업종이 겹침
AND
내 회사 지역과 공고 참가가능지역이 겹침
```

이 판정에는 PQ, 실적 상세, 시공능력, 공동수급, 현장설명 참석 필수, 기업유형 제한을 포함하지 않는다.

### 질문 1. 화면의 `입찰일`

화면의 `입찰일`이 다음 중 무엇인지 확정해야 한다.

- 입찰 시작일: `bidBeginDate`
- 개찰일: `openDate`

추천안은 화면 용어를 `입찰시작` 또는 `개찰일`로 더 명확히 바꾸는 것이다.

### 질문 2. 1차 API에서 참가마감 필터 지원 여부

현재 DB에 참가마감 필드가 없으므로 다음 중 선택해야 한다.

1. 1차 API에서 `PARTICIPATION_END`를 제외한다.
2. 스키마와 수집 필드를 보강한 뒤 포함한다.
