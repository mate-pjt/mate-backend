---
status: approved
readiness: ready
active_track: MAT-233-ses-api-mail
linear_issue: MAT-233
repository: mate-backend
parent_issue: none
---

# MAT-233 운영 메일의 SES API 전환 — 승인된 설계

2026-09-29 사용자가 설계 구조와 운영 mail health 제거를 "좋아"로 승인했다.
설계 승인 기록이며 구현·테스트·리뷰·inspect를 수행한 기록이 아니다.
현재 범위 원천은 [Linear MAT-233](https://linear.app/mate-pjt/issue/MAT-233)이다.
승인된 실행 계약을 Linear에 반영하고 이슈를 Ready로 정렬했다.

## 1. 출발점과 필요한 결과

- 기준: `origin/dev`의 `5f8f84d2148c2ad34c52f89723376997c9361da9`.
- 작업: 기본 checkout의 `codex/MAT-233-ses-api-mail`. 추가 worktree 없음.
- 사용자 변경인 staged `.idea/sqldialects.xml`과 untracked `logs/`는 작업 밖이다.
- 운영 SSM은 SES 설정을 공급하지만 Backend는 SMTP host/port/username/password를 요구한다.
  전송 코드만 추가하면 서버 시작 검증과 JavaMailSender 의존 때문에 운영이 완성되지 않는다.
- 인증번호, 팀 초대, 맞춤 공고 이메일을 같은 운영 발송 경로로 연결하고,
  서버 시작 검증·bean 선택·health를 함께 전환하는 하나의 Backend PR로 전달한다.
- Mac과 테스트 서버는 모두 `dev` + Mailpit이다. 폐기된 `local` 프로필은 복원하지 않는다.
- `test`는 테스트 대역 또는 loopback SMTP를 사용한다. 실제 AWS/운영 프로필 파일은 읽지 않는다.

인프라 계약은 `../mate-infra/docs/ses-backend-contract.md`를 읽기 전용으로 참조했다.
2026-09-26 이슈 기록에는 도메인/DKIM/MAIL FROM 성공과 SES sandbox 상태가 함께 남아 있다.
오늘 AWS 상태를 조회한 결과가 아니며, Backend 기동 가능과 일반 수신자 발송 가능은 별개다.

## 2. 현재 업무 흐름과 보존할 규칙

| 기능 | 현재 흐름 | 보존할 실패 의미 |
|---|---|---|
| 대체 이메일 인증 | challenge DB commit → 4자리 코드 메일 전송 → API 응답 | 실패하면 해당 challenge만 정리하고 기존 오류 응답. 자동 재발송 추가 없음 |
| 회사 팀 초대 | 초대 commit → deliveryVersion 선점 commit → 메일 전송 → 결과 기록 | 예외는 FAILED로 기록. 기존 명시적 재발송 기능 유지 |
| 맞춤 공고 메일 | 발송 대상·시도 확정 commit → 실제 인코딩 크기 확인 → 전송 → 결과 기록 | 접수 성공은 재발송하지 않음. 확정된 일시적 미접수만 제한 재시도. 불명확하면 UNKNOWN |

세 application output port의 메서드와 command는 유지한다.
메일 수신자, 제목, 본문, 인증번호 수명, 초대 링크의 `#token=...`, 맞춤 공고 링크와 추천 결과는 유지한다.
인증번호/초대도 SDK의 숨은 재시도를 사용하지 않으며, 이 작업에서 outbox나 새 재시도 정책을 추가하지 않는다.
인증번호와 초대의 실패 표시는 받은편지함 미도착을 보장하는 뜻이 아니다. 응답 유실 때의 기존 동작을 유지한다.

## 3. 승인된 구조: 본문 작성과 외부 전송의 분리

```text
인증번호 서비스 / 초대 이벤트 처리 / 맞춤 공고 발송 서비스
  → 기존 기능별 MailPort
  → 기능별 MailAdapter: 제목·본문·수신처 구성
  → MIME 인코딩: 헤더와 본문을 실제 이메일 byte로 변환
  → MailTransport (adapter 내부의 기술 경계)
      dev/test → SMTP → Mailpit 또는 테스트 대역
      prod     → SES v2 SendEmail(Content.Raw) → SES 접수
```

기능별 adapter를 SMTP/SES 각각 세 개씩 복제하는 대신, 기존 세 adapter에서 전송 부분을 공통 기술 경계로 분리한다.
같은 본문을 두 환경이 함께 사용하므로 제목·링크 수정이 한쪽에만 반영되는 문제를 피한다.
이 작은 전송 경계는 `adapter/out/mail` 내부에만 두고 application/domain에 SDK나 Jakarta Mail 타입을 노출하지 않는다.

기준 경로는 `mate-api/src/main/java/kr/co/mate/mate_api/`이다.

| 위치/타입 제안 | 책임 |
|---|---|
| `adapter/out/mail/notificationemail/NotificationEmailVerificationMailAdapter` | 기존 코드 메일 내용을 작성하고 성공/실패를 기존 Unit port에 맞춤 |
| `adapter/out/mail/companymembership/CompanyMembershipInvitationMailAdapter` | 기존 초대 내용을 작성. token은 URL fragment에만 유지 |
| `adapter/out/mail/matchedbidemail/MatchedBidEmailMailAdapter` | 기존 renderer·크기 한도·transaction guard를 유지하고 접수 결과를 기존 port 결과로 변환 |
| `adapter/out/mail/transport/MailTransport` | 이미 인코딩된 한 수신자 메일을 최대 한 번 제출 |
| 같은 패키지의 `PreparedMail`, `MailSubmissionResult` | 발신·수신·MIME bytes와 안전한 접수 결과. 개인정보를 출력하는 기본 toString 금지 |
| 같은 패키지의 `MimeMailComposer` | 주입 Clock, UTF-8, 텍스트 또는 text+HTML로 MIME 생성. 크기 측정 이후 재인코딩하지 않음 |
| 같은 패키지의 `SmtpMailTransport`, `SmtpOutcomeClassifier` | 기존 JavaMail 전송과 Angus 응답 판정을 이동. 이미 측정한 bytes를 그대로 제출 |
| 같은 패키지의 `SesMailTransport`, `SesOutcomeClassifier` | SendEmail 요청과 SES 구조화 오류를 안전한 결과로 변환 |
| `global/config/MailTransportConfiguration`, `SesMailConfiguration` | 프로필별 구현을 정확히 하나 선택. prod client/provider 생명주기 관리 |
| `global/config/properties/SesMailProperties` | SES 리전/configuration set 및 유한 timeout 검증 |

개략적 기술 경계는 다음과 같다. 최종 세부 타입은 implement의 coding-step 전략에서 검산한다.

```kotlin
// adapter/out/mail 내부. application port를 새로 대체하지 않는다.
interface MailTransport {
    fun submit(message: PreparedMail): MailSubmissionResult
}
// 결과: ACCEPTED / TEMPORARY_NOT_ACCEPTED / PERMANENT_NOT_ACCEPTED / UNKNOWN
// 실패 부가 정보는 제한된 reason enum이며 외부 예외·본문·수신주소를 포함하지 않는다.
```

MIME composer는 일반 텍스트 두 기능과 text+HTML 맞춤 공고를 모두 지원한다.
맞춤 공고의 기본 5 MiB 제한은 인코딩한 전체 MIME bytes로 검사한 뒤 동일 bytes를 전송한다.
한도 초과/렌더링 실패는 외부 제출 0회다. 한 시도의 유일한 To 수신자가 envelope와 MIME에서 일치해야 한다.
SES는 Raw 내용을 받을 수 있지만 서버에서 최종 헤더를 변경할 수 있으므로, 받은 메일 전체의 byte 동일성을 약속하지 않는다.

맞춤 공고의 활성 transaction 거절은 해당 adapter에 유지한다.
초대 AFTER_COMMIT의 Spring resource 상태까지 공통 transport에서 일괄 거절하는 새 검사는 넣지 않는다.
DB claim/완료 기록과 네트워크 호출을 분리하는 현재 application 흐름을 유지한다.

## 4. 운영 SES client와 자격 증명

- 기존 AWS SDK BOM `2.49.6`을 사용해 `sesv2`와 명시적 HTTP client 설정에 필요한 의존성만 추가한다.
- `SesV2Client`를 prod singleton으로 만든다. 전송마다 client/provider를 새로 만들지 않는다.
- `SendEmail`에 FromEmailAddress, 단일 Destination, Content.Raw, ConfigurationSetName을 명시한다.
- SES v2의 권한은 인프라 계약의 `ses:SendEmail`, 지정 identity/configuration set, FromAddress 제한을 따른다.
  SES v1 SendRawEmail이나 추가 조회 API를 도입하지 않는다.
- `DefaultCredentialsProvider.builder().build()`를 별도 qualified bean으로 관리하고 종료 시 close한다.
  client도 close하며 HTTP client는 SDK가 소유하는 builder로 구성한다. 다른 AWS client의 자격 증명 선택은 바꾸지 않는다.
- 운영 환경의 AWS profile → credential_process → Roles Anywhere helper → 임시 자격 증명 경로를 사용한다.
  resolve한 자격 증명을 StaticCredentialsProvider에 복사하거나 자체 영구 캐시를 만들지 않는다.
- 기본 체인은 환경 자격 증명이 profile보다 앞설 수 있으므로, 실제 운영 인계에서 장기 키 주입이 없는 실행 구성을 확인한다.
  테스트는 합성 profile/helper만 사용하며 실제 credential 파일을 읽지 않는다.
- SES client 자체에 최대 시도 1회를 명시해 환경의 retry 설정과 무관하게 자동 재제출을 끈다.
- 추천 timeout: API 전체 10초, 시도 8초, HTTP 연결 2초·연결 풀 대기 1초·socket 5초.
  양수 및 전체 ≥ 시도 ≥ 개별 HTTP timeout 관계를 검증한다.
  SDK/HTTP timeout과 외부 credential_process 프로그램의 종료 보장은 별개이며, 실제 helper 실행 환경은 인프라 인계에서 확인한다.
- 운영 설정으로 임의 SES endpoint 또는 정적 access/secret key를 추가하지 않는다.

공식 근거:
[SendEmail](https://docs.aws.amazon.com/ses/latest/APIReference-V2/API_SendEmail.html),
[SES v2 IAM](https://docs.aws.amazon.com/service-authorization/latest/reference/list_sesv2.html),
[process credentials와 Roles Anywhere](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-process.html),
[SDK retries](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/retry-strategy.html),
[SDK timeouts](https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/timeouts.html).

## 5. 오류 판정과 중복 방지

아래는 기존 업무 정책을 SES에 적용하기 위해 승인된 매핑이다. 오류 문자열을 검색해 판정하지 않는다.

| SES 호출에서 확인한 사실 | 접수 결과 | 맞춤 공고 후속 처리 |
|---|---|---|
| 정상 접수 응답과 MessageId | ACCEPTED | SENT 기록. 수신함 도착 보장은 아님 |
| 구조화된 TooManyRequests/429 응답으로 요청 거절 확인 | TEMPORARY_NOT_ACCEPTED | 기존 30초·2분, 최초 포함 최대 3회·발송 구간 제한 유지 |
| 검증된 입력 오류, 권한 거절, MessageRejected, 미인증 발신 도메인, 없는 설정 | PERMANENT_NOT_ACCEPTED | 이번 자동 처리를 FAILED로 종료 |
| AccountSuspended, SendingPaused, LimitExceeded 등 운영 개입이 필요한 명시적 거절 | PERMANENT_NOT_ACCEPTED | 운영 설정/상태 확인. 현재 짧은 재시도 창에 맡기지 않음 |
| timeout, 연결 유실, 알 수 없는 오류, 5xx, 비정상 성공 응답 | UNKNOWN | 자동 재발송 없음 |

알 수 없는 오류를 일시적 미접수로 추측하지 않는다. 영구 분류는 이번 자동 시도의 종료라는 뜻이며 계정이 영원히 복구 불가능하다는 뜻이 아니다.
SDK 재시도와 업무 재시도가 겹치지 않게 실제 HTTP 요청 횟수로 검증한다.
SDK 내부 동작 때문에 두 번 제출되는 경로가 발견되면 승인된 1회 계약을 만족할 때까지 구현 완료로 판정하지 않는다.

`MatchedBidEmailMailReason`에는 SES 전용의 안전한 실패 사유를 추가하고 기존 SMTP 값은 유지한다.
저장소는 `error_kind VARCHAR(60)`에 enum 이름을 기록하며 사유 값 목록의 CHECK는 없다.
따라서 새 테이블·migration 없이 결과 매핑을 추가할 수 있다. 기존 outcome과 retry policy는 바꾸지 않는다.
Unit 반환 포트는 비접수/UNKNOWN을 외부 예외 원문·cause가 없는 실패로 전달하고 기존 application 오류 처리를 유지한다.
전송 경계의 AppLog에는 고정 event, transport, outcome, 제한된 reason/status만 남긴다.
인증 코드, 초대 token, MIME bytes, 수신주소, SDK 예외 메시지/stacktrace는 로그와 HTTP 응답에 전달하지 않는다.

## 6. 설정 선택과 시작 검증

| 계약 | dev | prod | test |
|---|---|---|---|
| 원격 경로 | 기존 test Backend SSM | 기존 prod Backend SSM | 사용 금지 |
| 실제 전송 구현 | SMTP | SES | SMTP 대역/테스트 대역 |
| SMTP host/port 필수 검사 | 유지 | 제거 | 합성 설정 |
| SMTP username/password 필수 검사 | 없음 | 제거 | 없음 |
| SES region/configuration-set 필수 검사 | 없음 | 원격 키 존재 및 최종 값 모두 검사 | 없음 |
| SMTP health | 유지 | bean/group 제거 | 실제 외부 검사 없음 |

공통 발신 주소 설정 `mate.notification-email.from`, `mate.company-membership.invitation-mail.from`은 유지한다.
맞춤 공고의 from은 현재처럼 notification-email.from을 참조하므로 새로운 세 번째 발신 키가 필요 없다.
새 운영 필수 키는 기존 인프라가 공급하는 `mate.mail.ses.region`, `mate.mail.ses.configuration-set-name`이다.
실제 환경값을 YAML 기본값으로 복사해 누락을 숨기지 않는다.

`RuntimeConfigurationEnvironmentPostProcessor`는 SMTP 키를 공통 목록에서 dev 목록으로 이동하고 prod SES 목록을 추가한다.
`application-prod.yml`의 SMTP/STARTTLS/SMTP health 설정은 제거한다.
prod에서는 JavaMailSender 자동 구성을 배제해 실수로 SMTP 설정이 남아도 SMTP fallback이 생기지 않게 한다.
dev/test에서는 SES bean을 만들지 않는다. 프로필 조합 금지·local 제거·Mailpit 허용 host/port 경계를 보존한다.
matched-bid-email scheduler 활성화는 이번 전환과 별개이며 기존 OFF 기본값을 유지한다.

## 7. Health와 HTTP/DB 경계

승인 결정: prod에 SES 원격 health를 새로 만들지 않는다.
health 때문에 SendEmail을 호출하거나 GetAccount 권한을 추가하지 않는다.
발신 키 검증은 시작 설정 검증이며 SES가 현재 정상이라는 증거로 UP을 반환하지 않는다.

- liveness: livenessState 유지.
- readiness: readinessState + DB 유지. 메일 장애가 핵심 API를 차단하지 않음.
- dev의 보호된 `/actuator/health/mail`: SMTP 검사 유지.
- prod의 mail health group: 없음. 인증된 운영 조회에 mail group이 제공되지 않는 동작을 검증한다.
- 관련 security matcher는 dev 보호를 위해 유지한다. 인증 없는 접근은 기존 정책대로 거절한다.
- 사용자 대상 `/api/v1` 요청/응답/오류 계약 변경 없음. DB schema 변경 없음.

대가: 운영 Backend의 health URL만으로 SES 장애를 조회할 수 없다.
실제 발송 결과의 안전한 로그와 별도 SES 운영 점검으로 확인한다. 원격 health가 필요해지면 조회 권한과 캐시/timeout을 별도 설계한다.
`api-design-principles` 적용은 이 운영 health 경계와 기존 오류 응답 보존에 한정한다.

## 8. 검증 설계와 코딩 단위

| 단계 | 구현 결과 | focused validation |
|---|---|---|
| 1. 전송 경계 분리 | 기존 내용을 한 번만 작성하고 SMTP로 보내는 구조. 기능별 port 유지 | 세 메일 내용/링크·UTF-8·MIME 전체 byte 경계, 실제 SMTP 접수/거절 회귀 |
| 2. SES 전송 추가 | Raw SendEmail, 제한된 오류 분류, singleton/close, SDK 1회 설정 | 로컬 HTTP fake로 요청·configuration set·서명·횟수·429/403/5xx/timeout/오류 본문 비노출 |
| 3. 프로필·SSM·health 연결 | dev SMTP, prod SES, test 외부 차단. 운영 SMTP 의존 제거 | 프로필별 정확히 한 transport, prod SMTP 키 없이 구성, SES 필수 키 누락 실패, health/readiness 분리 |
| 4. 기능 계약과 자격 증명 검증 | 세 기능 기존 결과 처리와 임시 자격 증명 갱신 확인 | 인증번호 정리·초대 결과·맞춤 공고 UNKNOWN/재시도, 합성 credential_process refresh/failure, 민감 로그 차단 |

prod wiring 테스트는 prod 설정을 합성 SSM과 test-only SES HTTP endpoint에 연결한다.
실제 AWS를 mock할 때 send 함수만 대체하는 것으로 SDK 재시도 검증을 대신하지 않는다.
credential_process 테스트는 합성 임시 자격 증명의 만료/갱신으로 두 요청의 자격 증명이 바뀌는지 확인한다.
SDK 캐시 갱신 임계와 만료를 제어하며 실제 자격 증명 조회나 장시간 sleep에 의존하지 않는다.
원문 marker를 가진 합성 오류로 로그·예외 응답 비노출을 검증한다.

계획된 검증 명령이며 아직 실행하지 않았다. 저장소 root에서만 아래 wrapper를 사용한다.

```bash
.agents/bin/gradle-safe test --tests '*adapter.out.mail.*' --tests '*application.service.notificationemail.*' --tests '*CompanyMembershipInvitationMailRequestedListenerTest' --tests '*application.service.matchedbidemail.*' --tests '*global.config.runtime.*' --tests '*HealthProfileConfigurationTest' --tests '*LocalHealthEndpointIntegrationTest' --tests '*HealthEndpointSecurityTest' --tests '*MailTransportConfigurationTest' --tests '*SesMailConfigurationTest' --tests '*architecture.*' ktlintCheck
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

focused command는 implement/test 단계에서 실제 생성한 클래스명에 맞춰 확정하고 Linear에 반영한다.
full QC는 inspect에서 실행한다. 구현 self-audit → 독립 test → 독립 review → inspect 순서를 유지한다.

## 9. Linear 실행 계약과 전달 단위

MAT-233을 하나의 독립 Backend PR slice로 사용한다. 별도 parent나 중복 child는 만들지 않는다.
`to-issues`로 저장소 경계와 독립 전달 조건을 검산했고, 승인된 다음 실행 필드를 실제 이슈에 반영했다.

- `goal`, `done_when`, `non_goals`
- 정확한 repository-relative 경로를 가진 `allowed_files`
- 중복 제출·MIME·환경 경계·자격 증명·비밀값·health·업무 회귀·운영 인계·rollback의 `risk_checks`
- focused/final QC의 `validation_commands`와 `dependency`

구현자는 [MAT-233](https://linear.app/mate-pjt/issue/MAT-233)의
"승인된 Backend PR slice 계약 — 2026-09-29" 절을 읽어 범위를 확인한다.
이 문서에 범위 필드의 별도 사본을 유지하지 않는다. 구현 범위가 달라지면 실제 이슈부터 정렬한다.

원자적으로 전달할 이유: SES 구현, prod 필수 설정, 프로필 bean, SMTP health 중 일부만 merge하면 운영 기동 또는 발송이 불완전해진다.
한 PR로 dev 회귀와 prod 구성을 독립 검증할 수 있고 DB migration이 없어 code revert가 가능하다.
관련 인프라 branch/CI/CD 파일은 수정하지 않는다.

## 10. Rollback과 운영 인계

Backend 코드 revert는 dev SMTP 구성으로 돌아갈 수 있다.
하지만 이전 prod 코드는 SMTP 설정을 다시 요구하므로 현재 SES 전용 SSM에서 단순 이전 이미지 재배포가 정상 rollback은 아니다.
운영에서 실제 장애가 생기면 발송을 중지하고, SES를 지원하는 직전 검증 이미지 또는 수정된 이미지로 복구한다.
SMTP로 자동 fallback하거나 임시 SMTP 비밀번호를 생성하는 복구는 포함하지 않는다.

실제 운영 전환 전 별도 확인 사항:
- 현재 domain/DKIM/MAIL FROM 상태 및 configuration set/최소 권한.
- 운영 runtime의 Roles Anywhere helper, profile 및 임시 자격 증명 갱신.
- sandbox/발송 한도/반송·신고 처리 준비. 일반 사용자 발송은 이 조건과 승인된 검증 절차 후 진행.
- MAT-239의 배포 gate와 승인 상태. 이 설계 승인은 운영 배포나 실제 발송 승인이 아니다.

장기 문서 후보: 환경별 메일 전송 방식, SMTP health의 dev 한정, SES 설정/자격 증명/중복 방지와 운영 인계.
장기 문서 수정 여부는 inspect의 Wiki Update Check에서 최종 판단한다.

## 11. 현재 승인 상태

- 브랜치 전환 및 설계 조사: 사용자 요청으로 수행.
- 이 문서의 구조, SES 결과 매핑, prod mail health 제거와 한 PR 전달: 2026-09-29 사용자 승인.
- Linear: 승인된 실행 계약 반영, Ready. 계획 metadata: approved/ready.
- 제품 구현, 테스트 실행, AWS/DNS 변경, commit/push/PR: 수행하지 않음.
- 이 승인은 설계에 한정하며 implement의 전체 전략과 coding step 승인 기록을 대신하지 않는다.

## 12. 구현 대화 인계

- 역할/이슈: MAT-233 구현 에이전트.
- 저장소: `/Users/sanghoon/Desktop/shoon/project/mate/mate-backend`.
- 브랜치: `codex/MAT-233-ses-api-mail`.
- 입력: 현재 Linear 실행 계약과 이 승인 계획. 이전 OAuth 작업 맥락은 구현 근거로 사용하지 않는다.
- 진입: repository root에서 `.agents/bin/workflow implement` 후 출력된 workflow와 preflight를 따른다.
- 첫 기능 단위: 세 메일의 본문·수신자 계약을 보존하면서 외부 전송을 MailTransport로 분리하고 SMTP 회귀를 확인한다.
- 기존 staged `.idea/sqldialects.xml`과 untracked `logs/`는 보존한다.

## 13. 구현 완료 기록과 self-audit — 2026-09-29

이 절은 위 승인 설계를 바꾸지 않는 implement 실행 기록이다. 설계 당시의 "아직 실행하지 않았다"는 설명과 구분한다.
승인된 네 coding step을 구현하고 마지막 focused validation을 통과했다. 독립 test/review와 inspect final QC는 아직 수행하지 않았다.
Linear는 `In Progress`를 유지하며 commit, push, PR, 실제 AWS 발송 및 배포는 수행하지 않았다.

### 최종 코드 흐름

```text
인증 서비스 ──────→ 인증 MailPort → 인증 MailAdapter ─┐
초대 AFTER_COMMIT → 초대 MailPort → 초대 MailAdapter ─┼→ MimeMailComposer → MailTransport
맞춤 공고 서비스 ─→ 공고 MailPort → 공고 MailAdapter ─┘                        ├─ dev/test: SMTP
                                                                            └─ prod: SES v2 Raw
```

서비스 생성자는 기존 기능별 interface에 의존한다. 기능별 adapter가 본문을 만들고,
`MailTransportConfiguration`이 환경별 전송 구현을 주입한다. 서비스가 SMTP/SES 구현체를 생성하거나 선택하지 않는다.
새 공통 메일 이벤트나 이벤트 종류별 전략 선택기는 추가하지 않았다. 초대의 기존 AFTER_COMMIT 흐름은 유지했다.

생산 코드의 직접 변경 경계는 다음과 같다.

- `adapter/out/mail/**`: 기능별 adapter 세 개, 공통 MIME과 전송 결과, SMTP/SES 전송 및 오류 분류.
- `global/config/{MailTransportConfiguration,SesMailConfiguration,MailHealthConfiguration}.kt`: 프로필 선택, 자원 수명, dev 전용 SMTP health.
- `global/config/properties/SesMailProperties.kt`, `global/config/runtime/RuntimeConfigurationEnvironmentPostProcessor.kt`, `application-prod.yml`: 유한 timeout과 환경별 필수 설정, 운영 SMTP 자동 구성 제외.
- `MatchedBidEmailMailPort.kt`: 기존 메서드는 유지하고 안전한 SES 사유 enum 일곱 개만 추가.
- `build.gradle.kts`: 기존 AWS BOM 아래 `sesv2`, `apache5-client` 두 의존성 추가.

### 실제 검증 결과

저장소 root에서 아래 명령을 `.agents/bin/gradle-safe` 공통 잠금 아래 실행했다.

```bash
.agents/bin/gradle-safe test --tests '*adapter.out.mail.*' --tests '*application.service.notificationemail.*' --tests '*CompanyMembershipInvitationMailRequestedListenerTest' --tests '*application.service.matchedbidemail.*' --tests '*global.config.runtime.*' --tests '*HealthProfileConfigurationTest' --tests '*LocalHealthEndpointIntegrationTest' --tests '*HealthEndpoint*SecurityTest' --tests '*MailTransportConfigurationTest' --tests '*SesMailConfigurationTest' --tests '*architecture.*' ktlintCheck
```

- 최종 결과: `BUILD SUCCESSFUL`, 27 suite / 254 test / 실패 0 / 오류 0 / skip 0. `ktlintCheck` 통과.
- 근거: `mate-api/build/test-results/test/TEST-*.xml` 집계와 Gradle 종료 코드 0. `git diff --check`도 통과했다.
- 최초 실행에서는 테스트가 통과하고 신규 테스트의 줄바꿈만 ktlint에서 실패했다. 해당 줄만 정리해 위 명령을 다시 실행했다.
- 계획의 `*HealthEndpointSecurityTest`는 실제 클래스명과 달라, 기존 `HealthEndpointRequiredTokenSecurityTest`와 `HealthEndpointOptionalTokenSecurityTest`를 포함하는 `*HealthEndpoint*SecurityTest`로 구체화했다. 해당 테스트의 기대값이나 생산 코드는 바꾸지 않았다.
- 이번 단계의 새 검증은 실제 기능 adapter를 통한 인증 challenge 정리, 초대 선점/결과 기록, 맞춤 공고의 SES 결과·기존 재시도 결정과 같은 실행 내 재제출 방지, 합성 credential_process 갱신/실패 비노출을 다뤘다.
- 합성 helper는 같은 SES client의 두 HTTP 요청이 서로 다른 임시 access key와 session token으로 서명되는 것을 확인한다. 실제 profile 파일과 운영 자격 증명은 읽지 않는다.

### Implementation self-audit

아래 생산 경로의 기준은 `mate-api/src/main/java/kr/co/mate/mate_api/`, 테스트 경로의 기준은 대응하는 `src/test/java/kr/co/mate/mate_api/`다.
판정은 승인된 구현 범위에 대한 것이며 독립 test/review/inspect 통과를 대신하지 않는다.

| 항목 | 판정 | 최종 코드와 실행 근거 |
|---|---|---|
| 승인 계약 | PASS | 세 기능의 port와 본문/링크를 보존했다. `MailTransportConfiguration`, `SesMailTransport`, Runtime EPP, 운영 YAML이 SES 전송·설정·health 전환을 함께 구현한다. 기능 adapter와 업무 service 검증이 기존 실패 처리를 확인한다. |
| 범위 | PASS | tracked diff와 신규 파일을 합친 41개 경로가 승인된 `allowed_files` 안이다. 삭제된 adapter/classifier는 새 이름/공통 전송 경계로 이동했다. 두 승인 의존성 외 추가 의존성·migration·API·scheduler 변경은 없다. 기존 staged IDE 설정과 logs는 작업 밖으로 보존했다. |
| 책임 | PASS | 기능 adapter는 내용 작성, composer는 MIME, transport는 외부 제출, classifier는 접수 근거 해석, config는 환경/자원 수명을 맡는다. 기존 service와 policy가 challenge·초대 상태·업무 재시도를 소유한다. |
| 의존 방향 | PASS | Jakarta Mail/AWS 타입은 mail adapter와 config에 머문다. application/domain에 새 SDK 타입이나 transport 의존을 넣지 않았다. 기존 architecture 검증 19개와 test package 검증 5개가 통과했다. |
| 데이터·불변식 | PASS | `PreparedMail` 방어적 복사, 단일 envelope/MIME 수신자, 실제 인코딩 크기 검사 후 동일 bytes 제출을 확인했다. 결과 reason/outcome 일치와 실패 enum 저장 길이를 검사했다. 기존 `error_kind VARCHAR(60)`에 새 SES 사유가 들어가며 schema 변경은 없다. |
| 실패·수명 | PASS | SDK 최대 시도 1회, transport 단일 호출, UNKNOWN 자동 재제출 금지, 기존 DB/네트워크 경계를 유지했다. timeout 범위와 순서를 검증한다. qualified provider와 client에 `destroyMethod=close`, SDK 소유 HTTP builder를 사용한다. Spring 종료 대상/순서를 확인했으며 close 내부 구현을 spy로 계측한 검증은 아니다. |
| 외부·프레임워크 계약 | PASS | 실제 SDK 2.49.6와 loopback HTTP로 Raw/envelope/configuration set/서명/응답/요청 횟수를 검사했다. Boot의 실제 프로필 설정과 합성 SSM으로 bean 선택·필수 키·health를 검증했다. 합성 profile/process 공급자의 갱신도 실제 SDK로 확인했다. |
| 함수 문서 | PASS | 아래 26개 변경·이동·신규 함수에 `10_code_comments.md` 전체와 네 policy ID를 적용했다. 공개 경계의 입력/결과/실패, 비자명한 private 규칙, callback 기술 수단을 확인했다. |
| 유지보수 | PASS | 같은 메일 본문을 SMTP/SES별로 복제하지 않는다. 기술별 오류 분류는 해당 classifier, 업무 재시도는 기존 policy에 모았다. 기존 SMTP 분류 로직을 이동하고 SES 판정은 구조화된 status/code만 사용한다. |
| 검증 무결성 | PASS | 254개 focused 검증과 ktlint 통과. 실제 SDK 요청 횟수 및 SMTP socket을 검사하며 기대값 완화로 통과시키지 않았다. 자격 증명 갱신 검증은 합성 ProfileCredentialsProvider의 process 경로를 직접 사용하고, DefaultCredentialsProvider 연결/수명은 별도 구성 검증으로 확인한다. |
| 남은 위험 | PASS | 아래 미검증 운영 경계와 rollback 제약을 명시했다. 구현 self-audit의 미해결 FAIL은 없다. 전체 이슈 완료 조건 중 독립 test/review/inspect는 후속 단계로 남아 있다. |

### 변경된 생산 함수별 주석 점검

모든 행은 `comment-function-contract`, `comment-rule-ownership`, `comment-flow`, `comment-audit`을 함께 적용한 결과다.
기존 함수 중 본문·계약이 바뀌지 않은 함수, enum 값 추가, 생성된 accessor는 변경 함수 목록에서 제외했다.
타입의 init 불변식과 class KDoc은 위 데이터·책임 감사에 포함했다.

| 함수 | 판정 | 적용 또는 생략 근거 |
|---|---|---|
| `NotificationEmailVerificationMailAdapter.send` | PASS | command 의미와 원문/cause 없는 전송 실패를 KDoc으로 설명한다. 기존 인증 정리 정책은 service에 유지한다. |
| `CompanyMembershipInvitationMailAdapter.send` | PASS | 확정된 초대 입력과 실패 전달을 문서화한다. class KDoc은 token의 URL fragment 사용 이유를 설명한다. |
| `MatchedBidEmailMailAdapter.send` | PASS | 기존 `MatchedBidEmailMailPort.send`의 입력·결과·실패 계약을 반복하지 않는다. 구현 주석은 transaction/크기 검사와 MIME 확정→제출 순서를 설명한다. |
| `MatchedBidEmailMailAdapter.toMailResult` | PASS | private mapper의 안전한 사유 변환과 업무 재시도 판단을 소유하지 않는 이유를 문서화한다. |
| `MailTransport.submit` | PASS | interface가 최대 1회 제출, 확정된 MIME 입력, UNKNOWN 의미와 외부 오류 비노출 계약을 소유한다. |
| `MimeMailComposer.compose` | PASS | 모든 입력과 HTML null 의미, 확정 bytes 반환, 안전한 작성 실패를 문서화한다. 단일 주소와 인코딩 확정 순서의 이유 주석이 있다. |
| `MimeMailComposer.singleAddress` | PASS | private 주소 검사에서 다중 주소·그룹·줄바꿈 거절과 파싱 오류 제거 경계를 설명한다. |
| `PreparedMail.copyMimeBytes` | PASS | 반환값이 크기 검사 당시 전체 MIME의 방어적 복사본임을 설명한다. |
| `PreparedMail.toString` | PASS | 주소와 내용 없는 고정 진단 문자열 반환을 명시한다. |
| `MailSubmissionResult.requireAccepted` | PASS | Unit port의 기존 오류 처리로 연결하는 목적과 고정 예외/cause 없음의 실패 계약을 설명한다. |
| `SmtpMailTransport.submit` | PASS | `MailTransport.submit` 계약을 구현하며 재인코딩 방지를 위한 Spring saveChanges 대응 이유만 로컬 문서로 둔다. |
| `SmtpMailTransport.EncodedMessage.saveChanges` | PASS | framework callback을 비워 측정한 본문·경계·ID를 유지하는 이유를 문서화한다. |
| `SmtpOutcomeClassifier.classify` | PASS | 오류와 유일 수신처 입력, DATA 접수/명확한 거절/UNKNOWN의 반환 의미와 판정 순서를 설명한다. |
| `SmtpOutcomeClassifier.rejected` | PASS | private 분류에서 모순된 응답을 UNKNOWN으로 남기는 이유를 설명한다. |
| `SmtpOutcomeClassifier.matches` | PASS | 표시 이름 대신 실제 수신 주소의 근거만 사용함을 설명한다. |
| `SmtpOutcomeClassifier.chain` | PASS | 순환과 탐색 개수 제한, 예외 문자열과 메일 객체 비노출 목적을 설명한다. |
| `SesMailTransport.submit` | PASS | `MailTransport.submit` 계약을 따르며 Raw/envelope 구성, 단일 제출 및 MessageId 확인의 기술 수단을 설명한다. |
| `SesOutcomeClassifier.classify` | PASS | 단일 호출 오류 입력과 구조화된 거절/UNKNOWN 결과, 원문 비노출을 설명한다. 업무 재시도 정책은 재정의하지 않는다. |
| `SesMailProperties.toString` | PASS | 설정값을 포함하지 않는 고정 반환값을 명시한다. |
| `SesMailConfiguration.sesMailCredentialsProvider` | PASS | 기본 체인, SDK 갱신 소유권, 생성 시 미조회와 종료 수명을 설명한다. |
| `SesMailConfiguration.sesV2Client` | PASS | 검증된 설정/전용 provider 입력과 singleton/HTTP 자원 종료를 설명한다. |
| `SesMailConfiguration.clientBuilder` | PASS | internal helper가 설정하는 전체/시도/HTTP 한도와 최대 1회 의미를 문서화한다. 외부 retry 설정보다 우선하는 이유 주석이 있다. |
| `MailTransportConfiguration.smtpMailTransport` | PASS | 비운영 sender 입력과 dev/test 전용 반환 의미를 설명한다. |
| `MailTransportConfiguration.sesMailTransport` | PASS | client/properties 소유자와 prod 전용 반환, 필수 의존성 누락 실패를 설명한다. |
| `MailHealthConfiguration.smtpHealthIndicator` | PASS | dev Mailpit 입력, 발송 없이 수행하는 연결 검사와 핵심 health 분리를 설명한다. |
| `RuntimeConfigurationEnvironmentPostProcessor.postProcessEnvironment` | PASS | 기존 callback KDoc이 환경별 원격 경로·필수 키와 값 없는 시작 실패를 설명한다. 원격 키 존재와 최종 값 이중 검사의 이유 주석을 유지한다. |

### 인수 시 남는 경계

- 실제 SES 권한/도메인/configuration set, Roles Anywhere helper 실행 환경, sandbox와 발송 한도, 실제 수신함 도착은 이번 합성 검증으로 확인하지 않았다.
- SDK/HTTP timeout은 외부 credential_process 프로그램 자체의 종료 보장이 아니다. 운영 기본 자격 증명 체인에서 환경의 장기 키가 profile보다 우선하지 않는지도 운영 인계 대상이다.
- 응답 유실은 UNKNOWN이며 이미 접수됐을 수 있다. 인증번호 정리·초대 FAILED는 미배달을 보장하지 않으며, 승인한 기존 업무 동작을 유지한다.
- SES 전용 SSM에서 예전 SMTP 전용 prod 이미지를 단순 재배포하는 것은 정상 rollback이 아니다. 승인 계획의 SES 지원 이미지 복구 원칙을 유지한다.
- 장기 문서 후보: 환경별 전송 구현, SES 필수 키/자격 증명, dev 전용 SMTP health와 운영 복구 제약. 최종 문서 갱신 판단은 inspect에 넘긴다.


## 14. 독립 test 결과 — 2026-09-29

사용자가 이 테스트 대화에서 제시된 전체 매트릭스를 "전부 진행해"로 승인했다.
승인 label은 `MAT-233-independent-mail`이며 test workflow의 approve/guard를 거쳐 수행했다.
기준 branch `codex/MAT-233-ses-api-mail`, HEAD `5f8f84d2148c2ad34c52f89723376997c9361da9`와
Linear의 최신 승인 계약, 실제 tracked/untracked 제품 diff, 기존 테스트를 독립적으로 대조했다.
이 절은 test 결과이며 review/inspect 완료를 의미하지 않는다.

### 추가한 검증

- `MimeMailComposerTest`: 빈 주소·잘못된 주소·다중 주소·그룹·CRLF를 발신/수신 위치에서 거절하고 고정 오류/cause 없음 확인. 표시 이름이 있어도 envelope와 MIME의 유일 주소가 일치함을 확인.
- `MatchedBidEmailMailAdapterTest`: 실제 작성한 MIME을 고정해 한도가 크기−1/크기/크기+1일 때의 제출 여부 검증. 작성 실패는 MIME_RENDERING_FAILED와 제출 0회, 활성 transaction 및 0/음수 크기 제한도 제출 0회 검증.
- 신규 실행 사례 15개. 생산 코드 변경 없이 테스트 두 파일만 보강했다.

### 실행 결과와 복구

1. 최초 focused 실행은 sandbox의 Gradle cache 쓰기 제한으로 시작하지 못했다. 승인된 권한 확장 후 같은 gradle-safe 명령으로 정상 실행했다. lock이나 다른 프로세스는 건드리지 않았다.
2. 아래 전체 매트릭스의 `test`는 28 suite / 269 test / 실패 0 / 오류 0 / skip 0이었다. 당시 XML 집계로 확인했다. 같은 호출의 ktlint는 신규 두 테스트 파일의 import·줄바꿈·140자 제한으로 실패했다.
3. 테스트 서식만 수정했다. 첫 수정 뒤 배열 한 줄의 길이 오류가 남아 추가 줄바꿈했다. 최종 focused + ktlint는 BUILD SUCCESSFUL, 3 suite / 50 test / 실패 0 / 오류 0 / skip 0이었다. 50개는 변경된 두 클래스 31개와 함께 실행된 ArchitectureTest 19개다.
4. 최신 `mate-api/build/test-results/test/TEST-*.xml`은 최종 focused 실행 결과다. 앞선 전체 269개 결과를 현재 XML이라고 주장하지 않는다. 테스트 로직 변경 없이 서식만 수정했으므로 전체 매트릭스를 중복 실행하지 않았다. `git diff --check` 통과.

전체 매트릭스 명령:

```bash
.agents/bin/gradle-safe test --tests '*adapter.out.mail.*' --tests '*application.service.notificationemail.*' --tests '*CompanyMembershipInvitationMailRequestedListenerTest' --tests '*application.service.matchedbidemail.*' --tests '*global.config.runtime.*' --tests '*HealthProfileConfigurationTest' --tests '*LocalHealthEndpointIntegrationTest' --tests '*HealthEndpoint*SecurityTest' --tests '*MailTransportConfigurationTest' --tests '*SesMailConfigurationTest' --tests '*architecture.*' ktlintCheck
```

최종 재검증 명령:

```bash
.agents/bin/gradle-safe test --tests '*MimeMailComposerTest' --tests '*MatchedBidEmailMailAdapterTest' ktlintCheck
```

### 위험별 판정과 테스트 품질

| 위험 | 판정 | 근거 및 한계 |
|---|---|---|
| R1 중복 제출 | PASS | SesMailTransportTest의 실제 SDK/loopback 요청 횟수, 429/403/5xx/응답 유실, 비정상 성공과 UNKNOWN. DeliveryServiceTest에서 기존 30초/120초/최대 시도와 terminal 결과 확인. |
| R2 MIME | PASS | 동일 인코딩 bytes, 단일 주소, UTF-8 내용, 크기 정확한 경계와 초과 시 제출 0회. 경계값 테스트는 실제 composer 결과를 고정한 뒤 adapter의 비교를 검사하며 composer 자체는 별도 실제 구현으로 검증. |
| R3 환경 | PASS | MailTransportConfigurationTest, RuntimeParameterStoreConfigDataTest: prod SMTP 없이 SES 선택, 잔존 SMTP에도 fallback 없음, 원격/최종 SES 누락·공백 거절, dev/test SES 미생성. |
| R4 자격 증명 | PASS / 범위 한정 | 합성 ProfileCredentialsProvider의 process 갱신 후 동일 client 요청의 서명 변경, DefaultCredentialsProvider의 실제 bean 연결과 singleton/close 등록·종료 순서 확인. 기본 체인 전체를 통과한 실제 운영 helper 실행 및 close 내부 호출 계측은 검증하지 않음. |
| R5 비노출 | PASS | 합성 SDK/helper 오류 marker, 인증·초대 민감값의 captured output, 반환 예외의 cause 없음. 실제 운영 로그 설정의 모든 레벨을 보장하는 검증은 아님. |
| R6 health | PASS | dev SMTP 장애와 핵심 health 분리, prod mail health 부재, 기존 health 인증/권한 테스트. |
| R7 업무 | PASS / 범위 한정 | 실제 기능 adapter와 service 단위 경계에서 challenge 정리·초대 선점/결과·맞춤 공고 결과 기록 확인. 활성 transaction adapter 차단도 추가. DB 잠금/동시성 전체 integration suite는 이번 focused 명령 밖이며 inspect full QC 대상. |
| R8·R9 운영 | PASS / 문서 대조 | 승인 계획의 접수≠수신함 도착, sandbox와 production access 구분, SES 지원 이미지 복구 계약 유지. 실제 운영 발송/rollback 수행은 N/A. |

`qa-test-reviewer`와 `mate-conventions-check` 기준으로 실제 SDK/SMTP 경계, 오류·상태·호출 횟수 assertion,
고정 Clock, transaction 상태 복원과 mock 범위를 점검했다. unresolved production finding은 없다.
새 schema/API/권한 변경이 없어 해당 영역의 신규 테스트 작성은 N/A이며 기존 health 권한 회귀는 실행했다.
사용자 staged `.idea/sqldialects.xml`과 untracked `logs/`는 보존했다.
Linear 상태/외부 설정/commit/push/PR/실제 메일은 변경하거나 실행하지 않았다.

### 후속 단계

독립 review에 최종 diff와 이 결과를 인계할 수 있다. inspect에서 아래 full QC와 Wiki Update Check를 수행한다.

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

실제 SES 권한·domain/configuration set·sandbox/발송 한도, 운영 credential_process와 환경 키 우선순위,
수신함 도착 및 외부 helper의 자체 종료 보장은 별도 운영 검증으로 남는다.

## 15. Review finding F1 수정 및 PR decision 인계 — 2026-09-29

사용자가 독립 review의 F1에 대해 "해결해줘"로 수정을 승인했다.
`review` workflow의 `approve review-fixes MAT-233-F1-throttling`과 편집 직전 guard를 거쳐 반영했다.

| Finding | 심각도 | 결정과 근거 | 최종 상태 |
|---|---|---|---|
| F1: 공통 `400 ThrottlingException`이 UNKNOWN으로 종료되어 맞춤 공고 재시도가 생략됨 | P2 | 반영. AWS SES 공통 오류 계약의 명시적 요청 제한을 기존 SES_THROTTLED로 분류해야 한다. 일반 400이나 5xx까지 재시도 대상으로 넓히지 않는다. | RESOLVED |

근거: [AWS SES Common Error Types](https://docs.aws.amazon.com/ses/latest/APIReference-V2/CommonErrors.html).
이 처리표와 아래 검증 결과는 inspect가 준비하는 PR decision document에 인계한다.

### 수정과 focused validation

- `SesOutcomeClassifier.classify`: 정확한 `400 + ThrottlingException`을 기존 `429 + TooManyRequestsException`과 같은
  `TEMPORARY_NOT_ACCEPTED / SES_THROTTLED`로 변환한다. SDK 재시도와 업무 재시도 정책은 변경하지 않는다.
- `SesMailTransportTest`: 실제 SDK와 loopback HTTP로 위 응답, `500 + ThrottlingException`, `400 + UnrecognizedError` 세 사례를 추가했다.
  요청 1회, 정확한 결과·사유·상태, 오류 원문과 cause 비노출을 확인한다. 후자의 두 사례는 UNKNOWN을 유지한다.
- 기존 `MatchedBidEmailMailAdapterTest`가 전송 결과의 업무 사유 변환을, `MatchedBidEmailDeliveryServiceTest`가
  SES_THROTTLED의 30초·120초 대기와 최초 포함 3회 제한, UNKNOWN의 자동 재전송 없음을 검증한다.

```bash
.agents/bin/gradle-safe test --tests '*SesMailTransportTest' --tests '*MatchedBidEmailMailAdapterTest' --tests '*MatchedBidEmailDeliveryServiceTest' ktlintCheck
```

최초 실행은 sandbox의 Gradle cache 쓰기 제한으로 시작하지 못했다. 필요한 권한으로 동일한 wrapper 명령을 재실행했다.
공통 lock과 다른 프로세스는 변경하지 않았다. 최종 결과는 `BUILD SUCCESSFUL`, 4 suite / 84 test / 실패 0 / 오류 0 / skip 0이며
`ktlintCheck`도 통과했다. 최신 XML은 이 84개 결과이고, 앞선 전체 test matrix 269개를 이번 실행 결과로 주장하지 않는다.
`git diff --check`도 통과했다.

### 수정 후 재검토와 인계

| 관점 | 판정과 근거 |
|---|---|
| 동작·완료 조건·R1/R7 | PASS. 명확한 throttling 미접수를 기존 제한 재시도에 연결한다. SDK 1회 제출과 UNKNOWN 종료 계약을 보존한다. |
| 책임 분리·Mate 규칙·함수 주석 | PASS. 변경된 classifier 전체를 재검토했다. 외부 오류 해석은 adapter, 재시도 일정·종료는 기존 domain policy가 계속 소유한다. `classify` KDoc과 상태·코드 조합의 이유 주석이 실제 동작과 일치한다. |
| HTTP API | N/A. URI·DTO·오류 응답·health 계약 변경 없음. |
| 보안·R5 | PASS. 오류 메시지 문자열을 판정에 사용하지 않으며 SDK 원문·cause와 민감값 비노출 assertion을 유지한다. |
| 테스트 품질 | PASS. 외부 SDK 호출을 mock하지 않고 loopback에서 실제 요청 횟수를 검사한다. 일시적 미접수와 UNKNOWN의 반례를 함께 검증한다. |
| 범위·non_goals | PASS. 이번 수정은 classifier, 해당 전송 테스트, 이 계획 문서에 한정된다. 외부 상태·실제 메일·commit/push/PR 변경 없음. |

미해결 P0/P1/P2 finding은 없다. R2/R3/R4/R6/R8/R9에 대한 기존 리뷰 결론과 운영 검증 한계는 유지한다.
inspect의 full QC와 Wiki Update Check는 아직 수행하지 않았으며 다음 단계로 인계한다.

## 16. Inspect QC에서 발견한 logger coverage 수정 — 2026-09-29

사용자의 "inspect workflow 수행하고 pr까지" 요청 범위에서 final QC 실패를 복구했다.
첫 full QC는 일반 테스트 5,377개(기존 skip 4개), migration 테스트 210개에서 실패·오류가 없었지만,
SES/SMTP transport의 logger 전용 Kotlin Companion 두 클래스가 줄 커버리지 0%로 class-level 80% gate에 실패했다.
같은 보고서에서 두 transport 본체는 줄 커버리지 100%여서 발송 경로 미실행과 구별했다.

- QC-1 결정: 반영. `review` workflow의 `MAT-233-QC-logger` 승인/편집 guard 아래 두 logger를 singleton transport의 private 인스턴스 필드로 이동했다.
- coverage 제외나 기준 완화, 테스트 기대값 변경은 없다. logger 이름과 안전한 event/필드, 단일 제출 결과는 유지한다.
- 변경된 두 타입 전체의 책임·자원 수명·오류 경계와 주석을 재검토했다. 새 함수나 업무 정책은 추가하지 않았다. HTTP/DB 변경은 N/A다.
- 메일 adapter/SMTP/SES/합성 credential_process 회귀와 ktlint를 공통 wrapper로 실행해 BUILD SUCCESSFUL을 확인했다.

```bash
.agents/bin/gradle-safe test --tests '*adapter.out.mail.*' ktlintCheck -Pkotlin.daemon.jvmargs=-Xmx4g
```

PR 기준은 설계 당시 `5f8f84d`에서 최신 `origin/dev`의 `50dcd74`로 동기화했다.
MAT-246의 업로드 시간 정밀도 수정은 upstream 변경이며 MAT-233 diff에 추가하지 않는다.
공통 계획 문서 충돌은 이 MAT-233 승인 계획을 보존해 해결했고, 사용자 IDE staging과 logs는 그대로 유지했다.
수정·기준 동기화 후 inspect의 full QC를 다시 수행하며 최종 결과와 Wiki Update Check, finding 처리표는 PR decision document에 기록한다.
