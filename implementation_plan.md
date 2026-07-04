# 업종 필터 조회 HTTP API 설계안

status: approved
active_track: MAT-21-industry-filter-query-api
linear_issue: MAT-21
parent_issue: MAT-14
repo: mate-backend
phase: ready-for-implement

## 0. 이번 Track의 목적

이번 track의 목표는 사용자 화면의 `업종` 필터에서 사용할 backend 조회 API를 제공하는 것이다.

Figma의 공고 목록 화면에는 다음 흐름이 있다.

```text
공고 목록
-> 업종 필터 클릭
-> Mate 업종 대분류 확인
-> 대분류 안에서 업종 검색 또는 전체 업종 검색
-> 선택한 업종으로 공고 목록 필터링
```

업종은 약 2,900개 이상이므로 모든 업종을 한 번에 드롭다운으로 펼치는 방식은 적합하지 않다.

1차 UX는 다음 방식으로 간다.

```text
Mate 업종 대분류 + 업종명 검색
```

사용자는 대분류를 먼저 고른 뒤 그 안에서 검색할 수 있고, 대분류를 고르지 않은 상태에서 전체 업종을 검색할 수도 있어야 한다.

## 1. 도메인 기준

Mate에서 화면에는 `업종`이라고 표시하지만, 실제 의미는 `입찰 참가 자격 업종/면허`에 가깝다.

업종 마스터의 기준값은 나라장터 공식 업종 코드다.

```text
나라장터 필드: indstrytyCd
backend field: code
DB column: industries.code
```

이번 API는 업종 마스터를 조회하는 API다.

이번 track에서 하지 않는 것은 다음과 같다.

- 공고별 면허제한 수집
- 공고와 업종의 연결 저장
- 회사 보유 업종 저장
- 공고 목록에서 업종 필터 적용
- 관리자용 업종 수정/삭제/복구 기능
- 업종 마스터 정기 동기화

즉 이번 API는 “필터 옵션을 보여주기 위한 기준 데이터 조회”까지다.

## 2. 기존 구조에서 이어받는 것

이미 존재하는 주요 구조는 다음과 같다.

```text
industries
industry_categories
industry_category_mappings
```

`industries`는 나라장터 공식 업종 마스터다.

`industry_categories`는 Mate 화면용 업종 대분류다. 나라장터 공식 분류가 아니라 사용자가 업종을 찾기 쉽게 돕는 UX용 분류다.

`industry_category_mappings`는 업종과 Mate 대분류를 연결한다. 한 업종이 여러 대분류에 노출될 수 있으므로 다대다 매핑을 허용한다.

현재 application에는 다음 기능이 있다.

```kotlin
IndustryMasterUseCase.getIndustryByCode(code)
IndustryMasterUseCase.getCategories()
```

이번 track에서는 여기에 필터 조회용 query를 추가한다.

## 3. API 설계

### 3.1 대분류 목록 조회

```http
GET /api/v1/industries/categories
```

사용자 화면의 업종 필터에서 먼저 보여줄 대분류 목록을 반환한다.

기본 정책은 다음과 같다.

- active category만 반환한다.
- soft-deleted category는 반환하지 않는다.
- `displayMode = HIDDEN_SEARCH`는 기본 대분류 목록에서는 제외한다.
- `displayMode = VISIBLE`, `SEARCH_ONLY`는 반환한다.
- `sortOrder`, `id` 순서로 정렬한다.
- 각 대분류에는 active 업종 count를 함께 내려준다.

`SEARCH_ONLY`를 반환하는 이유는 1차 화면에서 강조 노출은 덜 하더라도, 필터 UI가 “더보기/검색 중심 카테고리”를 표현할 여지를 남기기 위해서다.

응답 예시는 다음과 같다.

