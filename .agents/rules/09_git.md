# Git Convention

## Branch

- 기본 통합 브랜치는 `main`이다.
- 작업 브랜치는 Linear child key를 포함한다.
- 기본 형식은 `<type>/<MAT-123>-<short-description>`이다.

## Commit

- Conventional Commits 형식을 사용한다: `feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `chore:`.
- Commit은 설명 가능한 목적 하나를 담고 현재 PR slice의 파일만 stage한다.

## PR

- 하나의 PR은 하나의 Linear child issue를 완료한다.
- PR 제목은 child key를 포함한다.
- 본문은 공통 template으로 결정, 위험, finding 처리, validation evidence, rollback을 기록한다.
- 완료 child는 `Fixes MAT-xx`, 관련 parent는 `Refs MAT-yy`로 연결한다.
- Inspect focused QC와 사용자 승인을 거쳐 commit, push, PR을 수행한다.
- PR 생성은 `In Review`, CI와 사용자 final check 완료는 `Ready to Merge`, merge 확인은 `Done`에 대응한다.
