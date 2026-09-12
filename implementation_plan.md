---
status: approved
readiness: ready
active_track: MAT-225-collection-coverage
linear_issue: MAT-225
repository: mate-backend
parent_issue: MAT-224
---

# MAT-225 수집 범위 완료 근거와 유한 재수집 요청

## 승인과 작업 경계

MAT-224 통합 설계는 2026-09-09 사용자 승인 완료다. 2026-09-10 사용자가 이 구체 계획/첫 단계 제시 후 “너가 서브 에이전트를 피드백하면서 전부 진행하도록 해”라고 승인했다. Root가 합의 범위 안의 전체 전략과 각 coding step/test/review 결과를 검토·승인하는 위임으로 적용한다. 새 범위·정책 변경, 배포·대량 수집·commit/push/PR은 별도 사용자 승인이다. 범위 원천은 Linear MAT-225의 goal, done_when, non_goals, allowed_files, risk_checks, validation_commands다. MAT-85(Pipelines), MAT-226(Admin)과 하나의 기능으로 인수하지만 제품 변경은 각 저장소에서 수행한다. test/review/QC를 별도 기능 이슈로 분리하지 않는다.

총괄이 사용자와 설계하고, 구현·독립 test·review는 이 대화의 서브에이전트, inspect는 총괄이 수행한다. 별도 사용자 대화 생성, 배포, 대량 수집, commit/push/PR은 하지 않는다. 기존 MAT-181 미완료 변경을 보존하기 위해 origin/main 22aca56에서 codex/MAT-225-collection-coverage 및 mate-backend-mat225 경로를 생성했다. 이 경로에 상속된 과거 이슈 계획만 교체하며 기존 checkout은 변경하지 않는다.

## 확인한 사실

### 공식 MinIO 동일 버전 레지스트리 전환 승인

사용자 승인 `official-minio-registry`는 CompanyDocumentUploadFlowIntegrationTest, MinioPresignedPutIntegrationTest 및 이 계획 3파일만 변경한다. Docker Hub의 기존 태그 API가 404인 반면 공식 Quay 동일 RELEASE.2025-04-22T22-12-26Z는 공개 manifest 200이며 multi-arch digest a1ea29fa28355559ef137d71fc570e508a214ec84ff8083e39bc5428980b015e가 기존 로컬 이미지와 일치한다. 해당 release의 공식 README도 quay.io/minio/minio를 안내한다. 두 image literal의 registry만 전환하며 버전·테스트 본문·검증 기준·제품·기존 이미지 cache는 보존한다. 편집 전 소스와 원천 메타데이터를 보존하고 공식 wrapper로 두 클래스와 서식을 집중 검증한다. CI 재실행과 commit은 root가 수행한다.

### 역사 버전과 최신 전체 마이그레이션 검증 분리 승인

사용자 승인 `migration-history-and-latest`는 AdminNotificationMigrationTest 및 이 계획 2파일만 변경한다. 기존 빈 DB V110 계약은 명시 target 110으로 적용·재실행하고 scripts/tables/history 기대를 보존한다. 별도 빈 DB 최신 전체 테스트는 untargeted Flyway의 적용 전 pending version/script 전체 집합을 적용 후 applied 집합과 대조하고 validate·pending 0·재실행 0·history 불변을 검증한다. 최신 숫자를 하드코딩하거나 repeatable의 null version을 제외하지 않는다. 제품 migration·기준·기존 다른 테스트는 변경하지 않는다. 원본 실패 XML과 편집 전 소스를 보존하며 공식 wrapper로 해당 migration 클래스 전체 20case와 서식을 검증한다. 전체 QC는 root 소유이고 Linear 전송은 하지 않는다.

### QC 세 테스트 자동 복구 스케줄러 격리 승인

사용자가 `qc-three-scheduler-isolation`을 승인했다. 기존 baseline BidNoticePurchaseItemPostgresContractTest, BidNoticeBaseAmountRecheckRunTransactionTest, NaraCollectionRunOperationPublicationCoordinatorTransactionTest 및 이 계획 4파일을 추가 허용한다. 세 실패는 테스트 본문 전 TRUNCATE의 AccessExclusive/AccessShare 교착이며, 일부 XML의 자동 복구 tick과 실제 다중 테이블 조회 경로가 기존 격리 원칙에 부합한다. 종료된 DB의 상대 PID SQL까지 확정한 것은 아니다. NaraSourcePayloadJobRecoveryScheduler만 MockitoBean으로 대체하고 실제 서비스·worker·DB·테스트 본문·기대값·운영 설정은 보존한다. 원본 XML/HTML과 편집 전 파일을 보존하며 해당 3클래스와 ArchitectureTest를 단일 공식 gradle-safe로 검증한다. 전체 QC는 root가 후속 수행한다.

### 성능 테스트 실행 경로 분리 승인

사용자가 MAT-225 동일 변경에 대용량 성능 테스트 분리를 승인했다. `performance-test-isolation`은 build.gradle.kts, BidDeadlineReminderQueryPerformanceTest.kt, 신규 performance-tests.yml 및 이 계획 4파일만 변경한다. 기존 두 테스트의 데이터·시간 예산·assertion은 그대로 두고 performance 태그만 부여한다. 기본 test/PR CI에서는 해당 태그를 제외하며 별도 performanceTest는 단일 worker·독립 보고서·JaCoCo 계측 없이 명시 실행한다. check/build와 일반 커버리지 연결은 만들지 않고 기존 CI의 나머지 검사를 유지한다. 신규 GitHub workflow는 workflow_dispatch만 허용하며 버튼은 default branch 반영 후 사용할 수 있다. 실제 대용량 실행 없이 공식 gradle-safe를 통한 설정 검산과 dry-run task graph 및 정적 diff로 검증한다. 하네스·기존 CI·기능 코드·데이터·성능 기대는 변경하지 않는다.

### Step 5 범위 수집의 상세 연계 승인

step5c4 최신64 PASS(HTTP40, 실제 INITIAL·worker·집계 DB5, Architecture19), exit0. XML는 `/private/tmp/mat225-step5-details-evidence.sAwvkj/`에 공식 clean bootJar 전에 보존했다. 최신 격리 Backend18180은 V122와 기존28건/request1·2 보존 및 활성target0을 SELECT로 확인했다.

step5c5-detail-contract-audit는 승인 상세 연결의 문서 누락만 보완한다. Base/Purchase/Result failure input-port 3개, NaraRangeInitialRequestKey와 NaraRangeInitialTargetResponses의 KDoc에 INITIAL/기존 재확인 구분·bound owner·양수 ID와 응답 계약을 명시하며 서명·annotation·런타임 코드는 바꾸지 않는다. 실행 중 E2E JAR와 최종 소스 차이는 이 주석 및 계획뿐이며 전체 기능 검증은 위64 PASS와 별도 E2E로 인수한다.

step5c3 focused 검증: 초기 단위/기존 회귀 96 PASS, 실제 INITIAL DB 3 + CollectionRunService 12 + Architecture 19 + V122 migration 1 = 35 PASS. 추가 실제 BASE ingress/worker·만료 rollback을 포함한 InitialTargetIntegrationTest 최종 5 PASS(exit 0, `/private/tmp/mat225-step5c3-typed-worker-recovery2.log`). 신규 테스트의 owner 없는 INITIAL 입력은 기존 due 필수 검사에서 INVALID_INPUT_VALUE로 먼저 거절됨을 반영했고, BASE 빈응답 fixture에 필수 body를 보완했다. 제품 기대·parser는 완화하지 않았다. 기존 실제 DB와 source 호출은 변경하지 않았다.

step5c4-range-operation-observation은 Root 승인 요청 상세 표시만 확장한다. NaraRangeCollectionResults/Responses, 신규 OperationObservation result/response와 output reader, RequestQueryAdapter/QueryService 및 기존 InitialTargetIntegrationTest를 범위로 한다. 각 target 현재 attempt의 run에 등록된 실제 operation 상태와 활성 job 7개 집계를 한 번의 bounded bulk 조회로 읽는다. null은 run 미생성/미제공이며 실제 run에는 빈 배열을 반환하지 않는다. 공고수·원문 행수·미공개를 혼동하지 않고 날짜 LIST 인증/상세 UNKNOWN은 그대로 둔다. focused 검증은 기존 query/HTTP 및 실제 initial integration에 표시 대조를 추가해 묶는다.

step5c3-bound-initial-targets는 Root 승인 초기 대상과 재확인의 구분을 실제 기존 target ledger에 연결한다. 새 V122, INITIAL/RECHECK 선택 원인과 selectedAt·nullable nextCheckAt, 기존 Base target command/record/mapper 및 ingress/failure 검산, Result SUMMARY 초기 marker와 기존 summary terminal 검산을 범위로 한다. 새 bound initial-target usecase/controller/request/response/service/output port·adapter가 같은 owner fence 아래 이번 LIST run membership 전체를 교체 없이 확정한다. BASE worker 완료 뒤 실제 A 적용 상태로 A snapshot을 확정하고 UNKNOWN을 성공·빈값으로 만들지 않는다. 원천별 기존 target/failure 쓰기와 readiness 검증을 확장하며 자동 RECHECK 키·due/예약 규칙은 바꾸지 않는다. 초기 0건 선택도 marker로 보존한다. 실제 DB/HTTP 검증은 상세 writer 연결까지 묶으며 E2E는 승인된 1분 실제 범위·20회 상한을 유지한다.

5c2 writer 연결은 승인된 LICENSE_LIMIT/PARTICIPATION_REGION/BASE_AMOUNT/PURCHASE_ITEM/BID_RESULT의 기존 typed finalizer 5개, ingress command·request·usecase·service 5묶음 및 공통 NaraRangeSourceOwnershipRequest를 포함한다. 전용 raw의 실제 run/op/job 연결과 처리권을 finalizer 자체 REQUIRES_NEW transaction 안에서 검산한다. 접수도 상위 fence 잠금 뒤 기존 상세 잠금을 얻고 반환 직전에 재검산한다. 기존 독립 정규화/접수 단위 테스트의 생성자 보정은 이름이 명시된 test-only fixture로 격리하며, 이를 fence 보장 근거로 간주하지 않는다. 새 단계 정책 반례와 기존 실제 fence/DB 회귀로 별도 검증한다.

step5c2-bound-operation-fence는 Root가 승인한 같은 owner의 단계 완료/실패와 상세 writer 연결이다. 새 RangeOperation controller/request/usecase/service, 기존 CollectionRun complete/failure command·계약·service, RangeWriteFenceService/LockedWriteContext/WriteFencePolicy/WriteLinkagePort·Adapter, 공통 JobWriteGuard, AttemptTerminalService 및 단계 정책·단위·기존 fence 회귀를 범위로 한다. HTTP가 내부 문맥이나 우회 플래그를 받지 않고 flat identity를 검산한다. 일반 collection-run HTTP는 owner를 만들지 않아 기존 bound 거절을 유지한다. 완료/실패 결과·게시 조립은 기존 service를 재사용하며 raw/job 쓰기와 단계 자기전이 및 attempt 최종 종료를 별도 서버 진입점으로 구분한다. 목록 인증과 상세 실패를 분리하고 나머지 상세 단계는 계속한다. DTO별 검증을 위해 Spring을 반복 기동하지 않고 연결 완료 뒤 해당 focused DB/HTTP를 묶는다.

step5c1-bound-detail-read-contract는 승인된 상세 연결 중 읽기 책임이다. 새 NaraRangeDetailReadModels/UseCase/ReadPort/ReadAdapter/ReadService/ReadController/Responses, 기존 ProgressResult/Service/Responses 및 관련 읽기 회귀와 계획을 범위로 한다. 같은 read-only RR에서 요청·target·attempt identity와 실제 operation 집합을 검산하고, 목록 완료 후 run membership의 공고만 keyset 페이지로 읽는다. 삭제 공고를 정상 빈 목록으로 숨기지 않고 연계 손상으로 거절한다. operationStates는 PREPARED만 null이고 저장된 실제 상태를 반환한다. 쓰기 fence/stage 완료와 초기 target은 후속 책임이며 이 읽기 자체가 재호출 허가를 뜻하지 않는다. Root의 전체 상세 연계 위임 승인 아래 진행하며 focused HTTP/service/DB 검증만 수행한다.

5b의 FORCE 한정 규칙은 profile 순수 정책의 permits와 기존 policy unit에 두어 두 application 진입점이 같은 규칙을 사용한다. 이 두 파일도 연결 범위에 포함한다. 새 V121은 요청/시도 목적 변경 방지 trigger도 함께 검증하며 기존 과거 요청 hash·필드와 default 목적을 보존한다.

step5b-range-detail-profile-persistence는 Root가 승인한 불변 profile 연결이다. RangeRequestPlan/Planner, RangeCollectionRequests, Request·PreviewService, ReservationAdapter/RequestQueryAdapter/AttemptPersistenceAdapter, AttemptBinding/Results/ProgressResult, AttemptService/ProgressService, RangeAttemptResponses/RangeCollectionResponses, V121과 기존 planner·HTTP·attempt 회귀 및 migration 회귀, 이 계획이 범위다. 프로필은 요청과 시도에 기본 LIST_ONLY로 추가하고 복합 FK로 서로 다르게 저장하지 못하게 한다. 목록 전용 digest는 변경하지 않으며 상세 목적만 digest에 넣는다. 상세 포함은 FORCE만 허용하고 MISSING_ONLY는 잘못된 입력으로 거절한다. 목록 완료를 상세 확보의 증거로 쓰지 않기 위한 한정이며 새 상세 부족 planner는 만들지 않는다. claim에서 같은 run에 업무별 expectedOperations를 생성하고 claim/progress/preview/receipt에 목적과 단계를 명시한다. 아직 실제 상세 stage writer가 연결되기 전 운영 활성화하지 않는다. focused unit·HTTP·DB·V121 migration 검증을 공식 단일 wrapper로 실행한다.

