status: approved
readiness: ready
active_track: MAT-134-ai-server-extraction
linear_issue: MAT-134
repository: mate-backend
parent_issue: MAT-133

# MAT-134 내장 OCR 제거와 독립 AI 서버 연결 전환

## 목적

Backend 저장소가 Python OCR source와 Paddle image build를 소유하지 않게 하고, 독립 `mate-ai` FastAPI 서버를 기존 HTTP 계약으로 소비한다.

## 승인된 계약

- `mate-ocr/**` 전체를 Backend 저장소에서 제거한다. 동일 이력과 source는 private `mate-pjt/mate-ai`에 먼저 존재해야 한다.
- Backend의 OCR job, lease, retry, scheduler, HTTP client, failure category와 결과 영속화는 변경하지 않는다.
- Backend local OCR base URL `http://localhost:8100`과 internal token 계약을 유지한다.
- 사용자 upload와 local AI에 전달할 OCR 전용 presigned GET URL은 모두 host의 `http://localhost:9000`을 사용한다.
- local Mate AI는 host에서 로그인된 OpenAI Codex provider로 실행한다. 배포 시 AI base URL과 storage endpoint는 환경변수로 주입하고 Mate AI가 Paddle provider를 사용한다.
- Backend Compose는 PostgreSQL, MinIO, bucket bootstrap, Mailpit만 소유하고 OCR service와 model volume을 제거한다.
- Backend Gradle CI와 test는 Python, Paddle, AI image build 없이 독립적으로 수행된다.

## 책임 경계

```text
Backend durable OCR job
→ local host에서 접근 가능한 exact object version의 2분 GET URL 생성
→ localhost:8100의 Mate AI OCR endpoint 호출
→ 구조화된 성공/실패 수신
→ 기존 fencing·retry·결과 저장
```

Mate AI는 URL download, checksum, file inspection, OCR model execution과 구조화 결과 반환만 담당한다. DB, callback, S3 credential과 제품 workflow는 갖지 않는다.

## Coding steps

1. `mat134-step1-runtime-boundary`
   - Backend Compose에서 OCR image build/service/model volume을 제거한다.
   - local OCR presign endpoint를 host AI가 접근하는 `localhost:9000`으로 유지한다.
   - focused configuration test와 `docker compose config`로 public upload endpoint와 OCR endpoint 분리를 검증한다.
2. `mat134-step2-source-doc-cleanup`
   - `mate-ocr/**` source를 제거한다.
   - local runbook에 독립 `mate-ai` 선행 실행, MinIO, 8100 readiness와 실패 의미를 기록한다.
   - repository 전체 참조와 diff를 검산한다.

## Non-goals

- OCR HTTP URI, request/response, token, timeout, failure category 변경
- Backend OCR domain/application/persistence 변경
- 추천·문서 요약 기능 구현
- Mate Control 수정
- production deployment topology 결정

## Risk checks

- 기존 client와 AI endpoint wire contract가 그대로인가
- OCR presigned URL host가 local host AI allowlist와 정확히 일치하는가
- local 설정에 Docker 전용 `host.docker.internal` 주소가 남지 않는가
- Compose 제거 뒤 Backend test/CI가 AI build를 암묵적으로 요구하지 않는가
- 새 저장소에 존재하지 않는 파일을 먼저 삭제하지 않는가
- secret, presigned URL, OCR text가 diff·log에 추가되지 않는가

## Validation

Focused:

```bash
.agents/bin/gradle-safe test --tests '*PropertiesBindingTest'
docker compose config
git grep -n 'mate-ocr\|MATE_OCR_' -- . ':!mate-ocr/**'
git diff --check
```

Inspect:

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
```

local OpenAI Codex runtime과 배포용 Paddle image 검증은 `mate-ai` slice에서 소유한다. Backend inspect는 Python·Paddle·OpenAI 호출 없이 독립적으로 수행한다.
