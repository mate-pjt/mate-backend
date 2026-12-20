# Backend Parameter Store 실행 계약

## 실행 환경

| 실행 | Spring 프로필 | 설정 | DB |
| --- | --- | --- | --- |
| Mac 공유 개발·VM 테스트 | dev | /mate/test/backend/ | VM mate_test / mate_test_app |
| VM 운영 | prod | /mate/prod/backend/ | RDS mate_prod / mate_prod_app |
| 기존 독립 개발 | local | 로컬 YAML·실행 설정 | 로컬 mate_app |
| 자동화 테스트 | test | 합성 테스트 설정 | 격리된 PostgreSQL |

local은 기존 로컬 도구를 위한 프로필이며 공유 테스트 DB에 연결하는 프로필은 dev다. dev/prod와 local/test를 동시에 활성화하지 않는다. dev/prod 원격 경로는 optional이 아니며, 누락 또는 접근 거부 시 앱이 시작하지 않는다. CI는 실제 AWS·RDS·운영 비밀값을 사용하지 않는다.

## 인증과 우선순위

Mac은 AWS CLI의 `aws login --profile mate-admin`으로 로그인한 뒤 `AWS_PROFILE=mate-admin`, `SPRING_PROFILES_ACTIVE=dev`로 실행한다. Java SDK의 signin 모듈이 login_session을 처리한다. 사용자의 ~/.aws 자격증명을 Git·YAML·Docker 환경변수로 복사하지 않는다.

운영 VM은 `AWS_PROFILE=mate-prod-runtime`, `AWS_CONFIG_FILE=/run/identity/config` 등 공개 실행 설정과 읽기 전용 인증서/개인키 마운트를 사용한다. 이는 prod 인증 예시이며 테스트 VM은 test 경로 읽기 권한을 가진 별도 런타임 프로필을 선택한다. SDK 기본 인증 체인의 credential_process가 aws_signing_helper를 실행한다. Spring Config Data는 일반 애플리케이션 Bean보다 먼저 로드되므로 나중에 생성한 credentials Bean으로 이 단계를 제어하지 않는다. AWS 임시 자격증명 갱신은 공급자의 책임이며, 앱 설정 변경은 재기동·교체 배포로 반영한다.

Parameter Store 이름은 `/mate/test/backend/spring.datasource.password`처럼 기존 Spring 속성명을 그대로 쓴다. `${DB_PASSWORD}` 중간 매핑은 없다. import 값은 YAML 기본값보다 우선하고, 표준 실행 환경변수는 import보다 우선한다. Mac에서는 `SPRING_DATASOURCE_URL=jdbc:postgresql://<VM의 허용된 주소>:5432/mate_test`만 바꾼다. DB username/password는 원격 값을 그대로 사용한다. profile·region·Flyway·proxy·풀 크기는 비밀값이 없는 실행 정책으로 관리한다.

## 필수 설정

dev/prod는 다음 키가 원격 경로에 실제 존재하고 최종 값도 비어 있지 않아야 한다. YAML의 개발용 기본값으로 원격 누락을 숨기지 않는다.

```text
spring.datasource.url
spring.datasource.username
spring.datasource.password
spring.mail.host
mate.notification-email.from
mate.notification-email.verification-key
mate.company-membership.invitation-mail.from
mate.business-verification.nts.service-key
mate.business-verification.nara.service-key
mate.api.nara-market.service-key
mate.company-document.ocr.base-url
mate.company-document.ocr.internal-token
mate.company-document.storage.bucket
mate.auth.http.frontend-origin
mate.auth.google.client-id
mate.auth.google.client-secret
mate.auth.google.redirect-uri
mate.auth.oauth-security.encryption-key
mate.jwt.current-key.id
mate.jwt.current-key.base64-key
mate.internal-api.ingestion-token
```

prod에는 spring.mail.username/password도 필수다. dev의 Mailpit에는 운영 SMTP 계정을 넣지 않는다. spring.mail.port는 dev1025/prod587 기본값 또는 dotted 키를 사용한다. 비활성 Airflow의 URL/token은 필수 목록에 포함하지 않는다. 외부 공개통계 기능을 사용할 때는 mate.company-profile.public-statistics.service-key도 Spring 속성명으로 설정한다.

암호키는 Base64 문자열로 제공한다. 시작 검사는 디코딩한 `mate.notification-email.verification-key`와 `mate.auth.oauth-security.encryption-key`가 각각 정확히 32바이트인지, `mate.jwt.current-key.base64-key`가 최소 32바이트인지 확인한다.

prod는 `mate.api.airflow.enabled=true`가 기본값이므로 `mate.api.airflow.base-url`과 `mate.api.airflow.auth-token`도 준비해야 한다. Airflow가 활성일 때만 두 값이 필수이며, URL은 호스트가 있는 HTTP/HTTPS 주소이고 사용자 정보(userinfo)를 포함하지 않아야 하며 token은 비어 있으면 안 된다. 비활성 환경에는 이 두 값을 요구하지 않는다.

## 테스트의 외부 실행 차단

