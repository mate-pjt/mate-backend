---
status: approved
readiness: ready
active_track: MAT-267-industry-relation-partial
linear_issue: MAT-267
repository: mate-backend
parent_issue: MAT-19
---

# MAT-267 — 업종 관계 부분 게시와 다음 수집을 통한 갱신

## 1. 승인 근거와 작업 경계

2026-10-12 KST, 총괄 대화가 전달한 사용자 승인:

> 좋아 이해했어. 보류된 건 다음 수집에서 다시 확인하고, Airflow는 성공으로 끝내되 부분 반영이랑 보류 건수는 경고로 남기자. 이대로 구현·테스트·리뷰까지 진행해줘. 운영 배포는 아직 하지 말고.

승인된 결과는 정상 관계만 부분 게시하고 문제 관계는 보류하며, 보류가 있을 때 관측 부재를 이유로 기존 관계를 비활성화하지 않는 것이다. 부분 게시한 회차는 고정하고 다음 새로운 수집에서 갱신한다. Airflow는 검증된 부분 완료를 성공으로 종료하되 PARTIAL과 보류 item 수를 경고로 기록한다.

총괄이 최소 변경 설계 전체를 검토한 뒤 이 방향에 부합하는 내부 계약을 확정하고 설계를 완결하도록 지시했다. 그에 따라 **새 테이블 0개, 기존 컬럼 추가 2개, 후속 migration 1개, 기존 실패 조회의 선택 query parameter 1개**로 이 계획을 확정한다. 동일 회차의 게시 후 재처리·재게시, 새 검산 이력 테이블, 별도 관계 게시 chain, opt-in/version API와 새 실패 endpoint는 범위에 없다.

이 승인은 설계와 후속 구현·테스트·리뷰 진행의 근거다. 제품 구현은 별도 implement 대화가 workflow의 전체 전략·step gate를 직접 수행한다. 이 설계 대화는 계획만 수정한다. commit/push/PR, Linear 수정, 운영 배포·DB 보정·재수집·DAG 조작은 이 승인의 실행 범위가 아니다.

- worktree: `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat267`
- branch: `codex/MAT-267-industry-relation-partial`
- base: 원격 읽기 전용 조회로 확인한 `origin/dev=3362b72962a2d8757fafd7565aad48bc3cfcfee6`.
- 운영 근거 commit `71724edfdd244adbbc08818ec3abc9636da23622`와 base 사이 `mate-api/src/main` diff는 없다.
- MAT-233 primary의 사용자 .idea/logs와 MAT-265 dirty WIP를 보존한다. worktree는 이 실제 병행 작업을 보호하기 위해 만들었다.
- 전달된 조사: 2,916개/3페이지 중 18개 item에 이름 누락35필드, 12개 코드는 같은 회차 기본 item과 다른 관계 이름에도 없음. 운영 원문을 다시 읽거나 fixture로 복제하지 않았다. 이름 추정·생성은 금지한다.
- design launcher/refresh-rules/check와 필수 design-first-gate, backend-architect, api-design-principles, security-auditor, grill-me, to-issues를 적용했다. 최소 장기 문서로 mate-docs의 `docs/domain/bid/industry-and-license.md`를 읽었다.

