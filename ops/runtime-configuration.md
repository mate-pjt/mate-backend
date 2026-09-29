# Parameter Store 실행 설정 점검 — MAT-235

## 의도한 실행 흐름

1. 실행 환경이 Spring 프로필과 AWS 인증을 제공한다.
2. dev는 `/mate/test/backend/`, prod는 `/mate/prod/backend/`를 필수로 읽는다.
3. Spring이 원격 설정과 실행 입력을 합치고 필수 키·환경 경계를 검사한다.
4. DB·메일 등의 연결을 준비한다. 운영과 VM 테스트 배포는 앱 시작 시 Flyway를 실행한다.
5. 준비 상태 검사를 통과한 뒤에만 배포 도구가 트래픽을 전환한다.

Parameter Store 값은 OS 환경변수로 복사되는 것이 아니라 Spring 설정으로 읽힌다.
AWS 인증/리전/활성 프로필처럼 조회 전에 필요한 정보는 실행 환경에서 제공한다.
비밀값을 로컬 YAML이나 실행 명령에 복사하지 않는다.

## 파일 책임

| 파일 | 책임 |
| --- | --- |
| application.yml | 공통 설정과 공통 classpath import, 원격 로딩 기본 비활성화 |
| application-dev.yml | 테스트 SSM import, 개발 DB 연결 풀, Mailpit 동작, Flyway 기본 비활성화 |
| application-prod.yml | 운영 SSM import, 운영 DB 연결 풀, 현재 SMTP 동작, Flyway 활성화 |
| src/test/resources/application-test.yml | 자동화 테스트의 합성 API·메일 설정 및 작업 실행 차단. 배포 JAR에서 제외 |
| config/application-api.yml | 모든 환경에서 사용하는 기능 정책과 기본값만 포함 |

환경별 구간은 공통 파일 안의 `---`로 나누지 않는다. `local` 프로필과 해당 전용 DB·메일
설정 파일은 제거했다. 환경마다 달라지는 설정은 각 프로필 파일이 소유하며, 실제 접속 정보와
비밀값은 dev/prod가 필수로 가져오는 Parameter Store에 둔다.

공통 기본값을 프로필에서 의도적으로 덮어쓰는 것은 허용한다. 예를 들어 공통의 보안 쿠키
정책과 작업 실행 기본값을 자동 테스트에서만 바꾼다. 키 중복 개수보다 최종 적용값과
원격 필수 키의 존재를 검사한다. DB 접속 정보, Google 인증키, OCR 주소·토큰 등 필수 원격
설정에는 빈 문자열이나 localhost YAML 대체값을 두지 않는다. 실제 실행 입력은 Spring
표준 환경변수 이름으로 필요한 주소만 덮어쓸 수 있으며 원격 필수값 검사는 그대로 유지한다.

현재 운영 메일은 SMTP 구현이다. SES API 전환(MAT-233)이 완료되기 전에는
SMTP 필수 설정을 삭제하거나 SES IAM 권한만으로 메일이 동작한다고 간주하지 않는다.

## Mac과 VM의 차이

연결 풀은 프로필 YAML이 소유한다. dev는 최대 5/최소 유휴 1,
prod는 최대 10/최소 유휴 2이며 배포 도구가 별도로 덮어쓰지 않는다.
각 백엔드 프로세스마다 적용되므로 동시에 실행하는 프로세스 수를 고려해야 한다.

- Mac과 테스트 VM 모두 dev를 사용한다. 제거된 local 프로필은 실행 시 오류로 거부한다.
- Mac은 개발자 AWS 프로필, VM은 환경별 Roles Anywhere 실행 역할을 사용한다.
- 원격 주소가 loopback이면 Mac에서는 VM이 아닌 Mac 자신을 가리킨다.
- Mac에서는 VPN으로 접근 가능한 DB/SMTP/OCR 주소가 필요하다.
- `SPRING_DATASOURCE_URL`, `SPRING_MAIL_HOST`, `MATE_AUTH_HTTP_FRONTENDORIGIN`,
  `MATE_AUTH_GOOGLE_REDIRECTURI` 등 직접 대응하는 실행 입력의 우선순위를 검증한다.
  비밀값은 원격에 유지한다. 원격 필수값 누락은 실행 입력으로 숨길 수 없다.
