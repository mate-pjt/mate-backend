---
status: approved
readiness: ready
active_track: MAT-197-merge-admin-membership-guard
linear_issue: MAT-197
repository: mate-backend
parent_issue: none
phase: approved
---

# MAT-197 합치기 검토 중 관리자 계산과 최종화 보호

[Linear 실행 계약](https://linear.app/mate-pjt/issue/MAT-197/backend-합치기-검토-중-관리자-계산과-최종화-보호)이 goal, done_when, non_goals, allowed_files, risk_checks, validation_commands, dependency의 유일한 범위 원천이다. 이 계획은 그 계약의 구현 순서와 책임을 구체화한다. 해당 필드를 별도의 독립된 범위 원천으로 복제하지 않는다.

- 계약 확인 시각: 2026-09-05T13:25:55.137Z
- 기준 commit: fb248ae1e52e7ea81ff048df4eee38ed8261c196 (origin/main fetch 후 확인)
- branch: codex/MAT-197-merge-admin-membership-guard
- worktree: /Users/sanghoon/Desktop/shoon/project/mate/mate-backend-mat197
- 업무 규칙과 관리자 계산 수정·최종화 검증 방향은 사용자가 확인했다. 사용자가 이 실행 계획을 승인했고 총괄의 피드백 아래 구현·테스트·리뷰를 서브에이전트로 진행하도록 위임했다.
- MAT-176의 별도 진행 때문에 worktree를 분리했다. 기본 mate-backend checkout과 그 계획은 수정하지 않는다.

## 사용자에게 달라지는 결과

회사 이어받기를 선택해도 기존 구성원은 개별 승인 후 소속이 반영되어야 인증 회사에 들어온다. 검토 대상 A가 예전에 관리자였다는 이유만으로 인증 회사의 유일한 관리자 B가 권한을 내려놓거나 탈퇴할 수 없어야 한다.

구성원별 APPROVED/REJECTED 저장은 검토 결정이며, 현재 흐름은 마지막 최종화에서 소속을 반영한다. 미반영 A는 관리자 수에서 제외한다. 반영 뒤 A가 실제 전체 leaf를 가지면 포함하고, VIEWER/AGENT 또는 거절자는 포함하지 않는다.

이어받기 선택과 기존 회사 ID 사용을 유지한다. 자동 삭제 정책, 구성원별 결정의 즉시 가입 전환, 대표자 승인 정책, 전체 팀 목록·계정 소속 표시 재설계는 이 계획으로 변경하지 않는다. 상세 제외 범위는 Linear를 따른다.

## 현재 경계와 설계

### 1. 현재 관리자 수의 의미

CompanyMembershipTransactionPort.countActiveAdmins(companyId)의 계약은 해당 회사에서 승인되어 반영된 ACTIVE 소속 중 현재 모든 회사 leaf를 가진 관리자 수다. 이 의미와 조회 결과를 변경 정책/화면 모두 공유한다. 보유 leaf 판정은 기존 registry와 policy를 재사용한다.

CompanyMembershipPersistenceAdapter는 기존 company ID + ACTIVE + 전체 permission 개수 조건에 NOT EXISTS 조건을 추가한다.

- IN_PLACE_MEMBER_REVIEW이며 REVIEW_PENDING인 case만 대상으로 한다.
- 해당 case의 기존 구성원 decision snapshot에 source_membership_id가 일치하는 membership만 제외한다.
- PENDING, REJECTED, APPROVED 결정 모두 최종화 전에는 미반영이다. APPROVED 문자열만으로 바로 포함하지 않는다.
- 시작자와 snapshot에 없는 정상 가입자까지 제외하지 않는다.
- CROSS_COMPANY 원본 회사의 관리자, 완료된 과거 case의 현재 승인 소속을 잘못 제외하지 않는다.
- 기존 case/source-membership key와 company lookup을 사용하고 관리자별 추가 조회를 만들지 않는다.

이 query는 일반 mutation의 기존 회사 잠금 안에서 호출된다. 해당 수정은 CompanyMembershipMutationService의 사전·사후 검사와 CompanyTeamMemberQueryService의 canSelfDemote/canLeave 계산에 함께 전달된다. 두 service에 따로 다른 관리자 기준을 만들지 않는다.

### 2. 최종화의 원자적 보장

기존 Controller → ReviewUseCase → CompanyMergeCommandPersistenceAdapter의 실제 Spring transaction → CompanyMergeFinalizeWriter 흐름을 유지한다.

1. 회사 ID 순 잠금, case 잠금, actor 권한, 완료 재요청, status/revision 검사.
2. 검토 결정과 실제 source 소속을 잠그고 기존 대표자 승인·draft 유효성 검사.
3. 승인자의 직급·권한 반영 및 거절 소속 종료. CROSS_COMPANY의 기존 부수 변경 수행.
4. case를 FINALIZED로 저장.
5. **commit 전 같은 transaction에서 살아남는 인증 회사의 countActiveAdmins를 확인한다.**
6. 0명이면 MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)을 던진다. 정상 return 직전의 마지막 불변식 검사이며, 최종화 전체가 rollback된다.
7. 1명 이상이면 기존 Success(caseId, revision + 1)를 반환한다.