사용자가 실제 관리자→Backend→Airflow→원천→DB 검증 후 남은 상세 연계까지 진행하도록 승인했고 Root가 bound-range-details 전략을 위임 승인했다. 기존 LIST_ONLY 요청·멱등 hash·목록 인증은 보존한다. 신규 LIST_WITH_DETAILS 요청은 업무별 단계 집합을 접수 때 고정하고 같은 attempt/run 소유권 아래 목록 이후 상세를 수행한다. 단계별 완료·실패는 기존 readiness와 정규화·게시를 재사용하며 다른 unbound 실행으로 현재 소유권을 우회하지 않는다. 상세 실패와 목록 인증을 분리하고 정상 미공개는 기존 상태·nextCheckAt 정책으로 후속 관찰한다. 향후 공개까지 현재 attempt를 열어 두거나 미응답을 정상 빈 값으로 바꾸지 않는다.

첫 step5a-range-detail-profile-policy는 NaraRangeCollectionProfile.kt, NaraRangeCollectionProfileTest.kt와 이 계획 3파일이다. LIST_ONLY는 BID_NOTICE_LIST만, LIST_WITH_DETAILS는 목록·업종·지역·기초금액·해당 업무의 구매품목·개찰낙찰 순서다. A값은 기초금액 하위이며 공사 단독은 구매품목을 제외한다. 순수 정책과 focused unit을 먼저 검증한다. 다음 책임은 불변 profile의 DB/HTTP/claim/progress 연결, bound 단계 완료와 모든 상세 write fence, 기존 target와 상세 확보 read model 연결로 나눈다. HTTP 단계 완료는 기존 terminal과 같은 flat requestId/targetId/runId/claimKey/generation이며 각 상세 원문 DTO는 기존 typed 계약을 재사용한다. 실제 상세 원천 호출·배포·PR은 이 구현 승인과 별도로 Root가 실행 범위를 승인한다.

### Step 4b3 업종 게시 선택 원문 집합 보존 승인

함수 계약 주석의 소유 위치를 맞추기 위해 Root가 ReconciliationStorePort와 IndustryInclusionReconciliationUseCase의 KDoc만 추가 승인하여 총 18파일로 확장했다. 이 두 port의 signature·annotation·실행 동작은 바꾸지 않는다.

Root 위임 승인 label은 step4b3-license-publication-source-membership다. License PublicationStore, FinalIndustryAssemblyPort와 SourceFinalIndustryReader, IndustryInclusionReconciliation의 SelectionPort/SelectionPersistenceAdapter/Service/Planner, ReconciliationStoreCommand/Store, 신규 PublicationSourceReader와 V120, 기존 ServiceTest/IntegrationTest/NaraCollectionRunPersistenceAdapterTest, 신규 membership MigrationTest 및 이 승인절 16파일을 범위로 한다. 새 게시의 정확한 선택 원문 집합과 nullable count를 원자 저장한다. NULL만 과거 단일 대표 원문으로 해석하고 기록된 집합의 누락·불일치는 조용히 축소하지 않고 거절한다. 후보 cursor/limit를 적용한 CTE와 게시 메타데이터·membership을 같은 SQL snapshot으로 읽으며 대표 원문 후보 연결을 유지한다. 잠금 전후 정상 게시 교체는 기존 stale 처리, 같은 snapshot 내부 불일치는 손상으로 구분한다. 공고→게시 잠금과 저장 직전 전체 집합 검산을 유지하며 soft-deleted raw로 기존 identity·관측 key를 무효화하지 않는다. nullable 숫자는 typed jOOQ를 사용한다. 기존 flat 업종 합성만 확장하며 계층 의미 재설계·과거 원문 집합 추정·배포·실제 API·commit/PR은 제외한다. 첫 제품 diff를 root 검토 후 단일 gradle-safe로 focused/Architecture/migration 검증하며 실행 중 소스를 동결한다.

### Step 4b2 정상 관측 저장 연결 승인

Root 위임 승인 label은 step4b2-restriction-observation-persistence다. 두 CompletionEvidenceReader, 두 PublicationPlanner, 두 PublicationStore, LicenseLimitSourceFinalIndustryReader, 공통 BidNoticeRestrictionObservationPersistenceReader, NaraCollectionRunPersistenceAdapter, V119__restriction_observation_watermarks.sql, 기존 NaraCollectionRunPersistenceAdapterTest와 두 PublicationPlannerTest, 신규 RestrictionObservationWatermarkMigrationTest 및 이 승인절, 정상 관측 정책과 그 Test 보정 2파일을 포함한 17파일만 변경한다. 실제 fetchedAt와 원문 ID에 따른 정상 게시 변경, 최근 진단 변경, 이번 실행 결과 집계를 분리한다. Region의 새 receipt 원문은 불변 source items만 사용하고 과거 원문의 행 부재 자체를 정상 빈 응답으로 추정하지 않는다. License는 선택한 다중 원문의 후보를 한 번에 합치며 기존 port와 업종 조립 의미는 유지한다. 요청 metadata는 필요한 필드만 읽고 본문 재파싱은 하지 않는다. pageNo 없는 과거 응답은 scope와 무관하게 독립 후보이며 미귀속 실패는 조회 범위를 위장하지 않고 별도 실제 응답 key로 전달한다. nullable 게시·진단 관측 기준을 추가하되 legacy 추정 backfill과 구매품목 변경은 하지 않는다. 변경 Kotlin만 scoped format하고 실제 존재하는 focused/Architecture/migration 회귀를 단일 gradle-safe로 검증하며 실행 중 파일을 동결한다. 배포는 승인 범위 밖이며 새 관측 기준을 모르는 구버전 worker와 혼용하지 않는 버전 전환이 필요하다. 추가 확인 계약은 nullable 숫자의 DB null 의미를 보존하고 실제 0 검산은 유지하는 것이다. 단건 요청 대상과 정규화 공고 불일치는 첫 쓰기 전에 거절한다. item_count는 실제 DB NOT NULL 제약을 유지하며 NULL 거절과 공개값 보존을 검증한다. 진단 원인 메시지는 선택된 UNKNOWN 원문에만 귀속한다. 회귀 fixture는 정상 행 또는 명시 정상 0건 및 실제 후속 시각으로 구성하고 기존 기대만 완화하지 않는다.

### Step 4b1 정상 관측 선택 순수 정책 승인

Root 위임 승인 label은 step4b1-restriction-observation-policy다. BidNoticeRestrictionObservationPolicy.kt와 그 Test, 이 승인절 3파일만 변경한다. reader가 검증한 공고별 HAS_ROWS/NO_ROWS/FETCH_FAILED/UNKNOWN과 실제 응답 Instant·원문 ID를 사용하며 원문 파싱·DB 조회·게시 저장은 하지 않는다. 비페이지 단건은 독립 후보, 페이지 단건·WINDOW는 business/query/scope/기간/page size가 같은 논리 묶음으로 선택한다. nullable 과거 metadata는 추정하지 않는다. 묶음 HAS 우선과 실패·미완성 보존을 유지하며 정상 빈 응답만 NO_ROWS 후보다. 성공 게시 선택과 최신 진단 선택을 분리하고 같은 관측 key는 no-op이다. 실제 응답은 FETCHED, 미응답은 실행 startedAt의 RUN_STARTED로 구분하고 같은 Instant에서는 실제 응답이 우선한다. 과거 성공 key가 불명확하면 새 정상 응답으로 대체할 수 있다. scoped format, ObservationPolicyTest와 ArchitectureTest를 단일 gradle-safe로 검증한다. DB reader/store, migration, 기존 게시 동작과 구매품목은 이 단계에서 변경하지 않는다.

같은 page는 마지막 정상 결과로 회복할 수 있고 실패·UNKNOWN만 존재하는 page가 부재 확정을 막는다. 번호 있는 묶음은 page1부터 관측된 마지막 번호까지 빈틈 없는 근거가 있어야 NO_ROWS이며, 전체 totalCount 인증을 새로 추정하지 않는다. 실제 행은 기존 부분 성공 우선순위를 유지한다. operationOutcomesByNoticeId는 저장된 관측 key로 필터하기 전 이번 실행의 선택 정상 결과 또는 진단 상태이며, 외부의 원문 실패 건수 판정은 별도로 보존한다.

### Step 4 지역 미응답 근거 승인

### Step 4a 원문별 지역 정규화 집합 보존 승인

Root 위임 승인 label은 step4a-region-source-evidence이며 strategy는 step4-successful-observation이다. V118__participation_region_source_evidence.sql, BidNoticeParticipationRegionSourceEvidenceStore.kt, 기존 BidNoticeParticipationRegionSourcePayloadPersistenceAdapter.kt와 그 Test, 신규 ParticipationRegionSourceEvidenceMigrationTest.kt, BidNoticeParticipationRegionSourcePayloadPort.kt의 normalize 계약 KDoc 및 이 승인절 7파일만 변경한다. source별 receipt와 item을 최초 보존하고 normalize가 기존 global 지역·실패 행과 같은 transaction에 dualwrite한다. 0건도 receipt를 남기지만 receipt를 성공 인증으로 해석하지 않는다. 동일 source의 처리 건수·정상 항목·실패 내용 전체 의미가 같으면 멱등 반환하고 다르면 원자적으로 거절한다. 기존 global/current 테이블과 공개 동작, partial 성공·실패 건수 의미를 보존한다. 과거 원문 재파싱이나 추정 backfill은 하지 않는다. scoped format, adapter/finalizer/Architecture 및 migration 회귀를 단일 gradle-safe로 검증하며 실행 중 파일을 동결한다. ordering·watermark·4b 편집은 이 승인에 포함하지 않는다.

Root 위임 승인 label은 step4-region-missing-evidence다. 변경 범위는 BidNoticeParticipationRegionCompletionEvidenceReader.kt, NaraCollectionRunPersistenceAdapterTest.kt와 이 승인절이다. 단건 정상 응답, 귀속 실패, 미응답을 구분해 미응답만 UNKNOWN으로 넘기고 이전 publication·현재 지역 행·boolean·성공 게시 시각을 보존한다. 기존 정상 빈응답과 WINDOW scope 해석, 부분·미귀속 실패 우선순위와 최신성 판정은 유지한다. WINDOW 전체 페이지 증명 강화, License/Purchase/최신성 정책 변경, 전체 JSON 재파싱은 제외한다. 두 신규 반례와 기존 participationRegion/emptyParticipationRegion, RegionPublicationPlanner, Architecture를 단일 gradle-safe 실행으로 검증하며 실행 중 파일을 동결한다.

- 현재 source 범위는 공사·물품·용역 × 등록일·변경일 6개 목록 query group이다.
- 기존 complete는 수신 job 종료를 검사하지만 전체 group/page가 존재하는지 증명하지 않는다.
- requestParams/payloadJson/fetchedAt 및 job businessType/queryType/pageNo/itemCount를 재사용한다. 응답 totalCount와 요청 window/page size 대조는 새로 필요하다.
- 변경 전 업종·지역 최신성은 windowEnd/windowStart/startedAt/runId 순서였다. 당일 큰 backfill window와 작은 live window의 역전 반례가 있었다. 구매품목은 sourceVersionAt/targetId 순서로 별도 검증해야 한다.
- 기존 기초금액 수동 요청의 after-commit dispatch/pending 안전망/internal claim 패턴을 참조한다. 다른 항목을 기초금액 타입으로 위장하지 않는다.

## 데이터와 완료의 의미

완료는 관측한 API 페이지 집합과 정규화/저장 처리가 충족되었다는 뜻이다. 공급기관 snapshot이 없으므로 페이지 이동·지연 게시·사후 수정까지 영구 무누락을 보장하지 않는다. 마지막 검증 시각을 제공한다.

1. managed scope: 운영 시작 시각 또는 정상 접수된 backfill 범위. 중단/실패해도 유지한다. 운영 시작/유예 미설정 시 자동 복구하지 않는다.
2. versioned query plan: 신규 run의 optional coverage 계약으로 sourceOperation/queryType/window/pageSize를 고정한다. 계약 없는 기존 클라이언트는 기존 실행 의미를 유지하되 coverage LEGACY_UNVERIFIED다.
3. evidence: 저장 원문/job에 대한 검증 근거. 페이지 수신과 정상 저장 완료를 별도 판정한다. 새 실패로 이전 성공을 지우거나 가상 run 48개를 생성하지 않는다.
4. request/target/attempt: 사용자 요청, 실행 대상, 시도와 누적 실패를 분리한다. 새 run/request/분할로 실패 상한이 초기화되지 않는다.

신규 범위는 UTC instant [start,end), 화면은 Asia/Seoul 날짜다. 기존 inclusive run 종료와 나라장터 분 단위 종료를 경계에서 변환하며 구 API 의미를 보존한다. 목록 조회 차원과 알려진 공고의 상세 확보 상태를 분리하고 개찰일을 등록일 완료로 혼합하지 않는다.

