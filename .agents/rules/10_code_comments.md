# Code Comment Policy

코드 주석은 현재 코드의 책임과 도메인 의미를 설명하기 위한 것이다. workflow 진행 단계, 임시 계획, 후속 slice 메모를 코드에 남기지 않는다.

## 기본 원칙

- 새 코드 또는 의미가 바뀐 코드에는 필요한 만큼 한국어 주석이나 KDoc을 남긴다.
- 주석은 파일을 처음 여는 사람이 역할을 바로 이해할 수 있게 쓴다.
- 주석은 코드의 현재 책임, 사용 위치, 동작 방식, 값의 의미를 설명한다.
- 처리 과정이 복잡하거나 사용자와 논의해 정한 정책이면 "어떻게 작동하는지"도 함께 적는다.
- 단순 getter, 자명한 private helper, 반복되는 필드에는 기계적으로 주석을 달지 않는다.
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
- "같은 업종-대분류 매핑이 중복 저장되지 않도록 categoryCodes 중복을 제거한다."

## 금지

- "M1/M2/M3에서", "나중에", "후속 slice에서", "테스트를 위해"처럼 workflow 단계에 의존하는 주석
- 코드가 실제로 하지 않는 일을 예고하는 주석
- 이름만 읽어도 알 수 있는 내용을 반복하는 주석

구현 완료 전 `mate-conventions-check` 단계에서 주석이 코드의 현재 동작과 어긋나지 않는지 확인한다.
