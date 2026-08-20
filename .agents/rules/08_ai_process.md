# AI Process

## PR slice

- 하나의 Linear child issue는 하나의 repository, branch, issue-specific plan, PR을 소유한다.
- Worktree는 미병합 child를 실제로 병렬 실행할 때만 생성한다. dependency 순서대로 진행하는 child는 기본 repository에서 branch를 전환한다.
- PR slice는 단독 merge, test, review, revert 가능한 최소 기능 완성 단위다.
- Coding step은 PR slice 내부의 구현 순서다.
- Linear child는 `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`를 제공한다.

## 단계 책임

- Design은 merge-safe PR slice와 계약을 확정한다.
- Implement는 approved slice와 coding-step focused validation을 수행하고, 마지막에 승인 계약과 실제 diff를 근거 기반 self-audit으로 재검산한다.
- Self-audit에 미해결 `FAIL`이 있으면 구현 완료로 보고하거나 Test로 인계하지 않는다.
- Test는 실제 diff에서 PR-slice matrix를 독립적으로 만든다.
- Review는 언어·프레임워크, 아키텍처·인프라·책임, 도메인·보안, 검증 무결성을 순서대로 판단한다.
- Inspect는 local full QC와 PR decision document를 준비한다.
- PR CI는 clean environment full validation, 사용자는 final diff와 merge를 담당한다.

## 복구와 학습

- 실패는 재현, 가설, 최소 계측, 수정, 재검증 순서로 처리한다.
- 반복 실패는 lesson, workflow rule, eval, automated check 후보로 승격한다.
- Backend Gradle/Testcontainers 검증은 `.agents/bin/gradle-safe`의 machine-wide lock을 사용해 worktree와 대화창 간 중복 실행을 막는다.
- Admin·Frontend 연동용 Backend 개발 서버는 `.agents/bin/dev-server`로 실행해 빌드가 끝난 뒤 machine-wide Gradle lock을 반환한다.
- 보안·권한·데이터 손상 위험은 첫 발견부터 승격 후보로 평가한다.
- `test_pass`, `scope_violation`, `human_intervention_count`, `time_to_pass`를 workflow 관측 신호로 사용한다.

## 설명과 범위

- 실제 데이터 출처, 저장 위치, 사용 흐름을 먼저 설명한다.
- 정확한 code identifier에는 한국어 의미를 함께 붙인다.
- 사용자 변경을 보존하고 child issue의 allowed scope를 편집한다.
- dependency와 cross-repo 계약의 이유, 영향, rollback을 먼저 보고한다.

## 실행 경계

- 현재 repository/worktree, 명시된 공유 문서, Linear child의 allowed scope 안에서 작업한다.
- 현재 child 밖의 사용자 변경을 되돌리거나 삭제하거나 일괄 포맷하지 않는다.
- 비밀값과 private payload를 읽거나 출력하거나 저장소 기록에 남기지 않는다.
- commit, push, PR과 외부 상태 변경은 해당 workflow의 사용자 승인 gate를 통과한 뒤 수행한다.
