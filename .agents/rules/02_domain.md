# Domain And Data Models

## 도메인 모델

- Kotlin class, data class, value object, enum을 역할에 맞게 사용한다.
- 생성 시 유효해야 하는 값은 생성자 또는 factory에서 검증한다.
- 상태 변경에는 `markProcessed`, `cancel`, `changeName`처럼 의미가 드러나는 메서드를 사용한다.
- 불변 값은 `val`을 기본으로 하고, 상태 전이가 필요한 값만 제한적으로 `var`를 사용한다.
- enum과 value object는 재사용과 탐색이 쉬운 독립 타입으로 둔다.
- 도메인 모델을 DB row 모양이나 jOOQ Record 모양에 억지로 맞추지 않는다.

## ID와 객체 참조

- aggregate 내부에서 객체 관계가 실제 규칙에 필요하면 객체 참조를 사용할 수 있다.
- 저장·조회 경계의 command/result에는 필요한 ID를 명시적으로 사용한다.
- 단순 관계 row를 나타내는 모델은 객체 전체보다 `parentId`, `regionId`처럼 식별자가 더 명확할 수 있다.
- 어떤 표현을 쓰든 DB foreign key와 도메인 불변식은 별도로 검증한다.

## 경계 모델

- HTTP request/response는 Kotlin `data class`를 기본으로 한다.
- 입력 검증은 Jakarta Validation과 애플리케이션 규칙을 구분한다.
- application command/result/read model은 특정 transport나 jOOQ에 의존하지 않는다.
- `Map<String, Any>`로 계약을 대신하지 않는다.
- API 응답에서 도메인 객체나 jOOQ Record를 직접 노출하지 않는다.

## 변환

- 단순한 1:1 변환은 가까운 factory나 mapper에 둘 수 있다.
- 외부 필드 해석, 여러 조회 조합, 정책 판단이 포함되면 application mapper/service 책임으로 둔다.
- 변환 과정에서 원문 값과 정규화 값을 구분해 보존해야 하는지 확인한다.
