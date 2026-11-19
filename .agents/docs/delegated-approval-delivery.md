# TASK-20261118-delegated-approval 작업 근거

## 목표와 승인 출처

승인된 업무 안의 내부 계획·전략·단계마다 사용자에게 같은 승인을 다시 요청하던 문구를 정리하고, 사용자 결정과 만두의 위임 판단을 구분해 검증한다.

- 원 사용자 메시지 `Sentinel_fc4a83149d6c8191affae97e561a11d9`, 2026-11-18 10:28:29 UTC. “승인하고. 그리고 이거 워크플로우에서 수정하기로 하지 않았니? 내 승인없이도 되게.” user_message_read에서 직접 확인했다.
- 현재 작업 지시: parent thread `01a19d18-2385-7033-ad35-d9e8d74f6007`의 독립 하네스 수정·테스트·리뷰 및 draft PR 위임.
- authority: delegated-mandu. actor: mandu. 현재 하네스 세부 설계·테스트 판단은 만두가 했다. 사용자에게 각 세부 구현을 직접 승인받았다고 기록하지 않는다.
- 허용 범위: 미래 승인 출처 기록, 위임 주체와 범위 검증, workflow 문서 정합성, 관련 자체 회귀 테스트, draft PR 준비.
- 제외 범위: MAT-290 제품 worktree·계획·승인 상태·거절 명령, 다른 제품 코드, PR #139 CI 분리 파일, GitHub approve·merge·운영 배포.

## 작업 기준과 선택

공식 GitHub API로 dev `545ef153e30569a516f1585d60bdf00ce70d7f3a`와 tree `39f5043708bd5a7b179ad10a71527c98c4116eda`를 확인했다. 로컬 origin/dev는 사용하지 않았다. Git HTTPS 인증이 없어 공식 API의 signed commit payload를 가져와 Git object SHA가 원격 SHA와 정확히 일치하는지 확인하고, 로컬에 이미 있는 동일 tree를 별도 repository/worktree에서 사용했다. 기존 repository의 refs와 worktree는 변경하지 않았다.

작업은 `harness-maintenance` track이다. 작업 plan은 별도 `/tmp/mate-approval-task-plan.md`에 두고 저장소에 남아 있던 과거 implementation_plan.md는 변경하지 않았다. PR #139의 변경 파일은 `.github/workflows/ci.yml`, `ops/ci-scope.md`, `ops/classify-ci-scope.py`, `ops/tests/test_ci_contract.py`, `ops/tests/test_ci_scope.py`로 확인했으며 이 작업에서 수정하지 않는다.

승인 출처를 shell env 문자열에 모두 넣는 대신 JSON 감사 기록을 하나의 Python helper에서 검증하고 해시로 기존 승인 상태에 연결한다. 기존 label·track·workflow와 step 만료 처리는 launcher에 남긴다. 자연어 승인 진위나 플랫폼 권한을 자동 인증하지 않는다.

## 스킬 적용과 지원 한계

- `/home/sanghoon/.codex/skills/explain-like-my-blog/SKILL.md`와 `references/explanation-patterns.md`를 실제 읽었다. 결과·문제 원인·동작·검증 한계 순으로 이 기록과 PR 본문을 작성한다.
- `/home/sanghoon/.codex/skills/poteto-mode/SKILL.md`, investigation, bug-fix, opening-a-pr playbook을 읽었다. repository adapter의 원본 revision은 `3fa33bb0f927bea2ccacd48a3cfda95145fb6bae`다.
- architect로 JSON 단일 검증과 shell 문자열 확장을 비교해 JSON을 선택했다. Test Behavior, Not Implementation 원칙에 따라 실제 launcher 승인·guard 결과와 감사 기록을 검사한다.
- Codex 도구의 독립 구현·리뷰 에이전트는 같은 모델이다. 다중 공급자 리뷰라고 표현하지 않는다. Cursor control-cli, deslop, Comment Sicko 전용 runner는 사용할 수 없어 실행했다고 주장하지 않는다. 실제 CLI 실행, diff 검토와 독립 리뷰로 가능한 부분을 수행한다.

## 검증과 결과

`python3 -B .agents/bin/pr-evidence-workflow-test.py` 통과. 기존 workflow self-test, 증거 검증 17개, 승인 출처 회귀 11개가 통과했다. `bash -n .agents/bin/workflow .agents/bin/workflow-self-test` 및 `git diff --check`도 통과했다. 구현 검증 로그는 `/tmp/mate-approval-tests.log`, 독립 재실행 로그는 `/tmp/mate-independent-review-tests.log`다.

독립 리뷰에서 `approve plan --record 파일`의 label 생략 오류를 발견했다. parser를 고치고 해당 실제 호출 회귀를 추가해 통과했다. 최종 독립 리뷰에 미해결 P0/P1/P2 finding은 없다. 원격 CI 결과는 PR 생성 후 별도로 확인하며 로컬 PASS와 혼동하지 않는다.

판단 주체 mandu는 승인 범위와 최종 diff, 자체 테스트와 독립 리뷰 결과를 근거로 commit·push·draft PR 준비를 진행하기로 결정했다. 이 판단은 사용자의 GitHub approve·merge 승인이 아니다. 제품 UI가 없는 CLI 변경이며 공유 가능한 캡처는 생성하지 않았다. 시각 검증은 unavailable로 기록하고 실제 자체 테스트 로그를 대체 증거로 제공한다. 제품 Gradle·DB 테스트와 운영 배포는 이 변경 범위가 아니다.

rollback은 이 PR의 하네스 변경을 revert하는 것이다. 기존 승인 감사 기록을 삭제하거나 과거 결정을 소급 수정하지 않는다. 사용자 PR 검토·승인 전 merge하지 않는다.
