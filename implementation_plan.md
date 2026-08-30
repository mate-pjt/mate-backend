status: approved
readiness: ready
active_track: MAT-172-notification-recipient-email
linear_issue: MAT-172
repository: mate-backend
parent_issue: MAT-166

# MAT-172 알림 수신 이메일 설정과 대체 이메일 인증

## 목적

로그인 identity인 Google subject와 가입 당시 이메일 snapshot을 바꾸지 않으면서, 사용자가 공고 알림을 받을 이메일을 가입 이메일 또는 인증한 대체 이메일 중 하나로 선택하게 한다.

이 PR은 이메일 수신처만 완성한다. 공고 알림 종류 설정, 실제 공고 메일 발송, Web Push와 기존 서비스 내부 알림은 후속 기능으로 남긴다.

## 도메인·데이터 계약

- `accounts.email`은 가입 당시 Google 인증 이메일 snapshot이며 이 기능에서 수정하지 않는다.
- 알림 이메일 설정이 아직 없으면 가입 이메일이 현재 수신처다.
- 계정은 인증된 대체 이메일을 최대 하나 보관하며, 다른 계정이 같은 대체 이메일을 사용할 수 있다.
- 수신처는 `SIGNUP_EMAIL` 또는 `ALTERNATE_EMAIL` 중 하나다. 대체 이메일이 없으면 `ALTERNATE_EMAIL`을 선택할 수 없다.
- 대체 이메일 인증에 성공하면 기존 대체 이메일을 교체하고 즉시 현재 수신처로 선택한다.
- 가입 이메일로 다시 전환해도 인증된 대체 이메일은 보관한다.
- 인증 도중 취소·만료·오입력·메일 발송 실패가 발생해도 기존 설정은 바뀌지 않는다.
- 인증 요청은 계정별 최신 한 건만 임시 보관한다. 재전송은 이전 요청을 삭제하고 새 요청으로 교체하므로 최신 코드만 유효하다.
- 인증 요청에는 4자리 원문이 아니라 전용 runtime key로 계산한 HMAC digest만 저장한다.
- 인증번호는 3분 동안 유효하고 발송 요청 후 60초부터 재전송할 수 있다. 입력 한도를 소진한 최신 요청은 삭제하지 않고 잠근 채 유지하며 다음 발송 가능 시점의 교체로 해제한다.
- 최초 시작 API를 다시 호출해도 최신 요청의 `requestedAt`으로부터 60초가 지나기 전에는 새 메일을 발송하지 않는다. 시작과 재전송은 같은 계정별 cooldown을 공유한다.
- 정규화한 대체 이메일이 가입 이메일과 같으면 별도 수신처로 인증할 수 없으며 `400`으로 거부한다.
- 완료·만료·잠김·발송 실패 이력과 실패 사유는 저장하지 않는다.

## API 계약

모든 API는 로그인한 `AccountPrincipal` 본인의 데이터만 처리하고 `Cache-Control: no-store`인 `CommonResponse<T>`를 반환한다.

### 설정 조회

`GET /api/v1/me/notification-email-settings`

- 응답: `signupEmail`, `alternateEmail`, `recipientType`, `recipientEmail`
- 저장 행이 없으면 `recipientType=SIGNUP_EMAIL`, `recipientEmail=accounts.email`을 반환한다.

### 수신처 전환

`PATCH /api/v1/me/notification-email-settings`

- 요청: `recipientType` (`SIGNUP_EMAIL` 또는 `ALTERNATE_EMAIL`)
- 응답: 변경된 설정
- 인증된 대체 이메일 없이 `ALTERNATE_EMAIL`을 선택하면 `409 NOTIFICATION_ALTERNATE_EMAIL_REQUIRED`를 반환한다.

### 대체 이메일 인증 시작·재전송

- `POST /api/v1/me/notification-email-verifications`
  - 요청: `email`
- `POST /api/v1/me/notification-email-verifications/{verificationId}/resend`

