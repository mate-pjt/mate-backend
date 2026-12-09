# bug-fix: Mate backend 체크리스트

pstack bug-fix 플레이북의 단계 사이에 아래를 끼워 넣는다. 1~3번은 고치는 코드를 쓰기 전에 끝낸다.

1. 재현: 실패하는 테스트, 실제 HTTP 호출, `mate-web-reference` 화면 중 버그가 보이는 곳에서 직접 재현한다. Gradle은 `.agents/bin/gradle-safe`.
2. 고치는 설계: 원인을 확인한 뒤 수정 방식과 바뀌는 계층을 정한다. 함수 경계를 넘으면 `architect`로 모양을 정한다. 코드 규칙은 `.agents/rules/`, 테스트는 `.agents/skills/spring-test-implementer`.
3. PR 나누기: 2번 설계에서 고치는 범위가 두 계층 이상이거나 제품 코드가 약 700줄을 넘을 것 같으면 `.agents/bin/workflow multi-phase-plan`으로 PR 목록을 먼저 쓰고, 고치기 전에 `.agents/bin/workflow bug-fix`를 다시 연다. 결과는 Plane 이슈 댓글과 plan의 `split:`에 남긴다. 한 PR이면 `split: single (예상 N줄)`.
   - 상한(테스트 제외 1,000줄)을 넘길 수밖에 없으면 사용자에게 묻고 승인 링크를 `size_exception_approved_by:`에 적는다.
4. API 계약이 바뀌면 같은 PR에서 `swagger-readonly/app.json`(관리자 API는 `admin.json`)을 고친다.
5. commit 순서: 실패하는 테스트가 먼저, 고친 코드가 그 위에 온다.
6. 검증: 처음 재현한 곳에서 다시 확인한다. 변경·추가한 테스트 클래스 + `ArchitectureTest` + `ktlintCheck`. 화면 증거는 `.agents/docs/evidence.md`, 바뀐 API는 Swagger 화면도 캡처한다.
7. commit 전 `.agents/skills/mate-conventions-check`로 점검하고 `.agents/bin/workflow guard commit`을 통과한다. 통과하면 출력되는 PR 체크리스트를 따른다.
