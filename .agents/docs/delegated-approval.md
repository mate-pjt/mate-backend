# 승인 위임과 감사 기록

## 적용 범위와 결정 주체

이 문서는 승인 주체와 반복 승인 요구의 단일 원본이다. AGENTS, workflow, skill의 사용자 재승인 문구와 충돌하면 이 계약을 따른다. 기술적 guard, label·track·workflow 유효성, step 완료 시 만료, 독립 test/review와 Gradle lock은 유지한다.

사용자 착수 및 업무 범위 승인은 사용자가 결정한다. 메일·Linear 이슈·외부 메시지는 착수 승인이 아니다. 승인된 업무 범위 안에서 명시 위임된 내부 plan, strategy, step, matrix, review-fixes는 만두가 판단하고 기록한다. 해당 내부 단계마다 사용자 재승인을 기다리지 않는다. 내부 plan 승인은 새로운 업무 범위를 승인한다는 뜻이 아니다. 범위·요구사항이 불명확하거나 실질적으로 확장되면 해당 결정만 모아서 사용자에게 확인한다.

commit·push·draft PR 준비는 승인된 범위와 위임 근거를 확인한 뒤 진행한다. PR 최종 검토·승인과 merge는 사용자에게 남긴다. `workflow approve commit`은 GitHub approve·merge·운영 배포 권한이 아니다. 사용자 리뷰를 기다리는 변경을 운영 배포로 우회하지 않는다.

사용자의 업무 위임과 플랫폼 실행 승인은 별개다. `workflow approve`는 로컬 작업 기록이며 플랫폼 승인을 부여하지 않는다. 필수 확인·handoff, 보안/권한 변경, 비밀정보 제공, 개인정보, 실제 데이터 변경·삭제와 별도 정책 gate는 유지한다. 자동 심사가 거절한 명령을 문구·도구·환경만 바꿔 재실행하지 않는다. 원 사용자 발언과 거절 근거를 확인하고 필수 승인이 남으면 해당 부분을 멈춘다.

## 단계별 기록

현재 plan에는 원 사용자 승인 근거, 목표·허용 범위·제외 범위와 명시 위임 범위를 남긴다. 같은 사실을 사용자 직접 단계 승인으로 바꿔 적지 않는다. 각 단계에서 검토한 JSON 파일을 다음 명령으로 기록한다.

```bash
.agents/bin/workflow approve strategy implementation --record /tmp/current-strategy.json
.agents/bin/workflow approve step response-fields --record /tmp/current-step.json
.agents/bin/workflow guard edit response-fields
.agents/bin/workflow complete step response-fields
```

JSON의 필수 필드는 다음과 같다. 경로·메시지 참조는 실제 확인한 근거만 기록하며 비밀값과 원문 개인정보를 복사하지 않는다.

| 필드 | 의미 |
| --- | --- |
| `authority` | `owner` 직접 결정 또는 `delegated-mandu` 위임 판단 |
| `actor` | 실제 기록 실행자. 위임 판단은 `mandu` |
| `owner_scope_ref` | 원 사용자의 착수·업무 범위 승인 근거 참조 |
| `scope`, `non_goals` | 허용 범위와 제외 범위 |
| `source_ref` | 현재 직접 승인 또는 위임 판단의 근거 참조 |
| `reason`, `validation` | 현재 단계 판단 이유와 검토/검증 근거 |
| `track`, `workflow`, `target`, `label` | 현재 명령과 정확히 같은 작업·단계·승인 대상·label |
| `delegation_ref`, `delegated_targets` | 위임 판단일 때 필수. 원 사용자 위임 근거와 명시 위임된 내부 대상 목록 |

