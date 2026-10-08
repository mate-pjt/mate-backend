---
status: approved
readiness: ready
active_track: MAT-260-industry-processing-recovery
linear_issue: MAT-260
repository: mate-backend
parent_issue: MAT-261
---

# MAT-260 — 업종 오류 격리·실패 원문 복구·검증 FULL 관계 반영

2026-10-07 KST. 이 문서는 MAT-259 커밋 위에서 수행할 MAT-260 전용 설계다. 범위의 원천은 [MAT-260](https://linear.app/mate-pjt/issue/MAT-260)이며, 아래 내용은 그 승인 계약의 구현 선택과 검증 방법이다. Linear 필드를 또 하나의 범위 원천으로 복제하지 않는다.

## 1. 신원·승인·인계 경계

- 작업 checkout: /Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-prod-cicd
- 실제 branch: codex/MAT-260-industry-processing-recovery
- 실제 HEAD/선행 MAT-259 커밋: e9f2d94918a9c1cbcdba64c89941e5023284463c
- 착수 변경은 총괄이 보존한 MAT-261 implementation_plan.md 하나였다. MAT-259 계획·실행·독립 review 근거는 위 commit의 implementation_plan.md에 보존되어 있다. 현재 문서는 그 검증을 MAT-260의 검증으로 재사용하지 않는다.
- 공동안 보존본 /private/tmp/mat261-plan.e7UqTd/MAT-261.md의 SHA256 5ee21430084b112d6f6c2157116c6fd1408ffaf8be517a367806dfe289840a06을 직접 확인했다. 과거 미승인/child 미생성 표시는 최신 Linear와 아래 승인보다 앞선 상태다.
- 사용자 직접 승인 “승인할께”를 총괄 채팅 01a0edc7-9174-7d62-a0ac-3cc4e9536880의 지시 및 실제 MAT-260/261/262의 ‘상세 추천안 및 연속 진행 승인’과 대조했다. 공통 Job 재사용, 신규 최소 3테이블, DB 초기화 없이 이력 보존, 검증 FULL 회차만 관계 교체, 같은 run 기본 코드 이름으로만 보완, 전체0건 보호가 포함된다.
- 이 범위는 design→implement→test→review→inspect→PR 재확인 없이 진행하되 각 단계의 별도 가시적 채팅, launcher/check/guard, 전략·step 승인 기록, 독립 검증은 유지한다. 제품 정책 확대는 이 승인으로 대신하지 않는다.
- 최초 design 단계는 설계·계획 편집·로컬 plan 승인만 수행했다. 이후 별도 implement 채팅의 구현·Gradle·focused 검증 기록은 §13과 §14에 남긴다. branch/commit/push/PR/Linear·다른 채팅 메시지는 총괄 소유다.
- Backend 전달은 259/260 작업 커밋을 MAT-261에 통합한 dev PR 하나, Pipelines는 MAT-262 별도 PR이다. 저장소 기본 1 child=1 PR에 대한 이 묶음 한정 예외다.
- 운영 DB 수정·초기화·실제 원문 재처리·공고 보정·DAG 재개·배포·main 병합은 제외한다. 기본 checkout의 사용자 SES 작업과 다른 저장소 제품은 변경/빌드하지 않는다.

직접 읽은 Linear와 승인 대조:

| 근거 | 확인 상태/updatedAt UTC | 현재 설계에 적용 |
| --- | --- | --- |
| MAT-260 | In Progress / 2026-10-07T05:25:46.725Z | 정상 기본 업종 저장, 관계 보류, 명시 복구, 최소 run/API/DDL 확장. 정확한 파일은 §9로 좁힘 |
| MAT-261 | In Progress / 2026-10-07T03:41:02.551Z | 259→260, 이력 보존, 공동 Backend PR, 연속 진행 승인 |
| MAT-262 | In Progress / 2026-10-07T05:19:04.340Z | §3 shared wire를 단일 기준으로 채택. 합성 검증만 완료, 실제 Backend 대조는 미완료 |
| MAT-19 | Backlog / 2026-10-07T03:38:50.132Z | 최소 회차 완결성은 260/262. 업종 행 자체 누락 비활성화·알림·넓은 변경 리포트·분류 검토는 잔여 |
| 네 이슈 댓글 | 조회 결과 모두 없음 | 상단 최신 승인과 실제 코드/commit을 우선 |

MAT-260 계약 확인표: goal은 항목 격리와 안전한 실패 복구, done_when은 기본 저장/관계 보류/추적/동시 복구 보호, non_goals는 운영 행동·범용 엔진·MAT-19 잔여, allowed_files는 승인된 업종 API/공통 Job 접점/신규 migration, risk_checks는 잘못된 관계 삭제·성공 은폐·권한·동시성·역전, validation_commands는 §10의 실제 task 분리로 구체화했다. 이 표에 대한 확인 근거는 위 사용자 포괄 승인이다. 같은 정책을 재질문하지 않는다.

## 2. 조사에서 확인한 사실과 설계 적용

필수 skill design-first-gate, backend-architect, grill-me, api-design-principles, security-auditor, to-issues를 전체 읽었다. 질문으로 결정할 새 제품 정책은 발견하지 않았다. 기존 child들을 다시 만들지 않는다. .agents/rules/01_architecture.md, 03_layer_rules.md, 06_api_naming.md, 10_code_comments.md를 적용한다. 장기 맥락은 mate-docs/llms.md에서 runtime/collection/source-payload-processing.md 하나를 선택했다. 문서의 raw당 단일 Job 설명은 명시 복구 이력과 현재 Job을 구분하도록 inspect에서 수정 검토할 후보다.

| 직접 확인한 코드 | 사실 / 적용 |
| --- | --- |
| V7__industry_source_payloads.sql | 기존 상태는 RECEIVED/PROCESSED/FAILED뿐. item/processed/failed는 비음수만 제약 |
| IndustrySourcePayloadIngestionService | processed_item_count에는 upsert requestedCount를 저장. 실제 inserted/updated/skipped는 raw에 저장하지 않음. 정상화와 결과 기록이 한 TX가 아니어서 FAILED만으로 무반영을 증명할 수 없음 |
| IndustryMasterPersistenceAdapter | requestedCount=입력 길이. 코드 중복 제거와 soft-deleted skip이 있어 requestedCount를 실제 저장 수로 이관하면 거짓 |
| V16__create_nara_source_payload_processing_jobs.sql | 실제 backfill→연결 수 검증→NOT NULL→상태 컬럼 제거 전례. 공통 request_key는 타입별이 아닌 전역 UNIQUE |
| V17__expand_bid_notice_source_payload_common_job.sql | nullable 연결 확장만 수행 |
| V18__contract_bid_notice_source_payload_common_job.sql | backfill 없음. NULL 연결이 있으면 SQLSTATE 23514로 중단 후 NOT NULL/상태 제거 |
| V31 / V41 | PURCHASE_ITEM만 zero-success PARTIALLY_PROCESSED 예외. 현재 6종 enum/type CHECK와 business/query/collection 계약 유지 필요 |
| HandlerRegistry/PolicyRegistry | 모든 enum에 policy 1개, handler 1개 필수. enum만 먼저 추가하면 시작 실패 |
| NaraRangeWriteLinkagePersistenceAdapter | detailRaw는 processing_job_id/collection_run_id/deleted_at을 가정. 업종 테이블 이름만 이 분기에 추가하면 잘못된 SQL |
| JobWriteGuard / FailureService / Coordinator | token/fence/기술 retry를 재사용. failure message truncate는 비식별화가 아니며 cause도 로그로 전달될 수 있음 |
| V57/V58/V59 | 관계 행의 원문은 공고 snapshot 복합 FK 근거. V59 singleton UPDATE/DELETE는 55000으로 금지, FOR UPDATE 잠금은 가능 |
| 기존 parser | 필수 item/관계 하나 실패가 batchFailure. missing/null items를 empty로 처리, 비문자 inclsnLcns가 null이 될 수 있어 분리 필요 |
| CommonResponse | envelope NON_NULL. 새 상태 DTO 내부 null은 별도 ALWAYS 보장 및 실제 Jackson 직렬화 확인 필요 |
| migration 목록 | 이 checkout 최신 V126__social_signup_attempt_origin.sql. 옛 migration/generated jOOQ 직접 변경 금지 |

## 3. 책임·모델·데이터 흐름

입력 adapter→input port/application service→plain Kotlin 정책→output port→jOOQ adapter 방향을 유지한다. JSON/HTTP DTO와 application command/result, domain 규칙, jOOQ record를 섞지 않는다. 모든 시각은 주입 Clock, 원천 최신성만 원문 최초 fetchedAt을 사용한다.

1. ingest가 원문+공통 Job+업종 link+current pointer를 짧은 한 TX로 접수한다. 신규만 MateEvent를 발행하고 AFTER_COMMIT listener가 기존 dispatcher에 jobId를 제출한다. rollback이면 event 전달 없음, queue 거절은 기존 recovery가 회수한다.
2. 업종 handler.prepare가 저장된 원문을 TX 밖에서 해석한다. finalizer는 공통 guard/token→Job→payload→업종 코드순 잠금 후 정상 기본 마스터, 항목 실패, 보조 결과, 공통 terminal 상태를 한 TX로 저장한다.
3. 페이지 finalizer와 명시 복구는 run 유무와 무관하게 live 관계를 쓰지 않는다. 기존 normalization의 synchronize/lockForNormalization 호출도 제거한다. MAT-259 additive 관계 저장은 MAT-260 ingest 경로에서 종료된다.
4. FULL completion이 불변 페이지 전체를 TX 밖에서 검산한 뒤, 짧은 publication TX 안에서 입력 선택과 직전 APPLIED를 재검사하고 전체 관계 차이만 반영한다.
5. 공통 Job은 실행 상태/token/attemptCount/retryAt/공통 item 집계의 유일한 소유자다. link는 원문 소속·재처리 이력·업종 보조 결과만 가진다. 독자 worker, scheduler, lease, FailureRecorder는 만들지 않는다.

구체 경계와 메서드:

| 소유 타입 | 주요 입력→결과/책임 |
| --- | --- |
| IndustrySourcePayloadIngestionUseCase.ingest(command) | 기존 요청 + nullable syncRunId/pageNo → 접수 DTO. 중복은 최초 원문/current Job 조회 |
| IndustrySourcePayloadJobHandler.prepare/finalize | common claim → typed PreparedResult → token 유효 시 원자 확정 |
| IndustryMasterSourcePayloadNormalizationUseCase.normalize(command) | payloadId/원래 fetchedAt + 유효 기본 item → 기본 마스터 결과만. 관계·run 잠금 없음 |
| IndustrySourcePayloadReprocessingUseCase.reprocess(command) | payloadId, reprocessKey, expectedProcessingJobId → 새/기존 시도 결과 |
| IndustrySourcePayloadProcessingQueryUseCase | current 상태 및 실제 raw-job 소속의 keyset failure 목록 |
| IndustryMasterSyncRunUseCase.register/get | FULL 고정 계약 → 등록 identity / 일관된 상태 snapshot |
| IndustryMasterSyncCompletionUseCase.complete | syncRunId/expectedRunRevision → 같은 상태 result |
| IndustryMasterSyncPreparationService.prepare | 원문 manifest/current Jobs → parserVersion을 고정한 검산 결과. DB 쓰기 없음 |
| IndustryMasterSyncCompletionFinalizer.finalize | 준비 결과 → 잠금·재검증·관계 차이·run/published pointer를 한 TX로 commit |
| IndustrySourcePayloadJobLinkPort | Job별 소속/이전 시도/보조 결과/멱등 key. 공통 Job port에 기능 중복 금지 |
| IndustrySourcePayloadFailurePort | 위치·분류 저장, payload/Job별 cursor 조회 |
| IndustryMasterSyncRunPort | 등록, 고정 page 귀속, 일관된 집계/manifest, 결과 revision 검증·저장 |
| IndustryMasterSyncPublicationPort | V59 잠금, source 코드순 잠금, 관계 history 조회, 검증된 차이 SQL 반영 |
| domain IndustryMasterSyncCompletenessPolicy | metadata/코드 유일성/동일 run 이름 보완/최종 보류 판정 |
| domain IndustryInclusionRelationSetPolicy | 현재 활성/삭제 근거/검증 관측 → 유지/추가/변경/누락 비활성화 또는 차단 |

전용 completion finalizer는 Spring proxy를 거치는 별도 bean이다. 같은 클래스 자기 호출로 TX를 흉내 내지 않는다. run 상태 GET은 단일 SQL snapshot(또는 read-only REPEATABLE_READ)이며 공통 WriteGuard TX는 기존 READ_COMMITTED 계약을 유지한다.

## 4. 정확한 HTTP 계약과 MAT-262 대조

단일 wire 기준은 /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/implementation_plan.md §3이다. 아래는 Backend 구현 연결이며 별도 wire를 발명하지 않는다. 실제 industry_master_client.py 전체와 sync_runtime.py/sync_flow.py 및 industry_payloads.py를 읽었다. client 47~151의 엄격한 envelope/nullable/enum 검사를 확인했다.

모든 경로 prefix는 /internal/v1/nara/industry-master. ROLE_INTERNAL_API와 CommonResponse를 재사용한다. 정상 HTTP 200, isSuccess=true와 data 객체가 필수다. bare DTO/success alias 없음. 내부 credential은 개인 운영자 인증이 아니다.

| Method / suffix | 정확한 요청 | 정상 반환 |
| --- | --- | --- |
| POST /source-payloads/ingest | 기존 source/operation/requestKey/requestParams/payloadJson/fetchedAt + syncRunId:Long?, pageNo:Int? | 기존 10개 필드 + syncRunId/pageNo/processingJobId/relationPublicationStatus |
| POST /sync-runs | producerRunKey:String(1..200), scope=FULL, firstPageNo=1, numOfRows:Int(1..999), source=NARA, operation=getIndstrytyBaseLawrgltInfoList, requestParams={"type":"json"} | syncRunId:positive Long, producerRunKey echo, previousAppliedRunId:Long 또는 명시 null |
| GET /sync-runs/{syncRunId} | positive Long | IndustryMasterSyncRunResponse, 아래 필드 전부 존재 |
| POST /sync-runs/{syncRunId}/completion | expectedRunRevision:nonnegative Long 하나만 | GET과 같은 IndustryMasterSyncRunResponse |
| GET /source-payloads/{sourcePayloadId} | positive Long | raw 없는 current Job 상태·공통 집계·업종 보조 집계·게시 상태 |
| POST /source-payloads/{sourcePayloadId}/processing-attempts | reprocessKey:UUID, expectedProcessingJobId:positive Long | sourcePayloadId/processingJobId/priorProcessingJobId/reprocessKey/duplicate 및 현재 시도 상태 |
| GET /source-payloads/{sourcePayloadId}/processing-attempts/{processingJobId}/failures | afterFailureId:positive Long?, size=50(1..200) | items[{failureId,itemIndex,groupIndex,scope,errorCode,errorField}], nextCursor 또는 null |

sync-run 상태 DTO는 아래 모든 키를 ALWAYS 직렬화한다. 내부 모델 nullable을 0으로 바꾸지 않는다. JSON ID/집계는 정수이며 boolean/문자열/소수 coercion을 허용하지 않는다. request JSON unknown 필드는 업종 새 요청 경계에서 거절해 force/baseline/filter가 조용히 무시되지 않게 한다. 전역 Jackson 설정을 바꾸지 않는다.

- identity: syncRunId, producerRunKey, runRevision.
- runStatus: INCOMPLETE / BLOCKED / APPLIED. 다른 초기 enum 없음.
- relationPublicationStatus: WAITING_FOR_RUN / BLOCKED / COMMITTED. APPLIED↔COMMITTED, BLOCKED↔BLOCKED.
- 페이지 집계: totalCount, expectedPageCount, sourcePayloadCount, missingPageCount, pendingPayloadCount, processedPayloadCount, partiallyProcessedPayloadCount, failedPayloadCount.
- 최종 검산: finalUnresolvedItemCount, finalDeferredRelationItemCount, resolvedNameCount.
- 최종 반영: addedRelationCount, updatedRelationCount, deactivatedRelationCount.
- 첫 유효 page1 전 totalCount/expectedPageCount/missingPageCount는 동시에 null; sourcePayloadCount와 네 Job 집계는 0. 최종 6개는 null.
- page1 뒤 expectedPageCount=max(1,ceil(totalCount/rows)), missing=expected-sourcePayloadCount. pending+processed+partiallyProcessed+failed=sourcePayloadCount. 집계는 raw별 current Job만 센다.
- pending은 RECEIVED/PROCESSING/RETRY_WAIT 합이다. 실패한 과거 Job까지 페이지 수에 합산하지 않는다.
- 최종 검산 전 세 검산 집계 null, 아직 반영하지 않은 세 차이 집계 null. BLOCKED여도 실행한 검산 결과만 채우며 실패 자체를 차이 0의 완료로 포장하지 않는다.
- APPLIED GET과 completion은 저장된 최종 6개 및 페이지 집계 모두 non-null, totalCount>0, pending/missing/failed=0, 최종 unresolved/deferred=0. 과거 페이지 PARTIALLY_PROCESSED 수는 0으로 조작하지 않는다.

ingest 호환:

- status는 RECEIVED / PROCESSED / PARTIALLY_PROCESSED / FAILED. PROCESSING/RETRY_WAIT는 ingest에서 RECEIVED로 표시하고 GET payload는 실제 Job 상태를 보여준다. wire에 PARTIAL을 보내지 않는다.
- FULL 페이지 게시 상태는 완료 전 WAITING_FOR_RUN, APPLIED 뒤 COMMITTED, 현재 revision의 completion이 차단됐을 때 BLOCKED. 같은 run 이름으로 해소 가능한 page PARTIALLY_PROCESSED만으로 BLOCKED를 확정하지 않는다.
- run 없는 입력은 syncRunId/pageNo 둘 다 null과 LEGACY_OBSERVATION_ONLY. 둘 중 하나만 있으면 400.
- 받은 count는 ingest 시 원문 배열 길이, 처리 성공/실패는 current Job 수. 접수 시 inserted/updated/skipped=0(아직 기본 마스터 처리 전). 새 Job 처리 뒤의 중복 응답은 저장한 보조 결과를 반환한다.
- LEGACY 이관 원문의 inserted/updated/skipped는 과거에 저장되지 않았다. 기존 duplicate ingest가 반환하던 0은 이번 요청의 변경 0이라는 호환 의미만 유지한다. 새 payload GET은 resultCountsKnown=false와 보조 결과 null로 명시하며 과거 저장 성과 0이라고 주장하지 않는다. MAT-262는 legacy 원문을 FULL에 편입할 수 없어 이 예외를 받지 않는다.

고정 요청과 귀속:

- 등록 params는 정확히 type=json. 페이지 params는 현 producer의 pageNo/numOfRows/type/snapshotDate 네 필드만 허용한다. snapshotDate는 표시용 ISO 날짜이며 원천 필터/identity가 아니다. serviceKey·코드·이름·기간 필터 금지.
- key는 정확히 NARA:getIndstrytyBaseLawrgltInfoList:syncRunId=<decimal>:page=<decimal>. 외부 최대200과 내부 Job 최대250은 별도다.
- raw JSON canonical SHA256은 객체 key 정렬·배열 순서/문자열 보존 기준으로 Backend가 계산한다. hash만 믿지 않고 stored JSONB/고정 조건도 대조한다. fetchedAt은 최초 값만 보존하고 retry의 새 시각은 identity 비교에서 제외한다.
- page1의 최소 페이지 metadata가 유효해야 run membership을 만든다. 잘못된 pageNo/rows/total 구조, page2 선접수, 범위 밖 page, query/key 모순은 400/409로 접수를 거절하여 sourcePayloadCount>0인데 totalCount=null인 wire 모순을 만들지 않는다. 원문을 받았다는 HTTP 성공으로 위장하지 않는다.
- 최소 metadata가 유효한 뒤의 envelope/header/items/항목 오류는 원문+Job으로 보존하고 parser가 FAILED/부분 처리로 남긴다. 정상 접수 원문은 이후 수정/삭제하지 않는다. 페이지 실제 count·header·코드 유일성은 completion에서 다시 검산한다.
- 동일 run/page/key/조건/본문은 최초 payload/current Job 반환, 다른 body나 다른 key로 같은 page를 대체하면 409. APPLIED duplicate ingest도 원문 추가 없이 기존 결과만 반환한다.

오류 코드 추가(기존 I001..I003 유지): I004 INVALID_INDUSTRY_SYNC_CONTRACT(400), I005 INDUSTRY_SYNC_RUN_NOT_FOUND(404), I006 INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT(409), I007 INDUSTRY_SOURCE_PAYLOAD_NOT_FOUND(404), I008 INDUSTRY_PROCESSING_ATTEMPT_NOT_FOUND(404), I009 INDUSTRY_REPROCESS_CONFLICT(409), I010 INDUSTRY_REPROCESS_NOT_ALLOWED(409), I011 INDUSTRY_SYNC_REVISION_CONFLICT(409), I012 INDUSTRY_SYNC_BASELINE_CONFLICT(409), I013 INDUSTRY_LEGACY_BASELINE_UNVERIFIED(409), I014 INDUSTRY_PROCESSING_HISTORY_INVALID(409). message는 고정 한국어, raw/외부 값 없음. 보안 401/403 및 기술 5xx는 기존 계약. 검산의 BLOCKED/INCOMPLETE는 HTTP 200의 상태 결과이며 isSuccess가 관계 반영 완료라는 뜻은 아니다.

MAT-262 흐름은 register→불변 페이지 전송→all post join→GET bounded readiness→고정 expectedRunRevision completion→APPLIED+COMMITTED다. 409 뒤 자동 rebase/retry 없음. 응답 유실 재요청은 APPLIED 조회/저장 결과를 revision 거절보다 먼저 처리한다.

## 5. 저장 구조: 신규 정확히 3개와 기존 필드 확장

번호는 현재 V126 뒤 V127/V128을 사용한다. 구현 착수 시 충돌 여부를 재확인하고 충돌이면 새 번호만 정렬한다. 기존 migration 수정과 생성 jOOQ 직접 편집은 금지한다. 모든 FK는 RESTRICT, 이력 cascade delete 없음.

### 5.1 V127__industry_source_payload_common_jobs.sql

신규 industry_source_payload_job_links:

- processing_job_id BIGINT PK/FK(common Job), source_payload_id BIGINT NOT NULL FK(raw), UNIQUE(source_payload_id,processing_job_id).
- prior_processing_job_id BIGINT nullable; (source_payload_id,prior_processing_job_id)→동일 link 복합 FK. INITIAL/LEGACY는 prior=null, REPROCESS는 prior 필수.
- origin VARCHAR(20): INITIAL/REPROCESS/LEGACY, reprocess_key UUID nullable, UNIQUE(source_payload_id,reprocess_key). REPROCESS만 key/prior 존재, prior!=job.
- parser_contract_version VARCHAR(50) NOT NULL. 신규 및 재처리 버전 industry-master-v2, legacy는 legacy-unversioned로 기록해 현재 파서 검증을 받은 것으로 만들지 않는다.
- saved_master_item_count, deferred_relation_item_count, inserted_master_count, updated_master_count, skipped_deleted_master_count, skipped_stale_master_count INTEGER nullable; 음수 금지. 신규 접수 중/미완료 기술 실패/LEGACY 미상은 null, 완료한 새 Job은 실제 결과를 저장한다.
- created_at TIMESTAMPTZ NOT NULL. 별도 status/token/retry/공통 succeeded·failed·item_count는 없음. Job 완료와 보조 결과 확정은 한 TX.
- 같은 payload당 INITIAL 또는 LEGACY link는 한 개(partial unique). REPROCESS의 prior당 직접 후속 link도 한 개(partial unique)로 동시 다른 key가 이력을 갈라놓지 못하게 한다.
- common Job type=INDUSTRY_MASTER와 unbound 필드 계약은 linkage 검증 및 deferred constraint trigger로 교차검증한다. 업종 link가 다른 타입 Job을 참조할 수 없다.

신규 industry_source_payload_item_failures:

- id BIGSERIAL PK, source_payload_id/processing_job_id NOT NULL 복합 FK(link).
- item_index INTEGER >=0(0-based), group_index INTEGER nullable(1-based), scope VARCHAR(20)=ITEM/RELATION, error_code VARCHAR(80), error_field VARCHAR(120) nullable, created_at.
- UNIQUE(jobId,itemIndex,scope,COALESCE(groupIndex,0),errorCode,COALESCE(errorField,''))로 동일 worker 결과 중복 방지. Job별 id keyset index.
- 원문 item/관계 문자열/error 자유문을 복제하지 않는다. batch 오류는 common Job의 안전한 code/message, 항목 실패는 위치·분류로 구분한다. 실패 수는 이 row 수가 아닌 실패 item index의 고유 수다.

기존 확장:

- common Job type CHECK에 INDUSTRY_MASTER 추가. 업종은 collection_run_id/collection_operation/business_type/query_type 모두 null. page_no는 raw의 유효 page 또는 legacy null이며 공고 operation으로 가장하지 않는다.
- partial CHECK: PURCHASE_ITEM의 기존 예외 그대로, INDUSTRY_MASTER만 failed>0 및 성공0 허용; 나머지 5종 succeeded>0/failed>0 유지. 업종의 성공0 PARTIAL은 link.saved_master_item_count>0을 finalizer와 deferred DB constraint trigger가 검증한다. 다른 공통 terminal/failed/count/token/retry CHECK 유지.
- raw에 current_processing_job_id nullable로 추가한 뒤 backfill/검산 후 NOT NULL. (raw.id,current_job)→link 복합 FK는 DEFERRABLE INITIALLY DEFERRED여서 raw+Job+link를 한 TX에 만들 수 있다. 단일 current Job은 FK 자체로 소속 보장.
- raw item_count는 원문 배열 수의 관측 metadata로 보존하되 실행 결과 공통 집계의 두 번째 원천으로 쓰지 않는다. 저장 이후 raw body/request/fetchedAt/item_count는 불변. NEW 입력은 shallow 배열 수와 parser itemCount를 일치 검산한다.
- industries.last_source_payload_id BIGINT nullable FK(raw), source_fetched_at TIMESTAMPTZ: 기존 row는 updated_at을 보수적 baseline으로 한 번 고정하고 payloadId=null. source provenance를 알고 있는 row는 시각 필수, FK 원문의 fetchedAt과 일치. 기존 임의 마스터 쓰기가 이 컬럼을 지우지 않게 한다.
- 상태 이관 완료 후 raw의 status/processed_at/processed_item_count/failed_item_count/error_message 및 상태 index/제약 제거. markProcessed/markFailed API도 제거한다.

이관 순서와 허용값:

1. 수집·기존 앱 writer를 정지한 운영 창이 전제이나 이번 작업은 그 운영 실행을 하지 않는다. 전체 migration TX가 끝나기 전에 새 worker가 접근하면 안 된다.
2. 과거 row를 먼저 검산한다. RECEIVED는 item_count>=0(접수 때 관측한 배열 수), processed/failed=0 및 processedAt 없음, PROCESSED는 item=processed/failed=0 및 완료시각 존재, FAILED는 processed=0/0<=failed<=item 및 완료시각 존재를 요구한다. 불일치/알 수 없는 상태/전역 Job key 충돌은 23514로 fail closed; 숫자·시각·상태를 보정해 통과시키지 않는다.
3. 각 raw에 INDUSTRY_MASTER Job을 만들고 원래 RECEIVED/PROCESSED/FAILED, item_count, processed→succeeded, failed, processed_at/error_message/created_at/updated_at을 그대로 옮긴다. excluded=0. processed→succeeded는 ‘당시 처리 대상으로 판정한 item 수’ 보존이며 actual saved의 증명이 아니다. duplicate 코드/soft-delete skip을 실제 저장으로 재해석하지 않는다.
4. terminal legacy attempt_count=1, RECEIVED=0은 이전 동기 실행 1회/대기 표현의 migration baseline이며 실제 재시도 횟수 복원이 아니다. parser_version과 보조 결과 미상으로 이를 명시한다. token/start/retryAt은 null.
5. legacy Job 내부 key는 industry-master:legacy:<payloadId>. 신규 초기 key는 industry-master:initial:<외부 requestKey>, 복구 key는 industry-master:reprocess:<payloadId>:<UUID>. 250자 내이며 전역 UNIQUE 충돌에서 다른 타입 Job을 이어받지 않는다.
6. LEGACY link와 current FK를 만들고 전체 raw 수=업종 link 수=타입·소속이 맞는 current Job 수, 모든 원래 상태/count/원문/fetchedAt 보존을 검증한 뒤 NOT NULL 및 상태 컬럼 제거. link.savedMaster/deferred/inserted/updated/skipped는 null이며 item failure를 추정 생성하지 않는다.
7. FAILED에 기존 관계 row 또는 sync_version 근거가 있는 원문, V59 cutoff 이전처럼 무반영을 증명할 수 없는 legacy 원문은 명시 복구에서 I013으로 보류한다. migration이 원문·관계·marker를 수정/삭제하지 않는다. legacy PROCESSED는 자동 재실행하지 않는다.
8. 기존 error_message는 DB 이력으로 보존하되 외부 상태/실패 API와 로그에 출력하지 않는다. 새로운 오류는 안전한 코드만 저장한다.

새 schema는 구버전과 rolling 혼용 불가다. V17이 nullable 확장 전례라는 사실을 V18 자동 이관 근거로 쓰지 않는다. V127은 자체 backfill/검산/contract를 수행하고 실패하면 전부 rollback한다.

### 5.2 V128__industry_master_sync_runs.sql

신규 industry_master_sync_runs:

- id BIGSERIAL PK, producer_run_key VARCHAR(200) NOT NULL UNIQUE, scope=FULL, first_page_no=1, num_of_rows 1..999, source=NARA, operation=getIndstrytyBaseLawrgltInfoList, request_params JSONB 정확히 {"type":"json"}.
- previous_applied_run_id nullable 자기 FK. 시작 baseline은 불변; 새 run에서만 변경 가능.
- total_count INTEGER nullable>=0, expected_page_count INTEGER nullable>=1; 둘 다 null 또는 동시에 고정. page1 검증 후 한 번 고정, expected=최소1의 ceiling. 페이지 인덱스/총수 overflow는 거절한다.
- status INCOMPLETE/BLOCKED/APPLIED, validation_revision BIGINT nullable>=0, parser_contract_version VARCHAR(50) nullable, manifest_digest CHAR(64) nullable.
- final_unresolved_item_count/final_deferred_relation_item_count/resolved_name_count, added_relation_count/updated_relation_count/deactivated_relation_count nullable 비음수.
- created_at/updated_at, validated_at/applied_at nullable. APPLIED는 appliedAt/validationRevision/parserVersion/manifest/6counts 모두 필수, total>0/unresolved=deferred=0. 관계게시 status는 status에서 도출해 중복 저장하지 않는다.
- APPLIED predecessor 조회 index 및 UNIQUE(COALESCE(previous_applied_run_id,0)) WHERE status='APPLIED'로 동일 baseline의 이중 성공을 DB에서도 차단한다. 현재 APPLIED는 후속 APPLIED가 없는 유일한 chain leaf로 조회한다. created ID/Clock의 appliedAt 정렬만으로 현재를 추측하지 않는다. 모든 APPLIED와 predecessor는 보존하며 별도 mutable current-run 테이블을 만들지 않는다.

기존 확장:

- raw.sync_run_id nullable FK, page_no nullable positive, content_hash CHAR(64) nullable, published_processing_job_id nullable.
- run/page/hash는 run-bound면 모두 존재. legacy는 run/page=null, hash는 필요 시 산출 가능하며 날짜를 기준으로 run을 backfill하지 않는다.
- UNIQUE(sync_run_id,page_no), UNIQUE(sync_run_id,id), FK(raw.id,publishedJob)→link. publishedJob는 current Job이 APPLIED에 선택됐을 때만 설정하고 이후 변경 금지.
- run identity/고정 metadata, raw의 원문·귀속, link의 identity/prior/key/version, APPLIED run 결과와 published pointer는 변경 차단 trigger로 보존한다. parserVersion은 동일 Job 기술 retry 동안 고정한다. 새 parser 계약으로 해석하려면 새 명시 Job이다.
- industry_inclusion_relations.sync_run_id nullable FK와 deactivated_by_sync_run_id nullable FK. 기존 row는 null 유지. 새 관계의 (sync_run_id,source_payload_id)→raw(sync_run_id,id) 복합 FK로 해당 run 실제 증거 페이지를 보장한다.
- V59 singleton과 sync_versions는 그대로 보존한다. immutable V59 행에 revision/currentRun/cutoff 갱신을 추가하지 않는다.

신규 테이블은 link/failure/run 3개뿐이다. 별도 staging, per-source version table, run validation job, sync state table, 범용 run/event engine을 추가하지 않는다.

## 6. 페이지 격리·집계·마스터 최신성·명시 복구

### 6.1 항목 해석과 성과

- parser 결과는 itemCount, parsedItems(기본 정보 유효 항목), itemFailures, batchFailure. 기본 오류와 관계 오류를 분리한다.
- 코드/이름 필수, 실제 DB 길이(code20/name200/classification20/100/base-law200/200/url1000), 중복 기본 코드/상충 입력을 DB 쓰기 전에 검산한다. 페이지 안 중복 코드 위치 전부 ITEM 실패로 분류해 last-wins 저장을 피한다.
- envelope/header/body/items 자체가 신뢰 불가면 batch FAILED. FULL 정상 빈 형태는 items:[] 또는 items:{"item":[]}만; 단일 object item은 한 건. missing/null/문자열/빈 object items를 정상0건으로 만들지 않는다. source success 00, 03은 명시 total0/빈 items와 일치할 때만 no-data 근거다.
- item 객체 오류/기본 필수 실패는 그 item만 격리. 정상 기본 정보가 있고 inclsnLcns만 잘못되면 기본 정보는 저장하되 관계는 DEFERRED. 정상 null/문자열 blank는 EMPTY; array/object/number/boolean은 EMPTY로 치환하지 않는다.
- 관계 토큰 [순번^제한코드^제한명^허용코드^허용명], 양끝 소속·방향·자기 관계·순번 충돌·동일 쌍 이름 충돌은 MAT-259 의미 유지. 오류 코드는 고정 분류/위치이며 원문을 예외 메시지로 연결하지 않는다.
- 기본 코드 이름은 해당 run의 유일한 기본 item 이름 사전에서만 가져온다. page 처리 단계의 빈 관계 이름은 MISSING_RELATION_NAME으로 보류하며 partial. completion이 전체 run에서 재해석할 때만 보완한다. DB 이름/다른 run/다른 관계의 비어 있지 않은 이름으로 대체하지 않는다.
- 이름이 비어 있지 않으면 임의로 마스터 이름과 일치시키지 않는다. 반복 쌍의 의미 충돌은 보류. resolvedNameCount는 보완한 원문 이름 토큰 위치 수이며 중복 쌍 제거 전 센다.
- run 없는 복구는 페이지 밖 이름 사전을 만들지 않는다. original inclsnLcns는 raw에 항상 남는다. 비문자 관계 필드 때문에 기본 마스터 included_license_text에 빈 문자열을 써 과거 근거를 지우지 않는다.

집계는 item 위치 기준이다. 같은 item에 여러 실패가 있어도 failedItemCount는 1, deferredRelationItemCount는 관계 오류 item의 고유 수다. succeededItemCount+failedItemCount=itemCount, excluded=0(해석 완료 시). savedMasterItemCount는 실제 이번 finalizer에서 삽입/갱신한 기본 업종 수로 inserted+updated이며 과거 requestedCount와 다르다. stale/동일 원문/soft-deleted skip은 savedMaster에 넣지 않는다.

- 오류 없음 → PROCESSED(정상0 포함). 기본 마스터 최신성 때문에 no-op인 유효 item도 처리 성공이다.
- 오류 있음 + succeeded>0 또는 savedMaster>0 → PARTIALLY_PROCESSED.
- 기본 저장 성과도 정상 item도 없는 전항목 실패 → FAILED.
- 모든 관계가 보류돼 succeeded=0이어도 savedMaster>0이면 업종 전용 PARTIALLY_PROCESSED. 공통 CHECK의 다른 도메인 의미를 완화하지 않는다.
- batch 실패/기술 실패에서 실제 분류하지 않은 item을 임의 전항목 실패 evidence로 만들지 않는다. 기술 오류는 공통 Failure/Recovery가 처리하며 입력 오류로 삼키지 않는다.
- 과거 PARTIALLY_PROCESSED의 빈 이름이 run에서 모두 해소되어도 해당 Job/count/실패 행은 바꾸지 않는다. run 최종 집계만 0으로 완료할 수 있다.

### 6.2 마스터와 관계의 최신성

마스터 source_fetched_at/last_source_payload_id를 (원래 fetchedAt, payloadId)로 비교한다. 늦은 처리 시각은 버전을 올리지 않는다. baseline에 source ID가 없으면 incoming fetchedAt이 baseline보다 엄격히 늦어야 한다. 같은 ID/같은 시각 재해석은 기본 마스터 no-op, 더 오래된 입력도 no-op. 같은 시각 다른 payload는 높은 ID로 순서를 정한다. soft-deleted 마스터는 자동 복원하지 않는다. source code순 row lock과 조건부 upsert를 함께 사용해 신규 코드 경쟁도 최신 guard를 통과한 값만 남긴다. category mapping 변경도 같은 저장 결과/TX를 따른다.

관계 최신성은 page fetchedAt 경쟁으로 결정하지 않고 검증 run의 previousAppliedRun fence로 결정한다. 이미 존재하는 마스터/관계/공고 근거를 운영 SQL로 고치지 않는다.

### 6.3 명시 복구와 실패 조회

1. 입력 reprocessKey의 기존 link를 먼저 찾는다. 같은 payload/prior 예상 Job이면 기존 시도 결과를 반환; key를 다른 expected Job에 사용하면 409.
2. 새 key는 expected terminal Job을 잠그고 payload를 잠근 후 currentJob 일치·FAILED/PARTIALLY_PROCESSED·publishedJob 없음·legacy 안전성·실제 타입/소속을 확인한다. RECEIVED/PROCESSING/RETRY_WAIT/PROCESSED는 복구 대상 아님.
3. 새 공통 Job+REPROCESS link+current pointer를 한 TX로 만든다. prior/실패 기록/원문/fetchedAt/requestKey 유지. 중복 key 하나만, 서로 다른 key 경쟁도 한 후속 시도만. 기술 retry는 새 link를 만들지 않고 같은 Job이다.
4. APPLIED의 current Job이 역사적으로 PARTIALLY_PROCESSED여도 publishedJob이 있으면 새 복구를 거절한다. 완료 TX와 복구가 같은 Job→payload를 직렬화하므로 run을 뒤늦게 잠글 필요가 없다.
5. current가 바뀐 옛 Job의 finalize/claim은 typed linkage+token/current 재검증으로 막는다. 명시 복구는 자동 실행하지 않으며 이 API의 실제 운영 호출도 별도 승인 대상이다.
6. failures GET은 raw/job 소속을 확인한 뒤 keyset 최대200. raw/error_message/requestParams/token은 반환하지 않는다. GET payload에는 current status와 보조 결과 known/null을 구분한다.

## 7. FULL 완결성·revision·원자 관계 반영

### 7.1 등록·상태·revision

등록 TX는 V59 singleton FOR UPDATE→producer key 조회/insert 순서로 최신 APPLIED baseline을 고정한다. 같은 producer key/고정 계약은 처음 baseline/id 재응답, 다른 계약이면409. page 귀속 TX는 run→신규 Job/raw/link 순서이며 기존 페이지를 잠가 바꾸지 않는다. page2 이상은 유효 page1과 total 기대값이 이미 있는 run에만 귀속한다.

runRevision은 ‘검산 입력의 단조 증가 revision’이다. 공통 worker가 run row를 갱신하지 않도록 **저장된 불변 link 이력과 공통 Job의 현재 진도에서 계산**한다:

    runRevision = SUM(1 + 4 * processingAttemptCount + phaseRank)
    phaseRank: RECEIVED=0, PROCESSING=1, RETRY_WAIT=2,
               PROCESSED/PARTIALLY_PROCESSED/FAILED=3

합산 범위는 그 run raw에 연결된 모든 INITIAL/REPROCESS Job이며 legacy 원문은 run에 속하지 않는다. 빈 run=0. 각 새 link는 +1, claim은 attempt 증가, retrywait/terminal은 rank 증가, 재claim은 attempt 증가가 rank 감소보다 커서 어떤 합법 전이도 감소/상쇄되지 않는다. 과거 terminal Job은 불변이고 삭제하지 않는다. Long overflow 검산, sum 계산도 BIGINT로 수행한다. raw/currentJob manifest를 함께 검증하므로 revision은 소속 확인을 대체하지 않는다.

이 계산은 기존 common claim에서 attemptCount가 증가하고 terminal이 불변이라는 실제 코드에 근거한다. common retry 알고리즘/Job 컬럼/trigger를 새로 만들지 않는다. rank 공식은 업종 run persistence read 계약으로 한 곳에 두고 모든 전이를 회귀 검증한다. 공통 algorithm이 바뀌면 이 도출 계약도 독립 재검토한다.

- GET은 위 revision과 raw별 current Job 집계를 같은 DB snapshot에서 얻는다. 서로 다른 시점의 쿼리 결과를 합치지 않는다.
- completion 검산 기록은 validation_revision에 입력 revision을 저장한다. publication 자체는 입력 변경이 아니므로 revision을 증가시키지 않는다. 따라서 APPLIED GET의 revision과 응답 유실 시 원래 expectedRevision이 같다.
- BLOCKED 뒤 명시 복구/추가 페이지로 revision이 달라지면 이전 최종 집계는 현재 판정이 아니다. GET은 INCOMPLETE/WAITING_FOR_RUN 및 최종6counts null로 반환하고 다음 completion이 새 결과를 저장한다. GET은 데이터를 쓰지 않는다.
- 페이지 state를 바꿀 때 run/V59 잠금을 잡지 않는다. Job history 합계(버전)와 current Job 합계(페이지 수)는 의도적으로 다른 의미다.

### 7.2 TX 밖 준비

manifest는 pageNo 오름차순 (pageNo,payloadId,contentHash,currentProcessingJobId)의 전체 목록 및 parserVersion. raw와 Job 선택을 보존하고 canonical digest를 만든다. body 전체를 manifest JSON으로 복제하지 않는다. 영속 page membership+publishedJob+parserVersion으로 성공 manifest를 재현한다.

필수 검산:

- 고정 FULL source/operation/query/rows/page1, 정확히 1..expectedPageCount. metadata/실제 item 수/총합/페이지당 기대 수 일치.
- 첫 totalCount=0도 정상 빈 page1 증거를 남기지만 BLOCKED, 전 관계 삭제/APPLIED 금지.
- 모든 current Job terminal이고 FAILED 없음. pending이면 INCOMPLETE, missing이면 INCOMPLETE. FAILED/basic failure/문법·충돌·참조 불가면 BLOCKED.
- 기본 item 코드 유일 수=totalCount. 같은 내용의 중복도 last-wins/distinct로 숨기지 않는다.
- run 전체 기본 이름 사전으로 빈 관계 이름만 보완. 기본 오류와 이름 외 실패는 새 검산으로 무시하지 않는다. finalUnresolvedItemCount는 최종 기본/구조 오류의 위치 수, finalDeferredRelationItemCount는 관계가 보류된 item 위치 수. 둘 다0이어야 반영.
- 관계 집합은 모든 item의 방향 쌍 합집합. item A의 EMPTY가 다른 item에서 나온 A→B를 지우지 않는다.
- 제한 업종 source가 없거나 soft-deleted면 BLOCKED. 비활성 마스터는 존재 여부와 별개이며 기존 활성 조회 정책 유지. 허용 업종 미존재/비활성은 유효 코드·이름으로 LEGACY_COMPATIBLE 근거 보존, 임의 활성 마스터 생성 없음.
- TX 밖 source/history 조회는 준비용이며 finalize의 잠긴 현재 상태와 다시 대조한다. parserVersion/currentJob 바뀌면409.

### 7.3 최종 잠금과 차이 반영

순서: V59 immutable singleton→run→선택 current Job ID 오름차순→payload ID 오름차순→관측 및 기존 활성 관계의 source code 오름차순→관계 행. source lock은 존재하는 inactive/deleted row도 필요 범위에 포함한다. 공고 snapshot writer의 source 코드순 잠금과 호환시킨다.

1. APPLIED면 먼저 저장된 완료 결과를 반환한다. 뒤늦은 baseline/revision 검사를 앞세워 성공 재요청을409로 만들지 않는다. 본문 문법/권한은 먼저 검사한다. APPLIED는 불변이므로 다른 valid expectedRevision도 현재 완료 결과 조회로 처리하며 다시 쓰지 않는다.
2. 미적용 run은 expectedRevision=준비 revision=현재 계산 revision, current Job·terminal·원문 hash·manifest·parserVersion 일치 여부 확인. 불일치409, 자동 rebase 없음. Job 잠금 뒤 payload의 current가 바뀌었으면 새 Job을 역순으로 추가 잠그지 않고409 rollback한다.
3. V59 잠금 아래 최신 APPLIED가 run.previousAppliedRunId와 같아야 한다. 동일 baseline에서 시작한 두 run은 하나만 반영, 늦게 끝난 옛 run은409. published pointer가 없는 신규 run만 이어갈 수 있다.
4. 최종 source 참조·관계 history를 재조회한다. 준비한 정책 판단과 모순이면 차단/충돌로 종료하고 live 변경하지 않는다.
5. pair identity=(source code,included code). 현재 active와 의미(included name)가 같으면 row 그대로 유지, 순번 위치만 바뀌었다고 row를 교체하지 않는다. source 이름은 같은 쌍 충돌 검증에 사용하되 별도 live FK 의미를 바꾸지 않는다.
6. 새 pair는 실제 근거 page의 payloadId로 insert. 같은 pair 의미 변경은 옛 row soft-deactivate 후 새 row insert. 누락 pair만 soft-deactivate. 공고 FK가 참조하는 row의 source_payload_id/name/code를 UPDATE하지 않는다.
7. 같은 pair가 여러 page에 있으면 동일 의미 검증 후 (pageNo,itemIndex,groupIndex) 최소 위치를 실제 sourcePayload 근거로 선택한다. 빈 이름 보완 출처는 동일 manifest/파서로 재현 가능하다.
8. deleted-only history 중 삭제 이유가 null/불명확한 최근 삭제가 있으면 자동 복원하지 않고 BLOCKED. deactivated_by_sync_run_id가 유효 APPLIED이고 그 삭제가 현재 baseline 이력에서 입증되는 경우에만 새로운 검증 run의 재등장 관측으로 새 row를 추가한다. 옛 row를 undelete하지 않는다.
9. updatedRelationCount는 의미 변경 pair 수, addedRelationCount는 새/증명된 재등장 pair 수, deactivatedRelationCount는 새 집합에서 빠진 pair 수다. 변경 때문에 닫은 옛 row를 누락 비활성 수에 중복 합산하지 않는다. unchanged는0.
10. 관계 변경·run APPLIED/validationRevision/manifestDigest/parserVersion/최종 집계·모든 raw publishedJob 선택을 같은 TX로 commit. SQL/제약/행수 실패면 전부 rollback한다. 응답 유실은 같은 저장 결과로 복구한다.

페이지 finalizer/명시 복구의 잠금은 Job→payload→source이며 run/V59를 뒤늦게 잡지 않는다. 공통 기술 실패도 Job만 처리한다. publication과 snapshot writer 사이에는 source row를 전부 정렬 잠근 뒤 관계를 읽고 써서 한 호출에 구/신 집합이 섞이지 않게 한다. 기존 snapshot 보정 자체는 실행하지 않는다.

이 계약은 우리 run의 전체 관측 집합·DB commit 원자성을 보장한다. 외부 나라장터가 여러 페이지 사이에 변하지 않는 단일 시점 snapshot은 보장하지 않는다. snapshotDate를 그런 토큰으로 해석하지 않고, 두 번 연속 수집 등 새 정책도 추가하지 않는다.

## 8. 안전성·운영 전환·rollback

- internal 경로 전체에 기존 token 인증/권한을 적용한다. user JWT/무인증/잘못된 internal token은 거절한다. 새로운 공개 업종 API나 admin 권한 확장은 없다.
- raw나 requestParams/serviceKey/resultMsg/producer 외부 자유문/DB driver cause를 로그·예외·실패 조회에 노출하지 않는다. 안전한 numeric ID·고정 code·count만 출력한다.
- 업종 parser/handler/finalizer 경계에서 예외 분류를 보존해 고정 안전 예외로 전달한다. DB retryable 오류는 cause 없는 안전 RuntimeException, 영구 무결성은 NaraSourcePayloadJobPermanentException, 기존 fence 거절은 원래 MateException 분류를 유지한다. catch-all 성공 처리 금지.
- persistence는 기존 jOOQ bind와 code순 batch를 사용한다. raw/failure 조회는 제한된 ID 및 keyset, completion은 정확히 한 run 범위의 페이지를 순서대로 읽는다. 운영 전체 raw 무제한 조회 없음.
- source row 최신성 및 tombstone 판정의 불확실함은 write를 줄이는 방향으로 차단한다. 원문/과거 Job/관계/공고 provenance 삭제 없음.
- V127 raw 상태 contract 때문에 구·신 앱 동시 writer는 금지다. 릴리스 전 총괄이 producer 수집과 기존 writer를 정지/배수하고 backup·검산·새 앱 시작 순서를 승인해야 한다. 이번 설계/개발에서 실제 앱 정지/배포를 하지 않는다.
- 신규 Backend 먼저 준비 후 MAT-262 실제 DTO 대조/독립 test/review/QC를 완료한다. MAT-260 뒤 run 없는 ingest는 관계를 갱신하지 않으므로 전환 공백을 배포 순서에서 명시한다. 구 producer를 FULL 성공으로 포장하는 fallback 금지.
- 실패한 migration은 트랜잭션 rollback. 성공 뒤 구 앱 binary 단순 rollback은 raw 컬럼/Job상태 호환이 없어 안전하지 않다. 원문·새 Job을 삭제하거나 상태를 위조하지 말고 forward fix 또는 별도 승인된 역이관을 준비한다. 운영 backup restore는 별도 승인이다.
- runtime 정상화 회귀 시 수집 중단 후 원인 분석. publication commit 이전 장애는 옛 관계 유지, commit 후 code rollback은 데이터 역변환을 의미하지 않는다.
- Backend slice는 MAT-259 선행 commit 위에서 단독 검증 가능하고 run 없는 수집도 접수/기본 처리 가능하다. Pipelines가 없어도 잘못된 관계 교체는 일어나지 않는다. 두 저장소의 최종 제품 완료는 APPLIED 실제 계약 검증까지다.

## 9. 정확한 편집 파일과 coding steps

아래 경로는 후보 wildcard가 아니라 이번 구현을 위한 구체 목록이다. M=mate-api/src/main/java/kr/co/mate/mate_api/, T=mate-api/src/test/java/kr/co/mate/mate_api/를 붙인다. 파생 소규모 data class/command/result는 명시한 같은 소유 파일 안에 둔다. 목록 밖 기능 파일이 필요하면 근거와 최소 경로를 계획에 먼저 기록하고 총괄에 전달한다. 별도 제품 정책 승인을 자동으로 만들지는 않는다.

### Step 1 — mat260-item-isolation

입력 원문을 기본 정보·관계 보류·batch 오류로 분리하고 순수 검산 규칙을 준비한다. 아직 기존 ingest가 부분 결과를 완전 성공으로 쓰지 않게 서비스의 임시 경계를 같은 step에서 명시한다. 최종 동작은 Step2에서 원자 Job 경로로 전환한다.

수정 M:
- application/service/industry/sourcepayload/parser/NaraIndustryMasterPayloadParser.kt
- application/service/industry/sourcepayload/parser/NaraIndustryMasterParsedItem.kt
- application/service/industry/sourcepayload/parser/NaraIndustryMasterParseResult.kt
- application/service/industry/sourcepayload/parser/NaraIndustryMasterBatchFailure.kt
- application/service/industry/sourcepayload/parser/NaraIndustryMasterParseErrorCode.kt
- application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt
- application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelation.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadIngestionService.kt

신규 M:
- application/service/industry/sourcepayload/parser/NaraIndustryMasterItemFailure.kt
- domain/industry/IndustryMasterSyncCompletenessPolicy.kt
- domain/industry/IndustryInclusionRelationSetPolicy.kt

수정 T:
- application/service/industry/sourcepayload/parser/NaraIndustryMasterPayloadParserTest.kt
- application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParserTest.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadIngestionServiceTest.kt

신규 T:
- domain/industry/IndustryMasterSyncCompletenessPolicyTest.kt
- domain/industry/IndustryInclusionRelationSetPolicyTest.kt

완료 조건: 정상/기본오류/관계보류 혼합, 안전한 batch 오류, 방향·EMPTY·이름 토큰 위치·길이·중복 코드가 독립 검증된다. Step1 중간 상태에서 기존 synchronous normalizer로 부분 집합을 보내지 않는다. 별도 deploy/commit 단위로 전달하지 않는다.

### Step 2 — mat260-common-job-and-recovery

V127과 기존 원문 경로를 함께 이관하여 컴파일 가능한 한 step으로 만든다. raw+Job+link 접수, 기본 마스터 최신 guard, token finalizer, 명시 복구/조회, 기존 6종 registry/linkage 회귀까지가 하나의 실행 책임이다.

신규 migration: mate-api/src/main/resources/db/migration/V127__industry_source_payload_common_jobs.sql

수정 M:
- domain/nara/entity/enums/NaraSourcePayloadType.kt
- domain/industry/entity/enums/IndustrySourcePayloadStatus.kt
- global/exception/IndustryErrorCode.kt
- application/port/input/industry/sourcepayload/IndustrySourcePayloadIngestionUseCase.kt
- application/port/input/industry/sourcepayload/IndustrySourcePayloadIngestCommand.kt
- application/port/input/industry/sourcepayload/IndustrySourcePayloadIngestResult.kt
- application/port/input/industry/IndustryMasterSourcePayloadNormalizationUseCase.kt
- application/port/input/industry/command/IndustryMasterSourcePayloadNormalizationCommand.kt
- application/port/input/industry/result/IndustryMasterUpsertResult.kt
- application/port/out/industry/IndustryMasterPort.kt
- application/port/out/industry/command/IndustryMasterSaveCommand.kt
- application/port/out/industry/result/IndustryMasterSaveResult.kt
- application/port/out/industry/sourcepayload/IndustrySourcePayloadPort.kt
- application/port/out/industry/sourcepayload/command/IndustrySourcePayloadInsertCommand.kt
- application/port/out/industry/sourcepayload/result/IndustrySourcePayloadResult.kt
- application/service/industry/IndustryMasterWriter.kt
- application/service/industry/IndustryMasterServiceMapper.kt
- application/service/industry/IndustryMasterSourcePayloadNormalizationService.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadIngestionService.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadIngestionMapper.kt
- adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt
- adapter/out/persistence/industry/mapper/IndustryMasterPersistenceMapper.kt
- adapter/out/persistence/industry/IndustrySourcePayloadPersistenceAdapter.kt
- adapter/out/persistence/bid/collectionrange/NaraRangeWriteLinkagePersistenceAdapter.kt
- adapter/input/web/industry/IndustrySourcePayloadController.kt
- adapter/input/web/industry/request/IndustrySourcePayloadIngestRequest.kt
- adapter/input/web/industry/response/IndustrySourcePayloadIngestResponse.kt

삭제 M (raw 상태의 기존 쓰기 계약만):
- application/port/out/industry/sourcepayload/command/IndustrySourcePayloadMarkProcessedCommand.kt
- application/port/out/industry/sourcepayload/command/IndustrySourcePayloadMarkFailedCommand.kt

신규 M:
- application/port/input/industry/sourcepayload/IndustrySourcePayloadReprocessingUseCase.kt
- application/port/input/industry/sourcepayload/IndustrySourcePayloadReprocessCommand.kt
- application/port/input/industry/sourcepayload/IndustrySourcePayloadProcessingQueryUseCase.kt
- application/port/input/industry/sourcepayload/IndustrySourcePayloadProcessingResult.kt
- application/port/out/industry/sourcepayload/IndustrySourcePayloadJobLinkPort.kt
- application/port/out/industry/sourcepayload/IndustrySourcePayloadFailurePort.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadReprocessingService.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadProcessingQueryService.kt
- application/service/industry/sourcepayload/job/IndustrySourcePayloadJobHandler.kt
- application/service/industry/sourcepayload/job/IndustrySourcePayloadJobPolicy.kt
- application/service/industry/sourcepayload/job/IndustrySourcePayloadPreparedResult.kt
- application/service/industry/sourcepayload/job/IndustrySourcePayloadJobFinalizer.kt
- application/service/industry/sourcepayload/event/IndustrySourcePayloadReceivedPayload.kt
- application/service/industry/sourcepayload/event/IndustrySourcePayloadReceivedEventListener.kt
- adapter/out/persistence/industry/IndustrySourcePayloadJobLinkPersistenceAdapter.kt
- adapter/out/persistence/industry/IndustrySourcePayloadFailurePersistenceAdapter.kt
- adapter/out/persistence/industry/IndustryPersistenceContext.kt
- adapter/input/web/industry/IndustrySourcePayloadProcessingController.kt
- adapter/input/web/industry/request/IndustrySourcePayloadReprocessRequest.kt
- adapter/input/web/industry/response/IndustrySourcePayloadProcessingResponse.kt

신규 T:
- adapter/out/persistence/industry/IndustrySourcePayloadCommonJobMigrationTest.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadReprocessingIntegrationTest.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadJobFinalizerIntegrationTest.kt
- adapter/input/web/industry/IndustrySourcePayloadProcessingSecurityTest.kt
- application/service/nara/sourcepayloadjob/IndustrySourcePayloadJobRegistryIntegrationTest.kt

수정 T:
- application/service/industry/sourcepayload/IndustrySourcePayloadIngestionServiceTest.kt
- application/service/industry/sourcepayload/IndustrySourcePayloadIngestionServiceIntegrationTest.kt
- adapter/out/persistence/industry/IndustrySourcePayloadPersistenceAdapterTest.kt
- adapter/out/persistence/industry/IndustryMasterPersistenceAdapterTest.kt
- adapter/input/web/industry/IndustrySourcePayloadControllerTest.kt
- application/service/industry/IndustryInclusionReconciliationIntegrationTest.kt
- application/service/industry/IndustryMasterServiceTest.kt
- application/service/industry/IndustryMasterServiceIntegrationTest.kt
- application/service/nara/sourcepayloadjob/NaraSourcePayloadJobClaimServiceTest.kt
- application/service/nara/sourcepayloadjob/NaraSourcePayloadJobCoordinatorTest.kt
- application/service/nara/sourcepayloadjob/NaraSourcePayloadJobFailureServiceTest.kt
- application/service/nara/sourcepayloadjob/NaraSourcePayloadJobRecoveryServiceTest.kt
- adapter/input/scheduler/nara/NaraSourcePayloadJobRecoverySchedulerTest.kt
- adapter/out/persistence/nara/NaraSourcePayloadProcessingJobPersistenceAdapterTest.kt

추가로 raw 직접 생성 fixture의 schema 호환 수정만 허용하는 기존 T:
- adapter/out/persistence/bid/BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest.kt
- adapter/out/persistence/bid/BidNoticeQueryPersistenceAdapterTest.kt
- adapter/out/persistence/bid/BidNoticeRestrictionCurrentPublicationMigrationTest.kt
- adapter/out/persistence/industry/IndustryInclusionMigrationConstraintTest.kt
- adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapterTest.kt
- adapter/out/persistence/industry/IndustryInclusionSyncVersionMigrationTest.kt

이 파일들은 직접 raw INSERT/옛 상태 필드 참조 검색으로 확인했다. V126 이전 historical migration snapshot의 SQL 입력은 그대로 보존하고 현재 schema fixture만 Job/link와 함께 만든다. historical 테스트를 최신 schema 기대값으로 덮지 않는다.

공통 test 수정은 enum 7종의 registry fixture/회귀를 위한 것으로 기존 assertion 완화가 아니다. Handler/PolicyRegistry, Dispatcher/Coordinator/Claim/Failure/Recovery/WriteGuard의 production 알고리즘은 read-only 재사용한다. 업종은 typed linkage에서 raw 소속/current pointer와 unbound 조건을 검증하며 다른 6종 분기는 유지한다.

### Step 3 — mat260-sync-run-membership

V128, 등록/페이지 귀속/동일 snapshot GET/revision 도출을 연결한다. 등록·요청 충돌과 페이지 범위를 내부 API에서 확인한다. relation live 쓰기 없음.

신규 migration: mate-api/src/main/resources/db/migration/V128__industry_master_sync_runs.sql

신규 M:
- application/port/input/industry/sync/IndustryMasterSyncRunUseCase.kt
- application/port/input/industry/sync/IndustryMasterSyncRunCommand.kt
- application/port/input/industry/sync/IndustryMasterSyncRunResult.kt
- application/port/out/industry/sync/IndustryMasterSyncRunPort.kt
- application/service/industry/sync/IndustryMasterSyncRunService.kt
- application/service/industry/sync/IndustryMasterSyncPageContract.kt
- adapter/out/persistence/industry/IndustryMasterSyncRunPersistenceAdapter.kt
- adapter/input/web/industry/IndustryMasterSyncRunController.kt
- adapter/input/web/industry/request/IndustryMasterSyncRunRequest.kt
- adapter/input/web/industry/response/IndustryMasterSyncRunResponse.kt

Step2의 ingest/조회/재처리/port/result/persistence/DTO 파일에 nullable run/page echo 및 membership/published pointer 보호를 연결한다.

신규 T:
- adapter/out/persistence/industry/IndustryMasterSyncRunMigrationTest.kt
- application/service/industry/sync/IndustryMasterSyncRunIntegrationTest.kt
- adapter/input/web/industry/IndustryMasterSyncRunControllerTest.kt

### Step 4 — mat260-completion-publication

TX 밖 검산/manifest와 TX 안 잠금·baseline·차이 반영을 완성한다. Step1 정책과 Step3 상태 response를 재사용한다.

신규 M:
- application/port/input/industry/sync/IndustryMasterSyncCompletionUseCase.kt
- application/port/input/industry/sync/IndustryMasterSyncCompletionCommand.kt
- application/port/out/industry/sync/IndustryMasterSyncPublicationPort.kt
- application/service/industry/sync/IndustryMasterSyncPreparationService.kt
- application/service/industry/sync/IndustryMasterSyncCompletionService.kt
- application/service/industry/sync/IndustryMasterSyncCompletionFinalizer.kt
- adapter/out/persistence/industry/IndustryMasterSyncPublicationPersistenceAdapter.kt
- adapter/input/web/industry/request/IndustryMasterSyncCompletionRequest.kt

수정은 Step1의 완결성/집합 정책, Step3 RunPort/RunAdapter/RunController/Request/Response 및 Step2 raw/link 결과의 게시 pointer 연결에 한정한다. MAT-259 IndustryInclusionRelationPersistenceAdapter의 과거 관측 저장/검증은 읽기 근거로 보존하며 새 publication에서 재호출하지 않는다. 기존 공고 snapshot writer/보정 서비스 production을 수정하지 않는다.

관측의 실제 최소 groupIndex와 이름 보완 토큰 수를 completion으로 손실 없이 전달하기 위해 기존 NaraIndustryMasterParsedItem/NaraIndustryMasterPayloadParser/NaraIndustryInclusionRelationParser의 결과 연결만 함께 수정한다. 같은 승인 파서 계약의 보존이며 새 문법이나 업무 정책은 추가하지 않는다.

신규 T:
- application/service/industry/sync/IndustryMasterSyncCompletionIntegrationTest.kt
- application/service/industry/sync/IndustryMasterSyncConcurrencyTest.kt

수정 T: Step3 run controller/integration, Step2 복구/finalizer 통합, 기존 IndustryInclusionReconciliationIntegrationTest. 동시성은 독립 실제 TX, latch/barrier와 timeout으로 재현하며 sleep 운에 기대지 않는다.

### Step 5 — mat260-wire-regression-and-audit

제품 범위를 추가하지 않고 실제 HTTP 직렬화·DB·Pipelines fixture 대조와 공통 회귀, 함수별 주석/책임 self-audit를 완결한다.

신규 T:
- adapter/input/web/industry/IndustryMasterSyncWireContractTest.kt

신규 fixture:
- mate-api/src/test/resources/industry-sync/mat262-wire-contract.json

수정 전달 설정:
- .gitattributes — 위 fixture 정확한 한 경로만 `-text`로 지정한다. 총괄의 wire 전달 보완 요청에 따라 core.autocrlf로 checkout bytes/SHA가 달라지는 것을 막으며 전역 줄바꿈 정책은 바꾸지 않는다.

공통 fixture는 synthetic 등록/page/초기GET/처리중GET/terminal-partialGET/APPLIED GET/completion/replay/error 목록과 예상 의미를 담는다. Backend 실제 Jackson+CommonResponse 응답을 fixture와 대조한 뒤 총괄이 MAT-262 채팅에 exact bytes/SHA256/Backend commit을 인계한다. Pipelines 담당자가 자기 repo fixture 및 현 validators로 소비/실행한다. 이 checkout에서 Pipelines 파일을 수정하거나 그 테스트를 실행하지 않는다. 두 구현 모두 하드코딩한 서로 다른 예시가 맞는다는 검사로 대체하지 않는다.

모든 step에서 implementation_plan.md는 기록을 위해 편집 가능하다. Step 전략과 label을 알리고 기존 포괄 승인을 근거로 workflow approve strategy/step을 기록한다. guard edit 직후 apply_patch로 편집하고 focused 검증/완료 보고/complete step을 수행한다. 구현 최종 self-audit는 승인 계약별 PASS/FAIL/N/A와 함수별 comment 정책 근거를 남기며 FAIL이면 test에 넘기지 않는다.

## 10. 검증 계획과 실행 책임

아래 명령은 **예정**이며 이번 design에서 실행하지 않았다. 모든 Backend Gradle은 checkout root의 .agents/bin/gradle-safe만 사용하며 wrapper가 mate-api에서 실행한다. compile/codegen도 예외 없음. lock owner/container를 지우거나 별도 JVM을 시작하지 않는다. 실제 test workflow는 diff를 독립 분석해 matrix를 확정한다.

| 단계 | focused command |
| --- | --- |
| 1 | .agents/bin/gradle-safe test --tests '*NaraIndustryMasterPayloadParserTest' --tests '*NaraIndustryInclusionRelationParserTest' --tests '*IndustryMasterSyncCompletenessPolicyTest' --tests '*IndustryInclusionRelationSetPolicyTest' --tests '*IndustrySourcePayloadIngestionServiceTest' |
| 2 migration | .agents/bin/gradle-safe migrationTest --tests '*IndustrySourcePayloadCommonJobMigrationTest' |
| 2 runtime | .agents/bin/gradle-safe test --tests '*IndustrySourcePayload*Test' --tests '*IndustryMasterPersistenceAdapterTest' --tests '*IndustryMasterService*Test' --tests '*IndustryInclusionReconciliationIntegrationTest' --tests '*NaraSourcePayloadJob*Test' --tests '*NaraSourcePayloadProcessingJobPersistenceAdapterTest' |
| 3 migration | .agents/bin/gradle-safe migrationTest --tests '*IndustryMasterSyncRunMigrationTest' |
| 3/4 run | .agents/bin/gradle-safe test --tests '*IndustryMasterSync*Test' --tests '*IndustrySourcePayloadReprocessingIntegrationTest' --tests '*IndustryInclusionReconciliationIntegrationTest' |
| 5 shared contracts | .agents/bin/gradle-safe test --tests '*IndustryMasterSyncWireContractTest' --tests '*IndustrySourcePayloadProcessingSecurityTest' --tests '*NaraRangeBoundJob*Test' --tests '*NaraRangeWriteFence*Test' --tests '*BidNotice*SourcePayloadJob*Test' |
| inspect full QC | .agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g |

build.gradle.kts는 test에서 **/*MigrationTest.class를 제외하고 migrationTest에서 실행한다. migration 검증을 test 필터에만 넣어 통과라고 보고하지 않는다. 기존 259의 IndustryInclusionMigrationConstraintTest는 이름상 일반 test, IndustryInclusionSyncVersionMigrationTest는 migrationTest 소속이다. full build는 migrationTest 및 테스트 인프라 규약을 포함한다.

필수 증거:

| 위험 | 실제 검증할 결과 |
| --- | --- |
| 부분 입력 | 정상+기본오류+관계오류 혼합에서 정상 기본 저장, item별 집계/실패 위치 정확, live 변화0 |
| 구조/0건 | missing/null/문자열 items는 실패, 명시 빈 page1은 보존되지만 BLOCKED, 기존 관계 변화0 |
| 방향/이름 | 0001→0003, 바깥5529 네 쌍, 자기/무관endpoint/충돌 음성. 동일 run 기본 이름만 보완, 다른 run/DB 이름 불허 |
| 성과 의미 | saved=inserted+updated, stale/deleted skip 제외, 모든 관계 보류+saved>0인 업종 PARTIAL, saved=0 전항목 실패 FAILED |
| 기술 오류 | DB write 중 예외→기본 정보+실패+보조+Job 모두 rollback, 같은 Job 기술 retry/소진. raw/cause 미노출 |
| 접수/복구 | 동시 중복 ingest1개, same key diff409, AFTER_COMMIT만 dispatch, 다른 reprocess key 동시1개, 같은key 같은Job, old Job/failure 보존 |
| current/type | 다른 raw/currentJob/common run 억지 연결을 FK/linkage/guard 거절, stale token이 결과 변경 못함 |
| 최신성 | 늦은 옛 raw/동일 raw 다른 전송 fetchedAt/동시 새 코드에서 마스터 역전 없음, 새 APPLIED 뒤 옛run 복구로 관계부활 불가 |
| 이관 | V126 상태별 fixture→V128, raw JSON/시각/상태/기존 관계/snapshot FK/V59 cutoff 보존. PROCESSED requestedCount와 actual saved 미상 분리 |
| 이관 실패 | legacy counts 불일치/미연결/잘못된 Jobtype/전역 key충돌은23514, 자동 보정·빈 실패 생성·날짜 run 귀속 없음 |
| 공통 제약 | PURCHASE_ITEM succeeded0 PARTIAL 유지, 다른5종 거절 유지, 업종 saved0 PARTIAL 거절. 7종 startup 등록, 기존6종 claim/finalize/recovery/fence 동일 |
| 전체 완결성 | exact pages/count/유일 기본코드/고정 query/header; duplicate codes/content conflict/missing/짧은중간page는 게시 불가 |
| revision | 생성/claim/retrywait/reclaim/stale reclaim/terminal/reprocess 단조 증가, snapshot 등식 일치, old completion revision409 |
| BLOCKED 재검산 | 이름외 실패를 자동 성공화하지 않음, 명시 복구 current 변경 후 GET INCOMPLETE/null, 새 검산만 결과 갱신 |
| FULL 차이 | A→B,C에서 B,D로: B row 보존, C soft-delete, D 실제page FK 신규. EMPTY item과 다른item의 동일source 관계 합집합 유지 |
| provenance | 의미변경 새row, deleted-only 불명확 복원 차단, 검증 APPLIED 삭제 후 새run 재등장 근거 확인, 과거 공고 FK 값 동일 |
| 원자성 | 관계 diff 중간 DB 실패시 run/manifest/publishedJob/관계 전부rollback |
| 경쟁 | 동시 두 completion 하나 반영/동일run 중복 같은결과, 준비중 재처리409, snapshot writer 구/신 집합 혼합 없음 |
| V59 | FOR UPDATE 직렬화 확인, 기존 UPDATE/DELETE55000 유지, cutoff/과거 marker 불변 |
| 실제 wire | HTTP200 isSuccess boolean, Long 정수, 필드 전부존재/명시null, 실제 PARTIALLY_PROCESSED, APPLIED GET 6counts, 유실재요청 stale검사보다 APPLIED우선 |
| 권한/누출 | 모든 새 route 무인증/잘못된 internal token/사용자JWT 거절. 안전 fixture marker를 raw/resultMsg/DB cause에 넣고 응답·로그 비노출 확인 |
| 연결 검증 | Backend 실응답 fixture SHA와 MAT-262 현 client 입력을 공유, 양쪽 revision/파일·실행 결과 기록 전 연동 PASS 금지 |

보안·HTTP 설계는 N/A가 아니다. 도메인 실제 SQL/트랜잭션 검증을 mock 호출 횟수만으로 대신하지 않는다. 기존 테스트의 비동기 전환은 await/event/DB 결과로 검증하고 무작정 timeout을 늘리지 않는다.

## 11. 설계 검산·남은 인계

설계상 PASS: 승인 범위/3테이블/공통 엔진 재사용, V16/V17/V18 의미 구분, legacy 요청 수 보존과 실제 성과 미상, typed linkage, current/published FK, run 밖 관계 쓰기 금지, FULL 합집합과0건/이름/삭제 근거 보호, 잠금 순서와 source snapshot 호환, 응답 유실 멱등, 정확한 wire/보안/기존6종 회귀 계획.

설계상 N/A: 운영 실행/배포/공고 보정/DB 초기화/새 Linear child/다른 저장소 제품 편집. 이번 채팅 권한 밖이다.

설계 완료 당시 실행 증거는 미완료였다. 현재 구현·focused 검증과 미완료 경계는 §13·§14가 최신 기록이다. 이는 설계 readiness=ready와 구분한다. MAT-262 self-audit의 연동 FAIL은 실제 Backend 결과와 양쪽 검증 전까지 해제할 수 없다.

대조한 참조 SHA256:
- MAT-262 implementation_plan.md: 348b9678eec5e96152261a6c162a30357e10c9e4641eb123e65e0eb37119cb3d
- industry_master_client.py: 572244b5e9b5c4defeaaf847542d2b1563dd3504b1cb7798874dd2bee7273b90
- sync_runtime.py: 8108264aeb931a9678bef6c9066d1ce50a5a5a916c77bdc9aa8c2fb839294263
- sync_flow.py: 638b20bad7b225206020d733fe03bfd5665c573f7980640e8ee7c398901f4a2b

설계와 MAT-262 현 wire 사이의 새로운 필드·enum·endpoint 불일치는 만들지 않았다. 설계 당시 Backend 신규 DTO는 없었으며, 이후 실제 구현에서 최소 page1 metadata 수락, ALWAYS null 직렬화, history 기반 revision과 current-only 집계, APPLIED replay 순서를 §13의 실제 DB/HTTP 검증으로 확인했다.

최종 Wiki Update Check는 총괄 inspect가 소유한다. 후보: source payload의 current Job 대 과거 복구 Job, 업종 관계 방향·FULL publication·운영 복구 절차. 기존 mate-docs 업종 문서 dirty 변경은 덮어쓰지 않는다.

다음 implement 채팅은 이 checkout/branch/HEAD를 다시 확인하고 .agents/bin/workflow implement 및 check부터 시작한다. 전체 전략 label MAT-260-industry-processing-recovery와 위 다섯 step label에 같은 사용자 승인 근거를 남기고 진행한다. 총괄이 branch/commit/공동 plan 복원·외부 이슈·PR을 연결한다.

## 12. 이번 설계 완료 기록

- design launcher, refresh-rules, workflow check 및 필수 6개 skill 전체 읽기를 완료했다.
- guard edit 후 apply_patch로 이 implementation_plan.md만 MAT-260 전용으로 전환했다. 원래 MAT-261 계획은 총괄 보존본 및 기존 commit 근거를 유지한다.
- 사용자 상세 승인과 최신 Linear를 근거로 workflow approve plan 실행 성공. PLAN_APPROVED=true, PLAN_TRACK=MAT-260-industry-processing-recovery, PLAN_WORKFLOW=design, PLAN_LABEL=MAT-260-industry-processing-recovery를 기록했다. 과거 MAT-261 승인을 MAT-260 승인으로 재사용하지 않았다.
- workflow check와 git diff --check 통과. 실제 branch/HEAD는 §1과 같고 working change는 implementation_plan.md 하나다. LF→CRLF 안내는 저장소 속성 경고이며 공백 검사 실패가 아니다.
- 제품 코드·DDL·테스트·운영·외부 상태는 변경하지 않았고 Gradle/test 실행도 없다. 5개 coding step과 정확한 파일/검증 명령을 별도 implement 채팅에 인계할 준비가 됐다.

## 13. 구현 실행 기록

- implement launcher/refresh-rules/check 통과. branch/HEAD/단일 plan 변경을 §1과 대조했다. MAT-260/261/262 실제 계약을 직접 조회했으며 모두 In Progress다. 외부 상태는 변경하지 않았다.
- 사용자 “승인할께” 및 §1·§9의 연속 진행 승인을 근거로 전체 strategy MAT-260-industry-processing-recovery와 step mat260-item-isolation을 승인 기록했다. 코드 적용은 이 implement 채팅이 직접 수행한다.
- Step1: 기본 항목/관계 오류 격리, 안전한 오류 분류와 위치, 동일 회차 이름 보완·관계 집합 순수 정책. 기존 동기 경로는 항목 오류가 있으면 저장하지 않는다. 기존 전체 batch 실패 유지 대안은 정상 항목 유실을 해결하지 못하므로 채택하지 않는다.
- Step1 focused 검증: 최초 sandbox 실행은 Gradle cache lock 쓰기 권한으로 테스트 시작 전 종료(환경 실패 1회). 동일 wrapper의 승인된 권한 실행은 BUILD SUCCESSFUL(1m26s), 42 tests / 0 failures / 0 errors / 0 skipped. parser14 + relation14 + ingest6 + completeness4 + set4. 원래 §10 명령 그대로 실행했고 test-results/test XML을 직접 합산했다.
- Step1 diff는 §9 범위만 포함한다. 새 정책은 순수 Kotlin, 파서는 DB 접근 없음, 기존 동기 ingest는 itemFailures를 저장 경로에 전달하지 않는다. comment-function-contract/rule-ownership/flow 점검: 공개 parse/compare/evaluate와 result factory에 계약 KDoc, private 구조/날짜/위치 판단에 이유 주석 적용. 기존 동기 경계는 Step2에서 교체하므로 별도 전달하지 않는다.
- Step2 상세 전략: V127에서 raw 상태를 검산 후 공통 Job/link로 옮기고 current pointer를 강제한다. 원래 fetchedAt을 조건부 마스터 쓰기에 전달하고 Job→payload→code 잠금으로 원자 완료한다. 새 명시 복구는 prior/key/current guard를 검증해 새 Job을 만들며 실패 이력은 유지한다. 기존 6종 engine은 변경하지 않고 typed linkage/registry를 검증한다. §9 파일 및 §10 migration/runtime 명령 사용. 전체 최종 QC·독립 test/review는 미완료다.
- Step2 compile: 첫 실행의 잘못된 import 및 PreparedResult 필수 payloadType 누락을 수정했다. 동일 wrapper 재실행은 BUILD SUCCESSFUL(8m3s). 지연 중 살아 있는 Kotlin compiler를 확인했고 JVM/lock/container를 종료하거나 제거하지 않았다.
- Step2 runtime 첫 실행: 138 tests 중 31 failures, 0 errors/skips. 원문 저장의 plain SQL OffsetDateTime binding이 varchar로 전달된 한 원인으로 DB가 거절했다. raw/link/failure/master의 새 SQL에서 timestamptz를 명시한 수정 후 재검증 중이다. 공통 6종의 production engine 변경은 없다.
- Step2 테스트 fixture 변경: 기존 공고 reconciliation 검증은 같은 과거 관계 저장 port로 근거를 준비하도록 분리했다. 새 ingest의 live 관계 무변경은 업종 finalizer DB 테스트가 검증하고, FULL 완료와 snapshot 경쟁은 Step4가 검증한다. V59 historical migration 테스트는 target=59를 명시하여 당시 fixture를 V127에 잘못 적용하지 않게 했다. 기존 assertion은 보존했다.
- Step2 이력/잠금 보강: duplicate reprocess는 후속 Job의 상태를 잠금 없이 조회하여 raw→새 Job 역순 잠금을 피한다. legacy-unversioned RECEIVED가 worker에 회수되면 새 파서 검증을 사칭하지 않고 안전한 영구 실패로 남기며, 이후 안전성 검증을 통과하는 명시 Job만 industry-master-v2를 부여한다. 실패 행은 PROCESSING의 실제 item 위치에서만 추가하고 이후 변경/삭제를 거절한다.
- Pipelines 현 industry_master_client.py, industry_payloads.py, sync_runtime.py, sync_flow.py를 읽기 전용으로 직접 대조했다. 실제 Backend 직렬화 fixture가 아직 없어 연결 검증은 미완료이며, 준비되면 pre-commit fixture SHA256 + base HEAD + source/diff digest를 총괄에 보고한다. 이 checkout에서 Pipelines 편집/테스트/다른 채팅 메시지는 실행하지 않는다.
- Step2 runtime 재검증1: 138 중 원문/복구/공통 120 통과, 공고 fixture 파서 인자 순서 오류 18 실패. named arguments로 수정했다. 재검증2: 139 중 138 통과, 새 실제 DB rollback/로그 검사만 실패했다. DB/Job rollback과 retry는 통과했으나 Spring Boot ExceptionTranslatorExecuteListener가 batch SQLException cause를 handler 이전에 출력했다. 기존 AdminNotificationSqlExecutor의 scoped derive 패턴을 확인했다. 새 최소 파일 IndustryPersistenceContext.kt를 §9에 추가해 업종 adapter의 SQL bind/result logging 및 Boot cause logging을 차단하고 SQLSTATE 23만 무결성 실패로, 나머지는 안전한 기술 오류로 전달한다. 전역 설정/공통 6종 engine은 변경하지 않는다. 허용된 업종 persistence 범위 안의 보안 실패 수정이며 새 제품 정책이 아니다.
- Step2 runtime 최종 재검증3: BUILD SUCCESSFUL(5m3s), 139 tests / 0 failures / 0 errors / 0 skipped. SQL 오류 주입 뒤 기본 업종/항목 오류/보조 성과 rollback, 같은 Job RETRY_WAIT, 안전한 DB error_message, 캡처 로그의 원문/DB cause 표식 비노출을 실제로 검증했다. migrationTest는 별도 실행 BUILD SUCCESSFUL(44s), 5 tests / 0 failures / 0 errors / 0 skipped. 두 task의 XML을 직접 확인했다.
- Step2 scoped ktlintFormat은 수정 Kotlin 파일에만 적용했다. 최초 자동 수정 불가 긴 SQL 상수를 나눠 동일 범위 재실행 PASS, 비노출 SQL 파일 추가 뒤 재실행 PASS. git diff --check PASS. 기존6종 engine, V126 이하 DDL, 기본 checkout, 외부 상태는 변경하지 않았다.

### Step2 함수·책임 점검 기록

아래 함수는 변경된 production 타입 전체를 읽고 comment-function-contract/rule-ownership/flow/comment-audit를 점검했다. DTO의 compiler-generated accessor는 명시 함수가 아니므로 N/A다. application-defined override는 표에 적은 소유 port 계약을 참조하고 SQL/잠금 수단만 구현체에서 설명한다. 최종 5단계 audit에서 최종 diff 기준으로 다시 대조한다.

| 함수 목록 | 판정·소유 근거 |
| --- | --- |
| IndustrySourcePayloadIngestionUseCase.ingest; IngestionService.ingest/existing | PASS: 접수·중복·fetchedAt 불변은 input port, 같은 TX 생성·commit event는 service. existing의 JSON 조건 비교 이유 주석 |
| IngestionMapper.toInsertCommand/toUpsertCommand/toNormalizationCommand/toIngestResult/calculateIndustryItemCount/toApplicationOffsetDateTime | PASS: 공개 mapper의 receiver/param/return 명시. 배열 수 관측과 시각 보존의 의미는 helper 주석 |
| IndustryMasterSourcePayloadNormalizationUseCase.normalize; NormalizationService.normalize; IndustryMasterWriter.saveSource | PASS: 기본 정보만 쓰는 업무 결과와 최신성은 use case, 검증/Clock/변환은 Writer |
| IndustryMasterPort.saveAll; IndustryMasterPersistenceAdapter.saveAll/saveSourceCommands/findExistingRowsIncludingDeleted; IndustryMasterServiceMapper.toUpsertResult | PASS: 조건부 저장 계약은 port/use case, 코드순 잠금/RETURNING/실제 성과는 SQL, 결과 전달은 mapper. 그 외 기존 조회/검색/category helper는 의미 변경 없어 N/A |
| IndustrySourcePayloadPort.insertIfAbsent/findByRequestKey/findById/changeCurrentJob 및 RawAdapter 같은 override; RawAdapter.toResult/invalid | PASS: nullable/잠금/CAS 의미는 port, SQL과 현재 Job 상태 변환은 adapter. invalid는 고정 오류 한 줄 위임으로 N/A |
| IndustrySourcePayloadJobLinkPort.findByJobId/findByReprocessKey/findAttemptStatus/insert/saveResult/isLegacyUnapplied 및 LinkAdapter 같은 override; LinkAdapter.toResult | PASS: 이력/key/성과 미상은 port. 잠금 없는 중복 상태 조회, SQL unique/FK, null 보존은 adapter |
| IndustrySourcePayloadFailurePort.save/find 및 FailureAdapter 같은 override | PASS: 실패 위치·조회 범위 계약은 port, bind/중복/keyset은 adapter. 원문 자유문 필드 없음 |
| IndustryPersistenceContext.privateIndustryContext; IndustrySafeSqlFailureListener.exception | PASS: 업종 한정 설정 복제·공유 connection 유지와 SQLSTATE 분류를 adapter에서 소유. callback 로컬 계약 문서화 |
| IndustrySourcePayloadJobHandler.prepare/finalize/safely/invalid; JobFinalizer.finalize/invalid | PASS: 공통 handler 계약 유지, 준비/완료 분리 및 current/token/버전 검산·DB 원자성은 finalizer. safely는 cause 제거 및 기술/무결성 구분 이유 주석, invalid는 고정 오류 위임으로 N/A |
| IndustrySourcePayloadReceivedEventListener.handle | PASS: AFTER_COMMIT 및 제출 거절의 DB recovery 의미와 event param 명시 |
| IndustrySourcePayloadReprocessingUseCase.reprocess; ReprocessingService.reprocess/replay | PASS: 멱등·후속 시도·불가 조건은 use case. expected Job→raw 및 중복 응답 추가 잠금 금지는 service |
| IndustrySourcePayloadProcessingQueryUseCase.get/failures; ProcessingQueryService.get/failures | PASS: 미상/null·소속·조회 상한은 use case. 일관된 읽기 snapshot과 size+1 cursor는 service |
| IndustrySourcePayloadController.ingest; ProcessingController.get/reprocess/failures; ReprocessRequest.fromJson; IngestResponse.toResponse | PASS: HTTP binding/200 envelope/nullable 직렬화와 각 param/return을 adapter·DTO에서 소유. 즉시 정규화라는 옛 설명 제거 |
| NaraRangeWriteLinkagePersistenceAdapter.readRouting/findJobLink/industryRouting/detailRaw | PASS: 기존 application-defined 연결 계약 유지. 업종 분기만 추가해 공고 run으로 가장하지 않고 current 소속/타입/count/unbound를 대조. 다른6종 분기 불변 |

- Step3 상세 전략: 승인된 V128/RunPort/RunService/Controller/DTO와 원문 귀속 필드를 추가한다. V59→run 등록 잠금과 run→Job/raw 접수 순서를 유지한다. 첫 page1의 최소 metadata부터 고정하고 Job 전체 이력의 SUM revision과 current-only 집계를 동일 snapshot으로 조회한다. 원문 canonical hash와 고정 조건을 비교하며 snapshotDate는 표시 정보로만 보존한다. relation publication은 아직 쓰지 않는다. §10의 회차 migration 및 API/동시 접수 focused 검증을 수행한다.
- Step3 책임 분리: page metadata와 canonical hash 검산을 RunService/ingest 오케스트레이션에 섞지 않도록 IndustryMasterSyncPageContract.kt 한 파일을 같은 승인 업종 application 범위에 추가했다. 새 정책·의존성·테이블 추가는 없다.
- Step3 첫 compile은 PASS(1m4s). 첫 runtime은 58 tests 중 57 PASS/1 FAIL이었다. 회차 필드가 없는 기존 HTTP 요청에서 Jackson3 MissingNode.longValue를 먼저 호출한 형식 변환 오류이며, 존재 여부 분기 뒤에만 변환하도록 수정했다. 등록/조회 HTTP 3개와 실제 DB 회차 7개는 첫 실행에서 PASS였다. 기존 접수의 형식 오류는 승인 I004로 대조하며 malformed JSON은 기존 C001을 유지했다.

### Step3 함수·책임 점검 기록

| 함수 목록 | 판정·소유 근거 |
| --- | --- |
| IndustryMasterSyncRunUseCase.register/get; RunService.register/get | PASS: FULL 고정 조건·동일 key 결과·만료 BLOCKED 투영은 input port, V59 등록 순서·Clock·RR snapshot은 service |
| IndustryMasterSyncRunPort.lockPublicationGuard/latestAppliedRunId/findByProducerKey/findById/insert/setMetadata/snapshot 및 RunAdapter 같은 override | PASS: caller TX/nullable/정확한 범위/leaf/revision은 port. SQL의 V59 row lock·불변 INSERT·한 SELECT 집계와 numeric overflow 검산은 adapter |
| RunAdapter.toRun/invalid; IndustryMasterSyncRunSnapshot.toSyncRunResult | PASS: nullable metadata 보존과 BLOCKED revision 불일치의 표시 의미를 helper에 문서화. invalid는 고정 I014 위임으로 주석 반복 N/A |
| IndustryMasterSyncPageContract.validateIdentity/metadata/contentHash/metadataInteger/canonical/invalid | PASS: 공개 함수의 고정 수집 조건·최소 metadata·SHA256 계약과 param/return/failure 명시. private 정수 허용 형식·key 정렬 이유 문서화, invalid는 고정 오류 위임으로 N/A |
| IndustryMasterSyncRunController.register/get; SyncRunRequest.fromJson/toCommand; SyncRunResult.toResponse | PASS: 정확한 JSON key·integer coercion 차단·HTTP200 CommonResponse·명시 null은 HTTP 소유. 등록 의미 조건은 use case가 소유 |
| IndustrySourcePayloadIngestRequest.fromJson/toCommand/invalid; SourcePayloadController.ingest; IngestResponse.toResponse | PASS: 원문 보존·엄격한 형식 해석과 nullable FULL 귀속을 HTTP 경계에 명시. 없음/null에는 숫자 변환을 호출하지 않음 |
| IngestionUseCase.ingest; IngestionService.ingest/existing/publicationStatus; IngestionMapper.toInsertCommand/toIngestResult | PASS: FULL 귀속·동일 요청 반환 계약은 port에 갱신. run 잠금→metadata→Job/raw/link 순서와 stored JSON/hash 비교, snapshotDate 제외 이유는 service/helper에 설명 |
| RawAdapter.insertIfAbsent/toResult; LinkAdapter.toResult/industrySavedCounts | PASS: 원문 current Job 공통 집계와 보조 성과를 같은 SELECT에서 읽어 worker 완료 사이의 혼합 응답을 방지. unknown 보조 값은 null 유지 |
| ReprocessingService.reprocess; ProcessingQueryService.get | PASS: 기존 input port의 게시 완료 복구 거절을 raw pointer로 집행하고 실제 pageNo를 새 Job에 보존. 조회는 동일 RR snapshot의 run 게시 상태를 전달 |

Step3 변경 타입 전체를 확인해 수집 조건 해석·오케스트레이션·SQL·직렬화 책임을 분리했다. 테스트의 동시 등록은 독립 TX/CyclicBarrier/timeout이며 임의 sleep을 사용하지 않는다. V128 이전 DDL 및 기존 공통 6종 엔진은 변경하지 않았다.

- Step3 runtime 재검증 PASS: 58 tests / 0 failures / 0 errors / 0 skipped. V128 첫 migrationTest는 실제 제약 거절이 맞았지만 예외 stack 문자열에 SQLSTATE가 표시된다고 가정한 assertion 2개가 실패했다. root SQLException.sqlState=23514 직접 대조로 수정했고 별도 재검증 BUILD SUCCESSFUL(42s), 3 tests / 0 failures / 0 errors / 0 skipped다. 제약을 약화하거나 성공 조건을 변경하지 않았다.
- Step3 형식 자동 정리 후 긴 test JSON 상수 한 곳을 분리했다. formatter와 migrationTest를 한 invocation에 결합하면 기존 jooqCodegen task의 implicit dependency 검증이 거절하므로 둘을 분리했다. 빌드 설정·생성 jOOQ 코드는 수정하지 않았다. git diff --check PASS.
- 총괄 경유 MAT-262의 읽기 전용 사전 대조는 register/ingest/GET에 명백한 wire 불일치 없음이다. 실제 completion/직렬화 fixture 실행 근거가 아직 없으므로 통합 wire 검증 완료로 취급하지 않는다.
- Step3 scoped formatter 최종 단독 실행 PASS(2s). Step3 완료 기록 뒤 사용자 연속 승인으로 Step4 mat260-completion-publication을 승인했다. 전체 page/code/count/동일 회차 이름 사전 검산은 TX 밖에서 수행하고 별도 proxied finalizer가 V59→run→선택 Job→raw→code→관계 순서로 입력·baseline을 재검산한다. 같은 의미 row 유지, 의미 변경 old close/new insert, 누락만 비활성화, 삭제 이력의 APPLIED ancestry 검증, 결과와 published pointer의 원자 commit을 구현한다. §10의 completion·동시성·공고 스냅샷 호환 검증을 사용한다.
- Step4 첫 compile PASS(34s), 첫 runtime PASS(2m30s), 102 tests / 0 failures / 0 errors / 0 skipped. 완료 DB 12개, 독립 TX 동시성 3개, 실제 FULL 게시와 공고 snapshot 잠금 경쟁을 포함한 reconciliation 19개가 포함된다. source 잠금 대기는 임의 지연으로 추측하지 않고 pg_blocking_pids로 실제 blocker를 확인했다. 관계 쓰기 오류 주입은 old close·new insert·run 결과·published pointer 전체 rollback을 확인했다.
- Step4 준비 결과 보강: 서로 다른 오류가 같은 item 위치를 가리키면 unresolved를 중복 합산하지 않는다. FAILED current는 게시를 막지만 관계 실패를 기본 실패 수로 다시 세지 않는다. 같은 회차의 이름 보완 뒤 다른 관계 오류가 남아도 실제 보완 토큰 수는 보존한다. group 위치를 parsed item에서 completion까지 전달해 첫 실제 page/item/group 근거를 선택한다. 다른 run/DB 이름 보완, 기존 Job 실패 기록 변경, 운영 공고 보정은 없다.
- Step4 scoped ktlintFormat은 긴 테스트 상수 두 곳을 나눈 뒤 재실행 PASS(4s), git diff --check PASS다. 추가한 strict completion body/권한, inactive source·미존재 target, 오류 집계 겹침, 원문 근거 선택 검증을 포함한 최종 runtime 실행 중이다.

### Step4 함수·책임 점검 기록

| 함수 목록 | 판정·소유 근거 |
| --- | --- |
| IndustryMasterSyncCompletionUseCase.complete; CompletionService.complete | PASS: 대기/차단/적용·APPLIED 재요청 우선·revision/baseline 충돌은 input port. 선택→TX 밖 준비→별도 finalizer orchestration과 성공 재요청 분기를 service 주석으로 설명 |
| IndustryMasterSyncPreparationService.prepare/conflict; List.industryManifestDigest | PASS: 공개 prepare 입력 snapshot/반환/실패·NOT_SUPPORTED 경계 문서화. 불변 조건→동일 회차 기본 사전→전체 해석→현재 이력 대조 순서 주석. manifest는 body 복제 없이 고정 선택 hash, conflict는 고정 오류 위임으로 N/A |
| IndustryMasterSyncCompletionFinalizer.finalize/snapshot/conflict/invalid | PASS: 공개 finalize의 선택·멱등·잠금·rollback 계약 KDoc. V59→run→선택 Job→raw 뒤 current 변경이면 역순 새 Job 잠금 없이 거절. 관계·결과·pointer 단일 TX. 고정 오류 위임 두 함수는 N/A |
| IndustryMasterSyncRunPort.pages/saveValidation/selectPublishedJobs 및 RunAdapter 같은 override | PASS: 조회 범위·caller 잠금·nullable·변경 행수와 원자 결과 계약은 port. page ID 순 잠금·APPLIED 조건부 UPDATE·published current 조건은 SQL |
| IndustryMasterSyncPublicationPort.inspect/apply; PublicationAdapter.inspect/apply/invalid | PASS: 전체 관측/삭제 입증/부정 상태와 보존 쓰기는 port. 정렬 source lock·최근 deleted-only 조회·APPLIED predecessor 재귀 조회·bind batch 행수 검사는 adapter. 소유 TX가 없으면 잠금/쓰기 거절 |
| IndustryMasterSyncCompletenessPolicy.evaluate; IndustryInclusionRelationSetPolicy.compare | PASS: 실제 item 위치의 고유 합산·0건 보호·전체 코드 유일성과 pair 의미·변경/누락 분리·삭제 입증은 순수 domain. DB/Clock/HTTP 의존 없음 |
| NaraIndustryInclusionRelationParser.parse/failure; NaraIndustryMasterPayloadParser.parseItems | PASS: 파서 소유 이름 보완 토큰 수/실제 그룹 위치를 결과로 보존. private failure는 이미 보완한 수를 잃지 않는 이유를 문서화. 새로운 관계 문법 없음 |
| IndustryMasterSyncCompletionRequest.fromJson; IndustryMasterSyncRunController.complete | PASS: body key·nonnegative Long/coercion 거절과 HTTP200/공통 DTO 노출을 input adapter가 소유. application 상태와 성공 envelope의 구분 설명 |

Step4 변경 production 타입 전체의 책임·의존 방향·공개/비자명 private 함수 주석을 확인했다. 기존 bid snapshot writer와 MAT-259 additive relation adapter production은 수정하지 않고 실제 공통 source 잠금/기존 FK 보존 검증으로 호환성을 확인했다.
- Step4 최종 runtime PASS(3m31s), 108 tests / 0 failures / 0 errors / 0 skipped. 추가한 완료 body의 strict 정수/unknown/권한, 원문 그룹 보완 수 보존, 중복 기본/관계 위치, inactive source·미존재 target, 실제 최초 page 근거 선택까지 포함했다. 미해결 구현 실패 없이 Step4를 완료했다.
- Step5 전략: 실제 MockMvc+Spring Jackson+CommonResponse+DB 결과를 공통 JSON fixture와 대조하고 exact bytes SHA256/base HEAD/source·diff digest를 제공한다. 처리 변경 번호의 retry/reclaim/stale reclaim을 추가 확인하고 §10 공통 bound/fence/domain Job 회귀를 실행한다. 최종11항목 implementation self-audit는 production diff·함수별 문서·실행 증거로 판정한다. MAT-262의 실제 fixture 소비 실행 전까지 양쪽 wire 연결 PASS는 주장하지 않는다. 제품 정책·외부 상태·다른 저장소 파일 변경은 없다.
- Step5 실제 wire: IndustryMasterSyncWireContractTest.actualHttpSerializationMatchesSharedFixture PASS, BUILD SUCCESSFUL(2m5s). 실제 인증 filter·controller·Spring Jackson/CommonResponse·PostgreSQL·공통 claim/업종 finalizer를 거친 HTTP 응답 19개를 fixture 전체 JSON과 대조했다. 초기 명시 null, PROCESSING/ingest RECEIVED 차이, 과거 PARTIALLY_PROCESSED 보존, APPLIED 집계, 유실 재요청의 expectedRevision=0 성공, I004/I006/I011/C004, 원문/token 비노출을 확인했다.
- 공유 파일: mate-api/src/test/resources/industry-sync/mat262-wire-contract.json (22,904 bytes), SHA256=1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b. 기준 HEAD=e9f2d94918a9c1cbcdba64c89941e5023284463c. 변경 production 78경로 source manifest SHA256=6e235a2f34e5f444dff8d0f2a811a5d3a59f165635da032d65b3d35137378865, production diff SHA256=48d61dee5aed4a7bc9694bb476e4b5c6228bd1e0a217acd47787a8f1e95de89f. 총괄이 같은 파일을 MAT-262에서 소비하도록 이 채팅에 경로/해시/실행 근거를 보고했다. 다른 채팅 전송 도구나 Pipelines 코드/테스트 실행은 하지 않았다.
- 해시 산출 기준: production은 git changed+untracked 중 mate-api/src/main/만 포함한다. source manifest는 path 정렬한 {path,sha256(실제 bytes 또는 삭제 null)} 목록의 compact UTF-8 JSON SHA256이다. diff는 git diff --binary HEAD -- mate-api/src/main/ bytes 뒤에 각 untracked 경로순으로 NUL+UNTRACKED+NUL+path+NUL+file bytes를 붙인 SHA256이다. implementation_plan.md 기록 변경으로 제품 digest가 순환하지 않는다.
- Step5 최종 scoped formatter PASS(5s), 공통 회귀 BUILD SUCCESSFUL(4m59s), 163 tests / 0 failures / 0 errors / 0 skipped. 현재 invocation의 동일 시각 XML 25개를 직접 합산했다. §10 shared contracts 명령에 `--tests '*IndustryMasterSyncRunIntegrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g`를 추가했다. 실제 회차 변경 번호는 RECEIVED→claim→retry wait→reclaim→stale reclaim→terminal→명시 복구에서 1→6→7→10→14→16→17로 증가하며, 오래된 token은 완료하지 못한다. current 집계는 과거 FAILED를 제외한다.
- 실행 로그: /private/tmp/mat260-step5-wire.log, /private/tmp/mat260-step5-format.log, /private/tmp/mat260-step5-shared-regression.log. 실행을 막던 테스트 실패는 모두 원인별 수정·재검증으로 해소했다. 이 개별 실행 수는 서로 겹치므로 누적 고유 테스트 수로 합산하지 않는다.
- 최종 범위 재확인: changed+untracked 109경로 = production 78 + test/fixture 30 + plan 1. §9 밖 제품 경로 없음. 새 DDL은 V127/V128 두 파일이고 CREATE TABLE은 job_links/item_failures/sync_runs 정확히 3개다. V126 이하 migration, generated jOOQ, build 설정, 공고 snapshot production, 기존 공통 Job engine, 기본 checkout, Pipelines 제품을 수정하지 않았다. 최종 production source/diff와 fixture hash는 위 값 그대로다.

### 나머지 함수별 문서 판정

Step2·3·4 표와 아래 표를 합쳐 최종 변경 production 함수 목록을 구성한다. `.agents/rules/10_code_comments.md` 전체 및 comment-function-contract/rule-ownership/flow/audit를 최종 diff에 다시 적용했다. 신규 DTO의 자동 accessor와 함수가 없는 data class/enum/policy 속성은 명시 함수가 아니므로 N/A다. 변경되지 않은 기존 함수의 문서 정리는 이번 slice에 섞지 않는다.

| 함수 목록 | 최종 판정·생략 근거 |
| --- | --- |
| NaraIndustryMasterPayloadParser.parse | PASS: 원문 구조 실패·항목 격리·같은 회차 이름 사전의 입력/반환 의미를 공개 KDoc이 소유한다. 고정 오류만 반환하고 외부 resultMsg를 복사하지 않는다. |
| PayloadParser.parseItems | PASS: 중복 코드 양쪽 거절·DB 길이 격리 이유와 기본 정보/관계 분리 흐름을 함수 및 본문 주석으로 설명한다. |
| PayloadParser.extractItems | PASS: 명시 배열/단일 객체 수락과 missing/null/빈 객체 거절을 private KDoc에 명시한다. |
| PayloadParser.toNaraDateTimeOrNull | PASS: 외부 날짜 형식만 해석하며 누락·미해석 시각을 추정하지 않는 null 계약을 명시한다. |
| PayloadParser.textOrNull | N/A: 문자열 타입이면 원값, 나머지는 null인 작은 private 타입 getter다. 숫자를 이름/코드로 강제 변환하지 않는 동작은 직접 분기로 드러난다. |
| PayloadParser.parseItems의 local fail | N/A: 현재 index와 고정 ITEM 분류를 실패 DTO에 넣는 단일 append이며 별도 정책/외부 호출이 없다. |
| PayloadParser.fieldText/toParsedItem/batchFailure | N/A: 최종 diff에서 구현 의미가 바뀌지 않은 private getter/필드 전달/factory 위임이다. 날짜/기본값/외부 필드 별칭 정책을 추가하지 않았다. |
| NaraIndustryMasterParseResult.batchFailure | PASS: 원문 없는 구조 오류와 관측 itemCount, 개별 위치를 만들지 않는 반환을 공개 KDoc에 명시한다. |
| NaraIndustryInclusionRelationParser.parse/groups/failure | PASS: 공개 방향·소속·같은 회차 이름 보완·실패 반환 계약, private 전체 구문 검산과 보완 수 보존 이유를 각각 문서화한다. |
| RelationParser.parse의 local name | PASS: 바로 위 이유 주석이 빈 이름만 같은 회차 사전으로 보완하고 명시 이름을 덮어쓰지 않는 규칙을 소유한다. |
| NaraIndustryInclusionRelationParseResult.success/failure | PASS: empty의 정상 의미와 오류 시 부분 관계 전체 보류를 공개 factory KDoc에 명시한다. |
| IndustrySourcePayloadIngestRequest.fromJson의 local text; SyncRunRequest.fromJson의 local text/integer/invalid; ReprocessRequest.invalid | N/A: 로컬 타입 getter와 고정 업무 오류 한 줄 위임이다. 엄격한 HTTP 형식과 실패 의미는 바깥 공개 fromJson 계약에 있다. |
| RunPersistenceAdapter.snapshot의 local count | N/A: SQL 집계를 Int로 정확 변환하고 overflow를 기존 invalid에 전달하는 작은 로컬 변환이다. snapshot port의 정확 집계 계약을 별도 정책으로 복제하지 않는다. |
| CompletionFinalizer.snapshot | N/A: port snapshot의 null을 고정 이력 오류로 바꾸고 문서화된 toSyncRunResult에 위임하는 private 한 줄 함수다. |
| IngestionService.publicationStatus; IndustryMasterSyncRunSnapshot.toSyncRunResult | PASS: 검산 뒤 current 변경 시 과거 BLOCKED 및 6개 결과 수치를 재사용하지 않는 관찰 의미를 명시한다. |
| IndustryMasterServiceMapper.toUpsertResult; IndustryMasterWriter.saveSource | PASS: 실제 저장/삭제·최신성 제외 성과와 원래 원문 시각·ID, 관계 미저장 및 주요 실패를 공개 경계 KDoc에 명시한다. |
| V127/V128 SQL guard 함수 | PASS: 새 테이블/주요 컬럼/검사·FK·trigger에 한국어 SQL 주석을 두고 typed current 소속, immutable raw/terminal 결과, APPLIED 선택 원자성과 legacy NULL 의미를 설명한다. |

## 14. 최종 implementation self-audit

이 절은 최초 구현 인계 당시 점검 기록이다. 이후 독립 review가 발견한 F1/F2는 §16에 원문으로 보존하고, 수정 및 재점검의 최신 판정은 §17에 기록한다.

기준은 승인 MAT-260 계약, §9 파일 범위와 최종 production 78경로다. 이 자체 점검은 별도 test/review/inspect를 대체하지 않는다. MAT-262의 동일 fixture 실제 소비 실행 결과를 전달받고 복사본 SHA·실행 로그를 읽기 전용으로 확인했다. 마지막 전달 보완인 fixture 한 경로의 Git 줄바꿈 변환 방지까지 검증했고, 아래 11항목은 모두 PASS다.

| Area | 판정 | 최종 diff·실행 근거 |
| --- | --- | --- |
| Approved contract | PASS | PayloadParser의 item 격리, JobHandler/Finalizer의 정상 기본 저장·실패 위치·실제 성과, ReprocessingService의 불변 원문 새 시도, SyncRunService/PageContract의 FULL 고정 귀속, Preparation/CompletionFinalizer의 전체 검산·이력 보존 반영이 §2~§8 계약에 대응한다. page worker는 관계를 쓰지 않는다. |
| Scope | PASS | 78 production 경로는 §9에 열거한 업종 및 typed linkage/enum/error와 V127/V128에 한정한다. 새 table 3개, 의존성/빌드/전역 설정/생성 코드/기존 migration 변경 0. 추가 전달 설정은 §9의 .gitattributes 한 fixture 경로뿐이다. |
| Responsibilities | PASS | HTTP strict binding·직렬화는 request/controller/response, 호출·시간·TX는 service, 전체 집합/완결성은 domain policy, 불변 요청·hash는 PageContract, 잠금/SQL은 port adapter가 소유한다. 무거운 검산은 별도 NOT_SUPPORTED prepare, 원자 쓰기는 별도 REQUIRES_NEW finalizer다. |
| Dependency direction | PASS | domain 두 정책은 순수 Kotlin이며 DB/HTTP/Clock 의존이 없다. application은 port를 사용하고 persistence가 구현한다. jOOQ 생성 파일을 수정하지 않았다. 최종 공통 실행의 ArchitectureTest 19개 통과. |
| Data and invariants | PASS | V127 current composite FK/typed link/불변 raw·이력과 V128 고정 page membership/APPLIED selection 제약이 service 검증과 일치한다. current-only 집계와 all-history numeric revision을 한 snapshot에서 읽는다. 원래 fetchedAt+payloadId 조건부 쓰기·actual RETURNING 집계·unknown null·같은 요청 멱등을 실제 DB/HTTP에서 확인했다. |
| Failure and lifecycle | PASS | Job token→raw→code 및 completion V59→run→선택 Job→raw→code→관계 순서를 유지한다. 독립 TX 동시 완료/동일 run replay/준비 중 재처리 충돌, 실제 snapshot reader 잠금 경쟁, DB 실패 전체 rollback과 동일 Job retry 검증 통과. SQL/handler의 원문 cause 제거와 AFTER_COMMIT/recovery 경계 검증 통과. |
| External and framework contract | PASS | Backend 실제 Spring security/Jackson/CommonResponse/PostgreSQL HTTP 19개는 공유 fixture 전체와 일치한다. strict 정수·enum·19개 필드의 명시 null·APPLIED replay도 검증했다. MAT-262 actual client focused 23 tests PASS이며 새 검사 3개가 성공13+오류4 응답을 소비했다. 개별 payload GET 2개는 DAG 미사용 API로 N/A다. 복사본22,904 bytes/SHA 동일, 제품 client 수정 없음. 400/401/409 영구 실패 및 접수중/부분처리/APPLIED replay를 실제 client 검산으로 확인했고 운영 E2E로 확대하지 않는다. |
| Function documentation | PASS | §13 Step2/3/4 표와 나머지 함수 표가 최종 명시 변경 함수별 PASS/N/A 근거다. 공개 계약은 소유 port/DTO에, 기술 수단은 adapter/SQL에, 비자명 private 판단은 이유 주석에 있다. 문서화된 application override만 함수별 근거로 중복 KDoc을 생략했다. |
| Maintainability | PASS | 기존 공통 Job engine을 재사용하고 업종 정책·파싱·준비·finalize·SQL을 각 변경 이유에 맞춰 나눴다. completion 상태 DTO는 GET과 공유하며 불필요한 범용 framework/외부 의존성을 도입하지 않았다. 새 SQL 비노출은 업종 전용 derived context 6곳으로 제한했다. |
| Validation integrity | PASS | focused 실행 Step2 139 및 migration5, Step3 58 및 migration3, Step4 108, Step5 wire1/사례19 및 공통163 전부 실패·오류·skip0. 각 실행은 중복되므로 합산하지 않는다. 실제 DB/HTTP/독립 TX를 사용했고 migration을 일반 test PASS로 혼동하지 않았다. 실패 assertion은 실제 SQLSTATE 직접 확인으로 고쳤고 제약·업무 성공 조건을 완화하지 않았다. |
| Residual risk | PASS | Backend/Pipelines 독립 test/review, 총괄 inspect 전체 QC/문서 판정은 후속이다. MAT-262 공식 전체 QC는 아직 진행 중이며 focused23 결과로 전체 성공을 주장하지 않는다. V127 전 old writer 종료가 필요하며 이관 후 구 binary 단순 rollback은 호환되지 않는다. 외부 NARA의 페이지 간 원천 시점 동일성은 보장하지 않고 snapshotDate는 표시 값이다. 운영·배포·DAG·실제 원문 처리는 실행하지 않았다. |

MAT-262 근거는 총괄의 결과 전달 및 `/Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/implementation_plan.md` §14, `tests/fixtures/mat262-wire-contract.json`, `/private/tmp/mat262-wire-focused.log`다. Backend implement 채팅은 Pipelines 테스트를 실행하거나 파일을 수정하지 않았다. 장기 문서 영향 후보는 raw/current Job/복구 이력, FULL 게시와 배포·복구 경계이며 최종 Wiki Update Check는 총괄 inspect 소유다.

### 완료 인계 근거

- 총괄이 지적한 core.autocrlf=true 전달 위험을 §9의 fixture 단일 경로 `-text` 속성으로 보완했다. `git check-attr`은 text=unset/eol=unspecified다. 별도 임시 Git object 디렉터리에서 실제 `cat-file --filters` checkout 변환을 실행한 결과 22,904 bytes 및 SHA256=1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b가 동일했다. 보호 없는 대조 경로는 CRLF로 변환되어 차이가 발생했다. index 입력 필터 hash도 원본 blob hash와 같다. 실제 repository index/object/branch를 쓰지 않았고 임시 object 디렉터리는 검증 후 정리했다.
- 최종 범위는 110경로 = production78 + test/fixture30 + plan1 + fixture 전달 속성1이다. API/제품 source manifest 및 diff hash는 §13의 값 그대로다. JSON 자료의 내용 변경이나 공통 줄바꿈 설정 변경은 없다. 설정만 추가했으므로 이미 통과한 Gradle 전체를 목적 없이 반복하지 않았다.
- 구현 5개 step과 각 focused 검증, 최종11항목 자체 점검을 완료했다. 알려진 미해결 구현 실패 없음. 별도 독립 test/review와 총괄 inspect 전체 QC는 후속이며 해당 결과를 이 구현의 PASS로 대신하지 않는다.
- 총괄은 이 worktree의 uncommitted 최종 diff와 승인 MAT-260 계획, 공유 fixture/hash를 다음 workflow의 근거로 사용할 수 있다. commit/push/PR/Linear 변경과 운영 작업은 이 구현 채팅에서 실행하지 않았다.

## 15. 독립 test workflow — 2026-10-07

독립 test 채팅은 같은 checkout/branch와 HEAD e9f2d94918a9c1cbcdba64c89941e5023284463c에서 launcher→refresh-rules→check를 수행했다. 실제 MAT-260 Linear 계약, 승인 plan, 실제 제품·테스트 diff를 읽고 구현 자체 PASS와 별도로 판단했다. 사용자 연속 test 진행 승인을 근거로 `mat260-independent-risk-matrix`를 승인 기록했으며 편집마다 guard를 통과했다. 필수 unit-testing-test-generate, spring-test-implementer, qa-test-reviewer와 실패 분류용 diagnose/error-recovery를 적용했다. 제품·다른 저장소·branch·commit·push·PR·Linear·다른 채팅은 변경하지 않았다.

### 독립 위험 matrix 결과

| Label / 위험 | 판정 | 독립 실행 근거 |
| --- | --- | --- |
| M1 / 이관·과거 이력 | PASS | 실제 migrationTest에서 V126→V127/V128의 원문·원래 시각·상태·미상 성과, 기존 Job/관계/marker/공고 snapshot FK 보존, 정확한 신규 3테이블, V59 UPDATE/DELETE SQLSTATE 55000 확인. 불일치·전역 key충돌 거절 및 V59 과거 회귀 포함 |
| M2 / 항목 격리·원자성·최신성 | PASS | 혼합 항목·관계 보류·0-success PARTIAL·DB rollback·원래 fetchedAt/최신 마스터 보호. SQL 실패 후 같은 Job의 실제 due-time claim→handler→finalizer 재시도까지 보강, 시도2/연결1/실패1/원문 불변과 로그 비노출 확인 |
| M3 / 명시 복구·legacy | PASS | 동일 key/충돌/동시 다른 key 단일 후속 시도, 과거 실패 보존. 추가 runtime 사례는 이관 형태 LEGACY RECEIVED를 공통 recovery가 선택한 뒤 unsupported legacy parser로 FAILED가 되며 성과 null·기본/관계 변경0을 확인. 안전한 원문만 새 v2 Job으로 성공하고 old Job 전체 row·원문·fetchedAt을 보존. 과거 empty-set marker가 있으면 I013 유지 |
| M4 / FULL 검산·차이 반영 | PASS | exact page/header/query/count/코드 유일·0건 보호·같은 run 이름 보완·과거 PARTIAL 보존, current-only 집계와 revision/baseline fence, 유지/추가/변경/누락 비활성화·불명확 deleted-only 복원 거절·APPLIED 유실 replay |
| M5 / 실제 TX 경쟁 | PASS | 기존 두 completion/동일 run 중복 및 공고 snapshot writer 경합 통과. 추가 독립 TX에서 재처리 successor를 commit 전 보류하고 publication의 실제 pg_blocking_pids 대기를 확인한 뒤 commit→I011·관계0·게시 pointer0 확인 |
| M6 / 공통 Job 회귀 | PASS | 실제 7종 registry, 기존 claim/recovery/fence/domain Job 회귀. V127 이후 기존6종 모두 정상 partial 허용, PURCHASE_ITEM만 success0 partial 허용, 나머지5종은 정확한 partial-count 제약으로 거절 |
| M7 / HTTP·공유 fixture | PASS | 실제 인증/Jackson/CommonResponse/DB를 거친 wire test1개 안의19사례, 명시 null·상태 문자열·최종6counts·안전 오류/원문 비노출. 별도 route 인증/엄격 값 검증 통과. 양쪽 fixture22,904 bytes 및 SHA 일치, 실제 Git core.autocrlf=true checkout에서도 정확한 경로만 bytes 보존 |

legacy runtime fixture는 trigger를 끄지 않고 V127 결과와 같은 저장 형태를 구성한 것이다. 실제 이관을 수행했다는 근거는 별도 migrationTest다. 원천 API가 원자 snapshot을 제공한다는 주장, 운영 처리 성공 및 Pipelines 전체 QC 완료 주장은 하지 않는다.

### 추가·보강한 테스트와 독립 발견

테스트 경로 5개만 변경했다. 신규 실행 사례는 10개(새 method5개 중 1개는6종 parameterized)이며, 기존 검증5사례를 보강/복구했다. 통과 수를 늘리기 위한 기존 테스트 복사나 skip/coverage 완화는 없다.

- `IndustrySourcePayloadLegacyRecoveryIntegrationTest` 신규2개: 공통 recovery의 legacy 거절→명시 v2 복구 및 과거 marker 보존/거절. 시스템 본체는 실제 Spring/DB이고 dispatcher만 실행 제출 경계에서 대체한다.
- `IndustrySourcePayloadCommonJobMigrationTest` 신규7사례: 기존6종 partial 제약과 V126→V128 기존 관계·Job·원문·공고 FK·V59 보존. 제약 거절 전에 유효 positive insert를 검증하며 negative는 SQLSTATE 및 정확한 제약 이름을 확인한다.
- `IndustryMasterSyncConcurrencyTest` 신규1개: 실제 독립 재처리 TX와 publication의 잠금 경쟁. 임의 sleep 없이 latch/DB blocking 증거와 제한 시간, finally release를 사용한다.
- `IndustrySourcePayloadJobFinalizerIntegrationTest` 기존1개 강화: SQL 실패 rollback 이후 같은 Job의 실제 재시도 완료까지 검증한다. `SYNTHETIC_PRIVATE_DB_CAUSE`/`SYNTHETIC_PRIVATE_RAW` 표식과 captured-output 검증을 없애거나 약하게 바꾸지 않았다.
- `BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest` 기존4사례 수정: 예전 동기 ingest만 호출하던 fixture 때문에 실제 첫 실행에서 관계0/조회0건으로 실패했다. 현재 계약의 FULL 등록→접수→공통 Job→completion을 실제 수행하고 완료 전 관계0도 확인한다. 기존 A→B 방향 및 MISSING/INACTIVE/DELETED snapshot assertion은 그대로 유지한다. 클래스 전용 격리 DB의 완료 이력만 다음 사례 전 초기화한다.

qa-test-reviewer 점검 결과: 실제 상태/성과/고유 수/이력 전체 값/FK/오류 코드/잠금 결과를 검사한다. 이관 shape와 실제 migration을 구분하고, 전역 설정이나 제품 행동을 기대값에 맞춰 변경하지 않았다. 발견된 제품 결함은 없고, 기존 테스트 준비 오류4개 및 신규 fixture 준비 오류1개는 수정·재검증했다.

### 실제 실행과 정확한 수

각 invocation 시작 이후 생성된 XML만 선택해 파일 mtime/suite timestamp/SHA와 결과를 보존했다. 아래 실행은 서로 겹치므로 고유 테스트 수로 합산하지 않는다. ArchitectureTest가 실제 선택 실행에 포함된 경우 XML의19개도 해당 invocation 수에 포함한다.

| 실행 디렉터리 | 실제 task / XML | tests / failures / errors / skipped | 결과 |
| --- | --- | --- | --- |
| migration-baseline | wrapper 캐시 권한 실패, XML0 | 0 / 0 / 0 / 0 | 환경 실패, 테스트 미시작 |
| migration-run | migrationTest / 6 XML | 25 / 0 / 0 / 0 | PASS |
| runtime-baseline | test / 74 XML | 518 / 4 / 0 / 0 | 위 예전 동기 ingest fixture4개 실패, 나머지514개 PASS |
| runtime-strengthened | test / 5 XML | 43 / 0 / 0 / 0 | 수정4사례 및 신규 runtime/SQL retry/실제 경합 PASS |
| migration-strengthened | migrationTest / 3 XML | 20 / 1 / 0 / 0 | 신규 BASE_AMOUNT fixture가 기존 V73 필수 business_type 누락 |
| migration-final | migrationTest / 3 XML | 20 / 0 / 0 / 0 | V73에 맞춘 fixture 수정 뒤 PASS |
| lint-final | ktlintTestSourceSetCheck | 테스트 실행 아님 | 변경 테스트5파일 PASS |
| final-test-compile | compileTestKotlin + verifyTestInfrastructureConventions | 테스트 실행 아님 | 최종 apply_patch 이후 컴파일·공유 PostgreSQL 규약 PASS |

공통 실행 위치는 위 checkout root이고 모든 Gradle 진입점은 `.agents/bin/gradle-safe`다. 첫 환경 실패는 로컬 Gradle cache 접근 권한을 확보해 같은 wrapper로 재실행했다. 잠금 owner/다른 process/container 종료나 lock 우회는 없었다. 9분22초 runtime 실행 중 읽기 전용 worker stack을 확인했으며 실행은 정상 종료했다.

정확한 명령:

```text
.agents/bin/gradle-safe migrationTest --tests '*IndustrySourcePayloadCommonJobMigrationTest' --tests '*IndustryMasterSyncRunMigrationTest' --tests '*IndustryInclusionSyncVersionMigrationTest' --tests '*NaraSourcePayloadProcessingJobMigrationTest' --tests '*BidNoticeSourcePayloadCommonJobExpandMigrationTest' --tests '*BidNoticeLicenseLimitSourcePayloadCommonJobExpandMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe test --tests '*Industry*Test' --tests '*NaraSourcePayloadJob*Test' --tests '*NaraSourcePayloadProcessingJobPersistenceAdapterTest' --tests '*NaraRangeBoundJob*Test' --tests '*NaraRangeWriteFence*Test' --tests '*BidNotice*SourcePayloadJob*Test' --tests '*BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest' --tests '*BidNoticeQueryPersistenceAdapterTest' -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe test --tests '*IndustrySourcePayloadLegacyRecoveryIntegrationTest' --tests '*IndustrySourcePayloadJobFinalizerIntegrationTest' --tests '*IndustryMasterSyncConcurrencyTest' --tests '*BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest' -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe migrationTest --tests '*IndustrySourcePayloadCommonJobMigrationTest' --tests '*IndustryMasterSyncRunMigrationTest' --tests '*IndustryInclusionSyncVersionMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
.agents/bin/gradle-safe ktlintTestSourceSetCheck -I /private/tmp/mat260-independent-test/lint-check.gradle
.agents/bin/gradle-safe compileTestKotlin verifyTestInfrastructureConventions -Pkotlin.daemon.jvmargs=-Xmx4g
```

실행별 `gradle.log`, 정확한 command/start/end/선택 XML 정보의 `manifest.json`, 원본 XML 복사본은 `/private/tmp/mat260-independent-test/<실행 디렉터리>/`에 있다. 독립 matrix/실패 분류 요약은 `/private/tmp/mat260-independent-test/report.md`다. 형식 제안용 임시 도구의 dependency 로딩 실패3회는 테스트 실행이 아니며 통과 수에 넣지 않았다. 그 도구는 중단하고 기존 formatter의 임시 복사본 출력만 읽어 `apply_patch`로 테스트 파일에 반영했으며, 최종 원본 대상 ktlint check가 통과했다. 형식 정리 뒤 업무 기대값·테스트 시나리오는 바뀌지 않았다.

### 인계와 잔여 범위

- 최종 제품78경로 source manifest SHA256은 `6e235a2f34e5f444dff8d0f2a811a5d3a59f165635da032d65b3d35137378865`로 구현 인계본과 같다. 제품 파일 변경0. 독립 테스트 신규 파일1개로 총 변경 경로는111개다.
- fixture는 Backend/Pipelines 양쪽 `1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b`다. `text=unset/eol=unspecified`가 정확한 Backend fixture 경로에만 적용되며, 임시 Git object의 실제 checkout 필터에서 대상 bytes는 보존되고 비교 경로만 CRLF로 변했다. 저장소 index/object/config는 바꾸지 않았다.
- Backend의 실제19사례와 MAT-262의 소비17사례(성공13/오류4), payload GET2개 N/A를 구분한다. Pipelines test 실행/제품 편집은 하지 않았다. 읽기 전용으로 해당 plan/fixture 근거를 확인했다.
- 독립 test matrix의 미해결 FAIL은 없다. 다음은 별도 review와 총괄 inspect다. inspect 전체 QC 명령은 `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`이며 이 test 채팅에서 전체 QC 완료로 대신하지 않는다.
- 최종 `git diff --check`와 workflow check PASS. 테스트 파일 최종 형식 정리 후 compileTestKotlin/verifyTestInfrastructureConventions도 PASS이며 테스트 실행 수에는 포함하지 않았다.
- 실제 운영 이관 창·원문 복구·공고 보정·배포/DAG 재개, 구 binary rollback 호환성 및 원천 페이지 간 snapshot 한계는 기존 승인 경계를 유지한다. 새로운 운영 정책을 정하지 않았다.

## 16. 독립 review 결과 — 수정 필요

2026-10-07 KST. 별도 review 채팅에서 실제 Linear 계약·승인 plan·production 78경로·관련 공통 코드·독립 test XML을 확인하고 필수 6 Skill 관점으로 검토했다. 구현 self-audit와 독립 test PASS를 리뷰 결론으로 재사용하지 않았다. P0/P1 발견 없음, **P2 1건과 P3 1건 OPEN**이다. 이 상태는 clean review PASS가 아니다.

| Finding | 근거·영향 | 처리 상태 |
| --- | --- | --- |
| F1 P2: JobHandler의 업무 예외 상세 비노출 누락 | `IndustrySourcePayloadJobHandler.kt:54–55`가 `MateException`을 그대로 전달한다. ETC 분류가 삭제된 상태의 실제 DB 처리에서 `IndustryMasterPersistenceAdapter.requiredCategoryId`가 원문 업종 코드를 담은 I003을 던져 common worker 로그와 Job `error_message`에 복제한다. 기본 저장 rollback과 RETRY_WAIT는 유지된다. HTTP 원문 유출로 확대 해석하지 않는다. | OPEN. 총괄이 구현 단계로 반환하여 오류 분류/guard 의미는 보존하고 상세 message/cause를 안전하게 변환한 뒤 실제 업무 예외 경로를 검증해야 함 |
| F2 P3: 정상화 command의 오래된 책임 설명 | `IndustryMasterSourcePayloadNormalizationCommand.kt:5–6`은 기본 정보와 허용 관계를 함께 확정한다고 설명하나, 현재 normalize는 기본 정보만 저장하고 FULL completion이 관계를 게시한다. 현재 책임 설명 규칙과 불일치한다. | OPEN. 구현 단계에서 설명 정정 후 코드 대조 |

- F1은 임시 Java 진단으로 기존 Spring/Testcontainers 실제 ingestion→common Job→finalizer를 실행해 재현했다. `.agents/bin/gradle-safe mat260ReviewProbe -I /private/tmp/mat260-independent-review/probe.gradle -Pkotlin.daemon.jvmargs=-Xmx4g` 결과 1 test / 1 failure / 0 errors / 0 skipped. 첫 cache 권한 실패는 테스트 0건이다. 저장 필드 비노출 assertion이 실패했고 XML stdout에서도 동일 합성 원문 표식이 확인됐다. 앞 assertion 실패로 뒤 로그 assertion은 실행되지 않았음을 구분한다.
- 기존 SQL 실패 sanitization·rollback·동일 Job retry 검증은 유효하지만 `MateException` 우회 경로를 다루지 않았다. 업무 예외 보강을 기존 테스트 기대값 완화로 대신하지 않는다. 제품/저장소 테스트 수정0이며 진단 소스/산출물은 `/private/tmp/mat260-independent-review/`에만 만들었다.
- 독립 test의 manifest와 복사 XML SHA/count를 직접 대조했다. migration 25/0, runtime 최초 518/4, 보강 43/0, migration 보강 20/1→최종20/0, 마지막 lint/compile PASS를 구분했다. 선택이 겹치므로 합산하지 않으며 전체 518의 최종 재실행을 주장하지 않는다. snapshot 방향/soft-delete 기대값 보존, 실제 FULL 게시 fixture 및 DB 잠금·retry 강화도 diff로 확인했다.
- production source SHA256 `6e235a2f34e5f444dff8d0f2a811a5d3a59f165635da032d65b3d35137378865`, diff SHA256 `48d61dee5aed4a7bc9694bb476e4b5c6228bd1e0a217acd47787a8f1e95de89f`를 실제 bytes로 다시 계산해 인계본과 동일함을 확인했다. 총111경로=production78+test/fixture31+plan1+attributes1이다.
- 공유 fixture 양쪽 실제22,904 bytes/SHA256 `1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b` 일치. Backend 실제19사례, Pipeline 소비17(성공13/오류4), payload GET2 N/A를 구분한다. Pipeline client/test/log는 읽기만 했고 해당 저장소 테스트를 실행하지 않았다. 운영 E2E 증거가 아니다.
- 전체 finding·책임군/함수 인벤토리·6 Skill 판정·계약/risk matrix·검증 한계는 `/private/tmp/mat260-independent-review/report.md`, 실제 해시/재현 XML 요약은 같은 디렉터리 `evidence.json`에 남겼다. F1/F2 반영/거절 근거는 총괄 PR decision document 소유다. 별도 전체 inspect QC, Wiki 최종 판정, commit/push/PR/Linear/다른 채팅 메시지/운영·배포는 수행하지 않았다.

## 17. 독립 review F1/F2 구현 수정

총괄의 수정 인계와 기존 사용자 연속 진행 승인을 근거로 같은 checkout/branch에서 implement→refresh-rules/check→strategy MAT-260-industry-processing-recovery→step mat260-review-fixes→guard를 기록했다. §15 독립 테스트 5파일과 §16 리뷰 기록은 보존한다. 아래 수정은 재설계나 운영 정책 확대가 아니다.

| Finding | 반영 결정과 정확한 범위 |
| --- | --- |
| F1 P2 | 반영. `application/service/industry/sourcepayload/job/IndustrySourcePayloadJobHandler.kt`의 안전 오류 경계에서 MateException errorCode와 retryAfterSeconds를 유지한 새 예외로 변환하고 자유문 상세/cause/suppressed를 제거한다. 기존 NRC 처리권 거절·무결성 분류와 기술 재시도/영구 실패 분기는 유지한다. 공통 worker/전역 로그/다른6종/persistence는 수정하지 않는다. |
| F1 영구 회귀 | `application/service/industry/sourcepayload/IndustrySourcePayloadJobFinalizerIntegrationTest.kt`에 실제 ETC 부재의 I003 경로를 추가한다. 저장 error_message와 captured logs의 비노출은 assertAll로 각각 실행하며, DB rollback·같은 Job due-time 재시도·원문 보존을 확인한다. 독립 테스트가 강화한 기존 SQL 실패 메서드는 그대로 보존한다. |
| F1 분류 보존 | 신규 `application/service/industry/sourcepayload/IndustrySourcePayloadJobHandlerTest.kt`는 실제 handler 경계에서 NRC 세 거절 코드와 I003, retryAfterSeconds를 보존하고 상세/cause/suppressed가 넘어가지 않음을 확인한다. 새 제품 기능이나 mock만의 대체 검증이 아니라 실제 DB 회귀를 보완하는 안전 경계 검사다. |
| F2 P3 | 반영. `application/port/input/industry/command/IndustryMasterSourcePayloadNormalizationCommand.kt`의 상단 KDoc만 기본 정보 저장 입력과 FULL 완료 관계 게시의 책임에 맞춘다. 사용 값이나 서비스 계약을 제거·변경하지 않는다. |

위 production 경로는 M, test 경로는 T(§9) 기준이며 계획 파일도 기록을 위해 수정한다. 추가 test 한 경로를 이번 step에 명시한다. 먼저 새 실제 업무 예외 검증이 현 코드에서 실패함을 확인하고, 최소 제품 수정 뒤 해당 클래스와 handler, common coordinator/failure/write fence, 실제 shared wire를 focused 실행한다. 최종 production hash를 갱신하고 wire fixture SHA는 별도로 대조한다. full QC 및 독립 finding 재판정은 총괄과 원래 test/review 채팅이 소유한다.

### 재현과 최소 수정 근거

- 근본 원인: 업종 handler의 MateException 통과 분기가 원문 포함 detail을 common worker의 로그와 Job error_message에 전달했다. 대안 가설인 SQL cause logging은 이미 별도 scoped context가 차단했고, 이번 실제 I003은 DB 무결성 예외가 아니라 requiredCategoryId의 업무 예외임을 코드·진단으로 구분했다.
- 영구 회귀 RED: `test --tests '*IndustrySourcePayloadJobFinalizerIntegrationTest.businessFailure_rollsBackWithoutDisclosingDetailsAndRetriesSameJob' -Pkotlin.daemon.jvmargs=-Xmx4g`를 같은 wrapper로 실행. BUILD FAILED(1m11s), 실제 DB 사례1/실패1 및 함께 실행된 architecture19 PASS(총20/실패1/오류0/skip0). assertAll의 두 실패가 각각 `[Job error_message]`, `[captured worker logs]`로 보고돼 뒤 검사가 미실행된 원 리뷰 진단의 한계도 제거했다. XML 시각2026-10-07T08:59:45.374Z, SHA256=d306e77cd8c0030d018575d4208b25533a94d799b3805d088085789e266dfa65. 로그는 `/private/tmp/mat260-review-fix-red.log`다.
- 수정은 MateException의 code 및 optional retryAfterSeconds로 새 예외를 만드는 것뿐이다. 자유문 상세/cause/suppressed는 전달하지 않는다. 다른 catch 분기 및 공통 coordinator/guard/failure service는 수정하지 않았다. 정상화 command는 기본 저장·FULL 관계 게시 설명만 고쳤다.
- `/private/tmp/mat260-review-fix-format.gradle`이 이번 Kotlin4파일만 선택한 `ktlintFormat`은 PASS(27s). production manifest를 리뷰 보존본과 비교해 변경 파일이 handler와 command 두 개뿐임을 확인했다. 기존 SQL rollback/동일 Job 재시도 메서드는 수정 전 본문 전체와 동일하고 §15·§16도 보존했다.
- GREEN: `.agents/bin/gradle-safe test --tests '*IndustrySourcePayloadJobFinalizerIntegrationTest' --tests '*IndustrySourcePayloadJobHandlerTest' -Pkotlin.daemon.jvmargs=-Xmx4g`는 BUILD SUCCESSFUL(1m20s), 27 tests / 0 failures / 0 errors / 0 skipped. finalizer 실제 DB6 + handler2 + architecture19다. 업무 예외의 오류 필드·로그 검사 각각 PASS, 원자 rollback·dueAt claim 뒤 동일 Job/attempt2/PARTIAL/원문 불변 및 기존 SQL 실패 경로 PASS. 로그 `/private/tmp/mat260-review-fix-green.log`, XML별 시각/해시/실행 method는 `/private/tmp/mat260-review-fix-green-evidence.json`에 보존했다.
- 원본 오류와 동일 errorCode, null/명시 retryAfterSeconds, cause=null/suppressed empty를 실제 handler에서 검증했다. 단위 테스트로 실제 DB 노출 검증을 대체하지 않았다.
- 후속 focused 회귀는 BUILD SUCCESSFUL(1m56s), 74 tests / 0 failures / 0 errors / 0 skipped. coordinator9/failure7, 실제 bound/fence와 policy36, legacy recovery2, wire1(실제19사례), architecture19다. NRC 세 거절 코드의 무기록 및 실제 token/fence 거절, 동일 Job retry/영구 실패 분류와 새로운 제품 bytes의 실제 HTTP 응답을 확인했다. fixture 내용은 바꾸지 않았다. 로그 `/private/tmp/mat260-review-fix-regression.log`, XML별 시각/해시는 `/private/tmp/mat260-review-fix-regression-evidence.json`이다. 27/74 실행은 architecture 등이 겹치므로 고유 수로 합산하지 않는다.

```text
.agents/bin/gradle-safe test --tests '*IndustryMasterSyncWireContractTest' --tests '*IndustrySourcePayloadLegacyRecoveryIntegrationTest' --tests '*NaraSourcePayloadJobCoordinatorTest' --tests '*NaraSourcePayloadJobFailureServiceTest' --tests '*NaraRangeWriteFence*Test' --tests '*NaraRangeBoundJob*Test' -Pkotlin.daemon.jvmargs=-Xmx4g
```

### 최종 제품 식별 근거

- HEAD/base: `e9f2d94918a9c1cbcdba64c89941e5023284463c`, branch: `codex/MAT-260-industry-processing-recovery` 유지.
- production78경로 source manifest SHA256: `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`.
- production diff SHA256: `c5214d086d68382e0249cdfb7ec64edb7a7dc84bf5f1bc25e7b84364d45059b2`.
- 공유 fixture: 원래22,904 bytes, SHA256 `1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b` 유지. 신규 제품 hash를 이전 실행 hash로 가장하지 않으며 새 실제 wire 실행 결과를 연결한다.
- 산출 방법은 §13과 동일하다. 리뷰 때 저장된 production-manifest.json과 실제 bytes를 비교한 차이는 `IndustrySourcePayloadJobHandler.kt`, `IndustryMasterSourcePayloadNormalizationCommand.kt` 두 개뿐이다. 총 변경112경로=production78+test/fixture32+plan1+attributes1이며 신규 경로는 handler test 하나다.

### 수정 후 implementation self-audit

최종 diff를 승인 계약에 다시 대조했으며 제품 차이는 위 두 파일로 한정된다. 변경되지 않은 계약은 §13~§16의 실제 근거를 유지하고, F1/F2 관련 자체 PASS를 아래 재현·수정·재실행 근거로 교체한다. 이 표는 독립 리뷰 finding의 재판정을 대신하지 않는다.

| Area | 판정 | 실제 근거 |
| --- | --- | --- |
| Approved contract | PASS | F1의 승인된 원문 비노출을 실제 I003 저장/로그 각각 검사하여 실패→성공 확인. 같은 Job RETRY_WAIT→attempt2/PARTIAL과 원문 보존 유지. F2는 기본 정보 저장과 FULL 관계 게시 계약에 맞게 정정. 나머지 제품 bytes 불변. |
| Scope | PASS | 제품 handler/command2, 기존 finalizer test1, 새 handler test1, 계획만 추가 수정. 공통6종/전역logging/schema/API/build/generated code/다른 repo 변경0. §15·§16 및 기존 SQL test 본문 보존 확인. |
| Responsibilities | PASS | 안전한 예외 전달은 업종 handler 경계에 유지한다. persistence의 분류 유효성 판단과 공통 worker의 retry/fence 분류를 옮기거나 중복 구현하지 않았다. |
| Dependency direction | PASS | 기존 MateException만 재생성하며 새 의존성이나 계층 참조 없음. 두 실제 실행의 architecture19 각각 PASS. |
| Data and invariants | PASS | errorCode 동일, retryAfterSeconds null/30초 보존, 상세/cause/suppressed 제거를 handler 검증. DB에서 기본 업종/실패 행 rollback·성과 unknown·같은 Job/한 link/불변 원문과 원래 fetchedAt 확인. |
| Failure and lifecycle | PASS | 실제 업무 예외와 기존 SQL 예외 모두 RETRY_WAIT 후 due-time claim 재시도 성공. 공통 coordinator의 NRC 무기록, 실제 bound/fence/token 및 legacy 영구 실패 회귀 PASS. finalizer TX/guard나 자원 수명은 변경하지 않음. |
| External and framework contract | PASS | 새 source hash에서 실제 wire1/응답19 재실행 PASS, shared fixture22,904 bytes/SHA 동일. HTTP/Jackson/null/count/enum 계약 변경 없음. Python의 같은 bytes 소비17 근거는 유지하며 이번 채팅에서 Pipelines 테스트를 재실행했다고 주장하지 않음. |
| Function documentation | PASS | 유일한 의미 변경 production 함수 `IndustrySourcePayloadJobHandler.safely`: 한국어 KDoc과 이유 주석이 code/retry 보존 및 상세/cause 제거의 경계 책임을 설명함. `prepare/finalize/invalid`는 동작 변경 없어 기존 함수별 판정 유지. command는 명시 함수가 없는 data class(N/A)지만 DTO 책임 KDoc을 F2대로 코드와 대조해 정정. comment-function-contract/rule-ownership/flow/audit 충족. |
| Maintainability | PASS | 기존 catch 한 분기만 교체하고 새 범용 sanitizer/공통 framework를 만들지 않음. 생산 코드의 정책 중복 없음. 새 plain JUnit은 실제 handler 경계만, 실제 DB test는 실제 업무 예외와 영속 결과를 확인함. |
| Validation integrity | PASS | 영구 회귀의 원문 두 경로가 현 코드에서 각각 실패한 뒤 최소 수정으로 성공. 기존 SQL rollback/retry 메서드는 완전 동일. RED20/1, GREEN27/0, 후속74/0, scoped formatter PASS를 구분해 기록했고 skip/기대값 완화 없음. |
| Residual risk | PASS | 구현 소유 F1/F2 수정은 완료했으나 독립 test/review 재검증과 root inspect 전체 QC는 후속. 기존 migration/배포/구 binary rollback·원천 snapshot 한계는 그대로다. 운영 DB/DAG/실제 원문·다른 chat·commit/push/PR/Linear 변경 없음. |

F1/P2 및 F2/P3은 구현에서 반영했고 이 step의 미해결 FAIL은 없다. 원 review의 OPEN 기록을 임의로 clean review로 고치지 않았으며 총괄이 원래 독립 test/review 채팅으로 연결한다. 새 생산 코드 해시와 동일 fixture를 위에 제공하므로 그 정확한 결과로 후속 검증할 수 있다. 전체 inspect QC를 이 focused PASS로 대체하지 않는다.

## 18. F1/F2 독립 test 재검증 — 2026-10-07

같은 test 채팅이 launcher→refresh-rules→check를 다시 수행하고 MAT-260 Linear(In Progress), 실제 §16 재현 자료·§17 수정·현재 코드와 테스트를 직접 대조했다. 기존 연속 승인으로 `mat260-f1-independent-retest` matrix를 기록했다. 구현자의27/74 PASS는 이번 독립 실행 결과에 포함하지 않는다. 제품·테스트를 추가 편집하지 않았으며 이 절과 로컬 보고서만 기록했다.

### 실제 수정 및 검증 강도 대조

- 리뷰 보존 `production-manifest.json`의78개 경로와 현재 bytes를 비교했다. 변경은 `IndustrySourcePayloadJobHandler.kt`와 `IndustryMasterSourcePayloadNormalizationCommand.kt` 두 파일뿐이며 나머지76개는 동일하다. source SHA256 `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`, diff SHA256 `c5214d086d68382e0249cdfb7ec64edb7a7dc84bf5f1bc25e7b84364d45059b2`를 독립 재계산했다.
- §16의 원 리뷰 probe XML을 직접 읽어 실제1 test/1 failure, 저장 error_message assertion 실패와 stdout 합성 원문 표식을 확인했다. 그 당시 로그 assertion은 앞 실패로 실행되지 않았다는 한계를 유지한다. 새 영구 회귀는 실제 ETC 부재의 I003을 유발하고 assertAll로 저장 오류와 captured logs 검사를 각각 실행한다. 구현 RED 로그의20/1도 실제 파일에서 확인했으나 현재 독립 결과로 재사용하지 않는다.
- §15에서 보강한 SQL rollback/retry method는 보존된 테스트 복사본과 본문 전체가 동일하다(SHA256 `c4c09f8c2619e909d7b4be432c2fbca9e50b19ddc1f9c027c924cab0f97c366d`). 원문 표식이나 비노출 assertion 삭제/완화는 없다.
- Handler는 기존 ErrorCode 객체와 optional retryAfterSeconds만으로 새 MateException을 만들며 원본 detail/cause/suppressed를 연결하지 않는다. 공통 coordinator는 동일 NRC 세 코드로 무기록 거절을 유지한다. 실제 DB test가 finalize의 I003 경로를, 실제 handler unit test가 prepare 예외 경계의 코드4종·nullable/명시 대기시간을 검증하므로 mock 검증만으로 DB 경계를 대체하지 않는다.
- F2 KDoc은 원래 수집 시각에 연결된 기본 정보 저장 입력으로 정정됐고, 실제 normalize의 `saveSource` 위임 및 FULL 완료 게시 책임과 일치한다.

### 독립 matrix와 실행 결과

| 위험 | 독립 판정 | 실행 근거 |
| --- | --- | --- |
| F1-A / 업무 예외 상세 비노출·분류 보존 | PASS | 실제 handler2 tests: NRC WRITE_FENCED/INVALID_HISTORY/INVALID_WRITE_TRANSACTION 및 I003의 동일 코드, 상세 없는 고정 message, cause/suppressed 제거, null/30초 retry 정보 보존. coordinator9/failure7에서 무기록 거절 및 재시도 분류 확인 |
| F1-B / 실제 업무 실패 저장·로그 | PASS | 실제 PostgreSQL finalizer6 tests에 포함된 ETC 부재 I003 사례의 Job error_message 및 captured logs 각각 비노출. 원문 code/name 표식과 상세 필드명 검사 유지 |
| F1-C / 원자성·동일 Job 재시도 | PASS | 같은 실제 DB 사례에서 basics/failures/results rollback, RETRY_WAIT, due-time claim 후 동일 Job/attempt2/연결1/PARTIAL, raw/fetchedAt/requestKey 불변 및 live 관계0 |
| F1-D / 기존 SQL·guard·legacy | PASS | 기존 SQL 실패→rollback→같은 Job retry와 captured-output 비노출 유지. 실제 WriteFence13 및 legacy recovery2에서 token/처리권/legacy 영구 실패·명시 복구 의미 확인 |
| F1-E / HTTP | PASS | 새 제품 bytes에서 실제 인증/Jackson/CommonResponse/PostgreSQL wire test1개 안의19사례 재실행. fixture 내용 변경0 |
| F2 / 책임 설명 | PASS(정적 대조) | command KDoc과 실제 normalization 및 FULL completion 코드 일치. 기능 변경 없음 |

정확한 독립 실행은 아래 한 invocation이며 **8 XML / 59 tests / 0 failures / 0 errors / 0 skipped, BUILD SUCCESSFUL(1m45s)**다. 구성은 handler2 + finalizer6 + legacy2 + coordinator9 + failure7 + 실제 write-fence13 + wire1 + architecture19다. wire의19 HTTP 사례와 guard 코드 반복 검사를 별도 test 수로 부풀리지 않는다.

```text
.agents/bin/gradle-safe test --tests '*IndustrySourcePayloadJobHandlerTest' --tests '*IndustrySourcePayloadJobFinalizerIntegrationTest' --tests '*IndustrySourcePayloadLegacyRecoveryIntegrationTest' --tests '*NaraSourcePayloadJobCoordinatorTest' --tests '*NaraSourcePayloadJobFailureServiceTest' --tests '*NaraRangeWriteFenceIntegrationTest' --tests '*IndustryMasterSyncWireContractTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

- 실행 UTC 시작 `2026-10-07T09:12:47.683593+00:00`, 종료 `2026-10-07T09:14:33.070654+00:00`(KST18:12:47–18:14:33). 시작 후 생성된 XML8개만 집계했다. 각 복사 XML의 SHA256을 manifest와 다시 대조했다.
- 로그: `/private/tmp/mat260-independent-test/f1-independent-focused/gradle.log`. 정확한 command/time/count/XML mtime·timestamp·SHA: 같은 디렉터리 `manifest.json`. 원본 XML8개 복사도 같은 디렉터리에 보존했다. 독립 matrix/판정 요약은 `/private/tmp/mat260-independent-test/f1-retest-report.md`다.
- 최종 finalizer XML stdout/stderr에서도 `RAW_CODE_SENTINEL`, `SYNTHETIC_PRIVATE_BUSINESS_NAME`, `SYNTHETIC_PRIVATE_DB_CAUSE`, `SYNTHETIC_PRIVATE_RAW`가 모두 없음을 별도로 확인했다. 저장 필드 검사는 실제 DB assertion의 PASS로 확인한다.
- 공유 fixture는22,904 bytes/SHA256 `1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b` 그대로다. 기존 이관·FULL 관계 반영 잠금 증거는 해당 제품 bytes가 불변인 근거로 유지하며, 이전518개를 재실행했다고 주장하지 않는다.

독립 test 관점에서 F1/F2 관련 미해결 FAIL이나 새 제품 결함은 없다. 기존 테스트가 실제 위험을 충분히 다뤄 중복 사례는 추가하지 않았다. §16의 review OPEN 판정은 수정하지 않으며 원래 review 채팅이 최종 재판정한다. 총괄 inspect 전체 QC는 별도이며 Pipelines 시험/편집, commit/push/PR/Linear/다른 채팅 메시지, 운영 DB·수집·DAG·배포를 수행하지 않았다.

## 19. F1/F2 독립 review 재판정 — PASS

2026-10-07 KST. 원래 review 채팅이 launcher→check→refresh-rules를 재개하고 §17·§18 및 실제 최소 diff/공통 오류 처리/영구 회귀/독립 실행 XML을 대조했다. 최종 review gate는 **PASS**, **F1/P2·F2/P3 모두 CLOSED_FIXED**다. 미해결 finding0, P0/P1 발견 없음. §16의 최초 OPEN 기록은 실패 이력으로 보존한다. 구현/test 자체 PASS만으로 닫지 않았다.

| Finding | 최종 처리 | 독립 재판정 근거 |
| --- | --- | --- |
| F1 P2 | 반영 완료 / CLOSED_FIXED | 실제 safely는 같은 ErrorCode와 optional retryAfterSeconds로 새 MateException을 만들고 상세/cause/suppressed를 연결하지 않는다. 생성자의 고정 message와 coordinator의 NRC 세 코드 무기록 분류를 확인했다. 실제 ETC 부재 I003 회귀는 저장 오류·captured log를 assertAll로 각각 검증하고 rollback/같은 Job due-time retry까지 확인한다. |
| F2 P3 | 반영 완료 / CLOSED_FIXED | command 상단 KDoc이 기본 정보 저장과 FULL 완료 관계 게시의 실제 책임 분리를 설명한다. normalize saveSource 및 completion 코드와 일치한다. |

- 원 리뷰78경로 manifest와 현재 bytes를 비교해 handler/command 두 파일만 변경되고76개는 동일함을 확인했다. 수정 부분만 메모리에서 되돌려 원 파일 SHA와 일치함을 확인했으며 실제 저장소를 되돌리지 않았다. handler 변경은 catch 한 분기·이유 설명, command는 상단 KDoc뿐이다.
- handler 단위 검증은 실제 prepare 경계에서 NRC 세 코드와 I003의 identity/고정 message/null retry/cause·suppressed 제거 및 명시30초 retry를 확인한다. 실제 DB 회귀는 coordinator부터 호출하며 code/name 표식·상세 필드명 비노출, unknown/null 성과, 기본/실패 행 rollback, attempt2/PARTIAL/한 link/원문·시각·key 불변/live 관계0을 검사한다. optional retryAfterSeconds를 보존하되 실제 common Job retry 시각은 종전 Job policy가 정한다는 범위도 유지한다.
- 기존 SQL rollback/retry method와 파일 끝부분은 독립 test 보존본과 동일하며 SHA256 `c4c09f8c2619e909d7b4be432c2fbca9e50b19ddc1f9c027c924cab0f97c366d`를 직접 계산했다. 기존 oracle을 낮추지 않았다. 새 assertAll은 저장 오류 실패 때문에 로그 검사가 미실행되던 최초 probe의 한계를 제거한다.
- 독립 재검증 manifest와 복사 XML8개의 실제 SHA/count를 모두 재대조해 **59 tests / 0 failures / 0 errors / 0 skipped**를 확인했다. handler2+finalizer6+legacy2+coordinator9+failure7+실제 fence13+wire1+architecture19다. finalizer XML에 새 업무 예외 method가 포함되고 stdout/stderr의 합성 표식4개 부재도 확인했다. wire1 내 실제HTTP19, 반복 guard 검사는 별도 test 수로 부풀리지 않는다. 구현27/74나 과거518과 합산하지 않는다.
- 이번 리뷰는 추가 Gradle을 실행하지 않았다. 좁혀진 수정과 새 독립 실행 증거가 충분하고 미해결 가설이 없어 동일 검증을 반복하지 않았다. 원 probe의 현재 코드 재실행이나 전체 QC 완료를 주장하지 않는다.
- 필수6관점: 코드 정확성 PASS, 책임 분리 PASS, Mate 규칙/현재 주석 PASS, 보안 PASS, 테스트 검증 무결성 PASS. HTTP 추가 변경은 N/A이며 실제 최신 wire 증거로 원 API PASS를 유지한다. 최초 리뷰의 나머지 계약/risk 판정은 동일76경로 및 기존 근거에 한해 유지한다.
- 현재 총112경로=production78+test/fixture32+plan1+attributes1. source SHA256 `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`, diff SHA256 `c5214d086d68382e0249cdfb7ec64edb7a7dc84bf5f1bc25e7b84364d45059b2`를 직접 재계산했다. Backend/Pipeline fixture 양쪽22,904 bytes/SHA256 `1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b` 그대로다.
- 보고서 `/private/tmp/mat260-independent-review/rereview-report.md`, 현재 manifest와 증거 `rereview-production-manifest.json`/`rereview-evidence.json`에 판단 근거를 남겼다. 기록 label은 `mat260-rereview-evidence-only`. 제품·저장소 테스트 추가 수정0이다.

총괄 inspect로 인계 가능하다. 전체 QC/Wiki Update Check/PR decision document는 총괄 소유이며 아직 이 재리뷰로 수행한 것이 아니다. 운영 이관·구 binary rollback·원천 snapshot 한계와 운영/DB/DAG/배포 금지는 동일하다. Pipeline 실행·편집, branch/commit/push/PR/Linear/다른 채팅 메시지는 수행하지 않았다.

총괄 후속 인계: 공유 JSON 양쪽 복사본의 마지막 빈 줄1바이트 정리와 새 SHA·JSON 의미 동등성 검증은 총괄이 관리한다. 위 fixture SHA는 정리 전 확인값이다. 이 형식/전달 후속과 별개로 현재 제품 hash 기준 F1/F2 재판정은 PASS이며, review에서 fixture를 수정하거나 전체 리뷰를 반복하지 않는다.

## 20. 공유 fixture 끝 빈 줄 1바이트 정리

총괄의 commit 전 신규 파일 포함 공백 검사에서 JSON 마지막 빈 줄을 발견했다. 기존 연속 승인 범위의 형식 수정으로 implement/check/strategy 및 `mat260-wire-fixture-final-newline` step/guard를 기록했다. 정확한 편집 범위는 `mate-api/src/test/resources/industry-sync/mat262-wire-contract.json`의 마지막 LF 1byte와 이 계획의 신규 기록뿐이다. production78경로/test Kotlin/schema/.gitattributes 및 과거 SHA·실행 기록을 변경하지 않는다.

- 수정 전: 22,904 bytes / SHA256 `1cce69abeca304fb57b2f1fb754720e9b93def0ebd200d574708b08b5c95487b`, 끝 `}\n\n`.
- 수정 목표: 마지막 LF만 제거한 22,903 bytes / SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`, 끝 `}\n`. 변경 전 bytes에서 마지막 1byte를 뺀 예상 hash를 직접 확인했다.
- 19개 사례의 순서/field/value를 보존하고 새 fixture로 실제 HTTP wire test를 실행한다. root index/branch를 수정하지 않는 임시 index/object 디렉터리에서 신규 파일 포함 공백 검사를 수행하고 소유 임시 자원만 정리한다. 전역/파일별 whitespace 예외를 추가하지 않는다. Pipelines 복사본 변경·실행은 다른 채팅 소유다.

### 형식 수정 검증 결과

- PASS: 변경 후22,903 bytes/SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`. 변경 전 전체 내용을 메모리에 보존해 `after + LF == before`를 직접 대조했으며 파싱한 JSON의19개 사례 및 필드 순서/값도 동일했다. 공백 외 의미 변경0이다.
- PASS: `.agents/bin/gradle-safe test --tests '*IndustryMasterSyncWireContractTest' -Pkotlin.daemon.jvmargs=-Xmx4g`, BUILD SUCCESSFUL(1m6s). 실제 wire test1개 안의HTTP19사례 및 자동 포함 architecture19개, 총20 tests/0 failures/0 errors/0 skipped다. 로그 `/private/tmp/mat260-fixture-final-newline-wire.log`. 제품·test Kotlin 컴파일은 UP-TO-DATE이며 변경된 resource로 검증했다.
- PASS: 격리한 `GIT_INDEX_FILE`/`GIT_OBJECT_DIRECTORY`에 HEAD와 변경112경로(신규 포함)를 적재한 `git diff --cached --check` exit0/출력없음. 실제 index SHA256 `747b69c3d6f5ece777a48ff5a5b0ad1847b55508af4d11f4cc5ef154de68e2ef`가 전후 같고 임시 디렉터리는 정리했다. 전역/파일별 공백 면제0, 실제 Git index/object/branch 쓰기0이다.
- 제품78경로 source SHA256 `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`, diff SHA256 `c5214d086d68382e0249cdfb7ec64edb7a7dc84bf5f1bc25e7b84364d45059b2` 불변을 재확인했다. 함수/의존성/정책/수명 변경0이므로 §17 제품 자체 점검 및 §19 독립 review의 제품 판정은 유지한다. 이번 형식 경계의 계약·범위·데이터 보존·실제 직렬화·검증 무결성은 위 증거로 PASS다.
- 과거 SHA와 실행 결과는 당시 증거로 보존했다. 새 fixture의 Pipelines 복사본/소비 검증 연결과 Backend 전체 QC는 총괄이 이어가며, 이번 채팅에서 그 결과를 선행 주장하지 않는다. commit/push/PR/운영 변경은 없다.

## 21. 전체 QC 실패의 테스트 격리·DDL 순서 보완

2026-10-07 총괄의 전체 QC 종료 인계와 MAT-260의 `최종 QC 회귀 보완 범위`를 직접 대조했다(Linear updatedAt `2026-10-07T10:00:54.887Z`, In Progress). 기존 연속 검증 승인 아래 test launcher/refresh-rules/check와 matrix label `mat260-full-qc-fixture-isolation` 승인을 기록한다. 이번 편집은 아래 8개 테스트 및 이 계획뿐이다. Pipeline 전체 QC가 별도로 실행 중이므로 총괄의 종료·시작 안내 전에는 Backend Gradle을 실행하지 않는다. 제품·migration/FK·기존 6종 제약·assertion·timeout·소비자 테스트·공유 fixture는 변경하지 않는다.

### 종료 증거와 원인 분류

- 원 실행: `.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`, exit1, 26m37s. 종료 XML을 직접 집계하여 774 XML / 5,520 tests / 31 failures / 0 errors / 기존 skipped4를 확인했다. 이 실패 실행으로 migration/coverage 최종 통과를 주장하지 않는다.
- 보존 경로: `/private/tmp/mat260-independent-test/full-qc-failure-6_4c1r78/`. 실패10클래스와 cleanup7클래스의 원본 XML17개, 전체 QC 로그, 전체774 XML의 timestamp/mtime/SHA/집계 index, 실패31개 원문 stack, 편집 전 저장소 파일 hash와 승인8파일/plan 복사본을 보존했다. 이전 독립 test 증거는 덮어쓰지 않았다.
- seed 의존 실패29개: Construction3, AccountPrimary2, CompanyMerge1, CompanyContact1, CompanyIndustryProposal5, CompanyProfileManual7, CompanyProfileProposalDecision7, CompanyProfileInvalidation2, CompanyProfileQueryBoundary1. 직접 업종 조회 EmptyResult21개(동시성 future 내부 원인1개 포함), 업종 목록 부족1개, CAPABILITY_AMOUNT 제안 항목 부재7개다. Proposal XML의 capabilityItem/혼합 항목 선택 stack과 실제 `토공사업` 보고서 fixture 및 활성 업종 inner join을 대조했다. 보고서 projection 성공이 시공능력 후보 생성까지 보장하는 것은 아니며, seed/공식 매핑 부재로 후보가 제외되는 경로다.
- V127 FK는 기존 `nara_collection_runs → nara_source_payload_processing_jobs` 뒤에 `industry_source_payload_job_links → industry_source_payloads → industries` 경로를 연결한다. 기존 TRUNCATE CASCADE가 공통 Job과 원문뿐 아니라 업종 seed·공식 매핑까지 테이블 단위로 제거한다. Spring context별 DB를 발급하는 기존 TestcontainersConfiguration에서 cleanup7클래스와 실패 소비자들은 동일한 기본 context 구성을 사용한다. 7개 모두 비@Transactional이며 cleanup 문장은 HEAD에도 있다. 신규 업종 공통 fixture/수정 LicenseLimit fixture/IndustryReconciliation 및 range·async의 별도 mock/spy/property/import context는 이 기본 context의 오염 후보에서 제외했다.
- 종료 XML 시각으로 최초 후보를 더 좁혔다: BaseAmountOutcomeAggregation `09:38:28.444Z` 다음 Construction 실패 `09:38:35.112Z`; ListSourcePayloadFailure `09:39:26.784Z`, BaseAmountRecheckConcurrency `09:48:40.720Z` 이후 Account·회사 실패가 이어진다. 이번 변경 파일인 IndustryInclusionMigrationConstraint는 `09:55:18.303Z`로 이 실패들보다 늦어 최초 원인 후보에서 제외된다. XML에 worker/DB/context 식별자가 없으므로 특정 cleanup 하나를 실제 최초 오염자로 단정하지 않는다. 7개 전체의 재사용 경계 보완으로 실행 순서 의존성을 제거한다.
- AdminTrace2개는 PURCHASE_ITEM/BID_RESULT fixture Job 삽입 후 CHECK 삭제에서 PostgreSQL SQLSTATE `55006`, `cannot ALTER TABLE ... because it has pending trigger events`가 명시적으로 확인됐다. V127의 INITIALLY DEFERRED Job trigger가 원인이다. C006 assertion까지 도달하지 못했으며 제약 이름 부재(42704), 제품 C006 회귀, lock timeout 가설과 구별된다.
- 대체 가설: V127 자체 seed DELETE는 없고 기존 업종은 source_fetched_at baseline만 갱신한다. seed 누락과 DDL 준비 실패는 제품 business assertion 실패가 아니다. 신규 업종 fixture의 직접 공유 오염은 context 구성이 달라 제외하며, IndustryInclusionMigrationConstraint 단독 수정은 기존 6개 cleanup 경로를 남겨 충분하지 않다. 단, 수정 후 통합 재실행 전에는 31건 해결을 PASS로 기록하지 않는다.

### 정확한 수정 범위

아래 경로는 모두 `mate-api/src/test/java/kr/co/mate/mate_api/` 기준이며, 1~7은 `@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)`와 import·이유 주석만 추가한다. 8은 기존 조건부 DROP을 `insertOperationTrace()` 이전으로 옮기고 지연 트리거 순서 이유를 기록한다. 테스트 transaction rollback에 의한 제약 복구와 기존 C006 검증은 그대로 유지한다.

1. `adapter/out/persistence/industry/IndustryInclusionMigrationConstraintTest.kt`
2. `adapter/out/persistence/bid/BidNoticeListSourcePayloadFailurePersistenceAdapterTest.kt`
3. `application/service/bid/participationregion/job/BidNoticeParticipationRegionSourcePayloadJobFinalizerTest.kt`
4. `application/service/bid/licenselimit/job/BidNoticeLicenseLimitSourcePayloadJobFinalizerTransactionTest.kt`
5. `application/service/bid/publication/BidNoticeUserPublicationEndToEndIntegrationTest.kt`
6. `application/service/bid/baseamount/BidNoticeBaseAmountRecheckRunConcurrencyTest.kt`
7. `adapter/out/persistence/bid/BidNoticeBaseAmountOutcomeAggregationIntegrationTest.kt`
8. `adapter/out/persistence/bid/AdminBidNoticeSourceTracePersistenceAdapterTest.kt`

### 승인 matrix와 검증 대기

| ID | 위험·반례 | 검증 경계 | 통과 기준 |
| --- | --- | --- | --- |
| Q1 | 비transactional cleanup 이후 다른 클래스의 V61 seed/매핑 소실 | cleanup7 + 기존 seed 소비자9를 같은 focused 실행에 포함 | 기존 업종·공식 후계·회사 시공능력·provenance assertion 그대로 통과 |
| Q2 | 지연 trigger event가 있는 Job에 ALTER TABLE 실행 | AdminTrace 전체28사례, 특히 PURCHASE_ITEM/BID_RESULT operation mismatch | 준비 SQL 성공 뒤 기존 C006 assertion 통과; test rollback으로 CHECK 복원 |
| Q3 | 편의상 FK·제약·기대값·timeout을 완화하거나 소비자별 패치로 범위를 확대 | 이번 편집 전후 hash와 path-scoped diff 정적 대조 | 정확8테스트+plan만 변경, 제품78·fixture·소비자 파일 불변, assertion/timeout 변경0 |
| Q4 | focused 통과를 전체 QC 통과로 오인 | 후속 총괄 inspect | focused 실제 XML을 별도 보존하고 전체 QC·migration·coverage는 총괄 재실행 결과로만 판단 |

총괄의 Pipeline 종료 확인 후 실행할 focused command(현재 실행 금지):

```text
.agents/bin/gradle-safe test --tests '*IndustryInclusionMigrationConstraintTest' --tests '*BidNoticeListSourcePayloadFailurePersistenceAdapterTest' --tests '*BidNoticeParticipationRegionSourcePayloadJobFinalizerTest' --tests '*BidNoticeLicenseLimitSourcePayloadJobFinalizerTransactionTest' --tests '*BidNoticeUserPublicationEndToEndIntegrationTest' --tests '*BidNoticeBaseAmountRecheckRunConcurrencyTest' --tests '*BidNoticeBaseAmountOutcomeAggregationIntegrationTest' --tests '*AdminBidNoticeSourceTracePersistenceAdapterTest' --tests '*BidNoticeConstructionCapabilityLimitPersistenceAdapterTest' --tests '*AccountBusinessConnectionEnrichmentPrimarySelectionPersistenceTest' --tests '*CompanyMergeManualSettingsTransferWriterTest' --tests '*CompanyContactInformationUpdatePersistenceAdapterTest' --tests '*CompanyIndustryProposalDecisionPersistenceTest' --tests '*CompanyProfileManualPersistenceTest' --tests '*CompanyProfileProposalDecisionPersistenceTest' --tests '*CompanyProfileProposalInvalidationWriterTest' --tests '*CompanyProfileQueryBoundaryPersistenceTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

선택17클래스의 이번 전체 QC XML은 총97 tests다. 다음 실행의 실제 수와 자동 포함 검사는 새 XML로 판정하며 선행 PASS나 전체 통과 수로 합산하지 않는다. 현재 상태는 편집·정적 확인 후 실행 대기이며 Q1/Q2 runtime은 미검증이다.

### 편집·정적 확인 완료 / 실행 대기

- Q3 STATIC PASS: 편집 직전 snapshot과 비교한 저장소 변경은 위8테스트+plan 정확9경로다. cleanup7파일에서 추가 import/이유 주석/AFTER_CLASS annotation을 제거하면 편집 전 본문과 완전히 같고, AdminTrace에서 이유 주석과 fixture 선언 위치를 제외하면 본문이 완전히 같다. assertion·timeout·소비자 테스트 변경0을 대조했다. test-only.patch와 static-verification.json에 근거를 보존했다.
- 제품78경로는 삭제2경로의 null 상태까지 reference manifest와 전부 동일하다. source manifest SHA256 `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`, 공유 fixture SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde` 불변이다. 최초 capture metadata의 삭제 경로 비교는 문자열 DELETED/null 표기 차이를 불일치로 표시했으나, static-verification.json에서 양쪽 null로 정정 검산하여 실제 변경0임을 확인했다. 최초 metadata는 보존했다.
- `git diff --check` 정확9경로 exit0, workflow check PASS. qa-test-reviewer 관점에서 기존 실제 DB/동시성/rollback/C006 검증과 제품 제약은 유지된다. context 폐기로 이후 seed 의존 클래스가 오염 DB를 재사용하지 않게 하며, context 재생성에 따른 실행시간 증가 가능성은 후속 focused에서 관찰한다.
- Q1/Q2 NOT_RUN, Q4 총괄 소유. Pipeline 단독 QC 실행 중이라는 지시에 따라 Gradle·formatter·compile·test를 시작하지 않았다. 총괄의 Pipeline 종료 확인과 focused 시작 안내를 기다린다. commit/push/PR/Linear 변경·운영 작업·다른 저장소 쓰기는 없다.

### 집중검증 실행 결과

총괄이 Pipelines 단독 QC 종료(exit0, 728 tests, runtime verification 완료)를 확인하고 위17클래스 실행을 지시했다. 현재 공유 workflow가 review였으므로 test launcher/refresh-rules/check와 동일 matrix 승인을 다시 기록한 뒤, 편집 완료 당시8테스트 hash 및 제품78경로 불변을 확인하고 기존 gradle-safe로 실행했다. Pipeline 결과는 총괄 인계 근거이며 이 채팅에서 해당 저장소를 실행하거나 수정하지 않았다.

- 첫 시도는 `2026-10-07T10:11:12.339689Z`~`10:11:12.698728Z`, exit1. Gradle wrapper가 샌드박스 밖 Gradle cache의 `gradle-9.4.1-bin.zip.lck`를 열 때 `Operation not permitted`로 종료했다. 테스트 시작 전 환경 권한 문제이며 tests0/fresh XML0이다. 증거 `/private/tmp/mat260-independent-test/full-qc-fixture-focused-20261007/`를 보존했다. lock 삭제·wrapper 우회·제품/테스트 수정 없이 동일 명령을 승인된 확장 실행 권한으로 재시도했다.
- Q1/Q2 FOCUSED PASS: 실제 승인 명령은 위17클래스 command 그대로다. `2026-10-07T10:11:50.318279Z`~`10:14:14.836735Z`, exit0, BUILD SUCCESSFUL(2m24s). 선택17클래스97 tests + 자동 포함 ArchitectureTest19 = 총116 tests / failures0 / errors0 / skipped0. 전체 QC의31개 실패 case를 suite+case명으로 새 XML과 대조해 31/31 실제 재실행·PASS를 확인했다. AdminTrace28개 중 PURCHASE_ITEM/BID_RESULT operation mismatch도 준비 DDL을 통과해 기존 C006 assertion으로 검증됐다. 이전 전체/집중 실행과 테스트 수를 합산하지 않는다.
- 새 증거 `/private/tmp/mat260-independent-test/full-qc-fixture-focused-20261007-authorized/`: gradle.log, exact command/start/end/counts/파일별 timestamp·mtime·SHA의 manifest.json, 실행 시간 안에 갱신된 원본 XML18개, 이전31실패의 재검증 매핑·suite 실행 시각·범위/제품 hash를 담은 verification.json. 이전 실패 증거17 XML과 전체774 index는 원래 경로에 그대로 있다.
- Q3 PASS: 제품78경로(삭제2개 null 포함)는 reference manifest와 모두 같다. source manifest SHA256 `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`, fixture SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde` 불변. 최초 보완 전 대비 정확8테스트+plan 9경로만 다르며, 실행 준비 완료 이후8테스트 내용은 전부 그대로다. 이번 실행 단계의 저장소 편집은 이 검증 결과 기록뿐이다.
- 검증 한계: 이번17클래스는 같은 Gradle 실행에 포함했지만 모든 cleanup→소비자 순서를 강제한 검사는 아니다. 새 XML에 BaseAmountOutcomeAggregation 뒤 CompanyProfileProposalDecision/QueryBoundary 실행이 보이며, 나머지는 suite 시각과 통과 결과를 원문으로 보존했다. worker/DB/context 식별자가 없어 시각만으로 동일 DB 재사용을 단정하지 않는다. 이후 좁은 재리뷰와 총괄 전체 QC가 남는다(Q4 PENDING). clean/full build/migrationTest/jacocoTestCoverageVerification은 이 집중 실행에서 추가하지 않았다. 새 failure·추가 source 수정·assertion/timeout 완화는 없다.

## 22. 최종 QC 회귀 보완 8개 테스트의 독립 재리뷰 — PASS

2026-10-07 KST. 같은 review 채팅에서 §21의 승인8테스트 변경에 한정해 최종 판정했다. **이번 테스트 보완 review gate는 PASS, 추가 finding0, 미해결 항목0**이다. 전체 QC gate는 아직 총괄 재실행 전이므로 PENDING이며 이번 focused 통과로 대체하지 않는다. 기존 F1/F2 제품 판정도 변경하지 않는다.

### 실제 diff·소유권 판정

- Linear MAT-260의 ‘최종 QC 회귀 보완 범위’와 보완 전 snapshot을 직접 대조했다. snapshot2,953경로의 변경은 승인8테스트+plan 정확9경로이며 범위 밖 변경이 없었다. cleanup7파일의 추가 import·이유 주석·AFTER_CLASS annotation을 제거하면 이전 본문 전체와 동일했다. AdminTrace는 동일 fixture 선언 위치와 이유 주석을 제외하면 이전 본문과 같았다. assertion·timeout·소비자 기대값·제품 제약 완화0이다.
- cleanup 소유권 PASS: 7클래스는 기존 비transactional TRUNCATE CASCADE를 직접 수행하는 클래스다. 같은 기본 Spring context에 발급된 테스트 DB를 이후 클래스가 재사용하지 않도록 AFTER_CLASS를 붙인 위치가 적절하다. TestcontainersConfiguration의 context별 DB bean과 close 수명, 공유 서버를 유지하면서 해당 DB만 폐기하는 구현을 확인했다. 동시성 테스트의 기존 future 대기와 executor 종료도 보존돼 있다. 소비자마다 seed를 덧대거나 제품 FK를 완화하는 변경은 없다.
- AdminTrace 시나리오 보존 PASS: 기존 PURCHASE_ITEM/BID_RESULT 조건과 동일 DROP CONSTRAINT만 Job INSERT 앞으로 이동했다. 그 뒤 실제 원문/Job fixture와 서로 다른 operation UPDATE, C006 assertion은 그대로다. 클래스 @Transactional과 rollback 경계를 유지하므로 제약 삭제가 다음 사례로 남도록 바뀌지 않았다. 이전 XML2건의 SQLSTATE55006/pending trigger events가 DDL 준비 단계에서 발생했음을 직접 읽어, C006 검증 자체를 회피한 수정이 아님을 확인했다.

### 독립 실행 증거 재대조

- `/private/tmp/mat260-independent-test/full-qc-fixture-focused-20261007-authorized/manifest.json`과 복사 XML18개를 직접 읽었다. 파일별 SHA256·suite timestamp·원본 mtime가 해당 실행 시간 안인지 확인하고 XML counts를 다시 합산했다. **116 tests / 0 failures / 0 errors / 0 skipped**이며 선택17클래스97 + 자동 Architecture19다. 로그 BUILD SUCCESSFUL(2m24s), 실행2026-10-07 KST19:11:50–19:14:14와 일치한다. manifest SHA256은 `bc0d668573cb09654cf6c8c7526c6771dda941ebc0dde92e1397bffc7deb452a`다.
- 과거 보존 XML17개에서 failure/error가 있는 suite+case identity31개를 다시 추출하고 새 XML testcase와 직접 비교했다. **31/31 동일 사례 실제 실행·PASS**이며 생략/이름 변경/skip으로 대체된 사례가 없다. AdminTrace의 PURCHASE_ITEM 및 BID_RESULT operation mismatch도 모두 포함된다. 전달된 verification.json의 매핑과도 일치한다.
- 최초 `/private/tmp/mat260-independent-test/full-qc-fixture-focused-20261007/`는 cache 파일 접근의 Operation not permitted로 tests0/XML0에 종료했음을 log/manifest에서 확인했다. 이 환경 실패를 실행 실패31이나 통과116에 섞지 않았다.
- 보완 후 실행 준비 시점의8테스트 SHA와 현재 파일을 다시 비교해 모두 동일함을 확인했다. 제품78경로는 원 독립 review manifest와 전부 같고 source SHA256 `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`를 유지한다. 공유 fixture SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`도 동일하다.

### 필수 관점 및 인계

코드 정확성·테스트 자원 소유권·Mate 규칙·테스트 검증 무결성은 위 실제 diff와 실행 증거로 PASS다. 제품/API/보안 동작 추가 변경은 N/A이며 기존 제품 판정은 불변 범위에서 유지한다. 새 finding이 없어 처리 대기표는 비어 있다. 모든 cleanup→소비자 순서를 강제하거나 XML 시각만으로 같은 worker/DB 사용을 입증한 것은 아니므로, 전체 실행 순서에 대한 최종 확인은 총괄 QC가 담당한다.

이번 리뷰는 추가 Gradle/Docker/테스트를 실행하지 않았다. `review/check/refresh-rules`와 기록 label `mat260-qc-test-review-record`의 guard를 적용해 이 절만 추가했다. 제품/테스트 파일·운영·branch/commit/push/PR/Linear/다른 채팅 메시지 변경은 없다. 총괄은 이제 전체 QC를 재실행할 수 있으며, clean build/migration/coverage 전체 PASS는 그 결과로만 판정한다.

## 23. 최종 coverage 진단의 private companion 속성 보완

실제 MAT-260 최신 `최종 coverage gate 보완` 범위를 읽었다(updatedAt `2026-10-07T10:50:45.621Z`, In Progress). 총괄의 두 번째 QC는 일반5520(기존skip4)·migration225 실패0이고 클래스별80% gate6개만 미달이다. 독립 진단 `/private/tmp/mat260-independent-test/full-qc-coverage-yyen5msd/diagnosis/coverage-diagnosis.json` 및 수정 전 실제 class의 javap를 대조했다. 이 구현 채팅이 전체 QC를 실행한 결과로 재사용하지 않는다.

### 전략·한 step·정확한 범위

기존 사용자 연속 승인과 총괄의 두 줄 보완 인계에 따라 implement/refresh/check, strategy MAT-260-industry-processing-recovery 및 step `mat260-private-companion-fields` 승인·guard를 기록했다. private companion 내부에서 해당 클래스만 사용하는 두 속성의 접근 범위를 명시한다.

1. `application/service/industry/sync/IndustryMasterSyncPreparationService.kt`: `val PENDING` → `private val PENDING` 한 줄.
2. `application/service/industry/sourcepayload/event/IndustrySourcePayloadReceivedEventListener.kt`: `val log` → `private val log` 한 줄.

위 경로는 M(§9) 기준이다. 값·상태 판정·로그문·API/DDL·coverage 설정/threshold·다른 제품·후속 test4파일은 수정하지 않는다. 기존 Coordinator/RecoveryService도 private companion의 `private val log`를 사용한다. reflection/형식적 getter 호출·coverage 제외 대신 실제 내부 소유 범위에 맞춘다.

수정 전 javap 확인: prepare는 GETSTATIC PENDING, handle은 GETSTATIC log를 쓰며 Companion의 getPENDING/getLog와 외부 클래스의 synthetic access getter는 정상 경로가 호출하지 않는다. 새 컴파일 후 이 getter 제거와 실제 두 함수의 명령 동일성을 확인한다. constant-pool 번호만 정규화한 수정 전 prepare/handle bytecode SHA256은 각각 `b1fdeed25ad0bd000241b4851bb612d1c11865017f852b085c2a4c896ad7d52a`, `357ae149ff1126579a536fe0f84ce1d1553acf12c4dd4a3d195f914c4f639a3e`다.

focused 계획: 기존 ingestion integration(접수 commit/rollback) 및 sync completion/run integration을 안전 wrapper로 실행한다. 해당 task의 compileKotlin과 compileTestKotlin도 확인한다. 제품·fixture·test Kotlin의 편집 전 SHA를 보존하고 최종 변화가 정확2제품파일+plan인지 대조한다. 후속 test4파일 보강/독립 review/전체 QC는 총괄이 순차 연결한다.

### 실제 실행·bytecode·범위 결과

```text
.agents/bin/gradle-safe test --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*IndustryMasterSyncCompletionIntegrationTest' --tests '*IndustryMasterSyncRunIntegrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

- BUILD SUCCESSFUL(1m33s), compileKotlin/compileTestKotlin 실제 실행 PASS. 새 XML4개를 집계해 ingestion4 + completion16 + run8 + architecture19 = **47 tests / 0 failures / 0 errors / 0 skipped**를 확인했다. 로그 `/private/tmp/mat260-private-companion-fields-focused.log`, 각 XML timestamp/SHA/count는 `/private/tmp/mat260-private-companion-fields-validation.json`이다. 전체 build/migration/coverage gate는 실행하지 않았다.
- javap PASS: 새 Companion에서 getPENDING/getLog, 외부 클래스에서 access$getPENDING$cp/access$getLog$cp가 모두 없어졌다. prepare의 GETSTATIC PENDING과 handle의 GETSTATIC log는 유지된다. constant-pool 참조 번호(`#숫자`)만 정규화한 실제 두 함수 전체 disassembly SHA가 수정 전과 완전히 같다. 분기·예외 처리·호출 명령을 제거하거나 getter를 형식적으로 호출한 것이 아니다. 전후 발췌/hash 및 판정은 `/private/tmp/mat260-private-companion-fields-bytecode.json`이다.
- 범위 PASS: step 시작의 changed+untracked119경로 bytes와 비교한 변경은 plan 및 지정 제품2파일뿐이다. 각 현재 파일에서 추가한 `private ` 단어 한 곳을 메모리에서 제거하면 각각의 수정 전 SHA와 일치한다. 나머지 제품76경로, test Kotlin, 설정, schema, 공유 fixture는 모두 동일하다. 실제 원본을 되돌리는 작업은 하지 않았다.
- production78경로 source manifest SHA256은 기존 `22e3d28643b0d5beb6dd5ddf1e3c066b117d0ce086fbc5b7ecac513a11bc7b4a`에서 **`872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd`**로 바뀌었다. production diff SHA256은 **`1ec22e7236d2bad0f02ade6e2249eae2a4f85f385d3cca1adaa3c3fd2410bd2d`**다. 산출 방식은 §13과 같다. fixture SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`는 유지한다.

### 이번 최소 제품 보완 self-audit

| Area | 판정 | 근거 |
| --- | --- | --- |
| Approved contract | PASS | 최신 Linear의 지정2줄만 변경. 대기 상태 집합과 접수 후 제출/실패 분기 값·명령은 동일하며 기존 기능47검증 통과. |
| Scope | PASS | 계획+제품2파일 정확3경로. 테스트·API·DDL·threshold·제외·전역 설정 변경0을 시작 snapshot과 대조. |
| Responsibilities | PASS | PENDING/log는 기존 소유 클래스 내부 필드이고 기존 공통 Coordinator/RecoveryService와 같은 접근 범위로 명시. 책임 이동 없음. |
| Dependency direction | PASS | import/호출/계층 의존 변경0, architecture19 PASS. |
| Data and invariants | PASS | 두 줄의 private 추가를 제외한 bytes 동일. prepare/handle 명령 hash 동일, 상태값·logger 대상·판정 불변. |
| Failure and lifecycle | PASS | handle의 예외 처리 포함 명령 동일, 기존 실제 commit/rollback 접수와 completion/run 검증 PASS. TX/재시도/자원 소유 변경0. |
| External and framework contract | PASS | 실제 Kotlin 컴파일 뒤 javap로 정상 경로 GETSTATIC 유지와 불필요 generated getter 제거를 확인. 외부 API/직렬화 변경은 N/A이며 새 HTTP 검증을 수행한 것으로 주장하지 않음. |
| Function documentation | N/A | 명시 함수·업무 의미 변경0, compiler-generated property accessor 제거만 있음. 기존 class/function 계약 주석은 여전히 일치하며 새 주석/규칙을 만들 필요 없음. |
| Maintainability | PASS | 사용 범위에 맞춘 private 명시2줄이며 새 추상화/설정/우회 없음. |
| Validation integrity | PASS | 기존 실제 DB 접수·회차·completion 검사와 컴파일/bytecode 대조. reflection/제외/가짜 getter 호출/테스트 기대값 완화0. |
| Residual risk | PASS | 이 step의 미해결 실패 없음. 나머지 coverage 대상의 후속 test4파일 보완과 독립 review/전체 QC는 총괄 소유이며 아직 전체80% gate PASS가 아님. 운영/외부 상태/commit/PR 변경0. |

이번 제품 보완은 완료하여 후속 독립 test/review로 인계할 수 있다. 기존 전체 QC5520/migration225 결과를 새 제품 bytes의 전체 통과로 재표시하지 않았으며, 총괄이 최종 전체 QC를 실행한다.

## 24. Coverage 미실행 업무 경계의 독립 테스트 보강

총괄의 §23 구현 완료 인계와 MAT-260 `최종 coverage gate 보완`(updatedAt `2026-10-07T10:50:45.621Z`)을 직접 대조했다. 사용자 연속 진행 승인 안의 아래 기존4테스트+plan만 편집한다. test launcher/refresh/check 및 matrix `mat260-coverage-behavior-regressions`를 승인 기록했다. 제품78경로의 새 source manifest SHA256 `872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd`를 재계산해 §23과 일치함을 확인했다. 두 private modifier 이후 제품은 고정하며 coverage 설정/threshold/excludes, reflection, timeout, 원래 assertion은 변경하지 않는다.

편집 전 snapshot·현재 제품 manifest·정확 경로는 `/private/tmp/mat260-independent-test/coverage-behavior-wwsv4ba5/`에 보존했다. 이전 전체5520/migration225의 XML833개와 JaCoCo exec/XML은 `/private/tmp/mat260-independent-test/full-qc-coverage-yyen5msd/`의 SHA를 다시 확인했다. 31실패 해소 focused116 및 이전 실패 증거도 유지한다. 검증 실행으로 이 보존본을 덮어쓰지 않는다.

| ID | 정확한 기존 테스트 경로(T는 §9 기준) | 승인 전략·반례와 통과 기준 |
| --- | --- | --- |
| C1 | T/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionServiceIntegrationTest.kt | 실제 접수 commit 뒤 dispatcher가 TaskRejectedException을 던져도 접수는 성공하고 raw/RECEIVED Job이 남는다. 실제 recovery가 같은 Job을 재제출하고 coordinator 처리 후 동일 Job/raw/link 1개와 성공·원문 불변을 확인한다. 안전 로그와 예외 상세/원문 비노출, 기존 rollback/no-dispatch 검증을 보존한다. |
| C2 | T/adapter/input/web/industry/IndustrySourcePayloadProcessingSecurityTest.kt | 내부 인증 POST의 새/중복 복구 command와 전체 응답 DTO, GET 실패 목록의 명시 cursor/size와 기본 null/50 전달·nullable 위치/다음 cursor·원문 비노출을 MockMvc로 검증한다. 기존 인증거절/형변환거절은 유지한다. |
| C3 | T/application/service/industry/sync/IndustryMasterSyncRunIntegrationTest.kt | 실제 PostgreSQL readonly TX 여부를 확인한 안에서 실 port.findById(id)의 기본 비잠금 호출로 등록 identity·초기 metadata를 읽고 없음은 null인지 확인한다. 회차 상태와 행 수가 바뀌지 않는다. 타이밍/timeout을 바꾸지 않는다. |
| C4 | T/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParserTest.kt | 호출자0인 공개 failure(reason) factory의 결과가 정상 빈 관계와 달리 isSuccess=false 및 고정 사유를 보존함을 검증한다. 컴파일러 생성 getter가 아니라 소스 정의 공개 API 계약이며 실제 parser의 오류 위치 경로 검증이라고 주장하지 않는다. 기존 실제 parser 실패 시나리오는 유지한다. |

집중 명령은 `.agents/bin/gradle-safe test --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*IndustrySourcePayloadProcessingSecurityTest' --tests '*IndustryMasterSyncRunIntegrationTest' --tests '*NaraIndustryInclusionRelationParserTest' -Pkotlin.daemon.jvmargs=-Xmx4g`다. test가 연결한 jacocoTestReport의 새 XML에서 기존 미달6클래스를 직접 계산한다. 제거된 두 Companion getter는 covered100%로 조작하지 않고 실제 측정 line/method가 0인지 구분한다. 80% 전체 클래스 gate PASS는 집중 실행으로 대신하지 않으며 root의 최종 clean build/전체 QC는 별도다. 결과·실제 command/time/fresh XML·제품 hash·정확4test 범위는 실행 후 아래에 기록한다.

### 첫 집중 결과와 coverage 측정 범위 보완

- 승인4파일에 테스트6개를 추가했다. 기존 테스트의 정규화된 모든 줄이 같은 순서로 남아 있음을 diff로 확인했으며 삭제/대체0, 제품78 불변, 정확4tests+plan 5경로다.
- 첫 집중은 2026-10-07 UTC11:05:43.689852–11:07:24.980604, exit0, 총53 tests / failures0 / errors0 / skipped0이다. 새 XML5개와 gradle.log/manifest는 `/private/tmp/mat260-independent-test/coverage-behavior-wwsv4ba5-focused/`에 보존했다. 같은 실행의 jacocoTestReport.xml/test.exec 및 직접 산출한6클래스 counters는 그 아래 coverage 디렉터리에 보존했다.
- 직접 측정: 제거된 Preparation/Listener Companion 각각 line0/0(측정 대상0, 100%로 표시하지 않음), listener8/8, 공개 parse-result factory2/2. Controller는21/38로 기존 get17줄이, RunPort는2/4로 기존 pages 기본 인자2줄이 미실행이다. 새 복구/failures와 findById 기본 호출이 실패한 것이 아니라 이번 선택에서 기존 GET/completion 경로가 빠진 결과다.
- 따라서 제품·테스트를 더 수정하지 않고, 같은 승인 계약의 이미 존재하는 `IndustryMasterSyncCompletionIntegrationTest`와 `IndustryMasterSyncWireContractTest`를 위4클래스에 함께 선택한다. 이는 기존 정상 경로와 새 경로를 한 실행에서 측정하기 위한 검증 범위 보완이며 두 기존 테스트 파일의 편집을 허용하는 것이 아니다. 서로 다른 제품 bytes의 exec를 합치거나 80% gate를 낮추지 않는다.
- 두 번째 명령: `.agents/bin/gradle-safe test --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*IndustrySourcePayloadProcessingSecurityTest' --tests '*IndustryMasterSyncRunIntegrationTest' --tests '*NaraIndustryInclusionRelationParserTest' --tests '*IndustryMasterSyncCompletionIntegrationTest' --tests '*IndustryMasterSyncWireContractTest' -Pkotlin.daemon.jvmargs=-Xmx4g`. 첫 집중 증거는 그대로 두고 새 출력 디렉터리에 저장하며, 전역 coverage verification/full build는 총괄 소유다.
- workflow 기록 정정: 위 계획 보완 직전 공유 state가 review로 바뀌어 edit guard가 거절했는데, 도구 묶음에서 반환값 검사 없이 계획 추가와 승인된 검증 실행을 이어간 절차 오류가 있었다. 제품·테스트 추가 수정은 없었다. 즉시 test launcher/check/matrix 승인을 다시 기록하고 guard PASS를 확인한 뒤 이 정정 기록을 남겼다. 이후 편집은 guard 반환값이 0일 때만 진행한다. 실행 범위는 총괄이 승인한 같은 업무 계약이며 승인되지 않은 제품/테스트 범위 확대는 없다.

### 최종 집중·대상 coverage 결과 — PASS

- 두 번째 실행은 2026-10-07 KST20:09:18.827519–20:10:43.090779, exit0, BUILD SUCCESSFUL(1m23s)다. 선택6클래스51 tests + Architecture19 = **70 tests / failures0 / errors0 / skipped0**, fresh XML7개다. compileKotlin/compileTestKotlin은 UP-TO-DATE이며 테스트·jacocoTestReport가 실제 실행됐다. 첫 집중53과 합산하지 않는다.
- 실제 C1 추가 사례 PASS: 제출 거절 로그 발생과 상세/원문 비노출, commit된 RECEIVED Job의 attempts0/token null, master 미반영을 확인했다. 실제 recovery의 candidate/submitted1·submissionFailed0 및 같은 ID dispatch를 검증한 뒤 실제 coordinator로 처리하여 같은 processingJobId, raw/Job/link 각각1개, master1개·성공1/실패0, 원문 JSON/hash/수신시각/requestKey 불변, 후속 recovery 제출0을 확인했다. 기존 rollback/no-dispatch 사례도 함께 통과했다.
- C2 PASS: 인증된 복구 POST의 새/중복 표시와 모든 응답 필드 및 정확 command 전달, 실패 GET의 cursor40/size2와 기본 null/50 전달, nullable groupIndex/errorField/nextCursor, 전체 envelope의 정확 필드와 원문·token·자유 오류문 비노출을 검증했다. 이는 HTTP 전달 계약이며 실제 멱등 DB 동작 검증이라고 확대하지 않는다. 기존 부적절 인증/unknown field/coercion 거절도 통과했다.
- C3 PASS: 실제 PostgreSQL SHOW transaction_read_only=on인 TX에서 기본 findById로 identity/rows/초기 null metadata와 없음null을 확인했다. 전후 run snapshot 같음·run1개/raw0개로 쓰기가 없음을 대조했다. 기존 잠금/동시성 timeout은 그대로다.
- C4 PASS: 공개 failure factory는 빈 relations라도 isSuccess=false/고정 사유이며 정상 빈 결과와 구별됨을 검증했다. production 호출자는0인 API 계약으로 계속 구분한다. 기존 실제 parser 오류 위치·관계 해석 사례를 대체하거나 줄이지 않았다.

새 단일 실행 JaCoCo XML의 직접 LINE 집계:

| 기존 미달 대상 | covered / denominator | 판정 |
| --- | --- | --- |
| IndustryMasterSyncPreparationService.Companion | 0 / 0 | getter 제거 후 측정 대상0, 100%로 표현하지 않음 |
| IndustrySourcePayloadReceivedEventListener.Companion | 0 / 0 | getter 제거 후 측정 대상0, 100%로 표현하지 않음 |
| IndustrySourcePayloadReceivedEventListener | 8 / 8 | 100% |
| IndustrySourcePayloadProcessingController | 38 / 38 | 100% |
| NaraIndustryInclusionRelationParseResult.Companion | 2 / 2 | 100% — 공개 factory 계약 포함 |
| IndustryMasterSyncRunPort | 4 / 4 | 100% — 기존 pages/default + 신규 readonly findById/default |

- 증거: `/private/tmp/mat260-independent-test/coverage-behavior-wwsv4ba5-combined/`의 gradle.log/manifest.json/XML7개, coverage/jacocoTestReport.xml 및 test.exec, verification.json(실제 신규6사례 identity·6클래스 분모·source/scope 검산), test-only.patch. XML SHA와 mtime가 실행 구간 안인지 직접 확인했다. 최초 부분 측정53과 이전 전체5520/migration225·focused116은 각 고유 경로에 보존되어 있고 합치거나 현재 제품의 전체 통과로 재표시하지 않았다.
- 최종 scope/자체 검산 PASS: 신규6테스트는 원래4파일에만 추가됐다. 기존 테스트 모든 줄이 유지되며 삭제/대체0, 설정/threshold/excludes/reflection/timeout 변경0이다. 이번 착수 snapshot 대비 정확4test+plan 5경로 외 변경0, 제품78경로 source manifest SHA256 `872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd` 불변, 공유 fixture SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde` 불변, git diff --check exit0이다.
- 현재 gate는 승인된 업무 경계 집중 검증 및 대상6클래스 coverage PASS다. 전역 클래스80% gate·최종 clean build/전체 QC는 실행하지 않았으며 독립 review 후 총괄이 판정한다. 제품/API/운영/다른 저장소/commit/push/PR/Linear 변경은 없다.

## 25. 두 private 속성·4개 테스트 보강의 독립 최종 재리뷰 — PASS

2026-10-07 KST. 원래 review 채팅이 §23–24의 실제 제품2줄과 기존4테스트의 신규6사례, 실행 XML 및 JaCoCo 원본을 독립 대조했다. **이번 좁은 review gate는 PASS, 신규/미해결 finding0, P0/P1 발견 없음**이다. 전역 coverage80% gate·세 번째 전체 QC는 아직 PENDING이며 총괄 재실행 결과로 판정한다. 이전 전체5520/migration225 또는 부분53을 이번 제품의 전체 PASS로 재사용하지 않는다.

### 코드 범위·검증 강도 재판정

- 제품은 PENDING/log 선언의 `private ` 두 단어 추가뿐이다. 현재 두 파일에서 해당 단어만 메모리에서 제거하면 원 리뷰 manifest의 파일 SHA와 정확히 일치하며 나머지76경로는 불변이다. 클래스 내부에서만 쓰는 필드의 접근 범위를 명시한 정상 캡슐화다. 보존된 수정 전 class와 현재 class에 직접 javap를 적용해 constant-pool 번호만 정규화한 prepare/handle 실행 명령이 같고, getPENDING/getLog 및 대응 synthetic accessor만 없어졌음을 확인했다. 상태 집합·로그문·예외 처리·API/DDL을 제거한 것이 아니다.
- 테스트 snapshot과 현재4파일 diff는 삽입만 있고 기존 모든 줄은 같은 순서로 보존됐다. 본문·assertion·timeout 삭제/교체0이다. snapshot 이후 변경은 정확4test+plan이며 설정/threshold/excludes 변경이 없다. 형식적 getter 호출이나 reflection도 없다. 새6사례 각각의 실제 XML 실행 identity를 대조했으며, 공개 factory 사례는 소스 @DisplayName의 한국어 이름으로 보고되는 점까지 확인했다.
- C1 PASS: dispatcher만 기존 mock이며 실제 ingest commit→거절 listener→DB 상태→실 recovery→실 coordinator를 검증한다. RECEIVED/attempt0/token null, 정상 접수와 미저장 master, 안전 거절 로그, 같은 Job 재제출 후 PROCESSED/저장성과, raw/Job/link 각1개와 원문 JSON/hash/fetchedAt/requestKey 불변, 후속 복구 제출0을 확인한다. 기존 rollback/no-dispatch 사례도 보존됐다. 실제 비동기 queue worker를 실행한 E2E로 확대하지 않는다.
- C2 PASS: 실제 Security/MockMvc 바인딩·응답 변환을 사용하며 use case mock의 호출 확인에 그치지 않는다. 새/중복 복구 응답 전체 JSON, 정확 command, 실패 위치의 전체 필드와 null, cursor/size 및 기본 null/50, 다음 cursor, 비노출 필드를 검증한다. 이는 HTTP 계약 검증이며 DB 멱등성을 새로 검증했다고 주장하지 않는다. 기존 인증/형변환 거절 assertion은 그대로다.
- C3 PASS: 실제 PostgreSQL transaction_read_only=on 안에서 기본 인자를 생략한 실제 port.findById를 호출한다. identity·초기 nullable metadata·없는 ID의 null과 전후 상태/행수 무변경을 확인한다. 기본 forUpdate=false 계약을 실 DB 경계에서 검증하므로 생성 메서드만 형식적으로 호출한 것이 아니다.
- C4 PASS: 소스로 정의된 공개 failure(reason) factory의 실패 빈 결과와 정상 빈 관계를 구별하는 승인된 API 계약 검사다. production 호출자0임을 소스와 테스트 설명에서 확인했으며, 실제 parser의 오류 위치 경로 검증이나 업무 사용 경로라고 주장하지 않는다. 기존 parser 오류 사례를 대체하지 않았다.

### 실행·coverage 원본 검증

증거 디렉터리는 `/private/tmp/mat260-independent-test/coverage-behavior-wwsv4ba5-combined/`다. manifest·verification 요약만 수용하지 않고 XML7개 실제 SHA·suite timestamp·mtime를 실행 구간과 대조하고 모든 testcase/count를 직접 읽었다. **70 tests / failures0 / errors0 / skipped0**이며 ingestion5 + processing HTTP5 + sync run9 + parser15 + 기존 completion16 + wire1 + architecture19다. 새6사례도 모두 실제 PASS로 확인됐다. 실행2026-10-07 KST20:09:18–20:10:43, BUILD SUCCESSFUL(1m23s)이며 manifest SHA256은 `fad775fb5dc97100d9a662ebfb66d30d3aaac99a1006de0f54f0181fe7a4948a`다.

동일 실행의 `coverage/jacocoTestReport.xml` SHA256 `0ffdfcdb58a95af6881d9b6ed74445ff9dd63912069fb24e778f89bb95dc78ff`와 `coverage/test.exec` SHA256 `9c5149317ac7269f670669a88754a85f63f44f3a64ac84e9ae51ab20c0fd83ed`를 실제 bytes로 대조했다. XML class LINE counter를 직접 합산한 결과는 아래와 같다.

| 대상 | covered / 전체 측정 줄 | 독립 판정 |
| --- | --- | --- |
| ReceivedEventListener | 8 / 8 | 대상 coverage 충족 |
| ProcessingController | 38 / 38 | 기존 get와 신규 reprocess/failures를 같은 실행에서 측정 |
| ParseResult.Companion | 2 / 2 | 승인된 공개 factory 계약 검증 포함 |
| SyncRunPort | 4 / 4 | 기존 pages/default와 신규 findById/default 포함 |
| PreparationService.Companion | 0 / 0 | getter 제거 후 측정 대상0; 100%라고 표현하지 않음 |
| ReceivedEventListener.Companion | 0 / 0 | getter 제거 후 측정 대상0; 100%라고 표현하지 않음 |

서로 다른 실행 exec를 합치지 않고 기존 정상 경로와 신규 경로를 함께 선택한 단일 실행이다. 이 여섯 대상의 확인을 모든 클래스80% 통과나 clean build/migration 전체 통과로 확대하지 않는다.

### 최종 식별·인계

- 제품78경로 current source manifest SHA256 `872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd`를 직접 재계산했다. §23 이후 추가 제품 변경0이며 공유 fixture SHA256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`도 그대로다.
- 필수 관점: 코드 정확성/책임·접근 범위/Mate 규칙/테스트 검증 무결성 PASS. 보안상 새 동작 변경은 없고 신규 안전 로그·HTTP 비노출 검증을 확인했다. API 계약 변경은 N/A이며 기존 실제 HTTP 계약의 검증만 보강됐다. 기존 F1/F2 및 테스트 격리 보완 판정을 번복할 근거는 없다.
- 이 리뷰는 추가 Gradle/Docker/테스트를 실행하지 않았다. `review/check/refresh-rules`, 기록 승인 `mat260-coverage-review-record` 후 guard의 exit0을 확인하고 이 절만 추가했다. 제품/테스트·commit/push/PR/외부 상태/운영 변경0이다.

총괄의 세 번째 전체 QC로 인계 가능하다. 새 제품 hash 기준 최종 전체 build·migration·전역 coverage 결과가 나온 뒤 PR gate를 판단한다.

## 26. 2026-10-08 승인된 줄바꿈4곳의 제한적 재개

총괄은 사용자가 2026-10-08 “줄바꿈 4곳만 정리하고, 형식 검사부터 확인한 뒤 전체 검증과 백엔드 공동 PR까지 재개할까?”에 “좋아”라고 명시 승인한 사실을 인계했다. 이전3회 복구 중단 기록을 유지하고 이번 새 승인 범위만 진행한다. 이 test 채팅의 범위는 기존 IndustrySourcePayloadProcessingSecurityTest.kt의 standard:chain-method-continuation4곳(기존46:20,75:16,83:24,110:16) 공백/줄바꿈과 이 계획의 승인·결과 기록뿐이다. 전체 QC와 commit/push/PR은 총괄 소유이며 여기서 수행하지 않는다.

- test launcher/check/refresh-rules 및 workflow와 unit-testing-test-generate, spring-test-implementer, qa-test-reviewer, diagnose, error-recovery skill을 직접 읽었다. matrix label `mat260-chain-newlines-limited-resume` 승인 뒤 edit guard 반환값0을 확인하고 apply_patch로 편집한다. 이번 범위에서는 동작 테스트 추가나 재실행 대신 원 실패 task의 형식 검사만 수행한다.
- 원인: Mockito.doReturn 앞3곳과 when(query) 뒤 failures 앞1곳의 체인 줄바꿈 누락이다. 네 진단 모두 같은 파일과 rule이며 API/데이터/컴파일 의미 문제가 아니다. 다른 파일의 formatting 회귀 가능성은 좁은 task로 확인하되 추가 오류가 나면 자동 수정·검증 범위를 늘리지 않고 보고한다.
- 작업 시작 branch `codex/MAT-260-industry-processing-recovery`, HEAD `e9f2d94918a9c1cbcdba64c89941e5023284463c`, dirty119경로 및 제품78경로를 확인했다. 제품 manifest SHA256 `872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd` 일치. 스냅샷·원본은 `/private/tmp/mat260-independent-test/format-resume-kitf616a/`에 저장했다.
- 기존 실패 `/private/tmp/mat260-final-qc-failure.1IENhe/ktlint.txt`와 gradle.log는 지우거나 덮어쓰지 않고 SHA를 기록한 복사본도 위 경로 previous-failure/에 보존했다. 일반5526(5522통과+기존skip4)/migration225통과·lint4실패·전역coverage gate 미실행은 총괄의 마지막 전체 QC 인계 결과이며 이번 새 실행으로 재표시하지 않는다.

| ID | 이번 검증 | 통과 기준 |
| --- | --- | --- |
| F1 | 편집 전후 비공백 토큰 및 문자열 literal 비교 | 비공백 내용과 문자열 내용 동일, 정확4곳 줄바꿈·필요 들여쓰기만 변경 |
| F2 | 시작 snapshot 및 제품 manifest 대조 | 정확한 테스트1파일+plan 외 변경0, 나머지 dirty117경로 보존, assertions/API/timeout/coverage 기준 및 제품78경로 불변 |
| F3 | `.agents/bin/gradle-safe ktlintTestSourceSetCheck` | 원 실패 테스트 source-set 형식검사 exit0. 전체 build/test/migration/coverage·formatter 실행 없음 |

승인된 검사는 위 task로 먼저 한정한다. 실제 command/time/exit와 형식 보고서·보존 근거를 아래에 기록한 뒤 idle로 중단한다.

### 26.1 제한적 형식 검사 결과

- **F1 PASS**: 승인 시점 원본과 비교한 실제 수정은 체인4곳의 줄바꿈 및 필요한 들여쓰기뿐이다. 줄바꿈 수는 정확히4개 증가했다. 비공백 내용 SHA256은 전후 모두 `060afad56f62cc5c2be241179a072d8cea3401981c52265623b87c5cc2ac28e5`이며, 문자열·raw string·backtick literal의 원문과 순서도 동일하다. assertions, API 값, timeout, coverage 기준 변경은 없다. 근거: `precheck.json`, `whitespace-only.diff`.
- **F2 PASS**: 승인 snapshot 대비 변경은 해당 테스트1파일과 이 계획뿐이다. dirty119경로 목록과 나머지117경로, 제품78경로의 내용 및 삭제 상태가 그대로다. 제품 manifest SHA256은 `872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd`로 유지됐다. 최초 보조 비교가 snapshot의 src/main·src/test 밖 jooqCodegen clean파일까지 열거한 혼선은 원래 snapshot 범위로 바로잡았다. 해당 파일은 Git diff0이며 HEAD 대비 차이는 기존 CRLF/LF뿐이고 수정하지 않았다. 최초 비교 기록도 `precheck-initial-enumeration.json`으로 보존했다.
- **F3 PASS**: 2026-10-08 12:14:30–12:15:06 KST에 `.agents/bin/gradle-safe ktlintTestSourceSetCheck`를1회 실행해 **exit0 / BUILD SUCCESSFUL**을 확인했다(35.785초). `runKtlintCheckOverTestSourceSet`과 `ktlintTestSourceSetCheck`가 실제 실행됐고 reporter 준비1개만 UP-TO-DATE였다. 새 TXT 보고서는 12:15:05 KST 생성, 0바이트로 오류0건이다. 전체 QC·동작 test·migration·coverage·formatter는 실행하지 않았다.
- 실행 command/time/exit/task는 `/private/tmp/mat260-independent-test/format-resume-kitf616a/validation.json`, 실제 로그는 같은 경로 `ktlint-focused.log`, 새 보고서는 `ktlintTestSourceSetCheck.txt`에 보존했다. 기존 `/private/tmp/mat260-final-qc-failure.1IENhe/ktlint.txt`와 `gradle.log` 및 previous-failure 복사본의 SHA는 승인 시점과 동일하다. 실패 이력을 새 성공 결과로 덮어쓰지 않았다.
- 결과 기록 전 label 인자 없이 호출한 `guard edit`2회가 exit1을 반환하여 모두 apply_patch 없이 중단했다. workflow 지시를 재확인하고 승인 label을 명시한 `guard edit mat260-chain-newlines-limited-resume`의 반환값0을 확인한 뒤에만 기록했다. 기록 후 범위·해시·원 실패 증거 재대조를 `final-check.json`에 남긴 뒤 이 test 채팅은 idle로 종료한다. 전체 QC와 전역coverage 판정, commit/push/공동 PR은 총괄의 후속 업무다.

### 26.2 독립 review의 줄바꿈4곳 재확인 — PASS

2026-10-08 KST. 기존 review 채팅이 승인된 테스트1파일의 공백/줄바꿈만 독립 재확인했다. **좁은 재리뷰 PASS, 추가/미해결 finding0**이며 §25 판정과 과거 실패 기록을 보존한다. 전체 제품 재리뷰나 검증 재실행은 하지 않았다.

- 실제 현재 파일과 `format-resume-kitf616a/before/IndustrySourcePayloadProcessingSecurityTest.kt`를 대조했다. Mockito 시작3곳과 when→failures 연결1곳의 줄바꿈·들여쓰기만 바뀌고 줄바꿈은 정확4개 증가했다. 비공백 내용 SHA256 `060afad56f62cc5c2be241179a072d8cea3401981c52265623b87c5cc2ac28e5`가 동일하며, 일반/raw string·backtick 등을 포함한 literal60개의 실제 내용과 순서도 같다. assertion·API 값·timeout·coverage 설정/기준의 의미 변경0이다.
- branch `codex/MAT-260-industry-processing-recovery`, HEAD `e9f2d94918a9c1cbcdba64c89941e5023284463c` 및 dirty119경로 목록을 Git에서 직접 재확인했다. 승인 snapshot 대비 테스트1파일+plan만 다르고 나머지117경로는 보존됐다. 제품78경로의 실제 bytes/삭제 상태와 compact manifest를 재계산해 SHA256 `872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd` 불변을 확인했다.
- `validation-started.json`/`validation.json`과 실제 `ktlint-focused.log`를 대조했다. 기록된 정확한 명령은 `.agents/bin/gradle-safe ktlintTestSourceSetCheck` 1회이며 exit0, 실제 경과35.784723초(반올림35.785초)다. runKtlintCheckOverTestSourceSet와 ktlintTestSourceSetCheck가 실행됐고 reporter 준비만 UP-TO-DATE다. 다른 build/test/formatter/coverage task는 이 실행에 없다.
- 새 형식 보고서의 실제 원본과 보존본은 모두0바이트/SHA256 `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855`이고 원본 mtime도 실행 구간 안이다. `validation.json` SHA256은 `93aea8434de6c42704d674f179954ede6a8ad9d3c4f28f65cce399f1b9d81e70`다. 기존 실패 원본 `/private/tmp/mat260-final-qc-failure.1IENhe/ktlint.txt`·`gradle.log`와 previous-failure 복사본 각각의 SHA가 승인 당시 manifest와 그대로 일치하며, 원 실패의 동일 rule4건도 직접 읽었다.
- 필수6관점의 제한 적용: 코드 의미 보존·Mate 형식 규칙·테스트 검증 무결성 PASS. production 책임 분리/API/보안 동작의 추가 변경은 N/A이며 기존 판정을 유지한다. 형식검사 성공을 전체 QC나 전역coverage 통과로 확대하지 않는다.

review launcher/check/refresh-rules를 적용하고 기록 승인 label `mat260-chain-newlines-review-record`의 guard 반환값0을 확인한 뒤 이 절만 추가했다. 제품·테스트 편집, Gradle/Docker/동작 테스트 실행, commit/push/PR/다른 채팅 메시지는 수행하지 않았다. 총괄이 전체 QC를 재개하고 그 실제 결과로 공동 Draft PR gate를 판단한다.
