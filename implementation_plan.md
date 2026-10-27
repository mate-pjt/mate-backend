---
status: approved
readiness: ready
active_track: MAT-254-notification-delete
linear_issue: MAT-254
repository: mate-backend
---

# MAT-254 받은 알림 선택·계정 전체 삭제

## 최신 통합 기준 · 2026-10-28

Linear MAT-254의 10월 28일 보완과 기존 사용자 계속 진행 승인에 따라 현재 단계는 기존 기능의 최신 dev 통합과 migration 번호 조정이다. 별도 승인이 필요한 새 기능은 없다. 전체 전략과 coding step `notification-deletion-dev-integration`은 이 승인 근거로 workflow에 기록했다.
- 현재 base: `7b524c4bf8081554f4af2fbb616980d1510f8527` (MAT-277/278/279 테스트 배포 선행 완료). 최신 dev에는 V130, V130.1, V131, V132가 있고 V133은 비어 있음을 확인했다.
- 기존 미배포 삭제 migration을 내용 변경 없이 V133으로 이동하고 해당 Flyway 테스트 대상을 133으로 조정했다. 기존 V130~V132는 변경하지 않는다.
- 통합 전 tracked diff와 untracked 파일의 별도 백업은 `/private/tmp/MAT-254-before-dev-integration.patch`, `/private/tmp/MAT-254-untracked-before-dev-integration.tar`에 있다. 새 stash와 기존 `de406fdb265f3382909335587404aba921680a98`을 보존한다. 계획 충돌은 MAT-254 계획을 복원했다.
- 아래 10월 22~26일 V130 및 이전 base의 검증은 과거 기록이다. 최신 통합의 검증을 대체하지 않는다. 독립 TEST/REVIEW 및 전체 QC는 후속 단계다.
- V133은 nullable 열과 별도 부분 index를 추가하고 기존 INSERT/최초 읽음 신호를 유지한다. 구버전 INSERT/조회/읽음은 구조상 공존하지만 구버전은 삭제 표시를 무시한다. 삭제 기능 사용 전 모든 Backend 인스턴스를 새 버전으로 반영해야 하며, 삭제 후 binary만 구버전으로 되돌리면 삭제 알림이 재노출될 수 있다. 배포 모드나 Infra는 변경하지 않는다.

## 최신 통합 검증과 구현 self-audit · 2026-10-28

Focused 실행은 `.agents/bin/gradle-safe`와 Java 21, 격리 OrbStack PostgreSQL로 수행했다. 공통 잠금을 우회하거나 기존 container를 종료하지 않았다.
- `test` 지정 클래스: persistence 9, service 13, controller 25, 실제 HTTP integration 4, 관리자 전달 integration 14 = 65 PASS, 실패/오류 0. 별도 opt-in 브라우저 E2E 1건은 환경변수가 없어 SKIP이며 PASS에 포함하지 않는다.
- 최종 주석 점검에서 output port `findPage`의 미삭제 계약을 명시했다. 동작 변경 없는 주석 보완 후 `gradle-safe compileKotlin` 성공.
- `migrationTest --tests '*AccountNotificationRealtimeSignalMigrationTest'`: 12 PASS, 실패/오류/skip 0. Flyway는 V130, V130.1, V131, V132, V133 순서로 적용됐다.
- 첫 실행은 sandbox의 Gradle wrapper 캐시 접근 거부로 제품 코드 실행 전에 실패했다. 동일 명령을 승인된 접근으로 재실행해 성공했다. `git diff --check`와 workflow check를 확인한다.
- V133 파일 SHA-256 `ecf64a012fbd98bce0b9af953961ceafb6f923c81c8e18aa5248ee492ec01aeb`은 이동 전 백업과 일치한다. 기존 V130/130.1/131/132는 origin/dev 대비 차이가 없다.

| 항목 | 판정과 근거 |
|---|---|
| 승인 계약 | PASS: input port와 DTO/service/controller는 SELECTED 원본 1~1000 양수 ID, ALL, principal, 응답 및 no-store 계약을 유지한다. 해당 HTTP/service 검증 성공. |
| 범위 | PASS: notification 관련 port/service/adapter/DTO, V133, 관련 테스트 및 plan만 변경했다. 삭제 SQL 내용은 백업과 동일하다. |
| 책임 | PASS: DTO는 JSON 검증, service는 계정·요청·시간·거래 순서, output adapter는 조건부 SQL, trigger는 신호를 담당한다. |
| 의존 방향 | PASS: controller→input port, service→output port, jOOQ는 persistence adapter에 한정된다. |
| 데이터와 불변식 | PASS: 미삭제/계정 조건, 최초 시각, dedup 행과 관리자 FK, Long count 및 ALL snapshot을 코드와 관련 테스트로 확인했다. |
| 실패와 생명주기 | PASS: transaction 안 삭제와 집계, 경합 시 읽음 재확인, rollback/commit 신호와 잘못된 입력을 관련 검증으로 확인했다. |
| 외부·프레임워크 | PASS: Flyway와 jOOQ 생성, 실제 PostgreSQL 및 HTTP/Jackson 검증이 새 기준에서 성공했다. 실제 운영 OAuth 및 배포 환경은 범위 밖이다. |
| 함수 문서 | PASS: 아래 함수별 판정은 전체 주석 규칙의 comment-function-contract, comment-rule-ownership, comment-flow, comment-audit에 따른다. |
| 유지보수성 | PASS: 기존 port/Clock/transaction 패턴과 조건을 사용하며 새로운 의존성이나 관련 없는 변경이 없다. |
| 검증 무결성 | PASS: 선택한 경계의 65 PASS 및 migration 12 PASS는 실제 새 기준 실행 결과다. 브라우저 opt-in 1 SKIP과 과거 증거는 통과에 합산하지 않았다. |
| 잔여 위험 | PASS: 구버전 혼재·롤백 재노출, 독립 TEST/REVIEW, 전체 QC와 배포 환경 검증은 별도 인계한다. |

