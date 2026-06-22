---
name: design-first-gate
description: 새로운 도메인, 기능, 또는 API를 구현해달라는 요청이 들어올 때 설계 우선 프로세스를 강제한다. 'feat', '구현', '만들어', '추가해', '개발해', '새로운' 같은 구현 요청 시 사용하라.
---

# 설계 우선 게이트 (Design-First Gate)

## Use this skill when
- 새로운 Entity, Service, Controller를 만들어야 할 때
- 새로운 API 엔드포인트를 추가할 때
- 새로운 도메인(패키지)을 생성할 때
- DB 테이블 추가/변경이 필요한 기능을 구현할 때
- 유저가 "구현해", "만들어", "추가해", "개발해" 등의 표현을 사용할 때

## Do not use this skill when
- 기존 코드의 버그를 수정할 때 (fix)
- 기존 코드를 리팩토링할 때 (refactor)
- 테스트 코드만 추가할 때
- 설정 파일이나 문서만 수정할 때
- 유저가 이미 설계안을 승인한 후 구현 중일 때

## Instructions

### Step 0: 헌법 규칙 리마인드 (필수)
설계 시작 전에 반드시 `scripts/refresh-rules.sh`를 실행하여 헌법 핵심 규칙을 다시 읽는다. 설계안이 헌법을 위반하지 않도록 한다.

### Plan-Validate-Execute 프로세스

**Step 1: 설계안 작성**
유저의 요구사항을 분석하고 아래 형식의 설계안을 작성한다:

```markdown
# [기능명] 설계안

## 1. 클래스 다이어그램
[Entity, Service, Controller, DTO의 관계를 mermaid 또는 텍스트로]

## 2. 핵심 코드 스니펫
[Entity 필드, DTO Record, Service 메서드 시그니처 — 실제 코드로 보여줌]

## 3. 데이터 스키마
[Flyway 마이그레이션 DDL 코드]

## 4. API 엔드포인트
[HTTP Method + URI + Request/Response DTO]

## 5. 예외/엣지 케이스
[필요한 ErrorCode 목록 + 처리 전략]

## 6. 테스트 계획
[각 계층별 테스트 항목]
```

**Step 2: 승인 요청**
- 설계안을 유저에게 보여준다
- "이 설계안으로 진행해도 될까요?" 라고 명시적으로 물어본다
- **"Go", "좋아", "승인", "진행해" 등의 명시적 사인이 올 때까지 코드를 절대 작성하지 않는다**

**Step 3: 구현**
- 승인을 받으면 `tasks/implement.md`를 생성하고 구현을 시작한다
- 구현은 파일 개수가 아니라 논리적 도메인/기능 slice 기준으로 작게 진행한다
- 파일 수정 전에는 slice 목표, 수정/생성 파일, 각 파일의 필요성, 구현 방식, 대안, 리스크, 검증 방법을 먼저 보고하고 유저 피드백을 받는다
- 좋은 패키지 구조나 도메인 모델을 파일 수 제한에 맞추려고 비틀지 않는다
- 변경 범위가 커지면 "다음 논리 slice 진행할까?" 확인을 받는다

**Step 4: 검증**
- 구현 완료 후 `./gradlew test`를 실행한다
- 모든 테스트 통과 확인 후 `walkthrough.md`를 작성한다

## Gotchas
- 유저가 "간단한 거니까 바로 해" 라고 해도, 새 Entity/테이블이 필요하면 이 프로세스를 따른다
- 설계안의 코드 스니펫은 완전한 구현이 아니라 시그니처와 구조만 보여준다
- 도메인 패키지 안에는 반드시 7개 하위 패키지만 존재한다: controller, service, repository, entity, dto, exception, event
