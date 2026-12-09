# Mate Backend Harness

이 저장소의 작업 단위는 다음과 같다.

```text
1 Plane issue(MATEP-n) 또는 task key = 1 branch = 1 PR
```

PR은 독립적으로 merge, test, review, revert 가능한 최소 단위다. 작업은 origin/dev 기준 worktree에서 한다.

규칙은 이 파일에만 쓴다. `CLAUDE.md`는 Claude Code가 이 파일을 읽도록 `@AGENTS.md` 한 줄만 둔다.

## 언어

- 사람이 읽는 글은 한국어로 쓴다: commit 메시지, PR 제목·본문, 리뷰 답글, Plane 이슈·댓글, 작업 보고, 코드 주석·docstring, 문서.
- 코드 식별자, 명령어, 경로, 로그·오류 원문, 외부 고유명사, commit 접두사(`feat:`, `fix:` 등)는 원문 그대로 둔다.
- 영어로 된 플레이북(pstack 등)이나 도구 출력을 따를 때도 산출물은 한국어로 쓴다.

## 기록 위치

- API 계약(요청·응답·오류)은 백엔드 Swagger(사용자 API는 `swagger-readonly/app.json`, 관리자 API는 `swagger-readonly/admin.json`)에 남긴다. API를 바꾸면 Swagger는 같은 PR에서 항상 갱신한다.
  - PR 본문 근거(화면 증거)에 바뀐 API마다 Swagger 문서 화면을 넣는다. 이 PR 코드의 `swagger-readonly/reader.html`을 `AppReferenceController.render`와 같은 치환(사용자 API는 `app.json`과 `screen-guides.json`, 관리자 API는 `admin.json`과 `null`)으로 브라우저에 띄워 `#api/<소문자 method>/<URL 인코딩한 경로>` 화면을 캡처하고, `.agents/bin/evidence-upload`로 Drive에 올린 링크를 넣는다. 테스트 서버 링크(`https://api-test.mate-bid.com/swagger-ui/index.html#api/...`)는 dev merge·배포 뒤에야 반영되므로 보조로만 둔다.
- 이슈와 진행 상황, 작업 근거(시나리오·결과·증거 링크)는 Plane에 남긴다.
- `mate-docs`는 도메인 의미, 시스템 구조, 결정 이유(ADR)처럼 오래 가는 지식만 다룬다. API가 바뀌었다는 이유만으로 고치지 않고, 변경 때문에 기존 문서·ADR의 설명이 실제와 달라질 때만 그 부분을 고친다. 고칠 문서는 `../mate-docs/llms.md`에서 찾고, `mate-docs` 저장소의 별도 PR로 고친다.
- PR 리뷰 봇: mate-pjt/agent-tools. 이 저장소의 리뷰 기준·위험도·렌즈는 .agents/review/에 있고, 바꾸면 사람이 merge한다.

## PR 크기

사용자가 PR 코드를 직접 읽을 수 있도록 PR 하나의 제품 코드 변경량을 제한한다.

| `pr_type` | 상한(제품 코드 추가 줄) |
| --- | --- |
| `feature`, `fix` | 약 1,000줄 |
| `refactor`, `harness`, `docs` | 약 400줄 |

- 삭제 줄, 테스트 코드(`src/test/**`, `tests/**`, `*Test.kt`, `*.test.mjs`·`*.spec.ts`, 하네스 `*-test` 스크립트), 생성 파일(`swagger-readonly/*.json`, lock 파일), 통째로 삭제한 파일은 세지 않는다.
- 넘으면 각각 단독 merge 가능한 PR로 나눈다. 앞 PR이 merge된 뒤 다음 PR을 origin/dev에서 시작한다.
- 나눌 수 없으면 사용자에게 묻는다. 승인받으면 plan에 `size_exception: <이유>`와 `size_exception_approved_by: <사용자 승인 링크 https://...>`를 적고 PR 본문 첫 줄에 이유와 링크를 밝힌다. 승인 링크가 없으면 guard가 commit을 막는다.
- `.agents/bin/workflow guard commit`이 이 상한을 검사한다.

## Machine-wide Gradle gate

