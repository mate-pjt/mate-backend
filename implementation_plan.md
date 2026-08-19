# MAT-117 Inspect 개발자 인수 요약과 하네스 전용 CI 계약

status: approved
readiness: ready
active_track: MAT-117-inspect-developer-handoff
linear_issue: MAT-117
repository: mate-backend
parent_issue: MAT-99
workflow: implement
phase: approved
baseline: origin/main@025820b
dependency: MAT-101
database_migration: none

## 1. 목적

사용자가 Backend 전체 코드를 읽지 않고도 PR slice의 핵심 비즈니스·도메인 규칙과 실제 동작을 5분 안에 파악할 수 있도록, 최종 Inspect가 기존 workflow evidence를 짧은 개발자 인수 요약으로 압축한다.

새 workflow 단계나 장문 문서를 만들지 않는다. Implement의 self-audit, 독립 Test matrix, Review finding, 최종 diff를 Inspect가 검산한 뒤 사용자 인계에 사용할 네 항목만 작성한다.

## 2. 승인된 책임 경계

### Implement

기존대로 변경된 production 경계, focused validation, residual risk를 self-audit으로 전달한다. 별도 인수 요약을 작성하지 않는다.

### Test와 Review

기존대로 계약·위험·finding을 독립 검증한다. 인수 요약을 대신 작성하지 않는다.

### Inspect

최종 diff와 검증 evidence를 기준으로 다음 네 항목을 한 번 작성한다.

1. 핵심 비즈니스·도메인 규칙
2. 실제 동작 흐름
3. 꼭 볼 코드 1~5곳
4. 검증 결과와 남은 위험

## 3. 요약 계약

- 한 PR slice당 Inspect에서 한 번만 작성한다.
- coding step별 중간 요약을 만들지 않는다.
- 구현자의 기억이나 초기 계획만으로 설명하지 않는다.
- 실제 최종 diff, test evidence, review finding 처리 결과에 추적 가능한 내용만 포함한다.
- 꼭 볼 코드는 전체 변경 파일이 아니라 변경 규모에 따라 책임과 정책 분기를 대표하는 1~5개 `path:line`을 선택한다.
- 비즈니스·도메인 규칙이 없는 harness·infrastructure 변경은 핵심 운영 계약을 설명한다.
- 단순 DTO·mapper·설정 파일 목록과 전체 테스트 로그는 제외한다.
- 기본 분량은 5분 안에 읽을 수 있는 한 화면 수준으로 제한한다.

## 4. 변경 범위

### 포함

- `.agents/workflows/inspect.md`
  - final QC 뒤 PR 준비 전에 개발자 인수 요약 작성 책임 추가
- `.agents/bin/workflow-self-test`
  - Inspect에 인수 요약 계약이 존재하는지 검증
- `implementation_plan.md`
  - MAT-117 승인 계약

### 제외

- `mate-api/**`
- Implement·Test·Review workflow 책임 변경
- 새로운 skill 또는 launcher command
- Pipelines·Admin·Frontend 하네스
- Backend 제품 CI workflow 변경
- PR template 변경

## 5. CI 계약

현재 Backend 제품 CI는 `mate-api/**` 변경에만 실행된다.

이번 PR은 `mate-api/**`를 변경하지 않으므로 Backend Gradle CI를 실행하지 않는다. `.agents/**` 변경으로 기존 Harness CI만 실행한다.

GitHub workflow path filter 자체는 이미 목적에 맞으므로 수정하지 않는다.

## 6. 위험과 검산

- 기존 workflow 산출물을 다시 작성하게 만들지 않는다.
- 요약이 장문 문서나 전체 파일 나열로 커지지 않는다.
- Test·Review 이후 변경된 최종 코드와 설명이 일치한다.
- 코드 anchor는 최종 branch의 실제 line을 가리킨다.
- self-test는 Inspect의 인수 요약 계약을 확인한다.
- 최종 diff에 `mate-api/**`가 없어야 한다.

## 7. PR slice 내부 구현 단계

1. Inspect workflow에 최종 인수 요약 책임과 분량·근거 경계를 추가한다.
2. workflow self-test에 Inspect 계약 검증을 추가한다.
3. harness validation과 scope 검사를 실행한다.

## 8. Validation

~~~bash
bash .agents/bin/workflow-self-test
bash -n .agents/bin/workflow .agents/bin/workflow-self-test
git diff --check
git diff --name-only
~~~

완료 조건:

- 모든 validation 통과
- 최종 diff에 `mate-api/**` 없음
- GitHub에서는 Harness CI만 trigger

## 9. Rollback

Inspect 문구와 self-test assertion을 같은 PR revert로 제거할 수 있다. 제품 코드와 데이터에는 영향이 없다.
