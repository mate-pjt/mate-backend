---
description: Approved backend PR slice implementation
---

# 코드 개발

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. 공통 preflight로 Linear child, issue-specific plan, branch, user changes, diff를 맞춘다.
3. `status: approved`, `readiness: ready` plan과 child issue 필수 필드를 확인하고 Linear를 `In Progress`로 맞춘다.
4. 승인된 PR slice를 작은 coding step으로 나눈다. 각 step은 동작 또는 책임 하나와 focused validation command를 가진다.
5. 전체 구현 전략, 예상 파일, 대안, 위험, validation을 사용자에게 보여주고 코드 적용 주체를 확인한다.
6. 에이전트 적용 승인을 받으면 PR slice label로 `.agents/bin/workflow approve slice <label>`과 `guard edit <label>`을 실행한다.
7. Coding step마다 다음 루프를 수행한다.
   - existing pattern과 실제 외부·DB 계약을 확인한다.
   - 현재 step의 allowed file을 편집한다.
   - `mate-conventions-check`로 책임, 의존 방향, transaction, 자원 해제, 보안, 유지보수성을 점검한다.
   - `git diff --stat`, `git diff --name-only`, path-scoped diff를 승인 전략과 대조한다.
   - 현재 step의 focused test 또는 compile check를 실행한다.
   - 실패는 재현 → 가설 → 계측 → 최소 수정 → 재검증으로 처리한다.
8. PR slice 완료 시 `done_when`, `non_goals`, `allowed_files`, `risk_checks`를 실제 diff와 대조한다.
9. 변경 파일, 동작, focused validation, 남은 위험, test workflow 인계 정보를 보고한다.
10. 장기 결정과 반복 lesson을 Wiki Update Check로 연결하고 Linear는 `In Progress`를 유지한다.
