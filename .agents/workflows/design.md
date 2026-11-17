---
description: Merge-safe backend PR slice design and approval
---

# 기능 설계

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. `design-first-gate`로 새 capability의 도메인·API·DB·transaction·실패 경계가 설계 대상인지 확인한다.
3. `backend-architect`로 기존 구조와 설계 경계를 먼저 확인하고, 코드에서 확인할 수 없는 결정만 `grill-me`로 사용자와 합의한다. 질문은 결정 하나씩 추천안과 함께 제시한다.
   - HTTP 계약이 포함되면 `api-design-principles`로 URI, DTO, pagination, version, error contract를 검산한다. HTTP 변경이 없으면 `N/A` 근거를 남긴다.
   - 인증·권한·외부 입력·민감 데이터·secret·로그 영향은 `security-auditor`로 검산한다. 보안 영향이 없으면 `N/A` 근거를 남긴다.
4. 설계가 승인되면 `to-issues`로 큰 capability는 parent issue로, 실제 전달 단위는 repository별 child PR slice로 나눈다.
5. 각 PR slice가 아래 조건을 만족하는지 확인한다.
   - 단독 merge 후 main이 정상 상태다.
   - 독립 test, review, rollback이 가능하다.
   - 사용자 또는 운영 결과 하나가 완성된다.
   - 후속 slice와 호환되는 API·DB·configuration 경계를 제공한다.
6. 각 child issue에 `goal`, `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`, dependency를 기록한다. 실제 Linear issue를 읽어 이 계약을 표로 보여주고 사용자 확인을 받으며, 계획서에 같은 필드를 범위 원천처럼 중복 저장하지 않는다.
7. 선택한 child의 branch에 issue-specific `implementation_plan.md`를 작성한다. Worktree는 다른 미병합 child를 실제로 병렬 실행할 때만 만든다.
   - metadata: `status`, `readiness`, `active_track`, `linear_issue`, `repository`, `parent_issue`
   - 목적과 제외 범위
   - 도메인·데이터·API·DB 계약
   - 책임과 의존 방향
   - 실패·재시도·동시성·보안·rollback
   - PR slice 내부 coding steps
   - focused implementation validation, inspect full QC
8. 계획을 사용자에게 보여주고 승인받는다.
9. 승인된 plan은 `status: approved`, `readiness: ready`로 갱신하고 `.agents/bin/workflow approve plan`을 기록한다.
10. 장기 문서 영향 후보가 있으면 inspect 인계에 한 줄로 남기고 Linear child를 실행 가능 상태로 정렬한다.
11. 설계 결과와 implement workflow 시작 정보를 전달한다.

## 사용자 설명 적용

이 단계에서 작성하거나 갱신하는 사용자 대상 PR·Linear/Plane 이슈·보고서는 `.agents/docs/user-explanation.md`에 따라 `explain-like-my-blog`를 실제 적용한다. 결과·전후 변화, 왜 필요한지, 실제 동작, 검증과 미검증, 가능한 캡처/영상 순서로 설명한다. 기술 계약·완료 조건·출처를 쉬운 설명으로 대체하거나 생략하지 않는다. 이관 원문은 수정하지 않고 별도 설명을 붙인다.
