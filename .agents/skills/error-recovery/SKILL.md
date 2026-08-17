---
name: error-recovery
description: 빌드 실패, 테스트 실패, 컴파일 에러 발생 시 체계적 복구 절차를 제공한다. 코드 수정 후 ./gradlew 실행 시 에러가 발생하면 이 스킬을 사용하라.
---

# 에러 복구 절차 (Error Recovery)

## Use this skill when
- `./gradlew build` 또는 `./gradlew test` 실행 결과 **FAILED**
- 컴파일 에러 발생 (`compileJava` 또는 `compileTestJava` 실패)
- 런타임 예외로 테스트 실패
- Spring Context 로딩 실패 (`ApplicationContextException`)

## Do not use this skill when
- 정상적으로 빌드/테스트가 통과한 경우
- 유저가 직접 에러를 분석해달라고 요청한 경우 (분석만 하고 수정은 유저 판단)

## Instructions

### Step 0: 규칙 상태 확인
활성 workflow가 `.agents/bin/refresh-rules`를 이미 실행했는지 확인한다. workflow나 session이 바뀐 경우에만 다시 실행한다.

### 복구 절차 (Validation Loop — 최대 3회)

Gradle 실패라면 회차를 소비하기 전에 다음 환경 분류를 먼저 수행한다.

1. 다른 대화창 또는 worktree에서 Gradle/Testcontainers가 실행 중인지 확인한다.
2. 검증은 `.agents/bin/gradle-safe`로 실행해 machine-wide lock을 획득한다.
3. Kotlin compile OOM이면 Gradle JVM과 Kotlin compiler daemon을 구분한다.
4. Kotlin heap 재현은 `-Pkotlin.daemon.jvmargs=-Xmx<size>`로 수행한다. `org.gradle.jvmargs`만 올린 시도는 Kotlin heap 검증으로 세지 않는다.

**1회차:**
1. 에러 메시지를 정확히 읽고 **근본 원인을 한 줄로 요약**한다
2. 수정안을 적용한다
3. `.agents/bin/gradle-safe test`로 검증한다
4. 통과하면 → 완료. 실패하면 → 2회차로

**2회차:**
1. 1회차와 **다른 접근법**으로 원인을 재분석한다
2. 수정안을 적용한다
3. `.agents/bin/gradle-safe test`로 검증한다
4. 통과하면 → 완료. 실패하면 → 3회차로

**3회차:**
1. 1~2회차 시도를 돌아보며 **근본적으로 접근이 틀렸는지** 검토한다
2. 수정안을 적용한다
3. `.agents/bin/gradle-safe test`로 검증한다
4. 통과하면 → 완료. 실패하면 → **즉시 멈추고 유저에게 보고**

### 3회 실패 시 보고 형식

```markdown
## 🚨 에러 복구 실패 — 유저 판단 필요

### 원래 목표
[무엇을 하려다가 에러가 발생했는지]

### 시도한 방법
| 회차 | 접근법 | 결과 |
|---|---|---|
| 1회 | [방법] | [왜 실패했는지] |
| 2회 | [방법] | [왜 실패했는지] |
| 3회 | [방법] | [왜 실패했는지] |

### 근본 원인 추정
[내가 생각하는 진짜 원인]

### 제안
[유저와 함께 해결해야 할 방향]
```

**절대 4회차를 시도하지 않는다.**

## Gotchas
- AOP 프록시(`@Retryable`, `@Cacheable` 등)가 적용된 빈은 리플렉션으로 필드 접근 불가 → `AopTestUtils.getTargetObject()` 또는 `@DynamicPropertySource` 사용
- `@SpringBootTest`에서 `RestClient` URL은 빈 생성 시점에 고정됨 → 테스트에서 URL을 바꾸려면 `@DynamicPropertySource`로 프로퍼티 자체를 덮어써야 함
- `MockRestServiceServer`는 `RestClient.Builder`를 가로채는 방식이라, 직접 `RestClient.builder()`로 생성한 클라이언트와 호환 안 됨 → `MockWebServer` 사용
- `Testcontainers` 사용 시 Docker Desktop이 꺼져있으면 모든 `@SpringBootTest`가 `IllegalStateException`으로 실패
- `maxParallelForks=1`은 한 Gradle JVM만 직렬화한다. 두 대화창이나 worktree의 Gradle JVM은 같은 Docker daemon에서 동시에 PostgreSQL 컨테이너를 만들 수 있으므로 `.agents/bin/gradle-safe`를 사용한다.
- Spring TestContext별 `@Bean PostgreSQLContainer`는 컨텍스트 캐시 수만큼 동시에 유지될 수 있다. 실행 중인 JVM이 있으면 해당 컨테이너를 고아 컨테이너로 오인해 삭제하지 않는다.
- `MockWebServer.getRequestCount()`는 인스턴스 생명주기 동안 누적됨 → 테스트 간 격리 필요
