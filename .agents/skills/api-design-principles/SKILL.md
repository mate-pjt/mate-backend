---
name: api-design-principles
description: Use when designing or reviewing a Mate backend REST API (Spring Kotlin) - endpoint path, request/response DTO, status code, error code, pagination, idempotency, and the Swagger json update.
---

# API 설계 원칙 (Mate backend)

코드를 쓰기 전에 API 계약(요청·응답·오류)을 먼저 정한다. 이름과 경계 규칙의 원본은 `.agents/rules/06_api_naming.md`와 `.agents/rules/03_layer_rules.md`다. 이 파일은 그 규칙을 API 설계 순서로 묶는다.

## 순서

1. 사용자 화면·유스케이스와 코드에 이미 있는 도메인 용어에서 시작한다. 같은 일을 하는 API가 이미 있는지 먼저 찾는다.
2. 아래 "Mate 기준"으로 경로·method·상태 코드를 정한다. 세부는 `references/rest-best-practices.md`.
3. "출력 모양"을 채운다. 칸을 채울 수 없으면 아직 설계가 끝나지 않은 것이다.
4. 정상 경로와 함께 실패 경우(입력 오류, 권한, 없음, 상태 충돌)를 오류 코드로 적는다.

## Mate 기준

- 경로: 사용자 API는 `/api/v1/...`, 관리자 API는 `/api/v1/admin/...`, 내부 API는 `/internal/v1/...`. 자원은 복수형 명사, kebab-case, 동사 없음. path 변수는 `{bidNoticeId}`처럼 대상이 드러나게 쓴다.
- 계층: 입력 adapter(`adapter/input/web/**Controller`)는 input port(`application/port/input/**UseCase`)만 부른다. 조회·핵심 분기는 application service가 맡는다. 계층 방향은 `ArchitectureTest`가 검사한다.
- DTO: HTTP 입력·출력은 `...Request`·`...Response`이고 adapter의 `request/`·`response/`에 둔다. application 결과(`...Result`·`...ReadModel`)를 `toResponse()`로 바꾼다. domain 모델이나 jOOQ record를 그대로 내보내지 않는다.
- 응답: 모든 응답은 `CommonResponse<T>`(`isSuccess`, `data`, `code`, `message`, `traceId`, 필요할 때 `retryAfterSeconds`)로 감싼다.
- 상태 코드: 성공은 대부분 `200`(`ResponseEntity.ok`)이다. 본문이 없으면 `204`, 비동기로 받아 두면 `202`, 같은 영역이 이미 `201`을 쓰면 따른다.
- 오류: `MateException(<ErrorCode>)`로 던진다. 공통 뜻(입력 오류, 없음)은 `GlobalErrorCode`(`INVALID_INPUT_VALUE`, `RESOURCE_NOT_FOUND` 등)를, 도메인 고유 뜻은 도메인별 `*ErrorCode` enum(`httpStatus`, `code`, `message`)에 코드를 더해 쓴다. 입력 형식 오류는 `400`, 인증 `401`, 권한 `403`, 없음 `404`, 상태 충돌 `409`가 기본이다. 새 코드는 같은 enum의 번호 규칙을 따른다.
- 목록: pagination(`page`는 0부터, `size`는 기본값과 `@Max` 최대값), 정렬 기준, 최대 size를 명시한다. 응답 모양은 같은 영역의 기존 page 응답을 따른다(예: `content`, `page`, `size`, `totalElements`, `totalPages`). 한 번에 다 주는 목록이면 그렇다고 적는다.
- 중복 요청: 다시 보낼 수 있는 쓰기 API는 request key(`Idempotency-Key` 헤더 또는 `requestKey` 필드)와 같은 key 재요청의 응답 의미를 정한다.
- 인증·권한·개인 데이터가 걸리면 `.agents/skills/security-auditor`로 점검한다.

## 출력 모양

API를 설계하면 아래를 채운다.

| 칸 | 내용 |
| --- | --- |
| method·URI | 예: `GET /api/v1/bid-notices/{bidNoticeId}/correction-rounds` |
| 요청 | path·query 변수와 검증(`@Min`·`@Max` 등), 요청 DTO 필드 |
| 응답 | 응답 DTO 필드와 의미, 목록이면 정렬·pagination |
| 성공 상태 | `200`·`201`·`202`·`204` 중 하나 |
| 오류 코드 | 경우마다 `*ErrorCode` 이름·HTTP 상태 |
| use case | input port 인터페이스와 메서드 시그니처 |
| Swagger | 고칠 파일(`app.json` 또는 `admin.json`)과 경로 |

## Swagger

API를 바꾸면 같은 PR에서 `mate-api/src/main/resources/swagger-readonly/app.json`(관리자 API는 `admin.json`)을 고친다. 바뀐 API의 문서 화면 캡처는 `.agents/docs/evidence.md`를 따른다.
