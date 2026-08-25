# MAT-142 사업자등록증명 30일 유효성 검증

status: approved
readiness: ready
active_track: MAT-142-certificate-validity
linear_issue: MAT-142
repository: mate-backend
parent_issue: MAT-143
baseline: origin/main@e85db0d

## 사용자 승인 후속 하네스 범위

기능 구현 완료 후 사용자가 같은 PR에 다음 Backend 하네스 보완을 함께 포함하도록 승인했다. 제품 동작과 MAT-142의 완료 조건은 변경하지 않는다.

- orchestration 함수의 핵심 호출 흐름을 실제 도메인 결과 중심의 짧은 한국어 주석으로 읽을 수 있게 하는 구현·self-audit 규칙
- inspect 완료 시 최종 diff와 검증 근거만 사용한 ELI5 HTML을 항상 생성하고 클릭 가능한 경로로 제공하는 규칙
- 위 계약을 확인하는 workflow self-test

## 목적

MAT-141의 OCR 결과에서 공식 `사업자등록증명` 여부와 발급일을 신뢰할 수 있는 계약으로 받아, 한국 날짜 기준 발급 후 30일 이내인 문서만 기존 사업자 진위 확인 단계로 진행시킨다.

이 작업은 회사 정보를 확정하거나 OCR 이어보기를 만드는 작업이 아니다. OCR은 사용자가 현재 화면에서 결과를 기다리는 임시 시도이며, 화면을 이탈한 뒤에는 이전 결과를 복구하지 않고 새 업로드로 다시 시작한다.

## 사용자 흐름

1. 사용자가 사업자등록증명을 업로드한다.
2. 기존 비동기 OCR 작업이 문서 종류, 회사 정보, 발급일과 신뢰도를 판독한다.
3. Backend가 MAT-141 응답의 무결성과 문서 종류·발급일을 검증한다.
4. 정상 문서는 기존 회사 정보 확인 흐름으로 전달하고, 이후 사업자 진위 확인 단계가 진행될 수 있게 한다.
5. 잘못된 문서나 유효하지 않은 발급일은 현재 OCR 시도를 재업로드 필요 상태로 끝낸다.
6. 사용자가 화면을 벗어나 다시 진입하면 이전 OCR 결과를 이어주지 않고 새 업로드를 받는다.

정상 화면에는 기존처럼 사용자가 확인해야 할 회사 정보만 보여준다. 문서 종류, 발급일, 신뢰도 수치는 내부 검증용이며 별도 공개 API나 화면 항목을 추가하지 않는다. 실패 화면은 재업로드가 필요한 이유를 사용자용 코드로 구분할 수 있다.

## 제품 규칙

- 정확한 공식 `사업자등록증명`만 허용한다.
- 정부24, 세무서 등 발급 경로는 제한하지 않는다.
- `사업자등록증` 및 다른 문서는 허용하지 않는다.
- 한국 날짜의 오늘을 기준으로 `오늘 - 30일`부터 오늘까지 양 끝을 포함해 허용한다.
- 미래 발급일, 31일 이상 지난 발급일, 누락·형식 오류·낮은 신뢰도는 재업로드가 필요하다.
- 사업자번호, 대표자명, 개업일에 적용 중인 기존 검증은 그대로 유지한다.
- 문서 종류·발급일 검증은 파일의 영구 보관 전, 그리고 사업자 진위 확인 작업을 만들기 전에 끝나야 한다.
- 유효하지 않은 문서는 사업자 진위 확인, 나라장터 보강, 인증 회사 생성으로 진행할 수 없다.
- OCR 성공을 사용자가 회사 정보로 확정한 것으로 간주하지 않는다.

## 임시 OCR 시도와 저장 범위

- 기존 OCR job/version은 비동기 처리를 위한 임시 작업 상태로 계속 사용한다.
- 현재 화면이 성공·실패를 조회할 수 있도록 작업 상태와 실패 코드만 기존 임시 row에 남긴다.
- 실패한 응답에 포함된 문서 종류, 발급일, 회사 정보 같은 부분 추출값은 검증 후 폐기하며 별도 실패 이력이나 snapshot을 만들지 않는다.
- 정상 OCR 결과에는 다음 단계에서 사용할 문서 종류, 문서 종류 신뢰도, 발급일, 발급일 신뢰도를 기존 OCR 결과와 함께 보존한다.
- 기존 OCR 결과 row에 새 값을 추정하거나 backfill하지 않는다. 새 column은 기존 row와 호환되게 추가하고, 새 계약으로 성공한 결과만 값을 가진다.
- 기존 purge/cleanup 수명주기를 그대로 사용한다. 이 PR에서 재진입 복구, 장기 보관, 별도 삭제 scheduler를 추가하지 않는다.

