# MAT-149 Google 소셜 로그인·신규 가입

status: approved
readiness: ready
active_track: MAT-149-google-social-auth
linear_issue: MAT-149
repository: mate-backend
parent_issue: MAT-143
baseline: origin/main@5ff285e

## 목적

고객 계정의 인증 방식을 Google 소셜 인증으로 전환한다. 하나의 `Google로 계속하기` 흐름이 기존 회원의 로그인과 신규 회원의 가입 시작을 모두 처리하며, 가입 완료 전에는 Account를 만들지 않는다.

현재 서비스는 배포 전이므로 이 PR 안에서 기존 고객용 이메일 인증·비밀번호 로그인·비밀번호 회원가입을 제거한다. 기존 BrowserSession, access token, refresh token 보안 경계와 운영자 인증은 유지한다.

## 사용자 흐름

### 기존 회원

1. 사용자가 `Google로 계속하기`를 선택한다.
2. Backend가 일회용 OAuth 시도와 브라우저 바인딩 정보를 만들고 Google 인증 화면으로 이동시킨다.
3. callback에서 Google 응답과 ID token을 검증하고 `(GOOGLE, sub)`로 가입 계정을 찾는다.
4. 활성 계정이면 기존 WEB 세션 교체 정책으로 refresh session을 발급하고 안전한 내부 `returnTo`로 복귀시킨다.
5. access token은 URL에 넣지 않는다. Web은 기존 refresh endpoint를 호출해 JSON으로 받는다.

### 신규 회원

1. 검증된 `(GOOGLE, sub)`가 없으면 Account 대신 짧은 수명의 일회용 가입 거래를 만든다.
2. 가입 화면에는 Google이 확인한 이메일, 제안 이름과 현재 필수 약관 버전을 제공한다.
3. 사용자는 이름을 확정하고 선택적으로 생년월일·휴대폰 번호를 입력하며 필수 약관에 동의한다.
4. 최종 확인 transaction에서 Account, Google identity, 약관 동의 증거, BrowserSession을 원자적으로 생성한다.
5. 완료 후 `바로 시작`, `기존 회사 찾기`, `회사 등록`의 다음 행동을 제공한다.

가입을 중단하거나 가입 거래가 만료되면 부분 Account는 남지 않는다.

## 도메인·데이터 계약

- 로그인 식별자는 이메일이 아니라 변경되지 않는 `(provider, subject)`다. Google에서는 검증된 `sub`를 사용한다.
- 서로 다른 provider가 같은 이메일을 반환해도 자동으로 같은 계정으로 합치지 않는다. 향후 로그인된 사용자의 명시적 계정 연결로만 처리한다.
- Google 이메일은 `email_verified=true`인 claim만 가입 이메일로 사용한다.
- 가입 이메일은 가입 시점의 확인된 snapshot이며 로그인 식별자가 아니다. 이후 Google 이메일이 바뀌어도 자동 갱신하지 않는다.
- 가입 이메일은 향후 알림 설정의 `가입한 이메일로 받기` 후보가 될 수 있다. 별도 알림 이메일은 별도 인증 기능에서 다룬다.
- 공통 SMTP 설정·전송 의존성·health 경계는 유지하되, 별도 알림 이메일 주소와 소유권 인증은 Account나 로그인 identity가 아닌 향후 별도 aggregate/lifecycle이 소유한다.
- 이름은 가입 완료에 필수다. Google이 주지 않으면 사용자가 직접 입력한다.
- 생년월일과 휴대폰 번호는 선택 입력이며 현재 단계에서는 Google People API로 가져오지 않는다. 휴대폰 번호는 미인증 프로필 값이고 인증·복구 근거로 쓰지 않는다.
- 필수 약관은 `약관 코드 + 버전 + 동의 시각`의 불변 증거로 저장한다. 현재 서비스 이용약관과 개인정보 처리방침의 최신 버전 동의가 모두 있어야 가입된다.
- Google identity는 한 Account에 provider별 하나만 연결할 수 있고 `(provider, subject)`는 전체에서 유일하다.
- OAuth 시도와 신규 가입 거래는 짧은 수명, 일회용, 상태 전이 가능한 데이터다. 만료·사용 완료·실패 거래는 cleanup 대상이다.
- Google access token, refresh token, authorization code와 ID token 원문은 DB에 저장하지 않는다.

## API 계약

### OAuth 시작

```http
GET /api/v1/auth/oauth/google/authorizations?returnTo={optional}
```

