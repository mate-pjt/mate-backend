# MAT-83 Backend 전체 테스트 인프라 성능 최적화

status: approved
readiness: ready
active_track: MAT-83-test-infrastructure-performance
linear_issue: MAT-83
repository: mate-backend
parent_issue: none
workflow: implement
phase: approved
baseline: origin/main@7de3c8c
database_migration: none

## 1. 목적

Backend inspect가 PostgreSQL container 생성, Spring Context 초기화, Flyway 전체 재적용, jOOQ 재생성, 순차 전체 테스트를 반복하면서 오래 걸리고 다른 worktree와 Docker daemon에서 경합하는 문제를 해결한다.

이번 작업은 테스트 인프라 리팩터링이다. Production 코드, 운영 DB schema, 테스트 assertion과 coverage 기준은 변경하지 않는다.

## 2. 실행 계약

- 모든 Backend Gradle 실행은 machine-wide lock을 사용하는 `.agents/bin/gradle-safe`로 직렬화한다.
- 일반 Spring 통합 테스트는 test worker JVM에서 PostgreSQL server 하나를 공유한다.
- Spring Context마다 template database에서 독립 database를 생성해 데이터와 schema를 격리한다.
- Flyway clean/migrate 자체를 검증하는 테스트는 일반 통합 테스트와 다른 공유 PostgreSQL server를 사용한다.
- migration 테스트는 요청한 과거 버전 snapshot을 자동 생성하고 테스트별로 database를 복원한다.
- 새 `*MigrationTest`와 새 migration 버전은 별도 공용 목록 수정 없이 같은 최적화 경로를 사용한다.
- 일반 테스트는 격리된 worker 2개까지만 병렬 실행하고 migration 테스트는 별도 task에서 순차 실행한다.
- 테스트 task 자체는 build cache로 건너뛰지 않으며, 결정적인 jOOQ 생성 산출물만 Gradle build cache를 사용한다.
- 테스트 삭제, skip, assertion 완화, coverage 제외, heap 상향으로 성능 목표를 맞추지 않는다.

## 3. 구현

### 3.1 일반 통합 테스트

각 일반 test worker의 `SharedPostgresTestServers.application`이 JVM 수명의 PostgreSQL 16 container를 한 번 시작한다.

1. template database에 Flyway V1-V72를 한 번 적용한다.
2. Spring Context가 시작될 때 `CREATE DATABASE ... TEMPLATE ...`로 독립 database를 만든다.
3. Context에는 해당 database의 `JdbcConnectionDetails`만 제공한다.
4. Context 종료 시 database를 강제 drop하되 공유 container는 종료하지 않는다.
5. JVM 종료 시 Testcontainers/Ryuk가 공유 container를 정리한다.

### 3.2 Migration 계약 테스트

직접 `PostgreSQLContainer`를 만들던 migration 테스트는 `SharedPostgresTestServers.migration`을 사용한다.

- application template server와 물리적으로 분리한다.
- 요청한 버전 snapshot이 없으면 가장 가까운 하위 snapshot에서 해당 버전까지 Flyway를 적용해 자동 생성한다.
- 같은 버전의 다음 테스트는 `CREATE DATABASE ... TEMPLATE ...` 복제만 수행한다.
- 버전 목록은 Flyway metadata에서 읽으므로 V73 이후에도 helper 수정이 필요 없다.
- migration 적용과 schema assertion은 유지하되 매 테스트의 `clean + V1부터 재적용`은 제거한다.
- 같은 기본 database를 순차 사용하므로 `migrationTest`는 worker 1개로 실행한다.

### 3.3 Gradle 실행 구조

- `test`: `*MigrationTest`를 제외하고 최대 worker 2개로 실행한다.
- `migrationTest`: 파일명으로 자동 분류한 migration 계약 테스트를 순차 실행한다.
- `check`: 두 test task와 테스트 인프라 convention 검사를 모두 요구한다.
- convention 검사는 테스트의 직접 `PostgreSQLContainer` 생성과 migration test의 `Flyway.clean()` 재도입을 거부한다.
- jOOQ 생성은 migration과 codegen classpath를 입력으로, 생성 소스를 출력으로 선언해 `clean` 이후에도 Gradle build cache에서 복원할 수 있게 한다.
- 일반 테스트와 migration 테스트는 실제로 매번 실행하며 test 결과를 build cache로 대체하지 않는다.

### 3.4 격리 검증

공유 server에서 생성한 두 application database가 서로 다른 JDBC URL을 사용하고, 한 database에 만든 probe table이 다른 database에 보이지 않으며, 양쪽 모두 Flyway schema history를 갖는지 검증한다.

