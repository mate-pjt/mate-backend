# Layer Responsibilities

## 입력 Adapter

- HTTP request, scheduler trigger, event payload를 입력 port가 이해하는 값으로 변환한다.
- 인증 주체, validation 오류, HTTP status와 응답 포맷을 처리한다.
- DB 조회와 핵심 비즈니스 분기는 input port와 application service로 위임한다.
- HTTP 응답은 프로젝트의 `CommonResponse<T>` 계약을 따른다.

## Application Service

- 하나의 use case 흐름과 트랜잭션 경계를 소유한다.
- domain 규칙과 output port를 조합한다.
- DB 트랜잭션은 짧은 원자적 읽기·쓰기 구간을 포함하고 외부 API, 긴 파싱, 대량 계산은 그 밖에서 실행한다.
- 이벤트 발행 시 commit 전후 의미와 유실·중복 처리 방식을 명시한다.
- 여러 service를 연쇄 호출하기 전에 하나의 use case로 조합할 책임인지 검토한다.

## Port

- input port는 외부에서 실행할 수 있는 use case를 표현한다.
- output port는 application이 필요로 하는 저장, 조회, 외부 연동 능력을 표현한다.
- port 메서드는 jOOQ Record나 HTTP 라이브러리 타입 대신 command/result/read model을 사용한다.

## Persistence Adapter

- jOOQ DSL과 generated table/record 사용은 adapter/out에 둔다.
- query는 필요한 컬럼과 row만 읽고, 무제한 전체 조회를 피한다.
- 반복문 안 단건 조회가 생기면 batch/IN/join으로 줄일 수 있는지 확인한다.
- upsert와 batch 처리는 충돌 기준, 반환 건수, 부분 실패 의미를 명시한다.
- 여러 worker가 같은 row를 처리할 수 있으면 조건부 UPDATE, row lock, unique constraint 같은 DB 보장을 사용한다.

## 트랜잭션

- `@Transactional`은 실제 원자성이 필요한 application service 또는 전용 finalizer 경계에 둔다.
- 긴 작업은 트랜잭션 밖에서 준비하고, 검증과 DB 반영만 짧은 트랜잭션으로 묶는다.
- `REQUIRES_NEW`는 독립 커밋이 필요한 이유와 실패 시 의미가 분명할 때 사용한다.
- 코드 검사와 DB constraint가 같은 불변식을 표현하는지 함께 검증한다.

## 코드 표기

- 코드 안에 패키지 전체 경로를 쓰지 않고 import한다. 이름이 겹치면 import 별칭을 쓴다.
