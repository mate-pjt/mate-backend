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

### Step 0: 헌법 규칙 리마인드 (필수)
에러 복구 시작 전에 반드시 `.agents/bin/refresh-rules`를 실행하여 헌법 핵심 규칙을 다시 읽는다. 수정 과정에서 헌법을 위반하지 않도록 한다.

### 복구 절차 (Validation Loop — 최대 3회)

**1회차:**
1. 에러 메시지를 정확히 읽고 **근본 원인을 한 줄로 요약**한다
2. 수정안을 적용한다
3. `./gradlew test`로 검증한다
4. 통과하면 → 완료. 실패하면 → 2회차로

**2회차:**
1. 1회차와 **다른 접근법**으로 원인을 재분석한다
2. 수정안을 적용한다
3. `./gradlew test`로 검증한다
4. 통과하면 → 완료. 실패하면 → 3회차로

**3회차:**
1. 1~2회차 시도를 돌아보며 **근본적으로 접근이 틀렸는지** 검토한다
2. 수정안을 적용한다
3. `./gradlew test`로 검증한다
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
- `MockWebServer.getRequestCount()`는 인스턴스 생명주기 동안 누적됨 → 테스트 간 격리 필요
