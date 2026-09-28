---
status: approved
readiness: ready
active_track: MAT-234-oauth-frontend-return
linear_issue: MAT-234
repository: mate-backend
parent_issue: none
---

# MAT-234 두 프론트의 Google 로그인 복귀 — 승인된 설계

## 2026-09-28 추가 승인: 같은 시도 쿠키로 신규 가입 완료

사용자가 로그인 시작 쿠키를 신규 가입 완료까지 재사용하는 설명과 Path=/api/v1/auth 변경을 확인하고
"좋아 그렇게 하자"로 승인했다. 전체 전략과 기능 단위 coding step은 `oauth-attempt-signup-completion`이다.
이 계약은 아래의 신규 가입 고정 쿠키 유지·격리 미완료 기록을 대체한다.

- Google 콜백은 신규 가입 후보의 ID를 로그인 flowId로 저장하고 기존 binding digest와 returnOrigin을 복사한다.
  Google 검증이 성공한 신규 사용자에 대해서만 이 기록을 만들며 별도 가입 token을 발급하지 않는다.
- 같은 이름·값의 시도 쿠키를 가입 기한까지 유지한다. Path는 /api/v1/auth로 넓혀 인증 API 7개에 전송되며,
  refresh/logout은 기존 refresh 쿠키만 사용한다. SameSite/Secure/Domain과 공유 refresh·단일 WEB session은 유지한다.
- 가입 조회 GET /social-signups/current와 완료 POST /social-signups는 필수 단일 canonical flowId query,
  필수 단일 허용 Origin, 선택한 시도 쿠키를 받는다. ID·binding·저장 Origin·현재 허용 목록·상태·기한을 검증한다.
- 가입 완료는 가입 행 잠금 뒤 재검증하고 기존 Account/identity/약관/session/일회 소비를 원자적으로 확정한다.
  성공할 때만 선택한 시도 쿠키를 삭제한다. 실패 응답은 쿠키를 변경하지 않으며 성공 응답 유실 시 처음부터 다시 시작한다.
  같은 Google subject의 기존 PENDING 교체 정책은 유지한다.
- 가입 기록은 독립 snapshot이므로 OAuth cleanup 이후에도 가입 기한까지 검증할 수 있다.
  V126에 필수 return_origin과 비어 있지 않고 공백 없는 CHECK를 추가한다. 기존의 빈 DB·호환 불필요 전제를 따른다.
- 범위: OAuth/가입 HTTP·입출력 계약·application·persistence·관련 보안 helper, V126, 대응 테스트, 이 계획.
  불필요해진 SocialSignupCookieWriter와 가입 전용 token 생성 계약을 제거하고 공개 API 설명을 갱신한다.
  프론트/인프라·실환경 DB·commit/push/PR은 변경하지 않는다. 사용자 변경은 시작 snapshot과 대조한다.
- 검증: gradle-safe jooqCodegen, compileTestKotlin, 관련 OAuth/가입/Origin/refresh/cleanup 회귀와 migration·lint.
  독립 test/review는 구현 self-audit 후 진행하며 기존 결과로 이번 변경의 통과를 대신하지 않는다.

### 신규 가입 구현 검증 결과

- 위 승인 범위를 같은 checkout/branch에 구현했다. 같은 flowId·binding·Origin을 가입 후보에 연결하고,
  조회·완료에서 재검증한다. 성공 시 같은 시도 쿠키만 삭제한다. 별도 가입 쿠키·가입 token 생성기는 제거했다.
- 관련 일반 테스트 163건 및 V126 migration 1건 통과, 실패·오류·skip 0.
  전체 ktlintCheck·테스트 인프라·diff·workflow 검사 PASS. jOOQ 생성/production 및 test compile PASS.
- 필수 self-audit 영역 모두 PASS. 함수별 주석·허용 범위 근거는 `/private/tmp/mat234-signup-self-audit.md`.
  독립 테스트 보강까지 포함한 증분 source/migration 변경은 삭제 포함 38개이며, 시작 snapshot 밖 인증 무관 변경은 없다.
- 검증 로그 `/private/tmp/mat234-signup-verified.log`, 집계 `/private/tmp/mat234-signup-focused-counts.json`.
  앞서 기존 회원 흐름에 대해 수행한 전체 회귀 결과와 구분한다.
- 신규 가입 독립 test PASS: 테스트 4개 파일에 24건을 보강하고 관련 일반 테스트 211건과 V126 migration 1건을
  새로 실행했다. 실패·오류·skip 0. 보강 테스트의 lint 오류는 import·줄바꿈만 수정했으며,
  마지막 compileTestKotlin·전체 ktlintCheck·테스트 인프라 규칙 검사도 PASS다.
  보고서 `/private/tmp/mat234-signup-independent-test.md`, 집계 `/private/tmp/mat234-signup-independent-counts.json`.
- 신규 가입 독립 review PASS: production과 보강 테스트 4개 파일을 독립 검토했고 열린 지적은 0건이다.
  보고서 `/private/tmp/mat234-signup-independent-review.md`. 신규 가입의 시도별 검증은 구현·test·review를 마쳤다.
- V126은 기존 사용자 결정인 빈 DB·호환 불필요 전제다. 실제 환경을 조회하거나 변경하지 않았다.
  Google/프론트 브라우저 왕복·inspect 및 장기 문서 판단은 남아 있다. commit/push/PR 없음.

## 2026-09-28 승인: 시도 쿠키로 기존 회원 로그인 완료

사용자는 기존 시도 쿠키를 완료 요청까지 유지하고 완료 API에서 세션과 토큰을 발급하는
흐름을 확인한 뒤 "그 방식으로 수정해줘. 너가 진행해줘"라고 직접 구현을 승인했다.
이번 계약은 아래 과거 기록의 기존 회원 completion cookie·callback session 발급 계약보다 우선한다.
전체 전략 및 하나의 기능 단위 coding step은 `oauth-attempt-session-completion`이다.

- 콜백은 Google 인증으로 확인한 기존 회원 ID와 완료 요청 만료를 OAuth 행에 저장한다.
  세션이나 refresh token은 만들지 않는다. 같은 시도 쿠키의 값·이름을 유지하면서 만료를
  인증 완료 시점 + 기존 oauthSessionCompletionValidity로 갱신한다.
- POST `/api/v1/auth/oauth/google/session-completions`는 필수 단일 canonical UUID `flowId`
  query와 그 ID의 시도 쿠키, 필수 exact Origin을 받는다. DB 인증 결과·현재 허용 목록·저장 Origin·
  binding digest·만료·미소비 상태를 확인하고 세션 생성과 시도 소비를 한 transaction으로 확정한다.
- 완료 성공은 access JSON과 표준 refresh cookie를 반환하고 해당 시도 쿠키만 지운다.
  중복 요청은 SESSION_INVALID이며 새 session을 만들지 않는다. 성공 응답을 잃은 경우에는
  Google 로그인을 다시 시작한다. refresh 원문 재전달을 위한 DB 저장·암호화·복원은 추가하지 않는다.
- 새 migration V125에 authenticated_account_id, session_completion_expires_at,
  session_completed_at과 CHECK를 추가한다. 살아 있는 완료 대기는 cleanup으로 삭제하지 않는다.
- 기존 회원의 고정 completion cookie writer를 제거한다. 신규 가입은 기존 가입 전용 API·쿠키
  흐름을 유지하며 이번 변경으로 세션 발급 시점을 앞당기지 않는다. 신규 가입의 per-flow 결합은
  MAT-234 전체 작업의 별도 미완료 항목이며 이번 완료 API 변경으로 완료했다고 간주하지 않는다.
