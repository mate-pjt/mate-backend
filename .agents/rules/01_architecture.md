# Backend Architecture

## 프로젝트 기준

| 항목 | 현재 기준 |
|---|---|
| 언어 | Kotlin 2.2, Java toolchain 21 |
| 프레임워크 | Spring Boot 4 |
| 데이터베이스 | PostgreSQL |
| SQL 접근 | jOOQ |
| 스키마 변경 | Flyway |
| 테스트 DB | Testcontainers PostgreSQL |

버전 값은 이 문서보다 `mate-api/build.gradle.kts`를 우선한다.

## 의존 방향

```text
adapter/input
  -> application/port/input
  -> application/service
  -> domain

application/service
  -> application/port/out

adapter/out
  -> application/port/out 구현
  -> jOOQ, 외부 API, 메시징 등 기술 세부사항
```

- 입력 adapter는 HTTP, scheduler, event 같은 호출 수단을 애플리케이션 입력으로 변환한다.
- application service는 use case 흐름, 트랜잭션 경계, 도메인 규칙 호출을 조합한다.
- domain은 Spring MVC, jOOQ generated table, HTTP DTO에 의존하지 않는다.
- 출력 port는 애플리케이션이 필요로 하는 기능을 표현하고 adapter/out이 구현한다.
- adapter끼리 직접 호출하지 않는다.
- 순환 의존을 이벤트로 자동 치환하지 않는다. 먼저 책임과 경계를 다시 나눈다.

## 모델 경계

- HTTP request/response는 `adapter/input` 경계 모델이다.
- command, result, read model은 application port의 계약이다.
- 도메인 객체는 비즈니스 의미와 규칙을 표현한다.
- jOOQ Record와 generated table은 persistence adapter 밖으로 노출하지 않는다.
- 조회 전용 화면은 rich domain object를 억지로 조립하지 않고 목적에 맞는 read model로 반환할 수 있다.

기존 패키지와 같은 책임이라면 기존 위치와 이름을 따른다. 고정된 하위 패키지 수를 맞추기 위해 구조를 비틀지 않는다.
