---
description: 
---

# Title: 테스트 생성 (QA & Vertical Slicing)

# Description: 구현된 코드에 대해 QA 관점에서 엣지 케이스를 분석하고 계층별로 테스트를 작성하는 프로세스

1. `.agents/skills/mate-conventions-check/scripts/refresh-rules.sh`를 실행하여 헌법 규칙을 읽어라. (테스트 관련 Gotchas 및 제약사항 숙지)

2. **Upstream context preflight (필수)**:
   - 테스트 계획을 세우기 전에 아래 문서를 반드시 읽어라.
     - Linear issue/project track
     - `../mate-docs/llms.md`
     - `implementation_plan.md`
     - `tasks/implement.md`의 track metadata와 `Handoff Summary`
     - `tasks/test.md`
   - `tasks/implement.md` 전체를 먼저 읽지 마라. `Handoff Summary`가 없거나 실제 `git diff --name-only`와 충돌하거나 테스트 범위를 정하기에 부족할 때만 해당 slice의 detail 섹션을 열어라.
   - 사용자가 Linear issue를 직접 지정하지 않았다면 `현재 브랜치 MAT key` -> `current-focus + repo:mate-backend` -> `git diff와 같은 active_track의 repo:mate-backend issue` 순서로 테스트 대상 후보를 식별하라.
   - 후보 issue는 테스트 범위의 출발점일 뿐이다. 실제 테스트 시나리오는 production 코드, 기존 테스트, git diff를 독립적으로 분석해서 정하라.
   - 후보가 여러 개면 어떤 변경 파일이 어떤 issue와 연결되는지 보고하고, 테스트 매트릭스 전에 대상 issue 확인을 받아라.
   - Linear issue에서 테스트가 필요한 slice를 확인하되, 테스트 시나리오는 반드시 실제 production 코드와 git diff를 직접 분석해서 도출하라.
   - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Start Gate를 확인하라.
   - Linear issue, `tasks/implement.md`, `tasks/test.md`, 실제 git diff가 서로 다른 진행 상태를 말하면 테스트 매트릭스 전에 context mismatch로 보고하라.
   - 작업 시작 시 Linear issue가 `phase:test`인지 확인하고, 맞다면 `In Progress + phase:test`로 맞춘다. 맞지 않으면 먼저 context mismatch를 보고한다.
   - `tasks/implement.md`에서 `Status: Done`, `Implemented`, 또는 방금 완료된 slice를 찾고, 해당 slice의 `Changed files`, `Behavior changed`, `Acceptance criteria result`, `Validation run`은 범위 확인과 문맥 정합성 검사용으로만 사용하라.
   - 구현자가 남긴 완료 기록을 테스트 설계의 정답으로 간주하지 마라.
   - `git status`와 `git diff --name-only`로 실제 변경 파일을 확인하고, 구현 작업표의 `Changed files`와 불일치하면 먼저 불일치 내용을 유저에게 보고하라.
   - 변경된 production 코드, 기존 테스트, 도메인 규칙, 실패 가능성을 독립적으로 분석해서 테스트 매트릭스를 작성하라.
   - 구현 완료 기록이 없거나 불충분하면 테스트를 추측해서 작성하지 말고, 필요한 보완 정보를 먼저 요청하라.
   - 테스트 매트릭스에는 어떤 implementation slice를 검증하는지 명시하라.
   - `implementation_plan.md`의 `active_track`, `tasks/implement.md`의 `track`, `tasks/test.md`의 `track`을 비교하라.
   - plan과 implement track이 다르면 구현 완료 기록이 준비되지 않은 것이므로 중단하라.
   - test track만 다르고 이전 test track이 커밋·검증 완료됐다면 `tasks/test.md`만 현재 track의 빈 작업표로 교체한 뒤 매트릭스를 작성하라.
   - 새 `tasks/test.md`를 만들 때 최상단에 `Handoff Summary` 섹션을 포함하라.
   - 이전 test track에 미완료 테스트가 있거나 uncommitted 변경이 있으면 삭제하지 말고 blocker를 보고하라.
   - 같은 track이면 완료된 테스트 slice도 유지하여 해당 큰 작업 범위의 회귀 맥락으로 사용하라.
   - archive 파일은 만들지 않는다.

