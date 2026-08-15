# API And Naming

## HTTP API

- URI는 자원 중심의 복수형 명사를 사용하고 프로젝트의 `/api/v1` 또는 `/internal/v1` 경계를 따른다.
- internal API는 외부 사용자 API와 인증, 오류, idempotency 책임을 구분한다.
- request/response 필드는 도메인 의미를 드러내고 외부 원문 필드와 내부 필드는 각 경계 모델로 분리한다.
- 목록 API는 pagination, 정렬 기준, 최대 size를 명시한다.
- 중복 요청이 가능한 쓰기 API는 request key와 중복 응답 의미를 정의한다.
- 기존 HTTP status와 `CommonResponse<T>` 계약을 우선한다.

## 타입 이름

| 역할 | 기본 이름 |
|---|---|
| HTTP 입력/출력 | `...Request`, `...Response` |
| 입력 use case | `...UseCase` |
| 출력 경계 | `...Port` |
| 저장 입력 | `...Command` |
| 저장/처리 결과 | `...Result` |
| 조회 전용 결과 | `...ReadModel` |
| 외부/DB 구현 | `...Adapter` |

기존 bounded context의 이름이 더 구체적이면 기존 패턴을 따른다. `Manager`, `Helper`, `Util`처럼 책임이 불명확한 이름은 피한다.

## 식별자와 Boolean

- 식별자는 `memberId`, `jobId`, `requestKey`처럼 대상이 드러나게 한다.
- Boolean은 상태가 읽히는 `isActive`, `hasRows`, `canRetry` 형태를 사용한다.
- 약어는 외부 공식 필드나 프로젝트에서 이미 정착한 경우에만 유지한다.