- Google Authorization Code flow를 시작하고 302로 이동한다.
- `openid profile email`만 요청한다.
- state, nonce, PKCE와 짧은 수명의 host-only HttpOnly OAuth 시도 cookie로 요청 브라우저를 묶는다.
- `returnTo`는 서비스 내부 상대 경로만 허용한다. 없거나 안전하지 않으면 공고 목록으로 대체한다.

### Google callback

```http
GET /api/v1/auth/oauth/google/callback
```

- authorization code를 교환하고 ID token의 signature, issuer, audience, expiration, nonce와 verified email을 검증한다.
- 기존 회원이면 refresh cookie를 발급하고 Web callback으로 이동한다.
- 신규 회원이면 가입 거래 cookie를 발급하고 Web 가입 화면으로 이동한다.
- access token과 OAuth secret은 redirect URL에 넣지 않는다.
- 외부 오류 상세는 노출하지 않고 안정적인 Mate 오류 코드만 전달한다.

### 진행 중인 소셜 가입 조회

```http
GET /api/v1/auth/social-signups/current
```

- 가입 거래 cookie를 사용해 verified signup email, 제안 이름·프로필 이미지, 현재 필수 약관 코드·버전을 반환한다.
- 만료·사용 완료·브라우저 불일치 거래는 인증 오류로 응답한다.

### 소셜 가입 완료

```http
POST /api/v1/auth/social-signups
```

- 이름, 선택 생년월일·휴대폰 번호, 동의한 약관 코드·버전을 입력받는다.
- 성공하면 기존 `AuthenticationResponse` 형식과 refresh cookie를 제공하되 다음 행동에 `바로 시작`, `기존 회사 찾기`, `회사 등록`을 표현한다.
- 같은 거래 재사용, 이미 가입된 identity, 현재 버전이 아닌 필수 약관은 거부한다.

### 기존 세션 API

- `/api/v1/auth/token/refresh`, `/api/v1/auth/logout`과 access JWT 인증 방식은 유지한다.
- OAuth navigation endpoint는 302 응답이며 JSON endpoint는 기존 `CommonResponse` 규칙을 유지한다.

## 책임과 의존 방향

- Web adapter는 path/query/cookie/redirect 경계와 HTTP DTO 변환을 담당한다. Google 규칙이나 가입 transaction을 직접 구현하지 않는다.
- Application은 기존 회원 로그인과 신규 가입의 분기, 일회용 거래 상태 전이, 계정 생성 원자성, 세션 발급과 약관 검증을 조율한다.
- Google outbound adapter는 authorization URL 생성, code 교환, ID token 검증과 최소 프로필 정규화만 담당한다. Account나 BrowserSession을 알지 않는다.
- Persistence adapter는 OAuth 시도, social identity, 가입 거래, 약관 동의와 계정·세션의 저장 원자성을 제공한다. Google HTTP 호출은 DB transaction 안에서 수행하지 않는다.
- 기존 BrowserSession rotation/revocation과 access token 발급·검증은 재사용한다.
- Account는 가입 이메일 snapshot과 사용자 프로필을 보유하고, 인증 provider의 subject는 별도 identity 경계가 보유한다.
- 구현 에이전트가 승인된 계약을 지키는 범위에서 구체 타입·함수·파일 배치를 결정한다. 반환 타입만 다른 동일 시그니처나 계층 간 persistence 타입 누출은 허용하지 않는다.

## 저장 구조·마이그레이션

- `account_social_identities`: Account와 provider subject의 유일한 연결, 생성 시각과 마지막 인증 시각.
- `oauth_authorization_transactions`: digest 처리한 state·브라우저 바인딩·nonce, 암호화한 PKCE verifier, 안전한 returnTo, lifecycle과 만료 시각. verifier는 callback claim 때 메모리로 인계하고 저장값을 즉시 제거한다.
- `social_signup_transactions`: digest 처리한 가입 token, provider subject, verified signup email, 제안 프로필, lifecycle과 만료 시각.
- `account_agreement_acceptances`: Account별 약관 코드·버전·동의 시각의 불변 증거.
- Account에는 선택 생년월일을 추가하고, Google 가입 계정은 password 없이 생성 가능하게 전환한다.
- 이메일 unique/login 의존성을 제거한다. 이메일은 non-null 가입 snapshot으로 유지하되 identity uniqueness를 담당하지 않는다.
- 미배포 단일 V78 migration에서 Google 로그인·가입 경계를 추가하고 기존 이메일 verification challenge, signup grant와 고객 password credential schema를 최종 형태로 제거한다.
- 기존 로그인 세션 table과 JWT key/config는 유지한다.

