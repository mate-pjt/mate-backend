# 테스트 규칙

테스트는 승인된 계약과 이번 PR slice의 위험을 보호한다.

## 기대 결과

1. 승인된 도메인 규칙, ADR, API 계약, 인수 조건
2. 외부 시스템 계약, DB 제약, 보안·운영 불변식
3. 현재 production 동작
4. 기존 테스트

상위 근거의 차이는 계약 질문으로 분류한다.

## 위험에 맞는 계층

- 도메인 규칙: 경계값, 상태 전이, 불변식 단위 테스트
- 애플리케이션 서비스: 정상·실패 흐름, 의존성 호출, transaction
- jOOQ·PostgreSQL: SQL, constraint, lock, 동시성 통합 테스트
- HTTP: validation, 권한, 상태 코드, 요청·응답 계약
- 외부 client·scheduler: timeout, retry, 멱등성, 재처리, 복구
- 전체 흐름: 여러 경계가 함께 만드는 핵심 시나리오

## 실행 책임

```text
implement  coding-step focused test
test       PR-slice approved matrix
review     finding-scoped validation
inspect    ./gradlew clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
PR CI      같은 full QC를 clean environment에서 실행
```

## 검증 무결성

- 테스트 이름, fixture, assertion은 조건과 기대 결과를 구체적으로 표현한다.
- 핵심 위험은 반례, 경계값, 실패 경로와 연결한다.
- 외부 재처리, 권한, 데이터 손상, 조용한 실패를 변경 범위에 맞게 확인한다.
- 커버리지는 검증 공백을 찾는 진단 신호로 사용한다.
- coverage 설정 변경은 숨겨지는 code와 근거를 review·inspect에서 확인한다.
