# 업종 마스터 backend 설계안

status: approved
active_track: MAT-7-industry-master-backend
linear_issue: MAT-7
parent_issue: MAT-14

## 0. 목적

이번 track의 목표는 나라장터 `업종및근거법규서비스` 기준 업종 마스터를 Mate backend에서 저장하고, backend 내부 도메인에서 같은 기준으로 조회할 수 있게 만드는 것이다.

업종 마스터는 화면 선택지만을 위한 테이블이 아니다.

```text
회사 보유 업종/면허
공고 요구 업종/면허
추천 조건
```

이 세 가지가 같은 공식 업종 코드를 바라보게 만드는 기준 데이터다.

## 1. 도메인 기준

Mate에서 사용자에게는 `업종`이라고 말하지만, 도메인 의미는 `입찰 참가 자격 업종/면허`다.

업종 매칭의 기준은 이름이 아니라 나라장터 공식 업종 코드다.

```text
canonical key = 나라장터 indstrytyCd
DB column     = industries.code
```

업종명은 표시값이다. 이름은 바뀔 수 있고, 표현도 달라질 수 있으므로 추천과 연결의 1차 기준으로 삼지 않는다.

## 2. 공식 원천

1차 공식 출처는 나라장터 `업종및근거법규서비스`다.

```text
operation = getIndstrytyBaseLawrgltInfoList
```

주요 원천 필드와 Mate 의미는 다음과 같다.

| 나라장터 필드 | Mate 의미 |
|---|---|
| `indstrytyCd` | 업종 코드 |
| `indstrytyNm` | 업종명 |
| `indstrytyClsfcCd` | 나라장터 업종분류코드 |
| `indstrytyClsfcNm` | 나라장터 업종분류명 |
| `baseLawordNm` | 근거 법령명 |
| `baseLawordArtclClauseNm` | 근거 법령 조항명 |
| `baseLawordUrl` | 근거 법령 URL |
| `rltnRgltCntnts` | 관련 규정 내용 |
| `inclsnLcns` | 포함 면허 또는 관련 면허 원문 |
| `indstrytyUseYn` | 공식 사용 여부 |
| `indstrytyRgstDt` | 나라장터 기준 등록 일시 |
| `indstrytyChgDt` | 나라장터 기준 변경 일시 |

`created_at`, `updated_at`은 Mate DB row 기준 시간이다. 나라장터 등록/변경 시간과 섞지 않는다.

## 3. 분류 정책

나라장터 공식 분류와 Mate 화면용 대분류는 분리한다.

| 구분 | 의미 | 사용처 |
|---|---|---|
| 나라장터 업종분류 | 원천이 제공한 공식 분류 | 원천 추적, 감사, 디버깅 |
| Mate 업종 대분류 | 사용자가 업종을 찾기 쉽게 돕는 UX 분류 | 필터, 회사 프로필 입력 UX |

나라장터 공식 분류에는 `행정일반`, `외무`, `법무`, `통화,국채,금융`처럼 공사 추천 화면의 탐색 축으로 쓰기 어려운 값이 섞여 있다.

따라서 DB에서는 나라장터 원천 분류(`classification_code/name`)와 Mate 대분류(`industry_categories`)를 분리한다.

1차 Mate 업종 대분류는 도메인 문서의 v2 기준 15개로 시작한다.

```text
GENERAL_CONSTRUCTION
SPECIALTY_CONSTRUCTION
ELECTRIC_COMM_FIRE
MECHANICAL_FACILITY
DESIGN_SUPERVISION
ENGINEERING_TECHNICAL
ENVIRONMENT_WASTE
SAFETY_INSPECTION_DISASTER
FOREST_LANDSCAPE_HERITAGE
MAINTENANCE_OPERATION
IT_SOFTWARE
MANUFACTURING_SUPPLY
TRANSPORT_LOGISTICS
PROFESSIONAL_SERVICE
ETC
```

단, 참고 엑셀의 자동 매핑은 운영 확정값이 아니라 초안이다. 이번 track에서는 대분류 기준 데이터와 매핑 구조를 만든다. 모든 업종의 최종 수동 보정은 후속 운영/기획 판단으로 둔다.

대분류 매핑은 다중 매핑을 허용한다.

```text
industry_categories 1개 -> industries 여러 개
industries 1개 -> industry_categories 여러 개 가능
```

1차 seed에서는 업종당 하나의 category mapping만 넣는다. 하지만 DB 구조는 처음부터 다중 매핑을 허용한다.

`primary`, `secondary` 개념은 만들지 않는다. 한 업종이 여러 대분류에 매핑되면 필터에서는 두 대분류 모두에서 노출한다.