## 4. 변경 범위

allowed_files:

- `.agents/rules/07_testing.md`
- `implementation_plan.md`
- `mate-api/build.gradle.kts`
- `mate-api/gradle.properties`
- `mate-api/src/test/java/kr/co/mate/mate_api/TestcontainersConfiguration.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/SharedPostgresTestServers.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/SharedPostgresTestServersTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/**/*MigrationTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/companydocument/CompanyDocumentReadPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/companydocument/CompanyDocumentOcrJobPersistenceAdapterTest.kt`

non_goals:

- Production 기능과 schema 변경
- 기존 테스트 assertion과 운영 코드 변경
- Spring Context 종류 축소
- Gradle 또는 Kotlin heap 상향

## 5. 측정 결과

동일한 로컬 환경에서 `.agents/bin/gradle-safe clean test`를 비교했다.

| 항목 | 변경 전 | 변경 후 |
| --- | ---: | ---: |
| 전체 시간 | 19분 04초 | 8분 51초 |
| Spring Context 시작 누적 | 362.276초 | 157.849초 |
| migration test 구간 | 약 5분 30초 | 1분 29초 |
| 일반 test + JaCoCo report 구간 | 별도 기준 없음 | 4분 39초 |
| 테스트 PostgreSQL 최대 동시 수 | 약 8개 | 일반 test worker당 1개, 최대 2개 |
| 테스트 수 | 2,991개 | 2,994개 |
| 최종 실패 | 기존 timing-sensitive 1건 | focused 전체 0건 |

최종 `clean build + JaCoCo verification`은 8분 51초에 통과했다. 최초 기준보다 10분 13초, 약 53.4% 단축됐다. 두 test task의 개별 합산 실측은 약 6분 8초이며, migration 구간은 약 72.9% 단축됐다.

## 6. 위험과 방어

risk_checks:

- 공유 server가 Context 종료 때 조기 종료되지 않는가: JVM 수명 container와 Context database 소유권을 분리한다.
- Context 사이에 데이터가 누수되는가: Context마다 별도 database를 생성하고 격리 테스트로 검증한다.
- migration 테스트가 application template을 훼손하는가: 별도 migration server를 사용한다.
- 새 migration 버전마다 helper를 수정해야 하는가: Flyway metadata와 요청 버전으로 snapshot을 자동 생성한다.
- 최적화 경로를 새 테스트가 우회하는가: `check`의 convention task가 직접 container와 반복 clean을 차단한다.
- 병렬 worker가 container를 다시 폭증시키는가: 일반 test worker를 2개로 제한하고 worker당 PostgreSQL 하나만 유지한다.
- worktree 간 Docker 경합이 다시 발생하는가: `.agents/bin/gradle-safe` machine-wide lock을 최상위 규칙으로 유지한다.
- container가 JVM 종료 후 남는가: 최종 실행 뒤 Testcontainers container가 0개인지 확인한다.

## 7. 완료 조건

done_when:

- Production 코드와 운영 schema 변경이 없다.
- 일반 통합 테스트 PostgreSQL server가 JVM당 하나로 수렴한다.
- Spring Context마다 독립 database가 제공된다.
- migration 테스트가 별도 공유 server와 자동 version snapshot으로 동작한다.
- 새 테스트와 migration이 공용 코드 수정 없이 같은 수명·snapshot 규칙을 적용받는다.
- 일반 test와 migrationTest 합계가 기존 전체 테스트 수 이상이고 모두 통과한다.
- 전체 테스트, build, JaCoCo, ktlint와 workflow 검증이 통과한다.
- 변경 전후 시간, Context 시작 시간, 최대 container 수가 기록된다.
- 최종 JVM 종료 후 테스트 container가 남지 않는다.

## 8. 검증 명령

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/workflow-self-test
bash -n .agents/bin/workflow .agents/bin/workflow-self-test .agents/bin/gradle-safe
git diff --check
.agents/bin/workflow check
```

## 9. Rollback

이 PR의 테스트 helper, Testcontainers 설정과 migration 테스트 참조 변경을 함께 revert한다. Production과 DB migration은 없으므로 운영 rollback은 필요하지 않다.

## 10. Wiki Update Check

반복 가능성이 높은 두 규칙을 `.agents/rules/07_testing.md`에 반영한다.

- 일반 통합 테스트와 migration 테스트가 사용할 공유 PostgreSQL 모델
- 모든 worktree와 대화창에서 `.agents/bin/gradle-safe`를 사용해야 하는 machine-wide 직렬화 계약
