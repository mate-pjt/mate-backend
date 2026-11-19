---
description: Approved backend PR slice implementation
---

# 코드 개발

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. 공통 preflight로 Linear child, issue-specific plan, branch, user changes, diff를 맞춘다.
3. `status: approved`, `readiness: ready` plan과 child issue 필수 필드를 확인하고 Linear를 `In Progress`로 맞춘다.
4. `agile-task-slicer`로 승인된 PR slice를 작은 coding step으로 나눈다. 각 step은 동작 또는 책임 하나와 focused validation command를 가진다.
   - 동작·책임·계약·승인 파일 범위가 바뀔 때만 새 step으로 나눈다. 같은 step의 오타·import·기계적 정리는 다시 승인받지 않는다.
5. 전체 coding step 목록과 전체 구현 전략, 예상 파일, 대안, 위험, validation을 정리한다. 승인된 업무 범위 및 명시 위임과 대조해 만두가 판단한다.
6. 위임 범위 안이면 사용자 재승인 없이 판단 근거를 기록하고 `.agents/bin/workflow approve strategy <label>`을 실행한다. 이 승인은 coding step별 편집 승인을 대신하지 않는다.
7. Coding step마다 다음 루프를 수행한다.
   - 편집 전에 이번 step의 결과, 예상 파일, 핵심 구현 방식과 계약 불변식, 위험, focused validation을 4~6개 항목으로 기록한다. 범위 확장이나 미결정 요구사항만 모아서 사용자에게 확인한다.
   - 위임된 판단 기록을 남긴 현재 step에만 `.agents/bin/workflow approve step <step-label>`과 `guard edit <step-label>`을 실행한다.
   - existing pattern과 실제 외부·DB 계약을 확인한다.
   - 현재 step의 allowed file을 편집한다.
   - `mate-conventions-check`로 책임, 의존 방향, transaction, 자원 해제, 보안, 유지보수성을 점검한다.
   - `code-refactoring-refactor-clean`으로 변경 줄뿐 아니라 변경된 production 타입 전체를 읽고, 함수들을 독립적인 변경 이유와 소유권별로 묶어 책임 응집도를 확인한다.
   - 오케스트레이션·정책 판단·DB 실행·파싱·직렬화처럼 독립적으로 바뀌는 책임이 섞이면 크기와 관계없이 분리하거나 승인 계획의 경계를 다시 확인한다.
   - 새로 만들거나 의미를 바꾼 모든 production 함수를 목록화하고 단일 규칙 원본인 `.agents/rules/10_code_comments.md` 전체를 적용하며 policy ID `comment-function-contract`, `comment-rule-ownership`, `comment-flow`, `comment-audit`을 확인한다. 필수 주석이 누락되거나 규칙 소유 위치가 어긋나면 step을 완료하지 않는다.
   - `git diff --stat`, `git diff --name-only`, path-scoped diff를 승인 전략과 대조한다.
   - 현재 step의 focused test 또는 compile check를 `.agents/bin/gradle-safe`로 실행한다.
   - 실패는 `diagnose`로 재현·가설·계측하고 `error-recovery`의 회차·환경 분류 규칙에 따라 최소 수정·재검증한다.
   - 통과하면 `.agents/bin/workflow complete step <step-label>`로 편집 승인을 만료시키고, 구현 결과, 실제 diff 범위, validation 결과, 계획과의 차이를 간단히 보고한다.
   - 다음 step이 있으면 그 step의 상세 전략과 위임 판단을 새로 기록한다. 사용자 재승인은 반복하지 않지만 이전 step label로 계속 편집하지 않는다.
8. PR slice 완료 시 `implementation-self-audit`를 실행한다.
   - Linear child와 승인 계획을 실제 최종 diff에 다시 대조한다.
   - 필수 audit 각 항목을 `PASS`, `FAIL`, `N/A + 이유`와 구체적인 파일·검증 근거로 작성한다.
   - `FAIL`이 하나라도 있으면 coding loop로 돌아가 수정·focused validation·전체 self-audit을 다시 수행한다.
   - 미해결 `FAIL` 상태에서는 구현 완료나 test workflow 인계를 보고하지 않는다.
   - 테스트 파일, 테스트 시나리오, 테스트 matrix는 제안하지 않는다.
   - 변경된 production 함수마다 `.agents/rules/10_code_comments.md`를 적용했는지 또는 왜 생략할 수 있는지 함수별 근거를 audit에 포함한다. 원본상 필수 주석의 누락·오배치가 있으면 `FAIL`로 판정한다.
9. `done_when`, `non_goals`, `allowed_files`, `risk_checks`와 self-audit 결과가 모두 닫힌 뒤 변경 파일, 동작, focused validation, 남은 위험을 보고한다.
10. 장기 문서 영향 후보가 있으면 inspect에 한 줄로 인계하고 Linear는 `In Progress`를 유지한다.

Kotlin compile OOM에서는 먼저 실행 중인 다른 Gradle 작업을 확인하고, Gradle JVM과 Kotlin compiler daemon heap을 구분한다. 실제 Kotlin heap 검증에는 `-Pkotlin.daemon.jvmargs=-Xmx<size>`를 사용한다.

## 승인 기록

승인 주체와 CLI 기록은 [승인 위임 계약](../docs/delegated-approval.md)을 따른다. 이 문서의 `workflow approve` 명령에는 현재 단계의 `--record <JSON 파일>`을 함께 전달한다. 원 사용자 범위 승인과 내부 위임 판단을 분리하며, 위임된 단계에서 사용자 재승인을 반복하지 않는다.