- 모든 Backend Gradle 명령은 repository root의 `.agents/bin/gradle-safe <args...>`로 실행한다. `mate-api/gradlew`를 직접 실행하지 않는다. compile과 code generation도 Testcontainers를 띄울 수 있어 예외가 아니다.
- gradle-safe는 머신 공통 잠금 파일(`MATE_BACKEND_GRADLE_LOCK_DIR`, 기본 `/tmp/mate-backend-gradle-testcontainers.lock`)에 `flock`을 걸어 Gradle을 한 번에 하나만 실행한다. 다른 실행이 있으면 기다린다(기본 1시간, `MATE_BACKEND_GRADLE_LOCK_TIMEOUT`).
- 잠금은 실행하던 프로세스가 끝나거나 죽으면 운영체제가 자동으로 푼다. 잠금 파일·Gradle worker·Ryuk·PostgreSQL 컨테이너를 손으로 지우거나 종료하지 않는다.
- 메모리가 12GB 미만인 머신(mate-dev)에서는 저메모리 모드가 자동으로 켜진다: 테스트 JVM 1개, 실행 뒤 Gradle·Kotlin 데몬 정리. `MATE_GRADLE_LOW_MEMORY=0|1`로 강제할 수 있다. CI에는 영향이 없다.
- `flock`이 필요하다(Ubuntu 기본 포함, macOS는 `brew install flock`). 없으면 실행을 거절하며 직접 Gradle로 우회하지 않는다.
- Admin·Frontend 개발용 장기 실행 Backend 서버는 `gradle-safe bootRun`으로 띄우지 않는다. `.agents/bin/dev-server`로 잠금 안에서 JAR만 빌드한 뒤 잠금 밖에서 실행한다.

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
size_exception_approved_by:     # 예외를 승인한 사용자 링크(https://...)
```

4. 마지막은 pstack의 Opening a PR이다. commit 전 `.agents/bin/workflow guard commit`을 통과한다. PR 본문은 pstack의 영문 제목 대신 `.github/pull_request_template.md` 틀(왜 바꿨나요 / 무엇이 바뀌나요 / 바뀌지 않는 것 / 확인한 방법 / 화면 증거 / 조심할 점)로, 짧은 문장과 항목으로 나눠 읽기 쉽게 채운다.

Mate 전용 스킬은 `.agents/skills/`에 있다(API 설계, Mate 규칙 점검, 보안, Spring 테스트). pstack과 이 문서가 충돌하면 이 문서를 따른다.

## 승인

- 사용자는 착수 범위(Plane 이슈·작업 지시서)와 merge를 결정한다. Plane 이슈를 새로 쓰거나 고칠 때는 `.agents/docs/user-explanation.md`의 이슈 틀을 쓴다.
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
- branch와 PR 제목에는 Plane key(`MATEP-n`) 또는 task key를 넣는다. PR 본문에는 Plane 이슈 링크를 넣는다.
- 사용자에게 하는 설명은 결과와 전후 변화를 먼저, 실제 데이터 흐름과 근거를 그다음에 쓴다(`.agents/docs/user-explanation.md`).

## 반복 실수는 검사로 막는다

- 같은 지적(사용자·리뷰)이 두 번 나오면 `.agents/pstack/skills/correct/SKILL.md`대로 가장 높은 단계에서 막는다: 아키텍처 → 타입 → lint·테스트(오류 메시지에 고치는 방법) → 문서. 새 검사는 실제 과거 실수에서 실패하는지 확인한다.
- 이미 흔한 패턴은 지금 있는 위반을 얼려 두고 새로 늘어나는 것만 실패시킨다. 얼린 목록을 늘리거나 검사를 끄는 변경은 사용자 확인이 필요하다.
- 아래 표에 규칙과 강제 수단을 함께 둔다. 강제 수단이 없는 규칙이 다시 어겨지면 같은 변경에서 검사로 올린다. 실수가 일어날 수 없게 되면 그 줄을 지운다.

| 규칙 | 강제 수단 |
| --- | --- |
| 계층 의존 방향 중 `ArchitectureTest`에 규칙이 있는 방향(input adapter ↛ 출력 쪽, service ↛ adapter·jOOQ, adapter·port ↛ application.service 등). input adapter ↛ 출력 쪽과 adapter·port ↛ service는 지금 있는 위반을 얼려 두고 새 위반만 실패하고, 나머지는 예외 없이 실패한다. 나머지 방향은 아직 검사 없음 | `ArchitectureTest` (CI) |
| 코드 안에 패키지 전체 경로를 쓰지 않고 import한다(이름이 겹치면 import 별칭). 일괄 정리는 `.agents/bin/fqn-to-imports` | `SourceConventionTest` (CI) |
| 코드 포맷 | ktlint (CI) |
| PR 크기 상한과 예외 승인 링크, branch·key 일치, 화면 증거 | `.agents/bin/workflow guard commit` |
| Backend Gradle은 한 번에 하나 | `.agents/bin/gradle-safe` (flock) |
| 입력 adapter는 조회·핵심 분기를 application service로 넘긴다 | 없음(판단 필요) — AI 리뷰 |