업종명 검색은 대분류와 무관하게 전체 업종을 대상으로 한다.

카테고리별 count는 고유 업종 수가 아니라 노출 기준 count로 본다. 예를 들어 한 업종이 두 대분류에 매핑되어 있으면 각 대분류 count에 각각 포함된다.

## 4. 저장 정책

`industries.code`는 unique다.

같은 업종 코드가 다시 들어오면 새 row를 만들지 않고 active row를 갱신한다.

```text
code 없음             -> insert
active 같은 code 존재 -> update
soft-deleted code 존재 -> 자동 복구하지 않음
```

`deleted_at`은 운영자가 명시적으로 숨기거나 삭제한 상태로 본다. 외부 재수집은 자동 작업이므로, soft-deleted row를 되살리면 운영자 의도를 깨뜨린다.

삭제 취소가 필요하면 후속 관리자 기능에서 명시적 restore로 처리한다.

`is_active`와 `deleted_at`은 다른 의미다.

| 필드 | 의미 |
|---|---|
| `is_active` | 나라장터 공식 사용 여부 |
| `deleted_at` | Mate 운영자 기준 soft delete |

공식 데이터에서 비활성으로 내려와도 바로 삭제하지 않는다. 과거 공고와 회사 프로필 추적을 위해 상태로 보존한다.

## 5. API 정책

이번 track에서는 HTTP API를 만들지 않는다.

Linear의 내부 확인 요구는 다음 방식으로 충족한다.

```text
application use case
-> output port
-> jOOQ persistence adapter
-> focused integration test
```

즉, backend 내부 조회 경로와 테스트로 샘플 업종 저장/조회 가능성을 검증한다.

외부/내부 HTTP 조회 API는 화면 또는 운영자 도구 요구가 확정된 뒤 별도 track에서 만든다.

## 6. 비범위

이번 track에서 하지 않는다.

- 나라장터 업종 API 호출 구현
- Airflow DAG 구현
- 공고별 면허제한 파싱
- `bid_notice_industries` 저장
- 회사 보유 업종 입력 모델
- 업종 필터 API
- 관리자 restore API
- 전체 업종의 Mate 대분류 수동 보정 확정
- 첨부파일 분석 또는 공고문 원문 분석

## 7. 스키마 방향

`industries`는 기존 단순 계층형 이름 테이블에서 나라장터 업종 마스터 테이블로 보강한다.

저장 후보는 다음과 같다.

```text
id
code
name
classification_code
classification_name
base_law_name
base_law_article
base_law_url
related_regulation
included_license_text
is_active
registered_at
changed_at
created_at
updated_at
deleted_at
```

Mate 대분류는 별도 기준 데이터로 둔다.

```text
industry_categories
id
code
name
display_mode
sort_order
is_active
created_at
updated_at
deleted_at
```

업종과 Mate 대분류의 연결은 매핑 테이블로 둔다.

```text
industry_category_mappings
id
industry_id
category_id
created_at
updated_at
deleted_at
```

`display_mode`는 1차 UX 우선순위를 표현한다.

```text
VISIBLE
SEARCH_ONLY
HIDDEN_SEARCH
```

## 8. Application 계약 방향

업종 마스터 저장은 API request DTO를 직접 받지 않는다.

외부 수집 경로가 무엇이든 application service에는 persistence 전용 command를 넘긴다.

```text
IndustryMasterUpsertCommand
IndustryMasterUpsertResult
IndustryMasterUseCase
IndustryMasterPort
```

레이어 방향은 다음을 따른다.

```text
adapter input 또는 batch caller
-> application use case
-> application output port
-> adapter out persistence
```

jOOQ generated record는 persistence adapter 밖으로 노출하지 않는다.

## 9. 테스트 기준

focused test로 다음을 고정한다.

- `industries.code` unique
- 신규 업종 insert
- 같은 code 재수신 시 active row update
- soft-deleted code 재수신 시 자동 restore 없음
- `is_active`와 `deleted_at` 의미 분리
- 나라장터 등록/변경 시간과 Mate 저장 시간 분리
- Mate 대분류 기준 데이터 조회

## 10. 완료 기준

- `industries`가 나라장터 업종 마스터 필드를 저장할 수 있다.
- `industry_categories`가 Mate 대분류 v2 기준 데이터를 저장할 수 있다.
- `industry_category_mappings`가 업종과 Mate 대분류의 다중 매핑을 표현할 수 있다.
- 업종 upsert는 `code` 기준으로 동작한다.
- soft-deleted 업종은 재수집으로 자동 복구되지 않는다.
- API 없이 application/persistence 조회 경로와 테스트로 샘플 업종 확인이 가능하다.
- jOOQ-only 정책을 지킨다.
