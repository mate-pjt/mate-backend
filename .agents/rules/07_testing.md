# 🧪 제14장. 테스트 규칙 — "과하다 싶을 정도로 완벽하게"

> **AI를 통해 개발하기 때문에, 테스트가 코드의 정확성을 보장하는 유일한 방어선이다.**
> **사소한 것까지 전부 테스트한다. "이건 안 해도 되지 않나?"라는 생각이 들면, 그것도 한다.**

## 14.1 테스트 계층 — 단위 + 슬라이스 + 통합 전부 작성

| 계층 | 테스트 종류 | 도구 | 필수 여부 |
|---|---|---|---|
| **Entity** | 단위 테스트 | JUnit | ✅ 필수 |
| **Service** | 단위 테스트 (Mock) | Mockito + JUnit | ✅ 필수 |
| **Repository** | 슬라이스 테스트 | `@DataJpaTest` / `@SpringBootTest` | ✅ 필수 |
| **Controller** | 슬라이스 테스트 | `@WebMvcTest` / `@SpringBootTest` + MockMvc | ✅ 필수 |
| **ConfigurationProperties** | 통합 테스트 | `@SpringBootTest` | ✅ 필수 |
| **ExceptionHandler** | 단위 + 통합 | JUnit + MockMvc | ✅ 필수 |
| **전체 Flow** | E2E 통합 테스트 | `@SpringBootTest` + TestRestTemplate | ✅ 도메인 완성 시 필수 |

## 14.2 계층별 필수 테스트 항목

### Entity 테스트
- 생성 (Builder / 정적 팩토리 메서드) 정상 작동 확인
- 비즈니스 메서드 호출 시 상태 변경 정확성 검증
- BaseEntity의 `createdAt`, `updatedAt` Auditing 작동 확인
- 필수값 누락 시 예외 발생 확인

### Service 테스트
- **Happy Path:** 모든 정상 시나리오
- **Sad Path:** 모든 예외 시나리오 (`MateException` + 올바른 `ErrorCode`)
- **Edge Case:** 경계값, null, 빈 문자열, 중복 등
- **트랜잭션:** 쓰기 메서드에 `@Transactional` 적용 확인 (리플렉션 또는 통합 테스트)
- **의존성 호출:** Mock 객체가 정확한 파라미터로 정확한 횟수만큼 호출되었는지 `verify()`

### Repository 테스트
- 커스텀 쿼리(JPQL, Native) 결과 정확성
- 페이징/정렬 동작
- 조건별 조회 (`findBy...`, `existsBy...`) 결과 정확성
- 빈 결과 / 다중 결과 케이스

### Controller 테스트
- HTTP 상태 코드 정확성 (200, 201, 204, 400, 401, 403, 404, 500)
- 요청 바디 Validation 실패 시 에러 응답 규격 검증
- 응답 JSON 구조가 `CommonResponse<T>` 스펙과 정확히 일치하는지
- 경로 변수 / 쿼리 파라미터 바인딩 정확성
- 인증/인가 적용 후: 미인증 요청 → 401, 권한 없는 요청 → 403

### 전역 인프라 테스트
- `GlobalExceptionHandler`: 각 예외 타입별 응답 코드/메시지 검증
- `ConfigurationProperties`: yml 값이 Record 필드에 정확히 바인딩되는지
- `CommonResponse`: 성공/실패 객체 생성 + JSON 직렬화 (`@JsonInclude(NON_NULL)` 등)

## 14.3 테스트 메서드 네이밍
```java
@DisplayName("이메일 중복 시 MateException(DUPLICATE_EMAIL)을 던진다")
@Test
void createMember_duplicateEmail_throwsMateException() { ... }
//   {메서드명}_{조건}_{기대결과}
```

## 14.4 테스트 작성 시 절대 규칙
- **모든 기능 코드에는 반드시 대응하는 테스트가 있어야 한다.** 테스트 없는 코드는 존재하지 않는 코드다.
- **한 테스트 메서드는 하나의 시나리오만 검증한다.** 하나의 메서드에 여러 시나리오를 합치지 않는다.
- **Assertion은 최대한 구체적으로.** `assertThat(result).isNotNull()`만으로 끝내지 말고, 내부 필드까지 전부 검증.
- **테스트 데이터 세팅(given)은 테스트 의도가 명확히 드러나게** 작성한다. 매직 넘버 금지.
- **기능 코드를 수정하면 관련 테스트도 반드시 함께 수정/추가한다.**

## 14.5 금지 사항
- **테스트 없이 기능 코드를 커밋하지 않는다.**
- **`@Disabled`로 실패하는 테스트를 묻어두지 않는다.** 고치든 삭제하든 해결한다.
- **`System.out.println`으로 검증하지 않는다.** 반드시 `assertThat` 등 assertion 사용.
- **테스트 간 순서 의존성을 만들지 않는다.** 각 테스트는 독립적으로 실행 가능해야 한다.
