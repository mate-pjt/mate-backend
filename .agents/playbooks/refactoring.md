# refactoring: Mate backend 체크리스트

pstack refactoring 플레이북의 단계 사이에 아래를 끼워 넣는다.

1. PR 나누기 먼저: refactor 상한은 제품 코드 400줄(테스트 제외)이다. 예상이 이를 넘으면 시작할 때 `.agents/bin/workflow multi-phase-plan`으로 나누고, 옮기기 전에 `.agents/bin/workflow refactoring`을 다시 연다. 결과는 plan의 `split:`에 남긴다.
2. 동작 고정: 구조를 옮기기 전에 지금 동작을 붙잡는 테스트를 먼저 둔다. Gradle은 `.agents/bin/gradle-safe`.
3. 계층 의존 방향은 `ArchitectureTest`로 확인한다. 얼려 둔 위반 목록을 늘리지 않는다(늘려야 하면 사용자 확인).
4. 검증: 고정한 테스트 + `ArchitectureTest` + `ktlintCheck`.
5. 화면 증거: 동작이 같아야 하므로 보통 `mode: unavailable`이다. 대체 검증으로 같은 동작임을 보이는 테스트 결과를 남긴다(`.agents/docs/evidence.md`).
6. commit 전 `.agents/skills/mate-conventions-check`로 점검하고 `.agents/bin/workflow guard commit`을 통과한다.
