# perf-issue: Mate backend 체크리스트

pstack perf-issue 플레이북의 단계 사이에 아래를 끼워 넣는다.

1. 기준값: 고치기 전에 trunk(`origin/dev`)에서 같은 방법으로 먼저 잰다.
2. Gradle은 `.agents/bin/gradle-safe`로만 돌린다. 측정 중에도 잠금·컨테이너를 손으로 끄지 않는다(`AGENTS.md`).
3. 전체 테스트 시간을 비교할 때는 `clean test`의 실제 경과 시간, Spring Context 시작 횟수, 동시에 뜬 test PostgreSQL 컨테이너 최대 수를 같이 적는다.
4. 고친 뒤 같은 방법으로 다시 재고, 숫자와 측정 파일 경로를 PR 본문 `## 확인한 방법`에 쓴다.
5. 상한은 fix(제품 코드 1,000줄, 테스트 제외)다. 넘을 것 같으면 `.agents/bin/workflow multi-phase-plan`으로 먼저 나누고 `.agents/bin/workflow perf-issue`를 다시 연다.
6. commit 전 `.agents/bin/workflow guard commit`을 통과한다.