- 기본 복귀 주소를 바꾸면 허용 목록에도 그 주소가 있어야 한다. 필요하면
  `MATE_AUTH_HTTP_ALLOWEDFRONTENDORIGINS`에 쉼표로 구분한 허용 origin 목록을 전달한다.
  직접 연결하는 Mac의 인증 프록시 처리는 `MATE_AUTH_HTTP_FORWARDEDHEADERSENABLED=false`로
  명시할 수 있다. 이 입력들은 실제 AuthenticationHttpProperties 바인딩으로 검증한다.
  표준 환경변수 이름은 점을 밑줄로 바꾸고 하이픈은 제거한다.
- dev는 `MATE_RUNTIME_MAILPIT_HOST`를 실행 입력에서 명시해야 한다.
  이 값은 실제 SMTP 호스트와 일치해야 하며 YAML/SSM으로 신뢰 정책을 바꾸지 않는다.
- 직접 연결하는 로컬 서버는 프록시 신뢰 설정을 별도로 검토해야 한다.
- `.agents/bin/dev-server`는 dev로 실행한다. AWS 인증과 VPN 연결,
  `MATE_RUNTIME_MAILPIT_HOST`를 먼저 준비한다. 실행기는 비밀값이나 인증 계정을 하드코딩하지 않는다.
- HTTPS local 프론트와 HTTP localhost 백엔드를 섞은 로그인이 정상이라고 가정하지 않는다.
  프론트 origin, 백엔드 HTTPS/인증서, Google callback, 쿠키 정책을 함께 검증한다.

## 2026-09-22 실제 확인과 미완료 사항

- mate-admin의 STS 계정은 예상 계정과 일치했다. 비밀값을 조회하지 않았다.
- SSM describe-parameters 결과 테스트 경로에는 키 22개, 운영 경로에는 DB 키 3개만 있다.
  키 존재 확인이며 값·복호화 권한·실제 DB 비밀번호 일치 검증은 아니다.
- 로컬 Pulumi prod 선언에는 생성형 S3/DB 설정 포함 4개가 있다. 선언과 AWS 적용 상태는 다르다.
- Mac → VPN VM 주소의 DB 15432, SMTP 1025 연결은 refused, OCR 8100은 timeout이었다.
  이것만으로 방화벽/바인딩 중 어느 것이 원인인지 확정할 수 없다.
- 기존 SSH 비대화형 인증은 거절되어 VM 내부 상태를 읽지 못했다. 비밀번호 추측이나
  호스트 키 검증 해제는 하지 않았다.
- 운영 DB 권한/기존 테이블 소유권과 초기화 파일은 이전 app/migrator 분리 상태다.
  운영 Flyway 활성화 전에 권한을 검토·정리해야 한다. 운영에 적용하지 않았다.
- dev/local 두 프론트 허용과 거래별 OAuth 복귀 기능은 MAT-234 stash에 보존되어 있으며
  이 브랜치에 아직 통합되지 않았다. 원격 목록을 추가하는 것만으로 기능이 생기지 않는다.
- 기존 RDS shared→prod 상태 이전은 미수행이다. 인프라 재작성의 적용 차단을 유지한다.

## 완료로 간주하지 않는 항목

합성 SSM을 사용하는 설정 로딩 테스트는 실제 AWS→VM→DB 전체 기동 검증이 아니다.
실제 Mac/VM/prod 기동, 메일·OCR 연결, 운영 schema migration, OAuth 브라우저 흐름이
검증되기 전에는 전체 운영 준비 완료로 보고하지 않는다. local 경로 제거와 실제 운영 검증은 별개다.