local/dev/test는 `mate.runtime.scheduling-enabled=false`, `mate.api.airflow.enabled=false`다. 전체 Spring 예약 실행을 등록하지 않으며, 기존 개별 작업 스위치와 별도로 적용한다. 단, 테스트 VM은 회사 등록을 끝까지 시험할 수 있도록 실행 환경변수 `MATE_RUNTIME_COMPANY_REGISTRATION_WORKERS_ENABLED=true`로 서류 판독·국세청 확인·번호 연결 보강·회사 정보 수집 네 작업만 별도 실행기로 돌린다. 메일 발송·입찰공고 수집 등 나머지 예약 작업은 계속 꺼져 있다. 같은 dev 프로필로 테스트 DB에 붙는 Mac 개발 서버가 작업을 가져가지 않도록 `application-dev.yml` 기본값은 false다. 일반 HTTP 요청과 실시간 알림 수신은 이 스케줄러 스위치의 대상이 아니다. prod는 전체 스위치와 기존 개별 작업 설정을 함께 사용한다.

비활성 Airflow 수동 수집은 작업·감사·이벤트를 저장하기 전에 RT001(HTTP 503)로 거절한다. HTTP 어댑터에도 동일한 방어가 있어 직접 호출해도 외부 요청을 만들지 않는다. 비활성 상태에서는 URL/token 없이 시작할 수 있고, 활성 상태에서만 유효한 URL과 token을 요구한다.

공유 dev 실행에는 `MATE_RUNTIME_MAILPIT_HOST=<VM Mailpit 주소>`를 운영자가 지정한다. 필요하면 `MATE_RUNTIME_MAILPIT_PORT=1025`도 지정한다. Parameter Store의 `spring.mail.host/port`는 이 신뢰된 실행 입력과 일치해야 한다. allowlist는 CLI·JVM 속성·환경변수에서만 읽고 SSM이나 YAML 값으로 정하지 않는다. dev에는 SMTP username/password를 넣지 않으며 인증·TLS·대체 JavaMail 연결 속성을 허용하지 않는다. local/test는 trusted host를 지정하지 않으면 loopback(localhost, 127.0.0.1, ::1)만 허용하며, trusted host를 지정하면 그 주소만 허용한다. local의 기본 포트는 1025이며 자동화 test는 허용된 호스트의 가짜 SMTP에 임시 포트를 사용할 수 있다. Mailpit 자체의 외부 릴레이 차단과 네트워크 egress 정책은 VM 운영 설정의 책임이다. dev SMTP health 확인은 유지한다.

## 스키마 준비

공유 dev/prod 앱은 DML 전용 계정을 사용하므로 Flyway 자동 실행 기본값을 끈다. 스키마는 별도 마이그레이션 작업으로 준비한 뒤 앱을 시작해야 한다. 마이그레이션 계정은 Backend Parameter Store 경로나 앱에 제공하지 않는다. local/test의 기존 격리 DB 마이그레이션 동작은 유지한다.

## 방어 경계

- SSM SDK 응답 interceptor는 각 페이지가 Spring PropertySource에 들어오기 전에 키를 검사한다. 허용 범위는 datasource URL/username/password, mail host/port/username/password 및 mate.*다. mate.runtime.*와 mate.api.airflow.enabled는 실행 정책 예약 영역이며 Spring의 relaxed 이름으로도 우회할 수 없다. 다른 Spring 키, logging, management, slash/대문자/배열 별칭은 허용하지 않는다.
- SSM 원문에 `${...}`가 있어도 다른 설정을 참조하는 명령이 아닌 실제 문자열로 전달한다. 원격 응답에 한정해 Spring의 placeholder escape를 적용하며 최종 소비 값은 원문을 보존한다. 일반 YAML placeholder 해석이나 전역 PropertyResolver를 교체하지 않는다.
- 따라서 SSM의 spring.config.import/profiles/flyway 키를 나중에 발견하는 것에 그치지 않고 해석 전에 차단한다. CLI·JVM 실행 입력 자체는 신뢰된 배포 권한이며 앱 코드가 침해된 실행자를 격리하지는 않는다. AWS IAM의 test/prod별 경로 권한과 infra 쓰기 제한은 별도로 유지한다.
- dev/prod는 단일 PostgreSQL host URL, 논리 DB명, 앱 계정을 검사한다. JDBC query의 중복 옵션·user/password override·multi-host·인코딩 우회를 거절한다. 허용 query는 sslmode, sslrootcert, connectTimeout, socketTimeout, ApplicationName, tcpKeepAlive뿐이며 query 값의 퍼센트 인코딩과 `+`도 거절하는 제한된 URL 계약이다. prod는 sslmode=verify-full과 sslrootcert가 필요하다. 인증서 파일 존재와 실제 호스트 검증은 배포 검증에서 별도로 확인한다. 별도 Hikari DB 주소/계정/DataSource 속성으로 우회할 수 없다.
- 이 검사는 물리 운영 서버와 테스트 서버가 다르다는 증명이 아니다. 방화벽·VPN·DB 사용자 권한으로 실제 접속 대상을 제한해야 한다.
- SSM 실패 오류에는 SDK/helper 원문·원인 예외를 남기지 않는다. 필수 설정 오류는 키 이름만 표시한다. 진단 목적으로 SDK HTTP wire log나 Actuator env/configprops를 공개하지 않는다.

## 검증 범위

구현 검증과 독립 테스트는 합성 설정/가짜 자격증명/로컬 가짜 SSM만 사용한다. 실제 Mac 로그인·VM Roles Anywhere 세션·원격 SSM/RDS 조회는 승인된 배포 검증에서 별도로 확인해야 한다. 이번 PR은 VM 설치·백엔드 배포를 수행하지 않는다.

공식 근거:
- https://docs.awspring.io/spring-cloud-aws/docs/4.0.2/reference/html/index.html
- https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-chain.html
- https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-temporary.html
