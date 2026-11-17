# 승인 위임과 감사 기록

## 경계

사용자의 업무 위임과 플랫폼의 실행 승인은 별개다. `workflow approve`는 로컬 작업 기록이며 플랫폼 승인을 부여하지 않는다. 자동 심사가 거절한 명령을 문구·도구·환경만 바꿔 재실행하지 않는다. 거절 근거와 원 사용자 발언을 함께 확인하고, 필수 승인이 남으면 해당 부분을 멈춘다.

기존 Mate 계약의 사용자 착수 및 설계/구현 범위 승인은 유지한다. 승인된 범위의 strategy, step, matrix, review-fixes, commit/PR/merge/deploy 판단은 만두가 위임받았다. 사용자의 “보이게 해” 같은 정책 결정은 해당 공개 범위의 근거이지 모든 설계 세부를 사용자가 직접 승인했다는 증거가 아니다. 범위를 확장하거나 보안/권한/데이터 보호 gate를 제거하지 않는다.

## 실행 전 확인

1. 현재 worktree의 AGENTS.md, workflow 파일, launcher와 integration 버전을 비교한다. 미커밋 integration 규칙이 다른 worktree에 자동 전파되었다고 가정하지 않는다.
2. 기존 plan에 `authority: owner | delegated-mandu`, 원 사용자 메시지 참조, 승인된 범위/제외 범위, 단계 label, 판단 근거, 실행 actor, 시각과 검증 결과를 함께 기록한다. 실제 승인/발언이 없으면 기록하지 않는다. delegated 판단을 owner의 직접 단계 승인으로 표현하지 않는다.
3. plan의 사용자 범위 승인이 불명확하면 plan/strategy/step을 한꺼번에 승인 처리하지 않는다. 사용자 범위 결정과 위임된 세부 결정을 분리하고 승인 출처를 확인한다.
4. 이미 거절된 MAT-290 기록이나 다른 이슈의 승인/현재 상태를 이 하네스 변경으로 수정하지 않는다. 재개는 원 사용자 지시와 실제 필수 gate를 다시 검토한 담당 workflow에서 수행한다.
5. 검증된 하네스를 versioned commit으로 배포하고 각 활성 worktree에 기존 변경을 보존하는 방식으로 반영한 뒤 테스트한다. 다른 사용자 작업을 reset/stash하거나 일괄 덮어쓰지 않는다.

## 2026-11-17 확인된 원인

기본 backend 및 MAT-290 worktree에는 위임 문구가 없고 11/16 harness-integration worktree의 미커밋 AGENTS.md에만 위임 문구가 있었다. 그 문구도 plan의 사용자 범위 gate는 유지한다. MAT-290에서 plan 교체와 plan/strategy/step 승인 기록을 한 명령에 묶어 시도한 것은 이 구분을 잃었고 자동 심사에서 실행 전에 거절됐다. 기존 approval state를 조작해서 해결하지 않는다.

Linux에서 launcher의 기본 `/private/tmp` 상태 경로는 생성에 실패했다. Darwin은 기존 경로를 유지하고 Linux는 `/tmp`를 사용한다. 기존 명시적 MATE_WORKFLOW_STATE_DIR override와 승인 label/track/workflow 만료는 유지한다.

## 최신 PR 결정권 (2026-11-17)

사용자의 최신 지시에 따라 이전 자율 PR 승인·merge·운영 배포 위임보다 이 절을 우선한다. 승인된 범위의 구현·테스트·독립 리뷰와 검증된 결과 정리는 자율 진행한다. PR은 기본 draft로 준비하고 실제 결과 캡처/녹화, 테스트 결과, 미검증 범위를 제공하여 상훈님의 리뷰를 기다린다. PR 승인과 merge는 기본적으로 상훈님의 명시적 검토·승인 후 진행하며, 만두가 자신을 사용자 대신 PR 승인자로 취급하거나 자동 merge하지 않는다. 이 최신 지시로 기다리는 PR을 운영 배포로 우회하지 않는다. 별도 구체 지시가 없으면 해당 변경의 배포도 승인·merge 이후에만 검토한다. 로컬 `workflow approve commit` 기록은 commit/push/PR 준비 범위의 승인이지 GitHub PR 승인·merge 허가가 아니다.

## 최신 작업 지속 정책

내부 시각 증거 요건은 캡처 수단 부재 때문에 개발/commit/draft PR을 중지시키지 않는다. 실제 캡처 또는 `unavailable` 사유와 대체 검증 기록 중 하나를 사용한다. unavailable은 시각 검증 PASS가 아니다. Linear 장애는 `task_key: TASK-YYYYMMDD-slug`와 해당 branch key로 추적한다. 이것은 외부 이슈 생성이나 플랫폼 승인으로 가장하는 기능이 아니다. 기존 scope/branch 매칭, 사용자 PR 리뷰·merge 대기, 플랫폼 거절 준수는 유지한다.
