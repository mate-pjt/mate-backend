# MAT-10 참가가능지역 저장/조회 모델 설계안

```yaml
active_track: MAT-10-participation-region-model
linear_issue: MAT-10
parent_issue: MAT-15
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 0. Backend 구현자가 먼저 읽을 합의 요약

이번 작업의 핵심은 "나라장터가 내려준 참가가능지역명을 우리 서비스에서 검색/추천 가능한 지역으로 연결하는 것"이다.

나라장터 참가가능지역 API는 안정적인 지역 코드를 주지 않고, `prtcptPsblRgnNm` 같은 지역명 문자열을 준다. 그래서 backend는 이 값을 바로 버리거나 현재 지역명으로 덮어쓰면 안 된다.

우리가 확정한 방향은 다음과 같다.

```text
1. 나라장터 원문 지역명은 그대로 저장한다.
2. regions에는 현재 지역뿐 아니라 과거/폐지 지역도 같이 저장한다.
3. regions.is_active는 "필터에 보여줄 현재 지역인가"를 뜻한다.
4. 공고 당시 지역명이 과거 지역이면, active=false region에 exact match될 수 있다.
5. 사용자가 현재 지역을 선택하면, 검색 시 연결된 과거 지역까지 확장한다.
```

예를 들어 과거 공고의 참가가능지역명이 `광주광역시`로 내려오면, 이 값은 `전남광주통합특별시`로 바로 바꿔 저장하지 않는다.

```text
raw_region_name = "광주광역시"
region_id      = regions("광주광역시", is_active=false)
mapping_status = MATCHED_EXACT
```

반대로 사용자가 필터에서 보는 지역은 현재 기준이다.

```text
필터 노출: 전남광주통합특별시
검색 확장: 전남광주통합특별시 + 과거 광주광역시 + 연결된 과거 전라남도 일부 지역
```

즉, 저장은 "공고 당시 원문을 정확히 보존"하고, 검색은 "현재 지역 선택을 과거 관련 지역까지 넓혀서 조회"한다.

구현자가 참고해야 할 문서:

- `mate-docs/docs/domain/participation-region.md`
- `mate-docs/docs/features/data/region-reference-pipeline.md`
- `mate-docs/outputs/region-reference/README.md`
- `mate-docs/outputs/region-reference/region_master_seed.csv`
- `mate-docs/outputs/region-reference/region_search_mapping_seed.csv`
- `mate-docs/outputs/region-reference/region_search_mapping_evidence_seed.csv`

원천 자료와 가공 산출물 관계:

```text
행정안전부/KIKmix 말소코드 포함 XLSX
+ 국가데이터처 법정동 연계정보 CSV
+ code.go.kr 법정동 변경 안내 XLSX 후보
-> mate-docs/scripts/build_region_seed_from_public_sources.py
-> region_master_seed.csv
-> region_search_mapping_seed.csv
-> region_search_mapping_evidence_seed.csv
```

구현자가 원천 근거를 확인해야 할 때 볼 파일:

- `/Users/sanghoon/Downloads/jscode20260701(말소코드포함) 2/KIKmix.20260701(말소코드포함).xlsx`
- `/Users/sanghoon/Downloads/국가데이터처_법정동 연계정보_20250602.csv`
- `/Users/sanghoon/Downloads/20260622_전남광주통합특별시 행정구역(법정동) 코드 부여 내역/★(별첨1) 행정기관(행정동) 및 관할구역(법정동) 변경 상세내역(전남광주통합특별시).xlsx`
- `mate-docs/outputs/code-go-kr-lawdong-changes/processed/code_go_kr_lawdong_change_sources.csv`
- `mate-docs/outputs/code-go-kr-lawdong-changes/processed/code_go_kr_lawdong_change_files.csv`
- `mate-docs/outputs/code-go-kr-lawdong-changes/processed/code_go_kr_lawdong_change_mapping_candidates.csv`

주의:

backend 구현은 원천 XLSX를 runtime에서 직접 읽지 않는다. backend는 migration/seed/import 단계에서 정리된 CSV 또는 DB row를 사용한다. 원천 XLSX/CSV는 "왜 이런 region과 search mapping이 생겼는지"를 확인하는 근거 자료다.

## 1. 목표

나라장터 참가가능지역 API 응답을 backend에서 저장하고, 공고 추천/조회에서 사용할 수 있는 형태로 정규화한다.

우리가 확인한 참가가능지역 API 응답은 대략 이런 모양이다.

```text
공고번호: R25BK00932003
공고차수: 000
제한순번: 1
참가가능지역명: 광주광역시
등록일시: 2025-07-01 06:23:47
업무구분명: 공사
```

중요한 점은 지역 코드가 아니라 지역명이 내려온다는 것이다.

```text
있는 값: prtcptPsblRgnNm  -> "광주광역시", "전북특별자치도 익산시"
없는 값: prtcptPsblRgnCd  -> 공식 지역 코드
```

그래서 backend는 참가가능지역 원문 지역명을 무조건 보존하고, 가능하면 내부 `regions` 마스터에 매핑한다.

## 2. 이번 Track에서 하는 것

- 행정안전부 법정동코드 기준의 `regions` seed 구조를 확정한다.
- 기존 `bid_notice_participation_regions`를 나라장터 원문 저장과 매핑 상태 추적이 가능한 구조로 보강한다.
- 참가가능지역 API 원문 payload를 저장할 source payload 모델을 추가하거나 기존 source payload 패턴에 맞춰 정의한다.
- source payload 처리 시 공고별 참가가능지역 row를 upsert한다.
- 수집 결과가 0건인 공고는 `bid_notice_enrichment_statuses`에 `PARTICIPATION_REGION / NO_ROWS`로 확정할 수 있게 한다.
- 조회 모델에서 참가가능지역 목록과 "지역 제한 없음" 상태를 구분할 수 있게 한다.

## 3. 이번 Track에서 하지 않는 것

- Airflow DAG 구현은 하지 않는다. pipelines MAT-11에서 진행한다.
- 행정안전부 법정동코드 API 직접 호출 스크립트는 backend runtime에 넣지 않는다.
- 관리자 화면/API는 만들지 않는다.
- 읍면동/리 단위 추천은 하지 않는다.
- 지역 매핑 실패 건을 운영자가 수정하는 기능은 만들지 않는다.
- "내 회사 기준 참가 가능 공고만 보기" 최종 추천 API는 이번 track에서 완성하지 않는다.

## 4. 도메인 결정

### 4.1 참가가능지역은 발주지역과 다르다

발주지역은 공고를 낸 기관이나 수요기관의 소재지에 가깝다.

참가가능지역은 해당 지역 업체가 이 공고에 참여할 수 있는지에 대한 조건이다.

예를 들어 서울 기관이 낸 공고라도 전국 업체가 참여할 수 있고, 지방 기관이 낸 공고라도 특정 지역 업체만 참여할 수 있다.

따라서 Mate의 1차 지역 필터는 발주지역이 아니라 참가가능지역을 기준으로 한다.

### 4.2 API 0건은 "지역 제한 없음"으로 해석한다

실제 API 확인 결과, 지역 제한이 없는 것으로 보이는 공고는 참가가능지역 API에서 row가 내려오지 않았다.

따라서 collection run의 `PARTICIPATION_REGION` operation이 정상 완료됐고, 어떤 공고에 참가가능지역 row가 하나도 없으면 backend는 이렇게 기록한다.

```text
bid_notice_enrichment_statuses
enrichment_type = PARTICIPATION_REGION
status = NO_ROWS
```

서비스 도메인에서는 이를 "지역 제한 없음"으로 보여준다.

단, 내부 용어로 `NATIONWIDE`를 쓰지 않는다. "전국 가능"이라는 표현은 사용자에게는 자연스럽지만, 원천 API가 명시적으로 "전국" row를 준 것이 아니기 때문이다.

### 4.3 원문 지역명은 항상 저장한다

지역명 매핑이 실패해도 원문은 버리면 안 된다.

예:

```text
raw_region_name = "공고서 참조"
region_id = null
mapping_status = UNMATCHED
```

이렇게 저장해야 상세 화면에서 원문을 보여줄 수 있고, 나중에 alias/관리자 보정/AI 파싱을 붙일 수 있다.

## 5. 데이터 모델

### 5.1 `regions`

현재 `regions` 테이블은 이미 있다.

```sql
regions (
    id,
    parent_id,
    code,
    name,
    depth,
    created_at,
    updated_at,
    deleted_at
)
```

이번 track에서는 이 테이블을 행정안전부 법정동코드 기준의 공식 지역 마스터로 사용한다.

중요한 결정:

`regions`는 현재 지역만 저장하는 테이블이 아니다. 나라장터 과거 공고의 원문 지역명을 안정적으로 매칭하기 위해 현재 지역과 과거/폐지 지역을 모두 저장한다.

예:

```text
전남광주통합특별시          is_active = true
전남광주통합특별시 동구     is_active = true
광주광역시                 is_active = false
광주광역시 동구             is_active = false
전라남도 광양군             is_active = false
```

`is_active`는 "현재 필터 UI에 노출할 지역인가"를 뜻한다. 공고 매핑 가능 여부가 아니다.

따라서 active=false인 과거 지역도 나라장터 원문 지역명과 exact match될 수 있다.

1차 범위:

```text
depth = 1: 시도
depth = 2: 시군구
```

읍면동/리는 저장하지 않는다.

구현 agent는 현재 `regions`에 전체 지역명 검색이 필요한지 확인한다. 필요하면 다음 중 하나를 선택한다.

추천 A:

```sql
ALTER TABLE regions ADD COLUMN full_name VARCHAR(200);
```

예:

```text
서울특별시
서울특별시 강남구
전북특별자치도 익산시
```

추천 B:

```text
full_name은 저장하지 않고 query에서 parent.name + child.name으로 조합
```

객관적으로는 A가 낫다. 참가가능지역 원문 매핑과 조회 API에서 매번 계층 조합을 하지 않아도 되고, 검색 인덱스를 잡기 쉽다.

### 5.2 지역명 보정과 검색 확장

지역명 처리는 두 종류로 나눠서 생각한다.

첫 번째는 "이 원문 지역명이 어느 region row인지 찾는 일"이다.

예:

```text
광주광역시 -> regions("광주광역시", is_active=false)
전라북도 익산시 -> regions("전라북도 익산시", is_active=false)
```

두 번째는 "사용자가 현재 지역을 선택했을 때, 과거 관련 지역 공고까지 같이 찾는 일"이다.

예:

```text
사용자 필터 선택: 전남광주통합특별시
실제 검색 대상: 전남광주통합특별시 + 광주광역시 + 연결된 과거 전라남도 일부 지역
```

이번 track에서 반드시 해야 하는 것은 첫 번째, 즉 원문 참가가능지역명을 `regions`에 매핑하는 일이다.

두 번째 검색 확장은 `mate-docs/outputs/region-reference/region_search_mapping_seed.csv`의 방향을 따른다. 실제 검색 확장 테이블/API 적용은 이번 track 범위를 넘으면 후속 issue로 나눌 수 있다.

과거 공식 지역명은 과거 region에 exact match한다. 축약명처럼 공식 전체 이름과 일치하지 않는 표현만 normalization 또는 alias로 처리한다.

예:

```text
전북 -> 전북특별자치도
강원 -> 강원특별자치도
```

`region_names`에는 공식 이름과 검토 후 승인된 별칭만 저장한다. 같은 지역의 같은 정규화 이름은 이름 유형과 관계없이 한 행만 유지한다.

```text
unique: region_id + normalized_name
```

`name_type`은 `OFFICIAL_FULL_NAME`, `OFFICIAL_NAME`, `OLD_NAME`, `ALIAS`, `ABBREVIATION`처럼 이름의 성격만 설명한다. 나라장터에서 관찰한 이름은 `region_names`에 반복해서 추가하지 않고 원문 JSON과 `bid_notice_participation_regions.raw_region_name`으로 보존한다.

matcher는 조회된 이름 행이 여러 개여도 `region_id`가 모두 같으면 한 지역으로 처리하고, 서로 다른 지역을 가리킬 때만 `NEEDS_REVIEW`로 남긴다.

### 5.3 `bid_notice_participation_regions`

현재 테이블은 너무 단순하다.

```sql
bid_notice_participation_regions (
    id,
    bid_notice_id,
    region_id NOT NULL
)
```

나라장터는 지역명만 주고, 그 지역명이 항상 매핑된다고 보장할 수 없다.

따라서 이번 track에서 다음 구조로 보강한다.

```sql
bid_notice_participation_regions (
    id,
    bid_notice_id,
    region_id NULL,
    raw_region_name,
    normalized_region_name,
    mapping_status,
    limit_sequence_no,
    source_payload_id,
    created_at,
    updated_at,
    deleted_at
)
```

컬럼 의미:

| 컬럼 | 의미 |
|---|---|
| `bid_notice_id` | 우리 DB의 공고 id |
| `region_id` | 매핑 성공 시 `regions.id`, 실패 시 `null` |
| `raw_region_name` | 나라장터 원문 참가가능지역명 |
| `normalized_region_name` | 내부 정규화 후 지역명 |
| `mapping_status` | 매핑 성공/실패 방식 |
| `limit_sequence_no` | 나라장터 `lmtSno`, 원본 row 순서 추적용 |
| `source_payload_id` | 어떤 원본 payload에서 왔는지 추적 |

`mapping_status` 후보:

```text
MATCHED_EXACT
MATCHED_BY_NORMALIZATION
MATCHED_BY_ALIAS
UNMATCHED
```

주의:

`limit_sequence_no`는 원본 순서 추적용이다. 이것만 보고 AND/OR 조건을 단정하지 않는다.

### 5.4 참가가능지역 source payload

면허제한처럼 참가가능지역도 원본 JSON을 보존한다.

추천 테이블:

```text
bid_notice_participation_region_source_payloads
```

기본 구조는 면허제한 source payload와 같은 철학을 따른다.

필수 성격:

- source
- operation
- request_key
- request_params
- payload_json
- fetched_at
- item_count
- status
- succeeded_item_count
- failed_item_count
- collection_run_id
- collection_operation
- request_scope

`request_scope`는 1차에서 `WINDOW`를 기본으로 한다. 단건 repair는 후속 issue에서 확장한다.

상태명은 source payload 표준을 따른다.

```text
RECEIVED
PROCESSED
PARTIALLY_PROCESSED
FAILED
```

## 6. 매핑 흐름

예를 들어 참가가능지역 API가 다음 값을 줬다고 하자.

```text
prtcptPsblRgnNm = "전라북도 익산시"
```

backend 처리 흐름:

```text
1. raw_region_name에 "전라북도 익산시" 저장 준비
2. region_names에서 공식 전체 이름 "전라북도 익산시" 조회
3. 과거 region인 "전라북도 익산시"에 region_id 연결
4. mapping_status = MATCHED_EXACT
5. bid_notice_participation_regions upsert
```

사용자가 현재 지역인 `전북특별자치도 익산시`를 선택했을 때 과거 `전라북도 익산시` 공고까지 보여주는 것은 승인된 검색 확장 매핑의 역할이다.

다른 예:

```text
prtcptPsblRgnNm = "광주광역시"
```

처리:

```text
1. raw_region_name = "광주광역시"
2. regions.full_name 또는 name exact match
3. region_id = 광주광역시 active=false row
4. mapping_status = MATCHED_EXACT
```

여기서 중요한 점은 `광주광역시`를 `전남광주통합특별시`로 normalization해서 저장하지 않는다는 것이다.

`광주광역시`는 공고 당시 원문 지역이므로 과거 region row에 정확히 연결한다. 나중에 사용자가 현재 지역인 `전남광주통합특별시`를 선택했을 때 과거 `광주광역시` 공고까지 보여주는 것은 별도 검색 확장 매핑의 역할이다.

매핑 실패 예:

```text
prtcptPsblRgnNm = "공고서 참조"
```

처리:

```text
raw_region_name = "공고서 참조"
normalized_region_name = null 또는 "공고서 참조"
region_id = null
mapping_status = UNMATCHED
```

## 7. Operation complete 처리

MAT-26에서 collection run과 operation complete 구조가 들어왔다.

참가가능지역도 같은 패턴을 쓴다.

```text
Airflow가 window 기준 참가가능지역 API 호출
-> backend에 참가가능지역 source payload 저장
-> backend가 payload row를 공고별 참가가능지역으로 정규화
-> Airflow가 PARTICIPATION_REGION complete 호출
-> backend가 이번 run 공고 목록과 참가가능지역 row를 비교
```

완료 시 비교:

```text
이번 run 공고 목록: A, B, C, D
참가가능지역 row가 나온 공고: A, C

