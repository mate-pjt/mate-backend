status: approved
readiness: ready
active_track: MAT-171-first-certificate-verification
linear_issue: MAT-171
repository: mate-backend
parent_issue: MAT-169

# MAT-171 미인증 회사의 첫 증명서 인증과 사업자번호 확인

현재 실행 기준은 MAT-171이다. 아래 MAT-172 계획은 병합된 main의 구현 기록을 보존한 것이며, 구분선 뒤에서 MAT-171의 현재 승인 계획이 이어진다.

## 함께 보존한 MAT-172 계획 기록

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

---

## 목적

사업자등록증명에서 확인한 사업자번호와 사용자의 현재 미인증 회사 번호를 비교한다. 같은 번호면 기존 회사 인증 전환을 재사용하고, 다른 번호면 사용자가 현재 회사 번호를 바로잡겠다고 명시적으로 선택한 경우에만 기존 회사·구성원·직급·권한을 보존하면서 인증한다.

미인증 단계의 `company_id`는 Mate 안에서 구성원과 설정을 함께 사용하는 회사 작업공간이다. 이 작업공간의 사업자번호는 자유 편집값이 아니며, 유효한 증명서 검증·문서관리 권한·`CORRECT_CURRENT_UNVERIFIED` 선택·대상 번호 비점유를 모두 확인한 첫 인증 transaction에서만 한 번 바로잡을 수 있다. 인증 완료 뒤 사업자번호는 바꾸지 않으며 다른 사업자번호는 새 `company_id`와 별도 회사 전환 기능으로 다룬다.

## 제외 범위

- 인증 회사의 증명서 교체·재업로드
- 증명서 기반 회사 기본정보 변경 제안
- 문서 삭제와 회사 인증 상태 변경
- 나라장터 공개정보 최신화 동작 변경
- Web 화면과 문구

## 도메인·API 계약

- 현재 이용 중인 회사 소속이 없으면 기존 신규 인증 회사 등록을 그대로 사용한다.
- 현재 이용 중인 회사가 증명서 번호와 같은 UNVERIFIED 회사면 기존 `REUSE_EXISTING` 전환을 그대로 사용한다.
- 현재 이용 중인 회사가 다른 번호의 UNVERIFIED 회사면 등록 제안에 현재 회사 ID·회사명·사업자번호와 증명서 사업자번호를 반환한다.
- 다른 번호 확인은 `CORRECT_CURRENT_UNVERIFIED` 선택으로만 진행한다. 선택하지 않으면 어떤 회사·identity·connection도 변경하지 않는다.
- 현재 회사가 VERIFIED이거나 문서관리 권한이 없으면 다른 번호 정정을 허용하지 않는다.
- 증명서 번호에 VERIFIED 또는 다른 UNVERIFIED 회사가 이미 연결돼 있으면 현재 회사를 덮어쓰거나 중복 생성하지 않고 기존 충돌 오류를 반환한다.
- 기존 `conflictChoice`는 같은 사업자번호의 회사 충돌만 담당한다. 다른 번호 확인 선택은 별도 필드로 두어 의미를 섞지 않는다.
- 번호 정정과 `VERIFIED` 전이는 반드시 한 transaction에서 함께 완료되며 둘 중 하나만 저장된 중간 상태를 허용하지 않는다.
- 번호를 바로잡아도 현재 `company_id`, 모든 구성원·직급·권한과 사용자가 만든 내부 설정은 유지한다.
- 기존 번호에서 수집한 원본 응답, 관측 이력, 가입 요청과 connection은 기존 번호의 과거 기록으로 유지하며 새 번호로 바꾸거나 삭제하지 않는다.
- 기존 번호의 공개 자료에서 현재 회사에 반영된 파생정보만 제거하고, 잠근 증명서 결과와 대상 번호의 공개정보를 근거로 현재 회사 파생정보를 다시 구성한다. 사용자 입력·수동 확정값은 제거하지 않는다.
- 현재 회사가 회사 병합 이력의 기준 회사나 원본 회사로 연결돼 있으면 이 MVP에서는 번호를 바꾸지 않고 전용 409 오류를 반환한다.

