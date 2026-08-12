# MAT-92 Backend liveness/readiness와 Mail health 분리

```yaml
status: approved
readiness: ready
active_track: MAT-92-backend-health-boundaries
linear_issue: MAT-92
repo: mate-backend
workflow: design
phase: approved
owner: implement
baseline: origin/main@82b6ad82f7f9247457a43a64fb26854263fb0246
runtime_configuration_change: required
wiki_update_check: local_runbook_required
```

## 0. 승인된 결정

이 변경은 메일 발송을 성공으로 위장하지 않는다. 프로세스 생존, 핵심 요청 처리 준비, SMTP 상태를 목적별 health 경계로 분리하고 local에서는 Mailpit으로 실제 발송 결과를 확인할 수 있게 한다.

| 경로 | 판단 대상 | DB 장애 | SMTP 장애 | 접근 계약 | 배포 probe |
|---|---|---:|---:|---|---|
| `/actuator/health/liveness` | Spring 수명 상태 | 영향 없음 | 영향 없음 | 공개, status-only | 프로세스 생존 판단 |
| `/actuator/health/readiness` | Spring 준비 상태와 DB | `DOWN` | 영향 없음 | 공개, status-only | 트래픽 수신 판단 |
| `/actuator/health/mail` | SMTP 연결과 인증 | 영향 없음 | `DOWN` | nonblank configured internal Bearer, status-only | 사용하지 않음 |
| `/actuator/health` | 활성 contributor 전체 집계 | 포함 | profile별 mail 활성 여부에 따라 포함 | 공개, status-only | 사용하지 않음 |

승인된 방향:

- global liveness는 `livenessState`만 포함한다.
- global readiness는 `readinessState`와 `db`만 포함한다.
- local/test의 `MailHealthIndicator`는 비활성화한다.
- local SMTP 기본값은 `localhost:1025`, auth/TLS off다.
- `mate-api/docker-compose.yml`에 Mailpit SMTP와 web UI를 추가한다.
- dev/prod에는 내부 contributor `smtp`만 포함한 public mail health group을 둔다.
- mail group은 `/actuator/health/mail` 정확 경로에서 기존 internal token을 사용하되 blank 설정은 허용하지 않는 Bearer mechanism으로 보호한다.
- public 경로는 base health, liveness, readiness, info의 정확 경로뿐이다.
- root health는 진단용 전체 집계이며 배포 probe가 아니다.
- 별도 metric/alert 연동은 이 저장소에서 구성할 수 없으므로 이번 slice의 관찰 경계로 주장하지 않는다. 보안 mail group 자체가 이번 slice의 운영 관찰 경계다.

## 1. 현재 상태와 원인

### 1.1 저장소 상태

- `mate-api/build.gradle.kts`는 Spring Boot `4.0.6`, Actuator와 Mail starter를 사용한다.
- `application.yml`은 `health`, `info`, `metrics` endpoint를 노출하지만 health group과 상세 비노출 정책을 선언하지 않는다.
- local mail은 `smtp.gmail.com:587`과 fake credential을 기본값으로 사용한다.
- dev/prod mail은 외부 `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`와 SMTP auth/STARTTLS를 사용한다.
- `SecurityConfig`는 현재 `/actuator/health`와 `/actuator/info`만 공개한다.
- `InternalApiTokenFilter`와 `InternalApiSecurityConfigurer`는 `/internal/**`, `/api/v1/admin/**`만 machine-to-machine 인증 대상으로 다룬다.
- `mate-api/docker-compose.yml`에는 PostgreSQL만 있고 local SMTP capture service와 Backend deployment probe는 없다.
- 저장소와 Mate workspace에서 Backend의 실제 배포 probe 설정 파일은 확인되지 않았다. runtime health URL 변경은 실제 설정 소유 위치를 확인한 뒤 적용해야 한다.

### 1.2 Spring Boot 4.0.6 근거

로컬 Gradle cache의 Spring Boot 4.0.6 source에서 다음 계약을 확인했다.