## 책임과 DB

bid 하위 collectioncoverage/collectionrange 경계로 input web/scheduler → input use case/application → plain domain, output port → persistence/Airflow adapter 의존을 유지한다. HTTP DTO/application command-result/domain/jOOQ record는 분리한다. Query, proof verification, request planning, dispatch/claim, failure policy를 독립 변경 이유별로 나눈다.

Additive migration으로 managed scope, query plan/group, evidence, request/target/attempt 및 failure event를 추가하되 동등한 기존 저장소는 재사용한다. 기존 run/job/payload는 참조한다. 멱등 키·group/page identity·attempt sequence/failure event unique 및 범위+차원 인덱스를 둔다. migration 번호는 main/병렬 MAT-181 V110과 편집 직전 대조한다.

요청 접수와 target 예약은 동일 transaction에서 차원별 잠금으로 경합을 차단한다. 외부 호출은 transaction 밖이다. 비활성화 rollback은 자료 drop 없이 가능해야 한다.

## 원문 증거 계약

- 각 group에서 성공 응답, 요청/응답 page 조건, 고정 window/pageSize를 검증한다.
- 일관된 totalCount와 page 집합 1..max(1,ceil(totalCount/pageSize)), 실제 row 수/정체성을 대조한다. 중간 누락/중복/상이한 시도 원문 혼합은 인증하지 않는다.
- 다른 requestKey의 같은 page를 추가 페이지로 세지 않는다. 정상 0건도 성공 page 1이 필요하다.
- pending/failed/partially-processed job이면 정상 저장 완료가 아니다. readiness는 snapshot이고 complete transaction에서 다시 확인한다.
- 기존 run → operation 잠금을 획득한 뒤 completion/publication 전에 검증한다. 읽기 service 사전 검사만으로 동시성 보호를 대체하지 않는다. 일시 대기와 영구 검증 실패를 구분해 readiness가 무한 false 대기에 빠지지 않게 한다.
- V30의 기존 run/operation/business/query/page unique index를 재사용한다. 6개는 지원 가능한 group 집합이며 명시적 단일 업무 요청은 그 부분집합을 계획할 수 있다. 새로운 page 원문 사본 테이블은 만들지 않는다.
- 현재 지원하지 않는 contract version은 신규·기존 key 모두 400/NCC001이다. 지원되는 V1의 동일 run key에 다른 window/groups/pageSize 또는 계획 추가·제거는 409/NCC002 충돌이다. 현재 논리 멱등성이 raw payload 동일성까지 보장한다고 가정하지 않는다.
- 업종/지역 NO_ROWS는 목록 완료만으로 인증하지 않는다. 해당 operation의 전체 응답 증거와 stale publication을 별도로 검증한다.

## API 초안

CommonResponse, 기존 관리자 actor/internal 인증, domain ErrorCode를 유지한다.

| 경로 | 입출력 | application 책임 |
|---|---|---|
| GET /api/v1/admin/nara/collection-coverage | bounded startDate/endDate/businessType; 200 일별 요약 | queryCoverage |
| GET /api/v1/admin/nara/collection-coverage/days/{date} | 200 30분 칸·실제 근거·상세 확보 | queryDay |
| POST /api/v1/admin/nara/range-collection-previews | 범위/업무/항목/mode; 200 실행/제외/경합 대상 | preview, no side effect |
| POST /api/v1/admin/nara/range-collection-requests | requestKey/범위/업무/항목/mode/사유/FORCE 확인; 202 requestId/status | create, actor+현재 상태 재검증 |
| GET 같은 requests 경로 및 /{requestId} | page/size 목록, target/attempt/run 상세 | findRequests/findRequest |

신규 internal은 run 생성의 optional coverage contract와 requestId 기반 claim/report다. readiness/complete의 optional coverage 결과로 구버전 소비자를 유지한다. 내부 URI/상세 DTO는 해당 step 편집 전 consumer 예시와 고정한다.

서버에서 기간/항목/pageSize/사유 길이를 제한한다. arbitrary URL/DAG ID/SQL/API 키는 받지 않는다. 400 validation, 401/403, 404, 409 멱등 입력 불일치/경합, 429 접수 제한을 공개 오류로 고정한다. 비활성/미지원 상태를 성공처럼 표시하지 않는다.

## 실행·복구·역전 보호

MISSING_ONLY는 미완료 대상만 계획한다. FORCE도 동일 진행 작업을 중복 실행하지 않는다. 접수/claim에서 live/automatic/manual을 조정한다. 기존 상세 수집으로 복구 가능하면 목록을 무조건 재조회하지 않는다.

after-commit dispatch/pending 조정 패턴을 재사용한다. attempt별 결정적 Airflow key로 응답 유실 후 같은 실행을 조정하고 새 실행을 무조건 만들지 않는다. claim lease/generation은 상태 보고에 적용하고 stale worker를 거절한다. 원문 접수/publication도 generation 및 기존 최신성 경계와 일관되어야 한다.

논리 대상 실패 1/2/3회 뒤 10분/30분/2시간, 4회 NEEDS_REVIEW다. 중복 failure 가산 금지, 재시작 후 보존, 미공개 제외, HTTP/task 내부 retries와 구분. 관리자 재개는 이력을 보존한다. 진행 run의 정상 유예와 장기 정체를 구분한다.

업종/지역의 큰 window 우선 반례와 구매품목의 같은/null sourceVersion 반례를 먼저 고정한다. 과거·불명확 응답의 최신값 덮어쓰기 방지와 정상 live 동작 보존을 함께 설계한다. 신뢰 가능한 source 시각이 없으면 fetchedAt만으로 최신 원문을 보증하지 않는다. 광범위 정책 변경 필요 시 편집을 멈추고 root에 보고한다.

## Coding steps

1. **완료 증거 계약**: coverage domain/plan, 원문 metadata parser, additive persistence, run optional 계약/readiness/complete 연결. 누락 group/page·중복·0건·응답 불일치/총건수 변동·부분 처리·legacy 호환 focused 검증. 새 모델/migration/DTO는 편집 전에 확정한다.
2. **범위 현황**: managed scope/범위 연산/query API. KST 경계·48칸·부분일/부분성공·UNKNOWN/유예·이전 성공+새 실패를 검증한다. 목록과 상세 상태 분리.
3. **요청·복구**: preview/create/query, target 잠금/audit, dispatch/claim와 유한 재시도. 동시 클릭·자동/live·응답 유실·stale worker·중복 failure·restart/분할 상한 검증.
4. **상세 연결·역전 보호**: 기존 상세 수집 연결, backfill/live 반례 수정, sourceVersion 동률/null·NO_ROWS·실패 보존. 기존 도메인 회귀 검증.
5. **self-audit/인계**: 실제 diff 대 child 계약 PASS/FAIL/N/A, production 주석 규칙 검증. 미해결 FAIL은 독립 test로 넘기지 않는다. Pipelines/Admin에 확정 DTO·상태·혼합 버전 조건 전달.

Backend Gradle은 root .agents/bin/gradle-safe만 사용한다. Focused: `test --tests '<step 실제 class>' -Pkotlin.daemon.jvmargs=-Xmx4g`. 독립 test 담당이 matrix를 정한다. Inspect: `clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g` 및 git diff --check. 공유 lock/다른 프로세스 종료 금지. fixture/격리 DB 사용, 실제 외부 API 수집 금지.

## 승인 gate

### Step 1 상세 전략 — root 검토 및 사용자 위임 승인 완료

기존 create의 마지막 optional `coverage` 기본값은 null이다. V1은 version/windowStart/windowEndExclusive/pageSize/expectedGroups(sourceOperation, queryType)를 가진다. sourceOperation은 실제 3개 enum, queryType은 REGISTERED_AT/CHANGED_AT이며 부분집합을 허용한다. BID_NOTICE_NO는 V1 범위에서 제외한다. 신규 V1 경계는 원본 API의 분 단위로 정확히 표현 가능한 start/endExclusive만 허용한다. legacy 입력은 바꾸지 않는다.

신규 strict run은 서버 Clock 기준 미래 windowEndExclusive를 거절한다. 미래 범위를 미리 조회한 0건이 시간이 지난 뒤 완료 증거로 승격되지 않게 하며 완료 확정에서도 서버 시각과 범위를 재대조한다.

원문 metadata는 접수 전 준비 경계에서 typed 값으로 추출하고, 원문/job을 수락하는 transaction에서 해당 immutable 원문 식별자와 함께 저장한다. 준비 과정에서 수집 성공/도메인 상태를 확정하지 않는다. complete transaction은 큰 JSON을 다시 파싱하지 않고 현재 job 상태와 저장 metadata를 run→operation 잠금 아래 재검증한다. 필요시 기존 completeAfterOperationLock 형태의 작은 output completion port를 사용하며 persistence → application service 역의존은 만들지 않는다.

Create 응답의 optional coveragePlan은 실제 저장된 version/windowStart/windowEndExclusive/pageSize/expectedGroups를 UTC로 반환해 source 호출 전에 혼합 버전과 경계를 확인할 수 있게 한다. legacy에는 null이다. 원천 resultCode 03의 body 생략은 EXPLICIT_NO_DATA metadata로 구별하고 없는 응답 page/size는 null 그대로 보존한다. 유효 요청 page 1·size·window·group 및 명시적 0건과 빈 행이 모두 맞아야 하며 실제 목록 normalization도 해당 명시적 0건을 처리한다. 00 malformed 응답과 03의 양수 total/행은 완료 인증하지 않는다. 이 목적의 기존 목록 parser 변경은 step 1 범위다.

비잠금 계획 조회로 opt-in만 새로운 metadata 준비를 수행하고, 저장 transaction에서 계획을 다시 확인한다. 준비는 정상 1,000행×148필드 원문을 수용하도록 요청 조건·원문 합계 깊이 64/노드 250,000/framed UTF-8 16MiB를 제한하며 전체 JSON 문자열을 재귀 복제하지 않는 streaming digest를 사용한다. 이는 HTTP request body 자체의 제한과 구별되는 원문 준비 안전 한도다. 한도 초과는 수락 전 NCC006/400이다. 완료 조회는 먼저 페이지 수와 저장 식별자 수를 집계하고 60,000 페이지/100,000 식별자 초과면 structured INVALID를 반환하며 성공처럼 잘라 읽지 않는다.

외부 응답 coverage는 PENDING/VERIFIED/INVALID/LEGACY_UNVERIFIED와 bounded reason code, queryProof와 normalization 상태를 구분한다. 누락 페이지/처리 중은 대기 가능한 상태, malformed/불일치 원문은 INVALID다. INVALID complete는 409이고 새 run을 요구하며 무한 polling하지 않는다. 같지 않은 opt-in run 입력/원문을 같은 멱등 키로 바꾸는 요청도 409다. 성공 근거와 최종 완료는 같은 transaction에서 저장한다.

명시적인 LIST failure finalization은 기존 run→operation 잠금 아래 이미 queryProof/normalization COMPLETE인 그룹의 성공 근거만 같은 transaction에 보존한다. 전체 실패가 이 근거를 삭제하지 않으며 처리 중 그룹은 나중에 성공했을 것이라 추정하지 않는다. 거절된 complete/409 transaction에서는 부분 근거도 rollback되므로 클라이언트의 failure 보고가 봉인과 부분 성공 보존을 담당한다. 전체 operation COMPLETED와 coverage VERIFIED는 여전히 모든 예상 그룹을 요구한다.

수정 예정 기존 파일은 request/NaraCollectionRunCreateRequest.kt, response/NaraCollectionRunOperationReadinessResponse.kt 및 NaraCollectionRunOperationCompleteResponse.kt, application input collectionrun의 CreateCommand/ReadinessResult/CompleteResult, NaraCollectionRunService.kt, NaraCollectionRunPersistenceAdapter.kt, BidNoticeListSourcePayloadIngestionService.kt 및 같은 ingress 호출 경계, output collectionrun/command/NaraCollectionRunSaveCommand.kt다. 승인된 부분 그룹 인증의 계약 문서화에 한해 NaraCollectionRunOperationFailureUseCase.kt와 NaraCollectionRunPort.kt의 KDoc을 보완한다. 모두 기존 mate-api/src/main/java/kr/co/mate/mate_api 아래다.

신규 파일은 coverage Web DTO, application input/output collectioncoverage 계약, 순수 domain plan/evidence/verifier, application coverage service, output persistence/evidence reader/metadata parser, 접수 전 metadata preparation 및 저장 port, NaraCollectionCoverageErrorCode와 additive SQL이다. 기존 bidnoticelist ingestion의 transaction 안팎 경계를 분리할 때만 해당 application/input 호출 경계를 추가 수정한다. 다른 source ingest에는 전파하지 않는다. V111은 잠정 번호이며 편집 전에 중복을 다시 검사한다. 새 page 원문 사본은 만들지 않는다. Step 1에는 scope/request/dispatch/Admin API/상세 최신성 수정이 없다.