- 이전 대화의 사용자 결정에 따라 legacy 호환·기본 프론트 fallback은 사용하지 않는다.
  returnOrigin은 필수이고 신뢰하지 못한 callback은 backend 오류 응답으로 종료한다.
- 변경 범위는 기존 OAuth/application completion/controller/Origin validator/persistence/cleanup,
  대응 테스트, API 계약을 노출하는 OpenApiConfig와 테스트, V125와 이 계획이다.
  전체 lint에서 확인된 AuthenticationErrorCode의 쉼표 누락 한 곳도 동작 변경 없이 정리한다. 생성 jOOQ 파일은 직접 편집하지 않는다.
- 현재 단일 WEB session 교체·공유 refresh·SameSite/Lax·Secure/Domain·Google 교환/검증 규칙을 유지한다.
  로컬 프론트도 같은 HTTPS 사이트 아래에서 실행한다. frontend/infra 저장소는 수정하지 않는다.
- 검증은 gradle-safe jooqCodegen/compile, 관련 OAuth·완료·cleanup HTTP/단위/DB/동시성 테스트,
  새 migration 계약과 lint를 사용한다. 사용자 기존 변경은 시작 전 snapshot과 비교해 보존한다.
  독립 test/review와 실제 브라우저 연동 완료는 이 implement 검증과 구분한다.

### 2026-09-28 독립 test · review 최종 결과

사용자가 테스트와 리뷰를 각각 독립 서브에이전트로 수행하도록 요청했다.
두 에이전트는 기본 checkout의 실제 diff와 계약을 직접 검토했고, 별도 workflow state를 사용했다.
아래 기록은 이전 구현 보고서의 “독립 test/review 미실행” 상태를 대체한다.

- **test PASS**: 전체 일반 테스트 747 suites, 총 5,245건 중 5,241건 통과 / 실패·오류 0 / 기존 skip 4.
  skip은 MAT-236의 MinIO 3건과 기존 NaraRangeBoundHttpContract opt-in 1건이다.
- **migration PASS**: 56 suites, 209건 모두 실제 실행·통과, 실패·오류·skip 0.
  전체 일반 + migration의 실제 실행 합계는 5,450건이며 모두 통과했다.
- 최종 명령은 `.agents/bin/gradle-safe test --rerun migrationTest --rerun verifyTestInfrastructureConventions ktlintCheck -Pkotlin.daemon.jvmargs=-Xmx4g`.
  exit 0 / BUILD SUCCESSFUL, 26분 15초. test/migration 결과는 이전 실행을 재사용하지 않았다.
  lint는 보강 focused 실행에서 새로 통과한 뒤 같은 소스의 전체 실행에서 UP-TO-DATE였다.
- 독립 test가 reader 상한·형식·중복·무관 쿠키, 대문자 flowId, 두 Origin의 실제 CORS preflight/credentialed HTTP 경계를
  28건 보강했다. 변경 파일은 OAuthAttemptCookieReaderTest 신규와 GoogleOAuthSessionCompletionControllerTest다.
- **review PASS**: 필수 6개 관점으로 production 타입 전체와 테스트를 검토했다. 기능·보안 actionable finding 0.
  public 함수 2개의 KDoc 계약 누락을 P3 R1으로 보고했고, 부모가 주석만 보완한 뒤 독립 재검토로 닫았다.
  최종 열린 finding 0. 신규 테스트 oracle/assertion의 QA도 PASS.
- KDoc 보완 도중 경로 wildcard가 중첩 주석으로 해석되어 컴파일 1회 실패했고, 표현을 수정한 뒤
  focused 검증과 위 전체 회귀를 모두 다시 통과했다. 최종 production 동작은 이번 검증 중 바꾸지 않았다.
- 보강 focused 검증 54건, 전체 ktlintCheck, 테스트 인프라 규칙, git diff --check, workflow check PASS.
  시작 시점 2,855개 파일 hash와 대조해 테스트 2개 및 주석 2개 외 예상하지 않은 source 변경은 없었다.
- 독립 상세 보고서는 `/private/tmp/mat234-independent-test-report.md`,
  `/private/tmp/mat234-independent-review-report.md`에 남겼다. commit/push/PR/배포·Linear 상태 변경 없음.

판정은 **이번에 승인한 기존 회원 로그인 완료 흐름**에 대한 것이다.
신규 가입 per-flow 격리, 실제 Google·프론트 브라우저 왕복, inspect 최종 QC와 장기 문서 갱신 판단은 남아 있다.
V124는 선행 사용자 결정인 빈 DB 전제를 유지하며, 실제 환경 DB가 비어 있는지 이번 검증에서 읽지 않았다.

### 2026-09-28 구현 결과 및 self-audit

현재 승인 범위인 **기존 회원의 시도 쿠키 기반 로그인 완료**를 구현했다. MAT-234 전체 완료를 뜻하지 않는다.
기본 checkout `/Users/sanghoon/Desktop/shoon/project/mate/mate-backend`,
branch `codex/MAT-234-oauth-frontend-return`에서만 수정했다. commit·push·PR·배포는 하지 않았다.

실제 흐름은 `Google callback → 인증된 회원/완료 기한 저장 → 같은 시도 쿠키 유지 →
프론트 완료 POST(flowId) → 저장 Origin/쿠키/상태/기한 재검증 → 시도 소비와 WEB 세션 발급 커밋 →
access JSON + refresh 쿠키 + 해당 시도 쿠키 삭제`다.
프론트는 콜백 URL의 flowId를 완료 API query로 넘기고 credentials를 include로 지정해야 한다.
Origin은 브라우저가 보내는 헤더이며 프론트가 쿠키 원문을 읽거나 별도 헤더로 옮기지 않는다.

| Audit 항목 | 판정 | 실제 근거 |
| --- | --- | --- |
| Approved contract | PASS | GoogleOAuthLoginTransactionService는 인증 회원/기한만 저장한다. InitialBrowserSessionCompletionTransactionService가 완료 시점에 세션·토큰을 만들며 기존 완료 쿠키 writer는 제거했다. |
| Scope | PASS | 시작 전 사본 대비 source/migration 37개와 계획만 변경. 2,816개 source/migration 파일은 byte 단위 동일. 변경 허용 목록 밖의 차이 0개. 인증 오류 enum의 쉼표 1곳은 전체 lint의 기계적 수정이다. |
| Responsibilities | PASS | Controller는 query/Origin/cookie/응답, application은 흐름·트랜잭션, OriginPolicy는 프론트 결합, port는 저장 계약, adapter는 SQL 갱신을 담당한다. 기존 BrowserLoginSessionIssuer를 재사용한다. |
| Dependency direction | PASS | 생성 jOOQ 타입은 persistence adapter 안에서 사용. HTTP 객체는 application에 전달하지 않는다. ArchitectureTest 19건 통과. |
| Data and invariants | PASS | V125의 회원/기한 쌍, COMPLETED 상태, 소비 시간 구간 CHECK와 nullable record가 일치한다. authenticated member는 서버의 Google 검증 결과로만 정한다. 원문 refresh/binding은 DB에 저장하지 않는다. |
| Failure and lifecycle | PASS | OAuth → account → session 잠금 순서. 같은 시도의 두 병렬 요청은 1회 성공. 기한 경계와 account 잠금 대기 후 만료를 거절. 서명 실패 시 시도 소비·새 세션·이전 세션 폐기가 모두 롤백된다. |
| External and framework contract | PASS | 실제 Spring MVC binding/Origin/cookie 응답, OpenAPI 생성, PostgreSQL 조건부 갱신/롤백, Flyway V124→V125와 jOOQ codegen을 검증했다. Google 교환/ID Token adapter 회귀 테스트도 통과. 실제 브라우저·Google 로그인은 미실행이다. |
| Function documentation | PASS | 아래 함수별 목록으로 comment-function-contract, comment-rule-ownership, comment-flow, comment-audit를 대조했다. 계약은 input/output port, HTTP 노출은 controller, 잠금/SQL 수단은 구현체에 둔다. |
| Maintainability | PASS | 별도 completion cookie writer와 오래된 테스트/fixture를 제거했다. 세션 발급은 기존 공통 issuer, Origin 정책은 기존 policy에 모았다. 고정 쿠키 이름을 요구하던 OpenAPI도 동적 시도 쿠키 설명으로 맞췄다. |
| Validation integrity | PASS | 관련 test 143건 + migrationTest 1건, 실패/오류/skip 0. 전체 ktlintCheck와 테스트 인프라 규칙 검사 통과. 성공시키려고 production 검증이나 기존 회귀 기대값을 완화하지 않았다. |
| Residual risk | PASS | 일회 완료 응답을 잃으면 Google 로그인부터 다시 시작해야 한다. frontend 연동/실제 브라우저 확인, 독립 test/review 및 MAT-234 신규 가입 per-flow 격리는 남아 있다. |

