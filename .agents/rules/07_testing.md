# 테스트 규칙

테스트는 승인된 계약과 이번 PR slice의 위험을 보호한다.

## 기대 결과

1. 승인된 도메인 규칙, ADR, API 계약, 인수 조건
2. 외부 시스템 계약, DB 제약, 보안·운영 불변식
3. 현재 production 동작
4. 기존 테스트

상위 근거의 차이는 계약 질문으로 분류한다.

## 위험에 맞는 계층

- 도메인 규칙: 경계값, 상태 전이, 불변식 단위 테스트
- 애플리케이션 서비스: 정상·실패 흐름, 의존성 호출, transaction
- jOOQ·PostgreSQL: SQL, constraint, lock, 동시성 통합 테스트
- HTTP: validation, 권한, 상태 코드, 요청·응답 계약
- 외부 client·scheduler: timeout, retry, 멱등성, 재처리, 복구
- 전체 흐름: 여러 경계가 함께 만드는 핵심 시나리오

## 실행 책임

```text
implement  coding-step focused test
test       PR-slice approved matrix
review     finding-scoped validation
inspect    Linear validation_commands와 변경 경로에 맞는 final QC
PR CI      mate-api 변경은 full Gradle QC, harness 변경은 workflow self-test와 shell QC
```

Backend Gradle command는 repository root에서 `.agents/bin/gradle-safe <tasks...>`로 실행한다. `maxParallelForks=1`은 한 Gradle JVM 내부만 직렬화하므로, 다른 대화창이나 worktree의 Testcontainers 실행과 겹치는 문제는 공통 wrapper lock으로 막는다.

장기 실행 개발 서버는 `.agents/bin/dev-server`로 시작한다. 이 실행기는 `clean bootJar`까지만 공통 Gradle lock 안에서 수행하고, 서버는 lock이 반환된 뒤 `java -jar`로 실행하므로 서버가 떠 있는 동안에도 다른 Backend 검증이 lock을 획득할 수 있다. `gradle-safe bootRun`은 서버 수명 전체에 lock을 보유하므로 개발 서버 용도로 사용하지 않는다.

Kotlin compile OOM을 진단할 때는 Gradle JVM과 Kotlin compiler daemon을 구분한다. Kotlin heap override는 `-Pkotlin.daemon.jvmargs=-Xmx<size>`로 검증하며, Gradle JVM 옵션만 올린 결과를 Kotlin heap 검증으로 보고하지 않는다.

## Testcontainers PostgreSQL 수명

- 일반 Spring 통합 테스트는 `TestcontainersConfiguration`을 사용한다. test worker JVM 안에서는 application PostgreSQL 서버 하나를 공유하되, Spring Context마다 Flyway 적용이 끝난 template에서 독립 database를 복제한다.
- migration 계약 테스트는 `SharedPostgresTestServers.migration.resetMigrationDatabase(version)`으로 시작한다. 처음 요청된 버전은 가장 가까운 하위 snapshot에서 자동 생성되고 같은 test worker JVM에서 재사용되므로, 새 migration 버전을 공용 목록에 등록하지 않는다.
- `*MigrationTest`는 Gradle의 `migrationTest` task가 자동 분류해 별도 PostgreSQL server에서 순차 실행한다. 일반 `test` task의 Spring 통합 테스트와 동시에 같은 database를 조작하지 않는다.
- 공유 container의 image, database name, username, password를 개별 테스트에서 변경하지 않는다. 필요한 데이터와 schema 변화는 각 테스트 database 안에서만 만든다.
- 새 통합 테스트를 위해 `PostgreSQLContainer`를 직접 생성하기 전에 기존 application 또는 migration 수명 모델로 표현할 수 있는지 먼저 확인한다.
- `check`는 테스트의 직접 `PostgreSQLContainer` 생성과 migration test의 `Flyway.clean()` 재도입을 거부한다. 테스트가 늘어나도 공유 수명과 snapshot 최적화가 기본 적용되어야 한다.
- 전체 suite 성능을 비교할 때는 `clean test`의 실제 경과 시간, Spring Context 시작 횟수, 동시에 실행된 test PostgreSQL container 최대 수를 함께 기록한다.

## 검증 무결성

- 테스트 이름, fixture, assertion은 조건과 기대 결과를 구체적으로 표현한다.
- 핵심 위험은 반례, 경계값, 실패 경로와 연결한다.
- 외부 재처리, 권한, 데이터 손상, 조용한 실패를 변경 범위에 맞게 확인한다.
- 커버리지는 검증 공백을 찾는 진단 신호로 사용한다.
- coverage 설정 변경은 숨겨지는 code와 근거를 review·inspect에서 확인한다.
