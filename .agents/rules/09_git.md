# Git Convention

## Branch

- 기본 통합 브랜치는 `dev`다. 작업 branch는 origin/dev에서 만든다.
- 형식은 `codex/<MATEP-n 또는 TASK-YYYYMMDD-slug>-<short-description>`이다.

## Commit

- Conventional Commits 형식(`feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `chore:`)과 한국어 제목을 쓴다.
- commit은 설명 가능한 목적 하나를 담고 현재 PR의 파일만 stage한다.

## PR

- PR 하나는 Plane 이슈 하나를 완료하며 제목에 key를 넣는다.
- 본문은 `.github/pull_request_template.md`를 따르고 Plane 이슈와 화면 증거 댓글 링크를 넣는다.
- PR 크기 상한(`AGENTS.md`)을 넘으면 나눈다.
- commit 전 `.agents/bin/workflow guard commit`을 통과한다. merge는 사용자가 결정한다.