함수별 주석 판단(공개 계약을 그대로 구현하는 override의 반복 KDoc 생략은 소유 interface 근거를 함께 기록):

| 변경 함수 | 판정 및 계약 근거 |
| --- | --- |
| AuthenticationRequestOriginValidator.requireOrigin | PASS — 필수 단일 Origin, 허용 목록, 입력·반환·예외 KDoc. |
| GoogleOAuthController.authorize | PASS — returnOrigin 입력과 시작 쿠키, 캐시/Referer 금지 redirect 응답 KDoc 및 입력 검증 흐름 주석. |
| GoogleOAuthController.callback | PASS — Google 입력과 브라우저 요청, 분기별 쿠키 유지/삭제, 오류 시 redirect 없음, 같은 쿠키 갱신 이유. |
| GoogleOAuthSessionCompletionController.complete | PASS — 단일 flowId/Origin/시도 쿠키와 성공 응답, 실패 시 쿠키 변경 없음. 동적 쿠키 계약은 OpenAPI 설명으로 제공. |
| GoogleOAuthSessionCompletionController.flowId | PASS — UUID 중복·축약·대문자 거절과 쿠키 이름의 표준 표기 일치 이유. |
| OAuthAttemptCookieReader.read | PASS — 콜백/완료 입력에 같은 reader를 사용한다는 주석만 갱신. 형식/개수 검증 정책은 유지. |
| OAuthAttemptCookieReader.validateCanStart / parse / parseFlowId / candidates | N/A — 포맷만 변경. 기존 상한·파싱·상한까지만 조회하는 이유 주석 유지. |
| OAuthAttemptCookieWriter.write | PASS — 시작 기한과 완료 기한의 의미, 1초 미만 null 반환 계약 갱신. 동작은 동일. |
| OAuthAttemptCookieWriter.clear | PASS — 콜백/세션 완료로 확인한 시도만 삭제하는 파라미터 의미 갱신. |
| OAuthAttemptCookieWriter.cookieName | N/A — 줄바꿈만 변경한 private 단순 문자열 결합. |
| InitialBrowserSessionCompletionUseCase.complete | PASS — 상태·브라우저·Origin·만료·일회 소비, 응답 유실 재시작, 오류 코드 소유 계약. |
| InitialBrowserSessionCompletionCommand.toString | PASS — 비밀값을 숨기는 반환 계약. |
| InitialBrowserSessionCompletionService.complete | PASS — input interface의 계약을 그대로 구현. 원문→digest, 트랜잭션 위임과 커밋 후 감사 흐름 주석. |
| InitialBrowserSessionCompletionTransactionService.complete | PASS — 공개 prepared/outcome 계약과 잠금 순서, 기한 재확인, 세션/소비/토큰의 원자성 주석. |
| InitialBrowserSessionCompletionTransactionService.invalidSession | PASS — 검증 실패들을 같은 외부 오류로 축소한다는 private helper 이유. |
| PreparedInitialBrowserSessionCompletion.toString | PASS — 토큰/digest를 제외한 문자열 반환 계약. |
| CompleteGoogleOAuthUseCase.complete | PASS — Google 인증 결과 준비와 최종 세션 발급 분리를 소유한 input 계약. |
| GoogleOAuthService.complete | PASS — 위 interface 구현. Google 외부 호출은 트랜잭션 밖, 결과 저장은 짧은 별도 트랜잭션. |
| GoogleOAuthLoginTransactionService.complete | PASS — Google identity 의미, 가입 후보와 기존 회원 분기, 회원 잠금, 완료 기한 저장을 KDoc/흐름 주석으로 설명. |
| OAuthAuthorizationTransactionPort.findByIdForUpdate | PASS — 콜백 확정과 세션 완료가 사용하는 잠금 조회, null 반환 계약 갱신. |
| OAuthAuthorizationTransactionPort.markCompleted | PASS — 신규 가입 분기의 완료이며 기존 회원 세션 발급 권한은 만들지 않음을 명시. |
| OAuthAuthorizationTransactionPort.markAuthenticated | PASS — 인증 회원/기한 저장 입력과 상태 충돌의 false 의미. |
| OAuthAuthorizationTransactionPort.consumeSessionCompletion | PASS — 같은 트랜잭션에서 세션 발급과 함께 한 번 소비하며 만료 시각은 제외하는 계약. |
| OAuthAuthorizationTransactionPersistenceAdapter.markAuthenticated | PASS — output port 계약 구현. CLAIMED 조건부 갱신으로 콜백 중복 저장을 막는 SQL 이유. |
| OAuthAuthorizationTransactionPersistenceAdapter.consumeSessionCompletion | PASS — output port 계약 구현. 만료·미소비 조건을 SQL에도 적용하는 이유. |
| OAuthAuthorizationTransactionPersistenceAdapter.toRecord | PASS — nullable 발급 정보 세 필드를 그대로 매핑. 기존 필수 값 검증 주석과 record 필드 의미 유지. |
| AuthCleanupPort.deleteRetainedOAuth | PASS — 보존기간 이후에도 유효한 미소비 완료 대기는 보호하는 저장 경계 계약. |
| AuthCleanupPersistenceAdapter.deleteRetainedOAuth | PASS — 위 계약 구현. skip-locked와 유효한 완료 대기 보호 조건을 설명. |
| OAuthFrontendOriginPolicy.validateCompletionOrigin | PASS — 현재 허용 목록과 저장 Origin의 정확한 일치, 실패 의미를 policy에 소유. |
| OpenApiConfig.mateOpenApi | PASS — 고정 이름의 인증 스키마 반환과 동적 시도 쿠키 문서 위치 설명. |
| OpenApiConfig.applyAuthenticationSecurity | PASS — 고정 인증 경계 연결과 동적 쿠키 설명의 소유 위치를 밝힘. |
| OAuthAuthorizationTransactionService.claim | N/A — Elvis 연산자 공백만 교정. 사용자 구현과 기존 계약/흐름 주석 보존. |
| GoogleOAuthCallbackResult.NewAccount.toString | N/A — 줄바꿈만 교정. 기존 secret 비노출 정책 유지. |
| OAuthSessionCompletionCookieWriter.write / clear 및 ExistingAccount.toString | N/A — 삭제. 전용 쿠키가 사라지고 ExistingAccount에서 토큰 자체가 제거되어 잔존 함수가 없다. |
| AuthenticationErrorCode | N/A — 명시적 함수 변경 없이 enum 인자의 trailing comma 1곳만 추가. |

