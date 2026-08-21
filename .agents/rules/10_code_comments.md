# Code Comment Policy

코드 주석은 현재 코드의 책임과 도메인 의미를 설명한다. Workflow 진행 단계, 임시 계획, 후속 slice 메모는 Linear와 issue-specific plan에 기록한다.

## 기본 원칙

- 새로 만들거나 의미를 바꾼 모든 production 함수는 주석 필요 여부를 하나도 건너뛰지 않고 검토한다.
- public/protected 함수, interface 함수, application·domain·adapter 경계 함수에는 역할 중심의 간략한 한국어 KDoc을 남긴다.
- private 함수도 정책 판단, 검증, 변환, transaction, locking, retry, 자원 수명, 외부 시스템 의미를 담으면 한국어 KDoc 또는 가까운 이유 주석을 남긴다.
- 주석은 파일을 처음 여는 사람이 역할을 바로 이해할 수 있게 쓴다.
- 주석은 코드의 현재 책임, 사용 위치, 동작 방식, 값의 의미를 설명한다.
- 처리 과정이 복잡하거나 사용자와 논의해 정한 정책이면 "어떻게 작동하는지"도 함께 적는다.
- 주석은 정확한 class·함수 이름을 모르는 사람도 이해할 수 있도록 실제 입력, 핵심 판단, 만들어지는 결과를 평이한 한국어로 설명한다.
- `canonical`, `relation`, `projector`, `facts`처럼 저장소 내부에서만 통하는 구현 명사만 이어 붙여 책임을 설명하지 않는다. 정확한 식별자가 필요하면 먼저 뜻을 풀어 쓰고 괄호 안에 코드 이름을 덧붙인다.
- 중복 제거, 필터, 정렬, 상태 판정처럼 결과를 바꾸는 로직은 "어떤 값들을 받아 → 무엇을 기준으로 판단하거나 합쳐 → 어떤 결과를 만든다"가 드러나게 쓴다.
- 단순 getter, 한 줄 위임, 자명한 private helper는 코드 번역식 주석을 강제하지 않는다. 생략은 이름만으로 책임·부작용·실패 조건이 분명할 때만 허용한다.
- 값의 의미가 헷갈리는 필드에는 KDoc 또는 가까운 주석으로 설명한다.

## 반드시 설명할 대상

다음에는 class/interface/file 수준 KDoc 또는 SQL 주석을 남긴다.

- request/response DTO, command, result, read model
- use case, service, port, adapter
- migration에서 새로 추가되는 주요 table/column/constraint
- 외부 시스템 필드와 내부 도메인 의미가 달라지는 값
- soft delete, idempotency, unique constraint, bulk 처리 정책

public/protected 함수와 interface 함수에는 간략한 KDoc을 남긴다. private 함수도 정책 판단, 검증, 변환, transaction 경계, 외부 시스템 의미, 복잡한 처리 과정을 담으면 간략한 KDoc을 남긴다.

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
- transaction, idempotency, 동시성처럼 별도 설명으로 의도가 선명해지는 결정

구현 완료 전 변경된 production 함수 목록을 기준으로 누락과 오래된 주석을 확인한다. `mate-conventions-check`와 `implementation-self-audit`에서는 주석이 코드의 현재 동작과 일치하는지, 생략한 함수가 실제로 자명한지 근거와 함께 확인한다.
