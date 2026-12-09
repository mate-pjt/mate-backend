# 화면 증거

백엔드 PR도 사용자가 눈으로 확인할 증거를 남긴다. pstack의 Prove It Works를 Mate에서 지키는 방법이다.

## 흐름

1. **시드와 시나리오.** 시나리오에 필요한 합성 데이터를 SQL로 만든다(예: `build/reports/evidence/<key>/seed.sql`). 계정 이메일은 `@example.invalid`처럼 실제가 아닌 값을 쓴다.
2. **증빙 서버.** (도구는 증빙 서버 PR에서 추가) `.agents/bin/evidence-server start <seed.sql> [port=18080] [origin=http://localhost:3000]`. 테스트 코드의 `EvidenceServerTest`가 실제 HTTP·서비스·jOOQ·격리 PostgreSQL로 뜨고, 인증만 합성이다(`Bearer evidence-<accountId>`). 서버가 떠 있는 동안 Gradle 잠금을 잡으므로 캡처가 끝나면 바로 `stop`한다.
3. **임시 프론트.** `mate-web-reference`에서 `NEXT_PUBLIC_MATE_API_BASE_URL=http://127.0.0.1:18080 pnpm exec next dev --port 3000`. 화면이 없으면 web-reference에 최소 연결을 그 저장소의 별도 branch·PR로 추가한다. `mate-frontend`는 쓰지 않는다.
4. **캡처.** (도구는 증빙 서버 PR에서 추가) `.agents/bin/evidence-capture <scenario.json>`. 로그인은 refresh 응답만 합성 세션으로 바꾸고, 나머지 API는 증빙 서버가 실제로 처리한다. PNG, WebM 녹화, API 요청·응답 기록(`requests.json`)이 나온다.

```json
{
  "baseUrl": "http://localhost:3000", "outDir": "out", "video": true, "videoName": "flow.webm",
  "session": { "accountId": 42, "companyContext": { "companyId": 7, "role": "OWNER" } },
  "steps": [
    { "goto": "/alarms" }, { "waitFor": "text=증빙 알림 1" }, { "screenshot": "01-list.png" },
    { "click": "text=편집" }, { "fill": "input[name=q]", "value": "..." }, { "press": "Enter" }, { "wait": 500 }
  ]
}
```

5. **확인.** 캡처를 직접 열어 시나리오대로 보이는지, `requests.json`에 기대한 요청과 상태 코드가 있는지 본다.
6. **업로드.** `.agents/bin/evidence-upload <key> <파일...>`. 출력되는 `경로, sha256, 링크`를 manifest와 댓글에 쓴다. 폴더는 링크가 있는 누구나 볼 수 있으므로 합성 데이터 화면만 올린다.
7. **설명.** 해당 Plane 이슈에 댓글로 시나리오, 기대 → 실제 결과, 근거(요청·응답 요약, 관련 테스트), Drive 링크를 남긴다. 파일은 첨부하지 않는다.
8. **manifest.** `build/reports/pr-evidence/<key>.json`을 commit 직전 상태로 만든다. `.agents/bin/workflow guard commit`이 검사한다.
9. **PR.** 본문 `## 화면 증거`에 Plane 댓글 링크와 Drive 링크를 넣는다.

화면으로 보여 줄 수 없는 변경이면 `mode: unavailable`로 사유와 대체 검증을 남기고 PR 본문에 화면 미검증을 밝힌다. 하네스·문서 변경은 `unavailable`이 기본이다.

## API 문서 화면

API를 바꾼 PR은 바뀐 API마다 이 PR 코드의 Swagger 문서 화면을 캡처해 증거로 남긴다. 테스트 서버 Swagger는 dev merge·배포 뒤에야 바뀌므로 보조로만 쓴다.

1. 이 PR worktree root에서 `AppReferenceController.render`와 같은 치환으로 페이지를 만든다. 사용자 API는 `app`, 관리자 API는 `admin`을 넘긴다.

```bash
key=MATEP-123  # 이 PR의 작업 key로 바꾼다
python3 - "build/reports/evidence/${key}/swagger-app.html" app <<'EOF'
import sys
from pathlib import Path
out, kind = sys.argv[1], sys.argv[2]
d = Path("mate-api/src/main/resources/swagger-readonly")
guides = (d / "screen-guides.json").read_text() if kind == "app" else "null"
html = (d / "reader.html").read_text().replace("@@GUIDES@@", guides.replace("<", "\\u003c")).replace("@@SPEC@@", (d / f"{kind}.json").read_text().replace("<", "\\u003c"))
Path(out).parent.mkdir(parents=True, exist_ok=True); Path(out).write_text(html)
EOF
```

2. `#api/<소문자 method>/<encodeURIComponent(경로)>`로 열어 캡처한다.

```bash
google-chrome --headless=new --no-sandbox --window-size=1280,1800 \
  --screenshot="build/reports/evidence/${key}/swagger-correction-rounds.png" \
  "file://$PWD/build/reports/evidence/${key}/swagger-app.html#api/get/%2Fapi%2Fv1%2Fbid-notices%2F%7BbidNoticeId%7D%2Fcorrection-rounds"
```

3. PNG를 직접 열어 API 제목과 method·경로가 맞는지 본다.
4. `.agents/bin/evidence-upload <key> <png>`로 올리고, 링크를 PR `## 화면 증거`와 manifest `artifacts`에 넣는다.
5. 보조 링크: `https://api-test.mate-bid.com/swagger-ui/index.html#api/...`(관리자 API는 `/api/v1/admin/swagger/index.html#api/...`).

## 도구 준비 (mate-dev에 한 번)

- `rclone`(`~/.local/bin`)과 Drive remote `mate-evidence:`(scope `drive.file`).
- `playwright-core`: `npm install --prefix ~/.local/share/mate-evidence-tools playwright-core`. 브라우저는 설치된 `/usr/bin/google-chrome`을 쓴다(`MATE_EVIDENCE_CHROME`로 변경).
- `mate-web-reference` 의존성: `pnpm install --frozen-lockfile`.
- Gradle 잠금 경로: `MATE_BACKEND_GRADLE_LOCK_DIR=/tmp/mate-backend-gradle-testcontainers.lock`(`~/.profile`).

## manifest

```json
{
  "issue": "<key>", "head": "<git HEAD>", "subject_sha256": "<.agents/bin/pr-evidence.py의 subject_digest>",
  "mode": "ui", "environment": "...", "captured_at": "<ISO-8601>", "scenario": "...", "limitations": "...",
  "artifacts": [{"path": "<로컬 절대경로>", "sha256": "...", "url": "<Drive 링크>"}]
}
```

`unavailable`이면 `artifacts` 대신 `unavailable_reason`과 `alternative_validation`(command, result, log_path, sha256)을 쓴다.