검증 결과:

- `.agents/bin/gradle-safe jooqCodegen`: PASS. 임시 PostgreSQL에 V125까지 적용하고 생성. 개발/운영 DB에 migration을 실행한 결과는 아니다.
- `.agents/bin/gradle-safe compileTestKotlin -Pkotlin.daemon.jvmargs=-Xmx4g`: PASS. 앞선 기본 heap의 Kotlin OOM은 실행 옵션으로 해결했으며 저장소 JVM 설정은 변경하지 않았다.
- `.agents/bin/gradle-safe test --tests '*GoogleOAuth*Test' --tests '*OAuthAuthorizationTransactionServiceTest' --tests '*InitialBrowserSessionCompletion*Test' --tests '*AuthenticationBoundaryValueTest' --tests '*AuthenticationRequestOriginValidatorTest' --tests '*AuthCleanup*Test' --tests '*SocialSignup*Test' --tests '*BrowserSessionControllerTest' --tests '*OpenApiConfigTest' --tests '*AuthenticationCorsConfigurationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`: PASS, 143건. 실제 실행에는 후속 migration/lint와 변경 파일만 대상으로 한 formatter를 같은 Gradle 호출에 포함했다.
- `.agents/bin/gradle-safe migrationTest --tests '*OAuthAttemptSessionCompletionMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`: PASS, 1건. 실제 위 테스트 호출에 함께 실행했다.
- `.agents/bin/gradle-safe verifyTestInfrastructureConventions`: PASS, 같은 호출의 결과.
- `.agents/bin/gradle-safe ktlintCheck -Pkotlin.daemon.jvmargs=-Xmx4g`: PASS. 첫 전체 lint의 기존 인증 enum 쉼표 누락을 교정한 뒤 전체 재검사. 테스트 이후 수정은 주석 및 쉼표뿐이다.
- `git diff --check`: PASS. 시작 전 source/migration snapshot 대비 허용 목록 밖 변경 0개.

독립 test/review와 실제 프론트 연동은 별도 단계다. Linear는 In Progress로 유지한다.
inspect 문서 영향 후보: 완료 API의 flowId/시도 쿠키, 세션 발급 시점, 일회 소비 및 응답 유실 정책.
Wiki Update Check의 최종 판정과 장기 문서 갱신은 inspect에서 담당한다.

## 2026-09-26 설정 PR 병합 뒤 원본 작업 복원

- 사용자 요청에 따라 설정 정리 PR #109를 dev에 병합했다. 새 기준은 `6ae42b53e1aad3c8c2cd66a2ac0d8b0f2c713894`이며 MAT-234를 그 위로 rebase했다.
- 설정 PR의 검증은 일반 5,182건 + migration 208건 실행 통과, skip 4건(MinIO 3건 + 기존 opt-in 1건), local full QC와 GitHub CI PASS다. 이 결과는 아래 OAuth 미완성 변경을 합친 상태의 검증 결과가 아니다.
- 원본 stash `6e97278ca31240cdc58f8e0e38e0b030b125e383`에서 설정 PR과 분리해 둔 OAuth 잔여 변경만 복원한다. 원본 stash와 사용자 logs는 삭제하지 않는다.
- 이번 요청은 PR 병합·rebase·기존 작업 복원까지다. 요청 origin에 따른 Google 로그인 복귀 등 MAT-234 추가 구현은 하지 않으며 사용자가 후속 작업으로 이어간다.
- MAT-236의 MinIO 통합 테스트 3건 임시 제외와 새 저장소 위임 단위 테스트 7건은 병합된 dev 그대로 유지한다. 실제 저장소 검증 공백은 미해결로 남는다.
- 아래의 설정 정리·검증 기록은 원본 작업 당시 이력이다. 현재 설정 소유 구조는 병합된 MAT-235 PR #109가 기준이며 기존 "키 교집합 0" 판단은 폐기된 상태를 유지한다.
- 복원 검증: OAuth 원본 50개 파일의 Git blob이 stash의 tracked/untracked 원본과 모두 일치한다. 순수 설정 32개, MinIO 테스트 2개, 새 S3 단위 테스트 1개는 병합된 HEAD와 동일하다. 원본 복원 내용과 최신 계획 기록만 working tree에 남기며 staged 파일은 없다.
- 복원 자체의 scope·보존·원본 일치 검사는 PASS다. 이번 단계의 새 production 구현·함수 주석 변경은 N/A이고, MAT-234 기능 완성·전체 테스트·실제 로그인 검증은 수행하지 않았다. 사용자가 후속 개발을 이어갈 상태로 남긴다.


## 2026-09-26 리뷰 후 추가 승인: 설정 책임 보완

사용자가 리뷰의 네 가지 보완을 같은 대화에서 직접 수정하도록 승인했다.
step `config-ownership-review-fixes`는 아래 범위만 수정한다. AWS·VM·로그인 거래 동작은 변경하지 않는다.

- 자동 테스트 YAML을 `src/test/resources`로 옮겨 배포 리소스와 분리한다.
- 공통/환경 키 교집합 0 규칙을 폐기한다. 기능 공통 기본값은 한 번 정의하고 프로필에서
  필요한 차이만 덮어쓴다. 필수 원격 설정의 YAML 대체값은 제거한다.
- 구조 검사는 테스트 리소스 격리·필수 원격값 미선언·실제 최종 정책값을 확인한다.
- Mac 주소 덮어쓰기와 SSM 복수 허용 origin을 실제 AuthenticationHttpProperties로 바인딩하며,
  허용 목록에서 빠진 기본 복귀 주소는 실패하는지 확인한다. Spring 표준 환경변수 이름을 문서화한다.
- 수정 범위는 설정 YAML·관련 config/runtime 테스트·ops/runtime-configuration.md·이 계획서다.
  기존 사용자 OAuth 변경은 보존하고 검증은 공유 gradle-safe로 직렬 실행한다.

아래 최초 정리의 "키 교집합 0" 판단은 이 승인으로 대체한다.

### 리뷰 보완 구현 점검