Focused test는 신규 NaraCollectionCoverageVerifierTest, NaraCollectionCoverageMetadataParserTest, NaraCollectionRunCoverageIntegrationTest와 기존 NaraCollectionRunControllerTest, NaraCollectionRunReadinessControllerTest, NaraCollectionRunReadinessConsistencyTest, BidNoticeListSourcePayloadCollectionRunConcurrencyTest를 중심으로 실행한다. 저장 adapter의 원자성·부분 인증은 실제 finalizer를 사용하는 integration class에서 함께 검증한다. gradle-safe test --tests '*각 클래스명' 형태로 실행한다. Root는 제약 V30, run→operation 잠금, publication 이전 검증 위치를 코드로 재확인했고 독립 test matrix는 추후 별도 담당이 판단한다.

### Step 2 상세 전략 — root 설계 승인, 편집은 Step 1 검증 후 별도 gate

month 조회는 startDate/endDate 양 끝을 포함하는 2000~9998년 서울 날짜로 최대 93일의 일별 요약만 반환하고, day 조회만 48개 30분 칸을 반환한다. 연도 경계는 고정 48칸·4자리 ISO 날짜의 안전한 조회 표현 범위이며 원천 자료 제공 기간을 보장하지 않는다. 양 응답은 timeZone, asOf, selection(startDate/endDate/expectedGroups), operationalConfigured, autoRecoveryConfigured, nullable graceSeconds를 포함한다. 운영 설정은 인증이나 요청 버튼 권한을 의미하지 않는다. 자동 복구가 미구현인 조회 단계의 autoRecoveryConfigured는 false다. asOf는 증거·기간 계산 기준이며 실행 상태는 일관된 DB snapshot 기준이다.

그룹별 관리 범위 M은 운영 범위와 정상 접수된 과거 범위의 합집합이고, E는 M을 유예 기준으로 자른 확인 대상 범위, C는 E와 확정 근거 범위 합집합의 교집합이다. missing=E−C이며 E가 없으면 NOT_APPLICABLE, C가 없으면 MISSING, C와 missing이 모두 있으면 PARTIAL, missing이 없으면 VERIFIED다. UNKNOWN은 조회 불가·미지원처럼 판정 자체가 불가능한 경우에만 사용한다. MISSING은 실제 공고 유실이 아니라 검증 근거 부족이다. scopeStatus(OUTSIDE_SCOPE/PARTIAL/FULL), grace/future 구간, 진행 실행 수는 별도 축으로 반환한다.

listCoverage.operation은 BID_NOTICE_LIST로 고정한다. day의 그룹별 managedIntervals/eligibleIntervals/coveredIntervals/missingIntervals/graceIntervals/futureIntervals는 실제 경계로 자른 반개구간이며 coveredIntervals는 day-level evidence 식별자를 참조한다. evidence는 runId·group·window·verifiedAt·pageCount·totalCount를 직접 제공한다. totalCount는 등록/변경 중복이 가능한 원천 응답 행 수이지 고유 공고 수가 아니다. 요약 DurationSeconds는 선택한 그룹별 확인 대상 시간의 합계이며 실제 하루 길이와 구별한다. latestAttempt는 실제 startedAt와 runId 순서이며 lastSuccess와 분리한다. activeAttemptCount는 group·집계 모두 distinct runId다. legacy 실행은 알고 있는 조회 조건의 unverifiedAttempt로만 표시하고 모든 그룹의 근거로 확대하지 않는다.

관리 범위 저장 port는 originKind/originKey/group 멱등 키로 DIRECT_BACKFILL_RUN을 strict BACKFILL 생성 transaction에서 등록한다. Step 3은 동일 port로 BACKFILL_REQUEST를 요청 접수 transaction에서 등록해 dispatch 실패에도 범위를 보존한다. 일부 업무의 요청은 해당 그룹만 관리하며 가상 실행을 만들지 않는다. 유예 설정이 없는 정상 접수된 과거 범위는 현재 시각까지만 확인 대상으로 표시하고 자동 복구는 비활성이다. 미래 window를 끝나기 전에 인증한 근거는 시간이 흘러도 완료로 표시하지 않는다.

scope, verification+plan, 실제 attempt는 각 한 번의 bounded batch SQL로 읽으며 각 10,000행의 limit+1 초과를 전용 NCC/400과 범위 축소 안내로 거절한다. 하루 응답의 근거 참조도 30,000개를 넘으면 참조 배열 복사·JSON 직렬화 전에 거절한다. 부분 집합을 잘라 VERIFIED로 만들지 않는다. 실패 실행에 보존된 그룹 인증도 조회하고, verifiedAt가 windowEndExclusive보다 빠른 근거는 제외한다. day의 상세 확보는 별도 UNKNOWN/counts=null을 반환할 수 있으나 실제 상세 상태 연결은 Step 4의 미완료 책임이다.

operationalStart는 분 경계로 검증한다. 원래 asOf를 응답하면서 eligible cutoff는 floorMinute(asOf−grace), 미래 시작은 ceilMinute(asOf)로 계산한다. 정확한 분 경계는 그대로이며, 미완성 현재 분은 미래가 아닌 유예/대기 구간에 둔다. grace가 null이어도 완료된 분까지만 확인 대상이다. 모든 구간은 관리 범위로 clip하여 소수초 부족 구간이나 원천에 질의할 수 없는 조각을 만들지 않는다.

파일 범위는 interval domain, application query input/output·service, managed-scope output port, persistence query adapter, admin controller/DTO, 운영 설정 및 additive migration(잠정 V112), 기존 create의 scope 등록 hook이다. 검증은 clip/union/subtract, 00:15 시작, 유예·미래 선조회, 부분 그룹·실패 실행, 중복 근거, scope 부분집합, 실제 active/legacy, SQL 상한, 기존 인증의 401/403 경계를 포함한다.

### Step 3a 상세 전략 — root 승인된 순수 실제 구간 실패 정책

신규 production은 domain/bid/collectionrange의 NaraRangePolicyEvent.kt, NaraRangeFailureDecision.kt, NaraRangeFailurePolicy.kt, NaraRangeAttemptFence.kt 네 파일이다. 검증은 같은 domain test 경계의 NaraRangeFailurePolicyTest.kt와 NaraRangeAttemptFenceTest.kt 두 파일이다. 실제 migration/HTTP/claim DTO/dispatch/잠금 구현은 이 단계에 포함하지 않는다.

eventId는 멱등 식별자이고 별도 policySequence는 동일 group 잠금 안에서 terminal/reset을 확정할 때 증가시킨 서버 수락 순서라는 facts 계약이다. PK·UUID·동일 timestamp·입력 배열 순서로 순서를 추정하지 않는다. 같은 event/group sequence/attempt terminal의 완전 동일 재전달만 한 번 계산하고 다른 window/type/시각/내용은 충돌이다. 관리자 재개는 null attemptId를 서로 같은 terminal로 묶지 않는 독립 event다.

실제 group×[start,end) overlap을 endpoint sweep으로 분할한다. 각 조각에서 실제 검증 성공 또는 명시적 관리자 재개 이후의 연속 source/최종 normalization 실패 1/2/3회는 10분/30분/2시간, 4회는 NEEDS_REVIEW다. 전체 이력은 영구 보존하며 새 request/FORCE/기간분할/transport retry는 reset하지 않는다. 성공 reset은 실제 certificate의 group/window에 한정한다. 30분 lattice로 인접 미시도 시간을 확대하거나 페이지 도착으로 시간별 성공을 추정하지 않는다.

입력 10,000개, 출력 20,001개 상한을 넘으면 전체 거절한다. 경계 정렬과 이 정책 내부의 sequence-rank Fenwick count/ordered reset set으로 O(N log N) 시간·O(N) 메모리를 유지한다. 범용 자료구조나 외부 의존성을 추가하지 않는다. 작은 고정 seed 무작위 fixture를 테스트 전용 단순 O(N²) oracle과 비교한다.

이미 수락된 동일 terminal 보고는 이후 lease/deadline/세대 변경에도 최초 결과·시각을 반환하며 event를 추가하지 않는다. 다른 terminal은 충돌이고 최초 새쓰기에만 generation, claim reset watermark 이후 겹친 reset, leaseExpiresAt과 고정 processingDeadlineAt을 검사한다. 관리 재개는 겹친 활성 attempt가 있으면 거절한다. 최초 실제 제출 이후의 submissionDeadlineAt/제출 횟수는 정상 계획 큐 대기·processing deadline·논리 원천 실패 횟수와 분리한다. 정책 함수는 순수 결정만 하며 실제 DB 원자성·저장 이력·generation fence 입증은 후속 단계 책임이다.

후속 순서는 3b 요청 preview/accept·관리범위·예약, 3c 불변 attempt↔run binding·claim/progress, 3d terminal·generation fence, 3e 유한 dispatch/recovery·혼합 버전 활성화 gate, 3f consumer 연동 회귀이며 각각 별도 전략/편집 gate를 거친다.

### Step 3b 상세 전략 — root 설계 인수, 제품 편집은 Step 3a 검증 후 별도 gate

이 단계는 LIST 요청의 미리보기·접수·예약·접수 이력 조회만 구현한다. operation은 BID_NOTICE_LIST이며 상세 항목을 가짜 실행 대상으로 만들지 않는다. 신규 기능은 default-off이고 비활성 preview/create는 명시적인 오류다. 기존 coverage 조회·legacy 실행은 유지한다. 실제 claim/attempt 발급·run binding·dispatch·외부 호출·기존 strict ingress/complete/failure 변경은 포함하지 않는다. 전역 live/manual 중복 방지는 후속 혼합 버전 활성화 gate가 모든 진입 경계를 연결하기 전에는 보장하지 않는다.

#### 입력과 미리보기

selection은 windowStart/windowEndExclusive/expectedGroups이고 UTC 반개구간, 분 정렬, 서버 기준 과거 완료분, 지원 6그룹의 부분집합을 검증한다. 요청 기간은 최대 31일, pageSize는 1~1,000, mode는 MISSING_ONLY/FORCE다. 실제 실행 구간은 서울 날짜 경계로 나누고 그룹별 차감·차단 뒤 정확히 같은 window의 그룹만 묶는다. target은 최대 1,000개이며 가상 30분 run을 생성하지 않는다.

selection 양 끝은 서울 날짜 2000~9998년의 안전한 표현 범위로 제한한다. 극단적인 Instant를 SQL timestamp 또는 서울 시각으로 변환하기 전에 범위를 확인하고 지원 밖 입력은 400으로 거절한다. 이는 날짜 표현 경계이며 원천이 해당 연도의 자료를 제공한다는 보장이 아니다.

POST /api/v1/admin/nara/range-collection-previews는 selection/mode/pageSize만 받으며 reason을 받지 않고 상태를 변경하지 않는다. 응답은 previewedAt/expiresAt/stateFingerprint, normalizedSelection, operation/mode/pageSize, selectedIntervals, executableTargets(windowStart/windowEndExclusive/expectedGroups), excludedIntervals(group/start/endExclusive/reason/failureCount/nextEligibleAt), conflictingIntervals(group/start/endExclusive/reason/targetId/status), forceConfirmationRequired/pollAfterSeconds다. selected/accepted/excluded/conflictingGroupDurationSeconds와 각각의 구간·target 수를 분리한다. 기간 합계는 선택 그룹별 시간의 합이지 실제 wall-clock 길이가 아니다.

Preview는 페이지 없는 하나의 확인 문서다. 선택·실행·제외·경합 구간 합계 10,000개 및 실행 target 1,000개를 넘으면 배열 복사·JSON 생성 전에 전용 400으로 전체 거절한다. 근거/정책 event/예약 snapshot은 각 10,000행의 limit+1 초과를 거절하며 중간 절단으로 실행 가능·전체 인증을 만들지 않는다.

stateFingerprint는 정규화 selection/mode/pageSize와 안정적인 근거·정책 sequence·예약 상태 및 실행 계획에 결합한 결정적 digest다. raw URL/원문/비밀을 포함하지 않고 인증 토큰으로 사용하지 않는다. 현재 asOf 자체를 hash에 넣지 않으며 시간 경과로 실제 eligible/backoff 또는 계획이 달라지면 재확인을 요구한다. 접수 시 previewedAt의 미래·2분 초과를 거절하지만 클라이언트가 제공하는 시각이므로 서버 발급 TTL 인증이라고 주장하지 않는다. 안전 보장은 접수 잠금 아래 현재 상태와 계획을 재계산해 fingerprint를 대조하는 데 있다.

#### 접수·멱등·상태

POST /api/v1/admin/nara/range-collection-requests는 동일 selection/mode/pageSize와 requestKey/reason/preview(previewedAt/stateFingerprint)/forceConfirmed를 받는다. requestKey는 canonical lowercase UUID 36자, reason은 1~500자다. requestId/targetId는 DB BIGINT이며 HTTP에서는 정밀도를 잃지 않는 10진 문자열로 노출한다. 감사 actor는 현재 인증된 service principal에서 얻고 requestedBy를 받거나 사람 관리자 신원으로 추정하지 않는다.

멱등 업무 본문은 정규화 selection/mode/pageSize/reason/forceConfirmed이며 일회성 preview 메타는 본문 hash에서 제외한다. 동일 key+본문이면 최초 결과 반환을 preview 만료·현재 상태·quota보다 우선한다. 다른 본문은 409다. 현재 기능은 요청 이력 삭제나 key 재사용을 제공하지 않으며 이를 전사 영구 보존 정책 확정으로 확대하지 않는다. 모든 202의 data에는 requestId/requestKey가 반드시 있다.

