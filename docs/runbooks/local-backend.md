# Local Backend Runbook

## 실행

로컬 PostgreSQL, MinIO, Mailpit을 실행한 뒤 `local` profile로 Backend를 시작한다.
회사 문서 OCR 흐름까지 확인할 때는 형제 저장소 `mate-ai`의 독립 FastAPI 서버도 먼저 실행한다.

```bash
docker compose -f mate-api/docker-compose.yml up -d postgres minio minio-bucket-bootstrap mailpit

cd ../mate-ai
.agents/bin/dev-server
curl --fail http://127.0.0.1:8100/internal/health/ready

cd ../mate-backend
.agents/bin/dev-server
```

Backend worktree에서 실행한다면 마지막 `cd`는 해당 worktree 경로로 바꾼다. `mate-ai`는 한 번만 실행하며 Backend worktree마다 복제하지 않는다.

기본 접속 정보는 다음과 같다.

| 대상 | 주소 |
|---|---|
| PostgreSQL | `localhost:5432/mate_app` |
| MinIO API | `http://localhost:9000` |
| MinIO Console | `http://localhost:9001` |
| Mailpit SMTP | `127.0.0.1:1025` |
| Mailpit UI | `http://127.0.0.1:8025` |
| Mate AI readiness | `http://127.0.0.1:8100/internal/health/ready` |

브라우저, Backend와 host에서 실행되는 Mate AI는 모두 MinIO의 `localhost:9000`을 사용한다. Mate AI는 로그인된 OpenAI Codex CLI를 local provider로 사용하고 Paddle package나 model을 설치하지 않는다. 배포에서는 AI base URL, storage endpoint와 Paddle provider를 환경별 설정으로 주입한다.

Mate AI가 내려가 있어도 Backend 자체의 readiness는 유지된다. 다만 그동안 claim된 OCR job은 기존 timeout·retry 정책에 따라 재시도되거나 실패 상태로 전환되므로, 회사 문서 흐름을 확인하기 전에는 Mate AI readiness를 먼저 확인한다.

Mailpit의 SMTP와 UI host port는 `127.0.0.1`에만 bind되어 같은 개발 머신 밖에서는 접근할 수 없다. local mail의 SMTP auth와 STARTTLS 기본값은 꺼져 있다. 회원가입 인증 메일은 기존 발송 흐름을 통해 Mailpit으로 전달되며 Mailpit UI에서 수신 결과와 내용을 확인한다.

local의 `MailHealthIndicator`는 비활성화되어 있다. Mailpit이 실행 중이 아니어도 애플리케이션 Context와 core health는 SMTP 상태에 영향받지 않는다. 이때 회원가입 메일 요청은 성공으로 처리되지 않고 기존 `EMAIL_DELIVERY_FAILED` 계약으로 실패한다.

## Health 경로

| 경로 | 용도 |
|---|---|
| `/actuator/health/liveness` | Spring 수명 상태만 확인한다. 프로세스 재시작 판단에 사용한다. |
| `/actuator/health/readiness` | Spring 준비 상태와 DB를 확인한다. 트래픽 수신 판단에 사용한다. |
| `/actuator/health` | 활성 contributor 전체를 집계하는 진단 경로다. 배포 probe로 사용하지 않는다. |
| `/actuator/health/mail` | dev/prod에서 SMTP만 확인하는 internal Bearer 보호 경로다. 배포 probe로 사용하지 않는다. |

개별 liveness/readiness/mail 응답은 `status`만 공개한다. root health는 Spring Boot가 사용 가능한 group 이름을 함께 표시할 수 있지만 contributor, SMTP 위치, 예외 상세는 공개하지 않는다.

`/actuator/health/mail`은 `mate.internal-api.token-required`가 false여도 자동 인증하지 않는다. 비어 있지 않은 `MATE_BACKEND_INGESTION_TOKEN` 설정과 정확히 일치하는 Bearer token이 항상 필요하다. 이 강화 규칙은 mail health 정확 경로에만 적용되며, local/dev에서 token이 비어 있을 때 `/internal/**`와 `/api/v1/admin/**`를 자동 인증하는 기존 선택 동작은 유지된다.

Backend 배포 설정은 이 저장소에 없으므로 실제 runtime 설정의 process liveness URL을 `/actuator/health/liveness`, traffic/startup health URL을 `/actuator/health/readiness`로 지정해야 한다. runtime이 단일 health URL만 지원하면 readiness를 사용한다.

## 외부 SMTP 확인

Mailpit 대신 실제 SMTP 서버를 확인할 때는 다음 값을 모두 명시적으로 설정한다.

```text
MAIL_HOST
MAIL_PORT
MAIL_USERNAME
MAIL_PASSWORD
MAIL_SMTP_AUTH
MAIL_STARTTLS_ENABLE
```

자격증명은 설정 파일이나 runbook에 기록하지 않는다.
