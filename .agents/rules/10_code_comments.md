# Code Comment Policy

코드 주석은 현재 코드의 책임과 도메인 의미를 설명한다. Workflow 진행 단계, 임시 계획, 후속 slice 메모는 Linear와 issue-specific plan에 기록한다.

## 기본 원칙

- 새로 만들거나 의미를 바꾼 모든 production 함수는 주석 필요 여부를 하나도 건너뛰지 않고 검토한다.
- 명시적으로 선언한 public/protected 함수와 interface 함수에는 역할과 호출 계약이 드러나는 한국어 KDoc을 남기는 원칙이 다른 생략 기준보다 우선한다. compiler-generated property accessor는 명시적 함수 대상이 아니다.
- private 함수도 boolean·nullable·enum, 범위·단위·기준 시각, 정책 판단·상태 전이, transaction·locking·retry, 자원 수명·외부 시스템 의미가 이름과 타입만으로 분명하지 않으면 한국어 KDoc 또는 가까운 이유 주석을 남긴다.
- 주석은 파일을 처음 여는 사람이 역할을 바로 이해할 수 있게 쓴다.
- 주석은 코드의 현재 책임, 사용 위치, 동작 방식, 값의 의미를 설명한다.
- 처리 과정이 복잡하거나 사용자와 논의해 정한 정책이면 "어떻게 작동하는지"도 함께 적는다.
- 주석은 정확한 class·함수 이름을 모르는 사람도 이해할 수 있도록 실제 입력, 핵심 판단, 만들어지는 결과를 평이한 한국어로 설명한다.
- `canonical`, `relation`, `projector`, `facts`처럼 저장소 내부에서만 통하는 구현 명사만 이어 붙여 책임을 설명하지 않는다. 정확한 식별자가 필요하면 먼저 뜻을 풀어 쓰고 괄호 안에 코드 이름을 덧붙인다.
- 중복 제거, 필터, 정렬, 상태 판정처럼 결과를 바꾸는 로직은 "어떤 값들을 받아 → 무엇을 기준으로 판단하거나 합쳐 → 어떤 결과를 만든다"가 드러나게 쓴다.
- private/internal helper 중 단순 getter, 한 줄 위임, 자명한 mapper는 코드 번역식 주석을 강제하지 않는다. 생략은 이름만으로 책임·부작용·실패 조건이 분명하고 self-audit에 함수별 근거를 남길 때만 허용한다.
- 값의 의미가 헷갈리는 필드에는 KDoc 또는 가까운 주석으로 설명한다.

<a id="comment-function-contract"></a>

## 함수 계약을 보여주는 KDoc

- 명시적으로 선언한 public/protected 함수와 interface 함수는 각 파라미터가 업무에서 무엇을 뜻하는지 `@param`으로 설명한다. 타입이나 변수명을 그대로 한국어로 옮기지 않고 범위·단위·기준 시각·소유자·정책 선택처럼 호출자가 알아야 할 의미를 적는다.
- public/protected extension 함수에서 receiver의 업무 의미가 비자명하면 `@receiver` 또는 KDoc 본문으로 설명한다. 명시적인 public extension mapper도 공개 경계이므로 private/internal mapper 생략 기준을 적용하지 않는다.
- 반환값이 `Unit`이 아니면 `@return`으로 결과의 업무 의미를 설명한다. nullable의 null, empty collection, `false`, 비활성 상태처럼 정상적으로 반환될 수 있는 특별한 상태는 각각 무엇을 뜻하는지 명시한다.
- 호출자가 구분하거나 처리해야 하는 주요 실패 조건은 `@throws`로 남긴다. Kotlin/Java 선언상 예외 형식이 맞지 않거나 여러 오류가 하나의 업무 오류 계약으로 묶이면 KDoc 본문에 평이한 한국어로 설명할 수 있다.
- private 함수는 모든 파라미터를 기계적으로 문서화하지 않는다. 다만 boolean의 true/false 의미, nullable의 null 의미, enum 선택이 바꾸는 정책, 숫자의 범위·단위, 기준 시각, 같은 요청 재처리의 관찰 가능한 결과, 상태 전이, transaction·locking 효과가 비자명하면 해당 계약을 KDoc 또는 가까운 이유 주석으로 설명한다.
- 명시적 public/protected/interface 경계 함수에는 위 KDoc 계약을 우선 적용한다. 다만 이미 문서화된 application-defined interface/abstract 계약을 호출자가 관찰할 수 있는 의미 변경 없이 구현하는 override는 self-audit의 함수별 근거와 함께 계약 KDoc을 반복하지 않을 수 있다.
- application-defined override에서 새 관찰 가능 의미·부작용·실패가 발견되면 구현체에 공개 계약을 따로 만들지 않고 소유 interface/abstract 계약을 갱신한다. 구현체에는 locking·SQL·external mechanism처럼 계약을 보장하는 기술 수단의 이유만 구현 KDoc 또는 가까운 이유 주석으로 남긴다.
- framework callback처럼 프로젝트가 소유한 상위 application 계약이 없는 override는 callback의 application specialization을 로컬 KDoc으로 소유할 수 있다. 이 specialization이 새 관찰 가능 의미·부작용·실패를 만들면 반드시 문서화한다.
- 단순 getter·한 줄 위임·자명한 mapper의 생략 기준은 private/internal helper에만 적용한다. 해당 함수는 self-audit에 함수별 생략 근거를 남길 수 있다. 구현문을 순서대로 번역하거나 코드와 같은 사실만 반복하는 주석은 남기지 않는다.

