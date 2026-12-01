# Mate Backend Harness

이 저장소의 작업 단위는 다음과 같다.

```text
1 Plane issue(MATEP-n) 또는 task key = 1 branch = 1 PR
```

PR은 독립적으로 merge, test, review, revert 가능한 최소 단위다. 작업은 origin/dev 기준 worktree에서 한다.

## PR 크기

사용자가 PR 코드를 직접 읽을 수 있도록 PR 하나의 변경량을 제한한다.

| `pr_type` | 상한(추가한 줄) |
| --- | --- |
| `feature`, `fix` | 약 1,000줄 |
| `refactor`, `harness`, `docs` | 약 400줄 |

- 삭제 줄, 생성 파일(`swagger-readonly/*.json`, lock 파일), 통째로 삭제한 파일은 세지 않는다.
- 넘으면 각각 단독 merge 가능한 PR로 나눈다. 앞 PR이 merge된 뒤 다음 PR을 origin/dev에서 시작한다.
- 나눌 수 없으면 plan에 `size_exception: <이유>`를 적고 PR 본문 첫 줄에 같은 이유를 밝힌다.
- `.agents/bin/workflow guard commit`이 이 상한을 검사한다.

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

## 작업 방식: pstack

작업은 pstack(`.agents/pstack/`, Claude Code용으로 수정한 원본 일부)을 따른다.

1. `.agents/pstack/skills/poteto-mode/SKILL.md`를 먼저 읽는다.
2. 작업에 맞는 플레이북을 고르고 기록한다.

```bash
.agents/bin/workflow feature            # 새 기능
.agents/bin/workflow bug-fix            # 버그 수정
.agents/bin/workflow refactoring        # 동작을 바꾸지 않는 구조 변경
.agents/bin/workflow perf-issue         # 성능
.agents/bin/workflow investigation      # 읽기 전용 조사
.agents/bin/workflow multi-phase-plan   # 여러 PR로 나눌 큰 작업의 계획
.agents/bin/workflow harness-maintenance
```

3. 플레이북 단계를 따른다. 코드 플레이북은 `.agents/local/plan.md`(git 추적 안 함)에 key와 `pr_type`을 둔다.

```text
plane_issue: MATEP-n            # 또는 task_key: TASK-YYYYMMDD-slug
pr_type: feature                # feature | fix | refactor | harness | docs (생략하면 플레이북 기준)
size_exception:                 # 상한을 넘길 때만 이유
```

4. 마지막은 pstack의 Opening a PR이다. commit 전 `.agents/bin/workflow guard commit`을 통과한다.

Mate 전용 스킬은 `.agents/skills/`에 있다(API 설계, Mate 규칙 점검, 보안, Spring 테스트). pstack과 이 문서가 충돌하면 이 문서를 따른다.

## 승인

- 사용자는 착수 범위(Plane 이슈·작업 지시서)와 merge를 결정한다.
- 승인된 범위 안의 설계 세부, 구현 단계, 테스트, 리뷰 반영, commit·push·PR은 단계별 승인 없이 진행한다.
- 범위·요구사항이 바뀌거나 코드로 답할 수 없는 결정이 생기면 그 결정만 모아 사용자에게 묻는다.
- merge, 배포, 실제 데이터 변경, 비밀정보·권한·보안 설정은 사용자 승인 없이 하지 않는다.

## 화면 증거

백엔드 변경도 사용자가 눈으로 확인할 수 있는 증거를 PR마다 남긴다.

- 임시 프론트(`mate-web-reference`) 화면을 변경된 백엔드에 연결해 캡처하거나 녹화한다. 증빙용 로그인은 테스트 코드의 합성 로그인을 쓰고 실제 계정·토큰은 쓰지 않는다.
- 캡처는 공유 Google Drive 폴더에 올리고(`.agents/bin/evidence-upload`), Plane 이슈 댓글과 PR 본문에는 링크만 둔다. 댓글에는 시나리오, 기대 → 실제 결과, 근거(요청·응답, 테스트 결과)를 쓴다.
- 흐름과 manifest 형식은 `.agents/docs/evidence.md`를 따른다. `guard commit`이 manifest를 검사한다.
- 화면으로 보여 줄 수 없으면 `mode: unavailable`과 실제 사유, 대체 검증을 남기고 PR 본문에 화면 미검증을 밝힌다. 하네스·문서 변경은 `unavailable`이 기본이다.

## 프로젝트 규칙

- 코드 규칙은 `.agents/rules/`를 따른다. Backend 코드는 `mate-api` 아래에 있다.
- 다른 Mate 저장소는 API·DTO·데이터 흐름 확인에 필요한 파일만 읽는다. 단, 화면 증거를 위한 `mate-web-reference` 변경은 그 저장소의 별도 branch·PR로 한다. `mate-frontend`는 수정하지 않는다.
- 현재 작업 밖의 사용자 변경을 되돌리거나 삭제하거나 일괄 포맷하지 않는다.
- 비밀값, 실제 환경값, access token, private payload를 읽거나 출력하거나 기록하지 않는다.
- 장기 문서 갱신이 필요하면 `../mate-docs/llms.md`에서 관련 문서를 찾아 `mate-docs` 저장소의 별도 PR로 갱신한다. 기본은 갱신하지 않음이다.
- branch와 PR 제목에는 Plane key(`MATEP-n`) 또는 task key를 넣는다. PR 본문에는 Plane 이슈 링크를 넣는다.
- 사용자에게 하는 설명은 결과와 전후 변화를 먼저, 실제 데이터 흐름과 근거를 그다음에 쓴다(`.agents/docs/user-explanation.md`).