## Transaction·동시성·실패 계약

- OAuth 시작 정보 생성과 callback claim은 짧은 DB transaction으로 분리한다.
- callback은 OAuth 거래를 원자적으로 claim한 뒤 DB transaction 밖에서 Google code를 교환한다. 일회용 code 교환 실패 시 같은 시도를 자동 재사용하지 않고 새로 시작한다.
- 외부 검증 성공 후 기존 identity 로그인 또는 신규 가입 거래 생성만 별도 transaction으로 확정한다.
- 가입 완료는 가입 거래 lock, identity 재확인, 최신 약관 검증, Account·identity·동의·session 생성, 거래 consume을 한 transaction에서 수행한다.
- 같은 Google sub의 동시 가입은 DB unique constraint와 transaction 결과로 하나만 성공한다.
- 비활성 Account는 Google 인증에 성공해도 로그인되지 않는다.
- 기존 회원 로그인은 현재 WEB session 교체 정책을 유지한다.
- 만료·완료·실패 OAuth/가입 거래는 기존 cleanup scheduler 경계에 통합한다.

## 보안 계약

- Google client secret과 redirect URI는 환경별 설정으로 주입하고 저장소에 실제 secret을 커밋하지 않는다.
- callback URI는 환경별 exact value를 사용하며 로컬 기본값은 `http://localhost:8080/api/v1/auth/oauth/google/callback`이다.
- state와 브라우저 cookie binding, nonce, PKCE를 모두 검증한다.
- Google ID token은 공식 issuer, configured client audience, signature, expiry와 nonce를 검증한다. email claim만으로 인증하지 않는다.
- OAuth/가입/refresh cookie는 host-only, HttpOnly, SameSite=Lax이며 운영에서는 Secure다.
- state, nonce, verifier, code, Google token, refresh token, client secret과 가입 token 원문은 로그에 남기지 않는다.
- audit log에는 안전한 내부 attempt/account/session 식별자와 결과만 남긴다.
- Google outbound 연결에는 제한된 connect/read timeout을 둔다.
- redirect는 control character, backslash, `//`, 외부 URL과 과도한 길이를 거부한다.

## 기존 고객 인증 제거

같은 PR에서 다음 고객용 흐름을 제거한다.

- 이메일 인증 요청·확인·재전송
- 이메일+비밀번호 로그인
- 이메일 인증 grant 기반 비밀번호 회원가입
- 고객 password hash/credential domain과 persistence
- signup verification mail adapter, template와 전용 설정
- 이메일/IP 로그인 rate limit 중 제거된 흐름에만 필요한 scope와 데이터
- 제거된 endpoint의 OpenAPI와 테스트

PlatformOperator의 관리자 인증은 별도 경계이므로 변경하지 않는다. BrowserSession refresh/logout, access JWT, 계정 상태 검증과 회사 membership 조회도 유지한다.

## Coding steps

### `mat149-step1-google-existing-account-login`

- Google Authorization Code 시작·callback과 OAuth 일회용 거래를 완성한다.
- Google identity 저장 경계와 기존 Account 연결 조회를 제공한다.
- state/browser binding/nonce/PKCE/ID token 검증 후 기존 활성 회원의 BrowserSession을 발급한다.
- 내부 returnTo, callback 실패, 비활성 계정, 중복 callback, Google timeout과 secret 비노출을 focused test로 고정한다.
- 다음 step이 compile 가능한 additive migration만 적용하고 기존 고객 인증은 아직 제거하지 않는다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*GoogleOAuth*Test' --tests '*SocialIdentity*Test' --tests '*BrowserSession*Test'
git diff --check
git diff --name-only
```

### `mat149-step2-google-new-account-signup`

- 신규 sub의 가입 거래 생성, 현재 가입 정보 조회와 최종 가입 API를 완성한다.
- verified signup email, 필수 이름, 선택 생년월일·휴대폰, 버전 있는 약관 동의를 검증한다.
- Account·identity·agreement·BrowserSession의 원자적 생성과 세 가지 가입 후 행동을 연결한다.
- 중단 시 Account 미생성, 만료/재사용, 동시 동일 sub 가입, 누락 이름, 미검증 이메일, 구버전 약관과 transaction rollback을 focused test로 고정한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*SocialSignup*Test' --tests '*AgreementAcceptance*Test' --tests '*Account*Test'
git diff --check
git diff --name-only
```

### `mat149-step3-remove-customer-password-auth`

