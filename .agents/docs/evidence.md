# 화면 증거

백엔드 PR도 사용자가 눈으로 확인할 증거를 남긴다. pstack의 Prove It Works를 Mate에서 지키는 방법이다.

## 흐름

1. **증빙 서버.** 변경된 백엔드를 테스트 코드의 증빙용 서버로 띄운다. 합성 로그인(고정 토큰 → 합성 계정), 격리 PostgreSQL, 시나리오 시드 데이터를 쓴다. 실제 계정·토큰·운영 데이터는 쓰지 않는다.
2. **화면.** `mate-web-reference`의 해당 화면을 증빙 서버에 연결하고 plan의 시나리오를 실행한다. 캡처(PNG) 또는 녹화(MP4·WebM)한다. 화면이 없으면 web-reference에 최소 연결을 그 저장소의 별도 branch·PR로 추가한다.
3. **업로드.** `.agents/bin/evidence-upload <key> <파일...>`로 공유 Drive 폴더에 올린다. 출력되는 `경로, sha256, 링크`를 manifest와 댓글에 쓴다. 폴더는 링크가 있는 누구나 볼 수 있으므로 합성 데이터 화면만 올린다.
4. **설명.** 해당 Plane 이슈에 댓글로 남긴다. 시나리오, 기대 → 실제 결과, 근거(요청·응답 요약, 관련 테스트 결과), Drive 링크. Plane에는 파일을 첨부하지 않고 링크만 둔다.
5. **manifest.** `build/reports/pr-evidence/<key>.json`을 쓴다. commit 직전 상태로 만들고, commit 뒤 코드가 바뀌면 다시 만든다. `.agents/bin/workflow guard commit`이 검사한다.
6. **PR.** 본문 `## Evidence`에 Plane 댓글 링크와 Drive 링크를 넣는다.

증빙 서버와 캡처 스크립트는 별도 PR로 추가한다. 그 전이거나 화면으로 보여 줄 수 없는 변경이면 `mode: unavailable`로 사유와 대체 검증을 남기고 PR 본문에 화면 미검증을 밝힌다. 하네스·문서 변경은 `unavailable`이 기본이다.

## manifest

```json
{
  "issue": "<key>", "head": "<git HEAD>", "subject_sha256": "<.agents/bin/pr-evidence.py의 subject_digest>",
  "mode": "ui", "environment": "...", "captured_at": "<ISO-8601>", "scenario": "...", "limitations": "...",
  "artifacts": [{"path": "<로컬 절대경로>", "sha256": "...", "url": "<Drive 링크>"}]
}
```

`unavailable`이면 `artifacts` 대신 `unavailable_reason`과 `alternative_validation`(command, result, log_path, sha256)을 쓴다.
