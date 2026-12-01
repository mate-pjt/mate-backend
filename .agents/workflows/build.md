---
description: plan대로 구현하고 변경 범위 테스트를 통과시킨다
---

# Build

1. `.agents/bin/workflow check`로 plan과 branch key가 맞는지 확인한다.
2. plan의 구현 순서대로 작게 나눠 편집한다. 기존 패턴과 `.agents/rules/`(계층, 도메인, API, 예외, 테스트, 주석)를 따른다.
3. 단계마다 관련 테스트를 `.agents/bin/gradle-safe ktlintCheck test --tests "<클래스>"`로 실행한다. 테스트는 단위 테스트가 기본이고, 실제 DB 동작이 핵심일 때만 통합 테스트를 쓴다.
4. 실패는 재현 → 원인 가설 → 최소 수정 → 재실행 순서로 처리한다. Gradle 잠금이 사용 중이면 기다린다.
5. 끝나면 plan의 완료 조건과 제외 범위를 실제 diff와 대조하고, 어긋나는 부분을 고친 뒤 deliver로 넘어간다.