3. **테스트 계획 수립 (QA 모드)**:
   - 프로덕션 코드를 분석한 후, `unit-testing-test-generate` 스킬을 활용하여 유저에게 **테스트 매트릭스(테스트할 시나리오 목록)**를 먼저 제안하라.
   - 테스트 매트릭스는 항상 상세하게 작성하라. 최소한 기능/도메인, 레이어(Entity/Repository/Service/Controller/Scheduler/Client 등), 테스트 타입(단위/통합), 기존 테스트 존재 여부, 테스트가 필요한 이유, 검증 시나리오, 예상 테스트 파일을 포함하라.
   - 테스트는 항상 단위 테스트와 통합 테스트를 분리해서 계획하라. 단, 해당 레이어가 아직 존재하지 않거나 테스트 대상이 아니면 그 이유를 명시하라.
   - 각 레이어별로 기존 테스트가 있는지 검색하고, 있으면 보강/재사용 여부를 설명하고, 없으면 새로 만들어야 하는 이유를 설명하라.
   - 뻔한 Happy Path 외에도 예외, 경계값, null/empty, 중복 요청, DB 제약, enum/JSON 변환, 시간 처리, validation, authorization/security, 외부 의존성 실패 등 의미 있는 엣지 케이스를 충분히 많이 도출하라.
   - 테스트 수는 부족한 것보다 많은 편을 우선하되, 같은 동작을 이름만 바꿔 반복하는 테스트는 피하고 실제 회귀를 잡을 수 있는 시나리오를 우선하라.
   - 기능 카테고리마다 **production 코드 → 코드 역할 설명 → 1단 기능 검증 매트릭스 → 2단 테스트 실행 매트릭스** 순서를 반드시 사용하라.
   - 각 기능 카테고리에는 테스트 대상 production 코드의 핵심 분기 또는 정책을 **5~15줄 이내**로 먼저 인용하라. 파일 전체를 붙이지 말고 검증 대상 코드만 보여주며, 가능하면 파일과 시작 line을 함께 표시하라.
   - production 코드 바로 아래에 다음 내용을 순서대로 설명하라.
     1. 이 코드가 어떤 기능을 수행하는지 또는 어떤 상황을 처리하는지
     2. 기존 테스트가 현재 어디까지 검증하는지
     3. 아직 검증되지 않았거나 부정확한 부분이 무엇인지
   - 정보 과밀을 피하기 위해 테스트 정보를 아래 두 매트릭스로 나눠라.
     1. **1단 기능 검증 매트릭스**: 코드에 어떤 기능이 있고, 왜 테스트해야 하며, 현재 무엇이 부족한지 설명하는 표
     2. **2단 테스트 실행 매트릭스**: 해당 기능을 어떤 상황과 검증 포인트로 테스트할지 설명하는 표
   - 1단 기능 검증 매트릭스는 최소한 아래 열을 포함하라.

     ```text
     기능 카테고리 | 코드가 하는 일 | 기능 테스트가 필요한 이유 | 기존 검증 | 부족한 부분 | 위험도
     ```

   - 2단 테스트 실행 매트릭스는 최소한 아래 열을 포함하라.

     ```text
     기능 카테고리 | 테스트 이름과 설명 | 상태 | 유형 | 테스트 시나리오 | 이 테스트가 필요한 이유 | 실패 시 의미
     ```

   - 2단 매트릭스의 모든 행에 1단의 **기능 카테고리 전체 이름**을 반복해서 적어라. 축약 ID로 상위 기능을 추측하게 만들지 마라.
   - `테스트 이름과 설명`에는 입력 상황과 기대 동작이 드러나는 명확한 이름을 먼저 적고, 그 아래에 실제 비즈니스 상황과 검증 목적을 한두 문장으로 설명하라. 이름을 다른 말로 반복하는 설명은 금지한다.
   - `상태`에는 `기존 유지`, `기존 보강`, `신규` 중 하나를, `유형`에는 `단위`, `통합`, `회귀` 중 하나를 적어라.
   - `테스트 시나리오`는 하나의 셀 안에서 **사전 조건 → 실행 → 검증** 순서로 작성하라. `Given/When/Then`을 별도 열로 나누지 마라.
   - 시나리오를 짧게 만들기 위해 주어, 객체, 필드명을 생략하지 마라. `false→true`, `id 동일`, `row 1개`처럼 대상이 없는 표현은 금지하고, `첫 번째 응답의 duplicate=false`, `두 응답의 id가 동일`, `해당 requestKey의 DB row가 1개`처럼 정확히 적어라.
   - 가능하면 각 시나리오를 `tasks/implement.md` acceptance criterion과 연결하고, production 변경 필요 여부, flaky 위험, 후속 slice로 미룬 항목도 표시하라.
   - 상세 매트릭스 뒤에는 기존 테스트 재사용 목록, 이번 범위의 제외/후속 테스트, 논리 slice와 범위 제한 검증 명령을 제공하라.
   - 아래의 **카테고리별 전체 2단 예시 형식**을 기준으로 작성하라.

     **카테고리: requestKey 멱등 처리**

     **검증 대상 production 코드 (`NaraSourcePayloadIngestionService.kt:30`)**

     ```kotlin
     repository.findByRequestKey(request.requestKey)?.let { existing ->
         return existing.toResponse(duplicate = true)
     }

     val saved = repository.saveAndFlush(payload)
     return saved.toResponse(duplicate = false)
     ```

     이 코드는 기존 `requestKey`가 있으면 저장을 생략하고, 없으면 새 payload를 저장하는 멱등 처리다.

     현재 단위 테스트는 기존 row의 duplicate 응답을 확인하지만 `saveAndFlush` 미호출을 직접 검증하지 않는다. 실제 PostgreSQL에서 row가 하나만 유지되는지도 아직 검증하지 않는다.

     **1단: 기능 검증 매트릭스**

     | 기능 카테고리 | 코드가 하는 일 | 기능 테스트가 필요한 이유 | 기존 검증 | 부족한 부분 | 위험도 |
     |---|---|---|---|---|---:|
     | requestKey 기반 중복 저장 방지 | 동일한 requestKey의 payload가 있으면 INSERT하지 않고 기존 payload 정보를 `duplicate=true`로 반환한다. 없으면 새 row를 저장한다. | 동일한 Airflow 수집 요청이 여러 번 전달돼도 원본 payload는 한 번만 저장되어야 한다. | Mock으로 기존 payload 조회와 duplicate 응답을 검증한다. | `saveAndFlush` 미호출, 실제 DB row 개수, 최초 JSON 불변성을 검증하지 않는다. | P0 |

     **2단: 테스트 실행 매트릭스**

     | 기능 카테고리 | 테스트 이름과 설명 | 상태 | 유형 | 테스트 시나리오 | 이 테스트가 필요한 이유 | 실패 시 의미 |
     |---|---|---|---|---|---|---|
     | requestKey 기반 중복 저장 방지 | **DB에 동일한 requestKey의 payload가 있으면 INSERT하지 않는다**<br>Airflow가 이미 저장된 요청을 다시 보내면 기존 payload의 식별자와 처리 상태를 반환하고 저장 로직을 실행하지 않는지 검증한다. | 기존 보강 | 단위 | **사전 조건:** repository가 요청과 동일한 requestKey의 Entity(`id=10`, `status=RECEIVED`)를 반환한다.<br>**실행:** `service.ingest(request)`를 한 번 호출한다.<br>**검증:** 응답의 `id=10`, `duplicate=true`, `status=RECEIVED`이고 transaction과 `saveAndFlush`는 호출되지 않는다. | 중복 요청을 감지한 뒤에도 INSERT를 실행하면 DB 제약 예외나 불필요한 write가 발생할 수 있다. | 동일한 원본 payload가 여러 row로 저장되거나 중복 요청이 오류로 처리될 수 있다. |
     | requestKey 기반 중복 저장 방지 | **동일한 requestKey의 요청을 두 번 호출해도 DB row는 한 개만 존재한다**<br>실제 PostgreSQL에서 첫 요청만 저장되고 두 번째 요청은 이미 저장된 payload를 반환하는지 검증한다. | 신규 | 통합 | **사전 조건:** `bid_notice_source_payloads` 테이블에 대상 requestKey의 row가 없다.<br>**실행:** 동일한 Request DTO로 `service.ingest(request)`를 두 번 호출한다.<br>**검증:** 첫 번째 응답의 `duplicate=false`, 두 번째 응답의 `duplicate=true`이고 두 응답의 `id`는 동일하며 해당 requestKey의 DB row는 한 개다. | Mock만으로는 실제 transaction, JPA 조회, DB unique constraint의 결합을 증명할 수 없다. | 단위 테스트는 통과하지만 운영 DB에는 중복 row가 생길 수 있다. |

     **기존 테스트 재사용**

     | 테스트 파일 | 재사용 범위 |
     |---|---|
     | `NaraSourcePayloadIngestionServiceTest.kt` | 기존 row 반환 및 신규 저장 단위 테스트 보강 |
     | `BidNoticeSourcePayloadRepositoryTest.kt` | requestKey unique constraint 재검증 |

     **제외 및 후속 테스트**

     | 제외 항목 | 제외 이유 | 후속 slice |
     |---|---|---|
     | HTTP 상태 코드 | Controller가 아직 없음 | B4 Controller 테스트 |
     | 실제 다중 스레드 경합 | 타이밍 의존으로 flaky 위험 | 충돌 단위 테스트 + DB unique 통합 테스트로 대체 |

     **논리 slice 및 검증 명령**

     | Slice | 범위 | 검증 명령 |
     |---|---|---|
     | T1 | 멱등 정상 흐름 단위 테스트 | `./gradlew test --tests '*NaraSourcePayloadIngestionServiceTest'` |
     | T2 | 실제 DB 멱등성 통합 테스트 | `./gradlew test --tests '*NaraSourcePayloadIngestionServiceIntegrationTest'` |

   - 유저에게 "이 시나리오대로 테스트를 작성할까요? 누락된 엣지 케이스가 있나요?"라고 묻고 승인을 받아라.