두 API는 `verificationId`, `expiresAt`, `resendAvailableAt`을 반환한다. 60초 전 재전송은 `429`와 재시도 가능 시간을 반환한다. 존재하지 않거나 본인 것이 아닌 ID는 같은 공개 오류로 처리한다.

인증 시작도 계정의 기존 최신 challenge가 60초 cooldown 안에 있으면 같은 `429` 계약을 사용한다. 입력 이메일은 `Email`로 정규화한 뒤 가입 이메일과 같으면 `400 NOTIFICATION_ALTERNATE_EMAIL_SAME_AS_SIGNUP`을 반환한다.

### 대체 이메일 인증 확인

`POST /api/v1/me/notification-email-verifications/{verificationId}/confirm`

- 요청: 숫자 4자리 `code`
- 성공 응답: 대체 이메일이 즉시 선택된 최신 설정
- 만료는 `410`, 잘못된 코드 또는 다른 계정 요청은 안전한 공통 인증 실패, 입력 한도 소진 뒤의 요청은 `429` 잠김 오류로 구분한다.

## 책임과 의존 방향

- Web controller는 principal·요청 DTO를 command로 바꾸고 HTTP 응답만 조립한다.
- 설정 application service는 현재 설정 조회와 가입/대체 이메일 수신처 전환만 맡는다.
- 인증 orchestration service는 DB 준비가 끝난 인증번호를 transaction 밖에서 메일로 보내고 성공·실패 후처리를 호출한다.
- 인증 transaction service는 계정 잠금, 60초 재전송 판단, 최신 요청 교체, 오입력 횟수, 만료, 인증 성공 시 설정 교체를 원자적으로 처리한다.
- challenge와 setting persistence adapter는 jOOQ 행 읽기·쓰기만 수행한다.
- secret adapter는 4자리 난수 생성, domain-separated HMAC digest와 timing-safe 비교만 수행한다.
- mail adapter는 인증번호 메일 렌더링과 `JavaMailSender` 호출만 수행한다.
- application/domain 계층은 jOOQ record, SMTP, HTTP DTO에 의존하지 않는다.

## DB 계약

`V97__notification_recipient_email.sql`에서 다음 두 테이블을 추가한다.

- `account_notification_email_settings`
  - `account_id` PK/FK
  - nullable `alternate_email`
  - `recipient_type`
  - `created_at`, `updated_at`
  - 대체 이메일 선택 시 값이 반드시 존재하도록 CHECK
- `notification_email_verification_challenges`
  - `id` UUID PK
  - `account_id` UNIQUE/FK: 계정별 최신 요청 한 건
  - `target_email`, `code_digest`, `failed_attempt_count`
  - `requested_at`, `expires_at`, `updated_at`
  - 이메일 정규화, digest, 0..5 실패 횟수와 만료 시각 CHECK

기존 애플리케이션은 신규 테이블을 참조하지 않으므로 migration을 먼저 배포할 수 있다. 롤백 시 기존 기능에는 영향이 없고, 이 기능만 비활성화한 뒤 두 테이블을 후속 migration으로 제거할 수 있다.

## 실패·재시도·동시성·보안

- 모든 설정·인증 API는 ACTIVE 계정만 허용한다.
- 준비 transaction에서 Account 행을 잠가 같은 계정의 시작·재전송·확인이 직렬화되게 한다.
- 메일 발송은 DB transaction 밖에서 수행한다. 발송 실패 시 같은 challenge ID인 경우에만 삭제해 더 최신 요청을 지우지 않는다.
- 메일 발송 후 프로세스가 중단되어도 사용자가 실제 받은 코드는 남은 challenge로 확인할 수 있다. 받지 못했다면 60초 뒤 재전송한다.
- 확인 transaction은 challenge를 잠그고 만료와 소유권을 다시 검사한 뒤 성공할 때만 설정 upsert와 challenge 삭제를 함께 commit한다.
- 이메일과 인증번호 원문을 로그, 예외 메시지, command/result의 `toString()`에 노출하지 않는다.
- 4자리 코드 digest는 단순 SHA-256이 아니라 별도 환경 secret 기반 HMAC-SHA256을 사용한다.
- HMAC key는 local/test profile에만 명시적인 개발·테스트 기본값을 둔다. dev/prod는 환경 secret 누락 또는 잘못된 길이를 애플리케이션 시작 시 거부한다.
- HMAC key 교체로 교체 시점 이전의 최대 3분짜리 pending challenge가 무효화되는 것은 허용한다. 설정된 수신 이메일에는 영향이 없다.
- 공고 이메일 설정 종류는 이번 DB/API에 미리 만들지 않는다. 후속 slice의 기본값은 모두 OFF다.