- availability probe는 `management.endpoint.health.probes.enabled`의 기본값이 true다.
- 기본 liveness group은 `livenessState`, 기본 readiness group은 `readinessState`만 포함한다. DB는 자동 포함되지 않는다.
- 같은 이름의 group을 명시하면 Boot가 명시 group을 사용하므로 readiness에 `db`를 추가할 수 있다.
- datasource health contributor ID는 `db`다. Boot 기본 mail health contributor ID는 `mail`이지만, MAT-92에서는 public group 이름 `mail`과 충돌하지 않도록 표준 `MailHealthIndicator` bean을 `smtpHealthIndicator`로 등록해 내부 contributor ID를 `smtp`로 둔다.
- Spring Boot 4의 `GroupsHealthContributorNameValidator`는 group과 contributor가 같은 이름이면 `HealthContributor with name "mail" clashes with group`으로 Context 기동을 거부한다. 따라서 public URL은 `/actuator/health/mail`로 유지하되 내부 registry 이름은 `smtp`여야 한다.
- custom `smtpHealthIndicator`에도 Boot 4의 `org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator("mail")`를 적용한다. `management.health.mail.enabled=false` 또는 환경 변수 `MANAGEMENT_HEALTH_MAIL_ENABLED=false`는 active profile 조합과 무관하게 indicator 생성을 막되 `JavaMailSender` 자체를 제거하지 않는다.
- group membership validation은 기본 활성화되어 존재하지 않는 contributor를 include하면 Context 기동이 실패한다.
- `MailHealthIndicator`는 `JavaMailSenderImpl.testConnection()`을 호출하고 location과 exception detail을 만들 수 있으므로 공개/보안 여부와 별개로 detail 노출을 꺼야 한다.

### 1.3 실제 장애

local API와 PostgreSQL이 정상이어도 기본 health는 활성 contributor 전체를 집계했다. fake Gmail credential의 인증 실패로 `mail=DOWN`이 되었고 root health가 HTTP 503을 반환했다. SMTP는 공고 수집·조회와 핵심 사용자 요청 처리의 필수 dependency가 아니므로 이 결과를 readiness로 사용하면 안 된다.

## 2. 목적과 비목표

### 2.1 목적

- Gmail credential 없이 local Backend를 기동하고 core health를 정상 확인한다.
- Mailpit을 통해 local signup 인증 메일을 실제로 수신·열람한다.
- liveness가 DB/SMTP 장애에 반응하지 않게 한다.
- readiness가 DB 장애에는 반응하고 SMTP 장애에는 반응하지 않게 한다.
- dev/prod SMTP 상태를 core readiness와 분리된 보안 endpoint로 관찰한다.
- 공개 health 응답에서 contributor 이름, SMTP 위치와 예외 상세를 숨긴다.
- 배포 runtime이 root health 대신 의도가 명확한 probe 경로를 사용하게 한다.

### 2.2 비목표

- `SpringVerificationMailAdapter`, 인증번호 발송 transaction과 실패 상태 재설계
- local 발송 성공을 반환하는 fake/no-op mail adapter
- SMTP credential 저장
- mail retry, queue, circuit breaker 구현
- metric exporter, dashboard, alert rule 또는 외부 monitoring integration 구성
- 공고 API, DB schema, jOOQ와 도메인 모델 변경
- Actuator 응답을 `CommonResponse<T>`로 감싸는 custom endpoint 작성

## 3. Health 동작 계약

### 3.1 Liveness

`GET /actuator/health/liveness`

- member는 `livenessState` 하나다.
- Spring `LivenessState`가 정상일 때 HTTP 200/`UP`, 복구 불가능 상태일 때 HTTP 503/`DOWN`이다.
- DB, SMTP, 나라장터 API, Airflow 등 외부 dependency를 포함하지 않는다.
- 프로세스 재시작 판단에만 사용한다.

### 3.2 Readiness

`GET /actuator/health/readiness`

- members는 `readinessState`, `db`다.
- Spring이 traffic 수신 가능 상태이고 datasource validation이 성공할 때 HTTP 200/`UP`이다.
- `ReadinessState=REFUSING_TRAFFIC` 또는 `db=DOWN`이면 HTTP 503/`DOWN`이다.
- `mail`은 포함하지 않는다. SMTP가 실패해도 DB와 Spring 준비 상태가 정상이면 readiness는 유지된다.
- 새 dependency는 core HTTP 처리의 필수 요소라는 별도 승인 없이 readiness에 추가하지 않는다.

### 3.3 Mail health

`GET /actuator/health/mail`

- dev/prod에서만 내부 `smtp` contributor 하나를 포함하는 public `mail` group을 정의한다.
- SMTP 연결과 인증 성공은 HTTP 200/`UP`, 실패는 HTTP 503/`DOWN`이다.
- 응답은 `status`만 포함하고 host/port, exception class/message와 component 구조를 노출하지 않는다.
- 실패는 liveness/readiness와 deployment restart/traffic 판단에 영향을 주지 않는다.
- 이번 slice의 운영 관찰 경계는 이 secured health group이다. 저장소 밖 metric/alert가 구성되었다고 가정하거나 문서에 완료로 기록하지 않는다.