요청 상태 ACCEPTED는 하나 이상의 실제 target이 접수되었다는 뜻이지 원선택 완료가 아니다. target 초기 상태는 QUEUED(아직 claim/attempt/run 없음), 그룹 예약은 HELD다. 일부 실행+일부 제외/경합은 selectionFullyScheduled=false와 별도 합계·구간으로 표시한다. NO_ACTION은 MISSING_ONLY에서 선택한 모든 구간·그룹이 실제 인증으로 이미 충족된 경우에만 target 0개로 접수하고 관리 범위를 등록한다. FORCE는 기존 인증도 실행 대상으로 남기되 진행 예약·backoff·NEEDS_REVIEW를 우회하지 못한다. 차단·미지원 때문에 실행 대상이 0개면 NO_ACTION 대신 사유 있는 409다. 후속 실행 상태 전이와 부분 요청 최종 완료 의미는 별도 gate에서 정의하며 현재 PENDING/COMPLETED나 가짜 run을 만들지 않는다.

복구에 필요한 오류는 error.data에만 두지 않고 서로 다른 공개 code로 구분한다. PREVIEW_EXPIRED, STALE_PLAN, REQUEST_KEY_CONFLICT, NO_EXECUTABLE_TARGETS는 각각 409이고 입력/상한은 400, 신규 접수 quota는 429다. 기존 CommonResponse·권한 경계를 유지하며 browser internal token 우회나 새 로그인/권한 모델을 만들지 않는다.

#### 저장·잠금·접수 제한

잠정 V113은 편집 직전 main/인접 worktree migration과 다시 대조한다. 새 테이블은 group_guard(6그룹 PK/policy_sequence), actor_admission_guard(actor PK), request(global request_key unique/업무 본문 hash/actor/접수 시각/선택·mode·pageSize·reason/접수 계획 요약), request_interval(불변 접수 당시 실행·제외·경합 구간/사유), target(실제 실행 window/상태/고정 queue deadline), target_group(그룹별 예약 상태), policy_event(event_id unique/group+sequence unique/group+nonnull attempt terminal unique/실제 구간·종류·최초 확정 시각)다. nullable admin resume attempt를 하나의 공통 terminal로 묶지 않는다. 실제 terminal event 쓰기는 3d 책임이다.

request는 actor+accepted_at 및 활성 actor+status 조회 index를 가진다. request_interval은 request FK/요청 내 순번 unique와 SELECTED/ACCEPTED/EXCLUDED/CONFLICTING 종류를 저장하여 원선택 그룹도 복원한다. target_group의 HELD/NEEDS_REVIEW overlap에는 group/window index와 실제 start<선택end AND end>선택start 조건을 사용한다. 그룹 예약에 부모 target window를 중복 저장하면 target(id,start,end)의 복합 FK로 불일치를 막는다. 모든 실제 window는 유효 순서와 분 경계를 검사한다. policy_event의 verification(runId,group) FK는 인증 존재와 그룹 참조만 보호하며 event window의 정확한 일치까지 보장하지 않는다. 3d writer가 인증 plan의 실제 window와 event 범위 관계를 검증한다. attempt FK는 실제 attempt 테이블을 도입할 3c의 새 migration에 연결하며, 기존 V111을 수정하지 않는다.

잠금 순서는 actor admission → 정렬된 group guard → target/attempt → run → operation으로 고정한다. 기존 run→operation 상대순서를 유지하고 후속 terminal에서 run/op 뒤 group을 잡는 역순을 허용하지 않는다. 신규 접수는 기존 key 비잠금 확인 → actor 잠금 → key 재확인 → group 잠금 → key 재확인 → 현재 서버 시각과 최종 quota → overlap snapshot/현재 계획 재검산 → request insert 순서다. 같은 actor의 서로 다른 구간 접수도 quota를 우회하지 못한다. 서로 다른 actor가 같은 global key로 그룹 잠금을 기다렸다면 최초 커밋된 동일 본문의 복원을 TTL·quota·현재 예약 판정보다 우선한다. INSERT ON CONFLICT 뒤에도 기존 본문을 대조하며, request 신규 insert 승자만 target/interval/예약과 BACKFILL_REQUEST managed scope를 같은 transaction에 저장한다. 충돌 loser는 같은 본문이면 기존 결과, 다르면 409이며 scope/target을 추가하지 않는다.

접수 transaction은 READ_COMMITTED이며 모든 관련 group 잠금 획득 후 현재 근거·예약을 읽는다. 읽기 전용 조회의 REPEATABLE_READ를 그대로 접수에 옮기지 않는다. 잠금 대기 전에 고정된 snapshot으로 먼저 커밋한 예약을 놓치지 않도록 사전 preview/멱등 조회와 잠금 뒤 판정을 분리한다. 서로 다른 actor의 같은 group 경합 검증은 두 번째 worker의 실제 잠금 대기와 첫 commit 뒤 새 예약의 가시성을 확인한다.

최초 신규 접수의 기본 제한은 service actor별 최근 60초 10개 및 활성 ACCEPTED 요청 20개다. 양수 설정값으로 관리하고 NO_ACTION 신규 접수도 횟수에 포함한다. 이미 접수한 동일 본문의 재응답은 제한에 세지 않는다. 이는 요청 접수 quota이며 원천 API 호출 예산(MAT-218)을 구현했다는 뜻이 아니다. 외부 I/O는 접수 transaction에 없다.

#### 조회와 복구 경계

GET requests?page&size는 목록, GET /{requestId}?targetPage&targetSize&intervalPage&intervalSize는 상세, GET /by-key/{requestKey}는 응답 유실 복원이다. 각 size는 최대 100이고 각 목록에 totalElements/totalPages를 반환한다. 상세에는 접수 당시 normalizedSelection/mode/pageSize, 실행·제외·경합 구간/요약, request 상태/acceptedAt/actor, target 상태/queueDeadlineAt 및 아직 없는 attempt/runId의 null을 영속 자료에서 복원한다. 현재 상태로 과거 접수 계획을 다시 계산하지 않는다. by-key는 primary DB의 커밋된 자료를 읽으므로 404는 최초 POST 미커밋일 수 있으며 실패 확정을 뜻하지 않는다.

정상 계획 큐의 queueDeadlineAt, 최초 실제 제출부터 고정한 submissionDeadlineAt/시도 횟수, 첫 claim부터 고정한 processingDeadlineAt은 별개다. queueDeadlineAt은 이 단계에서 실제 기본 7일, 설정 범위 1~30일로 최초 acceptedAt+당시 설정값을 한 번 저장한다. target이 없는 NO_ACTION에는 기한이 없고 재요청/설정 변경으로 연장하지 않는다. 3b는 만료된 HELD 예약도 자동 해제하지 않으며 실제 만료→검토 필요 전이와 집행은 3e 책임이다. 제출 5분·최대 3회/처리 30분은 3e에서 다시 검토할 후보이며 이 단계에서 실행하지 않는다. 큐·제출·처리권 불명확 소진은 원천 실패 4회에 가산하지 않고 명시 검토 차단을 보존하는 방향이다. 관리자 재개는 FORCE와 다른 action으로 후속 3d/e에서 이력 보존·새 budget 경계를 정한다.

#### 정확한 파일과 focused 검증

모든 Kotlin 경로의 prefix는 mate-api/src/main/java/kr/co/mate/mate_api다. 신규 파일은 다음으로 제한한다.

- adapter/input/web/bid/NaraRangeCollectionController.kt, request/NaraRangeCollectionRequests.kt, response/NaraRangeCollectionResponses.kt
- application/port/input/bid/collectionrange/NaraRangeCollectionUseCase.kt, NaraRangeCollectionCommands.kt, NaraRangeCollectionResults.kt
- application/port/out/bid/collectionrange/NaraRangeReservationPort.kt, command/NaraRangeRequestSaveCommand.kt
- application/service/bid/collectionrange/NaraRangeCollectionPreviewService.kt, NaraRangeCollectionRequestService.kt, NaraRangeCollectionQueryService.kt
- domain/bid/collectionrange/NaraRangeRequestPlan.kt, NaraRangeRequestPlanner.kt, NaraRangeAdmissionPolicy.kt
- adapter/out/persistence/bid/collectionrange/NaraRangeReservationAdapter.kt, NaraRangeReservationSnapshotReader.kt, NaraRangeRequestQueryAdapter.kt
- global/config/properties/NaraRangeCollectionProperties.kt, global/exception/NaraRangeCollectionErrorCode.kt
- mate-api/src/main/resources/db/migration/V113__nara_range_collection_reservations.sql(잠정)

기존 managed scope port를 재사용하고 Step1 run/ingress 파일은 수정하지 않는다. 검증 파일은 같은 책임 경계의 NaraRangeRequestPlannerTest, NaraRangeCollectionPreviewServiceTest, NaraRangeCollectionRequestServiceTest, NaraRangeReservationIntegrationTest, NaraRangeCollectionControllerTest다. gradle-safe scoped format/test로 부분 overlap·MISSING_ONLY/FORCE·NO_ACTION·미리보기 변경·응답 유실·같은 key·quota·bounded read를 검증하고, 실제 DB 경합은 두 worker 진입 barrier와 DB 잠금 관측으로 증명한다. 3a 실제 검증 통과와 별도 step 편집 승인 전에는 이 제품 파일을 만들지 않는다.

### Step 3c-1 상세 전략 — 접수 페이지 읽기 기반

승인 파일은 production의 application/port/input/bid/collectionrange/NaraRangeAcceptedPageSnapshot.kt, application/port/out/bid/collectionrange/NaraRangeAcceptedPageProgressPort.kt, adapter/out/persistence/bid/collectionrange/NaraRangeAcceptedPageProgressReader.kt 및 테스트 NaraRangeAcceptedPageProgressReaderIntegrationTest.kt, NaraRangeAcceptedPageSnapshotTest.kt의 5개다. HTTP, UseCase, claim/attempt/run binding, migration, 기존 ingress/완료 경계는 바꾸지 않는다.

read(runId: Long)는 runId, 기존 coveragePlan, operationStatus와 groups(group, pages(pageNo:Int,totalCount:Long,itemCount:Int,normalizationStatus))를 반환한다. 그룹은 기존 source/query 이름 순서, 페이지는 pageNo 순서이며 중복 pageNo는 NRC010이다. RECEIVED/PROCESSING/RETRY_WAIT/PROCESSED/PARTIALLY_PROCESSED/FAILED를 모두 접수 상태로 보존한다. 실제 페이지별 totalCount 변경은 숨기지 않고 조회 완전성 인증과 분리한다. 빈 그룹은 그 snapshot에 커밋된 접수가 없다는 뜻일 뿐 이전 timeout ingress가 미커밋 상태가 아니라는 증명이나 source 재호출 허가가 아니다.

호출자는 read-only REPEATABLE_READ를 확보해야 하고 reader의 MANDATORY는 참여만 요구한다. 실제 후속 진입 서비스가 이 격리 계약을 집행한다. 같은 snapshot에서 header, metadata/job/raw 각각의 bounded count와 LEFT JOIN rows를 검산한다. 한쪽만 LIST로 선언한 job도 포함하며 정상 다른 operation은 제외한다. 해당 run LIST raw의 고아·삭제·교차 연결도 양방향으로 반드시 검출한다. run.start=plan.start 및 run.inclusiveEnd=plan.endExclusive−1초를 비교한다. plan 그룹/분 window/pageSize, metadata↔job의 group/page, 실제 raw/job 연계와 cardinality(metadata.row_identities)=job.item_count=raw.item_count를 검증한다. PAGE의 실제 response page/size와 EXPLICIT_NO_DATA의 page1/total0/item0 및 nullable 응답 page/size를 기존 계약대로 구분한다.

원문/request_params/requestKey/row 식별자 배열은 선택하지 않는다. 저장 enum의 미지원 값, 계획 없음, invalid_reason, 삭제·고아·연계 손상은 valueOf 예외 500이나 일부 누락 대신 전체 NRC010이다. 종류별 count와 rows는 60,000+1로 초과를 확인해 전체 NRC002로 거절한다. 실제 원자 ingress·정규화 상태·각 손상·상한·RR 동시 snapshot을 DB로 검증하고, 6×10,000 페이지의 실제 Spring Jackson 직렬화 fixture가 8MiB 이내인지 검증한다. 이 크기는 foundation 결과 기준이며 후속 bound HTTP 전체 envelope는 별도 검증한다. focused 검증은 gradle-safe scoped format과 위 2클래스 및 ArchitectureTest의 단일 실행이다.

### Step 3c2a 상세 전략 — 서버 시도 준비와 최초 실행 연결

이 단계는 외부 HTTP/dispatch 없이 내부 input use case로 PREPARED attempt와 최초 claim을 저장한다. 만료 작업자 교체, generation 증가, lease 갱신, ingress/normalizer/terminal 변경은 제외한다. 동작 활성화는 기존 default-off를 유지하며 실제 소비는 저장 fence가 연결된 뒤 별도 gate를 거친다.

prepare(targetId)는 저장된 immutable target/window/groups/request.pageSize만 사용한다. target은 부모 원선택 범위 안의 서울 한 날짜 실행 구간이며 그룹은 SELECTED 원그룹의 부분집합인지 대조한다. PREPARED도 attempt 그룹과 target 그룹이 정확히 일치해야 복원한다. 그룹 잠금 전 조회는 잠금 선택용이며 정렬 group→target/attempt 잠금 뒤 identity를 재대조한다. 최초 1개의 논리 attempt와 결정적 DAG ID/run key를 준비하고, 기존 prepare는 설정·deadline 변경에도 최초 결과를 복원한다. PREPARED의 target은 QUEUED이고 실제 attemptId는 있지만 runId는 없다. 다음 논리 attempt 생성은 이 단계에 포함하지 않는다.