<a id="comment-rule-ownership"></a>

## 비즈니스·도메인 규칙과 소유 위치

- 사용자와 합의한 비즈니스 규칙과 도메인 불변식은 상태 전이, 우선순위, 같은 요청 재처리의 관찰 가능한 결과, 소유권·격리, 시간 경계, 반드시 성립해야 하는 조건뿐 아니라 비즈니스 규칙의 이유까지 드러나게 남긴다.
- 규칙은 실제로 소유하고 집행하는 계층에 한 번만 둔다. 다른 계층에서는 필요한 계약만 참조하고 같은 설명을 복사하지 않는다.
  - domain/policy: 업무 용어의 의미, 허용 상태 전이, 우선순위, 계산 규칙과 도메인 불변식
  - input port/use case/application contract: transport-independent 관찰 결과, 업무 실패 의미, 같은 요청 재처리 결과, null·empty·false 결과
  - input adapter/HTTP: request binding, HTTP validation, status, header·cache, serialization, 공개 오류의 노출·변환
  - DTO: 필드 직렬화, validation, 외부 표시 의미. use case 실패 계약을 소유하거나 복제하지 않는다.
  - application service: use case orchestration, `Clock`이 공급하는 기준 시각, transaction 순서와 그 이유. 공개 계약을 복제하지 않는다.
  - adapter/SQL: unique constraint·lock·CAS·isolation·DB constraint·외부 연동 방식처럼 상위 계약을 보장하는 기술 수단과 그 이유. 정책 결과 자체를 다시 정의하지 않는다.
- controller/exception handler는 application의 업무 실패 계약을 소유하거나 복제하지 않고, input adapter/HTTP가 소유한 HTTP 노출·변환만 문서화한다.
- 정책 수준의 idempotency는 같은 요청을 다시 처리했을 때 호출자가 관찰하는 결과를 뜻하며 input port/use case/application contract가 소유한다. unique constraint·lock·CAS 같은 저장 기술은 그 결과를 보장하는 수단이며 adapter/SQL이 소유한다.
- 규칙의 결론만 적지 않는다. 경계 시각 포함 여부, 같은 요청의 재처리 결과, 충돌 시 우선순위처럼 다음 변경에서 깨지기 쉬운 결정에는 왜 그 선택이 필요한지도 함께 적는다.
- 저장소나 프레임워크 구현이 바뀌어도 유지되는 업무 의미는 adapter에 묻지 않고 domain/policy 또는 input port/use case/application contract에 둔다. 반대로 행 잠금, 격리 수준, unique constraint처럼 구현 수단에 종속된 보장은 adapter/SQL에 둔다.

<a id="comment-flow"></a>

## 호출 흐름을 보여주는 주석