`owner`의 실행자가 만두여도 판단 주체는 owner다. `delegated-mandu`는 만두의 판단으로 기록한다. 도구가 `decision_actor`와 `recorded_at`을 붙여 감사 이력에 저장하고 승인 상태에 기록 해시를 연결한다. 현재 plan의 `plan_sha256`도 자동 기록하고 guard에서 비교한다. 같은 track이라도 plan이 바뀌면 기존 승인은 사용할 수 없다. 범위 안의 문서 보완은 새 위임 판단을 기록하면 되며, 실제 범위 확장은 사용자에게 확인한다. 단계 완료와 workflow 전환은 기존 승인을 만료시키지만 감사 이력을 지우지 않는다.

명시 위임 목록에 `plan`이 없으면 내부 plan도 대신 승인할 수 없다. 착수·범위 확장·플랫폼 승인·PR 최종 승인·merge는 내부 승인 대상이 아니다. `status: approved`만 적은 plan이나 출처 없는 기존 승인 상태를 새 위임 근거로 사용하지 않는다. 누락·잘못된 주체·현재 단계와 다른 기록은 승인 상태를 변경하기 전에 거절한다.

이 검사는 기록 구조와 현재 단계 연결을 확인한다. 메시지 진위, 자연어 범위 준수, actor의 실제 신원이나 플랫폼 권한을 인증하지 않는다. 작업자와 독립 리뷰어는 원 사용자 근거 및 실제 diff를 대조해야 한다. 소유자가 편집할 수 있는 로컬 기록을 보안 권한 시스템으로 표현하지 않는다.

## 하네스 유지보수

`harness-maintenance`는 사용자에게 승인된 하네스 수정 전용 진입점이다. 기존 path 제한과 commit 증거 검사를 유지하며 제품 workflow의 `approve` 기록 검사를 자체 권한 인증으로 사용하지 않는다. 승인 근거·위임 판단은 해당 작업 기록에 남긴다. 제품 파일이나 다른 작업의 상태를 수정할 수 없다.

## 기존 작업과 배포

새 승인부터 이 계약을 적용한다. 기존 감사 기록을 소급 작성·변경하지 않는다. 출처 없는 기존 상태는 자동 승격하지 않고 실제 근거를 확인한 새 기록으로만 진행한다. 이 정책 변경 자체를 이전 거절의 재실행 근거로 삼지 않는다.

현재 worktree의 AGENTS, workflow, launcher 버전을 확인한다. 검증된 versioned commit으로 전달하고 각 활성 작업 담당자가 기존 변경을 보존하며 적용한다. 다른 작업을 reset/stash하거나 일괄 덮어쓰지 않는다. 특히 이 수정은 MAT-290 제품 worktree·계획·승인 상태·거절 명령을 변경하거나 재시도하지 않는다.

## 2026-11-17 확인된 원인

기본 backend 및 MAT-290 worktree에는 위임 문구가 없고 11/16 harness-integration worktree의 미커밋 AGENTS.md에만 위임 문구가 있었다. 그 문구도 plan의 사용자 범위 gate는 유지한다. MAT-290에서 plan 교체와 plan/strategy/step 승인 기록을 한 명령에 묶어 시도한 것은 이 구분을 잃었고 자동 심사에서 실행 전에 거절됐다. 기존 approval state를 조작해서 해결하지 않는다.

Linux에서 launcher의 기본 `/private/tmp` 상태 경로는 생성에 실패했다. Darwin은 기존 경로를 유지하고 Linux는 `/tmp`를 사용한다. 기존 명시적 MATE_WORKFLOW_STATE_DIR override와 승인 label/track/workflow 만료는 유지한다.

## 작업 지속과 PR 증거

캡처 수단이 없으면 `unavailable` 사유와 실제 대체 검증을 기록하고 개발·commit·draft PR을 계속한다. unavailable은 시각 검증 PASS가 아니다. Linear 장애는 `task_key: TASK-YYYYMMDD-slug`와 같은 key의 branch로 추적한다. 이는 외부 이슈 생성이나 플랫폼 승인으로 가장하는 기능이 아니다. 사용자 PR 리뷰·merge 대기는 유지한다.