4. **작업 분할 (Logical Vertical Slicing)**:
   - `agile-task-slicer` 스킬을 활성화하여 승인된 `implementation_plan.md`의 테스트 매트릭스를 `tasks/test.md`로 변환하라.
   - 단일 테스트 메서드 단위로 너무 잘게 쪼개지 말고, "5xx 에러 검증", "4xx 에러 검증" 등 **관련된 시나리오들을 하나의 논리적 그룹(Slice)으로 묶어라.** (단, 계층이나 클래스가 다르면 반드시 분리할 것)
   - 승인된 매트릭스의 단위/통합 테스트 구분과 레이어 구분을 `tasks/test.md` slice에도 보존하라.

5. **원시인 모드 켜기**:
   - `caveman` 스킬을 활성화하여 수다를 떨지 않고 건조하게 코드만 작성하라.

6. **논리적 그룹 단위 작성 루프 (조각 하나당 반복)**:
   - `spring-test-implementer` 스킬을 활성화하여 `tasks/test.md`의 현재 `[/]` 항목(논리적 시나리오 그룹)에 대한 테스트 코드를 작성하라.
   - 테스트를 작성하자마자 즉시 `./gradlew test --tests *ClassName*`을 실행하여 그룹 내 테스트들을 검증하라.
   - 실패 시 즉시 `diagnose` 스킬을 활성화하여 [재현 -> 가설 설정 -> 계측 -> 수정]을 진행하라 (최대 3회).
   - 성공 시 Wiki Update Check를 수행하라.
     - Linear issue의 Test 상태 또는 코멘트를 갱신해야 하는지 확인하라.
     - 테스트가 완료되면 Linear issue를 `In Progress + phase:review`로 넘긴다. Linear 도구를 사용할 수 없으면 최종 응답에 필요한 상태 업데이트를 명시한다.
     - `../mate-docs/docs/architecture/agent-eval-checks.md`의 Finish Gate를 확인하라.
     - 반복될 테스트 전략, flaky 회피 원칙, repo 간 계약 검증 방식이 생겼다면 `../mate-docs/docs/lessons` 또는 architecture 문서에 남겨라.
   - 단순 테스트 실행 로그는 기록하지 마라.
   - 테스트 조각 완료 시 `tasks/test.md` 최상단의 `Handoff Summary`를 최신 상태로 갱신하라. summary에는 `Track`, `Test scope`, `Tests added/changed`, `Validation`, `Failures/blocked`, `Remaining gaps`, `Next phase`만 짧게 남긴다.
   - 성공 시 유저에게 결과를 보고한 뒤 다음 그룹으로 진행할지 물어라.

7. **완료**:
   - 모든 테스트 조각이 완료되면 `caveman` 모드를 끄고 정상 말투로 돌아와라.
   - 전체 테스트(`./gradlew test`)가 통과했음을 알리고, "테스트 작성이 완료되었습니다. `/review`로 코드 리뷰를 진행하거나 `/inspect`로 최종 점검을 하세요."라고 안내하라.
