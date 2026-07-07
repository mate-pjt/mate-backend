---
name: mate-conventions-check
description: Java 소스 코드를 작성하거나 수정할 때 Mate 프로젝트 헌법 준수 여부를 검증한다. Entity, Service, Controller, DTO, Repository 관련 코드 변경 시 사용하라.
---

# Mate 헌법 자가 검증 (Conventions Check)

## Use this skill when
- Entity, Service, Controller, Repository, DTO 클래스를 새로 생성하거나 수정할 때
- `*.java` 파일을 수정한 뒤 커밋 전 자가 점검할 때
- 유저가 "헌법이다", "검사해라", "룰대로 됐는가" 등의 키워드를 사용할 때

## Do not use this skill when
- 설정 파일(`.yml`, `.properties`), 빌드 스크립트(`build.gradle.kts`) 등 비-Java 파일만 수정할 때
- 테스트 코드만 수정할 때 (테스트에는 헌법 제약이 완화됨)

## Instructions

### Step 0: 헌법 규칙 리마인드 (필수)
코드 검증 전에 반드시 `.agents/bin/refresh-rules`를 실행하여 헌법 핵심 규칙을 다시 읽는다.

### 코드 작성 완료 후 아래 체크리스트를 순서대로 확인한다

#### Entity 체크 (해당 시)
- [ ] `@Setter`, `@Data`, `@AllArgsConstructor` 어노테이션 없는가?
- [ ] `@NoArgsConstructor(access = AccessLevel.PROTECTED)` 있는가?
- [ ] `BaseEntity`를 상속하는가?
- [ ] `@ManyToOne(fetch = FetchType.LAZY)` 단방향만 사용했는가?
- [ ] `@OneToMany`를 사용하지 않았는가?
- [ ] 상태 변경은 의미 있는 비즈니스 메서드(동사)로 하는가? (setter 대신)
- [ ] `@Builder`가 private 생성자에 달려있는가?

#### Service 체크 (해당 시)
- [ ] 클래스 레벨에 `@Transactional(readOnly = true)` 있는가?
- [ ] 쓰기(CUD) 메서드에만 `@Transactional` 오버라이드했는가?
- [ ] 트랜잭션 안에서 외부 API(RestClient 등)를 호출하지 않았는가?
- [ ] 예외를 `catch`로 삼키지 않았는가?
- [ ] `HttpServletRequest`를 직접 접근하지 않았는가?

#### Controller 체크 (해당 시)
- [ ] 모든 반환값이 `CommonResponse<T>`로 래핑되었는가?
- [ ] 비즈니스 로직(if문, DB 조회 등)이 없고 Service 호출만 하는가?
- [ ] API 경로가 `/api/v1/` 접두사로 시작하는가?
- [ ] 경로 변수가 `{domainId}` 형태인가? (`{id}` 단독 사용 금지)

#### 공통 체크
- [ ] 모든 예외가 `MateException` + `ErrorCode`로 던져지는가?
- [ ] `synchronized` / `ThreadLocal`을 사용하지 않았는가?
- [ ] `LocalDateTime.now()` 대신 `Clock`을 주입받아 사용했는가?
- [ ] 로그에 민감 정보(비밀번호, 토큰)가 포함되지 않았는가?
- [ ] `findAll()` 무제한 호출이 없는가?

### 위반 발견 시
1. 위반 항목을 유저에게 명확히 알린다
2. 수정 코드를 제안한다
3. 유저 승인 후 수정한다

## Gotchas
- `@Transactional`은 public 메서드에만 동작한다. private 메서드에 달아도 무시됨
- `@Retryable`도 AOP 기반이므로 같은 클래스 내부 호출 시 동작하지 않음
- Java Record는 `@Setter`가 애초에 불가능하므로 DTO에 Record 사용 시 이 항목은 자동 통과