첫 claim은 requestId/targetId/attemptId/dagRunId/claimKey를 대조하며 외부 제출 확인보다 빨리 도착해도 서버 준비 identity가 맞으면 허용한다. 그룹→target/attempt→run-key advisory→run→operation 순서를 지키고 잠금 뒤 Clock으로 판정한다. 기존 run create use case를 같은 READ_COMMITTED transaction에서 호출해 strict LIST plan, run/operation, 기존 DIRECT_BACKFILL_RUN managed scope, attempt binding을 함께 저장한다. 최초 binding에서 duplicate run이 반환되면 동일 plan의 active/terminal/deleted run도 자동 입양하지 않고 NRC010으로 rollback한다. 정상 응답 유실 복원은 이미 저장된 동일 claim binding 분기에서만 수행한다.

CLAIMED는 target RUNNING과 실제 runId를 함께 저장하지만 기존 LIST operation의 PENDING은 바꾸지 않는다. same claimKey 재응답은 최초 generation=1, claimedAt/lease/processing deadline/run을 보존하고 현재 claimValidity/asOf를 따로 반환한다. 새 key는 거절하며 만료 takeover를 하지 않는다. claimKey는 소비자가 고정 namespace UUIDv5(DAG run ID+논리 task ID+map index, try_number 제외)로 재구성하는 비밀이 아닌 멱등 identity다. 현재 시각 유효성은 아직 없는 ingress 쓰기 fence나 네트워크 exactly-once 보장이 아니다.

처리 마감은 첫 claim에서 기본 1,800초(설정 60~86,400초), lease는 기본 120초(30~900초, 전체 처리 마감 이하)로 한 번 저장한다. queueDeadline과 구분하며 중복 요청·설정 변경으로 재계산하지 않는다. 이 값은 default-off 입력 안전 범위이며 운영 처리량 설정은 실제 dispatch 단계에서 다시 검토한다. RC claim 안에서 접수 progress snapshot을 읽지 않고 후속 별도 read-only RR use case가 그 책임을 가진다.

V114(편집 직전 충돌 재확인)는 attempts/attempt_groups, target.current_attempt_id와 대상 일치 FK, PREPARED/CLAIMED nullable 형태 CHECK, run unique binding/최초 연결 후 불변 보호, policy_event의 실제 attempt FK를 추가한다. attempt 그룹 identity도 불변이며 정책 순서는 NULL에서 최초 값으로 한 번만 저장한다. 이후 lease 연장이나 takeover는 별도 migration 계약이 필요하다. 기존 V113은 수정하지 않는다. 조회도 QUEUED 미준비/준비 및 RUNNING의 실제 attempt/run ID를 같은 단계에서 반환하며 기존 Admin 계약에 맞춰 attemptId는 HTTP 십진 문자열, runId는 기존 숫자를 유지한다.

최초 attempt는 requestId/targetId/window/pageSize/groups/queueDeadline 전체 identity를 불변 snapshot으로 저장한다. PREPARED/CLAIMED 재진입은 현재 대상과 최초 snapshot 전체를 대조하며 달라지면 NRC010으로 거절하고, 응답과 새 run 생성은 최초 snapshot만 사용한다. 최초 준비 이전의 부모 요청 불변 정책은 이 snapshot의 보장 범위가 아니며 부모 전체 trigger를 추가하지 않는다. 최초 run-key advisory 뒤 삭제된 run까지 최소 존재 조회로 선점을 거절하며 기존 create의 duplicate 결과도 방어적으로 거절한다.

승인 production 신규 9파일은 domain/bid/collectionrange/NaraRangeAttemptBinding.kt; application/port/input/bid/collectionrange/NaraRangeAttemptUseCase.kt, NaraRangeAttemptCommands.kt, NaraRangeAttemptResults.kt; application/port/out/bid/collectionrange/NaraRangeAttemptPort.kt, command/NaraRangeAttemptWriteCommands.kt; application/service/bid/collectionrange/NaraRangeAttemptService.kt; adapter/out/persistence/bid/collectionrange/NaraRangeAttemptPersistenceAdapter.kt; resources/db/migration/V114__nara_range_collection_attempt_binding.sql이다. 기존 6파일은 NaraRangeRequestPlan.kt, NaraRangeCollectionResults.kt, NaraRangeRequestQueryAdapter.kt, NaraRangeCollectionResponses.kt, NaraRangeCollectionProperties.kt, NaraRangeCollectionErrorCode.kt로 제한한다.

신규 검증 3파일은 NaraRangeAttemptBindingTest.kt, NaraRangeAttemptServiceTest.kt, NaraRangeAttemptBindingIntegrationTest.kt이며 기존 NaraRangeReservationIntegrationTest.kt의 실제 attempt FK fixture와 NaraRangeCollectionControllerTest.kt의 실제 nullable ID mapper 회귀만 보완한다. 첫 claim 뒤 예외의 run/plan/managed scope/binding 전체 rollback, 같은/다른 claimKey 경합(진입 barrier와 DB blocking 관측), 응답 유실 재호출, orphan run 선점, 설정·deadline 고정과 실제 조회 projection을 검증한다. focused는 신규·기존 NaraRange* 및 ArchitectureTest를 공용 gradle-safe 단일 세션으로 실행한다.

### Step 3c2b 상세 전략 — 현재 lease의 유한 갱신

최초 claim의 lease_expires_at/claimedAt/processingDeadline/identity는 불변으로 두고 current_lease_expires_at만 갱신한다. V115(편집 직전 번호 충돌 확인)는 기존 CLAIMED의 current lease를 최초 lease로 이관하고 PREPARED는 null, 신규 첫 claim도 current=initial/renewalSequence=0을 원자 저장한다. 고정 hard deadline 안에서 max(현재 lease, min(서버 now+설정 leaseSeconds, hard deadline))을 수락하며 설정 감소로 줄이지 않는다. takeover, generation 증가, 소비자·HTTP·ingress/normalizer 변경은 제외한다.

내부 renewal 입력은 최초 request/target/attempt/DAG/claimKey/generation identity와 renewalSequence/renewalKey다. 고정 namespace UUIDv5(attemptId+generation+sequence)를 소비자가 재구성하고 후속 bound progress가 last/next sequence를 권위 값으로 제공한다. 서버는 임의 sequence를 추정하지 않는다. 마지막 수락 sequence/key의 완전 동일 재전송은 최초 갱신 결과를 복원하고 더 늘리지 않는다. 마지막보다 오래된 요청·같은 sequence의 다른 key·건너뛰기는 409이며 과거 응답 복원 미지원이지 실행 실패 증거가 아니다. 마지막 sequence/key/grantedAt/currentLease만 저장해 무한 갱신 ledger를 만들지 않는다. Long 최댓값에서 새 sequence는 거절하되 마지막 replay는 가능하다.

RC group→target/attempt 순서로 고정 identity를 잠그고 대조한다. 저장 reader부터 RELEASED 등 현재 비활성과 고정 identity 조회를 분리하되 기존 prepare/claim의 active/HELD guard는 유지한다. 마지막 replay는 고정 claim identity 확인 후 설정·현재 상태·expiry/reset의 신규 쓰기 guard보다 우선한다. 신규 갱신만 CLAIMED/currentAttempt/RUNNING/HELD 및 일치하는 claimKey/generation, now<currentLease와 now<hardDeadline, claim 당시 watermark 이후 같은 group/window의 실제 reset 없음이 필요하다. reset은 정책 sequence와 실제 overlap EXISTS로 읽고 무관 구간 reset은 제외한다.

최초 claim 응답은 원래 값을 유지하고 AttemptResult의 currentLeaseExpiresAt를 별도 노출한다. BindingPolicy의 시간 유효성은 current lease를 사용한다. RenewalResult는 수락 sequence/key/grantedAt/grantedLeaseExpiresAt와 replay, current lease/asOf/현재 상태(VALID/LEASE_EXPIRED/HARD_DEADLINE/RESET/INACTIVE)를 구별한다. 수락 이력 복원은 현재 쓰기 권한이나 HTTP 호출 중 heartbeat 보장이 아니다. 동기 source/ingress timeout/retry와 heartbeat 여유는 소비자 연결에서 따로 검증한다.

승인 production 신규 6파일은 domain/bid/collectionrange/NaraRangeLeaseRenewal.kt; application/port/input/bid/collectionrange/NaraRangeLeaseRenewalUseCase.kt, NaraRangeLeaseRenewalCommand.kt, NaraRangeLeaseRenewalResult.kt; application/service/bid/collectionrange/NaraRangeLeaseRenewalService.kt; resources/db/migration/V115__nara_range_collection_lease_renewal.sql이다. 기존 7파일은 NaraRangeAttemptBinding.kt, NaraRangeAttemptPort.kt, command/NaraRangeAttemptWriteCommands.kt, NaraRangeAttemptPersistenceAdapter.kt, NaraRangeAttemptService.kt, NaraRangeAttemptResults.kt, NaraRangeCollectionErrorCode.kt다. 기존 foundation snapshot/HTTP DTO는 변경하지 않는다.

신규 검증은 NaraRangeLeaseRenewalPolicyTest.kt, NaraRangeLeaseRenewalServiceTest.kt, NaraRangeLeaseRenewalIntegrationTest.kt이며 기존 NaraRangeAttemptBindingIntegrationTest.kt에서 신규 첫 claim의 초기/current 분리만 보완한다. 기존 BindingTest/AttemptServiceTest의 Kotlin copy fixture는 현재 lease를 명시하여 기본값 재계산을 가정하지 않는다. 마지막 갱신의 응답 유실·만료/해제/reset/currentAttempt 포인터 변경 뒤 replay, 다음/과거/skip/다른 key·sequence overflow, 실제 DB 경합(barrier+pg_blocking_pids), 갱신 rollback, 초기 lease만 만료되고 current는 유효한 claim 재응답을 검증한다. V114 CLAIMED/PREPARED 이관은 기존 테스트 PostgreSQL 안의 테스트 전용 별도 빈 DB에서 실제 V114→V115를 적용하며 기존 DB나 컨테이너를 교체하지 않는다. 공통 gradle-safe scoped format/focused test/Architecture 단일 실행으로 확인한다.

### Step 3c3 상세 전략 — 연결된 접수 현황과 내부 HTTP

POST /internal/v1/nara/range-collection/attempts/{attemptId}/claim 및 /{attemptId}/lease-renewals, GET /{attemptId}/progress?requestId=...&targetId=...만 공개한다. prepare는 내부 dispatch 책임으로 남긴다. 기존 internal 인증과 CommonResponse/200 data를 사용하며 성공 조회를 cache하지 않는다. request/target/attempt ID, generation, renewalSequence는 양수 Long의 canonical 십진 문자열이며 runId는 기존 JSON number다. progress.lastRenewalSequence만 0을 허용하고 MAX의 nextRenewalSequence는 null이다. null 필드는 키를 보존하고 시각은 UTC ISO-8601이다. claim.leaseExpiresAt는 모든 응답에서 최초 lease이며 currentLeaseExpiresAt와 구별한다.

HTTP의 명시적 문자열 형식·overflow·UUID 검증과 GET 필수 query 누락은 NRC001/400이다. 깨진 JSON, 문자열 대신 다른 JSON token, 필수 body 값 누락은 기존 framework 예외 변환의 C001/400을 유지하며 전역 handler를 바꾸지 않는다. 마지막 갱신만 복원하는 현재 계약에서 renewal의 grantedLeaseExpiresAt와 currentLeaseExpiresAt는 같고, 최초 수락 시각과 현재 유효성은 별도 필드로 표현한다.

진척 조회는 독립 REQUIRES_NEW read-only REPEATABLE_READ로 target/attempt/원래 계획·현재 lease/reset·3c1 접수 snapshot을 읽는다. outer RC에 합류해 격리가 낮아지는 일을 피하고 실제 outer RC 테스트로 확인한다. output adapter는 findAttempt와 lockAttempt의 bounded mapping을 공유하되 조회에서 FOR UPDATE나 쓰기를 하지 않는다. 입력 ID 형식/overflow는 NRC001/400, 없는 대상·시도는 NRC009/404, 다른 request/target 조합은 NRC011/409, 저장 계획·연계 손상은 NRC010/409로 닫는다. 소속 검산은 한 개 ID의 bounded 비잠금 조회로 가능하며 다른 target의 잠금을 취하지 않는다.

progress는 requestId/targetId/attemptId/attemptNumber/dagRunId/attemptStatus/targetStatus/isCurrentAttempt/coveragePlan/preparedAt/queueDeadlineAt/runId/claim/lease/currentValidity/asOf/acceptedPageSnapshot을 반환한다. PREPARED는 runId/claim/lease/접수 snapshot이 명시 null이고 NOT_CLAIMED이며 가상 실행을 만들지 않는다. CLAIMED는 run ID와 plan이 binding과 완전히 같은 기존 접수 snapshot만 반환한다. lease는 currentLeaseExpiresAt/lastRenewalSequence/lastRenewalKey/lastRenewedAt/nextRenewalSequence다. progress 전용 상태는 NOT_CLAIMED/VALID/LEASE_EXPIRED/HARD_DEADLINE/RESET/INACTIVE 6값이며 기존 renewal 5값은 변경하지 않는다. 만료·RELEASED·현재 포인터가 바뀐 과거 시도도 불변 identity가 같으면 이력을 읽고 INACTIVE 등을 별도 표시한다. 서버 응답 identity는 소비자가 자신의 문맥과 대조해야 한다.