- 고객용 이메일 verification·password login·password signup 코드와 HTTP 계약을 제거한다.
- Account/persistence/schema/config를 소셜 identity 기준으로 최종 정리하고 cleanup을 OAuth/가입 거래에 맞춘다.
- PlatformOperator 인증, refresh/logout, access JWT, 계정 상태와 membership 동작이 유지되는지 focused regression으로 확인한다.
- OpenAPI와 보안 공개 경로에서 제거된 endpoint가 더 이상 노출되지 않는지 검증한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*Authentication*Test' --tests '*BrowserSession*Test' --tests '*AccessAuthentication*Test' --tests '*OpenApiConfigTest'
git diff --check
git diff --name-only
```

### `mat149-step4-browser-session-cookie-serialization`

- 기존 Account callback은 refresh cookie를 직접 덮어쓰지 않고 전용 path의 짧은 HttpOnly completion cookie만 발급한다.
- exact Origin을 검증하는 session completion API가 새 session credential을 검증해 access JWT와 회사 문맥을 반환하고, 성공할 때만 표준 refresh cookie로 승격한다.
- completion은 refresh digest를 회전하지 않아 응답 유실 후 같은 credential 재요청이 멱등이며, 일반 refresh의 mismatch 폐기 정책을 재사용하지 않는다.
- invalid·expired·inactive 실패는 completion cookie만 지우고 기존 refresh cookie와 session을 변경하지 않는다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*GoogleOAuthControllerTest' --tests '*OAuthSessionCompletion*Test' --tests '*InitialBrowserSessionCompletion*Test' --tests '*SecurityTest' --tests '*OpenApiConfigTest'
git diff --check
git diff --name-only
```

### `mat149-step5-local-oauth-placeholder`

- local profile은 Google 설정 없이도 서버와 통합 테스트가 부팅되도록 명시적인 비운영 placeholder를 사용한다.
- dev/prod는 Google client secret과 OAuth encryption key 환경변수가 없으면 기존처럼 fail-fast 한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*MateApiApplicationTests' --tests '*BidNoticeListSourcePayloadPersistenceAdapterTest' --tests '*PropertiesBindingTest'
git diff --check
git diff --name-only
```

### `mat149-step6-migration-fixture-final-schema`

- 최신 V78까지 적용한 migration test의 고객 Account fixture를 password 없는 최종 `(email, status)` schema에 맞춘다.
- 실제 pre-V78 역사 검증과 `platform_operators.password_hash` 계약은 유지한다.

Focused validation:

```bash
.agents/bin/gradle-safe migrationTest --tests '*AccountBusinessConnectionMigrationTest' --tests '*CompanyDocument*MigrationTest' --tests '*SignupEnrichmentCompatibilityMigrationTest' --tests '*CompanyProfile*MigrationTest' --tests '*PublicProcurementPerformanceMigrationTest' --tests '*NaraCompanyIndustryMigrationTest'
git diff --check
git diff --name-only
```

### `mat149-step7-coverage-contracts`

- inspect가 찾은 새 인증 클래스의 per-class 80% 결손을 기준 완화나 production 변경 없이 실제 동작 테스트로 보완한다.
- 세션 발급·completion·OAuth 상태 전이·Google 실패 매핑·cleanup row 수명주기와 cookie 속성을 성공/실패/재시도 경계에서 검증한다.
- credential/data carrier는 secret redaction과 유효·무효 값 불변식을, private companion은 OAuth 공개 오류·issuer·인코더 allowlist 계약을 검증한다.
- focused 실행이 JaCoCo execution data를 교체하므로 implement에서는 대상 클래스 비율을 report에서 검산하고, 저장소 전체 판정은 inspect의 단일 clean build에서 수행한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*GoogleOAuth*Test' --tests '*InitialBrowserSessionCompletion*Test' --tests '*BrowserLoginSessionIssuerTest' --tests '*AuthCleanupPersistenceAdapterTest' --tests '*AuthenticationBoundaryValueTest'
.agents/bin/gradle-safe ktlintCheck
git diff --check
git diff --name-only
```

## done_when