```json
{
  "isSuccess": true,
  "data": {
    "categories": [
      {
        "code": "GENERAL_CONSTRUCTION",
        "name": "종합건설",
        "displayMode": "VISIBLE",
        "sortOrder": 1,
        "industryCount": 42
      },
      {
        "code": "MANUFACTURING_SUPPLY",
        "name": "제조/물품/자재",
        "displayMode": "SEARCH_ONLY",
        "sortOrder": 12,
        "industryCount": 318
      }
    ]
  }
}
```

### 3.2 업종 목록/검색 조회

```http
GET /api/v1/industries
```

query parameter는 다음과 같다.

| parameter | 필수 | 설명 |
|---|---:|---|
| `categoryCode` | no | Mate 업종 대분류 코드 |
| `keyword` | no | 업종명 검색어 |

조회 정책은 다음과 같다.

```text
categoryCode 없음 + keyword 없음 -> active 업종 전체를 조회
categoryCode 있음 + keyword 없음 -> 해당 대분류의 active 업종 조회
categoryCode 없음 + keyword 있음 -> 전체 active 업종에서 업종명 검색
categoryCode 있음 + keyword 있음 -> 해당 대분류 안에서 업종명 검색
```

화면의 `전체` 대분류는 DB category가 아니다. frontend가 `전체`를 선택했을 때는 `categoryCode`를 보내지 않고, backend는 전체 active 업종을 가나다순으로 반환한다.

반환 대상은 다음 조건을 만족해야 한다.

- `industries.deleted_at IS NULL`
- `industries.is_active = true`
- category 조건이 있으면 active mapping과 active category에 연결되어 있어야 한다.
- keyword는 trim 후 빈 문자열이면 없는 값처럼 처리한다.
- keyword 검색은 1차에서 업종명 `contains` 검색으로 충분하다.
- pagination은 두지 않는다. 업종 필터 패널은 페이지 이동보다 대분류 선택 후 가나다순 스크롤 탐색이 더 자연스럽다.

정렬은 다음 순서로 간다.

```text
industries.name ASC
industries.code ASC
```

응답 예시는 다음과 같다.

```json
{
  "isSuccess": true,
  "data": {
    "items": [
      {
        "code": "0037",
        "name": "전기공사업",
        "classificationCode": "04",
        "classificationName": "전기/통신/소방",
        "categoryCodes": ["ELECTRIC_COMM_FIRE"]
      }
    ],
    "totalCount": 1
  }
}
```

### 3.3 단건 조회는 이번 track에서 만들지 않는다

기존 application에는 `getIndustryByCode(code)`가 있지만, 사용자 화면 필터에는 당장 단건 HTTP API가 필요하지 않다.

나중에 업종 상세 화면이나 관리자 화면이 생기면 다음 API를 별도 track에서 검토한다.

```http
GET /api/v1/industries/{code}
```

## 4. Application 설계

`IndustryMasterUseCase`에 필터 조회 메서드를 추가한다.

추천 시그니처는 다음과 같다.

```kotlin
fun getFilterCategories(): IndustryCategoryListResult

fun searchIndustries(query: IndustrySearchQuery): IndustrySearchResult
```

`getCategories()`가 이미 있으므로 구현 과정에서 이름은 다음 둘 중 하나로 정리한다.

1. 기존 `getCategories()`를 유지하고 count 포함 result로 확장
2. 사용자 필터용 의미를 명확히 하기 위해 `getFilterCategories()`를 추가

추천은 2번이다.

기존 `getCategories()`는 내부 확인 또는 기존 테스트 호환을 위해 유지할 수 있다. 하지만 실제 controller는 `getFilterCategories()`를 호출한다.

`IndustrySearchQuery`는 application input query다.

```kotlin
data class IndustrySearchQuery(
    val categoryCode: String?,
    val keyword: String?,
)
```

검증 정책은 service에서 수행한다.

- `categoryCode`가 blank면 null처럼 처리
- `keyword`가 blank면 null처럼 처리

에러 코드는 기존 `IndustryErrorCode`를 확장한다.