### 3.4 Root health

`GET /actuator/health`

- Boot의 활성 contributor 전체 집계 의미를 유지한다.
- local/test에서는 mail indicator가 없으므로 Gmail 인증 실패가 root health를 503으로 만들지 않는다.
- dev/prod에서는 mail indicator가 활성화되므로 SMTP 실패가 root 전체 집계에 반영될 수 있다.
- root는 환경 진단용이며 liveness, readiness, startup, traffic admission 또는 자동 재시작 probe로 사용하지 않는다.
- 공개 응답은 status-only다.

## 4. Local Mailpit와 mail profile 설계

### 4.1 Docker Compose

`mate-api/docker-compose.yml`에 `mailpit` service를 추가한다.

- image: `axllent/mailpit`의 구현 시 검증된 고정 v1 tag를 사용하고 floating `latest`는 사용하지 않는다.
- container name: `mate-mailpit`
- SMTP host port: `127.0.0.1:1025:1025`
- web UI host port: `127.0.0.1:8025:8025`
- auth/TLS와 영속 volume은 두지 않는다. local 개발용 수신함이며 재기동 시 보존을 보장하지 않는다.
- PostgreSQL service와 결합된 `depends_on`은 만들지 않는다. 두 서비스는 local 보조 dependency로 독립 실행된다.

Backend를 host에서 실행하는 현재 방식에서는 `localhost:1025`로 메일을 보내고 `http://localhost:8025`에서 결과를 확인한다.

### 4.2 Local profile

`application-mail.yml`의 local mail 값을 다음으로 바꾼다.

```yaml
spring:
  mail:
    host: ${MAIL_HOST:localhost}
    port: ${MAIL_PORT:1025}
    username: ${MAIL_USERNAME:}
    password: ${MAIL_PASSWORD:}
    properties:
      mail:
        smtp:
          auth: ${MAIL_SMTP_AUTH:false}
          starttls:
            enable: ${MAIL_STARTTLS_ENABLE:false}
management:
  health:
    mail:
      enabled: false
```

- 기존 connect/read/write timeout은 유지한다.
- `JavaMailSender`와 `SpringVerificationMailAdapter` bean은 유지한다.
- Mailpit이 떠 있으면 기존 signup flow가 실제 SMTP로 발송하고 UI에서 캡처한다.
- Mailpit이 꺼져 있어도 Context와 health는 정상 기동한다. signup mail 요청은 기존 `EMAIL_DELIVERY_FAILED` 계약으로 실패한다.
- 실제 Gmail 검증 시에만 host, port, username, password, auth, STARTTLS를 모두 명시적으로 override한다.

### 4.3 Test profile

- 기존 localhost test sender 설정과 wiring은 유지한다.
- `management.health.mail.enabled=false`를 추가해 Context/health 검증이 외부 SMTP 상태에 의존하지 않게 한다.

### 4.4 Dev/prod profiles

- 기존 필수 `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD`, auth=true, STARTTLS=true와 timeout 계약을 바꾸지 않는다.
- 각 profile에 `management.health.mail.enabled=true`를 명시한다.
- 각 profile에 `management.endpoint.health.group.mail.include=smtp`를 선언한다. `mail`은 public group/URL 이름이고 `smtp`는 Boot registry 내부 contributor 이름이다.
- custom contributor는 `ConditionalOnEnabledHealthIndicator("mail")`을 따라 `MANAGEMENT_HEALTH_MAIL_ENABLED=false`일 때 combined profile에서도 생성되지 않는다.
- mail group의 `show-components`와 `show-details`는 각각 `never`로 명시한다.
- prod의 `mate.internal-api.token-required` 설정과 runtime 환경 변수 계약은 변경하지 않는다.

## 5. Global Actuator 설정

`mate-api/src/main/resources/application.yml`에 다음 의미를 고정한다.

```yaml
management:
  endpoint:
    health:
      probes:
        enabled: true
      show-components: never
      show-details: never
      validate-group-membership: true
      group:
        liveness:
          include: livenessState
        readiness:
          include: readinessState,db
```

- Boot 현재 기본값에 기대지 않고 probe와 정보 비노출을 repository contract로 둔다.
- `probes.add-additional-paths`는 켜지 않는다. `/livez`, `/readyz`라는 중복 공개 경로를 만들지 않는다.
- 기존 endpoint exposure `health`, `info`, `metrics`는 유지한다. 노출과 public authorization은 별개이며 `metrics`를 새로 공개하지 않는다.

## 6. Security 계약

### 6.1 Public exact paths

다음 정확 경로만 `permitAll`이다.

