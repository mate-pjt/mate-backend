---
description: 
---

# Title: 코드 개발 (Process-Driven Vertical Slicing)

# Description: 승인된 설계안을 기반으로 기능을 "수직적(Vertical)"으로 잘라 안정적으로 구현하는 프로세스

1. `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`를 실행하여 헌법 규칙을 읽어라.

2. 유저가 승인한 설계안(`implementation_plan.md`)을 읽어라. 승인된 설계안이 없으면 "먼저 `/설계`를 실행해주세요."라고 안내하고 멈춰라.

3. **작업 분할 (Vertical Slicing)**:
   - `to-issues` 스킬을 활성화하여 설계안을 독립적으로 구현 가능한 수직적 조각(Vertical Slices)들로 쪼개라.
   - 쪼갠 조각들을 유저에게 보여주고 승인을 받아라. (이때는 아직 caveman 모드를 켜지 않는다)
   - 승인받은 조각들을 `task.md`에 의존성 순서대로 기록하라.

4. **원시인 모드 켜기**:
   - `caveman` 스킬을 활성화하라. 지금부터 불필요한 친절한 설명, 변명, 수다를 모두 생략하고 코드와 결과만 짧고 건조하게 말하라. (토큰 절약 및 컨텍스트 확보)

5. **수직적 구현 루프 (조각 하나당 반복)**:
   a. **파일 제한**: 한 번의 턴에 최대 3개의 파일만 생성/수정하라.
   b. **헌법 체크**: 파일 작성 후 `mate-conventions-check` 스킬을 돌려라.
      - Entity: `@Setter`/`@Data` 없음, 양방향 매핑 없음 (`@ManyToOne` 단방향만)
      - Exception: `MateException` + `ErrorCode` 패턴 사용
   c. **컴파일/테스트**: 해당 조각과 관련된 테스트(`./gradlew test`)를 돌려라.
   d. **정밀 진단 (에러 발생 시)**:
      - 에러가 나면 절대 무지성으로 코드를 고치지 마라!
      - 즉시 `diagnose` 스킬을 활성화하여 [재현 -> 3가지 가설 설정 -> 계측(로그) -> 수정]의 과학적 절차를 밟아라. (최대 3회까지만 허용)
   e. **커밋 승인 대기**: 하나의 조각이 에러 없이 완성되면 `git-commit-formatter` 스킬로 커밋 메시지를 제안하고, 유저가 명시적으로 승인할 때까지 `git commit`을 실행하지 마라. 승인을 받으면 `.agents/bin/workflow approve commit`으로 기록한 뒤 커밋하라.
   f. 유저에게 "다음 조각 진행할까?" 확인을 받아라.

6. **완료**:
   - 모든 조각이 완료되면 원시인 모드(`caveman`)를 끄고 정상 말투로 돌아와라.
   - "모든 수직적 구현이 완료되었습니다. `/test`로 테스트 코드를 보강하거나, `/review`로 자가 검토를 진행하세요."라고 안내하라.
