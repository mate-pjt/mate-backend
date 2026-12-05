# Backend Gradle 잠금

모든 Backend Gradle 명령은 repository root의 `.agents/bin/gradle-safe <args...>`로 실행한다. `mate-api/gradlew`를 직접 실행하지 않는다. compile과 code generation도 Flyway·jOOQ·Testcontainers를 띄울 수 있어 예외가 아니다.

## 잠금

- gradle-safe는 머신 공통 잠금 파일(`MATE_BACKEND_GRADLE_LOCK_DIR`, 기본 `/tmp/mate-backend-gradle-testcontainers.lock`)에 `flock`을 걸어 Gradle을 한 번에 하나만 실행한다. 다른 실행이 있으면 기다린다(기본 1시간, `MATE_BACKEND_GRADLE_LOCK_TIMEOUT`).
- `maxParallelForks=1`은 한 Gradle JVM 안만 직렬화한다. 다른 대화창·worktree의 Testcontainers 실행과 겹치는 문제는 이 공통 잠금이 막는다.
- 잠금은 실행하던 프로세스가 끝나거나 죽으면 운영체제가 자동으로 푼다. 잠금 파일·Gradle worker·Ryuk·PostgreSQL 컨테이너를 손으로 지우거나 종료하지 않는다.
- `flock`이 필요하다(Ubuntu 기본 포함, macOS는 `brew install flock`). 없으면 실행을 거절하며 직접 Gradle로 우회하지 않는다.

## 저메모리 모드

- 메모리가 12GB 미만인 머신(mate-dev)에서는 자동으로 켜진다: 테스트 JVM 1개, 실행 뒤 Gradle·Kotlin 데몬 정리.
- `MATE_GRADLE_LOW_MEMORY=0|1`로 강제할 수 있다. CI에는 영향이 없다.

## 개발 서버

- Admin·Frontend 개발용 장기 실행 Backend 서버는 `.agents/bin/dev-server`로 띄운다. `clean bootJar`까지만 잠금 안에서 하고, 서버는 잠금이 풀린 뒤 `java -jar`로 실행한다. 서버가 떠 있는 동안에도 다른 Backend 검증이 잠금을 잡을 수 있다.
- `gradle-safe bootRun`은 서버 수명 내내 잠금을 잡으므로 개발 서버 용도로 쓰지 않는다.

## Kotlin compile OOM 진단

- Gradle JVM과 Kotlin compiler daemon을 구분한다. Kotlin heap은 `-Pkotlin.daemon.jvmargs=-Xmx<size>`로 검증한다.
- Gradle JVM 옵션만 올린 결과를 Kotlin heap 검증으로 보고하지 않는다.