함수별 문서 판정: input port `findUnreadCount`, `findPage`, `markRead`, `delete`와 output port `countUnread`, `findPage`, `findById`, `markRead`, `deleteSelected`, `deleteAll`은 각 소유 계약에 결과·인자·필요한 실패를 기술해 PASS. persistence의 같은 이름 override는 상위 계약을 반복하지 않으며 `visibleForAccount`는 SQL 조건 이유를 기록해 PASS. service `delete`는 상위 계약과 본문의 검증→동일 시각 삭제→집계 순서로 PASS. controller `delete`는 HTTP 입력·인증·no-store 결과를 기술해 PASS. DTO `fromJson`은 입력·결과·실패를 기술해 PASS; private `invalid`는 단일 예외 변환이며 이름과 Nothing 반환으로 자명해 N/A. 변경 없는 `insert`, `countRows`, `toRecord`는 새 함수 계약 대상이 아니다. SQL trigger는 최초 전이와 commit 의미를 설명해 PASS.

장기 문서 영향 후보: 기존 inspect에서 받은 알림 삭제와 실시간 변경 신호 설명의 UPDATE_REQUIRED를 기록했다. 최종 판단과 문서 처리는 inspect에 인계한다.

## 승인과 기준

2026-10-22 사용자가 "아직 불러오지 않은 알림까지 전체 삭제"로 범위를 확정했고, 전체 설계와 첫 coding step에 "설계와 첫 단계 승인, 진행"으로 승인했다.
승인 원본은 mate-web-reference/work/notification-deletion-2026-10-22/design-draft.md다.
MAT-254 기존 2026-10-13/14 선택 ID 전용 범위는 이번 승인으로 확장된다.

현재 branch codex/MAT-254-notification-delete의 기존 clean worktree를 재사용한다.
최초 base: 2badb92f23279e1e6d159589653a926536ea2f73 (기존 MAT-267 merge 포함).
병합 검증 base: f3e8f8d55a4827230269d5a0e5f6da195deebd2d (2026-10-24 최신 origin/dev, MAT-270 포함).
primary MAT-233와 그 사용자 변경은 보존한다. 이 branch의 상속된 MAT-267 plan은 이 이슈 계획으로 교체한다.
최초 구현 승인에는 commit/push/PR/배포가 없었다. 2026-10-24 사용자가 “알림 삭제 다됐으면 병합해줘. 테스트 백엔드”라고 승인했으므로 전체 QC와 PR CI 통과를 조건으로 commit/push/PR 및 dev 병합·테스트 배포 확인을 진행한다. 운영 main과 실제 사용자 알림 삭제는 범위 밖이다.
별도 workflow별 대화창 원칙을 따르며 현재 사용자에게 승인받은 backend 구현 단계만 수행한다.

## goal

받은 알림의 선택 삭제와 아직 로드하지 않은 알림을 포함하는 계정 전체 삭제를 구현한다.
삭제 후 목록·총수·미확인 수·읽음·실시간 표시가 일치하고 중복 이벤트로 복원되지 않아야 한다.

## done_when

- 본인 미삭제 알림만 선택/전체 삭제된다.
- API는 인증 principal의 accountId만 사용한다.
- 목록/총수/미확인 수/읽음 대상에서 삭제 행이 제외된다.
- 반복 요청, 타인/없는/기삭제 ID는 추가 상태 변경이나 존재 여부 노출 없이 처리된다.
- 재발행으로 복원되지 않고 관리자 수신 이력, 구독, 초대 등 원본이 보존된다.
- commit 후 변경 신호, rollback 무효, 동시 읽음/삭제를 검증한다.
- 프론트가 사용할 계약과 테스트 증거를 인계한다. 프론트 제품 변경은 Backend slice에 섞지 않는다.

## non_goals

디자인, 구독 해제, 보존 기간 scheduler, 운영 main/운영 DB 변경, MAT-233 및 다른 이슈 변경. dev 전달을 위한 commit/push/PR은 2026-10-24 승인에 포함한다.

## 계약