- `/actuator/health`
- `/actuator/health/liveness`
- `/actuator/health/readiness`
- `/actuator/info`

`/actuator/health/**` wildcard를 사용하지 않는다. 따라서 mail group과 장래 health group/component가 우연히 공개되지 않는다.

### 6.2 Internal exact mail path

- `InternalApiSecurityConfigurer`의 internal authority matcher에 정확히 `/actuator/health/mail`을 추가한다.
- `InternalApiTokenFilter.shouldNotFilter`의 대상 판정에도 정확히 `/actuator/health/mail`을 추가한다.
- prefix wildcard로 Actuator 전체를 internal scope에 넣지 않는다.
- 올바른 기존 internal Bearer token은 `ROLE_INTERNAL_API`를 부여하고 mail group 호출을 허용한다.
- mail health는 `mate.internal-api.token-required` 값과 무관하게 비어 있지 않은 configured internal token과 정확히 일치하는 Bearer token을 요구한다. configured token이 blank이면 요청 token 유무와 관계없이 401이다.
- `/internal/**`와 `/api/v1/admin/**`의 local/dev optional auto-authentication 및 prod runtime 동작은 그대로 유지한다. 강화된 fail-closed 규칙은 `/actuator/health/mail` 정확 경로에만 적용하며 별도 token을 추가하지 않는다.
- 일반 사용자 access-token filter는 계속 `/api/v1/**`만 담당하며 사용자 JWT로 Actuator mail path를 열지 않는다.

## 7. Deployment와 runtime 계약

저장소에 Backend deployment probe 설정이 없으므로 구현 시 실제 runtime의 설정 소유 위치를 확인한 뒤 변경한다. 확인되지 않은 플랫폼 파일을 임의로 만들지 않는다.

- traffic/startup health URL: `/actuator/health/readiness`
- process liveness URL: `/actuator/health/liveness`
- runtime이 단일 health URL만 지원하면 readiness를 사용한다.
- `/actuator/health`는 deployment probe로 사용하지 않는다.
- `/actuator/health/mail`은 deployment success, traffic admission과 automatic restart 조건으로 사용하지 않는다.
- mail 상태 확인 주체는 existing internal Bearer를 제공할 수 있는 운영 주체여야 한다.
- 이번 repository slice는 외부 monitor, metric 또는 alert rule을 생성하지 않는다.

## 8. Local runbook/config note

구현 slice에서 `docs/runbooks/local-backend.md`를 추가한다. 최소 내용은 다음과 같다.

```text
cd mate-api
docker compose up -d postgres mailpit
SPRING_PROFILES_ACTIVE=local ./gradlew bootRun
```

- PostgreSQL: `localhost:5432/mate_app`
- Mailpit SMTP: `127.0.0.1:1025`
- Mailpit UI: `http://127.0.0.1:8025`
- Compose의 SMTP/UI host port는 외부 인터페이스가 아닌 `127.0.0.1`에만 bind
- local mail auth/TLS 기본값은 off
- local `MailHealthIndicator`는 disabled이며 메일 수신 여부는 Mailpit UI에서 확인
- base/liveness/readiness endpoint의 의미
- root health는 배포 probe가 아니라는 주의
- 실제 SMTP 검증에 필요한 `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_SMTP_AUTH`, `MAIL_STARTTLS_ENABLE` override
- Mailpit이 꺼진 상태의 signup mail 실패는 정상적인 기존 실패 계약이라는 설명

`application-mail.yml`에는 local 기본값의 의도를 설명하는 짧은 comment만 허용한다. credential 예시나 실제 값은 runbook과 설정 파일에 넣지 않는다.

## 9. 실패와 경계 조건

- **local, compose 실행**: signup 인증 메일이 Mailpit에 도착하고 UI에서 확인된다.
- **local, Mailpit 미실행**: Context와 core health는 정상이며 발송 요청만 기존 mail delivery failure로 실패한다.
- **local, Gmail credential 없음**: 외부 Gmail 연결을 시도하지 않는다.
- **DB 장애**: readiness는 503, liveness는 Spring 수명 상태가 정상인 동안 200이다.
- **SMTP 장애**: dev/prod mail group은 503이고 liveness/readiness는 유지된다.
- **mail 인증 설정 blank/누락/불일치**: `token-required`와 무관하게 secured group 대신 기존 internal 401 응답을 반환한다.
- **group member 오타/누락**: startup membership validation이 Context를 실패시킨다.
- **공개 health 호출**: status 외 DB/SMTP/component/exception detail을 반환하지 않는다.
- **dev/prod root가 SMTP로 DOWN**: 가능한 전체 집계 결과다. 배포 권위 경로는 readiness이므로 traffic/restart에 사용하지 않는다.