| 항목 | 판정 및 근거 |
| --- | --- |
| 승인 계약·범위 | PASS: 승인한 네 보완만 적용했다. 기존 OAuth production Kotlin·DB·인프라는 변경하지 않았다. |
| 책임·유지보수 | PASS: 기능 기본값은 공통 API YAML, 프로필은 차이, 필수 접속·인증 값은 SSM, 합성 값은 test/resources로 분리했다. 무조건 키 중복 금지 검사는 제거했다. |
| 의존 방향 | N/A: production 타입·계층 의존성 변경 없음. |
| 데이터·불변식 | PASS: dev/prod/test의 병합 YAML을 변경 전과 비교해 필수 원격 키 대체 선언 제거 외 값 변경이 없었다. 내부 API test의 빈 token은 기존 properties 기본값을 유지한다. |
| 실패·수명 관리 | PASS: SSM 필수값 검증을 완화하지 않았다. 실제 인증 설정 바인딩에서 허용 목록 밖 기본 origin을 거부하는 검증을 추가했다. |
| 외부·프레임워크 계약 | PASS: 실제 Config Data + AuthenticationHttpProperties로 SSM CSV 목록과 표준 OS 환경변수 override를 검증했다. 합성 SSM만 사용했다. |
| 함수 주석 | N/A: 이번 보완에서 추가·의미 변경한 production 함수 없음. comment-function-contract / comment-rule-ownership / comment-flow / comment-audit 적용 대상을 확인했다. |
| 검증 무결성 | PASS: 1차 focused test 107개 / 6 suites, 최종 config 전체·앱 기동·scheduler test 217개 / 30 suites 모두 실패·오류·skip 0. 최종 test + bootJar + ktlintCheck exit 0 (2분30초). YAML 단일 문서·중복 키·diff 검사 통과. 검사 대상을 실제 인증 설정 Bean으로 강화했다. |
| 배포 리소스 격리 | PASS: bootJar를 생성해 BOOT-INF/classes에 application.yml, dev/prod 및 config/application-api.yml 네 개만 포함되고 application-test.yml이 없음을 확인했다. |
| 남은 위험 | 실제 AWS·VM 기동, 브라우저 로그인, 전체 회귀·OAuth MAT-234 전체 기능 완료는 이 단계 범위가 아니다. 독립 코드 재검토에서 추가 조치 사항은 없었으며, 실제 AWS 자격증명을 배제한 합성 SSM·Testcontainers 검증만 수행했다. commit/push/배포 없음. |

## 2026-09-26 추가 승인: 실행 설정 소유 위치 통일

사용자가 동일 대화와 현재 변경 위에서 YAML 재배치, local 제거, dev 실행기 및 관련 검증까지
직접 수행하도록 승인했다. 기존 OAuth 구현 diff는 보존하며 이 단계에서 OAuth 거래 동작은 변경하지 않는다.
범위 원천은 MAT-234의 같은 날짜 추가 승인 계약이다.

- step `yaml-profile-cleanup`: 공통 API YAML의 환경별 문서를 dev/prod/test 파일로 이동하고
  local 전용 DB·메일 파일과 import를 제거한다. dev 실행기는 Parameter Store를 사용하는 dev로 전환한다.
- 제거된 local 프로필은 명시적으로 거부한다. 자동화 test는 AWS를 읽지 않으며 합성 값만 사용한다.
- 기존 허용 origin 입력의 오타는 고치고 test 문서로 이동한다. 실제 dev/prod 주소·비밀값은
  원격 설정 소유를 유지한다. 로그인 관련 Kotlin 수정은 덮어쓰지 않는다.
- 검증: config/runtime 및 YAML 의존 scheduler focused test, launcher stub self-test, shell 문법,
  diff check. 전체 QC·실제 AWS/VM 배포·OAuth 통합 완료는 이번 단계 결과와 구분한다.

### 설정 정리 단계 구현 점검 결과

| 항목 | 판정 및 근거 |
| --- | --- |
| 승인 계약·범위 | PASS: 사용자 승인에 따라 같은 브랜치에서 설정·local 사용처·실행기를 정리했다. 기존 로그인 기능 변경은 보존했으며 AuthenticationHttpProperties는 들여쓰기만 보정했다. |
| 책임·유지보수 | PASS: application-api.yml은 공통 정책 단일 문서다. dev/prod/test와 공통 API 설정 키의 교집합은 0이며 RuntimeProfileLayoutTest로 강제한다. local 전용 DB·메일 파일 및 import는 제거했다. |
| 의존 방향·데이터 불변식 | PASS: 계층·DB 스키마·API 계약 변경 없음. dev/prod/test의 병합 설정을 기존 HEAD와 비교해 의도하지 않은 값 변경이 없음을 확인했다. |
| 실패·수명 관리 | PASS: 제거한 local은 시작 시 dev 안내와 함께 거부한다. 실행기는 공유 Gradle 잠금으로 JAR를 빌드한 뒤 잠금 밖에서 dev로 실행한다. |
| 외부·프레임워크 계약 | PASS: 합성 SSM·실제 Config Data 로딩 검사, test AWS 무호출과 dev/prod 필수 키 검사를 통과했다. SSM fixture의 배열 인덱스 키를 허용된 단일 키로 수정했으며 제품 키 검증은 완화하지 않았다. |
| 함수 주석 | PASS: 의미가 바뀐 production 함수는 RuntimeConfigurationEnvironmentPostProcessor.postProcessEnvironment이며 local 거부·환경 경계를 KDoc에 반영했다. comment-function-contract / comment-rule-ownership / comment-flow / comment-audit 확인. 그 외 production 함수 의미 변경 없음. |
| 검증 무결성 | PASS: 최종 focused Gradle test와 ktlintCheck exit 0, 4분 35초. 40 suites / 237 tests / 0 failure / 0 error / 0 skip. YAML 단일 문서·중복 키 검사, launcher 단독 stub 및 shell 문법, diff check 통과. |
| 남은 위험 | 전체 회귀·독립 리뷰·실제 AWS/VM/OAuth 브라우저 검증은 미실행. 전체 workflow-self-test는 기존 미커밋 제품 변경에 대한 harness 보호 검사에서 중단됐으며 통과로 간주하지 않는다. 실제 실행기 동작은 별도 stub으로 검증했다. |

현재 단계의 구조 정리는 완료했으며 OAuth 거래별 복귀 구현 전체 완료를 의미하지 않는다.

## 근거와 현재 gate

