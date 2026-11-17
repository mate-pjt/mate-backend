# Mate Backend Codex Harness

이 저장소는 PR slice를 하나의 Linear child issue로 전달한다.

```text
1 child issue = 1 branch = 1 issue-specific plan = 1 PR
```

PR slice는 독립적으로 merge, test, review, revert 가능한 최소 기능 완성 단위다.
Worktree는 서로 다른 미병합 branch를 실제로 동시에 작업할 때만 추가한다. 순차 작업은 기본 repository에서 branch를 전환한다.

## Machine-wide Gradle gate

- 모든 Backend Gradle 명령은 workflow 종류와 성공·실패 여부에 관계없이 repository root의 `.agents/bin/gradle-safe <args...>`로 실행한다.
- `mate-api`에서 `./gradlew`를 직접 실행하거나 다른 wrapper로 우회하지 않는다. compile과 code generation도 Testcontainers를 시작할 수 있어 예외가 아니다.
- 공통 lock이 사용 중이면 두 번째 Gradle JVM을 시작하지 않고 기다린다. 살아 있는 owner의 lock, Gradle worker, Ryuk, PostgreSQL container를 임의로 제거하지 않는다.
- 현재 worktree에 wrapper가 없으면 직접 Gradle로 fallback하지 않고 harness를 최신화한다.
- wrapper는 Python 3 표준 `fcntl.flock`과 영구 일반 파일을 사용한다. 잠금·권한·기록 검증에 실패하면 실행하지 않으며, Python 3가 없을 때도 우회하지 않는다.
- macOS에서는 열린 파일·부모 FD의 ACL도 검사하여 비소유자의 위험 allow를 거절한다. deny-only·읽기-only는 허용하며 ACL을 자동 수정하지 않는다. Linux는 POSIX mode/ACL mask 계약을 적용하고 그 외 OS는 지원하지 않는다.
- 잠금 override는 정규화된 절대 파일 경로여야 하고 부모 symlink를 허용하지 않는다. 상대 경로·`..`·`/tmp` 별칭 대신 `/private/tmp` 같은 실제 경로를 사용한다.
- 기존 공통 경로가 디렉터리면 보존하고 실행을 거절한다. 영구 잠금 파일은 삭제·교체하지 않으며 PID 생존 여부로 자동 복구하지 않는다. 미완료·손상·빈 기존 기록은 실제 작업 종료 확인과 명시적 복구 승인 전까지 재실행하지 않는다.
- 잠금 FD는 자식에 상속되고 명시적으로 unlock하지 않는다. 강제 종료 후 자식이 남는 경우와 실제 Gradle daemon의 보장 한계, 구버전 혼용·용량 제한은 [Gradle 잠금 운영 안내](.agents/docs/gradle-lock.md)를 따른다.
- Admin·Frontend 개발을 위한 장기 실행 Backend 서버는 `gradle-safe bootRun`으로 띄우지 않는다. `.agents/bin/dev-server`로 lock 안에서 executable JAR만 빌드한 뒤, lock 밖의 Java process로 실행한다.

## Entry point

요청의 단계에 맞는 launcher를 계획과 편집보다 먼저 실행한다.

```bash
.agents/bin/workflow design
.agents/bin/workflow implement
.agents/bin/workflow test
.agents/bin/workflow review
.agents/bin/workflow inspect
.agents/bin/workflow harness-maintenance
```

Launcher가 출력한 workflow file, state, approval gate, validation 책임을 현재 실행 계약으로 사용한다. Workflow 시작과 재개 시 `.agents/bin/workflow check`, 편집 직전 `guard edit`, commit·push·PR 직전 `guard commit`을 실행한다.

## Workflow map

- `design`: parent 설계를 merge-safe child PR slice로 나누고 issue-specific plan 승인을 받는다.
- `implement`: 전체 구현 전략을 먼저 승인받고, 각 coding step의 상세 전략을 다시 승인받은 뒤 해당 step만 구현한다. Step마다 focused validation과 완료 보고를 끝내고 다음 step 전략에서 다시 대기하며, 마지막에 근거 기반 implementation self-audit을 완료한다.
- `test`: 실제 diff와 위험을 독립적으로 분석해 PR-slice test matrix를 작성·실행한다.
- `review`: 코드 정확성, 책임 응집도·분리, Mate 계층 규칙, 보안, 테스트 검증 무결성을 필수 Skill로 독립 검토한다.
- `inspect`: 변경 경로와 위험에 맞는 pre-PR final QC를 수행한다. 장기 문서 갱신이 필요하면 QC 통과 뒤 같은 Linear issue 안에서 `mate-docs`를 바로 갱신하고, 최종 diff를 비개발자도 확인할 수 있는 ELI5 HTML과 개발자 인수 요약으로 제공한 뒤 PR decision document와 commit·push·PR 승인 gate를 담당한다.
- `harness-maintenance`: 사용자 승인 아래 `AGENTS.md`, `.agents/**`, `.github/workflows/harness-ci.yml`만 변경하며 제품 경로가 섞이면 실패한다.

## Delivery state

```text
Ready
→ In Progress: implement / test / review / inspect
→ In Review: PR created
→ Ready to Merge: clean CI + user final diff check
→ Done: merge confirmed
```

## Project rules

