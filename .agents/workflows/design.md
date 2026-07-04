---
description: 
---

# Title: 기능 설계

# Description: 새로운 기능/도메인 구현 전 설계안을 작성하고 승인을 받는 프로세스

1. `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`를 실행하여 헌법 규칙을 읽어라.
2. 유저의 요구사항에 대해 `grill-me` 스킬을 활성화하여 유저를 인터뷰하라.
   - 한 번에 하나씩 질문하라.
   - 예외 처리, 데이터 구조, API 엔드포인트 등 설계의 모든 분기를 점검하라.
   - 질문과 함께 AI의 추천안을 제시하라.
   - 유저와 완전히 합의될 때까지 이 인터뷰를 계속하라.
3. 인터뷰가 끝나면, `backend-architect`와 `api-design-principles` 스킬의 원칙을 적용하여 아래 형식의 전문적인 설계안을 작성하라:
   - 클래스 다이어그램 (Entity, Service, Controller, DTO 관계)
   - 핵심 코드 스니펫 (Entity 필드, DTO Record, Service 메서드 시그니처)
   - 데이터 스키마 (Flyway DDL)
   - API 엔드포인트 (RESTful 원칙 준수, HTTP Method + URI + Request/Response)
   - 예외/엣지 케이스 (ErrorCode 목록, Resilience 패턴 적용 여부)
   - 테스트 계획
4. 설계안의 작업 범위를 식별하는 짧고 안정적인 `active_track` 값을 정하라.
   - 기존 기능의 후속 설계라면 기존 `active_track`을 유지한다.
   - 독립된 새 기능/목표라면 새 `active_track`을 사용한다.
   - design workflow는 task 문서를 지우지 않는다. 새 track의 task 문서 초기화는 각 downstream workflow가 시작할 때 자기 문서에 대해서만 수행한다.
5. 설계안을 `active_track` 메타데이터와 함께 implementation_plan.md 아티팩트로 작성하고 유저에게 보여줘라.
6. "Go", "좋아", "승인" 등의 명시적 사인이 올 때까지 코드를 절대 작성하지 마라.
7. 승인을 받으면 Wiki Update Check를 수행하라.
   - 새 track이면 Linear issue/project 생성 또는 갱신이 필요한지 판단하라.
   - 새 track이 현재 진행 작업이면 Linear issue에 설계 문서, repo, 예상 slice를 연결하라.
   - cross-repo/장기 작업 등 반복 맥락 조회 비용이 큰 경우에만 `tasks/context/MAT-xx.md` Issue Context Pack 생성을 제안하라. 일반 단일 issue에서는 만들지 않는다.
   - 새 track 또는 다음 집중 작업이 확정되면 `current-focus` 라벨을 parent issue와 즉시 실행할 child issue에만 붙이고, 이전 focus에서는 제거할지 유저에게 제안하라.
   - parent issue는 큰 capability를 표현하고, child issue는 한 repo의 implement/test/review/inspect가 실제로 집을 수 있는 작업 단위로 유지하라.
   - repo가 둘 이상 필요한 작업은 parent issue 아래에 repo별 child issue로 나누고 blocking 관계를 명시하라.
   - `llms.md`에는 현재 작업판을 만들지 말고, 장기 지식 문서 링크만 추가하라.
   - 장기 설계 결정이면 `../mate-docs/docs/decisions` 또는 관련 domain/architecture 문서를 갱신하라.
   - 같은 혼동이 반복될 수 있는 내용이면 `../mate-docs/docs/lessons`에 남겨라.
   - 단순 설계 진행 로그는 남기지 마라.
8. 승인을 받으면 "설계가 승인되었습니다. `/개발` 워크플로우로 구현을 시작할 수 있습니다." 라고 안내하라.
9. **절대 이 워크플로우 안에서 코드 구현으로 넘어가지 마라.** 유저가 같은 메시지에 "바로 개발해", "구현도 해" 등을 포함하더라도, 반드시 이 워크플로우는 여기서 종료하고, 유저가 별도로 `/implement`을 실행하도록 안내하라.
