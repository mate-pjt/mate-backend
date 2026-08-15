# Exception And Logging

## 예외

- 사용자 입력, 도메인 규칙, 리소스 없음처럼 예상 가능한 실패는 해당 도메인의 `ErrorCode`와 `MateException`으로 표현한다.
- 파서 내부의 구조적 오류처럼 내부 계층에서 먼저 발견되는 예외는 경계에서 재시도 가능 여부와 외부 오류 계약으로 변환한다.
- 일시적 시스템 오류와 같은 입력으로 다시 해도 실패하는 영구 오류를 구분한다.
- 모든 예외 경로는 실패 응답, 재시도 상태, 영구 실패 상태 중 하나로 끝난다.
- HTTP status와 응답 메시지는 `GlobalExceptionHandler` 계약과 맞춘다.

## 로깅

- 비밀번호, 인증 토큰, API key, private payload는 읽거나 로그·오류 메시지·commit에 기록하지 않는다. Runtime은 secret store의 참조를 사용하고 로그는 안전한 식별자만 포함한다.
- 운영 로그는 검색 가능한 영문 event 이름과 안정적인 key/value 문맥을 사용한다.
- `requestKey`, job ID, collection run ID처럼 추적에 필요한 식별자와 안전한 요약을 남긴다.
- 재시도 가능한 실패와 최종 실패의 level과 메시지를 구분한다.
- stacktrace는 예외를 최종 처리하는 한 경계에서 기록한다.
- 기존 `AppLog` 패턴이 있는 영역은 그 패턴을 따른다.