## MAT-141 연동 계약

Backend는 mate-ai 응답의 다음 의미를 수용한다.

- 판독 문서 종류와 그 신뢰도
- 사업자번호, 대표자명, 개업일, 발급일의 값·상태·신뢰도
- 성공과 재업로드 가능한 문서 실패를 포함한 결과 digest
- 문서 종류 불일치, 필수 필드 누락, 형식 오류, 낮은 신뢰도와 운영 장애의 구분

digest는 MAT-141이 정의한 전체 결과를 같은 방식으로 검산한다. 문서 종류, 발급일, 각 상태·신뢰도 중 하나라도 응답과 digest가 다르면 사용자 문서 실패가 아니라 신뢰할 수 없는 외부 응답으로 처리한다.

AI가 문서 판독 기준과 최소 신뢰도 기준을 소유한다. Backend는 신뢰도 범위와 응답 일관성을 확인하지만 별도의 임계값을 중복 설정하지 않는다.

## 날짜 정책

- 애플리케이션에 주입된 `Clock`을 한 번 읽어 `LocalDate.now(clock)`으로 기준일을 정한다.
- 운영 Clock의 기존 `Asia/Seoul` 설정을 사용하며 별도의 서버 기본 시간대나 DB 시간대에 의존하지 않는다.
- `issuedDate == today`와 `issuedDate == today.minusDays(30)`은 허용한다.
- `issuedDate > today`는 미래 발급일로 거절한다.
- `issuedDate < today.minusDays(30)`은 유효기간 초과로 거절한다.
- AI 성공 계약에서 발급일을 파싱할 수 없거나 필수 상태가 아니면 외부 응답 계약 위반으로 처리한다. AI가 명시적으로 반환한 형식 오류·누락 실패는 재업로드 실패로 처리한다.

## 실패 계약

현재 OCR 시도에서 최소한 다음 의미를 구분한다.

- 공식 사업자등록증명이 아님
- 발급일을 확인할 수 없음
- 발급일이 미래임
- 발급 후 30일이 지남
- 판독 신뢰도가 부족함
- 일시적인 AI 장애로 재시도 가능함
- 응답 무결성 또는 계약이 깨져 처리할 수 없음

이 값은 회사의 영구 이력이나 OCR 분석 자료가 아니라 현재 비동기 작업을 종료하고 화면의 다음 행동을 정하기 위한 작은 실패 코드다. 원문, 부분 OCR 값, 외부 응답 body와 stack trace는 저장하거나 로그에 남기지 않는다.

## 책임 분리

### AI client adapter

- MAT-141 wire response를 정확히 읽고 result digest와 구조적 일관성을 검증한다.
- 외부 wire DTO를 application이 사용할 성공 사실 또는 실패 의미로 변환한다.
- 30일이라는 Mate 제품 정책이나 다음 검증 단계 실행 여부를 결정하지 않는다.

### Application

- 공식 문서 여부와 한국 날짜 기준 30일 정책을 적용한다.
- 기존 사업자번호 일치 검증과 새 문서 검증을 모두 통과한 결과만 보존·승격하고 다음 사업자 진위 확인 작업으로 전달한다.
- 유효하지 않은 결과는 기존 재업로드 상태로 종료하며 storage 승격과 다음 검증 작업 생성을 호출하지 않는다.

### Domain

- 재업로드가 필요한 문서 실패와 재시도 가능한 운영 실패의 의미를 표현한다.
- 날짜 파싱, HTTP 응답, AI JSON과 persistence record를 알지 않는다.

### Persistence

- 정상 OCR 결과의 새 문서 사실을 기존 OCR 결과와 원자적으로 저장한다.
- 기존 job lease/CAS와 성공·실패 전이를 유지한다.
- 유효하지 않은 문서에서 사업자 진위 확인 job이 생성되지 않도록 현재 성공 transaction 경계를 보존한다.

### HTTP

공개 endpoint, request/response DTO와 OpenAPI 변경은 없다. 기존 처리 상태 API가 반환하는 상태와 실패 코드를 사용하며 정상 확인 화면에 발급일이나 신뢰도를 추가하지 않는다.

## DB 변경

다음 migration 번호에 기존 OCR 성공 결과용 column을 additive하게 추가한다.

- 판독 문서 종류
- 문서 종류 신뢰도
- 발급일
- 발급일 신뢰도

기존 row는 null을 허용하고 값을 추정하지 않는다. 새 애플리케이션 성공 경로는 네 값을 모두 기록한다. 실패 category allowlist는 새 문서·날짜 실패 의미를 수용하도록 확장한다.

새 snapshot, revision, OCR 실패 상세 table, 사용자 확인 table은 만들지 않는다.

## 동시성·재시도·보안