```text
INVALID_INDUSTRY_SEARCH_CONDITION
```

categoryCode가 존재하지 않는 경우는 빈 목록을 반환한다. 사용자가 선택한 필터값이 오래되었거나, 대분류가 운영상 비활성화되었을 수 있기 때문이다.

## 5. Persistence 설계

`IndustryMasterPort`에 조회 메서드를 추가한다.

추천 시그니처는 다음과 같다.

```kotlin
fun findFilterCategories(): List<IndustryCategoryWithCountReadModel>

fun searchIndustries(query: IndustrySearchPortQuery): IndustrySearchReadModel
```

`findFilterCategories()`는 category별 active industry count를 함께 조회한다.

count 조건은 다음과 같다.

- category는 `deleted_at IS NULL`
- category display mode는 `VISIBLE`, `SEARCH_ONLY`
- mapping은 `deleted_at IS NULL`
- industry는 `deleted_at IS NULL`
- industry는 `is_active = true`

한 업종이 여러 대분류에 매핑되어 있으면 각 대분류 count에 각각 포함한다. 이것은 domain 문서의 “노출 기준 count” 정책과 일치한다.

`searchIndustries()`는 categoryCode 조건이 없을 때도 전체 active 업종 검색을 지원한다.

categoryCode가 있을 때는 다음 테이블을 join한다.

```text
industries
industry_category_mappings
industry_categories
```

다중 매핑 때문에 같은 업종이 중복될 수 있으므로, 업종 목록은 industry 기준으로 중복 제거해야 한다.

1차 구현은 다음 중 하나로 간다.

- distinct industry id 기준 조회
- group by industry fields

구현 에이전트는 jOOQ 가독성이 좋은 쪽을 선택한다.

## 6. Web DTO 설계

패키지는 기존 구조를 따른다.

```text
kr.co.mate.mate_api.adapter.input.web.industry
kr.co.mate.mate_api.adapter.input.web.industry.request
kr.co.mate.mate_api.adapter.input.web.industry.response
```

컨트롤러 이름은 다음을 추천한다.

```kotlin
IndustryQueryController
```

응답 DTO는 web layer 전용으로 둔다.

```kotlin
data class IndustryCategoryListResponse(
    val categories: List<IndustryCategoryResponse>,
)

data class IndustryCategoryResponse(
    val code: String,
    val name: String,
    val displayMode: String,
    val sortOrder: Int,
    val industryCount: Long,
)

data class IndustrySearchResponse(
    val items: List<IndustryResponse>,
    val totalCount: Int,
)

data class IndustryResponse(
    val code: String,
    val name: String,
    val classificationCode: String?,
    val classificationName: String?,
    val categoryCodes: List<String>,
)
```

Controller는 항상 `CommonResponse<T>`로 감싼다.

## 7. 작업 Slice 제안

구현 에이전트는 파일 수 기준이 아니라 논리적 slice 기준으로 나눈다.

추천 slice는 다음과 같다.

### Slice 1. Application query/result/port 확장

목표:

- 필터 대분류 조회와 업종 검색을 application 계약으로 추가한다.

주요 파일:

- `application/port/input/industry/IndustryMasterUseCase.kt`
- `application/port/input/industry/query/IndustrySearchQuery.kt`
- `application/port/input/industry/result/*`
- `application/port/out/industry/IndustryMasterPort.kt`
- `application/port/out/industry/query/*`
- `application/port/out/industry/result/*`
- `application/service/industry/IndustryMasterService.kt`

검증:

- blank keyword/categoryCode 정규화
- categoryCode 미존재 시 빈 결과

### Slice 2. jOOQ persistence query 구현

목표:

- 대분류별 count 조회
- category/keyword 조건을 조합한 업종 검색

주요 파일:

- `adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt`
- `adapter/out/persistence/industry/mapper/IndustryMasterPersistenceMapper.kt`

검증:

