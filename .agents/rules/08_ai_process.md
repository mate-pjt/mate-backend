# AI Process

## 작업 단위

- Plane 이슈(또는 task key) 하나는 repository 하나, branch 하나, PR 하나다.
- PR은 단독 merge, test, review, revert 가능한 최소 단위이며 `AGENTS.md`의 PR 크기 상한을 지킨다.
- 단계는 plan → build → deliver이며 각 문서는 `.agents/workflows/`에 있다.

## 단계 책임

- Plan: 이미 있는 기능인지, 요청이 코드와 맞는지 확인하고 범위·계약·PR 분할·증거 시나리오를 정한다.
- Build: plan대로 작게 구현하고 관련 테스트를 통과시킨다.
- Deliver: 실제 diff 리뷰, 변경 범위 로컬 검사, 화면 증거, commit·push·PR을 한다.
- PR CI는 전체 검증, 사용자는 최종 diff 확인과 merge를 담당한다.

## 복구

- 실패는 재현, 가설, 최소 계측, 수정, 재검증 순서로 처리한다.
- Backend Gradle/Testcontainers 실행은 `.agents/bin/gradle-safe`의 공통 잠금을 쓴다.
- Admin·Frontend 연동용 Backend 서버는 `.agents/bin/dev-server`로 띄운다.

## 실행 경계

- 현재 repository/worktree와 Plane 이슈 범위 안에서 작업한다.
- 범위 밖 사용자 변경을 되돌리거나 삭제하거나 일괄 포맷하지 않는다.
- 비밀값과 private payload를 읽거나 출력하거나 저장소 기록에 남기지 않는다.
- merge, 배포, 실제 데이터 변경과 보안 설정 변경은 사용자 승인을 받는다.