4 → 5 순서가 필요한 이유: 미반영 구성원 제외 조건은 진행 중 case에 적용되므로, 승인 소속과 case 반영 뒤에 세어야 새로 승인된 ADMIN을 실제 구성원으로 포함할 수 있다. transaction 밖에서 FINALIZED가 보였다가 되돌아가는 단계는 만들지 않는다. 오류를 일반 실패 outcome으로 반환하면 write transaction이 commit될 수 있으므로 RuntimeException을 유지한다.

완료된 case 재요청의 기존 조기 반환·권한 검사는 보존한다. 기존 잘못된 데이터의 자동 복구나 소급 판정은 하지 않는다. 종료되는 CROSS_COMPANY source에는 관리자 유지 조건을 강제하지 않는다.

### 3. 화면의 가능 여부와 API

공개 URI, request/response DTO 모양을 유지한다. 변경되는 응답 의미는 다음과 같다.

| 경계 | 계약 |
| --- | --- |
| 기존 자기 권한 축소·탈퇴 API | 미반영 기존 ADMIN을 제외한 결과가 마지막 관리자라면 기존 409/CM006 |
| POST /api/v1/companies/{companyId}/merge-cases/{caseId}/finalization | 실제 결과가 관리자 0명이면 409/CM006, 전체 rollback |
| 팀 목록·상세의 canSelfDemote/canLeave | 수정된 공용 관리자 수 사용 |
| 합치기 상세의 canFinalize | 기존 조건과 적용 예정 관리자 최소 1명 조건을 모두 충족할 때 true |

CompanyMergeReviewerFactsReadModel에 confirmedActiveAdminCount: Int를 내부 필드로 추가하는 안이다. CompanyMergeQueryPersistenceAdapter는 countActiveAdmins를 통해 확정 관리자 수를 얻어 application에 넘긴다. application은 REVIEW_PENDING의 APPROVED decision에서 preset + extraPermissions를 합친 실제 권한을 기존 domain policy로 판정한다.

적용 예정 관리자 수 = 검토 대상 밖의 확정된 관리자 수 + 승인 시 적용될 전체 leaf 소유자 수.

기존 A의 보유 권한이나 ADMIN preset 문자열만 보지 않는다. 승인 예정 VIEWER + 나머지 모든 leaf도 실제 ADMIN 집합으로 판단한다. 완료 case의 canFinalize는 false이므로 이미 반영된 승인을 다시 더해 처리하지 않는다.

canFinalize는 화면 안내이며 동시 변경을 확정하지 못한다. 실제 저장 결과는 2절의 잠금·transaction 검사로 보장한다. DB snapshot isolation이나 새 lock을 도입하지 않는다.

## 책임 배치와 계약 문서화

| 위치 | 변경 책임 |
| --- | --- |
| CompanyMembershipPort.kt | 관리자 수의 소속 반영 의미와 호출 계약 KDoc |
| CompanyMembershipPersistenceAdapter.kt | snapshot/case 범위 제외 SQL |
| CompanyMergeUseCases.kt | 최종화의 관리자 유지 실패·원자성에 대한 공개 use case 계약 |
| CompanyMergePersistencePort.kt | 최종화 port 실패 계약, 내부 확정 관리자 read model 필드 의미 |
| CompanyMergeFinalizeWriter.kt | case 반영 후 관리자 검사와 RuntimeException |
| CompanyMergeQueryPersistenceAdapter.kt | 확정 관리자 사실 조회 |
| CompanyMergeServices.kt | 실제 적용 권한에 기반한 canFinalize 결합 |

실제 허용 파일 목록은 Linear를 따른다. jOOQ 타입은 adapter 밖으로 전달하지 않는다. 회사 leaf 판정 자체를 SQL과 service에 새로 중복 정의하지 않는다. 변경 함수와 필드는 .agents/rules/10_code_comments.md에 따라 소유 interface의 관찰 계약과 adapter의 기술 수단을 구분해 문서화한다.

## 구현 단계

각 단계는 implement workflow에서 전체 전략 및 단계별 상세 전략 승인 후 수행한다. 이 목록 자체가 coding-step 승인을 대신하지 않는다.