A -> PARTICIPATION_REGION / HAS_ROWS
B -> PARTICIPATION_REGION / NO_ROWS
C -> PARTICIPATION_REGION / HAS_ROWS
D -> PARTICIPATION_REGION / NO_ROWS
```

`NO_ROWS`는 "원천 API에서 참가가능지역 row가 없었다"는 수집 상태다.

서비스 해석은 "지역 제한 없음"이다.

## 8. 조회 모델

공고 상세 조회에서는 다음 정보를 내려줄 수 있어야 한다.

```json
{
  "participationRegionStatus": "HAS_ROWS",
  "participationRegions": [
    {
      "rawRegionName": "전라북도 익산시",
      "normalizedRegionName": "전라북도 익산시",
      "regionId": 123,
      "regionName": "익산시",
      "fullRegionName": "전라북도 익산시",
      "mappingStatus": "MATCHED_EXACT"
    }
  ]
}
```

row가 없는 공고:

```json
{
  "participationRegionStatus": "NO_ROWS",
  "participationRegionDisplayName": "지역 제한 없음",
  "participationRegions": []
}
```

매핑 실패가 있는 공고:

```json
{
  "participationRegionStatus": "HAS_ROWS",
  "participationRegions": [
    {
      "rawRegionName": "공고서 참조",
      "regionId": null,
      "mappingStatus": "UNMATCHED"
    }
  ]
}
```

## 9. 추천/필터에서의 의미

1차 추천에서 지역 조건은 다음처럼 본다.

```text
내 회사 지역 ∩ 공고 참가가능지역 != empty
```

다만 상태별 해석이 다르다.

| 상태 | 추천 해석 |
|---|---|
| `HAS_ROWS` + 매핑된 region 있음 | 회사 지역과 교집합 비교 가능 |
| `HAS_ROWS` + 전부 `UNMATCHED` | 자동 추천 확신 낮음. 상세 원문 확인 필요 |
| `NO_ROWS` | 지역 제한 없음으로 보고 지역 조건 통과 |
| `UNKNOWN` | 아직 수집 전. 추천 확정에 쓰지 않음 |
| `FETCH_FAILED` | 수집 실패. 재수집 대상 |

## 10. 구현 slice 제안

구현 agent가 실제 slice는 다시 판단하되, review하기 좋은 순서는 다음과 같다.

### Slice 1. DB migration과 enum/model

- `regions` 보강 여부 결정 및 migration 추가
- `bid_notice_participation_regions` 보강 migration 추가
- 참가가능지역 source payload table migration 추가
- mapping status enum 추가
- jOOQ 생성물 갱신

### Slice 2. 지역 매핑 로직

- `RegionNameNormalizer`
- `RegionMatcher`
- exact / normalization / unmatched 테스트
- 강원도/강원특별자치도, 전라북도/전북특별자치도 케이스 테스트

### Slice 3. source payload 저장/처리 use case

- 참가가능지역 source payload 저장
- payload item 단위 parsing
- 공고번호/차수로 `bid_notices` 찾기
- `bid_notice_participation_regions` upsert
- 부분 실패 시 `PARTIALLY_PROCESSED`

### Slice 4. operation complete 연동

- `PARTICIPATION_REGION` operation complete 시 `HAS_ROWS`/`NO_ROWS` 확정
- 이미 `HAS_ROWS`인 공고를 `NO_ROWS`로 덮어쓰지 않도록 주의
- collection run 멱등성 유지

### Slice 5. 조회 모델 보강

- 공고 상세/목록에서 참가가능지역 display 정보 연결
- `NO_ROWS`를 "지역 제한 없음"으로 표시할 수 있는 read model 제공

## 11. 테스트 계획

### 11.1 지역 매핑 단위 테스트

- `광주광역시` -> active=false 과거 region row exact match
- `전라북도 익산시` -> active=false인 과거 `전라북도 익산시` exact match
- `강원도 춘천시` -> active=false인 과거 `강원도 춘천시` exact match
- `전북 익산시` -> 공식 전체 이름과 일치하지 않으면 `전북특별자치도 익산시`로 normalization
- `공고서 참조` -> `UNMATCHED`

### 11.2 source payload 처리 테스트

- 정상 row 2건 처리 시 `PROCESSED`
- 일부 row가 공고 매핑 실패하면 정상 row 저장 + `PARTIALLY_PROCESSED`
- 필수 원본키 누락 row는 실패 item으로 기록

### 11.3 operation complete 테스트

- run 공고 A/B/C 중 A/C만 참가가능지역 row 존재
- A/C는 `HAS_ROWS`
- B는 `NO_ROWS`
- operation complete 재호출 시 결과가 중복 생성되지 않음

### 11.4 조회 테스트

- `HAS_ROWS` 공고는 지역 목록 반환
- `NO_ROWS` 공고는 지역 제한 없음 표현 가능
- `UNMATCHED` 공고는 원문 지역명 반환

## 12. 구현 agent에게 전달할 말

이번 작업은 "지역 필터 API 하나 만들기"가 아니다.

핵심은 나라장터가 지역 코드를 주지 않는 상황에서, 원문 지역명을 잃지 않으면서 공식 지역 마스터에 최대한 매핑하는 것이다.

따라서 다음 원칙을 지킨다.

- 원문 지역명은 항상 저장한다.
- 매핑 실패를 예외로 터뜨리지 않는다.
- `region_id`는 nullable이다.
- `NO_ROWS`는 source/API 수집 상태이고, 서비스 표현은 "지역 제한 없음"이다.
- `NATIONWIDE` 같은 내부 상태명은 만들지 않는다.
- `limit_sequence_no`만 보고 AND/OR 조건을 단정하지 않는다.
- Airflow 구현은 하지 않는다. backend 계약만 만든다.