## 책임과 의존 방향

- HTTP DTO는 다른 번호 확인 응답과 사용자의 정정 선택만 전달한다.
- application service는 요청값을 도메인 선택으로 정규화하고 기존 등록 persistence port에 넘긴다.
- domain policy는 현재 소속 유무, 회사 상태, 번호 일치 여부, 사용자 선택으로 등록 경로를 결정한다.
- persistence adapter는 계정, 완료된 등록 결과, 이전·대상 번호 identity, 현재 회사·소속, 제안·문서, 관련 connection과 수집 작업을 고정 순서로 잠그고 전체 흐름만 조정한다.
- 번호 정정 writer는 기존 번호 identity의 미인증 회사 연결을 해제하고, 현재 회사 번호를 증명서 번호로 바꾸고, 대상 identity에 같은 회사 ID를 연결한다.
- 기존 `UnverifiedCompanyVerificationWriter`가 정정된 회사를 인증 정보로 전환하고 구성원·직급·권한을 보존한다.
- 외부 파생정보 정리 writer는 기존 번호의 원본·관측 이력은 그대로 두고 현재 회사에 적용된 공개 자료 기반 값과 진행 위치만 제거한다. 대상 번호 재구성은 기존 등록 promotion·확정 writer를 재사용한다.
- `unverified_company_registration_requests.business_number`는 회사의 현재 번호가 아니라 미인증 회사를 처음 만들 당시 사용한 번호 이력이다.
- 공개정보 보강 실행에는 실행 당시 사업자번호를 불변 이력으로 저장한다. 회사 번호를 바로잡은 뒤에도 과거 실행이 새 번호를 조회한 것처럼 해석하지 않는다.
- 기존 번호에서 자동 반영된 업종·공사역량·기업인증은 기존 삭제·비활성 상태를 사용해 현재값에서만 해제하고, 원본 관측과 변경 이력은 유지한다.
- 기존 번호의 공사실적 관측은 회사 연결을 유지하되 현재 조회 대상에서 제외한 시각을 기록한다.
- 기존 번호를 근거로 만든 미결 변경 제안은 새 공개자료가 대신한 것처럼 처리하지 않고, 회사 번호 정정으로 더 이상 적용할 수 없다는 상태와 사유로 끝낸다.

## transaction·동시성·실패 처리

- 외부 OCR·국세청·나라장터 호출은 등록 transaction 안에서 수행하지 않는다.
- 계정과 같은 멱등 키의 완료 결과를 먼저 잠그고, 완료 결과가 있으면 저장된 최초 결과만 반환한다.
- proposal에서 대상 번호와 현재 소속의 회사 ID·기존 번호를 미리 읽은 뒤, 기존 번호와 대상 번호 identity를 사업자번호 오름차순으로 한 번에 잠근다. 대상 identity를 먼저 단독 잠근 뒤 기존 identity를 잠그지 않는다.
- identity 다음에는 현재 회사, 현재 소속, 직급·권한, 회사 병합 이력, 공식 proposal·문서·OCR, 두 번호의 connection, 관련 공개정보 수집 작업 순서로 잠근다. connection과 수집 작업은 각 ID 오름차순으로 잠근다.
- 공식 proposal·문서를 잠근 뒤 미리 읽은 대상 번호가 그대로인지 다시 확인한다.
- 대상 identity가 VERIFIED이면 `COMPANY_ALREADY_VERIFIED`, 다른 UNVERIFIED 회사를 가리키면 안정적인 회사 충돌로 반환한다.
- 현재 회사의 인증 상태·소속·문서관리 권한·기존 identity 연결·대상 번호 비점유·정정 선택을 transaction 안에서 다시 확인한다.
- 회사 병합 이력이 현재 회사를 참조하면 `BUSINESS_NUMBER_CORRECTION_CONFLICT` 전용 409로 중단한다.
- 번호 정정, 기존 공개 자료 기반 파생정보 정리, 증명서·대상 공개정보 반영, 문서·identity 인증 완료, 등록 결과 저장을 같은 transaction에서 처리한다.
- 현재 회사 상태·소속·문서관리 권한·대상 번호 점유가 달라졌으면 전체 transaction을 되돌리고 안정적인 충돌 결과를 반환한다.
- 기존 번호의 가입 요청과 connection, 원본 응답·관측 이력은 번호와 상태를 바꾸지 않는다. 대상 번호의 connection은 기존 인증 등록 종료 규칙을 그대로 적용한다.
- 멱등 재요청은 최초 완료 결과를 그대로 반환하고 번호 정정·파생정보 정리·인증을 다시 수행하지 않는다.
- 어느 단계에서든 충돌이 나면 회사 번호, identity 연결, 회사 파생정보, 문서 상태와 등록 결과를 모두 transaction 시작 전 상태로 되돌린다.
- DB 고유 제약 위반은 중복 회사 생성이 아니라 기존 공개 오류 계약으로 변환한다.