신규 production 7파일은 application/port/input/bid/collectionrange/NaraRangeAttemptProgressUseCase.kt, NaraRangeAttemptProgressQuery.kt, NaraRangeAttemptProgressResult.kt; application/service/bid/collectionrange/NaraRangeAttemptProgressService.kt; adapter/input/web/bid/NaraRangeAttemptController.kt; request/NaraRangeAttemptRequests.kt; response/NaraRangeAttemptResponses.kt다. 기존 2파일은 NaraRangeAttemptPort.kt, NaraRangeAttemptPersistenceAdapter.kt의 비잠금 읽기/공통 mapping만 변경한다. migration/기존 완료·실패/dispatch/ingress/normalizer/기능 활성화는 제외한다.

신규 tests 4파일은 NaraRangeAttemptProgressServiceTest.kt, NaraRangeAttemptProgressIntegrationTest.kt, NaraRangeAttemptControllerTest.kt, NaraRangeAttemptResponseTest.kt다. 실제 RR에서 ingress/renewal commit 중 반쪽 snapshot 없음, outer RC와 격리 독립, 읽기 무변경·row lock 없음, PREPARED/만료/해제/과거 포인터/다른 identity/plan mismatch, 문자열 강제·양수/overflow/UUID/명시 null, 실제 보안 체인 401/허용 token, 최대 6×10,000페이지의 최종 CommonResponse Jackson 직렬화 8MiB 이하를 검증한다. 빈 페이지는 진행 중인 ingress 종료나 즉시 원천 재호출 허가가 아니다. currentValidity는 실제 쓰기 fence가 아니며 소비 활성화는 후속 쓰기 경계와 혼합 버전 gate 검증 전까지 하지 않는다.

### Step3d-1: 실제 쓰기 transaction용 fence 기반

신규 production은 domain/bid/collectionrange/NaraRangeWriteOwnership.kt 및 NaraRangeWriteFencePolicy.kt, application/service/bid/collectionrange/NaraRangeWriteFenceService.kt 및 NaraRangeLockedWriteContext.kt, application/port/out/bid/collectionrange/NaraRangeWriteLinkagePort.kt, adapter/out/persistence/bid/collectionrange/NaraRangeWriteLinkagePersistenceAdapter.kt다. 기존 NaraRangeCollectionErrorCode.kt와 이 계획만 변경한다. 신규 NaraRangeWriteFencePolicyTest, NaraRangeWriteFenceServiceTest, NaraRangeWriteFenceIntegrationTest와 ArchitectureTest를 단일 gradle-safe로 검증한다.

application service는 실제 read-write READ_COMMITTED transaction인지 JDBC 연결과 Spring 상태로 검산한 뒤 MANDATORY로 참여한다. JDBC autoCommit도 false여야 하며 Spring metadata가 null이면 실제 연결의 격리를 확인한다. 비잠금 persisted job/run/attempt 연결 → 정렬 group → target/attempt → run/operation의 기존 포트를 조합하고 순수 policy와 fresh Clock으로 판정한다. SQL adapter는 bounded 최소 연결 사실만 읽으며 원문·requestKey·배열·비밀을 읽지 않는다. job row 잠금은 이후 실제 lifecycle 경계의 conditional UPDATE/FOR UPDATE가 단독 소유한다. caller의 null이나 key prefix만으로 legacy를 판정하지 않으며 삭제·고아 LIST 원문/손상된 binding은 정상 legacy로 돌리지 않는다. bound run key는 실제 attempt의 불변 key와 SQL에서 동일해야 한다. 정상 종료/권한 만료는 NRC015이며 연결 손상 NRC010과 구별한다. 쓰기 후 거절도 RuntimeException으로 전파해 앞선 token/횟수 UPDATE까지 전체 rollback하며 일반 처리 실패로 재분류하지 않는다.

반환 context는 Spring synchronization에 묶인 같은 transaction 전용이며 HTTP 처리권이 아니다. REQUIRES_NEW suspend/resume 및 종료 뒤 재사용은 거절한다. job 잠금 뒤 actual row/result identity를 대조하고, 마지막에는 잠금 보호된 identity·예약·현재 pointer·run/op·reset의 동일성 및 서버 시각을 다시 확인한다. 이 기반은 상태를 바꾸지 않는 writer용이며 terminal 자기 전이 허용은 별도 gate다. actual ingress/worker/failure/complete 연결, job column/status 추가, 외부 호출·기능 활성화는 제외한다.

### Step3d-2: bound worker의 실제 저장 경계 연결

신규 production은 application/service/nara/sourcepayloadjob/NaraSourcePayloadJobWriteGuard.kt다. 기존 11파일은 NaraRangeWriteLinkagePort, NaraRangeWriteLinkagePersistenceAdapter, NaraRangeWriteFenceService, NaraRangeWriteOwnership, NaraSourcePayloadJobClaimResult, NaraSourcePayloadJobClaimService, NaraSourcePayloadJobFailureService, NaraSourcePayloadJobExhaustedFailureService, NaraSourcePayloadJobCoordinator, NaraSourcePayloadJobRecoveryService, BidNoticeListSourcePayloadJobFinalizer다. 실제 worker의 공개 호출은 유지하고 claim result에 optional rangeOwnership만 추가한다. migration/job column/status/HTTP/ingress/terminal/dispatch 활성화는 제외한다.

Guard는 실제 job/run 및 존재하는 LIST raw 소속으로 Legacy/Bound를 구별한다. 명백한 unbound missing/deleted raw는 기존 handler의 기술적 영구 실패 흐름을 유지하며 range/source failure event를 만들지 않는다. bound raw 손상/교차 연결은 NRC010/no-write이며 caller owner null이나 원문 부재만으로 legacy로 내리지 않는다. 초기 routing과 actual job lock 뒤 소속이 다르면 상위 group을 역순으로 잠그지 않고 rollback한다.

각 실제 REQUIRES_NEW TX 안에서 상위 guard → 기존 job conditional UPDATE/FOR UPDATE → actual 반환 identity/current processingToken 검산 → 실제 저장 → fresh Clock 마지막 검산 순서를 적용한다. Claim은 실제 DB 반환값에 서버 owner를 붙이고, Finalizer는 lockedClaim을 권위로 사용한다. Page/BatchFailure 모두 actual raw ID와 대조하며 Page만 명시 run/op도 대조한다. RETRY_WAIT도 실제 job을 먼저 잠그며 소진 후보는 가짜 claim/token 없이 실제 candidate를 검산한다. 거절 RuntimeException은 선행 token/status/attemptCount·공고·membership·알림 기록 모두 rollback한다. NRC015는 no-processing, NRC010/016은 운영 오류로만 다루고 Coordinator/Recovery가 일반 처리 실패로 재분류하거나 성공 횟수를 올리지 않는다. closed-bound/손상 row의 반복 후보 문제는 catch만으로 해결하지 않으며 3e 서버 정리/조회 제외 전 활성화하지 않는다.

기존 단위 6파일은 NaraSourcePayloadJobClaimServiceTest, NaraSourcePayloadJobFailureServiceTest, NaraSourcePayloadJobCoordinatorTest, NaraSourcePayloadJobRecoveryServiceTest, BidNoticeListSourcePayloadJobFinalizerTest, BidNoticeListSourcePayloadJobFinalizerUnitTest다. 신규 NaraRangeBoundJobFenceIntegrationTest와 NaraRangeBoundJobFailureIntegrationTest는 별도 작성자가 독점 작성하고 Gradle 실행은 구현 담당자 한 명만 한다. 실제 claim UPDATE 후 rollback, same-token 만료/reset, Page/BatchFailure 다른 raw/run, actual 공개 공고/수신 계정의 account_notifications와 dispatched_at까지 후반 rollback, exhausted/RETRY_WAIT/legacy LIST·BASE_AMOUNT·BID_RESULT 및 기존 foundation/Architecture 회귀를 단일 gradle-safe로 검증한다. 승인 label은 mat225-step3d2-bound-worker-fence다.

### Step3d-3: bound 원문 접수 저장 경계

기존 production 4파일은 BidNoticeListSourcePayloadIngestRequest(owner DTO 포함), BidNoticeListSourcePayloadIngestCommand, BidNoticeListSourcePayloadIngestionUseCase, BidNoticeListSourcePayloadIngestionFinalizer다. HTTP는 기존 POST /internal/v1/nara/source-payloads와 201 신규/200 중복을 유지하며 optional rangeOwnership(attemptId/claimKey/generation 문자열)을 기존 숫자 collectionRunId와 결합한다. 문자열/UUID 형식 오류는 NRC001, framework JSON 오류는 기존 C001이다. bound 판정은 persisted 연결이며 null owner로 우회하지 못한다.

Finalizer는 REQUIRED READ_COMMITTED에서 context 검증→beginForRun→기존 저장 함수→단일 verifyBeforeFinish→응답으로 구성한다. 모든 중복 early return도 마지막 검산을 거치며 savedAt은 잠금 후 Clock으로 취득한다. outer RC의 기존 원자성을 유지하고 잘못된 실제 TX는 NRC016으로 닫는다. bound owner는 frozen plan의 정확한 expectedGroups/window/pageSize와 page 1..10000만 접수할 수 있다. 준비 metadata와 요청의 다섯 scalar를 대조하되 큰 JSON/digest는 TX 안에서 재파싱하지 않는다. 요청 범위·연결 불일치는 NRC010, 유효 요청의 malformed/source error 응답은 기존 invalidReason과 함께 계속 수락한다. strict-unbound의 기존 수락 계약은 보존한다. 만료/reset/terminal의 duplicate POST도 NRC015이고 기존 접수 확인은 RR progress로 한다. replay ledger나 dispatch/terminal 활성화는 추가하지 않는다.

기존 tests 5파일은 BidNoticeListSourcePayloadIngestionServiceTest, BidNoticeListSourcePayloadControllerTest, NaraRangeWriteFenceIntegrationTest, NaraRangeAttemptProgressIntegrationTest, NaraRangeBoundJobFenceIntegrationTest다. 신규 NaraRangeBoundIngressIntegrationTest 한 파일만 별도 작성자가 소유한다. valid 신규/중복/no reevent, frozen 범위·owner 검산, 잠금 중 만료, 실제 raw/job/metadata 쓰기 뒤 rollback, outer RC 원자성과 wrong isolation, 03/error 응답 수락 및 기존 ingress/concurrency/worker/Architecture를 단일 gradle-safe로 검증한다. 승인 label은 mat225-step3d3-bound-ingress-fence다.

계획과 첫 단계 코드 편집은 승인되었다. Root는 위임받은 범위 안에서 뒤 step의 전략을 검토하고 각각 gate를 기록한다. 미결 계약을 현재 step 승인으로 무단 구현하지 않는다. 신규 자동 복구/dispatch는 default-off다.

### Step3d-4: bound 시도 종료 영수증

POST /internal/v1/nara/range-collection/attempts/{attemptId}/terminal 하나로 고정 owner와 SUCCEEDED/FAILED, 최대 6개 중복 없는 그룹 최종 실패 보고를 받는다. request/target/attempt/generation은 십진 문자열, runId는 숫자다. 범위는 서버의 불변 binding에서만 취한다. 기존 complete/fail은 unbound 계약을 유지하고 bound 우회는 NRC015로 차단한다. 같은 owner와 같은 typed report만 저장된 영수증을 복원하며 반대·변경 보고는 409다. replay는 만료·현재 상태보다 먼저 원래 identity를 대조하고 publication을 재실행하지 않는다.

V116은 attempt당 불변 receipt와 최대 6개 그룹 결과를 FK/UNIQUE/CHECK로 보존한다. 최초 응답도 DB readback 시각을 사용한다. 실제 certificate만 VERIFIED이며 reset 범위도 그 인증과 정확히 같다. SOURCE_RETRIES_EXHAUSTED는 기존 internal 주체의 명시 최종 보고다. NORMALIZATION_FAILED는 queryProof COMPLETE + normalization INVALID 및 실제 terminal 실패 행이 함께 있어야 한다. 원천 오류 응답 JobFAILED만으로 추정하지 않는다. 미시도/PENDING/원인 불명은 UNCONFIRMED이며 FAILED event를 가산하지 않는다.

group→target/attempt→run/op 순서와 실제 RC를 유지하고, 동일 TX에서 기존 publication/부분 certificate, event, target 상태, receipt를 원자 저장한다. terminal 전용 마지막 검산은 원래 binding·현재 lease·고정 identity를 재대조하고 자기 run/target/예약 변경만 정확히 허용한다. 자기 receipt의 실제 VERIFIED_SUCCESS event만 reset 조회에서 제외하며 마지막 fresh Clock 만료도 전체 rollback한다. event sequence는 group 잠금 아래 증가시킨다.

