# feature: Mate backend 체크리스트

pstack feature 플레이북의 단계 사이에 아래를 끼워 넣는다. 1·2번은 코드를 쓰기 전에 끝낸다.

1. 추적과 설계: 이미 있는 기능인지, 요청이 코드와 맞는지 먼저 본다. 바뀌는 계층(migration, domain, service, adapter, API·Swagger, 화면)을 적고 `architect`로 모양 두 개를 비교해 하나를 고른다. API가 있으면 `.agents/skills/api-design-principles/SKILL.md`로 요청·응답·오류를 먼저 정한다.
2. PR 나누기: 예상 제품 코드 추가 줄이 약 700줄을 넘거나 두 계층 이상에 걸치면 `.agents/bin/workflow multi-phase-plan`으로 PR 목록을 먼저 쓰고, 구현 전에 `.agents/bin/workflow feature`를 다시 연다(guard는 코드 플레이북에서만 돈다). 결과는 Plane 이슈 댓글과 plan의 `split:`에 남긴다. 한 PR이면 `split: single (예상 N줄)`.
   - 나누는 단위는 계층이 아니라 사용자에게 보이는 단위(엔드포인트·유스케이스 하나와 그 테스트)다.
   - 승인된 이슈 안의 나누기는 사용자 답을 기다리지 않는다.
   - 상한(테스트 제외 1,000줄)을 넘길 수밖에 없으면 이유를 사용자에게 묻고, 승인 링크를 `size_exception_approved_by:`에 적는다. 승인이 없으면 guard가 commit을 막는다.
3. 구현: 서브에이전트 kickoff 첫 줄은 `Read <poteto-mode 폴더>/worker.md before anything else.`이다. Gradle은 `.agents/bin/gradle-safe`. 테스트는 `.agents/skills/spring-test-implementer`, 코드 규칙은 `.agents/rules/`.
4. API를 바꿨으면 같은 PR에서 `mate-api/src/main/resources/swagger-readonly/app.json`(관리자 API는 `admin.json`)을 고친다.
5. 검증: 변경·추가한 테스트 클래스 + `ArchitectureTest` + `ktlintCheck`. 화면 증거는 `.agents/docs/evidence.md`를 따른다.
   - 사용자 화면이 바뀌면 `mate-web-reference`에 같은 key로 별도 branch·PR을 내고, 이 branch로 띄운 로컬 Backend에 붙여 처음부터 끝까지 확인한다. Drive에 올리고 Plane에 댓글을 단다.
   - 바뀐 API마다 Swagger 화면을 캡처한다(evidence.md "API 문서 화면").
   - 인증·권한·개인 데이터가 걸리면 `.agents/skills/security-auditor`로 점검한다.
6. commit 전 `.agents/skills/mate-conventions-check`로 점검하고 `.agents/bin/workflow guard commit`을 통과한다. 통과하면 출력되는 PR 체크리스트를 따른다.