1. **현재 관리자 계산과 초기 차단**
   - 실제 case/소속 fixture에서 미반영 PENDING/APPROVED/REJECTED 제외를 재현하고 count query를 수정한다.
   - 공개 selfDemote/leave use case에서 B 차단, 상태/version/권한 불변 및 팀 화면 capability를 검증한다.
   - 정상 회사와 CROSS_COMPANY source, snapshot 밖 승인 구성원, 완료 후 ADMIN 포함을 검증한다.
2. **최종화 후 보장과 전체 rollback**
   - 실제 ReviewUseCase로 결정 저장·최종화를 호출하는 integration test를 작성한다.
   - case 저장 후 관리자 수 검사를 추가하고 CM006/409 오류 경계를 확인한다.
   - 정상 ADMIN 승인/VIEWER 승인/거절, 이미 낮아진 시작자 + 기존 유효 승인안, source 종료, stale revision, 완료 replay를 검증한다.
   - 실패 전후 실제 DB 상태를 비교해 신규 직급·권한·membership version·applied_membership_id·case revision/완료 시각 및 부수 변경 전체를 확인한다.
3. **최종화 가능 여부와 동시성**
   - 내부 read model과 canFinalize를 보완하고 직접 생성 fixture의 기존 service tests도 명시적으로 갱신한다.
   - 자기 권한 축소 ↔ 최종화의 두 순서와 실제 병행 요청을 공개 use case로 실행한다. 작업들이 모두 끝난 뒤 별도 조회로 관리자 수와 commit 결과를 검증한다.
   - 회사 잠금 대기/순서를 latch 등 결정적 동기화로 확인한다. 임의 sleep이나 mocked count로 동시성 보장을 주장하지 않는다.
4. **인계**
   - 변경된 production 함수의 주석 계약, 범위·요구사항별 implementation self-audit을 수행한다.
   - 독립 test/review에 Linear, 이 계획, 실제 diff와 필요한 문서만 제공한다.
   - inspect에서 전체 QC, 장기 문서 영향 판정, 최종 diff 설명과 PR 승인을 진행한다.

## 검증과 운영 영향

실행할 정확한 명령과 완료 기준은 Linear의 validation_commands/done_when/risk_checks를 따른다. focused tests는 구현 단계별로 한 번씩 필요한 경계에 맞춰 실행하고, full clean build + coverage는 inspect에서 수행한다.

모든 Backend Gradle 실행은 이 worktree root의 .agents/bin/gradle-safe를 사용한다. 공통 lock이 사용 중이면 기다린다. 다른 task의 Gradle/container/server를 종료하지 않는다.

초기 상태 fixture 작성에는 안전한 테스트 SQL을 쓸 수 있지만 문제 행동은 실제 Spring public use case와 실제 transaction을 거쳐야 한다. rollback 검증용 상태를 정상 운영 시나리오에서 재현했다고 오인하지 않도록, 합법적인 행동의 회귀와 이미 잘못된 상태에 대한 방어 검증을 구분한다.

보안 설계: 미반영 구성원을 근거로 마지막 관리자가 사라지는 것을 막는다. 검토자 권한·대표자 동의 범위는 확대하지 않는다. 새 외부 입력, secret, 로그, 외부 API 호출, migration을 추가하지 않는다. 기존 CM006의 안전한 메시지를 사용한다.

이 PR은 Backend 단독으로 merge/test/review/revert 가능하다. DB 구조 변경이 없으므로 rollback은 Backend commit revert로 가능하나, revert는 이 결함 보호를 제거한다. 기존 잘못된 회사 상태를 자동으로 복구하거나 사용자를 ADMIN으로 승격하지 않는다.

장기 문서 영향 후보: 인증 회사 관리자 수에서 미반영 검토 대상을 제외하는 의미를 permissions.md 및 merge-and-dispute.md에서 확인한다. 실제 문서 갱신은 inspect의 Wiki Update Check 후 진행한다.

## 설계 승인 시점의 확인 결과

- origin/main 최신 fetch 및 관련 code path 재확인 완료.
- 새로운 MAT-197 worktree의 design workflow 시작·규칙 refresh 완료.
- 사용자 확인 규칙과 실행 계약 초안을 Linear에 정리함.
- 제품 코드 변경 없음. 테스트·Gradle 실행 없음.
- 계획 승인: status=approved, readiness=ready. 사용자가 총괄에게 단계별 피드백과 진행을 위임했다. 각 실행 에이전트는 실제 단계 전략을 총괄에게 제시하고 승인된 label만 기록한다.
- 실행 순서: 구현 GPT-6 medium → 새 테스트 GPT-6 medium → 새 리뷰 GPT-6 xhigh → 총괄 직접 inspect. commit·push·PR은 inspect의 최종 결과를 제시한 뒤 별도 승인한다.
