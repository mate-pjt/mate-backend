---
description: 범위와 계약을 확인하고 PR 단위 plan을 작성한다
---

# Plan

1. Plane 이슈(또는 작업 지시서)를 읽고 목표, 완료 조건, 제외 범위를 확인한다.
2. 관련 코드, API, DB 스키마를 읽어 이미 있는 기능인지, 요청이 코드와 맞는지 먼저 확인한다. 이미 있거나 전제가 다르면 근거와 함께 보고하고 멈춘다.
3. 새 API·DB·권한·트랜잭션 결정이 필요한 경우만 설계를 적는다. 코드로 답할 수 없는 결정은 추천안과 함께 한 번에 모아 사용자에게 묻는다.
4. 예상 변경량이 `AGENTS.md`의 PR 크기 상한을 넘으면 단독 merge 가능한 PR들로 나누고 순서를 정한다.
5. `.agents/local/plan.md`를 작성한다.

```text
task_key: TASK-YYYYMMDD-slug      # 또는 plane_issue: MATEP-n
pr_type: feature                   # feature | fix | refactor | harness | docs
size_exception:                    # 상한을 넘길 때만 이유
```

   본문: 목표, 제외 범위, API·DB 계약, 구현 순서, 테스트 대상 클래스, 화면 증거 시나리오(어느 화면에서 무엇을 보여 줄지).
6. branch 이름에 같은 key를 넣는다(`codex/<key>-<slug>` 또는 `codex/<key>`).