POST /api/v1/me/notification-deletions
- SELECTED: {scope:"SELECTED",notificationIds:[11,12]}, 원래 입력 최대1000개, 양수 ID, 중복 정규화.
- ALL: {scope:"ALL"}, ID 목록 없음. SQL snapshot에 보이는 본인 미삭제 알림만 변경하고 그 이후 신규 알림은 남긴다.
- CommonResponse<{deletedCount,unreadCount}>, HTTP200, no-store.
- 한 batch는 한 transaction. 본인/미삭제 조건으로 UPDATE, 기삭제/타인/없는 ID는 no-op.
- nullable deleted_at은 서버의 injected Clock에서 가져온 시각이다.
- 삭제 행은 남아 unique(account_id,deduplication_key) 및 관리자 FK를 보존한다.
- 최초 deleted_at 전이만 기존 pg_notify/STOMP 변경 경로로 전달된다.

## 전체 구현 전략과 단계별 승인

처음에는 전체 전략과 step1을 승인했다. 이어서 사용자가 “백엔드 끝나면 프론트 연결까지 계속 진행해. 선택 삭제랑 전체 삭제 후 목록, 무한 스크롤, 미확인 개수까지 실제로 검증하고 디자인은 건드리지 마.”라고 남은 구현·연결·검증의 계속 진행을 명시적으로 승인했다. 같은 설계의 후속 단계에 이 승인을 적용하고, 각 단계 전 상세 전략을 보고하며 workflow의 step 상태를 분리한다.

1. notification-deletion-storage — 승인됨.
   - 새 migration V130, nullable deleted_at, 미삭제 목록/미확인 index.
   - port와 persistence의 선택/전체 삭제, 조회·읽음에서 제외.
   - 기존 deduplication row와 관리자 수신 이력 보존.
   - 최초 삭제 시 변경 신호, 재요청/rollback/replay/계정 격리 검증.
   - HTTP/controller/service 공개 계약은 이 step에서 추가하지 않는다.
2. notification-deletion-api — 위 계속 진행 승인에 포함. 첫 단계 검증 후 시작.
   - application command/result, active account/입력 검증, Clock/transaction, HTTP DTO/controller.
   - service/controller/security 계약 검증.
3. Backend self-audit 후 독립 test/review 및 프론트 인계.
   - 프론트는 기존 버튼·선택 상태로 API 연결, 1000개 batch, 늦은 응답 무효화,
     0페이지부터 기존 깊이 재조회, infinite scroll cursor, unread/header/popover 동기화.
   - 실패/재시도/계정 전환/합성 알림 E2E 검증은 후속 범위다.

## allowed_files

