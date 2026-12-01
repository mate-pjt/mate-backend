---
description: 리뷰, 화면 증거, commit·push·PR
---

# Deliver

## 1. 리뷰

구현 설명이 아니라 실제 diff를 읽고 아래를 확인한다. 가능하면 구현 맥락이 없는 별도 리뷰어(서브에이전트)에게 맡긴다.

- 정확성: 요구사항, 경계값, 동시성·트랜잭션, 오류 처리
- 구조: 계층·포트 경계, 책임 분리, 기존 규칙(`.agents/rules/`)
- API: URI, DTO, 페이지네이션, 오류 계약, 하위 호환
- 보안: 권한, 입력 검증, 개인정보·비밀값
- 테스트: 실제 위험을 검증하는지, mock이 현실적인지

P0/P1 finding은 고치고 관련 테스트를 다시 실행한다. 반영·거절과 근거는 PR 본문에 남긴다.

## 2. 로컬 검사

```bash
.agents/bin/gradle-safe ktlintCheck test --tests "<변경·추가한 테스트 클래스>" --tests "*ArchitectureTest"
```

전체 `clean build jacocoTestCoverageVerification`은 로컬에서 실행하지 않는다. PR CI가 수행한다.

## 3. 화면 증거

1. 변경된 백엔드를 증빙용 서버(테스트 코드의 합성 로그인, 격리 PostgreSQL, 시드 데이터)로 띄운다.
2. `mate-web-reference`의 해당 화면을 그 서버에 연결해 plan의 시나리오를 실행하고 캡처하거나 녹화한다. 화면이 없으면 web-reference에 최소 화면이나 연결을 별도 branch로 추가한다.
3. 캡처를 Plane 이슈에 첨부하고, 이슈 댓글에 시나리오, 기대 → 실제 결과, 근거(요청·응답 요약, 관련 테스트 결과)를 남긴다.
4. `build/reports/pr-evidence/<key>.json` manifest를 쓴다.

```json
{
  "issue": "<key>", "head": "<git HEAD>", "subject_sha256": "<pr-evidence.py subject_digest>",
  "mode": "ui", "environment": "...", "captured_at": "<ISO-8601>", "scenario": "...", "limitations": "...",
  "artifacts": [{"path": "<로컬 절대경로>", "sha256": "...", "url": "<Plane 첨부 HTTPS 링크>"}]
}
```

화면으로 보여 줄 수 없으면 `mode: unavailable`, `unavailable_reason`, `environment`, `limitations`, `alternative_validation`(command, result, log_path, sha256)을 쓴다. 증거는 commit 직전 상태로 만들고, commit 뒤 코드가 바뀌면 다시 만든다.

## 4. commit·push·PR

1. `.agents/bin/workflow guard commit`을 실행한다. PR 크기 상한과 증거 manifest를 검사한다.
2. 변경 파일만 stage하고 Conventional Commit(한국어)으로 commit한다.
3. push하고 `.github/pull_request_template.md`로 PR(base `dev`)을 만든다. 본문에 Plane 이슈·증거 댓글 링크, 테스트 결과, 리뷰 처리, 남은 위험을 넣는다.
4. PR CI가 실패하면 원인을 고쳐 같은 PR에 push한다. merge는 사용자가 결정한다.
