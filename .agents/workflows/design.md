---
description: Merge-safe backend PR slice design and approval
---

# 기능 설계

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. 사용자와 목표, 도메인 불변식, API·DB 경계, 실패·복구 흐름, 대안과 tradeoff를 합의한다. 질문은 결정 하나씩 추천안과 함께 제시한다.
3. 큰 capability는 parent issue로, 실제 전달 단위는 repository별 child PR slice로 나눈다.
4. 각 PR slice가 아래 조건을 만족하는지 확인한다.
   - 단독 merge 후 main이 정상 상태다.
   - 독립 test, review, rollback이 가능하다.
   - 사용자 또는 운영 결과 하나가 완성된다.
   - 후속 slice와 호환되는 API·DB·configuration 경계를 제공한다.
5. 각 child issue에 `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`, dependency를 기록한다.
6. 선택한 child의 worktree에 issue-specific `implementation_plan.md`를 작성한다.
   - metadata: `status`, `readiness`, `active_track`, `linear_issue`, `repository`, `parent_issue`
   - 목적과 제외 범위
   - 도메인·데이터·API·DB 계약
   - 책임과 의존 방향
   - 실패·재시도·동시성·보안·rollback
   - PR slice 내부 coding steps
   - focused validation, test matrix 후보, inspect full QC
7. 계획을 사용자에게 보여주고 승인받는다.
8. 승인된 plan은 `status: approved`, `readiness: ready`로 갱신하고 `.agents/bin/workflow approve plan`을 기록한다.
9. Linear child를 실행 가능 상태로 정렬하고 Wiki Update Check를 수행한다.
10. 설계 결과와 implement workflow 시작 정보를 전달한다.
