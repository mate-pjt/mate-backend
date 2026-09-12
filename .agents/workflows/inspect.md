---
description: Risk-based pre-PR backend QC and PR preparation
---

# 품질 검사와 PR 준비

1. `.agents/bin/refresh-rules`와 `.agents/bin/workflow check`를 실행한다.
2. 실제 Linear child의 `goal`, `done_when`, `non_goals`, `allowed_files`, `risk_checks`, `validation_commands`와 approved plan, test matrix, review finding 처리표를 확인하고 `In Progress`를 유지한다.
3. `git diff --name-only`의 실제 변경 경로를 Linear `allowed_files`와 대조한다. 범위 밖 파일이 있으면 `scope_violation`으로 실패시키고, 없으면 `scope_violation: 0`을 기록한다.
4. 최종 diff로 Wiki Update Check를 한 번 수행한다.
   - `../mate-docs/llms.md` → `../mate-docs/docs/engineering/documentation.md` → 관련 기존 문서 1~2개 순서로 읽고, 전체 문서를 순회하지 않는다.
   - 중앙 가이드의 판정식과 세 가지 증명 질문을 적용하며 기본 판정은 `NOT_REQUIRED`다.
   - 가이드의 `UPDATE_REQUIRED` 또는 `NOT_REQUIRED` 근거 형식으로 결과를 남긴다. 현재 상태·담당자·issue·PR·일회성 검증 기록은 장기 문서에 넣지 않는다.
5. Linear `validation_commands`, 실제 변경 경로, risk checks에 맞는 final QC를 한 번 실행하고 `test_pass`를 기록한다.

제품 코드가 포함된 slice:

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

하네스 전용 slice:

```bash
bash .agents/bin/workflow-self-test
bash -n .agents/bin/workflow .agents/bin/workflow-self-test
```

6. final QC가 통과하고 Wiki Update Check가 `UPDATE_REQUIRED`이면 장기 문서를 바로 갱신한다.
   - `../mate-docs/llms.md`에서 질문에 맞는 기존 문서 하나를 고르고, 기존 문서로 설명할 수 없을 때만 새 문서를 만든다.
   - 편집 직전 `.agents/bin/workflow guard edit <mate-docs-path...>`를 실행한다. 장기 문서 경로는 `../mate-docs/llms.md`와 `../mate-docs/docs/**`이며, 로컬 결과물은 아래 현재 이슈 ELI5 HTML만 별도로 허용한다.
   - 별도 문서 Linear issue를 만들지 않고 현재 child issue를 추적 근거로 사용한다.
   - Backend PR에 문서를 섞지 않고 `mate-docs` 저장소의 별도 commit과 PR로 전달한다.
   - `mate-docs`에 다른 작업의 미완료 변경이 있으면 덮어쓰지 않고 충돌을 보고한 뒤 문서 갱신만 보류한다.
7. 실패는 `diagnose`와 `error-recovery` 절차로 원인과 환경 경합을 분류하고 해결 후보와 현재 gate 상태를 보고한다.
8. 통과하면 공통 PR template으로 문제, PR slice, 결정, 위험, finding 처리, validation evidence, rollback, Linear links와 Wiki Update Check 결과를 준비한다.
9. 최종 QC가 끝난 실제 diff를 `.agents/skills/eli5/SKILL.md`로 설명하는 `ELI5 HTML`을 항상 생성한다.
   - 결과물은 원격 의존성이 없는 단일 HTML이며 `build/reports/eli5/<linear-issue>.html`에 둔다.
   - 편집 직전 `.agents/bin/workflow guard edit build/reports/eli5/<linear-issue>.html`을 실행한다. 현재 plan의 정확한 `MAT-숫자` 이슈 파일만 허용하며 다른 이슈·제품 경로·경로 우회·symlink는 허용하지 않는다. HTML은 로컬 검토 결과물로 제품 commit에 넣지 않는다.
   - 사용자가 겪는 상황과 눈에 보이는 결과를 먼저 말하고, 입력이 어떤 판단을 거쳐 어떤 결과가 되는지 정상 흐름을 짧게 연결한다.
   - 사용자 결과가 달라지는 중요한 거절·재시도·rollback만 한 갈래로 보여준다. 실제 diff와 검증 근거에 없는 동작이나 고민을 만들지 않는다.
   - 비밀값, token, private payload와 실제 개인정보·회사정보는 넣지 않는다.
   - 제목, 핵심 흐름, HTML 구조를 확인한 뒤 최종 보고에 절대경로의 클릭 가능한 링크를 제공한다.
10. PR 본문과 별도로 사용자에게 최종 diff 기준의 `개발자 인수 요약`을 제공한다. ELI5 HTML은 쉬운 입문 설명이고, 개발자 인수 요약은 아래의 정확한 코드·도메인 근거를 보존하므로 서로 대체하지 않는다.
   - `핵심 비즈니스·도메인 규칙`: 기능 결과를 한 줄로 먼저 말하고, 중요한 판단과 불변식 2~4개를 도메인 의미부터 설명한다. 정확한 code identifier는 뒤에 함께 쓴다. 해당 규칙이 없는 harness·infrastructure 변경은 핵심 운영 계약으로 대체한다.
   - `실제 동작 흐름`: 정상 경로를 4~7단계로 연결한다. 각 단계는 실제로 받은 도메인 값·상태, 그 값으로 수행한 판단·결합·변환, 다음 단계에 넘긴 결과를 설명한다. `Controller → Service → DTO` 같은 계층 이름만 나열하지 않으며, 이해에 필요한 중요한 실패·재시도 경로만 한 갈래 덧붙인다.
   - `꼭 볼 코드`: 변경 규모에 따라 실행 흐름 순서대로 1~5개의 `path:line`을 고른다. 각 링크 뒤에 해당 코드가 받는 값, 핵심 조건·분기·계산·중복 제거·정렬·상태 전이, 보존하는 불변식 또는 만드는 결과를 1~3문장으로 설명한다. 각 위치가 어떤 질문에 답하는지 설명하되, 파일 역할이나 "어떤 질문에 답하는지"만 적고 끝내지 않는다. 비즈니스 정책과 상태 전이를 우선하며, 계약의 핵심이 아닌 기계적 DTO·mapper는 제외한다.
   - 코드 식별자와 `canonical`, `relation`, `projector`, `facts` 같은 내부 용어는 설명의 주어로만 사용하지 않는다. 필요하면 실제 도메인 뜻을 먼저 풀어 쓰고 정확한 identifier를 뒤에 덧붙인다.
   - `검증 결과와 남은 위험`: 핵심 규칙이 어떤 test·review evidence로 확인됐는지 연결하고, 아직 보장하지 못한 실제 제약만 남긴다.
   - 승인 계약, 최종 diff, test evidence, review finding 처리 결과에 추적 가능한 내용만 사용한다.
   - 기본 분량은 5분 안에 읽을 수 있는 한 화면으로 제한하고, 전체 파일 목록·테스트 로그·workflow 진행 기록은 넣지 않는다.
11. `git-commit-formatter`로 실제 diff에 맞는 Conventional Commit 메시지를 만들고 PR 제목과 함께 사용자에게 commit·push·PR 승인을 요청한다.
12. 승인 label로 `.agents/bin/workflow approve commit <label>`과 `guard commit <label>`을 실행한 뒤 선택된 파일만 stage하고 commit·push·PR을 수행한다.
13. PR 생성 시 Linear를 `In Review`로 바꾼다.
14. Clean CI와 사용자 final diff 확인 완료 시 `Ready to Merge`, merge 확인 시 `Done`으로 바꾼다.