- 여러 함수와 외부 경계를 순서대로 호출하는 orchestration 함수는 핵심 단계 바로 위에 짧은 한국어 주석을 남긴다. 파일을 처음 보는 사람이 위에서 아래로 읽으며 `무엇을 확인하고 → 무엇을 만들고 → 어디에 넘기는지` 따라갈 수 있어야 한다.
- 함수 호출 자체보다 그 호출이 현재 흐름에서 만드는 도메인 결과를 설명한다. 예: `validateSuccessfulResult를 호출한다`가 아니라 `문서 종류·발급일·사업자번호를 확인해 보관 가능한 문서인지 결정한다`라고 쓴다.
- 정상 흐름의 주요 단계, 결과를 바꾸는 분기, 외부 호출 뒤 복구·재확인, transaction 안의 상태 전이처럼 이해에 필요한 위치에만 남긴다. 모든 줄이나 자명한 위임 호출에 주석을 반복하지 않는다.
- 함수 KDoc은 함수 전체의 책임을, 본문 주석은 그 안에서 이어지는 핵심 처리 순서와 해당 순서가 필요한 이유를 설명한다. 같은 문장을 중복하지 않는다.
- `managed`, `promotion`, `fenced`, `CAS` 같은 내부 구현 용어만으로 설명하지 않는다. 먼저 `영구 보관 위치`, `현재 작업의 저장 권한`, `다른 작업이 먼저 끝났는지 확인`처럼 실제 의미를 풀어 쓴다.
- coding step 이름, 구현 중 임시 판단, 과거 코드와의 차이, "이 메서드를 호출함"처럼 코드만 다시 읽는 설명은 production 주석에 남기지 않는다.

## 반드시 설명할 대상

다음에는 class/interface/file 수준 KDoc 또는 SQL 주석을 남긴다.

- request/response DTO, command, result, read model
- use case, service, port, adapter
- migration에서 새로 추가되는 주요 table/column/constraint
- 외부 시스템 필드와 내부 도메인 의미가 달라지는 값
- soft delete, 같은 요청 재처리 정책, unique constraint, bulk 처리 정책

명시적으로 선언한 public/protected 함수와 interface 함수에는 입력·반환·주요 실패 계약을 포함한 KDoc을 남긴다. private/internal 함수도 비자명한 값 의미, 정책 판단, 상태 전이, transaction 경계, 동시성, 외부 시스템 의미, 복잡한 처리 과정을 담으면 KDoc 또는 이유 주석을 남긴다.

## 좋은 톤

- "프로필 저장을 위해 외부에서 controller에 요청할 때 사용하는 DTO다."
- "업종 마스터 저장을 위해 application service가 DB 저장 계층에 전달하는 값이다."
- "DB에서 조회한 업종 마스터를 application service로 돌려줄 때 사용하는 read model이다."
- "업종 마스터 목록을 bulk로 저장하거나 갱신한다."
- "같은 업종-대분류 매핑을 한 번만 저장하도록 categoryCodes를 고유하게 만든다."
- "삭제되지 않은 공고마다 중복 제거된 분류번호를 결합해 관리자 목록의 표시 행을 만든다."

다음처럼 구현 용어만 나열한 설명은 피한다.

- 피할 표현: "Active 공고와 canonical 분류 관찰을 관리자 목록의 표시 행 relation으로 펼친다."
- 권장 표현: "삭제되지 않은 공고마다 중복 제거된 분류번호를 결합해 관리자 목록의 표시 행을 만든다."

## 주석에 남기는 정보

- 현재 코드가 수행하는 책임과 도메인 정책
- 외부 시스템과 내부 값의 의미 차이
- transaction, 같은 요청 재처리 결과, 동시성처럼 별도 설명으로 의도가 선명해지는 결정
- 상태 전이, 우선순위, 소유권·격리, 시간 경계와 도메인 불변식 및 그 이유
- 여러 함수·외부 경계가 함께 만드는 정상 처리 순서와 중요한 실패·복구 갈림길

<a id="comment-audit"></a>

## 구현 점검

구현 완료 전 변경된 production 함수 목록을 기준으로 누락과 오래된 주석을 확인한다. `mate-conventions-check`와 `implementation-self-audit`에서는 주석이 코드의 현재 동작과 일치하는지 판정하고, 적용 또는 생략 시 self-audit 근거를 함수별로 남긴다.