## Coding steps

### 1. 저장 계약과 보안 primitive

- V97 migration, 수신처 enum·challenge read model, setting/challenge output port를 추가한다.
- 발신 주소·HMAC key만 소유하는 전용 properties와 secret port/adapter로 4자리 코드 생성·검증 계약을 만든다. 3분·60초·5회 정책은 인증 service의 명명된 고정값으로 둔다.
- migration과 secret adapter focused test로 제약과 digest 비노출을 검증한다.

### 2. 설정 조회·전환

- setting persistence adapter와 설정 service를 구현한다.
- 기본 가입 이메일, 대체 이메일 보관, 두 수신처 전환과 ACTIVE 계정 경계를 검증한다.

### 3. 인증 수명주기와 메일 발송

- challenge persistence, transaction service, orchestration service와 mail port/adapter를 구현한다.
- 3분 만료, start/resend 공통 60초 발송 간격, 최신 요청 교체, 5회 오입력, 발송 실패 cleanup과 동시성 fence를 검증한다.

### 4. HTTP 계약

- 조회·전환·시작·재전송·확인 controller와 DTO, 전용 ErrorCode를 추가한다.
- authentication, validation, no-store, 공개 오류와 OpenAPI 계약을 검증한다.

## 주석 기준

- 외부 메일 발송 전후 transaction 분리, 최신 challenge 교체, 성공 시 설정 교체처럼 흐름을 건너가는 호출 바로 위에 실제 결과와 다음 단계가 드러나는 한국어 주석을 둔다.
- self-explanatory getter, DTO 변환, 단순 delegation에는 형식적인 주석을 추가하지 않는다.
- 새롭거나 의미 있게 변경한 production 함수는 한국어 KDoc 또는 해당 구현 이유가 필요한 지점의 주석을 갖는다.

## 검증

Coding step별 focused validation:

```bash
.agents/bin/gradle-safe migrationTest --tests '*NotificationEmail*MigrationTest'
.agents/bin/gradle-safe test --tests '*NotificationEmail*SecretAdapterTest'
.agents/bin/gradle-safe test --tests '*NotificationEmailSetting*'
.agents/bin/gradle-safe test --tests '*NotificationEmailVerification*'
.agents/bin/gradle-safe test --tests '*NotificationEmail*ControllerTest'
git diff --check
```

Inspect full QC:

```bash
.agents/bin/gradle-safe ktlintCheck
.agents/bin/gradle-safe test
git diff --check
```

실제 연동 E2E에서는 local SMTP 수신함으로 시작·재전송·4자리 코드 확인·가입 이메일 복귀를 검증한다. 실제 공고 이메일 발송과 Web Push는 검증 대상이 아니다.

## 제외 범위

- 공고 알림 종류 토글과 실제 공고 이메일 생성·예약·중복 방지·재시도
- 사용자가 특정 공고를 알림받기로 등록하는 기능
- Web Push와 Service Worker
- 기존 `account_notifications` 저장·조회 변경
- 가입 이메일 또는 Google identity 수정
- 대체 이메일의 계정 간 유일성 강제
- 완료·실패 challenge 이력, 실패 사유, 별도 운영 화면