- 기존 OCR lease와 완료 CAS를 재사용해 같은 job의 중복 완료를 막는다.
- 문서 종류·날짜 실패는 같은 파일의 자동 재시도로 바뀌지 않으며 새 업로드가 필요하다.
- AI timeout과 일시 장애만 기존 재시도 정책을 따른다.
- 날짜 검증과 기존 사업자번호 검증을 통과하기 전에는 파일을 managed storage로 승격하지 않는다.
- 실패 응답의 부분 추출값은 application 밖의 장기 저장소로 전달하지 않는다.
- 로그에는 파일 내용, 사업자번호, 대표자명, 발급일 원문과 AI body를 남기지 않는다.

## Rollback과 호환성

- DB 변경은 nullable additive column과 failure allowlist 확장으로 제한한다.
- 기존 OCR row는 계속 읽을 수 있고 새 값을 backfill하지 않는다.
- 공개 HTTP 계약과 기존 업로드 식별자·상태 polling 방식은 유지한다.
- rollback 시 새 column을 무시하는 이전 binary가 기존 계약으로 동작할 수 있으며, destructive down migration은 수행하지 않는다.

## 제외 범위

- 사용자가 이탈한 OCR 작업 이어보기 또는 과거 OCR 결과 목록
- 실패한 OCR의 부분 추출값·원문·응답 body 보관
- 사용자 확인 완료 상태와 회사 생성
- 사업자 진위 확인 API 자체의 변경
- 나라장터 회사 정보 보강과 인증·미인증 회사 전환
- 회사 합치기, 소속 신청, 권한·직급, 알림
- mate-ai 판독 로직 변경
- mate-web-reference, mate-admin, mate-frontend 변경
- 범용 문서 보관·감사·revision framework

## Coding step

### `mat142-certificate-validity-gate`

한 단계에서 다음 사용자 결과를 완성한다.

- MAT-141의 새 문서 종류·발급일 계약과 digest를 Backend가 수용한다.
- 공식 사업자등록증명이면서 한국 날짜 기준 30일 이내인 결과만 기존 사업자 진위 확인 단계로 진행한다.
- 정상 결과에는 문서 종류·발급일과 신뢰도가 보존된다.
- 다른 문서, 발급일 누락·형식 오류·미래·만료·낮은 신뢰도는 재업로드 상태로 끝난다.
- 거절된 결과는 managed storage 승격과 다음 검증 job 생성을 만들지 않는다.
- 화면 이탈 후 이어보기나 실패 상세 이력을 새로 만들지 않는다.

이 작업은 하나의 기능과 하나의 원자적 성공 경계를 이루므로 레이어별 여러 coding step으로 나누지 않는다. 구현 전 이 step의 구체적인 변경 전략과 focused test 대상을 제시하고 승인을 받은 뒤 편집한다.

## 검증

구현 중에는 다음 focused 검증만 수행한다.

- AI client 계약: 정상 응답, 결정적 문서 실패, 운영 실패, digest 변조
- application 정책: 오늘, 30일째, 31일째, 미래 날짜와 기존 사업자번호 검증 조합
- persistence: 새 성공 사실 저장, 기존 row 호환, 거절 시 다음 검증 job 미생성
- processing 조회: 사용자용 실패 의미와 기존 정상 응답 비회귀

예상 focused 명령은 다음 테스트 집합으로 제한한다.

```text
.agents/bin/gradle-safe test --tests '*FastApiCompanyDocumentOcrClientTest'
.agents/bin/gradle-safe test --tests '*ProcessCompanyDocumentOcrServiceTest'
.agents/bin/gradle-safe test --tests '*CompanyDocumentOcrJobPersistenceAdapterTest'
.agents/bin/gradle-safe test --tests '*CompanyDocumentOcrJobPersistenceContractTest'
.agents/bin/gradle-safe test --tests '*CompanyDocumentProcessingServiceTest'
git diff --check
git diff --name-only
```

전체 Backend build, ktlint, migration, coverage와 변경 범위 검산은 구현 완료 후 inspect workflow에서 한 번만 수행한다. 구현 중 같은 전체 검증을 반복하지 않는다.

## 완료 조건

- 정상·경계 날짜와 모든 거절 사유가 명세대로 검증된다.
- 실패 문서는 storage 승격, 사업자 진위 확인 job과 인증 회사 생성 경로로 진행하지 않는다.
- 정상 OCR 결과에 문서 종류·발급일·신뢰도가 저장되고 digest 검산에 포함된다.
- 기존 OCR row와 기존 회사 정보 확인 응답이 깨지지 않는다.
- 새 이력·복구·snapshot 체계 없이 기존 임시 OCR lifecycle 안에서 완료된다.
- focused test와 최종 inspect가 통과한다.
