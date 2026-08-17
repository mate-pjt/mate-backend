---
description: Risk-based pre-PR backend QC and PR preparation
---

# 품질 검사와 PR 준비

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. Linear child, approved plan, actual diff, test matrix 결과, review finding 처리표를 확인하고 `In Progress`를 유지한다.
3. `done_when`, `allowed_files`, `risk_checks`, rollback, Wiki Update Check를 최종 대조한다.
4. Linear `validation_commands`, 실제 변경 경로, risk checks에 맞는 final QC를 한 번 실행한다.

제품 코드가 포함된 slice:

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

하네스 전용 slice:

```bash
bash .agents/bin/workflow-self-test
bash -n .agents/bin/workflow .agents/bin/workflow-self-test
```

5. 실패는 `diagnose`와 `error-recovery` 절차로 원인과 환경 경합을 분류하고 해결 후보와 현재 gate 상태를 보고한다.
6. 통과하면 공통 PR template으로 문제, PR slice, 결정, 위험, finding 처리, validation evidence, execution signals, rollback, Linear links를 준비한다.
7. `git-commit-formatter`로 실제 diff에 맞는 Conventional Commit 메시지를 만들고 PR 제목과 함께 사용자에게 commit·push·PR 승인을 요청한다.
8. 승인 label로 `.agents/bin/workflow approve commit <label>`과 `guard commit <label>`을 실행한 뒤 선택된 파일만 stage하고 commit·push·PR을 수행한다.
9. PR 생성 시 Linear를 `In Review`로 바꾼다.
10. Clean CI와 사용자 final diff 확인 완료 시 `Ready to Merge`, merge 확인 시 `Done`으로 바꾼다.