공통 prefix mate-api/src/main/java/kr/co/mate/mate_api/:
- application/port/out/notification/AccountNotificationPort.kt
- adapter/out/persistence/notification/AccountNotificationPersistenceAdapter.kt
- application/port/input/notification/AccountNotificationUseCases.kt (step2)
- application/service/notification/AccountNotificationService.kt (step2)
- adapter/input/web/notification/** (step2)
- mate-api/src/main/resources/db/migration/V133__account_notification_deletion.sql
- mate-api/src/test/**/notification/** 및 AccountNotificationPort 테스트 대역
- implementation_plan.md

생성 jOOQ는 migration에서 생성하고 수동 수정하지 않는다. 테스트 대역은 새 포트 메서드 적합성에 한정한다.

## risk_checks

선택/ALL 소유권, 기삭제/없는 ID, 반복/재발행, 관리자 FK/원본 보존,
읽음/삭제 경쟁, rollback, commit 후 신호, offset 이동, Long 집계,
계정 전환/늦은 응답, HTTP auth/입력/no-store.

## validation_commands

모든 Backend Gradle은 현재 repository root의 gradle-safe만 실행한다.
기존 draft의 MigrationTest selector는 저장소의 별도 migrationTest task로 바로잡았다. 검증 경계만 정정하며 제품 범위는 동일하다.

- JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe test --tests '*AccountNotificationPersistenceAdapterTest' -Pkotlin.daemon.jvmargs=-Xmx4g
- JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe migrationTest --tests '*AccountNotificationRealtimeSignalMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
- step2 focused: test --tests '*AccountNotificationServiceTest' --tests '*AccountNotificationControllerTest'
- git diff --check 및 workflow check
- 실제 로컬 의존 서버는 .agents/bin/dev-server만 사용. 실제 사용자 알림을 삭제하는 검증은 하지 않는다.

## step1 함수·계층 audit 및 증거

구현 후 실제 diff/함수와 focused validation 결과를 기록한다. 아직 구현/검증 완료가 아니다.

### 저장 계층 함수 점검 (실행 검증 대기)

- countUnread/findPage/findById/markRead: 소유 output port의 계약에 삭제 제외 의미를 기록하고 adapter가 deleted_at IS NULL SQL로 집행한다. application-defined override이므로 중복 KDoc 생략.
- deleteSelected/deleteAll: output port에 입력/실제 변경 수/타인·없는·기삭제·빈 집합/snapshot 의미를 문서화했다. adapter는 조건부 UPDATE만 담당한다.
- visibleForAccount: 계정과 미삭제 조건의 SQL 결합 이유를 private 함수에 기록했다.
- insert/countRows/toRecord: 동작은 유지. unique row와 Long count는 보존하며 mapper에 삭제 정보를 외부로 추가 노출하지 않는다.
- V130: deleted_at 의미와 행/FK/dedup 보존, index 조건, 최초 삭제·commit 후 신호의 SQL 이유를 기록했다.

환경 진단: 기본 /var/run/docker.sock symlink 대상이 없고 실제 Docker CLI context는 OrbStack이다. DOCKER_HOST=unix:///Users/sanghoon/.orbstack/run/docker.sock과 TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock으로 합성 PostgreSQL 검증을 실행했다. 기본 소켓이나 공유 lock은 변경하지 않았다.

### step1 결과

- kr.co.mate.mate_api.adapter.out.persistence.notification.AccountNotificationPersistenceAdapterTest: tests=9, failures=0, errors=0, skipped=0
- kr.co.mate.mate_api.adapter.out.persistence.notification.AccountNotificationRealtimeSignalMigrationTest: tests=12, failures=0, errors=0, skipped=0

실제 PostgreSQL에서 SELECTED/ALL, 미로딩45건, 소유권, tombstone/replay, 읽음 제외, 반복, rollback과 commit 신호 검증 PASS. 목록·집계 Long 계약 유지. 경로는 승인 범위와 일치하며 git diff --check PASS. API 공개와 HTTP/서비스 검증은 다음 단계다.

## 최종 구현 self-audit — 2026-10-22

사용자의 후속 계속 진행 승인에 따라 API·Frontend 연결·격리 브라우저 검증까지 수행했다. UI 디자인은 변경하지 않았다.
Backend 현재 branch의 승인 파일만 변경했고 primary MAT-233/타인 worktree/사용자 알림은 보존했다.

| 항목 | 판정과 실제 근거 |
|---|---|
| Approved contract | PASS. SELECTED/ALL, V130 tombstone, 인증 principal, strict JSON/1000 상한, 실제 deletedCount/unreadCount, no-store. 아래 실제 HTTP/DB와 브라우저 증거 참조. |
| Scope | PASS. 계획의 알림 port/service/controller/DTO/migration/tests/plan만 변경. 포맷은 변경 Kotlin 경로를 명시한 임시 init script로 한정. |
| Responsibilities | PASS. HTTP DTO는 JSON 형식, service는 계정·범위 검증/Clock/transaction, output adapter는 조건부 SQL, DB trigger는 commit 알림만 소유. |
| Dependency direction | PASS. jOOQ는 output adapter 내부이며 ArchitectureTest 19개 통과. |
| Data and invariants | PASS. own/deleted 조건, dedup 보존, Long count, 관리자 수신 FK 보존. ALL은 호출마다 현재 SQL snapshot이며 기삭제 행의 최초 시각은 바꾸지 않는다. 이후 새 알림은 다음 ALL 호출의 대상이 될 수 있다. |
| Failure and lifecycle | PASS. rollback 신호 없음, 실제 pg_blocking_pids로 확인한 삭제 뒤 읽음 재검사, strict 400/401/404, UI 실패 선택 유지·부분 batch 재시도·늦은 응답 폐기·계정 전환 격리. |
| External/framework | PASS. 실제 Flyway+jOOQ/PostgreSQL과 Jackson3/HTTP/CORS 경로를 실행. 실수/문자열/boolean/null/overflow/unknown enum/body는 400. |
| Function documentation | PASS. 아래 함수별 소유 위치 대조. comment-function-contract/rule-ownership/flow/audit 적용. |
| Maintainability | PASS. 기존 CommonResponse/port/Clock/transaction/REST resync 패턴 재사용. 새 dependency·범용 abstraction 없음. |
| Validation integrity | PASS. Backend normal69 + migration12 + 별도 browser1 = 고유82개 PASS, 실패/오류/skip0. Frontend 관련24개 PASS, 타입/lint/diff 검사 PASS. 실제 서버 인증 주체만 합성 대역이며 제품 인증을 검증했다고 하지 않는다. |
| Residual risk | N/A(구현 미해결 결함 없음). 공유 Backend의 V130+앱 반영, 실제 OAuth/운영 계정·실시간 WS 전체 왕복, 전체 clean build/coverage QC, commit/push/PR/배포는 미실행이며 완료 주장에 포함하지 않는다. |

### 함수별 주석 판정

- Output port countUnread/findPage/findById/markRead: PASS. 삭제 제외의 관찰 결과를 포트가 소유. adapter override는 동일 계약이므로 KDoc 중복을 생략했다.
- Output port deleteSelected/deleteAll: PASS. param/return·0/빈 선택·기삭제/타인/없는 ID·SQL snapshot 의미를 한국어 KDoc에 기록. adapter는 같은 계약을 집행하므로 중복 생략.
- Adapter visibleForAccount: PASS. private SQL 조건 결합의 이유 주석. countRows/toRecord/insert는 의미 변경 없음.
- Input port findUnreadCount/findPage/markRead/delete: PASS. 미삭제 조회와 삭제 대상 읽음 실패, 삭제 재처리·ALL의 시점·입력/반환/실패 계약을 소유한다.
- Service delete: PASS. input port override로 계약 중복 생략, 본문에 활성 계정/범위 확인 → Clock 삭제 → 같은 거래의 개수 확인 흐름과 이유를 기록.
- Controller delete: PASS. HTTP JSON/인증 주체/no-store 입력·반환 KDoc. 업무 실패 정책은 input port에 둔다.
- Request.fromJson: PASS. 공개 factory의 param/return/throws 및 coercion 거절 책임을 문서화.
- Request.invalid: N/A. private 단일 MateException 변환으로 이름/반환 Nothing에서 부작용이 자명하고 독립 정책이 없다.
- V130 notify_account_notification_changed: PASS. 행/FK/dedup 보존, 최초 전이/commit 의미의 SQL 주석.

### 최종 검증과 실행 결과

- AccountNotificationPersistenceAdapterTest 9, AccountNotificationServiceTest 13, AccountNotificationControllerTest 25,
  실제 HTTP/읽음 잠금 Integration 2, 관리자 FK/replay Integration 1, ArchitectureTest19 = normal69 PASS.
- AccountNotificationRealtimeSignalMigrationTest12 PASS. migration SQL은 이후 변경하지 않았다.
- browserE2EWithDisposablePostgres1 PASS. 격리 실제 HTTP 서버와 PostgreSQL에서 브라우저 선택2건 삭제/20건 보충,
  중복 없는40건 스크롤, 미로딩3건 포함 남은43건 전체 삭제, 헤더30→28→0과 팝오버 빈 상태,
  DB 본인45 tombstone/타인3 보존/중복 사건 복원 없음 확인.
- Frontend: 관련24개 PASS. 1100개 명시적 선택의 1000/100 분할과 부분 실패 재시도 포함.
- TypeScript noEmit, 변경 production 경로 ESLint, 양 저장소 diff --check PASS.
- ktlintFormat은 현재 이슈의 변경 Kotlin 파일만 지정해 PASS. 새 합성 SQL 줄 길이를 분리했으며 전체 파일 포맷은 하지 않았다.
- 처음 sandbox 캐시 접근과 끊어진 기본 Docker socket은 실행 환경 실패였다. OrbStack 소켓으로 해결했다.
  API parser의 JsonNode.map 충돌은 인덱스 순회로 수정하고 같은 경계 검증을 통과했다.

지속 증거: mate-web-reference/work/notification-deletion-2026-10-22/verification.md, verification.json,
browser-proof.json, browser-selected.png, browser-all-deleted.png, backend-evidence/*.xml.
Frontend 변경은 별도 repository의 사용자 승인 기능 범위로 수행했으며 Backend commit에 포함하지 않는다.

배포 순서 인계: Backend V130과 모든 앱 인스턴스 반영 후 Frontend 삭제 공개. 구 binary는 deleted_at을 필터하지 않으므로
기능 사용 후 구 binary만 단순 rollback하면 삭제 알림이 보일 수 있다. 실제 배포/rollback 실행은 하지 않았다.

## 독립 점검 후 검증 보완

사용자의 "실제로 검증하고 ... 계속 진행" 승인 범위에서 notification-deletion-validation 단계를 수행한다.
독립 테스트/리뷰는 공통 P2 오류 안내 1건을 찾았다. Frontend에서 delete/refresh 오류를 구분해 재조회 성공 시 refresh 안내만 제거하고 회귀 assertion을 추가했다.
P0/P1 제품 결함은 보고되지 않았으나 HTTP 실제 1000/1001 경계와 ALL 실행 중 INSERT, 실제 provider+WebSocket 연결에 증거 공백이 있어 관련 테스트를 추가한다. 제품 API/DB/디자인 범위는 바꾸지 않는다.
예상 경로는 기존 AccountNotificationDeletionIntegrationTest, Frontend 알림 테스트/목 오류 시나리오/기록이다.
focused validation은 해당 IntegrationTest 두 새 메서드와 기존 일회용 server를 사용하는 Node React/실제 STOMP round trip, Frontend 관련 회귀/type/lint다.

### 검증 보완 최종 결과

- 실제 HTTP1000 허용/1001 거절과 ALL row-lock 대기 중 새 INSERT commit/다음 ALL 재호출: 추가2개 PASS.
- Frontend regular26 PASS, 독립 리뷰 P2를 수정하고 재조회 성공 후 alert0 assertion 및 목 브라우저39건/경고0/재시도0 확인.
- 실제 AlarmPageClient + NotificationRealtimeProvider + STOMP client + WebSocket + Backend PostgreSQL/REST 왕복: Node React integration1 PASS.
  외부 SELECTED2 삭제의 commit 신호가 user queue를 통해 REST 재동기화를 유발한 후 UI ALL43 삭제까지30→28→0 수렴.
  인증 principal만 합성. 원래 브라우저 검증은 provider override지만 이 후속 테스트는 실제 provider/transport를 사용했다.
- Backend 고유84 PASS(기존82+새경계/동시성2), Frontend27 PASS(regular26+실시간1). 실패/오류/skip0.
- 빈 타입/lint 로그와 별도로 checks.json에서 각 종료코드0을 보존했다. 양 저장소 diff 검사 PASS.
- 실시간 첫 시도는 재조회 중간 상태를 완료로 검사한 테스트 대기 조건 결함이었다. 최종 빈 화면까지 기다려 재실행 PASS.
  재시작 때 Gradle UP-TO-DATE는 실행 증거로 세지 않았고 test --rerun으로 실제 일회용 서버를 실행했다.
- 독립 테스트/리뷰 대화는 결과 수집 후 아카이브. P0/P1 제품 finding0, P2 1건은 수정/재검증으로 닫았다.

최종 self-audit의 승인 범위·책임·데이터·실패·프레임워크·주석·검증 항목은 위 보완 후에도 PASS이며 새 Backend production 변경은 없다.
잔여는 공유 환경 반영/운영 OAuth/배포 환경 왕복/inspect full QC/commit·push·PR·배포로, 이번 기능 구현·격리 검증과 구분한다.


## Inspect 병합 준비 · 2026-10-24

- 사용자 승인: 기능 검증 통과 시 테스트 Backend dev로 병합. 운영 main 제외.
- 최신 origin/dev MAT-270을 fast-forward 반영했다. 충돌은 이슈별 implementation_plan.md뿐이며 MAT-254 계획을 유지했다. 제품 코드 충돌과 V130 번호 충돌은 없다. 복구용 stash de406fdb265f3382909335587404aba921680a98을 보존했다.
- scope_violation: 0. 실제 diff는 알림 controller/DTO, input/output port, service/persistence, V130, 관련 알림·관리자 전달 테스트와 계획뿐이다. 관리자 테스트는 기존 발송 수신 FK와 중복 재처리 보존을 검증하는 허용 테스트다.
- 최종 QC: gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g 실행 중. 결과는 완료 후 PR/Linear에 기록한다.
- Wiki Update Check: UPDATE_REQUIRED. 사용자 삭제는 공고 알림 등록 해제와 독립이며, 받은 알림의 최초 삭제도 commit 후 REST 재조회 신호가 된다는 장기 실행 규칙이 추가된다. 기존 docs/architecture/account-notification-realtime.md의 INSERT/최초 읽음만 적힌 흐름은 변경 종류를 불완전하게 설명한다. docs/domain/notification/overview.md에 사용자 삭제와 구독/재처리 보존 경계를 짧게 연결할 필요가 있다. code/test/OpenAPI만으로는 여러 Backend 인스턴스와 Web의 원본·신호 책임을 함께 설명하지 못한다.
- 문서 갱신은 보류한다. mate-docs에 다른 작업의 미완료 변경이 있으며 해당 실시간 문서도 수정 중이다. inspect 규칙에 따라 기존 변경을 덮어쓰거나 Backend PR에 섞지 않는다. Linear/PR에 문서 보류 근거를 남긴다.
- 독립 test/review의 P0/P1 제품 finding 0, P2 오류 복구 안내는 Frontend 수정과 재검증으로 해소. 기존 Backend84/Frontend27 검증은 이번 full QC와 구별한다.

## 독립 TEST matrix와 결과 · 2026-10-28

- 기준: HEAD `7b524c4bf8081554f4af2fbb616980d1510f8527` + 이 이슈의 미커밋 diff. Linear MAT-254는 In Progress이며 10월 22일 ALL 확장 계약을 직접 확인했다. 이 대화에 전달된 사용자의 구현·프론트 연결·실제 검증 계속 진행 승인을 matrix와 각 테스트 그룹 승인 근거로 적용했다. workflow `approve matrix notification-deletion-independent`와 edit guard 통과. 실제 사용자 DB/서버는 사용하지 않았다.
- QA: 제품 객체와 PostgreSQL/HTTP 경계는 실제로 실행하고 인증 주체는 합성한다. 브라우저 opt-in은 실행하지 않았다. 전체 구버전 binary는 실행하지 않았고 아래 호환성은 명시된 구 SQL 수준이다.

| 위험 / 반례·경계 | 실제 assertion과 결과 |
|---|---|
| SELECTED 소유권·원본 입력 1~1000·양수·중복 | 실제 HTTP 1000 중복 ID는 1개 삭제, 1001개는 400 및 행 보존. Controller의 비정수·범위·잘못된 키/형식과 비인증, service 정규화 및 미활성 계정 검사 PASS. |
| ALL 미로딩·SQL snapshot | 45개 중 첫 20개만 읽고 ALL 45개 삭제. 실제 UPDATE가 row lock 대기하는 동안 commit된 새 행은 남고 다음 ALL에서 삭제 PASS. 타인 행 보존. |
| 재요청·재발행·조회·읽음 | 타인/없는/기삭제는 no-op, 최초 deleted_at 유지, 중복 사건 삽입 불가, 목록/미확인 집계/읽음 대상 제외, 실제 HTTP 404 및 반복 ALL 0 PASS. count bigint는 mock JDBC 결과의 Long 변환 검증이며 대량 실제 행 생성은 아님. |
| 관리자 FK·원본·격리 | 관리자 전달 재처리 후 기존 notification row, 수신 이력 및 unread 0 assertion PASS. 132→133 시험에서 기존 read_at과 실제 관리자 recipient의 notification_id 보존 PASS. |
| rollback·신호·경합 | 삭제 rollback 후 행 보존 및 신호 없음, commit 전 없음/commit 후 계정 신호/반복 없음 PASS. 삭제 row lock 뒤 읽음 UPDATE가 실제 차단됐다가 조건 재검사로 false, read_at NULL 유지 PASS. |
| 인증·입력·캐시 | MockMvc 비인증 401, 부정 입력 거절 및 principal 사용; 실제 HTTP 응답 no-store 및 개수 PASS. 실제 OAuth는 범위 밖. |
| 132→133·구 SQL 공존 | 132에서 읽음 행·관리자 FK 생성, 133 적용 뒤 행/read/FK와 중복 key 유지, 구 SQL INSERT·SELECT·markRead와 trigger 신호 및 신 SQL delete/미삭제 조회 PASS. 구 SELECT는 삭제 후에도 2개를 보고 새 조회는 1개를 보는 경계까지 확인. 모든 앱 반영 전 삭제 사용과 사용 후 binary-only rollback은 재노출 가능. 배포 방식/Infra 변경 없음. |

- 실제 실행: Java 21, OrbStack socket, `.agents/bin/gradle-safe migrationTest --tests '*AccountNotificationRealtimeSignalMigrationTest' --rerun-tasks -Pkotlin.daemon.jvmargs=-Xmx4g` → 13 실행, 실패/오류/skip 0. 새 upgrade assertion 포함. 첫 샌드박스 실행은 Gradle 캐시 lock 접근 거부로 테스트 시작 전 실패했고, 권한이 허용된 동일 wrapper로 재실행했다.
- `.agents/bin/gradle-safe test --rerun --tests '*AccountNotificationPersistenceAdapterTest' --tests '*AccountNotificationServiceTest' --tests '*AccountNotificationControllerTest' --tests '*AccountNotificationDeletionIntegrationTest' --tests '*AdminNotificationDeliveryIntegrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g` → test task 실제 실행: 65 PASS (각 9/13/25/4/14), 실패/오류 0. 별도 browserE2EWithDisposablePostgres 1 SKIP; 합산하지 않음. 선행 compile UP-TO-DATE는 테스트 통과로 계산하지 않음.
- 독립 finding: 제품 P0/P1 없음. 기존 migration suite가 빈 DB에서 133으로 시작해 populated 132 upgrade와 구 SQL 공존을 직접 검증하지 않는 공백을 발견하여 `AccountNotificationRealtimeSignalMigrationTest`에 격리 fixture/assertion 추가 후 실행했다. 서비스 재조회는 거래 내 현재값이며 동시 새 INSERT 이후의 향후 수와 동일하다고 주장하지 않는다.
- inspect 인계: 전체 QC는 총괄 소유, 예시 명령 `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`; 이번 focused 검증과 구분한다. 실제 OAuth, 전체 구 binary, opt-in 브라우저, 외부 배포 환경 검증은 미실행. 전체 롤아웃 선행 및 binary-only rollback 재노출 경계 유지. 독립 REVIEW에서 diff와 증거 재판단.
- 파일 SHA-256 (계획 파일 제외; 검증 시점):

```text
be9d5c5c9c5321ebb82b2eb9e448ea2eba66435555775de024e4317086573c2e  mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/notification/AccountNotificationController.kt
76acfc0a4d555cd24b15780f81e43103460caeeda629e0184cdd49647ea23626  mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/notification/AccountNotificationPersistenceAdapter.kt
905cc27412084be8ce2456570448cb7c2fe96907dc9634b556025ff875f708e9  mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/notification/AccountNotificationUseCases.kt
dc6c46033ecaff1e89a92bc6f7875965e8dc5c297b06dea1d121091c3003660f  mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/notification/AccountNotificationPort.kt
b8ca32944566478d4bc5e18da7fe9a12a49b9799d4b6cd195b007fee8c040b18  mate-api/src/main/java/kr/co/mate/mate_api/application/service/notification/AccountNotificationService.kt
4f7546775343b989c8719904ca402ddb89f0e48dec48621717206574739a0805  mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/notification/AccountNotificationControllerTest.kt
80c046ba2603022690f7cf31f0aa755e0b6b5bad26ea3e9a91aed752a0b94172  mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/adminnotification/AdminNotificationDeliveryIntegrationTest.kt
39b3c5dd548f1e438425a3a748e3fedfa441e2464fac0e04f8106aacd9a0d120  mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/notification/AccountNotificationPersistenceAdapterTest.kt
b81520ba7d5597483ec194b9972b8626c41b57d68ece47700f288b1a4c762e76  mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/notification/AccountNotificationRealtimeSignalMigrationTest.kt
e869f42844bf2cfd5db0c41677b95d097b7a09f6badf4bb72d0a30124ef308b2  mate-api/src/test/java/kr/co/mate/mate_api/application/service/notification/AccountNotificationServiceTest.kt
98dc9f621b24a85d6be1e4839dc68be9cf64e2bcba7547324433f7355ae9edfd  mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/notification/AccountNotificationDeletionRequest.kt
ecf64a012fbd98bce0b9af953961ceafb6f923c81c8e18aa5248ee492ec01aeb  mate-api/src/main/resources/db/migration/V133__account_notification_deletion.sql
6f05d723d445d70636ace187387e64cd16a18f70300f025b401a2f445d7770d4  mate-api/src/test/java/kr/co/mate/mate_api/adapter/input/web/notification/AccountNotificationDeletionIntegrationTest.kt
```

### 독립 TEST 형식 수정 후 재검증 · 2026-10-28

- 총괄 전체 QC에서 일반 5751건(기존 skip 5), migration 303건은 실패·오류 0이었으나 `ktlintTestSourceSetCheck`가 이 TEST에서 추가한 migration 테스트 구간의 형식 오류 69건으로 실패했다. 보고서 기준 argument-list wrapping 46, chain 10, max-line-length 6, wrapping 4, multiline wrapping 3. 제품 동작 실패는 아니다.
- 기존 계속 검증·수정 승인과 `notification-deletion-independent` matrix 및 edit guard에 따라 해당 테스트 파일의 추가 구간만 formatter로 수정했다. 수정 전후 문자열을 포함한 토큰 비교에서 공백과 Kotlin 말미 쉼표를 제외한 1853개 토큰이 일치했고 대상 구간 전후는 바이트 동일하다. SQL·assertion·기대값·대기시간·검증대상 변경 없음.
- 해당 파일만 지정한 임시 Gradle init script로 `ktlintTestSourceSetCheck --rerun`을 수정 전 재현(실패), 수정 후 재실행(성공). `.agents/bin/gradle-safe migrationTest --rerun --tests '*AccountNotificationRealtimeSignalMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`는 test task 실제 실행, 13건 PASS, 실패/오류/skip 0. Java 21 및 격리 OrbStack socket 사용. compile 등 UP-TO-DATE는 실행으로 세지 않음.
- 테스트 파일 SHA-256: 이전 `b81520ba7d5597483ec194b9972b8626c41b57d68ece47700f288b1a4c762e76`, 현재 `9603481b807a3398f48ae12a9a8abbc1b4e0edd652f2a73f65bb5e7099d6824a`. 위 독립 TEST 표의 이전 해시는 당시 스냅샷이며 이 값으로 대체한다. V133과 제품 파일은 수정하지 않았다. 전체 QC 재실행은 총괄 inspect에 인계한다.

### 독립 REVIEW 형식 수정 재검토 · 2026-10-28

- 기준 HEAD `7b524c4bf8081554f4af2fbb616980d1510f8527`과 현재 미커밋 변경. 제품 및 V133의 해시는 독립 TEST 기록과 전부 일치하므로 이전 독립 REVIEW의 제품 결론을 유지한다.
- `/private/tmp/mat254-migration-before-format.kt`의 SHA-256 `b81520ba7d5597483ec194b9972b8626c41b57d68ece47700f288b1a4c762e76`은 이전 기록과 일치하며 현재 테스트 파일은 `9603481b807a3398f48ae12a9a8abbc1b4e0edd652f2a73f65bb5e7099d6824a`다. 실제 diff는 132→133 테스트 및 그 helper의 형식 변경이다. 변경 구간 앞뒤는 바이트 동일하고 독립 비교의 문자열 리터럴 75개와 말미 쉼표를 제외한 토큰 1862개가 순서까지 일치한다. 토큰 수는 TEST의 1853과 비교 방식이 다르므로 그 숫자 자체를 재현했다고 주장하지 않는다. SQL, assertion, 기대값, 대기시간과 정상·실패 경계의 변경은 발견하지 못했다.
- 현재 migration XML은 upgrade 테스트를 포함해 13 실행, 실패·오류·skip 0을 보여준다. 전체 QC 첫 실행의 기록은 test 5751 중 skip 5, migration 303, 실패·오류 0이나 ktlint 실패로 전체 빌드 exit 1이다. 수정 후 좁은 lint 성공은 TEST 기록이며 이 REVIEW에서 명령을 재실행하지 않았다.
- 후속 finding: P0 0, P1 0, 미해결 P2 0. 전체 QC 재실행과 최종 inspect는 총괄에 인계한다. 실제 OAuth·새 기준 브라우저 E2E·성능·전체 구버전 binary는 검증 완료로 간주하지 않는다. 전체 Backend 반영 전 삭제 사용과 사용 후 binary-only rollback은 삭제 알림을 재노출할 수 있다.