## 보안

- 인증 principal의 account ID만 사용한다.
- 다른 번호 정정은 현재 이용 중인 회사의 구성원이면서 `COMPANY_VERIFICATION_DOCUMENT_MANAGE` 권한이 있을 때만 허용한다.
- 응답에는 비교에 필요한 회사명과 두 사업자번호만 포함하고 문서 원본·OCR 원문·외부 응답을 노출하지 않는다.
- 로그와 예외 메시지에 문서 원문이나 개인정보를 추가하지 않는다.

## Coding steps

### `mat171-mismatch-contract`

- 현재 소속 회사와 증명서 번호가 다른 경우를 표현하는 도메인 선택과 proposal/request DTO를 추가한다.
- proposal 조회에서 현재 회사 상태·번호·문서관리 권한을 읽어 확인 필요 응답 또는 권한 오류를 만든다.
- 기존 회사 없음, 같은 번호, 이미 인증된 회사 응답을 회귀시키지 않는다.

### `mat171-number-correction-contract-migration`

- `V98__company_business_number_correction.sql`에서 미인증 등록 요청의 회사 참조를 `(company_id, business_number)` 복합 참조에서 `company_id` 참조로 바꾼다.
- 과거 요청의 `business_number`와 connection은 당시 입력 이력으로 보존하고, 기존 번호 identity의 회사 연결만 해제할 수 있게 한다.
- 정정 선택을 등록 command·digest에 포함하고 선택 누락·부적합, 병합 이력, 대상 점유를 구분하는 persistence outcome과 공개 409 오류를 추가한다.
- 구버전 요청의 null 선택과 기존 멱등 digest 호환을 유지한다.

### `mat171-number-correction-state-schema`

- `V99__company_business_number_correction_state_reset.sql`에서 기존 삭제·비활성 컬럼을 이용한 자동 반영값 해제와 제거 이력을 허용한다. 기존 행은 다시 쓰지 않고 필요한 CHECK만 최소 범위로 완화한다.
- 공사실적 관측에는 회사 연결을 유지한 채 현재 조회에서 제외된 시각을 한 번만 기록할 수 있게 한다.
- 공개정보 보강 실행에는 실행 당시 사업자번호를 저장한다. 기존 실행은 가입 connection 또는 현재 회사 번호로 채우고, 구버전 application의 신규 저장도 DB가 같은 규칙으로 보완한다.
- 새 공개자료가 없는 번호 정정은 기존 미결 변경 제안을 `INVALIDATED`와 `BUSINESS_NUMBER_CORRECTED` 사유로 끝낼 수 있게 한다. `SUPERSEDED`는 실제 새 자료가 있는 기존 의미를 유지한다.
- 제안 집계는 미결 항목이 하나라도 있으면 미결, 전부 번호 정정으로 무효화됐으면 무효화, 전부 새 자료로 대체됐으면 대체, 그 밖의 모든 완료 상태 조합은 결정 완료로 본다.

### `mat171-number-correction-identity-writer`