- active/deleted 업종 제외
- deleted mapping 제외
- hidden category 제외
- 다중 category mapping count 정책
- 전체/대분류/검색 조합별 total count

### Slice 3. HTTP API 추가

목표:

- 사용자 화면에서 호출할 공개 조회 endpoint를 제공한다.

주요 파일:

- `adapter/input/web/industry/IndustryQueryController.kt`
- `adapter/input/web/industry/request/IndustrySearchRequest.kt`
- `adapter/input/web/industry/response/*`

검증:

- `GET /api/v1/industries/categories`
- `GET /api/v1/industries`
- `GET /api/v1/industries?categoryCode=...`
- `GET /api/v1/industries?keyword=전기`
- `GET /api/v1/industries?categoryCode=...&keyword=전기`

## 8. 테스트 계획

테스트는 구현 에이전트가 직접 만들지 않고 test workflow에서 수행할 수 있다. 다만 구현 시 다음 검증 지점을 깨지 않게 구조를 잡아야 한다.

필수 테스트 후보:

- 대분류 목록은 `VISIBLE`, `SEARCH_ONLY`만 반환하고 `HIDDEN_SEARCH`, deleted category는 제외한다.
- 대분류별 count는 active industry + active mapping 기준으로 계산한다.
- 업종 검색은 category 없이 전체 active 업종에서 검색된다.
- 업종 검색은 category 안에서 검색된다.
- keyword가 blank면 검색 조건이 적용되지 않는다.
- categoryCode가 blank면 category 조건이 적용되지 않는다.
- categoryCode가 존재하지 않으면 빈 목록을 반환한다.
- soft-deleted industry는 반환하지 않는다.
- inactive industry는 반환하지 않는다.

## 9. 결정 사항

- 이번 track은 사용자 필터용 공개 조회 API다.
- 관리자 API는 만들지 않는다. 관리자 기능은 MAT-20에서 다룬다.
- 공고에 업종 필터를 적용하는 것은 만들지 않는다. 공고-업종 연결과 공고 목록 조건은 별도 track에서 다룬다.
- `HIDDEN_SEARCH` category는 대분류 목록에서 제외한다.
- 업종 검색 결과에는 active 업종만 반환한다.
- categoryCode 미존재는 에러가 아니라 빈 결과로 처리한다.
- 1차 검색은 이름 contains 검색으로 충분하다.
- 업종 검색은 pagination 없이 전체/대분류 범위의 결과를 가나다순으로 반환한다.
- 화면의 `전체` 대분류는 DB category가 아니라 `categoryCode`를 보내지 않는 방식으로 표현한다.

## 10. 구현 전 확인할 질문

현재 추천안으로는 다음을 확정한다.

1. 대분류 목록에서 `SEARCH_ONLY`도 내려준다.
2. `HIDDEN_SEARCH`는 내려주지 않는다.
3. 업종 검색은 pagination 없이 가나다순 전체 결과를 반환한다.
4. 화면의 `전체` 대분류는 frontend가 만들고, backend에는 categoryCode를 보내지 않는다.
5. categoryCode가 잘못되어도 400이 아니라 빈 결과를 반환한다.

이 다섯 가지에 동의하면 구현 에이전트는 이 설계대로 진행하면 된다.

## 11. 기능 구현 에이전트에게 전달할 말

```text
MAT-21 backend 업종 필터 조회 HTTP API를 구현해줘.

반드시 /Users/sanghoon/Desktop/shoon/project/mate/mate-backend/implementation_plan.md 를 먼저 읽고 시작해.
이번 작업은 사용자 화면의 업종 필터용 조회 API야.
관리자 기능, 공고-업종 연결, 공고 목록 필터 적용, pipelines 수집은 범위 밖이야.

구현 전에는 네가 직접 slice를 작게 나누고, 각 slice별로 어떤 파일을 왜 수정할지 먼저 보고해줘.
그리고 코드 작성은 내가 직접 칠지, 네가 완성할지 먼저 물어봐.
```