target은 전체 인증 성공 SUCCEEDED, 실제 실패만 있는 1~3회 RETRY_WAIT, 4회 또는 UNCONFIRMED 포함 NEEDS_REVIEW다. SUCCEEDED/NEEDS_REVIEW는 예약 해제, RETRY_WAIT는 HELD/active quota 유지다. 4회 중단은 FailurePolicy가 실제 구간 이력으로 유지한다. receipt는 maxConsecutiveFailureCount와 전체 고정 범위의 nextEligibleAt 최댓값을 명시한다. request ACCEPTED는 접수 사실을 유지하며 전체 target의 batch activeTargetCount=0이면 terminal=true/pollAfterSeconds=null이다. 종료는 선택 전체 성공이 아니다. 후속 시도는 원 target 고정 plan을 유지해 이미 성공한 그룹을 다시 호출할 수 있으며 부분 plan 재설계는 하지 않는다.

신규 production 10개: NaraRangeAttemptTerminal(domain), NaraRangeAttemptTerminalUseCase/Command/Result(input), NaraRangeAttemptTerminalPort(output), NaraRangeAttemptTerminalService, NaraRangeAttemptTerminalPersistenceAdapter, NaraRangeAttemptTerminalRequest/Response, V116__nara_range_attempt_terminals.sql. 기존 11개: NaraRangeAttemptController, NaraCollectionRunService, NaraRangeWriteFenceService, NaraRangeAttemptPort/Adapter, NaraRangeRequestPlan, NaraRangeRequestQueryAdapter, NaraRangeCollectionResponses, NaraRangeReservationAdapter, NaraRangeAdmissionPolicy, NaraRangeCollectionResults. 신규 TerminalServiceTest/TerminalIntegrationTest/TerminalControllerTest 중 DB만 별도 작성자 소유다. 기존 RunServiceTest/BidResultReadinessTest/ReadinessServiceTest/AttemptControllerTest/ReservationIntegrationTest/CollectionControllerTest는 최소 fixture·조회 계약만 보완한다. 공통 gradle-safe 한 번의 scoped format/compile/focused+Architecture로 검증한다. dispatch/자동 재시도/lease 만료 정리/관리자 resume/새 call ledger/실제 활성화는 제외한다. 승인 label은 mat225-step3d4-bound-terminal이다.

기존 NaraCollectionRunOperationCompleteUseCase/NaraCollectionRunOperationFailureUseCase 두 파일의 KDoc만 추가로 승인하며 bound 전용 종료 경계/NRC015를 계약 소유 위치에 명시한다. 시그니처와 unbound 동작은 바꾸지 않는다. NEEDS_REVIEW는 prepare 이전 운영 종료도 표현할 수 있으므로 target.currentAttemptId가 없을 수 있으나 이 단계의 bound receipt 자체는 실제 owner FK가 필수다.

NaraRangeReservationPort.countAdmission의 반환 KDoc도 활성 target이 남은 ACCEPTED 요청 수라는 기존 승인 quota 정의와 맞춘다. 시그니처와 저장 동작의 추가 변경은 없다.

### Step3e: 유한 제출과 서버 소유 운영 종료

Root 위임 승인 label은 mat225-step3e-bounded-dispatch-recovery다. durable scheduler만 기본 비활성으로 추가한다. 짧은 RC에서 group→target/attempt 잠금 뒤 fresh Clock으로 HTTP 실행권과 횟수를 저장하고, 외부 호출은 TX 밖에서 수행한 뒤 같은 token의 결과만 짧은 RC로 반영한다. 최초 POST 때 min(원래 queueDeadline, now+300초)를 고정한다. POST 최대 3회, GET 최대 6회, 실행권 30초, 조정 간격 15초다. 응답 불명확/재시작은 GET부터 확인하고 409 자체를 성공으로 간주하지 않는다. Airflow DAG는 nara_bid_backfill_sync, dag_run_id는 mate_range_attempt_<id>, logical_date는 null, conf는 requestId/targetId/attemptId 십진 문자열 3개뿐이다. 정상 POST 2xx의 정확한 identity/conf도 확인으로 수락하며, timeout/409/모호한 응답은 GET의 실제 identity/conf 대조가 필수다.

HTTP는 connect 3초/read idle 10초/응답 256KiB 및 body 완료까지 절대 15초를 제한하고 실제 호출을 취소한다. 운영 만료 정리를 먼저 최대 100개 처리하며 tick당 외부 호출은 최대 10개, 약 30초 실행 예산이다. 늦은 응답은 새 token·early claim·worker terminal을 덮어쓰지 않는다. 정상 queue 대기에는 최초 제출 조정의 5분을 미리 부과하지 않는다.

QUEUE/lease/hard/제출 예산 종료는 NEEDS_REVIEW와 예약 해제 및 별도 불변 운영 종료 기록으로 닫는다. worker receipt나 source FAILED event를 만들지 않고 기존 부분 인증을 보존한다. RETRY_WAIT는 실제 영수증과 전체 구간 정책을 다시 확인하고 별도 next-attempt CAS로만 다음 시도를 준비한다. 원래 queueDeadline과 전체 frozen plan은 유지하며 기존 최초 prepare 계약은 완화하지 않는다. 일반/소진 job 후보는 LIMIT 전에 closed bound를 제외한다. 관리자 재개 endpoint, 혼합 legacy 전환, 운영 활성화, 새 원천 call ledger 및 부분 plan 재설계는 제외한다.

신규 production 13파일: domain NaraRangeDispatchPolicy; out NaraRangeDispatchPort/NaraRangeRecoveryPort 및 command/NaraRangeNextAttemptSaveCommand; AirflowRangeCollectionClient; application NaraRangeDispatchCoordinator/NaraRangeDispatchTransactions/NaraRangeRecoveryService/NaraRangeRecoveryTransactions; input NaraRangeRecoveryUseCase; scheduler NaraRangeRecoveryScheduler; persistence NaraRangeRecoveryPersistenceAdapter; V117__nara_range_dispatch_recovery.sql. 기존 4파일은 NaraRangeCollectionProperties, NaraRangeAttemptPort/AttemptPersistenceAdapter, NaraSourcePayloadProcessingJobPersistenceAdapter다. 신규 tests는 DispatchPolicyTest/AirflowRangeCollectionClientTest/DispatchCoordinatorTest/RecoveryServiceTest/RecoveryIntegrationTest, 기존 ProcessingJobPersistenceAdapterTest를 보완한다. 실제 응답 유실/다른 conf/slow body/횟수 상한, 잠금 뒤 시각과 경합, rollback/early claim/terminal 보존, next attempt 1개 CAS 및 candidate LIMIT 전 제외를 단일 gradle-safe scoped format/focused/Architecture로 검증한다.

장기 문서 후보는 collection lifecycle 완료 의미와 Admin 운영 계약이며 최종 inspect가 판정한다. 진행은 Linear에서만 관리한다. 구현/검증되지 않은 기능을 완료로 보고하지 않는다.

### Local HTTP contract: 명시 opt-in 실제 소비자 결합

Root 위임 승인 label은 mat225-bound-http-contract다. 신규 NaraRangeBoundHttpContractIntegrationTest.kt와 이 승인절만 Backend 범위이며 production/공통 support/빌드설정은 바꾸지 않는다. 테스트는 RANDOM_PORT의 127.0.0.1 Spring 서버와 Testcontainers, dummy internal token으로만 실행한다. 기본은 명시 skip이고 MATE_BOUND_HTTP_CONTRACT_ENABLED=true일 때 Python/probe/PYTHONPATH 필수 설정 누락은 실패다. 기존 job dispatcher는 mock 경계이며 range dispatch는 비활성이다.

서버의 실제 preview/create/prepare 뒤 Python 생산 client가 ID 3개로 bootstrap하여 claim/replay, 서버 순번 renewal, 합성 03 원문의 ingress/replay를 실제 HTTP로 실행한다. Java의 실제 worker 처리 후 Python readiness/terminal/replay/progress와 DB receipt/certificate/policy/예약을 대조한다. 별도 처리권에서 잘못된 token 및 형식상 유효한 다른 owner의 claim/ingress를 거절하고 DB 무변경을 확인한다. Python probe 파일은 별도 Pipelines 담당자가 소유하며 일반 unittest discover에서 네트워크 부작용이 없다.

stdin protocolVersion 1에는 phase/baseUrl/dummy token/identity/dagRunId만 전달한다. 입력 16KiB, stdout/stderr 합계 64KiB, phase 최대 90초와 전체 8분 상한을 두며 timeout/초과 때 자신이 시작한 subprocess만 정리한다. 오류 원문/token을 출력하지 않고 고정된 phase 실패만 보고한다. Python HTTP는 각 10초다. 최종 probe 동결 후 main만 단일 gradle-safe로 신규 테스트와 Architecture를 실행한다. 이는 localhost 생산 client와 실제 HTTP/DB 계약 검증이며 전체 Airflow DAG/원천 수집/운영 dispatch 또는 활성화의 검증은 아니다.
# 최종 QC 테스트 정합 복구 — qc-test-integrity-recovery

Root가 전체 QC65737의 실제 XML6실패를 대조한 테스트 전용 복구를 승인했다. 원본 결과는 `/private/tmp/mat225-qc-recovery.cBihEK/original-test-results`에 보존한다. 승인 범위는 LeaseRenewalIntegrationTest의 V114 복사에서 requests/attempts collection_profile 제외, AcceptedPageProgressReaderIntegrationTest·BoundIngressIntegrationTest·CoverageQueryIntegrationTest의 자율 recoveryScheduler MockitoBean 격리, domain/bid/collectionrange11개와 collectioncoverage2개 테스트의 entity 하위 이동(package/import만), 이 계획이다. 제품·migration·규칙·timeout·테스트 기대와 수동 worker는 변경하지 않는다.

SQLSTATE 근거는 V114에 collection_profile이 없는 INSERT와 TRUNCATE의 jobs AccessExclusive/run AccessShare 역순교착이다. 기존 scheduler mock 패턴을 재사용한다. scoped formatter와 이동한13단위·실패4통합·Architecture/TestSourcePackageLayout을 단일 gradle-safe로 검증하고 전체 QC는 root가 별도 수행한다.
# 최종 QC 테스트 정합 복구 2 — qc-test-integrity-recovery2

Root 승인: 전체 QC58467 최종 XML에서 BoundJobFence/BoundJobFailure 두 실패가 모두 공통 support.clean의 TRUNCATE deadlock임을 확인했다. 같은 Spring 컨텍스트의 자율 원문 복구 조회와 경합하는 task diff 내 12개 cleanup 경계를 scheduler-only mock으로 격리한다. 기존 Ingress mock은 공통 support로 올려 7개 자식 테스트에 일관되게 적용한다(13 test files + 이 문서). 수동 worker, 복구 query, finalizer, 실제 DB, assertion, timeout, 제품 및 하네스는 변경하지 않는다. 무관 baseline 21개와 별도 회사 테스트 실패는 범위 밖이다.

원본 XML과 편집 전 14개 파일은 `/private/tmp/mat225-qc-recovery2.qyhuaG`에 보존한다. 단일 gradle-safe에서 정확한 scoped formatter 및 수정 경계 테스트와 Architecture/Layout을 실행하고 독립 리뷰를 받는다. 전체 QC는 root 소유다. 이 복구는 전체 저장소의 모든 자율 스케줄링 격리를 의미하지 않는다.
# 누락 동작 검증 보완 — coverage-behavior-completion

사용자 재개 승인 및 root gate: 테스트 8개와 이 문서만 보완한다. 실제 JaCoCo 미실행 동작인 상세 read/initial/operation MVC 전달·응답·인증 입력, operation failure와 실제 service identity 거절, DETAILS terminal 성공·부분실패·거짓종료 거절, recovery candidate SQL의 nonempty/순서/limit/만료 경계, scheduler 예외 격리, planning 거절 오류 mapping을 검증한다. 기존 assertion·제품·설정·threshold·exclusion·HTTP opt-in은 변경하지 않는다.

원본 전체 XML·JaCoCo는 `/private/tmp/mat225-coverage-completion.6kx42p`에 보존했다. 단일 gradle-safe focused8클래스+Architecture/Layout을 실행하고 전체 coverage와 혼동하지 않는다. 나머지 private 잔재4개/생성 companion 접근자2개는 테스트로 숫자만 올리지 않으며 별도 결정 대상이다.
# 승인된 private 잔재 정리 — private-artifact-cleanup

사용자가 6타입 최소 정리와 최종 검사를 승인했다. 두 CompletionEvidenceReader의 참조 없는 private FailureKey/FailureEvidence 4선언만 삭제하고, 기존 private companion의 SEOUL/MINUTE_FORMAT/OBSERVED_STATUSES 3val에 private만 추가한다. 값·서울 시간대·strict formatter·상태 집합·static 초기화 수명·정상/실패 행위는 바꾸지 않는다. production 4파일과 이 문서만 변경하며 coverage 기준·제외·build/test 코드는 변경하지 않는다.

근거는 /private/tmp/mat225-coverage-six-types-review.md다. 편집 전 사본은 /private/tmp/mat225-six-cleanup.phv5Pm/before-sources에 보존한다. scoped formatter와 MetadataParserTest/RestrictionObservationPolicyTest/NaraCollectionRunPersistenceAdapterTest/ArchitectureTest를 한 gradle-safe로 실행하고, 컴파일 산출물에서 4잔재 타입과 3getter 제거 및 기존 static 읽기/초기화를 확인한다. fullQC는 root만 수행한다.