- 번호 정정 writer가 기존·대상 identity와 현재 회사를 검증하고 같은 `company_id`의 번호 연결만 옮긴다.
- 기존 번호와 대상 번호 identity를 번호 오름차순으로 잠그고 대상 번호 점유, 회사 상태, 병합 이력을 변경 전에 다시 확인한다.
- 반대 방향 동시 정정, 대상 점유, 후속 실패 rollback을 focused test로 검증한다.

### `mat171-proposal-invalidation`

- 번호 정정 시점의 미결 변경 제안 항목을 ID 오름차순으로 잠그고 `BUSINESS_NUMBER_CORRECTED` 사유와 시각을 남겨 무효화한다.
- 이미 결정되거나 실제 새 자료로 대체된 항목은 바꾸지 않고, 항목 상태에 따라 제안 묶음 상태만 다시 계산한다.
- 무효화된 항목의 사용자 결정을 별도 충돌 사유로 거부하고, 과거 값이나 외부 원문은 응답에 추가하지 않는다.

### `mat171-performance-detachment`

- 기존 번호에서 수집한 공사실적 관측의 회사 연결과 원본은 유지하고, 현재 회사 조회에서만 빠지도록 제외 시각을 한 번 기록한다.
- 현재 조회·재사용·선택 연결 쓰기는 제외 시각을 일관되게 확인하며, 번호 정정과 동시 선택 경쟁을 막는다.

### `mat171-automatic-profile-invalidation`

- 현재 회사에 자동 반영된 업종·대표 업종·공사역량·기업인증만 기존 이력 근거를 남긴 채 해제한다.
- 사용자 확정·관리자 수락·관리자 수동값과 입찰금액 선호, 구성원·직급·권한·내부 설정은 건드리지 않는다.
- 진행 중 관리자 공개정보 조회를 ID 오름차순으로 잠가 취소하고, 각 투영 위치도 이후 새 번호 자료를 다시 처리할 수 있게 옮긴다.

### `mat171-number-correction-target-reconcile`

- 대상 번호의 실제 증명서·공개자료가 있을 때만 현재 회사의 자동 파생정보를 다시 구성하고 근거 원본과 변경 이력을 연결한다.
- 같은 안정 키의 비활성 공사역량·기업인증은 기존 행을 새 대상 자료로 다시 활성화하고, 사용자·관리자 확정값은 덮어쓰지 않는다.
- 대상 공개자료가 없으면 값을 만들지 않고 자동 영역을 빈 상태로 두며, 기존 최신 정보 불러오기 흐름이 이후 실제 자료를 채우게 한다.
- 증명서에서 선택한 주력업종은 기존 사용자 확정 writer를 재사용한다.

### `mat171-number-correction-orchestration`

- 등록 transaction에서 정정 선택과 모든 잠금 사실을 다시 확인하고 번호 정정·인증·등록 결과 저장을 한 번에 조정한다.
- 기존 `UnverifiedCompanyVerificationWriter`와 대상 번호 기준 profile promotion·업종 확정 writer를 재사용해 같은 회사 ID를 인증한다.
- 회사 없음 신규 등록과 같은 번호 전환은 기존 경로를 그대로 유지한다.
- 선택 누락·권한 없음·상태 변경·대상 VERIFIED/UNVERIFIED 점유·병합 이력·멱등 재요청·동시 점유·교차 정정·proposal 번호 변경의 통합 테스트를 추가한다.
- 번호 정정 전체 transaction에서 반대 방향 실제 경쟁과 파생정보 정리 뒤 강제 실패를 재현하여, 모든 writer 변경이 함께 원복되는지 검증한다.
- orchestration 본문에는 “완료 결과 확인 → 두 번호와 회사 잠금·재검증 → 파생정보와 번호 정정 → 인증 마무리”가 위에서 아래로 보이는 쉬운 한국어 주석을 둔다.

## 허용 경로

