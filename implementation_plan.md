---
status: approved
readiness: ready
active_track: MAT-227-finalized-source-cleanup
linear_issue: MAT-227
repository: mate-backend
parent_issue: MAT-207
---

# MAT-227 합치기 성공 후 원본 자료 정리와 과거 완료 건 소급 처리

## 범위 원천과 승인 상태

실행 범위 원천은 [Linear MAT-227](https://linear.app/mate-pjt/issue/MAT-227)의 goal, done_when, non_goals, allowed_files, risk_checks, validation_commands다. 이 문서는 그 계약을 구현으로 옮기는 방법이며 같은 필드를 별도 범위 원천으로 복제하지 않는다.

2026-09-10 사용자는 기존 구성원별 승인, 수동 자료 묶음 TRANSFER/SKIP, 문서 이전 없음이라는 구조 유지에 동의했다. 성공 후 원본 잔여 자료 정리, 성공 이력 보존, 정리만 재시도하는 원칙과 과거 FINALIZED 건 포함에도 동의했다. 구현 계획서 제시 후 사용자가 2026-09-10 “whgdk”(좋아)로 계획과 구현 시작에 동의했다. 승인된 범위의 상세 구현·검증은 총괄의 단계별 피드백과 내부 서브에이전트로 진행한다. 코드·운영 데이터 변경이나 삭제를 실행한 상태가 아니다.

최초 구현 기준은 main 18b57a20e298ceb3b9701ebdad411d2ffac43055였으며, 2026-09-13 사용자 승인으로 최신 origin/main 6616a104e8259848f40325d4de0293637f781baa를 fast-forward 통합했다. 현재 검증 기준은 6616a104e8259848f40325d4de0293637f781baa와 MAT-227 미커밋 변경이다. 완료된 MAT-201 checkout을 재사용해 codex/MAT-227-finalized-source-cleanup branch를 만들었다. 새 worktree나 사용자에게 보이는 별도 task는 만들지 않았다.

## 확인된 구조와 설계 결정

현재 CompanyMergeFinalizeWriter는 CROSS_COMPANY의 검토 대상 소속을 종료하고 승인자 소속과 허용된 수동 값을 인증 회사에 반영한 뒤 source.deleted_at과 FINALIZED를 저장한다. 원본 문서 purge와 잔여 자료 정리 job은 만들지 않는다.

기존 CompanyMergeCleanupStartAdapter와 CompanyMergeCleanupPersistenceAdapter는 삭제 확정 사건을 CLEANUP_PENDING → CLEANUP_COMPLETED로 처리한다. V95 제약은 FINALIZED와 cleanup 시각의 혼용을 금지한다. 이 경로를 성공 사건에 그대로 적용하지 않는다.

성공 후 정리는 별도 영속 job과 worker로 처리한다. 기존 삭제 worker가 새 작업을 잘못 claim하지 않으며 FINALIZED 상태·시각·처리자·적용 인원·revision을 변경하지 않는다. 문서 예약, 문서 저장소 purge, 소유 DB 데이터 삭제라는 하위 기능은 재사용한다. 기존 HTTP endpoint, 요청/응답 DTO, 권한 판단, 소속 반영 정책 변경은 없다.

## 데이터의 처리 의미

| 데이터 | 최종화에서 처리 | 성공 후 정리에서 처리 |
| --- | --- | --- |
| 승인된 구성원 | 인증 회사 새 소속과 승인한 권한·직급 반영 | target 소속·권한·직급 보존 |
| 원본 소속·직급·권한 | 기존 정책대로 소속 종료 | 이력 행 보존, LEFT/REMOVED 재작성 금지 |
| 수동 업종·시공능력·인증 현재값·희망 금액 | 기존 TRANSFER/SKIP 및 target 기존 값 우선 | 원본 잔여 값·관련 이력/근거만 기존 purger 목록으로 제거 |
| 원본 회사 상세값 | 원본 회사 사용 불가 | 대표자명·로고·주소·규모·설립연도·웹사이트·전화·지역·희망 금액 제거; 회사 식별 tombstone 유지 |
| 원본 문서 | 이전하지 않음 | 다른 회사 참조가 없는 원본 문서의 version·저장소 객체·기존 파생 자료를 기존 purge 경로로 제거 |
| 원본 회사 변경안·소속 신청·소속 변경 요청·초대 관련 데이터 | 기존 최종화 동작 유지 | CompanyMergeOwnedDataPurger가 이미 명시한 목록만 삭제 |
| Account, 합치기 결정·적용 연결, 이의제기·운영 판정 등 감사 기록 | 보존 | 보존 |
| 외부 수집 원문, 인증 회사 공식 정보·인증 문서 | 이전 계약 유지 | 이 작업의 삭제 대상에서 제외 |

문서 목록·작업 목록에 없는 테이블을 일괄 cascade 삭제하지 않는다. company row 자체를 DELETE하지 않는다. 사용자 입력 회사 자료의 수정 이력은 기존 purger 대상이고 합치기·이의제기 감사 이력과 구별한다. 문서 PURGED tombstone과 정리 job은 완료 증거로 남긴다.

## 책임과 의존 방향

이름은 구현 시 기존 convention에 맞추되 책임은 다음처럼 분리한다.

- domain/companymerge: FinalizedCompanyMergeCleanupPolicy가 삭제 가능 사건/원본 조건과 결과 코드를 판단한다. 기존 CompanyMergeCleanupRetryPolicy의 backoff를 재사용한다.
- application/port/input/companymerge: DiscoverFinalizedCompanyMergeCleanupUseCase.discoverBatch(limit), ProcessFinalizedCompanyMergeCleanupUseCase.processNext()를 정의한다.
- application/port/out/companymerge: 등록/탐색 port, claim/prepare/complete/retry port와 plain command/result/claim 모델을 둔다. claim은 jobId, caseId, sourceCompanyId, leaseOwner, attemptCount, leaseUntil을 포함한다.
- application/service/companymerge: 주입 Clock으로 시각을 제공하고 한 번의 batch/attempt 및 결과별 재시도를 조율한다. jOOQ record나 저장소 key를 input 경계에 노출하지 않는다.
- adapter/input/scheduler/companymerge: 독립 설정 prefix mate.company-merge.finalized-cleanup, 고유 ShedLock 이름으로 탐색/처리를 호출한다. 주기는 기존 1분 관례, batch는 유한한 기본값 100으로 시작하고 매 tick 최대 등록/처리량을 제한한다. 최종값과 enable 설정은 구현 테스트로 검증한다.
- adapter/out/persistence/companymerge: 신규 FinalizedCompanyMergeCleanupRegistrationWriter, discovery adapter, persistence adapter가 각각 원자적 등록, 과거 탐색, 상태별 DB 작업을 담당한다.
- CompanyMergeFinalizeWriter: 최종화의 모든 검증/이전/최소 관리자 검사가 성공한 transaction 안에서 새 job 등록만 추가한다. 실제 파일 삭제는 호출하지 않는다.
- CompanyMergeDocumentCleanupWriter와 CompanyMergeOwnedDataPurger는 명시적 원본 회사 범위를 유지해 재사용한다. 원본 상세값 제거는 별도 작은 writer로 분리하거나 기존 retirement의 해당 동작만 추출한다. retire 전체를 재호출하지 않는다.

## 신규 스키마

새 additive Flyway migration으로 company_merge_finalized_cleanup_jobs를 만든다. migration 버전은 구현 시작 시 main의 최신 번호를 확인해 선택한다. 이전 migration을 수정하지 않고 jOOQ는 공식 생성 절차를 사용한다.

- id PK, case_id UNIQUE FK(RESTRICT), source_company_id UNIQUE FK(RESTRICT).
- state: PENDING, PROCESSING, RETRY_WAIT, COMPLETED. retry 사유는 안전한 enum/code로 기록한다.
- attempt_count, next_attempt_at, lease_owner, lease_until, last_started_at, last_failed_at, last_failure_code, completed_at, created_at, updated_at.
- documents_scheduled_at: 최초 문서 예약 완료를 증명하며 재실행 시 기존 문서 lease/attempt를 초기화하지 않는다.
- lifecycle CHECK는 기존 job의 시각·lease·종료 제약 수준으로 둔다. retry는 lease를 해제하고 미래 next_attempt_at을 갖는다. 완료는 문서 예약 이후, attempt 시작 이후여야 한다.
- due/만료 lease 조회용 index, case/source uniqueness로 신규/소급 중복을 방지한다. 오래된 구버전 cleanup worker는 이 테이블을 조회하지 않는다.
- 사건의 기존 cleanup_started_at/cleanup_completed_at 필드와 V95의 FINALIZED 제약은 바꾸지 않는다.

## 신규 최종화와 소급 탐색

신규 최종화는 기존 회사 ID 정렬 잠금 → 사건 → 소속/결정 검증 → 이전 → FINALIZED → 최소 관리자 검사 → job 등록을 같은 transaction으로 수행한다. job 등록 실패는 전체 rollback한다. FINALIZED 재요청은 저장된 성공 결과를 반환하며 데이터 이전을 다시 하지 않는다. 구버전이나 과거 코드가 남긴 job 없는 성공 건은 탐색기가 보완한다.

소급 탐색은 CROSS_COMPANY, FINALIZED, source != target, 원본 deleted_at 존재, 신규 job 없음, 기존 삭제 job 없음인 건을 ID 순서로 유한 batch 조회한다. 각 건은 별도 짧은 transaction에서 관련 회사 ID 정렬 → 사건 잠금 뒤 조건을 재검사하고 등록한다. FK/UNIQUE 충돌은 동일 소유 job인지 구분하며 다른 사건의 job을 덮어쓰지 않는다. source 기준 기존 job도 조회 조건에서 제외해 같은 충돌 후보가 batch를 영구 점유하지 않는다. 후보를 SQL 한 번으로 전부 삭제하거나 Flyway 안에서 파일을 삭제하지 않는다.

등록은 삭제 실행이 아니다. 현재 소속/identity/문서 관계 등 추가 검사는 실행 직전 수행하며 부적합 건은 job의 RETRY_WAIT와 사유로 남겨 정상 후속 job을 진행한다. 과거 target 회사가 이후 다시 합쳐졌다는 이유만으로 무조건 제외하지 않는다. 삭제하려는 source가 현재 사용되지 않고 보호할 다른 회사 자료를 건드리지 않는지가 기준이다.

## 처리 단계와 transaction

1. Claim: job만 짧게 FOR UPDATE SKIP LOCKED로 claim한다. 기존 retry 정책과 5분 lease 관례를 따르고 transaction을 끝낸 뒤 다음 단계로 간다.
2. Prepare: source/target 회사 ID 정렬 → 사건 → job lease 재확인 → identity·소속·초대 등 owned rows → source 문서 ID 순서로 잠근다. source가 삭제된 CROSS_COMPANY 성공 건이며 여전히 미인증인지, 활성 소속/현재 보호 identity 연결/다른 사건 정리와 충돌이 없는지 확인한다. 보호 조건 실패 시 문서 예약·상세값 제거 없이 재시도 사유만 기록한다.
3. 문서 참조 검사를 통과하면 source 상세값을 비우고 기존 prepare/schedule로 문서 purge를 예약하며 documents_scheduled_at을 저장한다. 이 transaction을 commit한다. Account나 종료 소속을 수정하지 않는다.
4. 기존 문서 purge worker가 저장소의 해당 객체 version을 제거하고 문서 파생 자료/version을 삭제한다. 외부 호출은 DB transaction 밖에서 이루어진다.
5. Complete: 같은 회사/사건/job 잠금 순서를 사용해 lease와 소유 조건을 재확인한다. 원본 문서가 모두 PURGED면 기존 owned-data purger를 실행하고 job만 COMPLETED로 저장한다. 문서가 남으면 DOCUMENTS_PENDING으로 재예약한다. DB purge/완료 저장은 하나의 transaction이므로 부분 DB 삭제는 rollback된다.

job claim은 단독 transaction이므로 회사 잠금 대기 중 job을 선점한 채 기존 최종화와 역순으로 교착하지 않는다. 소급 탐색과 prepare/complete도 회사 → 사건 순서를 지킨다. 기존 문서 purge 완료는 문서→회사 순서이므로 성공 Prepare에서는 source 문서들을 ID 순서 FOR UPDATE NOWAIT로 먼저 확보한다. 확보 실패는 해당 transaction 전체를 rollback하고 새 transaction에서 retry를 기록해 회사 잠금을 즉시 해제한다. 기존 documentWriter.prepare는 이미 확보한 행에만 호출하거나 동일한 비대기 잠금 옵션을 제공한다. source가 삭제된 뒤 문서 생성이 차단되는 기존 쓰기 경계도 검증한다. 회사 잠금을 가진 채 문서 잠금을 기다리지 않는다는 조건을 실제 DB 경쟁 테스트로 확인한다.

## 문서 보호와 실패 복구

원본 문서 version을 다른 회사의 verified_by_document_version_id나 다른 business identity의 verified_document_version_id가 참조하는지 확인한다. current/replacement version, registration request, provenance 및 저장소 key의 교차 소유 참조도 기존 스키마와 writer 경로를 기준으로 점검한다. 기존 purge는 version 기준으로 회사/identity 참조를 제거하므로 sourceCompanyId만 확인하고 예약하면 충분하지 않다.

정상 upload의 문서/version별 고유 object key 생성 경계를 코드와 테스트로 확인한다. 원본/격리/managed promotion target key가 다른 회사 문서와 공유되는 이상 자료는 삭제 예약 전에 차단한다. 원본 version의 다른 회사 참조를 새로 만들 수 있는 경로가 있다면 예약 검사만으로 경쟁을 막았다고 간주하지 않는다. 행 잠금/기존 문서 상태 검사가 이를 막는지 입증하고 부족하면 해당 writer/purge 범위 변경을 계획과 Linear에 추가해야 한다. 위험 자료를 인증 회사로 자동 이전하거나 참조를 자동 해제하지 않는다. 보호 문서 한 건이라도 발견하면 그 문서만 누락한 채 완료시키지 않고 source 회사의 정리 작업 전체를 보류한다. 신규 삭제 예약이나 회사 자료 삭제 없이 사유를 저장한다. bucket+key 쌍으로 모든 version의 current/managed·quarantine 위치 및 promotion target 위치의 source 밖 교차 참조를 비교하며 bucket이 다른 같은 key는 공유로 판단하지 않는다.

- 실행 대상 부적합: 안전한 사유 코드로 RETRY_WAIT, 개인정보/문서 내용/key는 로그 제외. 긴 backoff로 정상 job을 막지 않고 재검사한다.
- 문서 진행 중: 보호 참조가 없으면 기존 문서 PROCESSING lease와 attempt를 유지하고 완료를 기다린다. 보호 참조가 있는 PROCESSING은 이미 transaction 밖 삭제 claim이 발행되었을 수 있으므로 lease를 변경해 취소됐다고 간주하지 않는다. 성공 정리 job은 보류하고 PURGE_ALREADY_IN_FLIGHT 보호 사유와 식별자만 남긴다. 기존 일반 purge가 이미 시작한 삭제를 이 기능이 복구·취소한다고 보장하지 않는다.
- 문서/S3 실패: 문서 worker의 durable retry를 재사용한다. 성공 후 정리 job은 완료시키지 않는다.
- 프로세스 종료/lease 만료: 새 worker가 다음 attempt로 인계한다. 오래된 claim의 완료/실패 UPDATE는 owner+attempt+lease 조건으로 거절한다.
- 회사 데이터 purge 실패: 같은 DB transaction rollback 후 retry한다. 이미 외부에서 삭제된 문서는 다시 살리지 않고 PURGED 증거로 이어간다.
- 시각: injected Clock과 CompanyMergeWriteTime을 사용해 마이크로초 정밀도 및 선행 저장 시각 하한을 보장한다. 과거 finalized_at을 현재 삭제 시각으로 덮어쓰지 않는다.

## 구현 순서

1. 신규 스키마와 정책/port/등록 writer: lifecycle·unique·대상 판정·원자적 등록 실패 회귀를 작성한다. 실제 DB fixture로 migration/jOOQ 계약을 확인한다.
2. 신규 최종화 연결과 소급 탐색: 신규/과거/중복/경쟁/이미 정리 중/IN_PLACE 제외, 최종화 결과 불변을 검증한다.
3. Prepare/문서 예약/원본 상세값 제거: 보존 목록과 교차 참조 차단, 기존 문서 lease 유지, 반복 예약을 검증한다.
4. 완료/purger/재시도/scheduler: 실제 여러 attempt로 저장소 실패 → 회복 → DB 정리까지 연결한다. 시각·lease·재시작·한 건 이상에 대한 후속 처리 지속을 검증한다.
5. 구현 self-audit 후 새 TEST와 새 REVIEW가 독립 검증한다. 총괄 INSPECT에서 full QC, 삭제/보존 증거, 문서 영향과 최종 diff를 확인한다.

구현은 사용자 지정 GPT-6 medium 내부 서브에이전트, TEST는 새 medium, REVIEW는 새 xhigh, INSPECT는 총괄이 직접 수행한다. 총괄이 각 단계의 diff와 증거에 피드백한다. 별도 사용자 task를 생성하지 않는다.

## 검증 설계

| 위험 | 필수 검증 |
| --- | --- |
| 성공했는데 job 없음 | job 저장 실패로 이전·소속·FINALIZED 모두 rollback; 정상 성공과 job 단일 commit |
| 복사한 데이터 손실 | TRANSFER/SKIP 각각 source 삭제 후 target 자료·기존값·승인 소속 전체 snapshot 보존 |
| 과거 데이터 오삭제 | deleted source/FINALIZED/CROSS 조건, 활성 소속·identity·교차 문서 참조 반례, source=target 제외 |
| 중복/동시 실행 | finalize 재요청, 탐색기 2개, worker 2개, 만료 lease의 오래된 complete/retry, 기존 job 충돌 |
| 문서 삭제 실패 | ACTIVE/DELETED(PENDING·RETRY_WAIT·PROCESSING)/PURGED 혼합, 저장소 실패 후 회복, 문서 0건 |
| 부분 정리 | 외부 삭제 완료 뒤 DB 실패/재시작, source company tombstone과 job만 완료 상태 전환 |
| 이력 손실 | Account·소속/권한/직급·merge 결정/적용 연결·이의제기 이력, case revision/finalized 필드 전후 비교 |
| 회귀 | 기존 만료·거절·운영 KEEP_VERIFIED 정리, IN_PLACE 검토, 일반 문서 purge 기존 테스트 |
| 배치·운영 | 낮은 ID 이상 건이 있어도 뒤 정상 건 처리, batch 상한, disable 설정, 안전한 사유 코드 |
| 시각 | future stored timestamp, PostgreSQL 마이크로초 경계, lease 만료 경계, retry 시각 역전 방지 |

실행 명령은 Linear validation_commands를 따른다. 모든 Backend Gradle은 repository root의 .agents/bin/gradle-safe만 사용한다. focused 검증 → 독립 TEST/REVIEW → INSPECT clean build jacocoTestCoverageVerification 순서이며 공유 lock을 우회하지 않는다. 설계 단계에서 테스트 실행 완료로 기록하지 않는다.

## 배포·rollback·문서

Backend 한 PR로 신규와 과거 성공 건 정리가 완성된다. 새 job 테이블은 additive이고 기존 삭제 worker가 읽지 않으므로 혼합 버전에서도 상태 혼동을 막는다. 구버전이 새로 만든 job 없는 성공 건은 탐색기가 나중에 찾는다. scheduler 설정으로 신규 claim을 중지할 수 있으나 이미 문서 purge에 예약한 작업까지 자동 취소되는 것은 아니다. 진행 중 lease와 예약된 문서 작업을 별도 확인해야 한다. 실제 삭제는 코드 revert만으로 복구되지 않는다.

HTTP 계약 변경은 없어 api-design-principles는 N/A다. security-auditor의 핵심 검증은 회사 소유권·문서 참조·로그 비노출·삭제 권한 경계다. 문서 작성 후보는 merge-and-dispute의 '이전 완료 후 잔여 자료 정리와 성공 이력 유지'라는 업무 의미이며 장기 문서에 worker 미구현 목록을 다시 넣지 않는다. 실제 문서 변경 여부는 INSPECT가 판정하고 필요한 경우 같은 이슈로 별도 docs commit/PR을 만든다.

## 독립 설계 검산

내부 읽기 전용 검산에서 기존 문서 purge의 회사 범위 없는 인증 근거 해제, 문서→회사 잠금 역순, 세 저장소 위치의 교차 공유 가능성, 이미 발행된 삭제 claim을 lease만으로 취소할 수 없는 점을 확인했다. 이에 전체 job 보류, NOWAIT 문서 확보/transaction rollback, bucket+key 교차 참조 검사, 진행 중 보호 문서의 한계를 위 설계와 검증 행렬에 반영했다. 코드와 기존 테스트 내용을 확인한 것이며 새 테스트 실행 증거는 아니다.

## 승인 기록

2026-09-10 사용자가 제시된 계획에 동의하여 구현을 승인했다. 업무 범위는 합의되었다. 별도 성공 정리 job, 신규 원자적 예약과 과거 batch 탐색, 보존 검사 후 문서→DB 정리, 단계별 검증 전략을 사용자에게 제시했고 승인받았다. status: approved, readiness: ready 및 workflow plan 승인을 기록하고 구현 workflow로 이동한다. 이 문서 작성만으로 구현·commit·push·PR 또는 운영 삭제가 수행된 것은 아니다.

## 2026-09-13 최신 main 통합

사용자가 승인한 기계적 통합 범위에서 기존 MAT-227 구현과 이 계획을 보존하고 최신 main을 반영했다. 양쪽 scheduler 설정을 유지하고, main에서 V110부터 V122까지 사용하므로 신규 성공 정리 migration을 V123__company_merge_finalized_cleanup.sql로 옮겼다. Migration 검증의 target도 123으로 맞췄다. 기능 동작이나 삭제·보존 계약은 바꾸지 않았다.

통합 전 28개 변경 파일은 외부 /private/tmp 백업 및 SHA-256 manifest와 보존 stash로 복구 가능하다. 이 단계에서는 Gradle을 실행하지 않았다. 이전 437개 검증 결과는 구 기준의 증거이므로 현재 main 통합본의 통과 증거로 사용하지 않는다. 기존 검증의 미해결 실패 3건을 포함한 재검증과 독립 TEST/REVIEW 및 INSPECT가 남아 있다. 구현 완료 또는 PR 준비 완료로 판정하지 않는다.