- 현재 상태와 범위는 Linear child issue의 `goal`, `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`를 기준으로 판단한다.
- Mate workspace의 다른 repository는 API·DTO·데이터 흐름 확인에 필요한 파일만 cross-repo read-only로 참조할 수 있다.
- 파일 수정·생성·삭제·포맷은 현재 repository/worktree의 승인된 범위에서만 수행하고, 제품 cross-repo 변경은 해당 repository의 별도 Linear slice로 분리한다. 단, inspect의 Wiki Update Check가 `UPDATE_REQUIRED`이고 final QC가 통과했다면 별도 문서 issue를 만들지 않고 현재 Linear issue를 근거로 `../mate-docs/llms.md` 또는 `../mate-docs/docs/**`만 직접 갱신한다. 문서 commit과 PR은 `mate-docs` 저장소에 분리한다.
- 연동 검증에 필요한 로컬 의존 서비스는 해당 repository의 공식 launcher로 실행할 수 있다. Backend는 `.agents/bin/dev-server`를 사용하며, launcher가 만드는 build artifact와 local 개발 DB 변경만 실행 부수효과로 허용한다.
- 참조 repository에서 임의 build·test·dependency 설치·format 명령은 실행하지 않는다. 기존 로컬 서비스를 우선 사용하고, 현재 작업이 직접 시작한 process만 종료하며 사용자가 시작한 process는 종료하지 않는다.
- 공유 장기 맥락은 `../mate-docs/llms.md`에서 필요한 문서 하나를 골라 읽는다.
- 컨텍스트는 branch/issue key, plan metadata, diff stat, path-scoped diff 순서로 펼친다.
- Backend 코드는 `mate-api` 아래에 있으며 Gradle 검증도 해당 디렉터리에서 수행한다.
- 현재 child issue 밖의 사용자 변경을 되돌리거나 삭제하거나 일괄 포맷하지 않는다.
- 비밀값, 실제 환경값, access token, private payload를 읽거나 출력하거나 파일·로그·commit에 기록하지 않는다.
- 장기 문서 갱신 여부는 inspect만 최종 판정한다. `../mate-docs/llms.md`와 `../mate-docs/docs/engineering/documentation.md`의 Wiki Update Check를 적용하며 기본값은 `NOT_REQUIRED`다.
- 구현 완료 보고 전 승인 계약과 최종 diff를 `PASS`, `FAIL`, `N/A + 근거`로 대조하며, 미해결 `FAIL`이 있으면 test workflow로 인계하지 않는다.
- 브랜치와 PR 제목은 Linear child key를 포함한다.
- PR은 child에 `Fixes MAT-child`, parent에 `Refs MAT-parent`를 사용한다.
- 사용자 승인 전에는 commit, push, PR 생성과 외부 상태 변경을 수행하지 않는다.
- 사용자 설명은 실제 데이터 흐름과 한국어 의미를 먼저 전달한다.

## 2026-11-17 workflow evidence

승인 위임의 적용·승인 출처·거절 대응은 `.agents/docs/delegated-approval.md`를 따른다. PR 결과 시각 증거는 목표다. 캡처 수단이 없으면 `unavailable` 사유와 실제 대체 검증을 기록하고 개발·commit·draft PR을 계속한다. 화면을 검증했다고 표현하지 않는다. 기존 worktree의 하네스가 다르면 승인 명령을 재시도하지 말고 차이를 먼저 보고한다.

## 최신 PR 결정권 (2026-11-17)

사용자의 최신 지시에 따라 이전 자율 PR 승인·merge·운영 배포 위임보다 이 절을 우선한다. 승인된 범위의 구현·테스트·독립 리뷰와 검증된 결과 정리는 자율 진행한다. PR은 기본 draft로 준비하고 실제 결과 캡처/녹화, 테스트 결과, 미검증 범위를 제공하여 상훈님의 리뷰를 기다린다. PR 승인과 merge는 기본적으로 상훈님의 명시적 검토·승인 후 진행하며, 만두가 자신을 사용자 대신 PR 승인자로 취급하거나 자동 merge하지 않는다. 이 최신 지시로 기다리는 PR을 운영 배포로 우회하지 않는다. 별도 구체 지시가 없으면 해당 변경의 배포도 승인·merge 이후에만 검토한다. 로컬 `workflow approve commit` 기록은 commit/push/PR 준비 범위의 승인이지 GitHub PR 승인·merge 허가가 아니다.

## 작업 지속과 추적 도구 장애 (2026-11-17 최신)

사용자가 승인한 범위의 작업은 내부 절차나 도구 가용성 때문에 불필요하게 멈추지 않는다. Linear 생성 한도/장애 시 plan의 `task_key: TASK-YYYYMMDD-slug`와 해당 key를 포함한 branch로 추적하고, tracker가 복구되면 연결한다. 기존 이슈를 완료/재개하거나 가짜 issue key를 발급하지 않는다. 캡처 불가는 대체 검증과 한계 보고로 처리한다. 필요한 업무 범위 결정·실제 플랫폼 필수 승인·보안/개인정보 보호와 사용자 PR 리뷰는 유지한다. 플랫폼이 명시 거절한 MAT-290 승인 명령을 이 변경으로 우회하거나 재시도하지 않는다.

## 사용자에게 설명하는 산출물

상훈님이 읽는 PR, Linear/Plane 이슈, 보고서는 `.agents/docs/user-explanation.md`를 따른다. `explain-like-my-blog` 원본과 필요한 reference를 실제로 읽고 적용하며, 미설치·접근 불가라면 실행했다고 표현하지 않는다. 결과와 전후 변화부터 설명하고 이유·동작·검증/미검증 및 가능한 실제 캡처를 연결한다. 이관하는 제3자 원문은 보존하고 설명은 별도 구획에 둔다. 기존 ELI5 HTML은 별도 산출물이며 해당 스킬과 동일한 것으로 취급하지 않는다.