- `mate-api/src/main/java/kr/co/mate/mate_api/**/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/**/businessidentity/**` 중 번호 정정에 필요한 경계
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/companyregistration/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/exception/CompanyRegistrationErrorCode.kt`
- `mate-api/src/main/resources/db/migration/V98__company_business_number_correction.sql`
- `mate-api/src/main/resources/db/migration/V99__company_business_number_correction_state_reset.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/**/companyprofile/**` 중 자동 반영값 해제·과거 실행 번호·변경 제안 무효화·대상 자료 재구성에 필요한 경계
- `mate-api/src/test/**/companyregistration/**`
- `mate-api/src/test/**/businessidentity/**` 중 번호 정정 테스트
- `mate-api/src/test/**/companyprofile/**` 중 번호 정정 상태와 대상 자료 재구성 테스트
- `implementation_plan.md`

## Focused implementation validation

```bash
.agents/bin/gradle-safe test --tests '*CompanyRegistrationConflict*' --tests '*CompanyRegistrationProposal*'
.agents/bin/gradle-safe test --tests '*CompanyRegistrationBusinessNumberCorrection*' --tests '*CompanyOnboardingRequestDigest*'
.agents/bin/gradle-safe test --tests '*CompanyRegistrationPersistenceAdapterTest*'
git diff --check
```

## Inspect full QC

```bash
.agents/bin/gradle-safe test
.agents/bin/gradle-safe jacocoTestCoverageVerification
.agents/bin/gradle-safe ktlintCheck
git diff --check
```

## 배포 취소·문서 영향

- V98은 과거 미인증 등록 요청의 번호를 당시 입력 이력으로 보존하기 위해 회사 참조 제약을 완화하는 forward migration이다. 기존 코드도 완화된 제약에서 동작하지만, 번호 정정 데이터가 생긴 뒤 복합 참조를 단순 복원할 수는 없다.
- V99는 기존 행을 다시 쓰지 않고 자동 반영값의 기존 삭제·비활성 전이, 공사실적 현재 적용 해제, 실행 당시 번호, 미결 제안 무효화 상태를 추가한다. 과거 보강 실행의 사업자번호만 가입 connection 또는 현재 회사 번호로 채운다.
- V99 적용 뒤 새 상태를 읽을 수 있는 application을 전체 배포하고 나서 번호 정정 transaction을 사용한다. 이전 application은 현재 조회 제외 시각과 새 제안 상태를 모르므로 새 상태가 저장된 뒤 이전 버전으로 되돌리지 않는다.
- 번호 정정이 실행되기 전에는 V98·V99를 유지한 채 application을 이전 버전으로 되돌릴 수 있다. 실행 뒤에는 번호 정정 입구를 막고 새 상태를 이해하는 버전으로 전진 복구한다.
- 제약을 원복해야 한다면 정정된 이력과 무효화된 제안을 처리하는 별도 보상 migration과 검증이 필요하다.
- 기존 필드는 유지해 구버전 Web 요청을 허용하되, 다른 번호 정정은 새 선택 없이는 실행하지 않는다.
- 회사 번호 정정이라는 장기 도메인 규칙은 inspect에서 기존 회사 등록 문서와 실제 동작이 달라지는지 확인한다.

## 완료 조건

- Linear MAT-171의 `Done when`, `Non-goals`, `Risk checks`를 모두 만족한다.
- 다른 번호는 사용자 확인 전까지 어떤 영구 상태도 바꾸지 않는다.
- 승인 뒤에도 대상 번호 점유와 권한을 transaction 안에서 다시 확인한다.
- 승인된 정정과 인증은 같은 transaction에서만 완료되고, 실패하면 회사 번호와 파생정보가 함께 원복된다.
- 기존 번호의 raw·관측·request·connection은 기존 번호 이력으로 남고 현재 회사에 적용된 자동 파생값만 대상 번호 기준으로 교체된다.
- 인증 완료 뒤 같은 회사 ID의 사업자번호를 다시 바꾸는 경로가 없다.
- 기존 신규 회사 등록과 같은 번호 미인증 회사 인증 전환 테스트가 통과한다.