범위 원천은 [Linear MAT-234](https://linear.app/mate-pjt/issue/MAT-234)이다. 2026-09-22 실제 본문과 관계를 확인했다. parent와 dependency는 미지정이며 MAT-216/148/149/232는 관련 이슈다. 범위 필드를 별도의 원천처럼 복제하지 않고 이 문서에는 구체적 계약을 기록한다.

기준 commit은 `a12b76b`, 시작 시 detached HEAD와 clean tree였다. 설계 branch는 `codex/MAT-234-oauth-frontend-return`이다. 기존 MAT-231 plan을 교체하며 이전 승인을 재사용하지 않는다.

이미 합의한 내용:
- 테스트 backend 하나를 로컬 `https://local.mate-bid.com:3000`과 개발 `https://dev.mate-bid.com`이 함께 사용한다.
- 각 로그인 거래는 시작 프론트로 복귀하며 동시 시도의 복귀 정보가 섞이면 안 된다.
- refresh 쿠키는 하나를 유지한다. 프론트별 독립 session과 계정당 다중 WEB session은 제외한다.
- 검증된 거래의 취소·후속 오류는 시작 프론트, 기록 없음·만료·브라우저 확인 실패는 기본 프론트로 이동한다. 시작부터 미허용 주소를 전달하면 redirect 없이 거부한다.

2026-09-22 사용자가 최종 설계안에 “승인”이라고 답했다. 승인 범위는 아래 returnOrigin/flowId 입력, 거래별 임시 쿠키, 저장 모델, 호환 모드, attempt 상한과 검증 계획을 포함한다. 이 근거로 approved/ready와 design workflow의 plan approval을 기록한다. 이번 작업은 design만 수행하며 구현 전략·각 coding step·commit/push/PR·배포 승인은 포함하지 않는다.

## 사용자가 관찰할 결과와 제약

로그인 시작 때 서버가 검증한 복귀 origin을 OAuth 거래에 저장한다. Google에서 돌아오면 기존 state, browser binding, nonce, PKCE, 만료, 일회성 검증을 거쳐 저장된 origin의 고정 callback/가입 화면으로 이동한다. Google의 backend callback 주소는 유지한다.

동시성 보장은 거래·복귀·완료/가입 대상이 섞이지 않는 것이다. 모든 로그인 성공을 보장하지 않는다. 같은 계정의 새 session은 기존 session을 교체하고, 같은 Google identity의 새 가입 시도는 이전 가입 거래를 교체하는 기존 규칙을 유지한다.

최종 `mate_refresh_token`은 공유한다. 서로 다른 계정으로 완료하면 브라우저가 마지막으로 적용한 Set-Cookie가 다음 갱신에 사용된다. 이는 사용자가 클릭한 순서와 다를 수 있다. 한쪽 logout도 공유 session에 영향을 준다. 서로 다른 프론트 origin의 Web Lock은 공유되지 않아 동시 refresh가 기존 재사용 감지로 session을 폐기할 수 있다. 이번에 재사용 방어를 완화하거나 cross-origin 갱신 조정을 추가하지 않는다.

독립 계정·병렬 갱신 테스트에는 별도 브라우저 프로필을 사용한다. 같은 계정의 session 교체 규칙은 프로필을 나눠도 유지된다. Backend 완료와 실제 두 프론트 통합 완료는 별도 판정한다.

## 설정과 주소 정책

- 기존 `mate.auth.http.frontend-origin`은 기본 복귀 주소로 유지한다. 현재 SSM 필수 키도 유지한다. 실환경 값은 읽거나 확인하지 않았다.
- `mate.auth.http.allowed-frontend-origins: List<String>?`를 추가한다. 미설정이면 기존 origin 하나, 명시적 빈 목록·빈 항목·중복·기본 주소 미포함이면 시작 실패다. Binder의 미설정/빈 값 구분도 검증한다.
- 허용 주소는 http/https와 실제 host, 유효 port만 포함한다. wildcard, userinfo, path(끝 슬래시 포함), query, fragment, 제어문자, 잘못된 port, opaque URI를 거부한다.
- 요청과 설정은 문자열 exact 비교한다. 임의 trim, 대소문자 변경, 기본 port 생략 보정을 하지 않는다. 설정은 브라우저 origin 표기를 사용한다. 유사 host, 다른 scheme/port, `null` origin은 거부한다.
- CORS와 인증 Origin 검사는 같은 유효 목록을 사용한다. wildcard pattern과 무조건 Origin 반사는 금지한다. 관리자 권한·정책은 확대하지 않는다.
- SSM 단일 키의 comma-separated 목록 바인딩을 제안한다. 실제 설정 추가는 인프라 slice가 소유하고, Backend에서는 빈 값·override 우선순위·조기 검증만 fixture로 확인한다.
- host-only, HttpOnly, Secure, SameSite=Lax와 기존 각 cookie path는 유지한다. 테스트 허용 목록에 운영 origin을 추가하지 않는다.

설정 형식은 properties, 런타임 출처는 runtime config, 시작/복귀 주소 허용 정책은 application의 `OAuthFrontendOriginPolicy`, HTTP Origin의 복수 header 해석은 기존 validator가 소유한다.

## HTTP 계약

기존 `/api/v1/auth` 아래 URI와 메서드를 유지한다. JSON은 CommonResponse, navigation은 기존 302다.

| 요청 | 추가 계약 |
| --- | --- |
| GET `/oauth/google/authorizations` | optional `returnOrigin`과 기존 `returnTo`. 생략은 legacy mode, 명시한 허용 origin은 거래별 mode. 빈/중복 입력은 거부. |
| GET `/oauth/google/callback` | 기존 Google code/state/error. callback 입력으로 복귀 주소를 변경하지 않음. |
| 프론트 `/auth/callback`, `/auth/signup` | 거래별 mode만 `flowId=<OAuth 거래 UUID>`와 기존 returnTo 전달. 오류 redirect는 안정 error code만 전달. |
| POST `/oauth/google/session-completions` | 거래별 mode는 flowId query, 해당 임시 cookie, exact Origin 요구. 기존 200 인증 응답 유지. |
| GET `/social-signups/current` | flowId query, 해당 signup cookie, exact Origin을 검증한 뒤 profile 반환. |
| POST `/social-signups` | 같은 flow context와 기존 JSON body. 기존 201 인증 응답 유지. |
| POST `/token/refresh`, POST `/logout` | 기존 shared refresh cookie와 응답 유지. 허용된 exact Origin 검사. |

flowId는 선택용 공개 식별자이며 credential이 아니다. flowId만으로 조회/가입/완료할 수 없다. state, code, access/refresh/signup secret은 프론트 URL에 넣지 않는다. 프론트는 flowId를 현재 탭에서 보관하고 URL을 정리하며 분석/로그로 전달하지 않는다.

- 미허용/빈/중복 returnOrigin: 400 `OAUTH_REQUEST_INVALID`. Google URI 생성·거래 저장·cookie 변경·redirect 전에 거부.
- 기존 returnTo 정책 유지: 잘못된 내부 경로는 `/bids`. returnOrigin 오류와 달리 기존 fallback을 보존한다.
- 미허용/중복/혼합/`null` Origin: 403 `INVALID_REQUEST_ORIGIN`. credential 처리와 cookie 변경 전에 거부.
- flowId 형식/중복 오류: 400 `OAUTH_REQUEST_INVALID`. 미존재·만료·종류 불일치는 기존 SESSION_INVALID 또는 SOCIAL_SIGNUP_INVALID/EXPIRED로 축소. flow origin 불일치는 403이며 타 거래 cookie를 삭제하지 않음.
- 거래별 completion/signup은 정확한 Origin을 항상 요구한다. `refreshOriginRequired=false`가 이 결합을 생략하게 하지 않는다. legacy 및 refresh/logout의 Origin 누락 설정 의미는 유지한다.
- legacy completion/signup은 Origin이 있으면 기본 프론트만 허용한다. signup에도 동일 검사를 추가하며 누락은 refreshOriginRequired 설정을 따른다. 기존 클라이언트 회귀를 검증한다.
- 인증 응답에 Cache-Control: no-store, OAuth redirect에 Referrer-Policy: no-referrer를 적용한다.

## 로그인 중 임시 cookie — refresh 분리와 다른 범위

refresh는 하나다. 동시 로그인 도중 쓰는 짧은 cookie만 거래별 이름으로 제안한다.

- `mate_oauth_attempt_<flowId>`, `mate_oauth_session_completion_<flowId>`, `mate_social_signup_<flowId>`. 값과 보안 속성은 기존 binding/credential 계약을 유지한다. 로그인 한 번에 기존 수의 token만 발급한다.
- 이름은 파싱된 UUID로만 생성한다. 만료는 기존 OAuth/completion/signup의 절대 만료를 넘지 않는다.
- callback controller는 UUID suffix의 attempt cookie 후보를 제한된 map으로 변환한다. application이 state로 잠근 거래 ID에 해당하는 binding 하나만 검증한다. 후보를 순회해 아무 일치값이나 수락하지 않는다. state 난수/형식/PKCE 알고리즘은 유지한다.
- 성공한 claim의 attempt cookie만 지운다. claim 실패는 검증되지 않은 cookie를 삭제하지 않고 만료에 맡긴다. 늦거나 악성인 callback이 다른 시도의 cookie를 지우지 않는다.
- 시작 시 attempt 후보가 8개 이상이면 새 시도를 429 `OAUTH_TOO_MANY_ATTEMPTS`로 거부한다. cookie 후보 입력의 개수/크기/중복도 제한한다. 현재 거래를 임의 삭제하지 않는다. 브라우저 cookie 퇴거/헤더 한계에서는 안전하게 실패하며 무제한 동시성을 보장하지 않는다.
- completion/signup은 자기 flowId의 cookie만 사용하고, 다른 거래/고정 이름으로 fallback하지 않는다. 같은 이름의 중복 cookie는 거부한다. 확인된 자기 cookie만 삭제한다.
- completion 재요청의 기존 제한 시간 내 의미, signup validation 재시도·일회성 소비는 유지한다. 신규 가입 폼도 flowId를 유지한다.
- completion/signup 성공 때 shared refresh cookie 하나로 종전처럼 전환한다. 독립 로그인 유지 기능은 추가하지 않는다.

## DB와 application 계약

기존 `oauth_authorization_transactions`에 additive migration 한 개를 추가한다. 현재 마지막 V123을 기준으로 후보는 `V124__oauth_frontend_return_context.sql`; 구현 직전 번호 충돌을 확인한다. 과거 migration은 수정하지 않는다.

| 새 컬럼 | 의미 |
| --- | --- |
| return_origin VARCHAR(2048) NULL | 선택한 exact origin. 이전 코드가 쓴 행은 null 가능. |
| browser_flow_version SMALLINT NOT NULL DEFAULT 1 | 1=legacy fixed cookie, 2=returnOrigin/flowId/거래별 임시 cookie. v2는 origin 필수. |
| completion_session_id UUID NULL | 이 OAuth가 생성한 기존 회원 session 식별자. |
| signup_transaction_id UUID NULL | 이 OAuth가 생성한 가입 거래 식별자. |
| handoff_expires_at TIMESTAMPTZ NULL | 생성된 completion/signup의 실제 만료. |

v2 COMPLETED는 정확히 하나의 후속 대상과 완료 시각보다 뒤인 handoff 만료를 갖는다. 그 외 상태의 대상/만료는 null이다. 기존 v1 COMPLETED 행은 후속 컬럼 null을 허용한다. 새 CHECK는 기존 lifecycle/digest 제약과 함께 적용한다. 원문 token을 저장하지 않는다. 신규 FK로 기존 cleanup 순서를 막지 않고 실제 target 존재·credential·상태를 서비스에서 검증한다.

OAuth terminal cleanup은 handoff가 살아 있으면 삭제를 보류한다. 짧은 retention 설정으로 유효한 가입이 끊기지 않게 한다. 만료 후 기존 retention/batch 규칙으로 삭제한다. session/signup secret 수명을 늘리지 않는다.

계약/책임 스케치:
- `GoogleOAuthStartCommand(returnTo, returnOrigin)`; result에 flowId/version 추가. origin 검증을 외부 URI 생성·secret 발급·쓰기보다 먼저 수행.
- callback command에 제한된 `browserBindings: Map<UUID,String>`와 legacy binding을 분리. 모든 secret 표현은 redacted.
- ClaimedOAuthAuthorization과 callback result에 검증된 return origin/version/flowId 포함. claim 실패에는 trusted context 없음.
- OAuthAuthorizationTransactionPort의 insert/record/complete 확장. state 조회 row lock과 한 번의 조건부 CLAIMED 전이를 유지.
- GoogleOAuthLoginTransactionService는 session/signup 생성과 후속 target·만료 기록을 같은 짧은 transaction에서 확정. Google I/O는 밖에 유지.
- 새 `OAuthBrowserFlowService`가 COMPLETED v2, 현재 허용 origin, flow origin, 종류, handoff 만료를 확인하고 target ID의 read model을 반환. controller는 DB를 읽지 않는다.
- completion command와 signup 조회/완료 command에 optional flow context 추가. 실제 cookie credential이 가리키는 session/signup ID와 flow target이 같아야 한다. 번호와 cookie를 바꿔 끼우는 요청은 실패.
- signup 조회는 raw string 단독 인자에서 command로 확장. 완료 transaction 안에서도 credential·대상·상태를 다시 검증한다. 기존 account→session 및 signup 잠금 순서를 유지하고 OAuth lock을 잡은 채 새 account lock 순서를 만들지 않는다.
- policy는 application, HTTP 다중값/직렬화는 adapter, jOOQ는 persistence adapter만 소유한다. injected Clock, MateException/ErrorCode, secret 미로깅, 한국어 계약 KDoc과 함수별 주석 감사는 기존 rules를 따른다.

## 오류 복귀와 설정 변경

claim 전 실패(state 없음/잘못된 형식/미존재/재사용/만료/binding 불일치)는 기본 origin의 `/auth/callback?error=<안정 code>`로 보낸다. DB에서 origin을 읽은 사실만으로 검증됐다고 취급하지 않는다.

claim 성공 후 취소/code 누락/provider/token/account 오류는 검증된 시작 origin으로 보낸다. callback 때 저장 origin이 현 허용 목록에서 제거됐다면 credential 발급·그 주소 복귀를 하지 않고 기본 origin에 오류를 보낸다. 이후 completion/signup도 현재 목록을 재확인한다.

v1 기존 null origin은 검증 후 기본 origin으로 해석한다. 새 v1 거래는 기본 origin을 저장한다. 예상하지 못한 DB/runtime 장애의 기존 오류 경계를 유지하고 secret/외부 상세를 노출하지 않는다.

## 이전과 롤백

1. additive schema와 Backend 호환 코드를 먼저 반영한다. 목록 미설정/기존 입력이면 종전 단일 프론트 동작이다.
2. returnOrigin을 명시한 새 클라이언트만 v2. v1 fixed cookie와 v2 scoped cookie를 서로 검색/삭제하지 않는다. legacy의 동시 로그인 한계는 보존하며 v2 보장을 legacy에 약속하지 않는다.
3. 프론트 별도 slice가 returnOrigin/flowId/credentials/오류 재시작을 지원한다. 인프라 별도 slice가 허용 origin 두 개를 공급한다. 양쪽 준비 확인 후 기능을 활성화한다.
4. 새/구 Backend가 동시에 요청을 받는 배포 구간에는 v2를 활성화하지 않는다. 전환/drain은 인프라에 인계한다. Google backend callback 주소는 유지한다.
5. rollback 전에 새 프론트 flow 시작을 중지하고 단일 프론트로 복귀한다. 기존 v2는 종료/만료를 기다리거나 재로그인을 안내한다. 구버전이 진행 중 v2를 계속 처리한다고 보장하지 않는다.
6. additive 컬럼과 적용된 migration은 남긴다. schema downgrade와 migration 삭제를 하지 않는다. 구버전 Flyway의 미래 migration 처리도 호환 검증한다. refresh 형식이 같으므로 rollback을 위해 전체 session을 지우지 않는다.

## 경로 후보

MAT-234의 broad allowed_files를 구체화한 제안이다. 다음 접두사는 `mate-api/src/main/java/kr/co/mate/mate_api/`. 이 파일들에서도 이 계약 밖의 수정은 제외한다.

- global/config/properties/AuthenticationHttpProperties.kt
- global/config/AuthenticationCorsConfiguration.kt
- global/config/runtime/RuntimeConfigurationEnvironmentPostProcessor.kt (목록 조기 바인딩 검증만)
- global/exception/AuthenticationErrorCode.kt
- adapter/input/web/auth/AuthenticationRequestOriginValidator.kt
- adapter/input/web/auth/oauth/{GoogleOAuthController,GoogleOAuthSessionCompletionController,OAuthAttemptCookieWriter,OAuthSessionCompletionCookieWriter}.kt
- adapter/input/web/auth/socialsignup/{SocialSignupController,SocialSignupCookieWriter,SocialSignupWebModels}.kt
- application/port/input/auth/oauth/GoogleOAuthUseCases.kt
- application/port/input/auth/InitialBrowserSessionCompletionUseCase.kt
- application/port/input/auth/socialsignup/SocialSignupUseCases.kt
- application/port/out/auth/oauth/OAuthAuthorizationTransactionPort.kt
- application/service/auth/oauth/{GoogleOAuthService,OAuthAuthorizationTransactionService,GoogleOAuthLoginTransactionService}.kt
- 새 application/service/auth/oauth/{OAuthFrontendOriginPolicy,OAuthBrowserFlowService}.kt 및 application/port/input/auth/oauth/OAuthBrowserFlowUseCases.kt
- application/service/auth/{InitialBrowserSessionCompletionService,InitialBrowserSessionCompletionTransactionService}.kt
- application/service/auth/socialsignup/{SocialSignupService,SocialSignupTransactionService}.kt
- adapter/out/persistence/auth/oauth/OAuthAuthorizationTransactionPersistenceAdapter.kt
- adapter/out/persistence/auth/AuthCleanupPersistenceAdapter.kt
- 위 파일의 대응 `mate-api/src/test/java` tests; 추가 OAuthFrontendOriginPolicyTest, OAuthBrowserFlowServiceTest, OAuthFrontendReturnContextMigrationTest 및 필요 HTTP/CORS 회귀 테스트
- 새 `mate-api/src/main/resources/db/migration/V124__oauth_frontend_return_context.sql` (번호 충돌 시 승인 범위 내 재번호)
- implementation_plan.md

RefreshTokenCookieWriter, BrowserLoginSessionIssuer, WEB session unique index, JWT/PKCE 생성 알고리즘은 변경하지 않는다. jOOQ generated 코드는 빌드 산출물이며 직접 편집/commit하지 않는다. 설정은 기본 fallback이 있으므로 application 설정 파일의 제품 변경은 필요하지 않다.

## 내부 coding steps

구현은 별도 implement 작업에서 전체 전략/각 step 상세 전략 승인 후 수행한다. 아래는 한 Backend PR 내부 순서이며 미완성 기능을 별도 merge하지 않는다.

1. frontend-origin-contract: properties/policy, CORS·Origin, 시작 입력, legacy 바인딩. focused 설정/HTTP 회귀.
2. oauth-return-context: migration/port/persistence, claim/complete, cleanup 수명 보호. DB와 migration 회귀.
3. browser-flow-handoff: 임시 cookie/flowId, completion/signup 대상 검증, 오류 redirect, v1/v2 호환. HTTP/service/동시성 회귀.
4. slice-self-audit: 승인 계약 대조 PASS/FAIL/N/A 후 독립 test/review로 인계. 미해결 FAIL이면 인계 금지.

## 검증 계획 — 미실행

모든 Gradle은 Backend root의 `.agents/bin/gradle-safe`로만 실행하며 wrapper가 mate-api로 이동한다. compile/codegen도 동일 gate다.

Focused 후보:
```text
.agents/bin/gradle-safe test --tests '*AuthenticationHttpPropertiesTest' --tests '*AuthenticationRequestOriginValidatorTest' --tests '*OAuthFrontendOriginPolicyTest' --tests '*RuntimeBindingSafetyTest' --tests '*RuntimeParameterStoreConfigDataTest'
.agents/bin/gradle-safe test --tests '*GoogleOAuth*Test' --tests '*OAuthAuthorizationTransactionServiceTest' --tests '*OAuthBrowserFlow*Test' --tests '*OAuthSessionCompletionCookieWriterTest' --tests '*InitialBrowserSessionCompletion*Test' --tests '*SocialSignup*Test' --tests '*BrowserSessionControllerTest' --tests '*AuthCleanup*Test'
.agents/bin/gradle-safe migrationTest --tests '*OAuthFrontendReturnContextMigrationTest'
```

필수 검증: 두 origin별 기존/신규 가입·완료·갱신·logout; exact scheme/port/유사 host; credentialed CORS/preflight/거부 응답; Origin 누락/중복; returnTo 제한; 기존행/v1/v2; flowId와 cookie/Origin/target 교체; 자기 임시 cookie만 삭제; callback 두 도착 순서; 취소/만료/replay/다른 browser binding; 같은 state 한 번만 claim; 동일 계정/identity 교체; handoff가 살아 있는 cleanup; 공유 refresh 경합의 기존 실패 동작; additive schema 구버전 호환.

inspect full QC 후보: `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification`, `.agents/bin/gradle-safe migrationTest`, `git diff --check`. inspect가 당시 diff·CI 계약에 따라 확정한다. 구현 독립 test/review는 반드시 별도 작업에서 수행한다. 현재 build/test/환경 통합 결과는 없다.

## 인계와 PR slice 검산

`to-issues` 기준 Backend MAT-234 한 PR이 새 opt-in 동작과 legacy 호환을 함께 완성한다. 독립 merge/test/review/rollback이 가능하며 Frontend 변경 전에도 기존 main 동작을 유지한다. DB/API의 일부만 별도 PR로 쪼개지 않는다.

- Frontend 별도 slice: returnOrigin, callback/signup flowId, credentials, URL 정리, 오류 재시작, legacy 전환, 공유 session 제약. 실제 소유 repository와 issue는 총괄이 지정한다. MAT-148을 신규 수정 승인으로 간주하지 않는다.
- Infra 별도 slice: 허용 목록/기본 origin, Google callback 저장·TLS/DNS/Secure cookie 확인, 전환/drain/rollback. 현재 infra 학습 폴더와 MAT-232는 수정하지 않는다.
- Backend 검증 완료와 Google Console/실제 두 프론트의 end-to-end 완료는 구분한다. 배포/클라우드 설정은 이번 작업 밖이다.
- inspect 장기 문서 후보: mate-docs/docs/runtime/auth/google-browser-login.md의 단일 origin/공유 attempt/동시 로그인 설명. 갱신 최종 판정은 inspect가 한다.

## 승인 기록과 다음 작업

사용자에게 실제 Linear 계약 요약과 계획서 링크를 제시하고, refresh 미분리와 별개인 거래별 임시 cookie 변경을 명시한 뒤 최종 설계 승인을 받았다. 이 문서에서 제안/후보로 표현한 설계 항목은 해당 승인 범위에 포함되며, migration 번호 충돌 확인과 inspect의 최종 명령 선정처럼 명시적으로 후속 단계에 맡긴 사항은 그대로 유지한다.

다음 단계는 같은 branch와 이 작업 공간의 승인된 implementation_plan.md를 전달받은 별도 implement 작업이다. `.agents/bin/workflow implement`와 `check`로 시작하고 전체 구현 전략·step별 상세 전략 gate를 따른다. 현재 변경은 미커밋 계획서 한 파일이므로 HEAD만으로 새 worktree를 만들면 이 승인된 파일이 전달되지 않는다. 총괄은 실제 파일과 branch를 함께 인계해야 한다.

Linear 상태·본문은 변경하지 않았다. 합의된 상세 경로·검증·shared refresh 제약의 Linear 반영과 프론트/인프라 slice 연결은 총괄에 인계한다. 외부 변경은 실제 수정안에 대한 승인 뒤 수행한다. 장기 문서 갱신은 inspect가 판단한다.