범위 원천은 [MAT-267](https://linear.app/mate-pjt/issue/MAT-267), 소비자 계약은 [MAT-268](https://linear.app/mate-pjt/issue/MAT-268), parent는 MAT-19다. 아래는 실제 이슈를 읽은 대조표이며 Linear와 별개의 범위 원천이 아니다.

| Linear 항목 | 계획 대조 |
|---|---|
| goal / done_when | 정상 그룹 반영, 보류 시 부재 삭제 금지, 기존 근거 재사용, 전체/부분/차단 구분 → §2–7 |
| non_goals | 운영 변경·범용 보류 플랫폼·MAT-265 변경 제외 → §1, §8 |
| allowed_files | 업종 parser/sync/persistence/DTO, 최소 신규 migration, 관련 tests/plan → §10의 구체 목록 |
| risk_checks | pair 충돌/정상 그룹 유실/오삭제/published 동결/실패 불변성/chain/구소비자/합성 fixture → §3–7, §11 |
| validation_commands | gradle-safe만 사용 → §11 |
| dependency | MAT-267의 확정 계약을 MAT-268이 소비. 운영 전환 순서는 소비자 선행 → §8 |

총괄이 §10–11의 구체 경로·명령을 Linear와 동기화한다. 이 대화는 외부 이슈 상태를 변경하지 않는다. MAT-267은 DB·parser·게시·응답이 함께 완성되는 Backend PR 하나이며, parser만 바꾸거나 전체 차단만 제거하는 별도 slice로 나누지 않는다.

## 2. MAT-268에 전달하는 확정 계약표

기존 `/internal/v1/nara/industry-master`, ROLE_INTERNAL_API, CommonResponse와 HTTP 200 검산 응답을 유지한다. 등록·원문 접수·completion request body와 URI는 그대로다. `expectedRunRevision`은 기존 readiness에서 받은 값으로 고정하며 재시도 때 최신 값으로 몰래 바꾸지 않는다.

| 항목 | 확정 계약 |
|---|---|
| 전체 완료 | `APPLIED / COMMITTED` |
| 부분 완료 | `PARTIALLY_APPLIED / PARTIALLY_COMMITTED`, 재처리되지 않는 terminal |
| 대기 / 차단 | `INCOMPLETE / WAITING_FOR_RUN`, `BLOCKED / BLOCKED` |
| 부분 완료 필수값 | totalCount>0; missingPageCount=pendingPayloadCount=failedPayloadCount=finalUnresolvedItemCount=0; finalDeferredRelationItemCount>0; acceptedRelationPairCount>0; deactivatedRelationCount=0; 모든 기존 최종6집계 nonnull |
| 신규 wire 필드 | `acceptedRelationPairCount` 하나. 중복·보류를 제외하고 채택한 **고유 방향 pair 수**. INSERT 수가 아님 |
| 보류 수 | 기존 `finalDeferredRelationItemCount` = 오류가 남은 서로 다른 (sourcePayloadId,itemIndex) 수. 그룹 수/오류 필드 수/pair 수가 아님 |
| 페이지 처리 이력 | partiallyProcessedPayloadCount>0이어도 최종 전체 APPLIED 가능. worker failedItemCount와 최종 보류 item 수를 합산하지 않음 |
| replay | APPLIED/PARTIALLY_APPLIED는 expected revision 검사보다 먼저 저장된 결과 반환. 모든 완료 필드와 runRevision 고정 |
| 다음 회차 baseline | `previousAppliedRunId`는 직전 실제 게시 회차이며 전체 또는 부분일 수 있음 |
| parser version | `industry-master-v3`는 내부 worker/완료 검산 버전. **새 wire version 필드·mode·header 없음** |
| 구 Backend 호환 | 구 3개 상태에서 acceptedRelationPairCount absent/null 허용. PARTIALLY_APPLIED에서는 반드시 양수 JSON 정수. 값이 있으면 모든 상태에서 타입·범위 검증 |
| Airflow | FULL은 기존 성공; PARTIAL도 성공, 로컬 completionOutcome=PARTIAL과 보류 item 수 WARNING. BLOCKED/계약 오류는 기존 실패; partial 후 자동 poll/reprocess/재수집 없음 |
| 소비자 결과 범위 | completionOutcome=FULL/PARTIAL은 Pipelines 로컬 값이고 Backend 응답 필드가 아님. acceptedRelationPairCount는 client에서 검산하며 XCom/로그 추가 복제는 의무가 아님 |
| 배포 순서 | 호환 MAT-268 소비자 선행 → 실행 worker/bundle 확인 → MAT-267 Backend. 실제 운영 실행은 별도 승인 |

새 Backend의 GET/completion은 acceptedRelationPairCount 키를 항상 포함하고 미확정/구이력은 명시 null로 반환한다. 구 Backend에서만 키가 없을 수 있다. APPLIED v3에서는 0 이상이고 이전 v2 APPLIED는 null이다. 새 파서를 wire로 노출하지 않으므로 consumer는 구 APPLIED의 absent/null을 허용하되, 부분 상태를 통해 요구되는 신규 증거는 엄격히 검사한다.

모든 count는 JSON 정수/비음수다. boolean·문자열·실수 coercion과 알 수 없는 enum/모순 상태 쌍을 성공으로 처리하지 않는다. page 집계 합계=sourcePayloadCount, expectedPageCount-sourcePayloadCount=missingPageCount를 유지한다. 전체·부분 게시의 finalDeferredRelationItemCount는 totalCount 이하이며 added+updated는 acceptedRelationPairCount 이하이고 서로 겹치지 않는 pair 수다. BLOCKED는 원천 totalCount 자체가 틀릴 수 있으므로 실제 distinct(raw,item) 오류 수를 보존하며 이 상한에서 제외한다. 값을 clamp하거나 실패를 성공으로 바꾸지 않는다. 이 보정은 §17의 R2와 총괄의 기존 일괄 승인 범위 판정을 따른다.

## 3. 관계 해석·격리·집계

### 3.1 정상 그룹을 보존하는 규칙

1. identity는 (제한코드, 허용코드)이며 방향을 뒤집지 않는다. 순번은 item 안의 표시 위치다. 바깥 item은 pair 양끝 중 하나여야 한다.
2. 대괄호/쉼표 경계를 끝까지 해석할 수 있으면 각 그룹의 5-token/순번/코드/이름/자기 관계/소속을 독립 검증한다. 한 그룹 오류로 이웃 정상 그룹을 버리지 않는다.
3. 문자열 경계가 손상돼 그룹을 안전하게 나눌 수 없으면 해당 item 관계 전체를 보류한다. 문자열 조각을 추측해서 복구하지 않는다. 다른 item의 정상 그룹은 보존한다.
4. 같은 순번이 중복되면 그 순번을 공유하는 모든 그룹을 보류한다. 같은 pair의 명시된 이름이 충돌하면 모든 페이지·item의 그 pair 관측을 보류한다. first/last wins는 금지한다.
5. 실패 그룹의 양끝 코드를 확실히 식별할 수 있으면 해당 pair를 회차 보류 집합에 넣는다. 다른 정상 위치 하나로 같은 문제 pair를 우회 채택하지 않는다. 식별 불가 실패는 가짜 pair를 만들지 않고 위치만 남긴다.
6. 공백 이름은 같은 회차의 완결성 검산을 통과한 유일 기본 item 코드→이름 사전으로만 보완한다. 다른 관계 이름·기존 DB 이름·다른 회차 이름·추정값은 쓰지 않는다. 명시된 이름은 덮어쓰지 않는다.
7. parser 결과는 정상 관측과 실패 위치를 동시에 가진다. pair를 합치기 전 모든 item/group 위치를 보존한다. 현행 firstGroupIndex 하나만 저장하는 모델은 전체 위치를 가진 모델로 바꾼다.
8. 정상 반복 pair의 대표 근거는 pageNo→itemIndex→groupIndex 순 첫 실제 위치다. 대표 sequenceNo도 해당 위치의 실제 값을 쓴다. 위치는 itemIndex 0-based, groupIndex 1-based이며 구조 오류의 groupIndex는 null이다.

사용 불가 제한 업종과 근거 불명 deleted-only pair는 해당 pair 보류다. 중복 active pair 등 DB 내부 모순은 전체 차단/이력 오류다. 삭제 근거 검사는 가장 최근 deleted-only 행만 인정하며 더 오래된 정상 삭제로 이후 불명확한 삭제를 덮지 않는다.

### 3.2 게시 판정

| 조건 | 결과 |
|---|---|
| page 미수신 또는 Job 진행 중 | INCOMPLETE, 변경 없음 |
| hash/membership/선택 revision 등 계약 모순 | 기존 I004/I011/I014 등 오류, 변경 없음 |
| 전체 item0, 기본 오류/중복 코드, page 실패/구조 오류, DB 내부 모순 | BLOCKED 또는 해당 이력 오류, 변경 없음 |
| 전체 기본·페이지 검산 정상, 관계 보류 없음 | APPLIED, 추가·이름 변경·관측 부재 비활성화 |
| 위 기본·페이지 검산 정상, 보류 있음, 정상 pair>0 | PARTIALLY_APPLIED, 정상 pair 추가·이름 변경만 |
| 관계 보류 있음, 정상 pair=0 | BLOCKED, 게시 없음 |

부분 회차는 **회차 전체에 걸쳐 관측 부재로 비활성화하는 수가 0**이다. 보류 pair의 기존 live 행도 유지한다. 정상 pair의 이름 변경은 기존 행을 닫고 새 행을 만들되 updatedRelationCount에만 센다. 기존 공고 FK와 snapshot은 옛 행을 계속 참조한다. unchanged pair는 기존 row ID를 유지한다.

정상 pair가 모두 unchanged이면 추가/변경0이어도 PARTIALLY_APPLIED다. 정상 totalCount>0 회차의 관계가 완전히 비어 있으면 APPLIED로 누락 관계 정리가 가능하다.

### 3.3 집계 단위

- finalUnresolvedItemCount: 서로 다른 기본 오류 (raw,itemIndex) 수. 구조/빈 회차 차단이 반드시 양수 item 수를 만들지는 않는다.
- finalDeferredRelationItemCount: 최종 오류가 남은 서로 다른 (raw,itemIndex) 수. 같은 item의 여러 그룹·두 이름 누락도 item은 1개다.
- acceptedRelationPairCount: 기본·페이지 검산과 live 비교를 거친 정상 고유 방향 pair 수. 미검산/기본·페이지 차단/이력 미상은 null, 완전한 관계 검산 후 정상 pair가 없는 BLOCKED는 0이다.
- resolvedNameCount: 같은 회차 기본 이름으로 채운 실제 토큰 수. 반복 관측의 별도 자리도 각각 세며 다른 오류 때문에 보류된 그룹의 보완도 포함한다.
- added/updated/deactivated: 이번 게시의 서로 겹치지 않는 고유 pair 변경 수. BLOCKED는 세 값 null, INCOMPLETE는 모든 final 값과 accepted 값 null이다.
- worker failedItemCount/deferredRelationItemCount: 처리 당시 item 수. 완료 검산에서 이름을 보완해도 과거 집계/실패는 바꾸지 않는다.

신규 group/pair/failure 보류 집계 필드는 추가하지 않는다. 정확한 위치·필드 사유는 기존 실패 테이블과 §5 조회로 제공한다. 수 계산은 checked arithmetic으로 overflow를 거절한다.

## 4. 최소 DB 변경

신규 migration은 `mate-api/src/main/resources/db/migration/V129__industry_relation_partial_publication.sql` 하나다. 설계 base의 최신 migration은 V128이다. 구현 시작 때 번호가 병행 작업으로 점유됐으면 총괄이 번호/allowed_files 정합성을 조정한다. 적용된 V127/V128 파일은 수정하지 않는다.

| 추가 컬럼 | 의미 |
|---|---|
| industry_master_sync_runs.accepted_relation_pair_count INTEGER NULL CHECK >=0 | 최종 채택 pair 수. 기존 v2 이력은 null |
| industry_source_payload_item_failures.validation_revision BIGINT NULL CHECK >=0 | null은 worker 실패, nonnull은 raw가 속한 run의 해당 revision 완료 검산 실패 |

migration의 나머지는 기존 CHECK/index/trigger 확장이다.

1. PARTIALLY_APPLIED는 industry-master-v3, total>0, unresolved=0, deferredItem>0, acceptedPair>0, deactivated=0, nonnull 기존 게시 집계/시각을 요구한다. APPLIED v3는 acceptedPair>=0, APPLIED v2는 기존 집계와 accepted null을 보존한다. INCOMPLETE의 accepted 값은 null이다.
2. APPLIED와 PARTIALLY_APPLIED 모두 run UPDATE/DELETE, 신규 page INSERT와 current/published 선택 변경을 금지한다. published=current 동등성 및 모든 page의 유효 terminal Job 선택을 기존처럼 같은 commit에서 검산한다.
3. previous_applied_run_id의 predecessor 유효성, unique successor/index/leaf 조건은 두 게시 상태를 포함한다. 같은 baseline의 full/partial sibling 게시를 DB에서도 거절한다.
4. run/job_link parser version CHECK에 industry-master-v3를 허용한다. run의 v3 검산을 v2로 낮추는 전이는 거절한다.
5. 실패 unique key에 COALESCE(validation_revision,-1)을 추가하고 cursor index를 (processing_job_id,validation_revision,id)에 맞춘다. worker 집계는 validation_revision IS NULL만 센다. 완료 실패의 추가/동결/commit 검사는 §5를 따른다.
6. V127의 PARTIALLY_PROCESSED 검사는 기존 saved_master_item_count와 skipped_stale_master_count를 합친 유효 기본 처리 근거를 인정하도록 §7에 맞춘다.
7. 기존 원문/Job/link/실패/관계 값은 보존한다. 신규 컬럼은 null이고 이력 backfill, 새 table, 별도 관계 FK/chain은 없다.

단순 enum 추가로 끝내지 않는다. V128의 status predicate가 있는 SQL·run 불변성·page 귀속·published 선택·회차 ancestor를 함께 바꿔야 한다. migration 검증은 실제 PostgreSQL에서 구 이력 보존과 잘못된 직접 SQL 거절을 확인한다.

## 5. 기존 실패 기록 재사용과 조회

### 5.1 worker와 완료 검산의 불변 이력

페이지 worker는 다른 page의 충돌을 알 수 없다. 완료 때 발견한 충돌을 과거 worker 오류였다고 기록하거나 종료 Job을 다시 PROCESSING으로 만들지 않는다.

- validation_revision=null인 worker 실패 INSERT는 현행 current Job PROCESSING 조건을 유지한다. Job/link의 성과와 terminal UPDATE/DELETE 금지, 기존 실패 UPDATE/DELETE 금지도 유지한다.
- 완료 검산은 최종 이름 보완·pair 격리 뒤 남은 RELATION 오류를 nonnull validation_revision으로 추가한다. 원래 raw/job/item/group/분류 컬럼과 raw-job FK를 재사용한다. raw.sync_run_id는 불변이므로 새 run FK는 필요 없다.
- finalizer가 §6의 순서로 잠근 current terminal Job과 같은 raw/run에만 추가한다. itemIndex 범위, groupIndex 조건, RELATION scope와 revision을 검증한다. published pointer가 이미 있거나 run이 게시 terminal이면 INSERT를 거절한다.
- 저장 순서는 **완료 실패 INSERT → run 검산 저장 → 게시이면 published 선택 고정**이다. run과 실패는 한 transaction이다.
- 최초 검산은 COALESCE(run.validation_revision,-1)보다 큰 revision을 허용한다. 이후 v3 검산도 더 큰 revision만 새 실패를 허용한다. 기존 run의 v2 검산을 처음 v3로 바꾸는 경우에는 같은 revision을 허용한다. 이 예외는 그 transaction의 모든 실패 INSERT에 적용하며 첫 행이 들어갔다고 다음 행을 거절하지 않는다.
- failure INSERT의 deferred 검사는 commit 시 run.validation_revision=NEW.validation_revision, run.parser_contract_version=industry-master-v3, 같은 run/current Job 소속과 그 revision의 검산 저장을 요구한다. run 저장의 deferred 검사는 해당 revision의 완료 RELATION 실패 distinct(raw,itemIndex) 수=finalDeferredRelationItemCount를 요구한다.
- 완료 실패만 넣고 검산 결과를 저장하지 않은 commit은 거절한다. 저장된 v3 동일 revision에 후속 transaction으로 실패를 추가할 수 없다. BLOCKED 뒤 Job 재처리로 revision이 증가하면 새 revision 오류를 추가하고 과거 행은 보존한다.
- worker count와 기존 실패 조회는 null 행만 센다. 따라서 완료 오류를 terminal Job에 새로 기록해도 그 Job의 처리 당시 failedItemCount를 바꾸지 않는다.

교차 page 충돌은 해당 pair의 모든 실제 관측 위치를 각각 기록한다. 같은 item/group의 서로 다른 필드 오류도 고유 key로 보존한다. 고정 분류는 RELATION_PAIR_NAME_CONFLICT, RELATION_PAIR_DEFERRED, DUPLICATE_RELATION_SEQUENCE, SOURCE_INDUSTRY_UNAVAILABLE, UNVERIFIED_RELATION_DELETION과 기존 문법/이름 누락 code를 사용한다. domain 정책은 순수 Kotlin의 이유·위치 결과를 만들고 application이 저장 분류로 변환한다.

다른 위치 오류 때문에 함께 보류된 정상 위치에는 RELATION_PAIR_DEFERRED를 사용한다. 그 위치 자체에 이름이 없었다고 허위 기록하지 않는다. 원문/이름/자유문/인증정보는 복사하지 않고 pair는 raw+item+group 근거로 설명한다. 최종 이름 보완으로 해소된 오류도 과거 worker 기록에서는 삭제하지 않는다.

### 5.2 기존 endpoint의 선택 조회

`GET /internal/v1/nara/industry-master/source-payloads/{sourcePayloadId}/processing-attempts/{processingJobId}/failures`

- optional query `validationRevision`을 추가한다. 생략하면 worker 실패(null)만 조회하는 기존 의미다.
- 지정하면 raw의 run에서 현재 유효한 final validation revision과 같고 선택/current Job 소속이 맞을 때 완료 실패만 조회한다. 부분/전체 게시 회차는 선택과 revision이 고정돼 항상 같은 최종 오류를 확인할 수 있다.
- 다른 raw의 Job은 I008, 없는 raw는 I007, 잘못된 형식/범위 또는 run 미연결 raw의 validation 조회는 I004, 다른 revision/재처리로 낡아진 검산은 I011이다. 완료 실패 기록을 만들지 않았던 v2 검산에 대한 선택 조회도 I004로 거절한다. 빈 목록을 반환해 과거 보류가 없었다고 오인시키지 않으며 기본 worker 실패 조회는 유지한다.
- 기존 response item, 실제 failureId cursor, size 기본50/최대200을 유지한다. 다음 페이지 확인은 내부적으로 최대201행이다.
- 이전 BLOCKED revision의 실패 행은 DB에 보존하지만 과거 검산 목록을 탐색하는 API는 만들지 않는다. run의 기존 필드는 마지막 검산 summary를 계속 뜻한다.
- 새 URI/proxy route 변경은 없다. 기존 경로의 query 전달은 통합 검증하고 필요한 외부 변경이 발견되면 총괄에 보고한다.


## 6. 원자 게시·replay·다음 회차

### 6.1 데이터 흐름과 잠금

불변 원문 수신 → 공통 Job이 기본 업종/worker 실패를 저장 → 전체 page terminal 확인 → TX 밖에서 같은 run의 기본 이름 사전·v3 관측·완료 오류·manifest 준비 → 잠금 뒤 같은 선택과 live 상태인지 재검사 → 관계/완료 실패/run 결과/published 선택을 한 commit으로 저장한다.

잠금 순서는 **V59 singleton → run → 선택 Job ID 오름차순 → raw ID 오름차순 → 제한 업종 code 오름차순 → 관계**다. 현재 CompletionFinalizer의 순서를 유지한다. 파싱·대량 계산·외부 호출을 transaction 안으로 옮기지 않는다. 시각은 injected Clock을 사용한다.

- 준비 때 선택한 Job만 먼저 잠근다. current가 달라졌으면 새 Job을 역순으로 더 잠그지 않고 I011로 종료한다.
- 준비 snapshot과 actual runRevision, pages/hash/worker version, v3 manifest, baseline, source/live 상태가 잠금 뒤에도 같아야 한다.
- 관계 쓰기, 완료 실패 저장, run 결과 저장, published pointer 고정 중 하나라도 실패하면 모두 rollback한다.
- reprocess는 현행 Job→raw 잠금을 유지한다. run lock을 뒤늦게 추가하지 않는다. completion이 먼저 끝나면 reprocess는 published pointer 검사에서 I010, reprocess가 먼저 끝나면 completion은 선택/revision 변경으로 I011이다. 완료 실패 INSERT의 별도 DB 검사도 이 순서를 뒤집는 Job→run 잠금을 만들지 않도록 구현·동시성 검증한다.
- 예측 가능한 동일 revision/v3 BLOCKED replay도 저장된 결과만 반환한다. 같은 revision의 검산 tuple(status/version/manifest/final counts/시각)을 다시 바꾸지 못하도록 run trigger에서 막는다. v2→v3 최초 전환과 증가한 revision의 새 검산만 허용한다.

### 6.2 게시 후 동결과 완료 재요청

APPLIED와 PARTIALLY_APPLIED는 **expectedRunRevision 검사 전에** 저장 결과를 반환한다. 이미 게시한 회차에는 파서를 다시 적용하지 않으므로 응답 유실·오래된 완료 재시도가 두 번째 관계 변경을 만들지 않는다. run/page/current/published Job이 동결돼 현재 조회로 같은 집계를 재구성할 수 있다.

BLOCKED는 아직 게시하지 않은 검산이다. 같은 revision/v3는 replay하고, current Job 변경으로 revision이 증가하면 API는 INCOMPLETE와 모든 final/accepted null을 반환한다. DB의 기존 BLOCKED summary는 남아도 새 입력의 결과인 것처럼 표시하지 않는다. stale expected revision은 I011이며 자동 갱신하지 않는다.

부분 게시 후 새 reprocess key는 I010이다. 게시 전에 이미 성공한 reprocessKey를 다시 조회하면 기존 후속 Job 결과만 반환하는 현행 멱등성은 유지한다. 이 조회로 새 Job을 만들거나 부분 회차를 다시 열지 않는다.

### 6.3 하나의 기존 게시 chain

previous_applied_run_id / previousAppliedRunId는 직전 실제 게시 회차(전체 또는 부분)를 뜻한다. API의 APPLIED는 계속 전체 성공만 뜻하며 partial을 APPLIED로 바꾸지 않는다.

1. V59 잠금 아래 leaf 조회와 predecessor/unique successor 조건에 APPLIED와 PARTIALLY_APPLIED를 모두 포함한다.
2. 전체 R1 → 부분 R2 → 전체 R3를 한 chain으로 연결한다. R3는 현재 active 전체와 자기 완결된 관측을 비교하므로 R2에서 추가됐지만 R3에 없는 pair도 이때 정리한다.
3. R3가 게시된 뒤 R2를 재요청하면 고정된 R2 결과만 돌려주고 live 관계를 쓰지 않는다.
4. 같은 baseline으로 등록한 두 회차 중 하나만 게시한다. 나머지는 I012이고 baseline을 자동 변경하지 않는다. 새 producerRunKey의 새 수집이 다음 시도다.
5. 관계의 sync_run_id/deactivated_by_sync_run_id는 게시를 유일하게 식별한다. 같은 run의 게시가 한 번뿐이므로 새 relation provenance FK/별도 chain은 필요 없다.
6. 삭제 근거 ancestor 조회도 두 게시 상태를 따라간다. partial의 정상 이름 변경으로 닫힌 옛 행은 그 partial run을 근거로 설명한다. 불명확한 deleted-only 복원은 계속 보류한다.

## 7. parser 버전과 게시 전 재처리

run.parser_contract_version은 완료 검산 버전, job_links.parser_contract_version은 페이지 worker 버전이다. 둘을 같다고 가정하지 않는다.

- 새 initial/reprocess Job은 industry-master-v3를 기록한다. 새 완료 검산도 industry-master-v3다.
- 완료 검산은 지원되는 terminal v2/v3 page Job의 불변 원문을 v3로 읽는다. 과거 Job/link/version/성과는 바꾸지 않는다. FAILED page 차단은 유지한다.
- manifest는 industry-master-v3 prefix와 pageNo/rawId/contentHash/processingJobId/각 worker parser version을 순서 고정하여 hash한다. 본문이나 이름을 manifest에 복사하지 않는다.
- 기존 v2 APPLIED는 고정 replay한다. 기존 v2 BLOCKED는 현재 expected revision 검사를 통과하면 최초 v3 검산이 가능하다. §5의 동일 revision 전환 예외로 종료 worker를 수정하지 않고 완료 오류를 기록한다.
- 구 v2 진행 Job은 운영 전환 때 배수한다. 새 worker가 지원하지 않는 v2 pending은 기존 안전한 영구 실패→명시 재처리 경계를 따른다. v2 link에 v3 결과를 기록하지 않는다.
- 향후 다른 parser 의미 변경은 새 계약 검토 대상이다. 이 계획이 v3 이후 임의 재검산 기능을 승인하지 않는다.

게시 전 기존 FAILED/PARTIALLY_PROCESSED의 reprocessKey/expectedProcessingJobId/직접 successor 계약을 유지한다. PROCESSED Job에 새 복구 권한은 추가하지 않는다.

현행 JobFinalizer는 모든 item에 관계 오류가 있고 실제 savedMaster=0이면 FAILED를 만든다. 같은 raw를 재처리하면 최신성 보호로 skippedStale가 되어 유효 기본 정보가 있어도 실제 DB 변경은 0일 수 있다. 이를 정상 그룹 보존과 맞추기 위해 **succeeded>0 || savedMaster>0 || skippedStale>0**이면 PARTIALLY_PROCESSED를 허용한다.

V127 guard도 기존 saved_master_item_count + skipped_stale_master_count>0을 같은 근거로 인정한다. skippedDeleted는 성공 근거에 포함하지 않는다. 과거 terminal FAILED는 바꾸지 않고 명시 재처리의 새 Job에만 적용한다. 기본 item 오류/기술 실패를 무조건 PARTIAL로 바꾸지 않으며 failed/succeeded item 집계와 실제 저장/skip 집계는 원래 단위를 유지한다.

## 8. MAT-268 호환·운영 인계

| consumer / Backend | 계약 |
|---|---|
| 구 / 구 | 기존 계약 |
| 새 / 구 | request 동일. 기존 상태와 acceptedPair absent/null을 수용 |
| 새 / 새 | partial 상태 쌍·채택 pair·보류 item·부재삭제0을 검산 |
| 구 / 새 | full은 읽지만 partial GET/completion/중복 ingest에서 unknown enum으로 거절. 호환 아님 |

확정 전달 순서는 **MAT-268 호환 소비자 확장 → 모든 실제 worker/bundle의 신 소비자 사용 확인 → MAT-267 Backend 전환**이다. Backend-first를 위한 opt-in mode/API version은 추가하지 않는다. Linear dependency는 계약 설계 의존과 이 운영 순서를 구분해 총괄이 정렬한다.

새 Backend writer와 구 Backend writer의 동시 운영은 안전하지 않다. 구 코드가 APPLIED만 leaf로 읽기 때문이다. 업종 writer/worker 배수와 신버전 쓰기 소유자 확인이 필요하며 소비자 선행만으로 해결되지 않는다. 이는 운영 인계 제약이고 이 계획에서 배포·배수·DAG 실행을 하지 않는다.

부분 결과가 저장된 뒤 구 consumer 또는 구 Backend binary로 단순 rollback하지 않는다. 호환 consumer/writer를 유지하고 운영 승인 아래 신규 업종 작업 정지나 forward fix를 수행한다. 과거 partial/원문/실패를 삭제하거나 APPLIED로 위장해 되돌리지 않는다. 제품 PR의 revert 자체가 DB/운영 rollback 완료라는 뜻은 아니다.

MAT-268은 기존 완료 흐름에서 FULL/PARTIAL을 명시 매핑한다. PARTIAL은 성공 종료 + WARNING + 실제 finalDeferredRelationItemCount를 기록한다. 기본 Airflow 성공 표시만으로 전체/부분을 구분할 수 없으므로 XCom의 completionOutcome과 경고 로그를 함께 해석한다. 새 외부 알림/대시보드/실패 leaf는 이 승인에 포함하지 않는다. BLOCKED/계약 오류/기술 오류 소진은 성공으로 삼키지 않는다.

## 9. 책임·보안·coding steps

- parser: 안전한 그룹 경계/토큰/위치·실패와 정상 관측. DB/live 정책을 소유하지 않는다.
- domain SetPolicy: 순수 Kotlin으로 pair 격리와 full/partial diff, 부재 삭제 허용 여부를 결정한다.
- preparation: 같은 run 기본 이름/완결성/manifest와 정책 입력을 준비한다.
- finalizer/service: replay/revision/잠금·원자 저장을 조합한다.
- port/adapter: 기존 run/실패/관계 저장·조회와 DB 제약을 보장한다. jOOQ Record는 port 밖으로 나가지 않는다.
- HTTP: 기존 internal 권한, DTO/선택 query 형식, I004–I014와 CommonResponse를 유지한다.

실패 조회는 raw/job/run/revision 소속을 검사한다. bound query와 조회 한도를 유지하고 원문·이름·외부 자유문·비밀값을 응답/로그에 복사하지 않는다. 입력에 비례해 관측/실패를 모으고 위치 key로 중복을 합친다. 손상 원문의 추측 복구는 금지한다.

새/의미 변경 production 함수는 .agents/rules/10_code_comments.md에 따라 역할·실패·집계 단위·잠금/동결 이유를 소유 계층의 한국어 KDoc으로 남긴다. 주석 함수별 점검은 implementation self-audit에 포함한다.

구현 내부 순서:
1. DB의 두 컬럼/상태/chain/실패 분리·동결 계약과 migration 검증.
2. 그룹 관측 보존·pair 격리·partial/full 차이 및 순수 테스트.
3. 준비/완료/조회/게시 전 재처리의 v3·집계·잠금·원자성 연결 및 통합 검증.
4. HTTP 신규 count/선택 query와 실제 직렬화 fixture, 구계약 회귀·권한 검증.
5. 승인 계약 대 최종 production diff self-audit(PASS/FAIL/N/A), 모든 FAIL 해결 후 별도 test → review → 총괄 inspect.

이 순서는 구현 전략/step 승인의 자동 기록이 아니다. 별도 implement 대화에서 launcher/check 후 전체 전략과 각 step gate를 적용한다. 중간 DB/parser/HTTP 단계는 따로 배포하는 slice가 아니며 MAT-267 완성 결과가 하나의 PR이다.

## 10. 최소 allowed_files 인계

아래는 이 승인 계약의 구체 경로이며 총괄이 Linear의 allowed_files와 동기화한다. `{a,b}.kt`는 해당 이름 두 파일만을 뜻하며 wildcard 확장이 아니다. 아래 B=`mate-api/src/main/java/kr/co/mate/mate_api`, T=`mate-api/src/test/java/kr/co/mate/mate_api`다.

- `implementation_plan.md`
- 신규 `mate-api/src/main/resources/db/migration/V129__industry_relation_partial_publication.sql`
- `B/application/service/industry/sourcepayload/parser/{NaraIndustryInclusionRelationParser,NaraIndustryInclusionRelation,NaraIndustryMasterPayloadParser,NaraIndustryMasterParsedItem,NaraIndustryMasterItemFailure,NaraIndustryMasterParseErrorCode}.kt`
- `B/domain/industry/IndustryInclusionRelationSetPolicy.kt`
- `B/application/service/industry/sync/{IndustryMasterSyncPreparationService,IndustryMasterSyncCompletionFinalizer,IndustryMasterSyncCompletionService,IndustryMasterSyncRunService}.kt`
- `B/application/service/industry/sourcepayload/{IndustrySourcePayloadIngestionService,IndustrySourcePayloadReprocessingService,IndustrySourcePayloadProcessingQueryService}.kt`
- `B/application/service/industry/sourcepayload/job/{IndustrySourcePayloadJobHandler,IndustrySourcePayloadJobFinalizer}.kt`
- `B/application/port/input/industry/sync/{IndustryMasterSyncRunResult,IndustryMasterSyncRunUseCase,IndustryMasterSyncCompletionUseCase}.kt`
- `B/application/port/input/industry/sourcepayload/IndustrySourcePayloadProcessingQueryUseCase.kt`
- `B/application/port/out/industry/sync/{IndustryMasterSyncRunPort,IndustryMasterSyncPublicationPort}.kt`
- `B/application/port/out/industry/sourcepayload/IndustrySourcePayloadFailurePort.kt`
- `B/adapter/out/persistence/industry/{IndustryMasterSyncRunPersistenceAdapter,IndustryMasterSyncPublicationPersistenceAdapter,IndustrySourcePayloadFailurePersistenceAdapter}.kt`
- `B/adapter/input/web/industry/{IndustryMasterSyncRunController,IndustrySourcePayloadProcessingController}.kt`
- `B/adapter/input/web/industry/response/IndustryMasterSyncRunResponse.kt`
- `T/application/service/industry/sourcepayload/parser/{NaraIndustryInclusionRelationParserTest,NaraIndustryMasterPayloadParserTest}.kt`
- `T/domain/industry/IndustryInclusionRelationSetPolicyTest.kt`
- `T/application/service/industry/sync/{IndustryMasterSyncRunIntegrationTest,IndustryMasterSyncCompletionIntegrationTest,IndustryMasterSyncConcurrencyTest}.kt`
- `T/application/service/industry/sourcepayload/{IndustrySourcePayloadReprocessingIntegrationTest,IndustrySourcePayloadJobFinalizerIntegrationTest,IndustrySourcePayloadJobHandlerTest,IndustrySourcePayloadIngestionServiceTest,IndustrySourcePayloadIngestionServiceIntegrationTest}.kt`
- `T/adapter/input/web/industry/{IndustryMasterSyncRunControllerTest,IndustryMasterSyncWireContractTest,IndustrySourcePayloadProcessingSecurityTest}.kt`
- `T/adapter/out/persistence/industry/{IndustrySourcePayloadCommonJobMigrationTest,IndustryMasterSyncRunMigrationTest}.kt`
- 신규 `T/adapter/out/persistence/industry/IndustryRelationPartialPublicationMigrationTest.kt`
- 신규 `mate-api/src/test/resources/industry-sync/mat267-wire-contract.json`
- `T/application/service/industry/sourcepayload/IndustrySourcePayloadLegacyRecoveryIntegrationTest.kt`
- `.gitattributes` (신규 mat267 fixture 경로의 `-text` 한 줄만)

2026-10-12 총괄이 사용자 일괄 승인에 포함되는 회귀 정합성 변경으로 마지막 테스트 1경로를 Linear에 추가했다(총50). 과거 legacy 행 불변 검증은 유지하고 새 reprocess worker 버전 기대값만 v3로 바꾼다. 49경로라는 이전 설계 전달 기록은 이 추가 전의 검사 결과다.

총괄은 동일 일괄 승인에 포함된 실제 fixture bytes 보존을 위해 .gitattributes 한 경로도 추가했다(최종51). 기존 mat262처럼 mat267의 `-text` 한 규칙만 사용하며 전역 EOL·다른 파일 변환은 하지 않는다. 구현 대화가 최신 Linear 51경로를 직접 대조하고 guard 뒤 적용했다.

기존 공용 fixture는 IndustryMasterSyncRunIntegrationTest.kt의 IndustryMasterSyncIntegrationFixture를 재사용한다. 등록/completion request DTO, 공통 Job 엔진, global security, build 설정, 과거 migration, proxy, 생성 jOOQ 파일, harness, 다른 repository 제품 변경은 범위에 없다. 필요한 추가 경로/더 큰 변경이 발견되면 이유를 좁혀 총괄에 보고한다.

## 11. validation_commands와 위험 검증

repository root에서 다음 명령을 실행한다. wrapper가 mate-api에서 Gradle을 실행한다. 모든 Gradle은 gradle-safe만 사용하고 다른 작업의 lock/process/container를 제거하지 않는다.

```bash
.agents/bin/gradle-safe test --tests '*NaraIndustryInclusionRelationParserTest' --tests '*NaraIndustryMasterPayloadParserTest' --tests '*IndustryInclusionRelationSetPolicyTest'
.agents/bin/gradle-safe migrationTest --tests '*IndustrySourcePayloadCommonJobMigrationTest' --tests '*IndustryMasterSyncRunMigrationTest' --tests '*IndustryRelationPartialPublicationMigrationTest'
.agents/bin/gradle-safe test --tests '*IndustryMasterSync*' --tests '*IndustrySourcePayload*'
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

*MigrationTest는 test에서 제외되어 migrationTest로 실행한다. 마지막 full QC는 inspect 책임이며 각 step에서 반복하지 않는다. 이 설계 대화는 Gradle/Testcontainers를 실행하지 않았다.

필수 검증:
- 같은 item 정상/실패/정상 그룹, 앞·중간·끝 오류, 그룹 경계 손상, 중복 순번의 모든 위치, 두 이름 누락의 field별 실패.
- 교차 page 같은 pair 이름 충돌의 모든 위치, 오류 pair를 정상 중복으로 우회하지 못함, 무관 정상 pair 보존.
- 부분 게시의 부재 비활성화0, 보류 pair 유지, 이름 변경 updated만 집계, unchanged row ID 보존.
- 정상 pair0+보류 BLOCKED, 정상 pair>0/실변경0 PARTIAL, total>0/정상 관계0 FULL 정리.
- worker 실패/종료 Job 불변, 완료 실패 revision 분리, worker 집계/기존 조회 필터, 같은 revision 후속 실패 추가/UPDATE/DELETE 거절.
- 검산 저장 없이 실패만 commit 거절, 다른 raw/job/run/revision 실패 거절, v2→v3 동일 revision 여러 오류 INSERT와 동결, v3→v2 downgrade 거절.
- 부분 terminal 조회/완료 replay/중복 ingest, 새 reprocess I010, 기존 reprocessKey 조회 replay.
- 게시 전 skippedStale 재처리의 PARTIALLY_PROCESSED, 기본 오류/기술 실패의 FAILED 유지와 skippedDeleted 보호.
- 전체→부분→다음 정상 전체의 정리, 이전 partial replay, 같은 baseline의 full/partial sibling I012.
- 준비 후 revision/선택 변경, worker/reprocess/completion 경쟁, 잠금 뒤 source/live 변화, 관계/실패/run/pointer별 실패 주입에서 전부 rollback.
- 기존 V127/V128 데이터 값 보존, 추가 컬럼 null, 기존 APPLIED 고정, 부분 CHECK/동결/unique chain/선택 검증의 직접 SQL 거절.
- 구 3개 wire 상태 호환, partial 필수 집계/상태 쌍/unknown enum·타입 오류, internal 권한과 cursor/size 한도.

test와 review 대화는 구현자의 설명을 정답으로 삼지 않고 실제 diff·DB·HTTP 실행 결과로 독립 판단한다. 설계의 논리 검토를 제품 검증 PASS로 보고하지 않는다.

## 12. 합성 fixture 전달과 최종 인계

MAT-268에는 §2의 표를 확정 계약으로 전달한다. 실제 HTTP 증거는 Backend 구현 후 IndustryMasterSyncWireContractTest의 MockMvc 직렬화 응답에서 생성/대조한 `mat267-wire-contract.json`으로 전달한다.

- fixture는 합성 원문·코드·이름만 사용하고 기존 mat262 fixture/해시는 보존한다.
- 전달 정보는 Backend source commit(미commit이면 exact diff 식별), fixture SHA-256, 생성 테스트명과 응답 case 목록이다. 손으로 작성한 계약 예시는 실제 Backend 직렬화 증거로 부르지 않는다.
- Pipelines는 정확한 fixture bytes를 기존 테스트 파일 안에 포함하고 SHA를 검산하는 최소 포장 경로를 사용할 수 있다. 별도 Pipelines JSON 파일명이나 Docker/CI/allowlist 변경을 Backend 계약으로 강제하지 않는다.
- acceptedRelationPairCount는 consumer 검산용 신규 근거다. 기존 최종 XCom 필드 + 로컬 completionOutcome, 경고의 finalDeferredRelationItemCount라는 승인 결과를 유지한다. 그룹/pair별 raw 상세를 XCom/로그로 전달하지 않는다.

필수 fixture case는 구 v2 3상태/accepted absent·null, v3 FULL·관계0 FULL·pending·basic BLOCKED, 정상+보류 PARTIAL, 변경0 PARTIAL, 정상 pair0 BLOCKED, 모든 worker PROCESSED인 교차 page 충돌, partial GET/completion replay/duplicate ingest, 다음 run의 partial baseline, 검산 실패 조회와 모순 집계·타입 거절이다.

독립 전달 평가:
- **merge 가능**: MAT-267 하나가 관계 부분 게시 결과를 완성하고 MAT-268은 구 Backend도 읽는 별도 repository PR이다. 운영 전환 순서는 §8을 따라야 한다.
- **test/review 가능**: 합성 fixture/실제 HTTP·DB 검증으로 외부 운영 자료 없이 독립 확인한다.
- **rollback 제한 명시**: partial 저장 뒤에는 구 writer/consumer 단순 복귀가 안전하지 않다. 데이터 보존과 호환 writer 유지/forward fix 조건을 §8에 기록했다.

plan 상태는 approved / ready다. 사용자 승인 근거는 §1이며 설계 승인 기록은 workflow approve plan으로 남긴다. 별도 implement 대화는 이 worktree에서 workflow implement/check를 실행하고 이 계획과 실제 Linear 계약을 읽는다. 구현·테스트·리뷰 후 inspect/commit/push/PR은 총괄 소유다.

Wiki 영향 후보는 부분 게시와 다음 정상 회차 정리, worker 실패와 최종 보류의 차이다. 장기 문서 수정 필요 여부는 inspect가 mate-docs의 Wiki Update Check로 최종 판단한다. 이 설계에서는 장기 문서를 수정하지 않았다.

설계 전달 검사: plan의 approved/ready metadata, 변경 파일이 implementation_plan.md 하나임, allowed_files 49경로(기존46/신규3)의 실제 존재·신규 구분과 중복0, git diff --check를 확인했다. 이 증거는 제품 테스트 통과를 뜻하지 않는다. 제품 코드·Gradle·Linear·commit·PR·운영 실행은 별도 담당 단계에 남아 있다.

## 13. 구현 실행 기록

2026-10-12 구현 대화는 Linear의 최신 “합의 범위 안은 일괄 진행” 인간 승인을 읽었다. 이 승인은 §9의 내부 단계에 대한 전체 전략 및 각 step 실행 승인 근거다. 구현자가 직접 적용하며 별도의 단계별 답변 대기는 생략한다. 전략/step 승인 기록, guard, focused validation, complete, 자체 감사는 유지한다. 새로운 기능·테이블·권한·계약 변경이나 commit/push/PR/운영 실행은 포함하지 않는다.

전체 전략 `mat267-approved-b`: 기존 경계를 유지하며 DB → 파서/순수 정책 → application/persistence 연결 → HTTP/fixture의 네 checkpoint로 완성한다. 단순 상태 검사 제거는 이력과 오삭제를 보호하지 못하므로 채택하지 않는다. DB 제약과 실제 응답/트랜잭션 검증을 함께 완료한다.

| Step | 결과·파일 범위 | 불변식·위험 | Focused validation |
|---|---|---|---|
| mat267-db | V129 및 신규 migration test | 두 컬럼, 기존 데이터 보존, worker/final 실패 분리, terminal/chain 동결 | §11 migrationTest 3개 클래스 |
| mat267-policy | 승인 parser 6개·SetPolicy 및 단위 tests | 정상 그룹/모든 위치 보존, pair 전체 격리, 부분 부재삭제0 | §11 parser/policy 3개 클래스 |
| mat267-application | 승인 service/port/adapter 및 관련 tests | v3·revision·replay·잠금 순서·원자 저장 | §11 IndustryMasterSync*/IndustrySourcePayload* tests |
| mat267-wire | 승인 controller/DTO·wire/security tests·합성 fixture | 신규 count null 포함, 선택 검산 조회·권한, 실제 직렬화 증거 | wire/controller/security focused tests |

`mat267-db` 상세: 기존 status/parser CHECK와 publication/immutable trigger를 확장한다. 완료 실패는 current terminal Job과 raw를 확인하고 검산 revision에 귀속시킨다. 검산 저장·완료 실패 distinct item 수는 deferred trigger로 같은 commit에서 대조한다. migration test는 구 스키마에서 만든 합성 이력을 보존하고 직접 SQL 위반을 거절하는지 확인한다.

검증 환경: Java 21 경로를 명시했다. 최초 sandbox 실행은 Gradle 캐시 쓰기 권한에서 실패하여 도구 승인 경로로 재실행했다. 초기 Kotlin 2GB heap 포화를 확인했으며 살아 있는 실행/공통 lock은 유지한다. 이후 모든 focused 명령에는 기존 승인 옵션 `-Pkotlin.daemon.jvmargs=-Xmx4g`를 사용한다. 최초 실행은 코드 실패와 구분해 기록한다.

환경 복구: 사용자가 총괄에서 “현재 검증만 취소 후 재실행”을 명시 승인했다. 세션 17437 / wrapper 17471 / Gradle 17482·17497 / Kotlin 18142의 MAT-267 소유와 경로를 확인했다. wrapper 정상 취소(exit 130) 후 남은 해당 Kotlin 자식만 TERM으로 정상 종료했고 모든 관련 PID 종료·lock FD 없음·현재 Backend 테스트 container 없음(다른 Pipelines container 보존)을 확인했다. 기존 helper의 파일/부모/ACL 검증과 배타 flock 아래 정확한 마지막 MAT-267 active 기록을 대조하여 대응 idle만 append+fsync했다. 과거 journal과 영구 inode는 보존했다. 그 뒤 세션 34721로 Java21/4GB migration focused 검증을 재실행했다. 코드 오류를 숨긴 재시도가 아니라 GC 포화에 대한 승인된 환경 복구다.

`mat267-db` 완료: V129와 신규 migration test, 실행 기록만 변경했다. 최초 4GB 실행에서 22개 중 1개가 예외 문자열에 SQLSTATE가 포함된다고 가정한 assertion 때문에 실패했다. 실제 PostgreSQL은 잘못된 revision을 거절했으며 assertion을 SQLException.sqlState=23514 직접 검증으로 강화했다. 동일 3개 클래스 재실행은 22 tests / 0 failures, BUILD SUCCESSFUL(43s), 세션 45813이다. 기존 V127/V128 수정0, 새 테이블0, 추가 컬럼2다. published raw의 새 link도 금지해 revision 동결을 보장하며 Job→raw 잠금 뒤 run은 잠금 없이 읽어 역순 잠금을 만들지 않는다.

`mat267-policy` 상세: 그룹 경계를 먼저 검사하고 해석 가능한 각 그룹을 독립 판정한다. pair 대표값과 모든 정상 위치를 분리하고 실패 위치에는 식별 가능한 pair만 추가한다. 같은 순번의 모든 그룹과 같은 pair의 모든 충돌을 격리한다. 순수 정책은 정상 pair의 변경만 만들며 보류가 한 건이라도 있으면 부재 삭제를 비운다. 이 단계는 파서/정책 3개 focused test로 확인한다. 승인 근거는 위 최신 일괄 승인이다.

`mat267-policy` 완료: 파서 21 + payload 14 + 순수 정책 8 = 43 tests / failures 0 / errors 0 (2026-10-12 10:21 UTC XML). 공개 parse/compare/factory 계약, 내부 groups/fail/name의 경계·고정 오류·이름 보완 의미를 점검했다. 모든 관측 위치와 실패 pair를 파서가 만들고 관계 집합 정책이 격리·차이를 결정하므로 DB/HTTP 책임은 포함하지 않는다. 대표 위치는 실제 첫 관측 순번을 유지한다. 기존 첫 위치 map의 제거는 application이 새 관측 목록을 사용하게 되는 다음 checkpoint에서 함께 한다.

`mat267-application` 상세: 승인된 service/port/persistence 및 기존 통합 테스트 안에서 v3 worker/final 검산, full/partial 단일 chain과 terminal replay, current revision 실패 조회, 원자 저장을 연결한다. parser의 첫 위치 전용 map은 전체 위치 목록으로 교체한다. 잠금은 V59→run→선택 Job→raw→source→관계를 유지하고 무거운 파싱은 TX 밖에서 수행한다. 저장 경계별 rollback과 독립 정상 pair 보존을 실제 PostgreSQL로 검증한다. 승인 근거는 위 최신 일괄 승인이다.

application 첫 회귀는 96 tests 중 변경 계약의 옛 기대값 4건이 실패했다(삭제 이력 미상 pair만 보류, stale 기본 정보의 worker 부분 성공 2건, 새 복구 worker v3 1건). 생산 로직을 약화하지 않고 승인 계약의 기대값으로 갱신했다. 신규 통합 assertion은 Kotlin/AssertJ overload 모호성 때문에 compile 실패하여 단일 목록·필드 직접 비교로 바꿨다. 총괄 전달 뒤 Linear 최신 allowed_files 50경로를 직접 재조회했다. LegacyRecoveryIntegrationTest 추가가 기존 일괄 승인에 포함된다는 근거로 현행 step에서 수정하며 별도 답변 대기를 해제했다.

`mat267-application` 완료: 신규 rollback 검증 SQL의 dollar quote 작성 오류를 바로잡은 focused 재검증은 52/0, 전체 업종 동기화·파서·정책 묶음은 151 tests / 0 failures / 0 errors / 0 skipped, BUILD SUCCESSFUL(2m15s), 세션54158이다. 이 숫자에는 자동 실행 architecture 검증19개가 포함된다. Job/worker 이력은 보존하고 최종 실패를 별도 revision에 추가하며 정상 pair만 게시한다. 새 v2 worker 거절, skippedStale 재처리의 부분 성공과 skippedDeleted 보호, 실패/run/pointer 저장 오류 전부 rollback, full/partial sibling 경합, 부분 게시 뒤 replay/후속 baseline을 실제 DB에서 확인했다. 각 production 타입의 파싱·순수 정책·TX 조율·SQL 책임과 함수 주석을 읽고 소유 port 계약을 갱신했다. 범위 밖 파일/생성 코드/공통 Job 변경0이다.

`mat267-wire` 상세: 승인 DTO·controller·wire/security tests와 신규 합성 fixture에서 acceptedRelationPairCount의 항상 존재하는 nullable 키, 선택 validationRevision의 엄격한 비음수 정수 binding, 기존 cursor/권한을 검증한다. 기존 mat262 fixture는 수정하지 않는다. 신규 fixture의 cases는 실제 MockMvc 응답이며 consumer 호환/거절 예시는 별도 derived 표시를 둔다. 실제 DB/HTTP 경계까지 검증한 뒤 정확한 source/fixture hash를 인계한다. 승인 근거는 위 일괄 승인이다.

`mat267-wire` 완료: 실제 MockMvc cases40, derived 구 3상태 absent/null 호환6, derived consumer 거절14를 새 fixture에 저장했다. 신규 count는 모든 GET/completion에서 명시 null을 포함하며 원문/토큰을 반환하지 않는다. 구 v2 BLOCKED/APPLIED 저장 상태도 실제 serializer로 읽고 v2 검산 실패 조회는 I004다. HTTP focused 31 tests / 0 failures, BUILD SUCCESSFUL(1m20s), 세션22545. 생성 테스트를 Jackson3 API에 맞추고 기존 ingest URI를 사용하도록 수정했다. 합성 v2 빈 회차의 totalCount0을 반영한 뒤, 내부 JsonNode 숫자 타입 차이에 영향받지 않도록 실제 UTF-8 직렬화 bytes를 엄격히 비교한다. 최초 생성의 기준 파일 부재와 합성 이력 값 갱신은 fixture 생성 과정이며 최종 불일치는 없다.

`mat267-audit` 상세: 전체 변경 타입의 책임·함수 주석을 재검토하고 Preparation의 고정 조건 오류 계약, payload 기본 필드 변환 이유, 변경 Kotlin의 긴 줄을 정리한다. 동작·의존성 추가는 없으며 마지막 focused 묶음과 migration 검증을 실행한다. 새 fixture의 줄바꿈 변환 방지용 .gitattributes 1줄은 허용 경로 추가 확인 전까지 보류한다. 본 감사 checkpoint도 기존 구현·검증 일괄 승인에 포함된다.

fixture 범위 확인 완료: 총괄이 기존 사용자 일괄 승인에 포함된 포장 정합성 변경으로 .gitattributes를 Linear에 추가했다. 최신 issue의 51경로를 직접 확인한 뒤 현재 audit guard를 통과하고 신규 fixture 규칙 한 줄만 적용했다. 별도 사용자 답변 대기는 해제했다.

## 14. 최종 검증과 implementation self-audit

`mat267-audit` 최종 검증(2026-10-12):

| 검증 | 결과 | 실행 근거 |
|---|---|---|
| 업종 동기화·원문 처리·파서·순수 정책 focused 묶음 | PASS: 153 tests / failures 0 / errors 0 / skipped 0 | 세션72075, BUILD SUCCESSFUL(2m32s). Architecture 19개 포함 |
| V127/V128 회귀 + V129 migration 3개 클래스 | PASS: 22 tests / failures 0 / errors 0 / skipped 0 | 세션21231. 최신 XML 2026-10-12 11:04:26 UTC, 7+3+12개. wrapper의 대응 idle 기록 확인 |
| 실제 HTTP fixture bytes | PASS | 생성 테스트가 포함된 위 153개 실행. 기준 fixture와 build/generated-fixtures 출력 54,038 bytes 동일 |
| 변경 Kotlin 스타일 | PASS | 기존 cached ktlint1.4.1 표준 rule set, 변경 Kotlin41개 LF 정규화 읽기 결과 오류0. 원본 CRLF와 build 설정은 유지 |
| 변경 범위 | PASS | 최신 Linear allowed_files51 중 실제45. V127/V128 및 기존 mat262 fixture diff0, 새 table0/column2/migration1 |

모든 Gradle 검증은 worktree root의 `.agents/bin/gradle-safe`를 통해 Java21 및 `-Pkotlin.daemon.jvmargs=-Xmx4g`로 실행했다. 마지막 focused 묶음의 실제 명령은 다음과 같다.

```bash
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe test --tests '*IndustryMasterSync*' --tests '*IndustrySourcePayload*' --tests '*NaraIndustryInclusionRelationParserTest' --tests '*NaraIndustryMasterPayloadParserTest' --tests '*IndustryInclusionRelationSetPolicyTest' -Pkotlin.daemon.jvmargs=-Xmx4g
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe migrationTest --tests '*IndustrySourcePayloadCommonJobMigrationTest' --tests '*IndustryMasterSyncRunMigrationTest' --tests '*IndustryRelationPartialPublicationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

승인된 B 계약과 최종 production diff의 자체 감사 결과는 다음과 같다. 별도 test matrix나 review의 결론을 대신하지 않는다.

| 감사 영역 | 결과 | 근거 |
|---|---|---|
| Approved contract | PASS | §2–7과 parser/domain/preparation/finalizer/V129/HTTP를 대조했다. 정상 pair 게시, 보류 시 회차 전체 부재 삭제0, terminal 동결·다음 baseline, v3·집계·선택 실패 조회가 연결된다. |
| Scope | PASS | 최신 Linear51경로 중 실제45경로만 변경했다. 신규 table0/column2/migration1. V127/V128·공통 Job·build·생성 jOOQ·다른 repository·운영 변경0. .gitattributes는 mat267 -text 한 줄이다. |
| Responsibilities | PASS | parser는 그룹/위치, domain은 pair 격리/차이, preparation은 같은 회차 검산/저장 모델 변환, finalizer는 잠금/원자 확정, adapter는 SQL, controller는 binding/직렬화만 소유한다. |
| Dependency direction | PASS | 도메인은 Spring/jOOQ에 의존하지 않는다. HTTP→input port, service→output port, persistence→output port 구현 방향을 유지한다. 기존 architecture 검증19개가 함께 통과했다. |
| Data and invariants | PASS | accepted는 고유 방향 pair, deferred는 distinct(raw,item), resolved는 실제 보완 토큰이다. 부분→deactivated0, updated의 옛 행 종료는 deactivated 집계에서 제외, unknown은 null이다. V129 CHECK/불변 trigger/단일 successor/deferred evidence 검산과 실제 DB 결과가 일치한다. |
| Failure and lifecycle | PASS | V59→run→선택 Job→raw→source→관계 순서, TX 밖 파싱, 선택 변경 I011, baseline I012, 새 재처리 I010, 기존 key replay를 유지한다. 관계/최종 실패/run/pointer 저장 실패가 모두 rollback되며 worker 및 구 검산 이력은 보존된다. |
| External and framework contract | PASS | 실제 PostgreSQL/Flyway와 MockMvc를 사용했다. 새 DTO의 항상 존재하는 nullable count, strict query Long, 기존 권한/cursor/size, v2 null 이력, actual HTTP40건을 UTF-8 bytes로 대조했다. 파생 호환/거절 사례는 실제 응답으로 표시하지 않는다. |
| Function documentation | PASS | 10_code_comments 전체 및 comment-function-contract/rule-ownership/flow/audit를 적용했다. 아래 함수별 근거와 같이 public 계약은 한국어 입력/반환/실패 의미를, 내부 파싱·상태·잠금은 이유를 소유 위치에 남겼다. |
| Maintainability | PASS | 기존 parser/service/port/adapter 경계를 확장했다. firstGroupIndex map은 모든 관측 위치 목록으로 교체했으며 새 플랫폼·일반화 계층·테이블을 만들지 않았다. 변경 Kotlin41개를 Git 저장과 같은 LF로 읽어 ktlint1.4.1 표준 규칙 오류0을 확인했고 원본 CRLF는 바꾸지 않았다. |
| Validation integrity | PASS | 실패 기대값은 승인된 v3/부분 반영 계약에 맞춰 수정했다. 실제 synthetic DB/HTTP 실행을 사용하고 예외 문자열 대신 SQLSTATE, 관계 row identity, 저장 단계별 rollback, byte 동등성을 검증한다. 전체 QC와 독립 test/review를 수행했다고 표시하지 않는다. |
| Residual risk | PASS | 미해결 구현 FAIL 없음. full clean build/coverage 최종 QC와 독립 test/review는 담당 대화 소유다. 운영 실행 없음. 부분 이력 저장 뒤 구 writer/consumer 단순 복귀 제한과 소비자 선행 전환 조건은 §8에 유지했다. Wiki 필요성은 inspect가 결정한다. |

주요 근거 위치는 parser의 `NaraIndustryInclusionRelationParser.kt`/`NaraIndustryMasterPayloadParser.kt`, domain의 `IndustryInclusionRelationSetPolicy.kt`, sync의 `IndustryMasterSyncPreparationService.kt`/`IndustryMasterSyncCompletionFinalizer.kt`, revision 조회의 `IndustrySourcePayloadProcessingQueryService.kt`, DB의 `V129__industry_relation_partial_publication.sql`이다. 실행 근거는 `IndustryMasterSyncCompletionIntegrationTest` 23개, `IndustryMasterSyncConcurrencyTest` 7개, `IndustryRelationPartialPublicationMigrationTest` 7개, `IndustryMasterSyncWireContractTest` 2개를 포함한 위 XML 결과다.

### 함수별 주석 감사

`.agents/rules/10_code_comments.md` 전체의 `comment-function-contract`, `comment-rule-ownership`, `comment-flow`, `comment-audit` 기준을 적용했다. 변경 production 타입의 함수 전체를 살폈으며, 동일 계약 override와 의미가 바뀌지 않은 단순 helper는 소유 계약 또는 N/A 근거를 아래에 명시한다. 테스트 함수는 production 공개 계약 주석 의무의 대상이 아니며 테스트 이름과 assertion으로 검증 목적을 드러낸다.

| 함수·대상 | 결과 | 소유 계약·점검 근거 |
|---|---|---|
| NaraIndustryInclusionRelationParser.parse / groups / local fail / local name | PASS | parse의 입력·빈 관계·전체 경계 손상·보완 토큰 의미를 KDoc으로 명시한다. groups의 null과 fail의 고정 분류/pair 격리, name의 보완 근거와 실패 그룹에서도 토큰 수를 보존하는 이유를 가까이 설명한다. |
| NaraIndustryMasterPayloadParser.parse / parseItems / toParsedItem | PASS | public parse는 원문/같은 회차 사전/구조화된 결과 계약을 갖는다. parseItems는 기본 중복 거절과 모든 정상 그룹 위치 보존을, toParsedItem은 비활성 N/ETC 기본값을 소유한다. |
| IndustryInclusionRelationSetPolicy.compare | PASS | 여섯 입력과 blocked/empty/null 의미, 대표 위치 순서, 실패 pair 우회 금지, 부분 부재 삭제0과 updated 집계 단위를 순수 정책에 둔다. |
| IndustryMasterSyncPreparationService.prepare / industryManifestDigest | PASS | 페이지 완결성→허용 사전→관계/오류→live 대조 순서, TX 밖 준비, I004/I006/I011을 설명한다. internal manifest 함수는 v3 검산과 각 worker 선택의 hash 의미를 설명한다. |
| IndustryMasterSyncCompletionFinalizer.finalize / snapshot | PASS | 입력·replay·반환·I011/I012/I014/rollback 계약과 잠금/원자 저장 순서를 명시한다. private snapshot은 같은 TX의 저장 결과 재조회 의미를 설명한다. |
| IndustryMasterSyncCompletionUseCase.complete / IndustryMasterSyncCompletionService.complete | PASS | input port가 전체/부분 terminal 우선 replay, 같은 revision v3 BLOCKED, 새 회차 회복과 오류를 소유한다. override는 동일 계약을 구현하므로 반복 KDoc을 생략하고 응답 유실 재요청 이유만 남긴다. |
| IndustryMasterSyncRunUseCase.register / get; IndustryMasterSyncRunService.register / get / toSyncRunResult | PASS | input port가 전체·부분 baseline과 저장 결과/낡은 BLOCKED 의미를 소유한다. register/get override는 그대로 준수한다. internal mapper는 과거 검산 무효화와 null 의미를 설명한다. |
| IndustryMasterSyncRunPort.latestAppliedRunId / saveValidation / selectPublishedJobs | PASS | 단일 전체·부분 leaf, 검산 동결, 같은 TX 선택 고정의 입력/반환/실패를 port 계약에 둔다. |
| IndustryMasterSyncRunPersistenceAdapter.latestAppliedRunId / saveValidation / toRun | PASS | 두 override는 port 계약을 구현한다. 단일 leaf SQL, nonterminal UPDATE 조건/변경 행수, nullable DB CHECK 값을 읽는 private mapper 주석이 그 수단을 설명한다. |
| IndustryMasterSyncPublicationPort.inspect / IndustryMasterSyncPublicationPersistenceAdapter.inspect | PASS | port가 전체·부분 ancestor와 missing/deleted source, lock 선택을 정의한다. adapter는 코드순 잠금·최신 삭제 근거 SQL을 설명하며 판정은 domain 결과에 맡긴다. |
| IndustrySourcePayloadFailurePort.save / find; IndustrySourcePayloadFailurePersistenceAdapter.save / find | PASS | port가 null=worker/non-null=최종 검산, 불변성·TX·빈 목록·201행 한도를 정의한다. override는 bound revision 조건과 immutable trigger/unique index로 보장하므로 계약 반복을 생략한다. |
| IndustrySourcePayloadProcessingQueryUseCase.failures / IndustrySourcePayloadProcessingQueryService.failures | PASS | input port가 귀속·v2·현재 revision·과거 Job 및 I004/I007/I008/I011을 소유한다. 구현은 동일 읽기 snapshot에서 귀속 확인 뒤 검산을 선택하는 순서만 설명한다. |
| IndustrySourcePayloadIngestionService.ingest / existing / publicationStatus | PASS | 기존 ingestion input port의 모든 같은 key 재전송 계약을 유지하며 게시 동결은 sync completion 계약을 따른다. override KDoc을 반복하지 않는다. private existing은 고정 identity/표시 날짜, publicationStatus는 낡은 검산의 무효화를 설명한다. |
| IndustrySourcePayloadReprocessingService.reprocess / replay | PASS | 기존 reprocessing input port가 게시 완료의 거절과 같은 key 재요청 결과를 소유한다. v3는 새 link의 내부 계약이며 기존 이력을 바꾸지 않는다. replay의 추가 Job 잠금 금지 이유를 유지한다. |
| IndustrySourcePayloadJobHandler.prepare / IndustrySourcePayloadJobFinalizer.finalize | PASS | handler는 application-owned 공통 prepare 계약을 준수하고 지원하지 않는 구버전의 명시 복구 이유를 구현 주석에 둔다. finalize는 public 입력/반환/실패 계약 및 stale 기본 정보는 근거지만 deleted skip은 근거가 아니라는 상태 판단 이유를 설명한다. |
| IndustrySourcePayloadProcessingQueryService.get | PASS | 기존 query input port의 현재 상태 조회 계약을 그대로 구현한다. 전체·부분 공개 상태 계산은 sync result mapper와 그 소유 port 계약을 재사용한다. |
| IndustryMasterSyncRunController.get / complete; IndustryMasterSyncRunResult.toResponse | PASS | HTTP 200/nullable 키와 body binding만 adapter KDoc에 둔다. public extension은 receiver와 반환 의미를 명시한다. 게시 판단은 input port가 소유한다. |
| IndustrySourcePayloadProcessingController.failures | PASS | 각 HTTP 입력·default/범위·nullable cursor 반환·I004/400 binding 실패를 KDoc으로 명시한다. query에 보낼 번호만 엄격히 해석하고 검산 귀속 정책은 service/port에 둔다. |
| NaraIndustryInclusionRelationParseResult.success / failure | PASS | 기존 public factory의 입력과 정상 empty/실패 반환 계약을 유지한다. 새 관측 위치를 임의로 합성하지 않는다. |
| 새/변경 result·record·enum 및 isPublished property | PASS | accepted null/고유 방향 pair, 모든 관측 위치, 실패 pair, revision과 집계 단위를 해당 모델 KDoc/필드 주석에 기록했다. property accessor는 명시 함수 의무 대상이 아니다. |
| Preparation.conflict; CompletionFinalizer.conflict / invalid; persistence adapter.invalid; JobFinalizer.invalid; JobHandler.invalid | N/A | 한 줄의 고정 업무 오류 생성 helper이며 각 호출 경계에 실패 계약이 있다. 정책·I/O·상태 전이가 없는 단순 helper라 동일 문장의 KDoc을 복제하지 않는다. |
| 그 외 변경 타입의 기존 함수: RunPort.lockPublicationGuard/findByProducerKey/findById/insert/setMetadata/snapshot/pages, RunAdapter 동명 override 및 local count, PublicationPort.apply/PublicationAdapter.apply | N/A | 함수의 호출 의미/계산은 바꾸지 않았다. 기존 port KDoc·override 위임 근거·SQL 잠금/행수 검사를 전체 타입 검토에서 확인했다. 신규 정책은 compare/preparation이 소유한다. |
| 그 외 기존 함수: QueryUseCase.get, SourceProcessingController.get/reprocess, SyncRunController.register, Handler.finalize/safely | N/A | 변경하지 않은 공개 경계는 기존 한국어 계약 또는 application interface 계약을 유지한다. safely의 오류·원인 예외 차단 이유도 유지했다. |
| PayloadParser의 기존 local fail / extractItems / fieldText / textOrNull / toNaraDateTimeOrNull / batchFailure | N/A | 이번 의미 변경이 없는 helper다. extractItems와 날짜는 null/추정 금지 주석이 있고, 나머지는 고정 위치 실패 생성 또는 명확한 field/null mapper여서 번역식 주석을 추가하지 않는다. |
| V129: prevent_industry_published_attempt / preserve_industry_sync_run / preserve_industry_run_payload / verify_industry_run_publication / verify_industry_job_link / preserve_industry_failure_history / verify_industry_validation_evidence | PASS | 새 컬럼·constraint의 의미, 게시 이후 revision 동결, Job→raw/역순 run 잠금 금지, worker/final 집계 분리, 같은 commit의 revision·distinct item 검산 이유를 SQL 주석과 해당 trigger에 둔다. |

결과: 11개 감사 영역 PASS, 미해결 FAIL 0. 독립 test/review, full clean build/coverage 최종 QC, Wiki Update Check 및 inspect/commit/push/PR은 총괄과 해당 별도 대화 소유다. 이 구현 대화는 운영 작업과 외부 상태 변경을 수행하지 않았다.

## 15. MAT-268에 전달할 실제 fixture와 소스 식별

- worktree: `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat267`
- branch: `codex/MAT-267-industry-relation-partial`
- base commit: `3362b72962a2d8757fafd7565aad48bc3cfcfee6`
- fixture: `mate-api/src/test/resources/industry-sync/mat267-wire-contract.json`
- 실제 생성/동등성 검증: `IndustryMasterSyncWireContractTest.actualPartialHttpSerializationMatchesMat267Fixture`
- fixture 크기: 54038 bytes
- fixture SHA-256: `e6b0318b9c47fce24c1816b0d002546c6710977874d38bfc7bde780f1aa0e834`
- 기존 mat262 fixture SHA-256(불변): `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`
- 미commit source bundle SHA-256(독립 test 완료 후): `cf149fc98d3c061b1747261b0ca5e5618df3ddc32efc0c1ccdf59438ac102b7a` (43개 변경/신규 `mate-api/src/` 파일 포함; 구현 단계 식별자와의 관계는 §16)

source bundle은 HEAD와 실제 working-tree 파일 bytes를 결합한다. 신규 migration/test/fixture도 포함하며 plan과 .gitattributes는 제외한다. 재현 절차는 아래와 같다. 최종 plan/.gitattributes까지 포함한 전체 변경 식별자는 자체 hash 순환을 피하기 위해 최종 인계 메시지에 별도로 기록한다.

```python
from pathlib import Path
from hashlib import sha256
from subprocess import check_output, DEVNULL

def git(*args):
    return check_output(["git", *args], stderr=DEVNULL).decode().splitlines()

base = git("rev-parse", "HEAD")[0]
paths = sorted(set(git("diff", "--name-only") + git("ls-files", "--others", "--exclude-standard")))
source = [path for path in paths if path.startswith("mate-api/src/")]
manifest = base + "\n" + "".join(
    path + "\0" + sha256(Path(path).read_bytes()).hexdigest() + "\n"
    for path in source
)
print(sha256(manifest.encode()).hexdigest())
```

`cases`의 40개는 실제 MockMvc 응답이다. `compatibilityCases` 6개는 구 3개 상태의 accepted absent/null 호환 예시이며, `rejectionCases` 14개는 잘못된 consumer 입력의 파생 예시다. 파생 예시는 실제 Backend 응답으로 주장하지 않는다. 모두 합성 코드/이름/원문만 사용했다.

실제 응답 case 목록:

- `full_register`
- `v3_initial`
- `v3_full`
- `zero_register`
- `v3_zero_relation_full`
- `pending_register`
- `v3_pending`
- `basic_register`
- `v3_basic_blocked`
- `partial_register`
- `partial_ingest`
- `v3_partial`
- `partial_get`
- `partial_replay`
- `partial_duplicate_ingest`
- `worker_failures`
- `validation_failures`
- `wrong_validation_revision`
- `invalid_validation_revision`
- `failure_size_limit`
- `invalid_failure_cursor`
- `validation_requires_internal_auth`
- `unchanged_register`
- `v3_unchanged_partial`
- `relations_blocked_register`
- `v3_zero_accepted_blocked`
- `blocked_revision_replay`
- `conflict_register`
- `all_workers_processed_cross_page_conflict`
- `conflict_failures_first`
- `conflict_failures_next`
- `foreign_job_failure_error`
- `next_partial_baseline_register`
- `legacy_blocked_register`
- `legacy_v2_blocked_null`
- `legacy_v2_validation_query_error`
- `legacy_full_register`
- `legacy_v2_applied_null`
- `legacy_v2_applied_replay`
- `unlinked_validation_query_error`

MAT-268은 위 exact fixture bytes와 SHA를 사용해 소비자 연동을 검증할 수 있다. Backend 동작 변경은 §2–8의 승인 계약을 따르며, 소비자 선행 전환 및 partial 저장 이후 구 writer/consumer 복귀 제한은 그대로 유효하다.

## 16. 독립 test workflow — MAT-267

### 승인과 matrix

2026-10-12 KST test 대화는 전용 worktree의 launcher/refresh-rules/check, Linear 최신 allowed_files 51개, 승인 계약, 실제 production/test/SQL diff를 독립 확인했다. Linear는 In Progress다. §14는 구현자의 증거이며 이 절의 독립 실행과 구분한다. 사용자의 “합의 범위 안은 일괄 진행”을 근거로 `approve matrix mat267-independent-tests`와 같은 label의 edit guard를 실행했다. 단계별 재질문 없이 승인된 테스트 보강·실행만 수행한다.

| Matrix / 위험 | 독립 판정에 사용할 assertion과 반례 | 논리 그룹 / focused 실행 |
|---|---|---|
| T1 P0 관계 격리·방향·집계 | 기존 parser/domain의 정상 이웃, 중복 순번, 모든 위치 충돌, distinct(raw,item), DB 중복 active 차단을 대조한다. 추가: A→B 오류가 B→A를 보류하지 않으며 동일 pair 반복은 accepted 1이다. | G1 순수 정책; `test --tests '*IndustryInclusionRelationSetPolicyTest' --tests '*NaraIndustryInclusionRelationParserTest' --tests '*NaraIndustryMasterPayloadParserTest'` |
| T2 P0 다중 페이지·이름 근거 | cross-page conflict와 정상 중복 우회 금지, 같은 회차만 이름 보완, 정상 기본0/관계0/accepted0 차이를 실제 DB로 검증한다. 추가: 경계 파손 item의 group=null 오류를 최종 저장하면서 다른 page 정상 pair를 반영한다. | G2 `test --tests '*IndustryMasterSyncCompletionIntegrationTest' --tests '*IndustryMasterSyncConcurrencyTest'` |
| T3 P0 부분 회차·다음 전체·replay | 변경0 partial, 부분 부재삭제0, 다음 full 정리, stale expected replay를 검증한다. 다음 full 뒤 old partial replay가 live를 재생성하지 않는 assertion을 보강한다. | G2 |
| T4 P0 worker/검산 이력·소속 | worker job/link/실패 전체 row 불변, 완료 오류 분리, BLOCKED 새 revision, foreign job/revision 오류, 기존 key replay/I010을 검증한다. | G2 + G3 |
| T5 P0 race·rollback | 기존 DB blocker 관측이 있는 reprocess 선행 race, full/partial sibling I012, 동일 partial 단일 게시, 4개 저장 경계 rollback. 추가: source가 아닌 live 관계만 준비 후 바뀌어도 I011과 final 오류0·pointer0을 증명한다. | G2 |
| T6 P0 migration | 새 table0/column2, v2 보존, partial CHECK/chain/불변, final 오류 scope/item/job/revision와 commit summary를 V129 실제 PostgreSQL로 검증한다. | G3 `migrationTest --tests '*IndustryRelationPartialPublicationMigrationTest'` |
| T7 P1 HTTP·구호환·권한·limit | 실제 MockMvc40/파생 호환6/거절14 구분, accepted nullable 키, v2 replay, validationRevision 엄격 binding, cursor와 권한·size 경계를 검증한다. fixture bytes/hash를 그대로 비교한다. | G3 `test --tests '*IndustryMasterSyncWireContractTest' --tests '*IndustrySourcePayloadProcessingSecurityTest'` |

모든 명령은 worktree root `.agents/bin/gradle-safe`, 지정 Java21, `-Pkotlin.daemon.jvmargs=-Xmx4g`를 사용한다. full clean build/coverage는 inspect 책임이다. 운영·구신 writer overlap·Pipelines 자체 실행은 이 matrix 범위가 아니다.

### G1 실행과 QA

- G1 PASS: 파서35 + 정책9 + 자동 포함 Architecture19 = 63 tests, failures/errors/skipped 0. 실행 세션55815, `BUILD SUCCESSFUL in 45s`.
- 최초 sandbox 실행은 Gradle wrapper cache `.lck` 접근의 `Operation not permitted`로 테스트 시작 전 종료했다. diagnose/error-recovery로 환경 권한 문제로 분류했다(제품/테스트 결함 아님; 대안인 컴파일 메모리 문제는 컴파일 미시작으로 배제). 같은 gradle-safe 명령을 승인된 권한으로 재실행해 통과했으며 lock/process/container를 변경하지 않았다.
- QA PASS: 새 순수 정책 반례는 반대 방향의 독립성, 고유 pair 집계, 실제 첫 group의 sequence=9, 부분 회차 기존 행 보존을 값으로 검증한다. mock 없이 실제 정책을 호출하며 unordered key·중복 집계·부재삭제 회귀를 각각 검출한다.
- G2 상세: 두 기존 DB 테스트 클래스에서 구조 파손의 null group 최종 오류/정상 page 유지, live 이름만 변경된 준비 snapshot 거절을 추가한다. 기존 partial→full→old replay 및 저장 실패 테스트는 job/link/worker failure/전체 관계 row snapshot assertion으로 강화한다. 허용된 테스트 범위 안이며 제품 소스와 fixture는 수정하지 않는다.

### G2 실행과 QA

- G2 PASS: 세션75431, `BUILD SUCCESSFUL in 1m 31s`. 두 신규 테스트와 기존 completion/concurrency의 실행 수는 최종 evidence 표에 XML 기준으로 기록한다.
- QA finding(테스트 공백, 수정 완료): 기존 `sourceOrLiveChangeAfterPreparationFailsWithoutSavingPartialValidation`은 source 삭제만 재현했다. 별도 live 이름 변경 반례는 준비 뒤 실제 저장 상태가 달라지면 I011, 검산 실패 신규행0, 게시 pointer0, 외부 변경 그대로 보존됨을 증명했다.
- QA finding(테스트 공백, 수정 완료): 기존 next full 뒤 old partial replay는 응답만 비교했고 rollback은 active ID만 비교했다. 전체 관계 row snapshot으로 숨은 이력 추가/수정도 검출하도록 강화했다. worker job/link/worker failure의 모든 DB 컬럼도 부분 게시 전후 같음을 확인했다.
- 새 구조 파손 반례는 실제 parser→worker→완료 검산→PostgreSQL→조회 경계를 지나 null group의 정확한 분류와 별도 failure ID를 확인했다. 다른 페이지의 정상 관계와 provenance를 검증한다. 테스트 대상 mock 없음, 합성 원문만 사용, 기존 공유 DB reset/Clock 유지. 제품 결함은 발견하지 않았다.
- G3 상세: 기존 V129 migration 클래스만 별도 migrationTest로 재실행하고, 이어 실제 HTTP fixture/security 두 클래스만 실행한다. V127/V128 직접 재실행은 구현 단계의 22개 성공 증거와 migration 코드 불변을 인용하며 중복하지 않는다.

### 최종 실행 evidence와 QA

| 실행 | 실제 명령의 test 선택 | XML tests | 실패/오류/skip | 실행 증거 |
|---|---|---:|---|---|
| G1 | parser2 + relation set policy | 63 = 21+14+9+Architecture19 | 0/0/0 | 세션55815, 45s |
| G2 | completion integration + concurrency | 51 = 24+8+Architecture19 | 0/0/0 | 세션75431, 1m31s |
| G3 migration | V129 partial migration | 7 | 0/0/0 | 세션70927, 32s |
| G3 HTTP | actual wire + processing security | 27 = 2+6+Architecture19 | 0/0/0 | 세션62868, 1m9s |

모두 BUILD SUCCESSFUL이다. 총 148 test 실행이며 Architecture19가 일반 test의 각 실행에 자동 포함되므로 **고유 test는 110개**다. 이 수에 실제 MockMvc 응답 case40이나 파생 fixture 예시20을 별도 테스트처럼 더하지 않았다. 각 단계 XML을 다음 task가 덮어쓰기 전에 직접 읽어 기록했다. 최신 일반 test XML은 G3 HTTP, migrationTest XML은 V129 7개를 가리킨다.

실행한 전체 명령:

```bash
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe test --tests '*IndustryInclusionRelationSetPolicyTest' --tests '*NaraIndustryInclusionRelationParserTest' --tests '*NaraIndustryMasterPayloadParserTest' -Pkotlin.daemon.jvmargs=-Xmx4g
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe test --tests '*IndustryMasterSyncCompletionIntegrationTest' --tests '*IndustryMasterSyncConcurrencyTest' -Pkotlin.daemon.jvmargs=-Xmx4g
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe migrationTest --tests '*IndustryRelationPartialPublicationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe test --tests '*IndustryMasterSyncWireContractTest' --tests '*IndustrySourcePayloadProcessingSecurityTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

| Matrix | 판정 | 주요 실행 assertion 근거 |
|---|---|---|
| T1 | PASS | `malformedGroup_preservesValidNeighborsAtEveryPosition`, `duplicateSequence_defersEverySharedSequenceAndPreservesOtherGroups`, `compare_deferredForwardPair_preservesReverseDirectionAndCountsUniquePairs`, `emptyFullCanCleanAbsenceButUnknownPairFailureBlocksWithoutInventingAcceptedCount` |
| T2 | PASS | `allProcessedCrossPageConflictRecordsEveryActualPositionAndPublishesIndependentPair`, `failedPairCannotBeRecoveredByHealthyDuplicateOnAnotherPage`, 새 `complete_damagedBoundaryOnOnePage_publishesOtherPageAndKeepsUnlocatedFailure`, `dbOrOtherRunsNamesCannotFillCurrentRunAndReprocessInvalidatesBlockedResult`, `shortPageAndDuplicateBasicCodesCannotPublish`, `batchHeaderFailureKeepsSafeBlockedStateAndDoesNotInventSuccess` |
| T3 | PASS | `unchangedAcceptedPairCanPublishPartialWithoutChangingAnyLiveRow`, `partialPreservesAbsentAndDeferredPairsReplacesNamesAndNextFullCleansUp` 전체 row 비교, `zeroTotalCannotEraseExistingWholeSet`, 실제 wire `v3_zero_relation_full`/`v3_zero_accepted_blocked` |
| T4 | PASS | 부분 게시 전후 worker job/link/실패 DB 전체 컬럼 불변, `blockedRevisionReplayAndNewAttemptKeepSeparateImmutableValidationEvidence`, `successfulReprocessKeyStillReplaysAfterPartialPublication`, V129 v2 terminal count 불변 및 same revision upgrade/late append/UPDATE/DELETE 거절 |
| T5 | PASS | 실제 `pg_blocking_pids`를 확인하는 reprocess 선행 경쟁→I011, full/partial sibling 한 승자+I012, 같은 partial 결과 일치+final 실패행1, source 변경과 별도 live 변경→I011. relation INSERT 및 final 실패 INSERT/run UPDATE/published pointer UPDATE 실패 주입 후 rollback |
| T6 | PASS | V129 7개 실제 DB migration 테스트. 추가 table0/nullable column2, v2 값 보존, full/partial 단일 successor, partial accepted/deferred/deactivated 제약, 잘못된 revision/scope/item/job 및 summary 없는 commit 거절 |
| T7 | PASS | 실제 HTTP2 + security6. MAT267 실제 응답40/derived 호환6/거절14 분리, 신규 nullable 키, v2 APPLIED stale replay, v2/unlinked validation 조회 I004, foreign job I008, wrong revision I011, 권한401, size201/cursor0 거절, size1 실제 failureId 페이지 순서, revision Long 경계/coercion 거절 |

G3 QA PASS: migration 거절 assertion은 SQLState 23514 또는 해당 invariant의 구체 오류를 확인한다. 성공할 수 없는 fixture로 거짓 통과하지 않도록 같은 fixture의 정상 commit도 별도 테스트에서 검증한다. 실제 wire test는 저장된 fixture와 생성 문자열 전체를 비교한다. security mock은 HTTP binding/권한 경계에만 있으며, 별도 wire test의 서비스·DB는 실제 구현이다. derived 거절14는 Backend 실행 결과나 소비자 검증 통과로 주장하지 않는다.

### 발견, 소스 식별과 인계

- **독립 test 판정 PASS. 제품 결함0, 미해결 테스트 결함0, 범위 밖 변경0.** 신규 테스트3개(방향별 격리, 구조 파손 page 격리, live 변경 거절)를 추가하고 기존 partial/replay 및 rollback assertion을 보강했다. 수정은 기존 테스트3파일과 plan뿐이다. 최초 환경 권한 실패 외 컴파일/테스트 실패는 없었다.
- 테스트 공백3건(반대 방향 격리, 구조 파손 최종 저장, source와 별도 live 변경)을 해소했다. 기존 행 전체 비교 보강은 검증 강도 개선이며 제품 버그 수정으로 분류하지 않는다. `qa-test-reviewer`, `mate-conventions-check` 판정 PASS: 순수 정책은 Spring 의존 없음, DB 경계는 기존 공유 fixture/실제 transaction, 새로운 mock/외부 서비스/테이블 없음. 변경 Kotlin3파일의 기존 CRLF를 보존했으며 `git diff --check` 통과했다.
- 마지막 Linear 읽기에서 In Progress 및 allowed_files51을 재확인했다. 전체 diff45파일이 모두 허용 범위 안이다. primary Backend/MAT265, Pipelines와 외부 상태는 변경하지 않았다.
- 구현 종료 source bundle `95f67f89d11f015fac5c3edef3264bea67f72c1ff3dd9d3b07a1b70241cdc243`에서 테스트3파일만 바뀌었다. 새 source bundle은 **`cf149fc98d3c061b1747261b0ca5e5618df3ddc32efc0c1ccdf59438ac102b7a`**, base `3362b72962a2d8757fafd7565aad48bc3cfcfee6`, source43파일이다. 테스트 추가분을 메모리에서만 제거하여 기존 source bundle SHA가 정확히 재현됨도 확인했다. 따라서 producer production/SQL/fixture 변경은 없다.
- 같은 manifest 규칙으로 `mate-api/src/main/`만 선택한 production30파일 식별자는 `93848c111013bdc47e38d2b3329e156ef481716172a4df3fe964b0cab5cdbf3a`다.
- MAT267 fixture는 원본과 새 MockMvc 생성물이 **54,038 bytes 동일**, SHA `e6b0318b9c47fce24c1816b0d002546c6710977874d38bfc7bde780f1aa0e834`다. 실제40/호환파생6/거절파생14 유지. MAT262 SHA `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`와 V127/V128 migration diff0도 확인했다. MAT268 T8는 기존 fixture bytes를 그대로 사용하면 된다.
- 남은 책임: 독립 review는 총괄이 별도 대화에서 시작한다. inspect는 아래 full QC와 필요한 전체 validation_commands를 수행한다. 이 test 결과는 clean build/coverage 또는 운영·구신 writer overlap 검증을 대신하지 않는다. Pipelines 테스트/빌드는 여기서 실행하지 않았다.

```bash
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

commit/push/PR/운영 배포는 수행하지 않았다. test workflow 완료 후 총괄이 이 worktree의 후속 writer를 지정할 수 있다.


## 17. 독립 review workflow — MAT-267

2026-10-12 KST review 완료: **PASS — 발견 P1 1건·P2 1건 모두 수정/검증 완료. 미해결 P0/P1/P2 0건.** 이 판정은 inspect의 전체 QC나 운영 전환 승인을 대신하지 않는다.

### 입력·승인·범위

- 전용 worktree `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-mat267`, branch `codex/MAT-267-industry-relation-partial`, base `3362b72962a2d8757fafd7565aad48bc3cfcfee6`를 직접 확인했다. primary Backend/MAT-265 WIP는 건드리지 않았다.
- review launcher → refresh-rules → check 및 실제 Linear 계약을 읽었다. 마지막 Linear 조회는 `2026-10-12T11:38:44.888Z` 갱신본으로 상태 In Progress, allowed_files51, R2의 BLOCKED 상한 보정 근거를 직접 확인했다. 총괄은 MAT-267/268 양쪽 계약을 동기화했다. 이 review는 Linear/다른 채팅/외부 상태를 쓰지 않았다.
- 인간의 ‘합의 범위 안은 일괄 진행’ 및 리뷰 결함 수정 승인에 따라 `approve review-fixes mat267-r1-v2-evidence`, `approve review-fixes mat267-r2-blocked-evidence`와 편집 직전 `guard edit`을 기록했다. 새 기능·API/필드·테이블·권한·운영 변경은 없다.
- 시작 source bundle `cf149fc98d3c061b1747261b0ca5e5618df3ddc32efc0c1ccdf59438ac102b7a`를 실제 bytes로 재현했다. 현재 전체45변경경로는 모두 허용51경로 안이다. review 자체 수정은 V129, 기존 migration test, 기존 completion integration test, plan의 4경로뿐이다. production Kotlin/HTTP DTO/fixture 변경은 없다. V127/V128 및 다른 기존 migration, harness, 공통 Job, global security, build 설정은 diff0이다.

### Finding 처리표

아래 위치는 해당 결함을 집행한 실제 코드 위치다. R1/R2는 같은 상한의 과거 이관 및 현재 완료 경로 영향을 구분한 finding이며 최종 수정은 하나의 상태 조건으로 해결한다.

| ID | 심각도·위치 | 실제 경로·재현 영향 | 처리·최종 상태 |
|---|---|---|---|
| R1 | P1 — `mate-api/src/main/resources/db/migration/V129__industry_relation_partial_publication.sql:45` | V128의 page metadata는 item 수 불일치를 완료 때 차단한다. total1/실제 item2/관계 오류2이면 v2 BLOCKED/unresolved2/deferred2 저장이 합법적이다. 초기 V129의 무조건 deferred<=total CHECK는 이 과거 행 때문에 Flyway 자체를 23514로 실패시킨다. | **반영·해결**. V128 실제 DB에서 PROCESSING→PARTIALLY_PROCESSED 및 worker 실패2를 만든 뒤 이관 실패를 재현했다. 최종 V129는 BLOCKED만 상한에서 제외한다. run/raw/job/link/failure 전체 기존 컬럼 값과 worker 실패 null revision 보존, 새 partial의 초과 집계 거절을 migration test:65에서 검증했다. |
| R2 | P2 — 같은 SQL:45–47, `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sync/IndustryMasterSyncPreparationService.kt:143` | 현재 v3 준비는 같은 과다 항목을 BLOCKED/unresolved2/deferred2로 만들지만 saveValidation에서 DataIntegrityViolationException이 발생해 차단 summary/완료 실패 위치/replay를 저장하지 못한다. 실제 service→DB 테스트로 재현했다. | **반영·해결**. 총괄이 기존 오류 실패 유지·실제 item 이력 보존 안의 최소 수정으로 확정했다. BLOCKED에만 총수 상한 예외를 두고 count clamp/성공 위장은 하지 않았다. actual v3 completion→BLOCKED, 후속 조회, 고정 replay, 완료 오류2, worker 이력, 기존 live 관계 및 published pointer 불변을 completion integration test:161에서 검증했다. |

반영2 / 거절0 / 보류0. P0 발견0, P1 발견1·해결1·미해결0, P2 발견1·해결1·미해결0이다. 초기 v2만 제외한 중간 수정은 R2를 해결하지 못했으므로 최종 상태 조건으로 대체했다. §2의 모든 상태 상한 표현도 최종 Linear 계약에 맞춰 보정했다.

### 필수 Skill·함수 소유권 독립 검토

작성자의 설명과 §14 PASS를 결론으로 사용하지 않고, 현재 diff·변경 production 타입 전체의 함수·관련 기존 SQL 및 실제 test oracle을 읽었다. 추가 필요 문서는 mate-docs의 `docs/domain/bid/industry-and-license.md` 하나였다.

| 관점 | 결론·현재 코드 근거 |
|---|---|
| code-review-ai-ai-review | **PASS after R1/R2**. 정상 그룹/고유 방향 pair, 오류 pair의 모든 위치, 완결성 이후의 같은 회차 이름 보완, actual counts, partial/full/replay를 추적했다. APPLIED만 전제하는 실행 predicate가 남는지 application/adapter 전체 검색과 V127/V128→V129 function 교체를 대조했다. |
| code-refactoring-refactor-clean | **PASS**. 아래 함수 그룹의 변경 이유·소유 경계를 대조했다. 문자열 parsing, 순수 집합 정책, 원자 확정, 저장 SQL, HTTP binding을 섞은 신규 책임이나 이번 slice에서 필요한 추가 분리 경계는 발견하지 않았다. 함수/줄 수를 판단 근거로 삼지 않았다. |
| mate-conventions-check | **PASS**. adapter→input port, service→output port, 순수 Kotlin domain, jOOQ Record의 adapter 내부 유지, NOT_SUPPORTED 준비와 REQUIRES_NEW 확정, Clock, MateException/ErrorCode를 대조했다. `10_code_comments.md` 전체의 네 policy ID와 실제 함수/KDoc을 확인했다. 기존 application interface를 그대로 구현하는 override는 소유 port 계약으로 설명되며 단순 고정 오류 helper는 반복 KDoc N/A다. 최종 SQL 주석은 BLOCKED 예외의 이유와 적용 범위를 설명한다. |
| api-design-principles | **PASS**. 기존 URI/HTTP200/CommonResponse, nullable 신규 count 키, query의 ASCII 비음수 Long, 실제 failureId cursor·size1..200/내부201, I004/I007/I008/I011 순서를 확인했다. DTO는 직렬화, use case는 업무 결과/실패, service는 귀속 검증을 소유한다. HTTP 변경이 있으므로 N/A로 생략하지 않았다. |
| security-auditor | **PASS**. 기존 `/internal/**` ROLE_INTERNAL_API 경계 불변, raw→job→run/revision 귀속, bound SQL, 실패 위치만 응답, 원문/자유문/토큰 비노출을 확인했다. 새로운 외부 호출·권한·의존성 변경이 없다. migration 이력 보존은 R1/R2로 해결했다. |
| qa-test-reviewer | **PASS after R1/R2**. 순수 정책의 방향/중복/보류, 실제 DB의 deferred trigger·원자 rollback·pg_blocking_pids 경쟁, 실제 MockMvc, security mock의 경계 한정을 확인했다. 테스트 기대값 변경은 approved v3/stale 기본 정보 규칙과 대조했다. 실제 응답40과 파생6+14를 구분하며 테스트 개수로 더하지 않는다. 아래 재현/최종 실행 XML을 직접 검사했다. |

| 변경 타입 함수 그룹 | 소유권·전체 함수 검토 결론 |
|---|---|
| 관계 parser `parse/groups/local fail/local name`, payload parser `parse/parseItems/toParsedItem/extractItems/fieldText/textOrNull/toNaraDateTimeOrNull/batchFailure`, parse-result factories | 그룹 경계·토큰·실제 위치와 기본 필드 변환을 소유한다. 완결된 같은 회차 사전만 입력받으며 DB 정책을 판단하지 않는다. public 입력/빈 값/실패 의미와 private 비자명한 분기 이유를 확인했다. |
| SetPolicy `compare`와 observation/deferral/change 모델 | 고유 방향 pair 선택·충돌 격리·대표 근거·추가/이름 변경/부재 삭제를 소유한다. partial의 부재 삭제0과 accepted=고유 pair 수를 순수 정책에서 보장한다. |
| Preparation `prepare/industryManifestDigest`, CompletionService `complete`, Finalizer `finalize/snapshot`, RunService `register/get/toSyncRunResult` | 완결성·manifest 준비, replay/revision 확인, 잠금 후 재확인·원자 저장, 상태/집계 조합을 나눈다. parse/집합 계산은 쓰기 TX 밖이다. 단순 오류 helper 외 모든 비자명한 상태/잠금/nullable 의미의 소유 KDoc을 확인했다. |
| Ingestion `ingest/existing/publicationStatus`, Reprocessing `reprocess/replay`, ProcessingQuery `get/failures`, JobHandler `prepare/finalize/safely`, JobFinalizer `finalize` | 불변 접수, 명시 복구, 조회, worker 실행을 각각 소유한다. 과거 Job/오류를 수정하지 않고 unsupported v2 pending은 몰래 v3로 처리하지 않는다. 새 reprocess I010과 기존 key replay의 순서를 확인했다. |
| Run/Publication/Failure port의 전체 함수와 persistence adapter의 대응 override/mapper/count/helper | plain application/domain 값과 SQL 경계가 분리돼 있다. leaf/ancestor의 두 게시 상태, current/published 동결, 정렬 잠금, 201행 cursor, null worker 필터를 확인했다. adapter의 기술 수단은 소유 port 계약을 보장하며 새 업무 규칙을 별도로 만들지 않는다. |
| 두 controller의 register/get/complete/reprocess/failures, response extension 및 변경 DTO/result/record/enum | HTTP binding·직렬화만 소유한다. result/record의 count 단위·null·부분 상태는 명시되어 있고 jOOQ/HTTP 모델이 domain으로 새지 않는다. 단순 data model에는 선언된 별도 함수가 없거나 이미 검토한 property/factory만 있다. |
| V129 7개 function/trigger와 CHECK/index | published attempt 동결, run/raw 불변, 게시 commit 검산, worker count 분리, final failure INSERT/동결, revision/summary 동일 TX 검사를 기존 V127/V128 trigger 연결과 함께 확인했다. 수정은 BLOCKED 상한 예외뿐이며 전체·부분 게시의 안전 조건은 그대로다. |

### risk_checks·done_when 결론

| 위험·계약 | 결론·근거 |
|---|---|
| 동일 pair 교차 페이지 충돌 / item 내 정상 관계 유실 | **PASS**. parser는 정상 관측과 실패 위치를 함께 보존하고 SetPolicy는 전체 위치의 pair를 격리한다. `allProcessedCrossPageConflictRecordsEveryActualPositionAndPublishesIndependentPair`, `failedPairCannotBeRecoveredByHealthyDuplicateOnAnotherPage`, 방향 반례 test와 실제 코드가 일치한다. |
| 불완전 관측 오삭제 / 출처 / 다음 full 정리 | **PASS**. partial의 deactivated는 항상 empty/0, 이름 교체는 updated만 계산한다. live row ID·옛 FK/출처 보존, 최신 deleted-only 삭제 근거 및 full→partial→full/old partial replay를 SQL과 통합 assertion으로 확인했다. |
| published Job 포인터 / 재처리·회차 동결 | **PASS**. run/Job/raw revision과 current/published가 고정된다. terminal replay가 stale expected revision보다 우선이고, 기존 reprocess key는 조회만 하며 새 key는 I010이다. 직접 SQL 새 link/UPDATE/DELETE 거절이 migration 8개에 포함된다. |
| 기존 실패 이력 / final revision 소속·같은 TX | **PASS after R1/R2**. worker null revision 집계, final distinct(raw,item), raw-job FK·current terminal·run revision, v2→v3 same revision, 후속 append/UPDATE/DELETE 거절을 확인했다. summary만/실패만 저장하는 commit 거절과 실제 final 실패/run/pointer 오류 rollback assertion이 있다. |
| partial/full baseline / 경쟁 / 잠금 순서 | **PASS**. V59→run→준비 때 선택 Job 오름차순→raw 오름차순→source code→relation 순서. reprocess 및 failure trigger는 Job→raw이며 뒤늦은 run 잠금을 추가하지 않는다. actual pg_blocking_pids 경쟁·같은 baseline 한 승자/I012·동일 partial 결과1·source/live 변경 I011 근거를 확인했다. |
| 실제 페이지/기본/DB 실패를 부분 성공으로 삼키지 않음 | **PASS after R2**. 페이지/기본 검산이 READY일 때만 관계 게시 정책을 적용한다. total>0·합법적 관계0은 full 삭제 가능, accepted0+deferred는 BLOCKED다. 과다 원천 항목은 actual 오류2를 가진 BLOCKED로 저장하며 추가/수정/삭제 수는 null, published pointer는 없다. DB 쓰기 실패는 rollback한다. |
| API 구소비자 / 상태·count·query·limit | **PASS**. 실제 MockMvc 두 wire test가 최종 SQL에서 통과했다. 기존 상태/필드와 nullable count, strict partial, 권한/귀속/cursor/size evidence를 확인했다. MAT-268 client를 read-only로 읽어 BLOCKED만 상한 검사 이전에 반환함을 확인했다. consumer 실행 검증은 총괄이 별도 review에서 담당한다. |
| 합성 fixture / non_goals / scope | **PASS**. 합성 입력만 사용했다. 기존 MAT262 bytes 보존, MAT267 actual40/derived6+14 구분, production fixture bytes 불변. 새 table0/column2/V129 한 개. 운영·SSH·재수집·DB 보정·DAG·배포·commit/push/PR·별도 채팅/메시지 없음. |

### 실행 증거와 검증 무결성

모든 Gradle은 repository root의 `.agents/bin/gradle-safe` 및 지정 Java21/4GB Kotlin 옵션으로 실행했다. 공통 lock/살아 있는 process/container를 제거하지 않았고 일반 test와 migrationTest를 별개 task로 실행했다.

| 실행 | 결과 | 근거 |
|---|---|---|
| R1 반례, 수정 전 V129 | 예상 FAIL: 1개 중1 실패 | 세션86515, 31s. V128 fixture commit 성공 후 Flyway migrate에서 SQLState23514 / `chk_industry_sync_pair_counts` 위반. XML 보존. |
| 중간 v2 예외 수정 | PASS: migration8 | 세션23551, 46s. 이후 R2를 발견해 최종 SQL로 대체했다. 최종 소스 근거로 혼동하지 않는다. |
| 중간 SQL HTTP 대조 | PASS: wire2 + Architecture19 | 세션98322, 1m. 최종 SQL에서 아래와 같이 다시 대조했다. |
| R2 테스트 준비 | compile 실패0개 실행 | 세션75060. 리뷰자가 기존 `setItems(first,second)` helper의 second 인자를 빠뜨린 테스트 작성 오류였다. 호출을 수정했으며 제품 결함 재현으로 집계하지 않는다. |
| R2 실제 v3 완료, SQL 수정 전 | 예상 FAIL: completion1 실패 / Architecture19 PASS | 세션13952, 59s. `saveValidation`에서 `DataIntegrityViolationException: INDUSTRY_DATA_INTEGRITY_FAILURE`. worker와 준비를 실제 서비스로 실행한 결과다. |
| **최종 SQL migration** | **PASS: 8, failure/error/skip0** | 세션93852, 51s. v2 전체 이력 보존 + 신규 partial 상한·동결·귀속·원자 검산. |
| **최종 SQL completion + 실제 HTTP** | **PASS: 22 = completion1 + wire2 + Architecture19, failure/error/skip0** | 세션54542, 1m19s. v3 BLOCKED 저장·후속 조회·불변 replay와 두 wire 계약. |

최종 소스의 이번 finding 검증은 **30개 PASS**다. §16의 고유110/총148 실행은 선행 독립 test의 기록이며 이번 review 실행과 합산하지 않았다. 시작 때 그 source bundle 일치 및 당시 남은 HTTP/security/architecture27 + migration7 XML의 성공을 직접 확인했다. 새 수정 영향 밖의 전체 suite를 근거 없이 반복하지 않았다.

최종 명령:

```bash
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe migrationTest --tests '*IndustryRelationPartialPublicationMigrationTest' -Pkotlin.daemon.jvmargs=-Xmx4g
JAVA_HOME=/Users/sanghoon/Library/Java/JavaVirtualMachines/openjdk-21.0.2/Contents/Home .agents/bin/gradle-safe test --tests '*IndustryMasterSyncCompletionIntegrationTest.overfullPageWithRelationErrorsKeepsHonestBlockedEvidenceWithoutPublication' --tests '*IndustryMasterSyncWireContractTest' -Pkotlin.daemon.jvmargs=-Xmx4g
```

기본 증거는 `mate-api/build/test-results/{migrationTest,test}/TEST-*.xml`이다. 덮어쓰기와 시점 혼동을 막으려고 시작/RED/중간/최종 XML과 manifest를 `/private/tmp/mat267-review-evidence/`에 복사했다. `final-results.json`에는 최종 testcase 수와 timestamp를 기록했다. Gradle이 자동 실행한 jacocoTestReport는 전체 coverage verification PASS가 아니다. `git diff --check`와 마지막 workflow check도 통과했다.

### 현행 source·fixture 식별 및 inspect 인계

§15의 base+정렬 path+각 file SHA256 manifest 규칙을 동일하게 적용했다. plan과 .gitattributes는 source bundle에서 제외된다.

- base: `3362b72962a2d8757fafd7565aad48bc3cfcfee6`
- **최종 source43 SHA256: `049e88059b0db70697a10bf67dc13f440e29c4be3f65fec1873cafc9613bd36e`**
- **최종 production30 SHA256: `e065116d3bac5bed16894b72f74acfab690e992e82539f833b0fd56640b96992`**
- **MAT267 fixture: 54,038 bytes / SHA256 `e6b0318b9c47fce24c1816b0d002546c6710977874d38bfc7bde780f1aa0e834`**, actual MockMvc40 / derived compatibility6 / derived invalid14 유지. 최종 SQL에서 생성한 `mate-api/build/generated-fixtures/mat267-wire-contract.json`과 저장 fixture가 byte-for-byte 동일하다.
- MAT262 fixture SHA256: `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde` 불변.

최종 producer는 선행 CF149 source 시점과 다르다. **제품 변경은 V129의 BLOCKED 상한 예외 하나이며 Kotlin/HTTP/fixture bytes는 불변**이다. 총괄은 MAT-268의 BLOCKED 실제 오류 수 소비·실패 유지 검증과 T8/최종 review 근거를 위 최종 producer 식별에 연결한다. 이 Backend review가 Pipelines 실행을 수행했다고 주장하지 않는다.

미해결 review finding은 없다. inspect가 §11의 필요한 전체 validation_commands와 `clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g`, Wiki Update Check, 최종 diff/PR decision 및 별도 commit·push·PR 승인 gate를 맡는다. 전체 clean build/coverage QC, 구/신 writer 동시 운영, 운영 배수·배포는 이 review에서 실행하지 않았다. §8의 소비자 선행·writer 배수 및 partial 이력 이후 구 binary 단순 rollback 제한은 유지된다. 현재 review writer 작업은 종료됐으며 다음 writer 지정은 총괄 소유다.

## 18. Inspect coverage 후속 — 자동 getter 한 클래스 제외

2026-10-13 KST 총괄 요청과 최신 Linear allowed_files를 직접 확인했다. `mate-api/build.gradle.kts` 추가는 아래 private Companion 한 클래스의 report/verification 대칭 제외 및 이유 주석에만 허용된다. §10의 build 설정 범위 제외는 이 제한 목적에 한해 예외이며, 기존 51경로에 이 파일을 추가한다. 80% 기준, 다른 제외·설정, 실제 서비스와 FailurePort는 유지한다. `mat267-coverage-artifact` step으로 수행했다.

확인한 실제 `mate-api/build/classes/kotlin/main` 바이트코드와 현재 JaCoCo XML 근거:

- `IndustryMasterSyncPreparationService$Companion`의 집계 대상은 `getSUPPORTED_WORKER_VERSIONS`, `getPENDING` 두 자동 getter뿐이다. XML은 method 2개 / line 2개 / instruction 4개가 미실행임을 나타낸다.
- `javap -c -p`에서 각 getter는 생성된 static accessor 호출과 반환만 수행하며 업무 분기가 없다. 서비스의 `prepare`는 bytecode offset111/266의 `getstatic`으로 두 필드를 직접 읽고 `Set.contains`를 호출한다. Companion getter를 호출하지 않는다.
- 기존 private Companion 제외 선례와 같이 정확한 클래스 한 개만 지정했다. 서비스 본체의 검산·상태 분기 및 80% 기준은 그대로 검사한다. FailurePort의 기본 인자 조회는 테스트 대화의 실제 호출 검증 대상이며 제외하지 않는다.

| 적용 위치 | exact class 이름 |
|---|---|
| jacocoTestReport classDirectories | `kr/co/mate/mate_api/application/service/industry/sync/IndustryMasterSyncPreparationService$Companion.class` |
| jacocoTestCoverageVerification excludes | `kr.co.mate.mate_api.application.service.industry.sync.IndustryMasterSyncPreparationService.Companion` |

report 이름의 `.class`를 제거하고 `/`, `$`를 `.`으로 바꾸면 verification 이름과 동일하다. wildcard와 다른 클래스는 추가하지 않았다. build diff는 두 제외 문자열과 이유 주석 두 줄뿐이다. 생산 소스·DB·fixture는 수정 전후 bytes가 동일하며, 이 step에서 테스트 파일은 편집하지 않았다.

정적 대칭 검사와 `git diff --check`를 수행한다. Gradle/테스트/coverage는 총괄의 동시 실행 조율에 따라 이 대화에서 실행하지 않으며, 최종 QC PASS는 총괄 재검증 이후에만 판단한다. 앞선 source/fixture 식별 기록은 해당 시점의 증거이고, 최종 전체 변경 식별자는 총괄이 갱신한다.
