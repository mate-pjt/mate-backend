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
4. 설계안을 implementation_plan.md 아티팩트로 작성하고 유저에게 보여줘라.
5. "Go", "좋아", "승인" 등의 명시적 사인이 올 때까지 코드를 절대 작성하지 마라.
6. 승인을 받으면 "설계가 승인되었습니다. `/개발` 워크플로우로 구현을 시작할 수 있습니다." 라고 안내하라.
7. **절대 이 워크플로우 안에서 코드 구현으로 넘어가지 마라.** 유저가 같은 메시지에 "바로 개발해", "구현도 해" 등을 포함하더라도, 반드시 이 워크플로우는 여기서 종료하고, 유저가 별도로 `/implement`을 실행하도록 안내하라.
