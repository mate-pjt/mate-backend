# Git Convention

## 브랜치

- 기본 통합 브랜치는 `main`이다.
- 작업 브랜치에는 가능하면 Linear child issue key를 포함한다.
- 기본 형식은 `<type>/<MAT-123>-<short-description>`이다.
- parent capability가 아니라 실제로 완료할 child issue key를 사용한다.

## 커밋

- Conventional Commits 형식을 사용한다: `feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `chore:`.
- 하나의 커밋에는 설명 가능한 하나의 목적을 담는다.
- 관련 없는 사용자 변경은 stage하지 않는다.

## PR

- 완료되는 child issue는 `Fixes MAT-xx`로 연결한다.
- 관련 parent issue는 `Refs MAT-yy`로 연결한다.
- commit, push, PR 생성은 inspect workflow의 사용자 승인과 commit guard를 통과한 뒤 수행한다.
- merge 여부와 parent issue Done 전환은 사용자가 확인한다.