## 10. 변경 파일과 경계

### 10.1 Production/configuration

- `mate-api/src/main/resources/application.yml`
- `mate-api/src/main/resources/config/application-mail.yml`
- `mate-api/docker-compose.yml`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/MailHealthConfiguration.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/SecurityConfig.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiSecurityConfigurer.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiTokenFilter.kt`

### 10.2 Documentation and verification

- `docs/runbooks/local-backend.md`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/HealthProfileConfigurationTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/LocalHealthEndpointIntegrationTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/LocalDatabaseConfigurationTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/security/HealthEndpointSecurityTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/mail/auth/LocalMailCaptureIntegrationTest.kt`

새 controller, service, application/domain port, DB migration, dependency와 custom health protocol/검사 로직은 만들지 않는다. `MailHealthConfiguration`은 Boot 표준 `MailHealthIndicator`를 `smtp` contributor로 조건부 등록하는 데만 사용한다.

## 11. 구현 순서

### Slice 1. Local Mailpit와 health groups

- Docker Compose에 Mailpit을 추가한다.
- local/test mail indicator를 끄고 local sender를 Mailpit 기본값으로 바꾼다.
- global liveness/readiness와 dev/prod mail group을 선언한다.
- status-only와 membership validation 정책을 고정한다.
- local runbook을 추가한다.

### Slice 2. Exact-path security와 runtime handoff

- public exact health/info matcher를 명시한다.
- exact mail path를 기존 internal authority matcher와 token filter scope에 추가한다.
- 기존 prod token-required와 다른 API security 동작을 유지한다.
- 실제 deployment health 설정 소유 위치를 확인하고 root 사용을 readiness/liveness로 전환한다.

## 12. 구현 검증 계약

implement workflow는 다음 사실을 증명한다.

- local/test/dev/prod Context가 의도한 mail indicator와 group membership으로 구성된다.
- local에서 Gmail credential 없이 기동하고 DB가 정상일 때 root/liveness/readiness가 status-only 정상 응답을 반환한다.
- Mailpit 실행 시 기존 signup flow의 메일이 SMTP `1025`로 전달되어 UI `8025`에서 확인된다.
- readiness는 DB 상태에 반응하지만 SMTP 상태에는 반응하지 않는다.
- liveness는 DB와 SMTP 상태에 반응하지 않는다.
- dev/prod mail group은 내부 `smtp` contributor 상태만 반영하고 detail을 숨긴다.
- public exact paths는 인증 없이 접근되고 exact mail path는 nonblank configured internal token과 일치하는 Bearer만 허용한다.
- local/dev blank-token optional 동작은 `/internal/**`와 `/api/v1/admin/**`에서 유지되고 mail health에는 적용되지 않는다.
- 기존 signup mail 성공/실패, 공고 API, internal/admin/user security와 Spring Context 회귀가 없다.
- 최초 구현의 전체 `./gradlew test` 통과 결과는 유지한다. 승인된 review correction 이후에는 bounded production diff에 맞춰 focused tests, compile, `./gradlew ktlintCheck`, Compose config와 `git diff --check`를 통과하며 전체 suite를 반복하지 않는다.
- deployment 설정 소유 위치와 probe URL 전환 결과를 MAT-92 작업 기록에 남긴다.

독립 test workflow의 구체적인 test matrix와 테스트 slice는 구현 diff를 다시 읽은 test agent가 결정한다. 이 문서는 동작 계약과 구현 완료 증거만 고정한다.

## 13. 승인 기록

Coordinator가 다음 결정을 승인했다.

1. local Mailpit service와 `localhost:1025`, auth/TLS off 기본값
2. local/test MailHealthIndicator 비활성화
3. liveness=`livenessState`, readiness=`readinessState+db`
4. dev/prod의 public `mail` group과 내부 `smtp` contributor를 분리한 mail-only status-only group
5. exact `/actuator/health/mail`의 nonblank configured internal Bearer 필수 보호와 다른 internal/admin 경로의 optional 동작 유지
6. public exact base/liveness/readiness/info 경로
7. root health의 deployment probe 사용 금지
8. local runbook 추가와 metric/alert integration 비주장
9. Mailpit SMTP/UI의 `127.0.0.1` 전용 host binding
10. Boot 4 health enable 조건을 따르는 custom `smtp` contributor

계획은 `status: approved`, `readiness: ready`이며 별도 implement workflow에서 Slice 1부터 시작할 수 있다.