- 하나의 Google flow가 기존 sub는 로그인시키고 신규 sub는 Account 없이 가입 화면으로 분기한다.
- 인증 판단이 verified Google `sub`를 기준으로 하며 이메일 변경·동일 이메일·provider 충돌이 로그인 identity를 바꾸지 않는다.
- 신규 가입은 최신 필수 약관과 이름을 요구하고, 최종 확인 전에는 Account가 없다.
- Account·Google identity·약관 동의·BrowserSession이 한 transaction으로 생성되며 동시 중복 가입이 하나만 성공한다.
- access token과 OAuth/refresh/signup secret이 redirect URL, DB 불필요 column 또는 로그에 노출되지 않는다.
- 기존 Account callback의 새 session credential은 전용 completion cookie에서만 전달되고, completion 성공 전 기존 refresh cookie를 변경하지 않는다.
- OAuth 재사용·CSRF·nonce mismatch·잘못된 issuer/audience/signature·expired token·외부 timeout이 안전하게 거부된다.
- 내부 returnTo만 허용되고 운영 cookie 보안 속성이 유지된다.
- 기존 고객 이메일 인증·비밀번호 로그인·비밀번호 회원가입과 관련 schema/config가 제거된다.
- PlatformOperator 인증과 BrowserSession refresh/logout, access JWT, 계정 상태·membership 조회가 회귀하지 않는다.
- 로컬 환경에서 실제 Google client 설정으로 기존 회원 로그인과 신규 가입을 E2E 검증할 수 있다.

## 제외 범위

- Naver Backend 인증 동작
- Google People API를 통한 생년월일·휴대폰 가져오기와 추가 동의
- 가입 이메일 외 별도 알림 이메일 등록·인증·발송
- 비밀번호, 이메일/휴대폰 기반 계정 찾기와 계정 복구
- 서로 다른 provider 계정 자동 병합 또는 계정 연결 UI
- 기존 이메일 회원의 Google identity backfill·마이그레이션
- 회사 찾기·회사 등록·소속 신청·회사 권한 구현
- mate-web-reference와 mate-frontend 변경

## allowed_files

- `implementation_plan.md`
- `mate-api/build.gradle.kts`
- `mate-api/src/main/resources/db/migration/V78__*.sql`
- `mate-api/src/main/resources/application.yml`
- `mate-api/src/main/resources/config/application-api.yml`
- `mate-api/src/main/resources/config/application-mail.yml`
- 제거 대상 `mate-api/src/main/resources/mail-templates/**`, `mail-assets/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/auth/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/account/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/{port,service}/**/auth/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/account/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/**/auth/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/**/auth/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/account/**`
- 인증에 직접 연결된 global config/properties/security/exception/OpenAPI 파일
- 위 production 변경에 대응하는 auth/account/config/security/OpenAPI test
- V78 최종 Account schema를 사용하는 기존 persistence·migration test fixture와 최신 schema migration assertion

## risk_checks

- Google HTTP 호출을 DB transaction 안에서 수행하지 않는가
- email claim이나 표시 이메일로 Account를 조회·병합하지 않는가
- state만 확인하고 브라우저 binding, nonce 또는 PKCE를 누락하지 않는가
- ID token signature·issuer·audience·expiration·nonce·email_verified를 모두 검증하는가
- callback·signup 거래를 재사용하거나 동시 요청이 Account를 중복 생성할 수 있는가
- 가입 완료 실패가 Account, identity, agreement, session 중 일부만 남기는가
- Google token이나 refresh/signup secret 원문을 DB·URL·로그에 남기는가
- 외부 returnTo/open redirect와 OAuth 오류 상세 노출이 가능한가
- OAuth 실패나 cleanup이 유효한 BrowserSession을 잘못 폐기하는가
- email/password 제거가 PlatformOperator 인증이나 access/refresh session까지 삭제하는가
- 과거 이메일 unique/password 전제가 Account mapper나 DB schema에 남는가
- `가입한 이메일로 받기`와 향후 별도 인증 알림 이메일의 의미가 섞이는가

## rollback

- 아직 배포 전이므로 이 PR은 Google 설정과 Web 계약이 준비된 시점에 함께 반영한다.
- 배포 전에 문제가 발견되면 PR 전체를 되돌리고 DB를 재생성할 수 있다.
- V78은 고객 password/verification schema를 제거하므로 적용 후 운영 data를 보존한 채 단순 코드 rollback하는 것은 지원하지 않는다. 배포 후 문제는 forward-fix migration으로 복구한다.
- 이 trade-off는 기존 고객 데이터가 없는 배포 전 전환이라는 전제에서만 허용한다.

## Final validation

- implement 단계에서는 각 coding step의 focused validation만 실행한다.
- test/review workflow는 diff 기반 보안·실패·동시성 시나리오를 독립 검증한다.
- inspect workflow에서 `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification`과 `git diff --check`를 한 번 실행한다.
- inspect 이후 로컬 Google OAuth 설정으로 기존 계정 로그인, 신규 가입, 가입 중단, callback 재사용과 refresh/logout E2E를 확인한다.
