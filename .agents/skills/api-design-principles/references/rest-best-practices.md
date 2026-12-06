# REST 세부 기준 (Mate backend)

`SKILL.md`의 "Mate 기준"을 정할 때 필요한 세부만 둔다. 같은 영역에 이미 있는 API 모양이 이 문서보다 우선한다.

## 자원 이름

```text
# 좋음: 복수형 명사, kebab-case
GET  /api/v1/bid-notices
GET  /api/v1/bid-notices/{bidNoticeId}
GET  /api/v1/bid-notices/{bidNoticeId}/correction-rounds

# 피함: 동사, 단수·복수 섞기
GET  /api/v1/getBidNotice
POST /api/v1/createCompany
```

- 상태를 바꾸는 행동은 하위 자원 명사로 쓰는 것을 먼저 고려한다(예: `POST /api/v1/company-documents/{documentId}/versions/{versionId}/upload-completions`).
- 같은 영역에 이미 동사형이 있으면 그것을 따른다(예: 관리자 소식의 `POST /api/v1/admin/news/{id}/publish`).

## 얕은 중첩

```text
# 좋음: 한 단계까지만
GET /api/v1/bid-notices/{bidNoticeId}/correction-rounds
GET /api/v1/company-documents/{documentId}/versions

# 피함: 부모를 모두 경로에 넣기
GET /api/v1/companies/{companyId}/documents/{documentId}/versions/{versionId}/ocr-attempts
```

## method별 상태 코드

```text
GET    목록·단건        → 200, 없으면 404
POST   만들기·행동      → 200(기본) 또는 201(같은 영역이 이미 쓰면), 비동기 접수는 202
PUT    전체 바꾸기      → 200, 없으면 404
PATCH  일부 바꾸기      → 200, 없으면 404, 상태가 맞지 않으면 409
DELETE 지우기           → 204 또는 200(지운 뒤 상태를 돌려줄 때), 없으면 404
```

- 입력 검증 실패는 `400`이다(`GlobalErrorCode.INVALID_INPUT_VALUE` 또는 도메인 코드).
- 현재 상태와 맞지 않는 요청(이미 처리됨, 버전 충돌)은 `409`다. 최신 상태를 함께 돌려줘야 하면 `CommonResponse.failWithData`를 쓴다.
- 너무 잦은 요청은 `429`와 `retryAfterSeconds`(`MateException(errorCode, retryAfterSeconds)`)다.

## 오류 응답

```json
{
  "isSuccess": false,
  "code": "CO001",
  "message": "회사를 찾을 수 없습니다.",
  "traceId": "..."
}
```

- `code`와 HTTP 상태는 공통 뜻이면 `GlobalErrorCode`, 도메인 고유 뜻이면 도메인 `*ErrorCode` enum이 정한다. 화면은 `code`로 분기하므로 같은 뜻에는 같은 코드를 쓴다.
- Swagger에는 오류 경우마다 응답 상태와 코드를 적는다.

## 필터·정렬·검색

```text
GET /api/v1/bid-notices?keyword=도로&statuses=...&regionCodes=...
GET /api/v1/admin/news?status=DRAFT&category=UPDATE
GET /api/v1/companies/search?query=메이트&page=0&size=20
```

- 필터 값은 enum이면 가능한 값을 Swagger에 적는다.
- 정렬은 기본 정렬 기준을 정하고 문서에 적는다(예: 최근 수정 순, 같으면 id 역순). 정렬 기준이 같은 행이 생기지 않게 마지막에 id를 둔다.

## offset pagination

```text
GET /api/v1/admin/news?page=0&size=20

@RequestParam(defaultValue = "0") @Min(0) page: Int
@RequestParam(defaultValue = "20") @Min(1) @Max(100) size: Int
```

- `page`는 0부터다. `size`는 기본값과 최대값을 둔다.
- 응답에는 목록과 함께 `page`, `size`, 전체 건수·전체 페이지 수를 담는다. 필드 이름은 같은 영역의 기존 page 응답을 따른다.

## 일괄 작업

```text
POST /api/v1/<자원>/bulk-<행동>
{ "ids": [1, 2, 3] }          # 선택한 것만
{ "all": true }               # 조건에 맞는 전부
```

- 한 번에 받을 최대 개수를 정한다.
- 일부만 성공할 수 있으면 전체 성공·실패로 할지, 항목별 결과를 돌려줄지 먼저 정하고 Swagger에 적는다.
- 이미 처리된 항목을 다시 보내도 같은 결과가 되게 한다.

## 멱등 키

```text
POST /api/v1/company-documents
Idempotency-Key: 2f1c...-uuid

같은 key로 다시 보내면 → 처음 응답과 같은 결과
같은 key에 다른 본문이면 → 409 (*_IDEMPOTENCY_CONFLICT)
```

- 다시 보낼 수 있는 쓰기 API(파일 등록, 신청, 결제성 요청)는 `Idempotency-Key` 헤더(UUID) 또는 요청 본문의 `requestKey`를 받는다. 같은 영역의 기존 방식을 따른다.
- key를 얼마 동안 기억하는지와 같은 key 재요청의 응답을 Swagger에 적는다.
