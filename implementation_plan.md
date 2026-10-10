---
status: approved
readiness: ready
active_track: MAT-261-industry-collection-recovery
linear_issue: MAT-261
repository: mate-backend
parent_issue: MAT-237
---

# MAT-261 — 완결성 확인 후 업종 관계 교체·오류 격리·재처리

2026-10-08 KST 공동 계획 복원. **승인된 Git blob `9a273e9204821958b77631c45c7c83c1784d029e` 전체를 기준으로 기술 계약은 유지하고 최종 실행·전달 상태만 갱신했다.** 원문·과거 Job·관계·공고 이력 보존, 검증된 FULL 회차만 live 관계 교체, 공통 Job 재사용과 신규 3테이블, 같은 run 기본 코드 이름으로만 보완, 전체0건 보호는 그대로다. MAT-259/260은 구현·독립 검증·리뷰와 최종 전체 QC를 마치고 MAT-261에 통합됐다. `approved/ready`는 승인된 공동 전달 범위이며 운영 전환·배포·병합 완료를 뜻하지 않는다.

## 1. 작업 기반과 승인 사실

- checkout: `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-prod-cicd`만 사용한다.
- branch: `codex/MAT-261-industry-collection-recovery`; 복원 시 HEAD는 MAT-260 커밋 `bbadd2cf2f58c623ff2c59a0200ce9e1eea2fa44`다. MAT-259 `e9f2d94918a9c1cbcdba64c89941e5023284463c` 위에 커밋됐고 총괄이 두 작업을 ff-only 통합했다. 실제 branch/HEAD, 복원 전 clean, 공동 diff 126경로를 확인했다. 공동 base는 `d4e603e545f7fb49ec4e36b226db7a3dc645554b`다.
- 범위 원천은 [MAT-261](https://linear.app/mate-pjt/issue/MAT-261), [MAT-259](https://linear.app/mate-pjt/issue/MAT-259), [MAT-260](https://linear.app/mate-pjt/issue/MAT-260), [MAT-262](https://linear.app/mate-pjt/issue/MAT-262)와 최소 인수 범위의 [MAT-19](https://linear.app/mate-pjt/issue/MAT-19)다. 다섯 이슈의 10월7일 승인 대조는 원본에 보존돼 있고, 이번에는 MAT-261 최신 기록(updatedAt `2026-10-08T04:02:12.843Z`)의 재개 승인·최종 QC·로컬 통합·PR 준비 상태를 직접 대조했다. 과거 미구현·미검증 기록과 현재 통과 상태는 §14에서 구분한다.
- 사용자 전달 순서: dev → 261 → 259 구현/검증 → 261 → 260 구현/검증 → 261 → dev PR 하나/CI/병합. Backend child별 제품 커밋은 구분한다. branch/commit/push/PR/merge는 총괄 소유다.
- 최신 정책 승인: “전체 수집·검증 성공: 추가·변경을 반영하고 더 이상 없는 관계는 비활성화. 일부 수집 실패·해석 오류: 불완전한 결과를 근거로 기존 관계를 제거하지 않음. 이전 기록은 복구·추적을 위해 보존.” 사용자 확인: “좋아. 그렇게 가자. 애초에 이렇게 갔을 때 db 초기화할 이유도 없어보이는데”. 총괄의 전달과 세 Linear 이슈 최상단에서 확인했다.
- **이전 초안의 영구 additive-only 정책과 D1 질문은 폐기한다. D1을 다시 승인받지 않는다.** 회차 미연결/불완전 입력의 삭제 금지는 완결성 확인 전 안전 경계일 뿐, 일일 갱신의 최종 정책이 아니다.
- 사용자 원칙: “좋아. 그러면 있는 것중 재사용 가능한 것은 최대한 그렇게 하고. 어쩔 수 없는 것만 추가해”. 테이블 수보다 원문·실패 근거·멱등성과 처리 상태의 단일 소유권을 우선한다. 기존 5개 신규 테이블 각각을 승인받은 것으로 기록하지 않는다.
- 운영 DB 보정/실패 원문 실제 재처리/DAG 활성화/main 배포는 여전히 미승인이다. 기본 checkout의 사용자 SES/IDE/log 변경은 다루지 않는다.
- 이번 복원 원본은 **Git blob `9a273e9204821958b77631c45c7c83c1784d029e`**다. 이전 임시 draft는 읽거나 복원 기준으로 사용하지 않았다. MAT-259 전용 계획/test/review는 `e9f2d94918a9c1cbcdba64c89941e5023284463c:implementation_plan.md`, MAT-260의 상세 구현·실패·보완·독립 test/review는 `bbadd2cf2f58c623ff2c59a0200ce9e1eea2fa44:implementation_plan.md`에 보존돼 있다. 이번 수정은 공동 plan과 로컬 승인 기록에 한정한다.

## 2. 최초 조사 근거: 기존 계약의 회차 식별 한계

아래는 공동 설계 착수 당시의 조사 근거다. MAT-259/260 구현·최종 QC와 MAT-262 실제 계약 검증·PR 전달 후 현재 상태는 §14에 기록한다. 이 과거 문제 표를 현재 미구현 목록으로 해석하지 않는다.

| 확인 항목 | 조사 당시 코드 | 안전성에 미치는 영향 |
| --- | --- | --- |
| 회차 식별 | Pipelines `nara/keys.py`의 key는 날짜+pageNo+numOfRows. 실제 DAG run ID 없음 | 같은 날짜의 수동 재실행/일부 task 재실행에서 예전 페이지가 중복으로 반환되고 새 페이지와 섞일 수 있다 |
| 수집 시점 | snapshotDate는 로컬 추적 metadata. `nara/client.py`는 외부 API에 pageNo/numOfRows/type 등을 보내며 snapshotDate를 보내지 않음 | snapshotDate가 같아도 원천의 같은 시점 snapshot이라는 뜻이 아니다 |
| 페이지 계획 | 첫 응답 totalCount로 나머지 페이지를 계산. 시작 page_no는 1보다 커도 허용 | 2페이지부터 실행한 결과도 DAG 차원에서 끝날 수 있다. 전체 수집인지 별도 구분 필요 |
| 응답 대조 | `industry_payloads.py`는 응답 numOfRows 일치만 검사 | pageNo, 페이지별 totalCount, 실제 item 수, 페이지 간 코드 중복/충돌의 완결성 검증 없음 |
| DAG 완료 | 첫/나머지 post task만 존재. 최종 join·Backend 완료 확정 없음 | task 성공은 전체 정상화/관계 교체 완료 증거가 아니다 |
| post 성공 | backend/client.py가 RECEIVED/PROCESSED/PARTIALLY_PROCESSED 수용. 업종 post는 상세 건수/처리완료를 검사하지 않음 | 부분 보류가 있는 날도 Airflow는 성공으로 보일 수 있다 |
| 재시도 | FAILED 응답은 retryable=False인 BackendIngestionError. 업종 post는 execute_remote_call 미사용, DAG retries=1 상속 | 표식만으로 Airflow retry가 막히지 않으며, 동일 FAILED requestKey 재요청은 실패 결과를 다시 받을 뿐이다 |
| Backend | 업종 DTO/원문 테이블에 run/page membership 없음. parser는 pagination metadata를 검증하지 않음 | 저장된 날짜/totalCount만 묶어 삭제를 허용할 수 없다 |
| 공통 run | NaraCollectionRunOperation에 INDUSTRY_MASTER 없음. 기존 run은 공고/window/coverage/publication과 결합 | enum 하나만 추가해 업종을 끼워 넣는 방식은 작지 않다 |
| 공통 처리 Job | 상태·token·기술 재시도·집계·종료 시각이 이미 있으며 6종 handler/policy를 연결함. terminal FAILED/PARTIAL 재개 API는 없음 | 실행 엔진은 재사용한다. 명시 복구는 이전 Job을 보존한 새 Job과 원문 연결로 표현한다 |
| 원천 snapshot | 확인한 공식 DOCX와 현재 클라이언트 계약에 snapshot token/고정 cursor/일관된 시점 조회 약속 없음 | 페이지를 모두 받았어도 원천의 단일 시점 원자 snapshot을 증명하지 못한다 |

예: 오전의 page1과 오후의 page2를 같은 날짜 key로 보관한 뒤 totalCount=2,916만 맞는다고 ‘오늘 전체 snapshot’으로 인정할 수 없다. 서로 다른 실행 혼합은 새 프로토콜에서 거절해야 한다.

**확정된 전달 범위:** Backend의 MAT-259+MAT-260은 MAT-261 기준 dev Draft PR 하나로 전달한다. MAT-262 Pipelines는 실제 계약 검증 후 별도 [Draft PR #48](https://github.com/mate-pjt/mate-pipelines/pull/48)로 전달됐다. 현재 Backend 공동 plan 복원 뒤 계획 전용 commit·Draft PR 생성은 총괄 소유다. 이 문서가 Backend PR 생성·병합·운영 배포 완료를 주장하지 않는다.

## 3. MAT-19에서 지금 필요한 부분과 남길 부분

MAT-19는 Backlog이며 ‘기본 정기 DAG는 이미 구현됨’을 전제로 아래 개선을 남겨 두고 있다. 이제 관계의 누락 비활성화를 안전하게 하려면 그중 일부가 실제 선행 조건이다.

| MAT-19 잔여 내용 | MAT-261에 필요한 최소 인수 | MAT-19에 남길 범위 |
| --- | --- | --- |
| 모든 페이지가 성공한 snapshot/run 식별 | 고유 실행 key, 불변 page membership, 전체 페이지 검산, 종료/적용 결과 | 다른 기준정보를 위한 범용 run 플랫폼 |
| 일부 페이지 실패를 전체 누락으로 오인하지 않음 | 불완전/보류/충돌 시 관계 교체 0건 | 추가 운영 자동 복구/스케줄 정책 |
| 전체 성공일 때 missing 반영 | 검증된 회차의 관계 집합 차이만 soft deactivate | **원천에서 사라진 industries 행 자체의 비활성화 정책** |
| 신규·변경·비활성 요약 | 이번 관계 publication의 added/changed/deactivated 및 실패/보류 집계 | 회사/분류까지 포함한 넓은 변경 리포트 |
| 운영 로그·알림 | 안전한 run/payload ID와 결과 로그 | Slack/email 운영 알림과 관리 화면 |
| 신규 업종 대분류 검토 | 현재 ETC/기존 정책 유지 | 미매핑 검토 상태와 업무 흐름 |

MAT-19 전체를 흡수하거나 Done 처리하지 않는다. 최신 MAT-19는 최소 완결성 범위를 Backend MAT-260과 Pipelines MAT-262에 연결했고, MAT-260 allowed_files에는 승인된 API/Job/연결/실패/run/Flyway 확장이 반영됐다. 운영 알림·업종 행 자체 비활성화·넓은 리포트·분류 검토는 MAT-19에 남는다.

## 4. 데이터 의미와 불변식

공식 [서비스/참고자료 1.1](https://www.data.go.kr/data/15129467/openapi.do)의 inclsnLcns는 `[순번^제한코드^제한명^허용코드^허용명]`이다. 공식 정상 예제는 `0001(토목공사업) → 0003(토목건축공사업)`. 다른 불완전 예제의 토큰 수로 문법을 추측하지 않는다.

공개 조사에서 바깥5529 item에 `5529→7477`, `5530→5529`, `5532→5529`, `7468→5529`가 함께 관측됐다. 모두 같은 문법이다. 한 회차 2,916 item/831 관계/고유433 쌍, 398쌍 양쪽 item 반복과 이름 빈 토큰35곳은 공개 Linear 근거다. 원문/키를 조회하거나 외부 API를 다시 호출하지 않았다.

- source=제한, included=허용. 바깥 item은 쌍의 어느 한 끝이어야 하며 방향을 결정하지 않는다.
- identity는 `(제한코드, 허용코드)`. 순번은 item 안의 위치다. 여러 제한→같은 허용은 정상이다.
- 같은 쌍/같은 의미는 양쪽 item이나 다른 순번에서 반복돼도 한 쌍이다. 상충하는 쌍/기본 코드 중복은 last-wins로 숨기지 않는다. 완결성 계산에서 **기본 업종 item 코드의 중복은 같은 내용이어도 실패**다. 이를 distinct count로 지워 페이지 누락을 가리지 않는다.
- 자기 관계/잘못된 토큰/빈 코드/바깥 item과 무관한 관계는 보류 근거. A→B를 읽었다고 B→A를 만들지 않는다. 원천이 별도 B→A를 명시했다면 독립 방향으로 검증한다.
- 공고 요구 A는 허용 B를 추가할 수 있지만 요구 B에 A를 역으로 넣지 않는다. snapshot writer의 정방향 조회는 유지했고 MAT-259 커밋에서 대응 테스트/주석과 실제 저장·보강 경로를 검증했다.
- 허용 업종 B가 활성 마스터에 없어도 원문 코드/유효한 이름을 보존하고 기존 LEGACY_COMPATIBLE 계약을 유지한다. 임의 industries 활성 행을 만들지 않는다.
- 제한 업종이 없거나 soft-delete 상태면 projection 불가를 보류로 기록하고 전체 관계 publication을 막는다. 비활성 제한 마스터는 근거 저장과 기존 활성 공고 조회 정책을 구분한다.
- 정상 빈 inclsnLcns, 필드 타입 오류, 파싱 실패는 다르다. 기존처럼 array/object 값을 textOrNull→null→EMPTY로 삼으면 안 된다. null/문자열 blank는 정상 EMPTY, 구조가 틀린 값은 실패다.

## 5. 승인된 최소 회차 계약 — 구현·계약 검증 완료

### 5.1 Backend 등록과 페이지 고정

업종 전용의 작은 **수집 회차** lifecycle은 유지하되, **페이지 원문 처리**는 기존 NaraSourcePayloadJob의 handler/policy 확장으로 연결한다. 상태·처리권·기술 재시도는 공통 Job만 소유한다. 공고 window/coverage/publication 엔진은 업종 회차에 억지로 적용하지 않는다. 기존 원문 테이블, internal 인증, CommonResponse, parsedItems/itemFailures/batchFailure, 짧은 finalizer TX 패턴도 재사용한다.

1. Pipelines는 수집 전에 `POST /internal/v1/nara/industry-master/sync-runs`로 실제 DAG 실행을 등록한다. `producerRunKey`는 dag_id+dag_run.run_id에서 만드는 안정적인 고유 key다. 날짜는 표시/추적용이며 identity가 아니다. task try_number는 key에 넣지 않는다.
2. 등록 입력: producerRunKey, `scope=FULL`, firstPageNo=1, numOfRows(현재 1..999), 공식 source/operation과 고정 query 조건. 제한 코드/이름/기간 필터가 있거나 2페이지부터 시작한 실행은 FULL을 받을 수 없다. partial/manual 페이지 수집은 교체 권한이 없는 기존 경로로 남긴다.
3. 응답: syncRunId와 previousAppliedRunId(최초는null). 등록 TX에서 publication과 같은 잠금을 잡고 직전 APPLIED 회차를 고정한다. 같은 key/같은 계약은 동일 응답, 다른 page size/scope/query 재사용은409. 새 전체 재수집은 새 실제 DAG run을 사용한다. 별도 mutable generation 장부는 만들지 않는다.
4. 기존 ingest에 선택적 `syncRunId`, `pageNo`를 추가한다. run 소속 요청 key는 runId+pageNo로 만든다. 기존 requestKey를 수정하거나 옛 FAILED 원문을 새 key로 재업로드하는 복구는 금지한다.
5. 같은 `(runId,pageNo)`는 payload 한 건만 연결한다. raw payload의 canonical JSON hash/고정 요청 조건을 대조한다. 같은 key에 다른 body를 보내면409. 단순 retry에서 같은 body와 새 전송 시각이 오더라도 최초 저장 원문/fetchedAt을 유지한다. 충돌을 새 원문으로 덮지 않는다.
6. page1 수신 때 기대 totalCount/page 수를 고정하고, 나머지 응답의 pageNo/numOfRows/totalCount/실제 item 수를 전부 대조한다. 완료 선언 시 caller가 전달한 카운트를 신뢰하지 않고 저장된 원문에서 다시 계산한다.
7. 원문·공통 Job·연결을 한 TX로 접수하고 commit 후 기존 dispatcher로 처리한다. Job handler가 기본 마스터를 정상 항목별 저장한다. **MAT-260 이후 페이지 처리와 명시 복구는 run 유무에 관계없이 live 관계를 쓰지 않는다.** 관계는 원문에 보존한 후보이며 검증된 FULL completion만 게시한다. 별도 대형 staging 테이블에 원문을 복제하지 않는다.
8. 페이지 Job 상태와 관계 게시 결과는 별개다. 응답에 processingJobId와 `relationPublicationStatus=WAITING_FOR_RUN/LEGACY_OBSERVATION_ONLY/COMMITTED/BLOCKED`를 두어 PROCESSED를 전체 교체 완료로 해석하지 않게 한다. 오류는 PARTIALLY_PROCESSED(이하 PARTIAL)/FAILED와 실패 위치로 추적한다. 접수 응답을 페이지 처리 완료로 해석하지 않는다.

### 5.2 완료 검산과 교체

Pipelines의 마지막 join은 첫 페이지와 모든 mapped post 결과에 의존한다. `POST /internal/v1/nara/industry-master/sync-runs/{syncRunId}/completion`을 호출한다. request는 expectedRunRevision이며 전체 raw payload를 다시 보내지 않는다. 응답은 runStatus, relationPublicationStatus, 검산 집계와 차이 집계다.

교체 필수 조건:

- 처음에 승인된 동일 run/scope/query/page size만 사용; 수집 시작 page1 포함.
- `1..max(1, ceil(totalCount/numOfRows))`의 정확한 페이지 집합. 누락/초과/충돌 없음.
- 모든 응답 metadata 일치, header 정상, 실제 items 구조 정상. 중간 페이지는 기대 개수, 마지막 페이지는 나머지 개수. 합계=totalCount이고 유일 기본 코드 수도 같음.
- **0건**은 page1 정상 응답+명시 totalCount=0+명시 정상 empty items로 보존한다. 누락 items/구조 오류를 0건으로 만들지 않는다. 승인된 보호 정책에 따라 전체0건은 BLOCKED로 남기고 전 관계 비활성화 및 APPLIED 처리를 금지한다. force 예외를 추가하지 않는다.
- 코드/관계 문법/동일 쌍 충돌/참조 불가/이름 미해결을 포함해 최종 item/관계 보류0. 해당 run의 전체 입력으로 이름을 해석한 최종 결과를 사용한다.
- 현재 연결된 페이지 Job 모두 terminal이어야 한다. RECEIVED/PROCESSING/RETRY_WAIT가 있으면 아직 완료되지 않았음을 반환한다. FAILED는 publication을 막는다. PARTIAL 중 동일 run 이름 보완으로 해소되는 관계 보류만 최종 검산에서 해소할 수 있고, 기본 정보 실패나 나머지 오류는 전체 publication을 막는다.
- 페이지 Job의 당시 결과/실패는 그대로 보존하고 run 문맥의 최종 검산·resolvedNameCount를 run에 기록한다. 이름이 해소됐다고 과거 Job을 성공으로 고치거나 별도의 RUN_VALIDATION 처리 장부를 만들지 않는다. 응답은 페이지 처리 집계와 run 최종 보류 집계를 구분한다.
- 매니페스트 `(pageNo, payloadId, contentHash, selectedProcessingJobId)`와 parser contract version을 고정하고 파싱은 TX 밖에서 수행한다. finalize TX에서 run revision, 각 원문의 current Job과 terminal 상태, 직전 APPLIED 회차를 다시 검증한다. 준비 중 명시 복구로 current Job이 바뀌었으면409로 재검산한다. 게시한 Job 선택은 원문별 published_processing_job_id FK로 고정한다.

원자 반영:

- `IndustryMasterSyncCompletionService`만 live 관계 publication TX를 소유한다. 기존 V59 `industry_inclusion_relation_sync_state`의 singleton 행은 **SELECT FOR UPDATE 잠금 대상으로만 재사용**한다. cutoff/updated_at을 포함해 UPDATE/DELETE하지 않고 mutable 현재 상태 컬럼도 추가하지 않는다. immutable trigger를 그대로 유지하며 행이 없으면 진행하지 않는다.
- publication은 V59 행 → run → 선택 Job ID 오름차순 → payload ID 오름차순 → source 업종 코드 오름차순으로 잠근다. 페이지 finalizer/명시 복구는 Job → payload → source 순서를 따르며 관계·run·V59 행을 쓰거나 뒤늦게 잠그지 않는다. run membership 등록은 run → 신규 Job/payload 순서다. 공통 token 검증과 원문-current Job 재검증을 둘 다 수행한다.
- 잠금 안에서 APPLIED 회차를 조회한다. run 등록 때 previousAppliedRunId와 다르면409이고 새 회차가 게시된 뒤 늦게 끝난 옛 회차는 덮어쓰지 못한다. 같은 기준에서 시작한 두 회차 중 하나가 먼저 게시되면 다른 회차도 충돌한다. 임의 rebase/force apply 없이 새로운 전체 회차로 수집한다. 현재 상태의 근거는 APPLIED run 자체이며 V59 cutoff가 아니다.
- 검증된 전체 쌍과 현재 active 쌍을 대조해 추가/의미 변경/더 이상 없는 쌍만 반영한다. 삭제는 soft deactivate. 변하지 않은 row는 불필요하게 교체하지 않는다. run에 ‘전체 관측 사실’을 남겨 변하지 않은 쌍도 이번 검증 대상이었음을 추적한다.
- 기본 업종별 EMPTY만으로 지우지 않는다. 다른 item이 같은 제한 업종의 관계를 제공할 수 있으므로 **run 전체 방향 쌍의 합집합**이 기준이다. FULL 원천 범위 전체가 검증됐을 때만 absence를 관계 제거 근거로 삼는다.
- `industries` 마스터 행 자체가 이번 목록에 안 보인다고 비활성/삭제하지 않는다(MAT-19 잔여 정책). 마스터 관계와 업종 행의 생명주기를 혼동하지 않는다.
- 과거 sync marker는 역사로 보존하고 새 run publication 증명으로 재사용하지 않는다. 비활성화 row에 원인 syncRunId를 남기며 단순한 처리시각으로 원문 버전을 추측하지 않는다.
- 관계 변경, run APPLIED 상태, 원문별 게시 Job 선택, 매니페스트 digest와 차이 집계를 같은 TX에서 commit한다. 도중 DB 실패는 전부 rollback. 응답 유실 뒤 completion 반복은 같은 결과다.
- 누락 페이지/부분 오류면 기본 정보 저장은 유지할 수 있으나 관계 publication은0건. run은 `INCOMPLETE` 또는 `BLOCKED`로 남고 기존 유효 집합을 그대로 유지한다. PAGED/PROCESSED나 DAG green을 APPLIED로 바꾸지 않는다.
- 원문을 수정하지 않고 명시 복구 Job으로 다시 해석한 뒤 completion을 명시 호출한다. 오래된 회차가 직전 APPLIED 회차 비교에 걸리면 복구 처리가 성공해도 publication은 불가하다.

### 5.3 원천 일관성의 정확한 한계 — 숨기면 안 되는 결정

위 검산은 **우리 수집 실행의 페이지 완결성과 DB 반영의 원자성**을 보장한다. 외부 서비스가 페이지 요청 사이에 바뀌지 않았다는 보장은 제공하지 않는다. 같은 totalCount·고유 코드 수를 유지한 변경도 가능하다. 임의로 snapshotDate/totalCount를 원천 snapshot token으로 격상하지 않는다.

승인된 적용 기준은 ‘고정 run에서 전체 페이지를 받아 위 검증을 통과한 **그 회차의 관측 집합**’이다. 원천의 단일 시점 snapshot이라고 부르지 않는다. 원천 변경으로 중복/카운트/관계 충돌이 드러나면 그날 교체를 보류하고 새 회차로 수집한다. 이 한계는 MAT-262 승인 plan §4에도 명시돼 있으며 같은 정책 질문을 반복하지 않는다.

원천 단일 시점 보장이 필수라면 현재 API만으로는 충족할 수 없다. 공식 snapshot/export 지원을 확인하거나 별도 제품 정책을 정해야 한다. 두 번 연속 전체 수집해 digest가 같아야 삭제하는 방안은 위험을 줄이는 대안이지 원자 snapshot의 증명은 아니다. 무조건 두 번 수집하는 정책/외부 호출량 증가는 이번 승인 범위에 포함하지 않는다.

### 5.4 MAT-262 Pipelines 별도 PR의 최소 계약

Pipelines child는 [MAT-262](https://linear.app/mate-pjt/issue/MAT-262)다. scope는 ‘업종 회차 등록·불변 페이지 귀속·최종 Backend publication 확인’으로 유지하며 실제 Backend DTO/공유 fixture 대조와 독립 검증을 완료했다. 아래 역할 분담은 변경하지 않으며 실행 근거와 운영 전환 한계는 §14에 기록한다.

- `industry_master/sync_runtime.py`: 실제 DAG run에서 등록 key 생성, Backend run 등록/완료 결과 검증. snapshotDate는 표시용으로만 유지.
- `industry_master/sync_flow.py`: begin → page1 → 나머지 수집/post → 전체 join → completion. post는 기존 remote wrapper로 기술 재시도/영구 오류를 구분하고 결과를 명확히 반환한다.
- `nara/industry_payloads.py`, `nara/keys.py`: run key/page metadata와 반환 pageNo/totalCount/item count 검산. FULL 시작 page1 요구.
- `backend/client.py`: 업종 run 전용 작은 호출/응답 검증 추가. 공통 ACCEPTED_STATUSES를 바꿔 다른 수집을 깨지 않는다.
- 비동기 Job 접수를 성공 처리 완료로 오인하지 않도록 업종 전용 응답 검증과 제한 시간/간격이 있는 상태 확인을 추가한다. ingest 응답은 접수 상태를 반환하고 상세 상태는 GET으로 읽는다. 기존 업종 post의 RECEIVED 수용은 유지할 수 있지만 새 flow는 최종 APPLIED까지 확인해야 한다.
- `dags/nara_industry_master_sync.py`: 새 flow 연결과 필요한 FULL 입력 제약만. 스케줄/인증/네트워크/DAG 활성화는 변경하지 않는다.
- 마지막 task는 **APPLIED 및 relationPublicationStatus=COMMITTED**를 확인해야 전체 성공을 기록한다. partial/blocked/접수만 된 결과는 성공으로 끝내지 않는다. 누락 upstream 때문에 completion이 실행되지 않으면 DB의 run은 열린 채 남지만 live 관계는 바뀌지 않는다. 필수 safety에 cleanup scheduler는 필요하지 않다.
- 실패/보류 보고 task를 추가해도 그 task 하나가 leaf success라서 DAG 전체를 green으로 만드는 구성을 피한다. HTTP 409/영구 계약 오류는 재시도하지 않고, timeout/5xx의 동일 요청 retry만 기존 wrapper 정책을 따른다.
- 같은 run에서 HTTP 응답을 잃었으면 동일 key/body 재전송. 새로운 API 응답을 재수집해 이미 고정된 page를 바꾸려 하면 충돌이며 새 전체 run이 필요하다.
- MAT-262의 workflow/정확한 변경 파일/검증 명령과 결과는 해당 repo plan과 커밋 `2f0b2d82f4b0a77545deec0f4feb72f491d6948e`가 소유한다. 이번 복원에서는 해당 plan의 과거 self-audit FAIL 해소·공식728/경량37·fixture 형식 보완 기록을 cross-repo read-only로 확인했다.

### 5.5 MAT-260↔MAT-262 공통 요청·응답 계약 기준

단일 조정 기준은 [MAT-262 implementation_plan.md §3](/Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/implementation_plan.md:39)이며, MAT-260 커밋의 실제 DTO·HTTP contract test와 같은 fixture로 대조됐다. 아래는 기존 공동안의 명칭/직렬화 계약을 유지한 것이다.

- 외부 필드는 `syncRunId`로 통일한다. 등록의 고정 query는 `requestParams:{"type":"json"}`; 실제 등록/ingest echo/페이지 key/숫자 ID/명시 null/envelope는 위 §3을 따른다. 공고 collectionRunId로 대체하지 않는다.
- GET과 completion은 같은 상태 DTO이며 `runRevision`을 반환한다. completion 입력은 GET으로 고정한 `expectedRunRevision` 하나다. 초기 수신 전 totalCount/expectedPageCount/missingPageCount, 아직 확정하지 않은 최종 검산·게시 집계는 명시 null이다.
- APPLIED는 COMMITTED 및 totalCount>0, 모든 페이지·최종 집계 non-null, pending/missing/failed page=0, 최종 미해결/보류=0을 만족해야 한다. 과거 PARTIAL Job의 실패 이력을 0으로 바꾸지 않는다.
- APPLIED commit 후 같은 completion body를 다시 받으면 저장된 APPLIED/COMMITTED 결과를 반환한다. terminal 멱등 재응답을 stale revision 거절보다 먼저 판정한다. 409 뒤 자동 revision 변경/force/rebase는 없다.
- **MAT-260 신규 Backend DTO와 실제 HTTP 공유 계약 19사례 검증은 완료됐다.** 최종 fixture는 22,903 bytes, SHA-256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`다. MAT-262 client의 실제 소비와 최종 self-audit에서 초기 연동 미확인 FAIL을 해소했다. 이는 로컬 합성 입력의 실제 HTTP/직렬화·클라이언트 계약 검증이며 운영 원천 수집이나 배포 검증은 아니다.

## 6. 빈 관계 이름 — 승인된 D2 정책

기존 ‘빈 이름은 모두 보류’ 추천은 안전하지만 35곳이 계속 빈 원천에서는 매일 관계 교체가 계속 막힐 수 있다. 코드가 관계 identity이고 이름은 표시값이라는 기존 도메인 계약을 활용한다.

**승인된 처리:** 두 코드와 문법이 유효하고 이름만 비어 있으면, **동일하게 검증한 run의 기본 업종 item에서 같은 코드의 이름을 찾은 경우에만 보완**한다. 예: `0001→0003`의 허용명이 비었지만 같은 회차의 `indstrytyCd=0003, indstrytyNm=토목건축공사업`이 있으면 그 값을 사용한다. 코드 매핑이 유일한지 검증하고 원문 빈 토큰은 그대로 보존한다.

- 과거 DB 이름/다른 회차/부분 문자열/코드별 하드코딩/즉석 API 호출로 채우지 않는다.
- 같은 run에도 코드가 없거나 이름이 충돌하면 관계를 보류하며 **그 run의 전체 관계 교체를 보류**한다. 기본 마스터의 정상 항목은 저장한다.
- 이름이 이미 있는 원문과 기본 이름이 다르다고 자동 덮지 않는다. 같은 쌍의 상충하는 이름은 검토 대상으로 분류한다.
- 매니페스트와 원문을 통해 보완 출처를 재현할 수 있게 하고 응답에 resolvedNameCount를 남긴다. nullable 이름 관계/빈 표시값을 live 테이블에 넣는 스키마 변경은 필요 없다.
- 회차 정보 없는 기존 FAILED payload는 다른 날짜 페이지를 임의로 묶어 이름을 보완하지 않는다. 기본 정보만 복구하고 관계는 보류하거나 새로운 전체 수집으로 해결한다.

이 정책은 총괄이 전달한 “승인할께”의 상세 범위와 MAT-262의 같은 회차 이름 보완·최종 보류 집계 계약에 포함된다. 새로운 이름 추정/다른 run 보완으로 확대하지 않았고 MAT-260 구현·fixture 검증에 반영됐다.

## 7. MAT-259 / MAT-260 전달 범위와 commit

### MAT-259: 방향과 불완전 입력의 보존

제품 커밋1 완료: `e9f2d94918a9c1cbcdba64c89941e5023284463c` — `fix: MAT-259 업종 제한·허용 방향과 관계 근거 보존`. 아래는 완료된 slice의 승인 범위 요약이며 상세 구현·독립 test/review는 이 커밋의 plan에 보존된다.

- 259-1 parser: 제한/허용 매핑, 양쪽 endpoint 허용, 쌍 identity, 중복/자기/충돌 검증.
- 259-2 command/mapper가 source 코드와 원래 fetchedAt을 보존. 바깥 item 기반 whole-set 교체 제거. 아직 run 완료 증명이 없는 기존 ingest는 **확인된 쌍의 비파괴 반영**만 허용하며 이는 legacy 입력 호환 정책이다. 새 run publication이 최종 일일 교체를 담당한다.
- 다른 쌍은 유지, 같은 쌍 더 최신 근거만 반영, 같은 payload 재호출 no-op, 오래된 tombstone 부활 금지. 존재하지 않는 제한 마스터는 임의 활성 생성하지 않는다. 259 단독 단계는 기존 실패 경계를 유지하고 260에서 격리한다.
- 259-3 공고 방향 음성/legacy/부분 페이지 회귀와 self-audit. snapshot writer의 현재 정방향 조회는 유지한다.
- 259 단독으로는 완전 회차 교체 기능 완료가 아니다. 정상 방향과 데이터 보존을 개선하는 독립 안전 변경이다. 최종 MAT-261 Done은 260+Pipelines 연동 후 판단한다.
- 실제 MAT-259는 migration/API 추가 없이 구현·검증됐다. 기존 V57/V58/V59 근거와 제약을 유지하며 공통 Job·새 schema/API는 MAT-260에 남겼다.

### MAT-260: 오류 격리·재처리·최소 회차 publication

제품 커밋2 완료: `bbadd2cf2f58c623ff2c59a0200ce9e1eea2fa44` — `fix: MAT-260 업종 오류 격리와 전체 수집 관계 반영`. 아래는 승인된 구현 범위 요약이며 실제 119경로, 상세 test/review/실패 이력은 이 커밋의 plan에 보존된다.

- 260-1 기존 raw 상태를 공통 Job으로 이관하고, 최소 연결/실패/run DDL과 마스터 최신 원문 컬럼을 연결한다.
- 260-2 parsedItems/itemFailures/batchFailure, 빈 값과 실패 구분, 같은 run 이름 보완, 집계/오류 격리.
- 260-3 공통 Job handler/policy·finalizer·명시적 재처리, 권한·동시성·최신성·기술 실패 보호. 기존 6종 Job 회귀를 함께 확인한다.
- 260-4 run 등록/귀속/완료 검산, diff 산출/원자 publication, 공개 fixture로 end-to-end 검증 및 self-audit.

이 범위는 승인된 MAT-260 internal API/DTO, sync-run/processing-attempt, 공통 Job type/실제 linkage, 오류 코드, V127/V128과 대응 검증으로 구현됐다. 정확한 최종 파일과 step 결과는 MAT-260 커밋의 plan이 소유한다. 이번 복원은 새 capability·저장 구조·repository slice를 추가하지 않는다.

## 8. 오류 격리·재처리 계약

- parse result: parsedItems/itemFailures/batchFailure/itemCount. 기본 정보가 유효한 item은 저장하고 관계 상태는 VALID/EMPTY/DEFERRED로 구분한다.
- 코드·이름 필수값/DB column 길이/중복 충돌은 입력 오류다. itemIndex와 scope(ITEM/RELATION), groupIndex, errorCode/field를 보존한다. DB 장애/예상하지 못한 예외를 item 실패로 바꿔 성공시키지 않는다.
- 해석을 끝낸 페이지에서 공통 Job의 succeededItemCount(기존 API의 processedItemCount)·failedItemCount는 item 위치별로 겹치지 않으며 업종은 excludedItemCount=0, succeeded+failed=itemCount다. 해석 자체가 끝나지 않은 기술 FAILED를 전항목 입력 오류로 집계하지 않는다. savedMasterItemCount와 deferredRelationItemCount만 업종 연결 행의 보조 결과로 둔다. savedMaster는 관계 보류 item을 포함하고 deferred는 failed의 부분집합이다. common 집계를 다시 저장하지 않는다.
- batch 입력 실패 또는 정상 item·저장한 기본 정보가 모두 없는 전항목 실패→FAILED, 오류0→PROCESSED(정상0건 포함), 오류가 있고 정상 기본 정보 또는 정상 item 성과가 있으면PARTIAL이다. 모든 관계가 보류돼 succeeded=0이어도 기본 정보를 저장했다면PARTIAL이다. V31은 이미 PURCHASE_ITEM의 zero-success PARTIAL을 별도 허용하므로 그 기존 의미를 보존하며 INDUSTRY_MASTER에만 같은 CHECK 분기를 추가한다. 업종 finalizer가 savedMaster>0 또는 succeeded>0을 검증한다. 다른 5종의 succeeded>0 조건을 완화하지 않는다.
- **처리 상태·token·processingAttemptCount·nextRetryAt·공통 결과·종료 시각은 공통 Job만 쓴다.** 원문 테이블은 불변 입력과 current/published Job 연결을 소유한다. 업종 독자 lease/scheduler/failure recorder/처리 version은 추가하지 않는다.
- 원문은 insert-if-absent다. 종료한 FAILED/PARTIAL의 duplicate ingest는 current Job 결과를 반환하며 재실행하지 않는다. 명시 복구와 기술 retry를 구분한다.
- `POST /source-payloads/{sourcePayloadId}/processing-attempts` 입력은 reprocessKey UUID + expectedProcessingJobId다. 현재 FAILED/PARTIAL만 대상으로 하며 source/operation/raw/fetchedAt/force를 입력받지 않는다. **새 공통 Job 한 건**을 같은 원문에 연결하고, 이전 terminal Job·실패 기록은 그대로 둔다. 실패 Job을 RECEIVED로 reset하거나 기존 retry 횟수를 초기화하지 않는다.
- `industry_source_payload_job_links`는 원문↔Job 소속, 이전 Job, INITIAL/REPROCESS/LEGACY 구분, reprocessKey, parser contract version 및 업종 보조 집계만 가진다. 상태/공통 집계/처리권의 두 번째 장부가 아니다. Job PK/FK, `(sourcePayloadId,reprocessKey)` unique, 같은 원문의 이전/current/published Job에 대한 복합 FK로 연결과 멱등성을 보존한다.
- 재요청은 key에 연결된 Job을 먼저 찾아 같은 expected Job이면 동일 접수/결과를 반환한다. key의 다른 입력은409. 새로운 key는 이전 terminal Job → payload를 잠근 뒤 current Job 일치를 재확인하고 새 Job/link/current pointer를 같은 TX로 저장한다. 동시 다른 key는 하나만 접수되며 다른 요청은409다. 기존 Job의 늦은 worker/실패 기록은 공통 token 조건으로 거절한다.
- common Job requestKey는 서버가 만드는 업종 namespace를 쓰며 최초 key는 원문 requestKey로, 복구 key는 payloadId+reprocessKey로 결정한다(250자 이내). insert 충돌 때 type/실제 소속도 검증한다. 이것은 **실행 Job의 멱등 key**이고, 외부 원문의 requestKey/fetchedAt을 바꾸거나 재업로드해 중복 방지를 우회하는 일이 아니다.
- parser 준비는 TX 밖에서 수행한다. 업종 finalizer는 기존 WriteGuard로 실제 token을 잠가 검증한 뒤, 기본 마스터·항목 실패·보조 집계·공통 Job 완료를 같은 TX에서 확정한다. 원문-current Job 일치도 검사한다. live 관계는 여기서 쓰지 않는다.
- 기술 장애는 위 TX를 rollback하고 기존 FailureService/RecoveryService가 같은 Job의 RETRY_WAIT→재선점, 소진→FAILED를 맡는다. 영구 입력 실패는 자동 retry하지 않는다. 공통 복구가 terminal FAILED/PARTIAL을 자동 재개하도록 바꾸지 않는다. 응답 유실/worker 중단은 기존 claim timeout/token 정책을 사용한다.
- 업종 Job의 collection_run_id/collection_operation은 null이다. 업종 syncRunId는 raw의 별도 FK이며 공고 run/window/coverage로 위장하지 않는다. 공통 WriteGuard의 실제 연결 조회에 업종 전용 typed 분기를 추가해 link→raw와 type/current Job 소속을 검증한다. bound/window Job으로 잘못 연결한 업종은 거절한다. 공통 detailRaw에 테이블 이름만 추가하면 업종 raw에 없는 collection/deleted 컬럼을 읽게 되므로 그 방식은 사용하지 않는다.
- 마스터 최신성은 기존 `industries`에 last_source_payload_id FK와 source_fetched_at을 추가해 원래 (fetchedAt, sourcePayloadId)로 비교한다. legacy는 현재 updatedAt을 baseline으로 한 번 고정하고 원문 ID는null로 둔다. baseline보다 늦은 수집만 갱신하며 같은 원문의 재처리는 최신성을 올리지 않는다. 별도 master_source_versions 테이블은 필요 없다.
- MAT-260 이후 회차 없는 원문 복구는 기본 정보/해석 근거만 복구한다. 관계를 바꾸려면 새 검증 FULL run이 필요하다. 따라서 옛 FAILED 복구로 옛 쌍이 부활하거나 최신 집합이 삭제되지 않는다. MAT-259의 비파괴 개별 반영은 260 연결 전 전환 단계에만 남는다.
- 과거 FAILED인데 관계/sync marker 등 부분 반영 근거가 있으면 기존 분리 TX의 불명확한 상태일 수 있다. 단순 파서 실패로 간주하지 않고409 LEGACY_BASELINE_UNVERIFIED로 보류한다.
- GET payload 상태/집계와 Job별 keyset 실패 조회(기본50, 최대200)를 제공한다. 실패 이력은 원문/Job FK+itemIndex로 연결하고 raw item을 복제하지 않는다. 공통 FailureService는 exception.message를 자르기만 하고 Coordinator는 예외를 로그에 넘기므로 자동 비식별화가 있다고 가정하지 않는다. 업종 입력/저장 경계에서 안전한 code와 ID로 예외를 변환하고 raw를 담은 cause도 전달하지 않는다. 권한/fence 거절은 원래 분류를 유지한다. 응답·로그에 raw/requestParams/resultMsg/외부 key를 출력하지 않는다.

## 9. 승인된 API·스키마 범위 — 구현 상세는 MAT-260 커밋에 보존

모든 API는 기존 `/internal/**` ROLE_INTERNAL_API, CommonResponse, DTO→input port→service→output port→jOOQ 구조를 따른다. 사용자 JWT는 허용하지 않는다. 공유 internal credential을 개인 운영자 인증으로 포장하지 않는다.

| 경로(/internal/v1/nara/industry-master 기준) | 계약 |
| --- | --- |
| 기존 POST `/source-payloads/ingest` | syncRunId/pageNo 선택 추가. 200 접수 결과+current processingJobId+relationPublicationStatus. 기존 client 호환을 위해 진행 중 Job은 접수 상태 RECEIVED로 표시하고 실제 PROCESSING/RETRY_WAIT는 GET에서 확인 |
| POST `/sync-runs` | 고정 수집 계약 등록. 200 새/중복 동일 run. key 계약 충돌409 |
| GET `/sync-runs/{syncRunId}` | 상태/부족·실패·보류 페이지와 안전한 집계. raw 없음 |
| POST `/sync-runs/{syncRunId}/completion` | expectedRunRevision. 200 APPLIED/INCOMPLETE/BLOCKED와 미수신·처리중·실패·최종 보류 집계; 경쟁/stale409. 호출자가 APPLIED를 검사 |
| GET `/source-payloads/{sourcePayloadId}` | 원문 없는 current processingJobId·공통 상태·집계·relationPublicationStatus |
| POST `/source-payloads/{sourcePayloadId}/processing-attempts` | reprocessKey+expectedProcessingJobId. 200 Job 접수/중복 결과; 비대상/stale/key 충돌409 |
| GET `/source-payloads/{sourcePayloadId}/processing-attempts/{processingJobId}/failures` | 실제 원문-Job 소속을 검사하고 keyset 위치/분류만 반환. 최대200 |

입력400, 없음404, 미인증/인가401/403, 시스템5xx. IndustryErrorCode에 필요한 도메인 코드를 추가한다. 새 API 전체에 권한/경계 테스트가 필요하며 HTTP 변경을 N/A라고 기록하지 않는다.

### 9.1 기존 5개 신규 테이블 제안의 처분

| 이전 제안 | 재사용 우선 수정안 | 새로 남기는 이유/없애는 이유 |
| --- | --- | --- |
| industry_source_payload_processing_attempts | **축소:** industry_source_payload_job_links 한 개 + 기존 공통 Job | 중복 상태/token/공통 집계 삭제. 불변 원문 한 건의 여러 명시 복구 Job, 이전 실패 보존과 reprocessKey 멱등 연결만 별도 필요 |
| industry_source_payload_item_failures | **유지** | 공통 Job의 error_message 한 칸으로 item/group/분류/과거 Job별 실패를 표현할 수 없음. 다른 수집의 실패 테이블은 해당 도메인 raw FK에 묶임 |
| industry_master_source_versions | **신규 제거:** industries 컬럼으로 흡수 | 업종별 최신 원문 포인터/수집시각 한 벌이면 충분. 별도 1:1 현재 버전 장부를 만들 이유 없음 |
| industry_master_sync_runs | **유지** | 전체 페이지 수집의 identity·완결성·publication. 공고 window 실행/coverage와 수명이 다름 |
| industry_master_sync_state | **신규 제거:** APPLIED run에서 현재 기준 조회 | 기존 V59 행은 잠금에만 이용. mutable 현재 상태를 그 immutable 행에 저장하지 않음 |

**승인된 최소 신규 테이블은 3개**다. 2개로 줄이려고 원문-Job 연결을 key 문자열/JSON으로 숨기거나 공통 Job에 업종 전용 raw FK를 억지로 넣지 않는다. `nara_range_collection_attempts`는 window 예약/수집 lease이므로 raw 재처리 이력으로 재사용하지 않는다. V59 sync_versions도 `(sourceIndustryId,sourcePayloadId)`별 과거 whole-set 근거여서 여러 페이지의 새 FULL publication으로 가장하지 않는다.

승인 범위의 DDL 구성은 V127/V128로 구현됐다. 아래는 공동안의 책임 구분이며 실제 컬럼·제약·이관 검산은 MAT-260 커밋의 migration과 전용 plan §5에 보존한다:

1. 기존 `nara_source_payload_processing_jobs`: INDUSTRY_MASTER type/업종 전용 PARTIAL 분기, 업종의 common run/operation/business/query null 제약 추가. 기존 6종 상태·claim·retry 조건과 V31 PURCHASE_ITEM 예외는 보존한다. 업종 전용 상태 컬럼은 추가하지 않는다.
2. 기존 `industry_source_payloads`: current/published_processing_job_id, nullable sync_run_id/page_no/content_hash, unique(run_id,page_no) 및 run/page 동시 null 또는 동시 존재 CHECK. 원문-Job 복합 FK는 같은 TX의 초기 raw/link 생성이 가능하도록 deferred 검증을 사용한다. run 없는 legacy를 날짜별 연결하지 않는다. 게시 후 published 선택과 run membership을 바꾸지 않는다.
3. 새 `industry_source_payload_job_links`: 앞 절의 최소 연결/업종 결과 컬럼. current/published 포인터는 반드시 같은 원문에 속한 Job을 가리킨다. 재처리 key와 이전 Job도 관계형 제약으로 보존한다. 기술 retry 각각의 별도 append 장부는 만들지 않고 기존 Job attemptCount를 사용한다.
4. 새 `industry_source_payload_item_failures`: 원문-Job 소속 FK, item/group 위치, scope/code/field. raw item은 복제하지 않으며 성공 이후 과거 실패도 보존한다.
5. 새 `industry_master_sync_runs`: producer key unique, 고정 scope/query/page size, expected count, revision/status, previousAppliedRunId 자기 FK, 시작/완료 시각, parser contract version, 최종 manifest digest/검산·차이 집계. 필요한 최신 APPLIED 조회 index를 둔다. page와 선택 Job은 raw/FK로 관리하며 manifest JSON이 무결성을 대신하지 않는다.
6. 기존 `industries`: last_source_payload_id/source_fetched_at. 기존 `industry_inclusion_relations`: sync_run_id와 deactivated_by_sync_run_id nullable provenance. sourcePayloadId는 해당 쌍의 실제 원문 근거이며 임의 대표 page로 바꾸지 않는다. 변경 없는 쌍의 이번 관측은 고정된 run 입력으로 재현한다.

이관은 V16→V18의 기존 raw→Job 전례를 따른다. 과거 원문마다 LEGACY link와 Job을 만들고 저장된 상태/공통 집계를 검증해 보존한 뒤 current 연결을 필수화한다. 기존 status/processed_at/공통 count/error 컬럼과 markProcessed/markFailed 쓰기 경로는 이관 후 제거하여 이중 상태 소유를 남기지 않는다. 과거 자료로 복원할 수 없는 item 실패/보조 집계는 만들어내지 않고 LEGACY의 미상으로 표시한다. CHECK에 맞지 않는 과거 행은 숫자를 고쳐 통과시키지 않고 migration을 중단한다. 제품 배포 시 이관을 수집 정지 구간에 수행하고 구·신 writer를 동시에 실행하지 않는다.

기존 V57/V59/Flyway 이력을 수정하지 않고 jOOQ 생성 코드는 직접 편집하지 않는다. 원문·마스터·관계·과거 sync marker를 초기화하지 않는다. 구버전 application은 이관된 Job/상태를 읽지 못하므로 rollback은 수집 중단과 호환성 확인이 필요하며 상태 위조/down delete로 해결하지 않는다.

### 9.2 공통 코드 변경 비용과 재사용 경계

- 기존 dispatcher/coordinator/claim/failure/recovery의 처리 알고리즘은 재사용한다. 업종 handler/policy, type/registry 참여, 실제 raw 연결 분기와 입력 오류 비노출 경계가 추가된다. 공통 retry를 terminal 복구 엔진으로 바꾸지 않는다.
- 공통 변경도 공짜는 아니다. enum 전체를 순회하는 registry/recovery, V31 PARTIAL CHECK, V41 type CHECK, WriteGuard의 실제 연결 조회 때문에 기존 6종의 기동·선점·완료·fence·복구 회귀 검증이 필요하다. 업종을 unbound로 연결할 때도 실제 원문 소속 검증을 생략하지 않는다.
- 공통 collection run까지 이관하면 NaraCollectionRunOperation, window 필수값, range attempt/coverage/publication/readiness 계약을 함께 바꾸게 된다. 업종 전용 작은 run보다 범위와 회귀 비용이 크므로 채택하지 않는다. 공통 readiness 합계를 업종 run에 그대로 쓰지도 않는다. 명시 복구의 과거 Job까지 중복 합산하지 않고 raw별 current Job만 선택한다.
- 독자 attempt/state/failure recorder를 계속 유지하는 대안은 공통 코드 영향이 작지만 처리권·재시도·최종 상태를 이중 구현한다. 이번 수정안은 제한된 공통 확장 비용을 받아들이고 기존 엔진에 실행 책임을 하나로 모은다.

주요 코드 근거(이 checkout 기준):

- `mate-api/src/main/resources/db/migration/V16__create_nara_source_payload_processing_jobs.sql`, `V18__contract_bid_notice_source_payload_common_job.sql`, `V31__purchase_item_automatic_section.sql`, `V41__bid_result_collection.sql`: Job 소유권·이관·도메인별 PARTIAL 전례.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/nara/sourcepayloadjob/`: Handler/PolicyRegistry, ClaimService, FailureService, RecoveryService, WriteGuard. terminal 복구와 별도 시도 이력은 현재 제공하지 않는다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/collectionrange/NaraRangeWriteLinkagePersistenceAdapter.kt`: enum별 실제 raw 연결과 window 경계.
- `mate-api/src/main/resources/db/migration/V59__industry_inclusion_relation_sync_versions.sql`: cutoff 행 UPDATE/DELETE 전부 거절, 과거 sync_versions의 원문별 identity.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt`: 기존 마스터 upsert 책임. 최신 원문 비교를 같은 저장 책임에 추가한다.

## 10. 공동 설계의 파일 책임 범위

실제 범위 권위는 최신 승인이 반영된 Linear다. 아래는 공동 설계의 책임별 경로 요약이며 구현 뒤 정확한 파일 목록은 두 child commit과 각 plan이 소유한다. 공동 변경은 126경로다. 이번 복원은 이 목록의 제품 파일을 다시 편집하는 작업이 아니다. repo root 밖 제품 편집은 금지한다. production root는 `mate-api/src/main/java/kr/co/mate/mate_api/`, 테스트 root는 대응 `mate-api/src/test/java/.../`다.

MAT-259:

- `application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt`, `NaraIndustryInclusionRelation.kt`
- `application/service/industry/sourcepayload/IndustrySourcePayloadIngestionMapper.kt`, `IndustrySourcePayloadIngestionService.kt`(원래 fetchedAt 전달)
- `application/service/industry/IndustryMasterSourcePayloadNormalizationService.kt`
- `application/port/input/industry/command/IndustryMasterSourcePayloadNormalizationCommand.kt`, `IndustryMasterSourcePayloadNormalizationUseCase.kt`
- `application/port/out/industry/IndustryInclusionRelationPort.kt`, `command/IndustryInclusionRelationSyncCommand.kt`, `result/IndustryInclusionRelationSyncResult.kt`(의미에 맞는 rename 가능)
- `adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt`, `IndustryMasterPersistenceAdapter.kt`(안전한 잠금/코드순서만)
- `adapter/out/persistence/bid/BidNoticeLicenseLimitInclusionSnapshotWriter.kt`(필요한 주석/방향 방어만)

MAT-260 기존 파일:

- 위 normalization/command/relation writer 중 run provenance·publication 경계를 전달하는 파일
- `application/service/industry/sourcepayload/parser/NaraIndustryMasterPayloadParser.kt`, `NaraIndustryMasterParsedItem.kt`, `NaraIndustryMasterParseResult.kt`, `NaraIndustryMasterBatchFailure.kt`, `NaraIndustryMasterParseErrorCode.kt`
- 업종 sourcepayload ingest service/mapper/input usecase/result/output port/mark commands/result/persistence adapter
- `domain/industry/entity/enums/IndustrySourcePayloadStatus.kt`
- `adapter/input/web/industry/IndustrySourcePayloadController.kt`, ingest request/response/mapper
- `global/exception/IndustryErrorCode.kt`
- `domain/nara/entity/enums/NaraSourcePayloadType.kt`. `application/service/nara/sourcepayloadjob/NaraSourcePayloadJobHandlerRegistry.kt`, `NaraSourcePayloadJobPolicyRegistry.kt`는 새 타입의 자동 등록/정확히 한 구현 검증을 확인하며 필요 없는 production 변경은 하지 않는다
- `adapter/out/persistence/bid/collectionrange/NaraRangeWriteLinkagePersistenceAdapter.kt`의 업종 전용 실제 연결 분기. 공통 coordinator/claim/recovery/failure 알고리즘의 재작성은 범위 아님

MAT-260 신규 타입(구체 책임, 같은 소유 패키지):

- `application/service/industry/sourcepayload/parser/NaraIndustryMasterItemFailure.kt`
- `application/service/industry/sourcepayload/IndustrySourcePayloadProcessingFinalizer.kt`, `IndustrySourcePayloadReprocessingService.kt`, `IndustrySourcePayloadProcessingQueryService.kt`, 업종 Job handler/policy/prepared result/after-commit listener. 별도 FailureRecorder는 만들지 않는다
- `application/service/industry/sync/IndustryMasterSyncRunService.kt`, `IndustryMasterSyncPreparationService.kt`, `IndustryMasterSyncCompletionService.kt`
- `domain/industry/IndustryMasterSyncCompletenessPolicy.kt`, `IndustryInclusionRelationSetPolicy.kt`(plain Kotlin 검산/집합 차이 규칙)
- `application/port/input/industry/sourcepayload/IndustrySourcePayloadReprocessingUseCase.kt`, `IndustrySourcePayloadReprocessCommand.kt`, `IndustrySourcePayloadProcessingQueryUseCase.kt`, 대응 result
- `application/port/input/industry/sync/IndustryMasterSyncRunUseCase.kt`, `IndustryMasterSyncCompletionUseCase.kt`, 대응 command/result
- `application/port/out/industry/sourcepayload/IndustrySourcePayloadJobLinkPort.kt`, `IndustrySourcePayloadFailurePort.kt`, 대응 command/result. 공통 Job port는 그대로 재사용
- `application/port/out/industry/sync/IndustryMasterSyncRunPort.kt`, `IndustryMasterSyncPublicationPort.kt`, 대응 command/result. 마스터 최신성은 기존 IndustryMasterPort에 포함
- `adapter/out/persistence/industry/IndustrySourcePayloadJobLinkPersistenceAdapter.kt`, `IndustrySourcePayloadFailurePersistenceAdapter.kt`, `IndustryMasterSyncRunPersistenceAdapter.kt`, `IndustryMasterSyncPublicationPersistenceAdapter.kt`. 별도 SourceVersion adapter는 만들지 않는다
- `adapter/input/web/industry/IndustrySourcePayloadProcessingController.kt`, `IndustryMasterSyncRunController.kt`, 대응 request/response
- `mate-api/src/main/resources/db/migration/V127__industry_source_payload_common_jobs.sql`, `V128__industry_master_sync_runs.sql` — 실제 신규 3테이블과 기존 필드 확장/이관

파생 command/result는 같은 책임의 기존 소유 파일에 합칠 수 있다. 기능을 위한 책임만 만든다. broad wildcard를 관련 없는 코드 수정 허가로 사용하지 않는다. 새/의미 변경 production 함수 전체의 KDoc·규칙 소유·흐름 주석을 `.agents/rules/10_code_comments.md`에 따라 검토한다.

Pipelines 경로는 MAT-262 plan의 정확한 파일 목록이 기준이며 앞 절의 책임별 경로와 `tests/test_nara_industry_master_payloads.py`, `tests/test_nara_industry_master_dag.py`, `tests/test_backend_client_and_runtime_config.py`, 새 회차 계약 테스트다. **이 checkout에서 수정하지 않는다.** MAT-262의 기존 workflow/plan이 파일과 검증을 소유한다.

## 11. 승인된 회귀 검증 기준과 보존된 실행 결과

아래는 승인된 검증 기준을 보존한 것이다. 구현·독립 test/review의 실제 결과는 child commit의 plan, 최종 전체 QC 및 최신 전달 상태는 §14에 연결한다. 이번 복원에서 Gradle/테스트를 다시 실행하지 않는다.

| 영역 | 입력/상황 | 필수 결과 |
| --- | --- | --- |
| 방향 | 공식0001→0003, 같은 관계를0003 item에서 수신 | DB 한 정방향 쌍, 역방향/자기 관계 없음 |
| 혼합 | 바깥5529의 네 방향 쌍 | included=5529가 반복돼도 source별4쌍 정확 |
| 원문 문법 | 토큰 부족/빈코드/객체형inclsnLcns/무관endpoint/자기/충돌 | EMPTY로 치환 안 됨, 위치/분류와 관계 보존 |
| 마스터/관계 분리 | 정상+기본오류+관계오류 item | 정상 기본 정보 저장, 실패와 savedMaster/보류 집계 일치 |
| 공통 집계 | 업종 모든 관계 보류+기본 정보 저장 / PURCHASE_ITEM 전항목 실패 / 나머지5종 succeeded0 PARTIAL | 업종과 기존 구매품목 의미 유지, 다른5종은 기존 CHECK로 거절 |
| Job 단일 소유 | worker 중단/timeout/retry소진/이전token finalize | 기존 claim/recovery 정책, raw의 별도 상태 쓰기 없음, stale 완료 거절 |
| 원문 연결 | 다른 원문의 Job, 업종의 가짜 common run, 끊긴 current FK | DB FK/업종 typed 연결 검사로 거절, 기존6종 bound/legacy fence 유지 |
| 이름 | 동일run의 정확한 코드 이름 있음/없음/다른run만 있음/충돌 | 같은run 근거만 보완, 나머지보류, 원문 유지 |
| 구 업종 | 허용 마스터 absent/inactive, 제한 마스터 missing/softdeleted | LEGACY 보존/활성승격 금지, projection 불가면 run 게시 보류 |
| 분리 실행 | 같은 날짜 runA page1+runB page2 | 합쳐서 완료 불가 |
| retry | 같은run/page 동일body와 다른body | 동일payload 반환 또는409, 원문 불변 |
| 전체 페이지 | 정확한1..N / page2 시작 / 누락 / 초과 / 잘못된body.pageNo | 올바른집합만 완료가능 |
| 개수 | 다른totalCount/page size/중간짧은page/같은코드중복 | sum만 맞춰서 통과 금지, 기존관계0변경 |
| 정상빈값 | A item EMPTY이나 다른item A→B 존재 | 전체쌍 합집합에B 유지; A item만으로삭제금지 |
| 완전집합 교체 | 기존A→B,A→C; 검증run에A→B,A→D | C만비활성,D추가,B보존, 원문/옛row보존 |
| 불완전 | 실패/보류/미해결 이름 한 개 | 정상마스터 저장 가능, live 관계 publication0건 |
| 전체0건 | 명시정상total0+empty / items 누락 | 정상빈증거와오류구분, 전체0건은BLOCKED·관계0변경·APPLIED금지 |
| 기술 장애 | 기본 정보/Job 완료 중 또는 publication diff 저장 중 DB실패 | 각각의 finalizer 전체rollback; 전자는 공통 기술retry, 후자는 관계+run+게시선택 모두rollback |
| 원자 조회 | completion과snapshot writer 동시실행 | source 잠금 규칙으로 구/신 집합 혼합 없음 |
| 경쟁 | 같은 previousAppliedRun에서 두run completion/준비중payload 재처리 | APPLIED 기준/current Job/revision 대조409, 늦은run이덮지않음 |
| 멱등 | completion응답유실/같은reprocessKey 반복/다른key 동시복구 | 1회반영+같은Job, 기존terminal Job·항목실패 보존, 동시복구 한 건만 접수 |
| V59 보호 | SELECT FOR UPDATE 잠금 경쟁 / UPDATE·DELETE | 잠금은 직렬화, mutation은 기존trigger로 계속 거절, cutoff 불변 |
| 단계별 결과 | 페이지PARTIAL의 빈이름을 같은run에서 해소 | 페이지Job/과거실패 유지, run최종보류0일 때만 APPLIED, 단계별 집계를 혼동하지 않음 |
| 오래된복구 | 새run게시뒤 옛FAILED replay | 기본/관계최신성보호, 옛쌍부활/삭제불가 |
| 공고 음성 | A→B만있고 요구A/B 공고 각각 | 요구A에는B, 요구B에는A미추가; current/fingerprint/index 일치 |
| 보안 | 없음/잘못된token/일반JWT/internal token |401/403/정상; raw/키/exception 원문 비노출 |
| migration | V126+legacyFAILED/oldmarker/관계 이력/잘못된 과거 집계 | 원문·관계·marker·기존상태 보존, 불명 근거 위조 금지, 잘못된 집계는 이관중단, 날짜추정run귀속 없음 |
| 공통 회귀 | 기존6종 registry/claim/finalize/recovery/WriteGuard | 타입 누락으로 기동 실패 없음, 기존 terminal/timeout/window 및 PURCHASE_ITEM 의미 유지 |
| Pipelines | PARTIAL/RECEIVED/누락/BackendBLOCKED | DAG 전체완료로오인안함, 최종APPLIED검사 |
| Pipelines retry | 영구409/FAILED vs timeout5xx | 기존wrapper로영구재시도중단/같은요청기술retry |

기존 parser/ingestion/persistence/reconciliation/migration/controller와 공통 Job registry/claim/recovery/writeguard 테스트를 검토한다. 새 `IndustryMasterSyncCompletenessPolicyTest`, `IndustryMasterSyncCompletionIntegrationTest`, `IndustryMasterSyncConcurrencyTest`, `IndustryMasterSyncRunControllerTest`, `IndustrySourcePayloadReprocessingIntegrationTest`, `IndustrySourcePayloadProcessingSecurityTest`를 추가한다. DB 결과·원자성·역방향 음성을 실제 검증하며 mock 호출만으로 PASS하지 않는다. 독립 test workflow가 실제 diff 기반 matrix와 정확한 공통 테스트명을 최종 작성한다.

Backend focused/통합 검증 명령 예시(이번 복원에서는 실행하지 않음; MAT-259/260 및 최종 QC 실행 근거는 §14):

```text
.agents/bin/gradle-safe test --tests '*NaraIndustryInclusionRelationParserTest' --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*IndustryInclusionReconciliationIntegrationTest' --tests '*IndustryInclusionMigrationConstraintTest' --tests '*IndustryInclusionSyncVersionMigrationTest'
.agents/bin/gradle-safe test --tests '*NaraIndustryMasterPayloadParserTest' --tests '*IndustrySourcePayloadIngestionServiceTest' --tests '*IndustrySourcePayloadReprocessingIntegrationTest' --tests '*IndustrySourcePayloadProcessingSecurityTest' --tests '*IndustryMasterSync*Test'
```

총괄 inspect:

```text
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

Gradle는 이 wrapper만 사용하고 machine lock을 우회하지 않는다. 설계 중 불필요한 build는 하지 않는다. Pipelines 검증 명령은 별도 repo workflow가 정하며 이 대화에서 실행하지 않는다.

## 12. 실행·전달 순서와 release 호환성

1. dev 기준 MAT-261 → MAT-259 → MAT-261 → MAT-260 → MAT-261의 로컬 구현·검증·통합을 완료했다. 259 커밋 `e9f2d94918a9c1cbcdba64c89941e5023284463c`, 260 커밋/현재 HEAD `bbadd2cf2f58c623ff2c59a0200ce9e1eea2fa44`이며 각 전용 plan/test/review는 해당 commit에 보존한다.
2. 이번 복원은 실제 MAT-261 branch에서 공동 plan identity와 승인 기록을 되돌리고 최종 실행 증거를 연결한다. `approved/ready`, `linear_issue: MAT-261`, `active_track: MAT-261-industry-collection-recovery`를 유지한다.
3. 사용자는 2026-10-08 “좋아”로 테스트 줄바꿈4곳만 정리 → 형식 집중검사 → 전체 검증 → Backend 공동 Draft PR 재개를 승인했다. 제한된 수정·집중검사·독립 재리뷰·전체 QC는 완료됐으며 다음 계획 전용 commit과 Draft dev PR은 총괄이 수행한다. 무제한 재시도나 merge/운영 승인으로 확대하지 않는다.
4. Backend 261→dev PR 하나(259/260 commit 구분)와 MAT-262 Pipelines 별도 PR 계약을 유지한다. Backend 제목 MAT-261, 본문 Fixes MAT-261/MAT-259/MAT-260 및 Refs MAT-237와 MAT-19 최소 범위를 연결한다. 이번 복원 채팅은 branch/commit/push/PR/Linear/다른 채팅 메시지를 변경하지 않는다.
5. MAT-262는 `2f0b2d82f4b0a77545deec0f4feb72f491d6948e`와 [Draft PR #48](https://github.com/mate-pjt/mate-pipelines/pull/48)로 전달됐다. verify CI SUCCESS, publish/deploy SKIPPED다. Backend 실제 DTO·공유 fixture 검증과 양쪽 독립 test/review는 완료됐지만 Backend 공동 PR/CI 및 운영 전환은 별도 전달 단계다.
6. V127 raw→Job contract 이관 전 producer와 구 writer를 정지·배수하고 전환 순서를 승인해야 한다. 새 schema 뒤 구 binary만 되돌리는 rollback은 호환되지 않는다. 운영 proxy 정확3개 route, 문서 dirty 변경 정리와 운영 전환 승인이 남았다. 준비 전 Pipelines를 운영 활성화하지 않는다.
7. 최종 QC 통과나 Draft PR 게시를 전체 병합·운영 완료로 기록하지 않는다. MAT-19의 남은 업종 행 자체 비활성화·운영 알림·넓은 변경 리포트·분류 검토도 완료로 처리하지 않는다.
8. rollback/forward fix는 기존 원문·과거 Job·관계·공고 근거를 보존한다. 운영 DB 초기화·보정·실제 재처리·DAG 재개·서버 변경·운영 배포·main 병합은 이번 복원과 재개 승인 범위 밖이다.

## 13. 기존 데이터·운영 보정 절차

DB 초기화는 필요하지 않다. 기존 payload/마스터/관계 이력/공고를 유지하면서 새 검증 run의 차이를 반영한다. 실제 오염 관계 수와 공고 영향 수는 이번 read-only 조사로 확정하지 않았다.

운영 실행을 별도 승인받은 뒤 다음 순서로 진행한다.

1. 변경 전 backup/recovery point와 안전한 ID/집계를 확보한다. 원문은 제한된 서버 경계에서만 해석하고 이슈/로그에 복사하지 않는다.
2. 과거 FAILED를 날짜만으로 모아 완전 run으로 승격하지 않는다. 기존 원문 복구는 기본 정보와 검증 가능한 개별 근거 복구로 한정한다. 전체 관계 삭제 근거는 새 프로토콜로 수집한 검증 run이어야 한다.
3. 첫 완전 run의 방향 쌍과 현재 active 쌍을 dry-run으로 대조한다. 이미 저장된 역방향도 원문 근거로 판단하며 SQL 일괄 flip을 하지 않는다. 원천이 명시한 실제 양방향 쌍은 유지한다.
4. 최신 run의 완결성, 보류 0, 변경 집계를 확인한 뒤 승인된 운영 창에서 게시한다. 전체0건은 게시하지 않으며 예상 밖 대량 차이는 검토한다. 원문 수정/force/reset으로 gate를 우회하지 않는다.
5. 업종 관계를 정리한 뒤 기존 `/internal/v1/industry-inclusion-reconciliations`를 bounded cursor로 실행한다. snapshot/current whole-set/fingerprint/index를 기존 use case로 함께 재계산하고, A/B 요구 공고의 방향 음성을 검산한다.
6. 실패하면 마지막 정상 관계 집합을 유지하고 그 시도의 근거만 남긴다. DAG 재개/main 배포는 별도 승인이다. 코드만 rollback해도 이미 바뀐 관계/공고가 자동 복원되지는 않으므로 데이터 복구 계획을 분리한다.

최종 Wiki Update Check는 inspect가 소유한다. 문서 후보는 업종/면허 방향, 원문 복구, 회차 완결성과 publication 언어다. 이 대화에서는 mate-docs를 수정하지 않는다.

## 14. 최신 승인·실행 증거·과거 실패·남은 전달 경계

### 14.1 2026-10-08 재개 승인과 복원 기준

총괄 채팅 `01a0edc7-9174-7d62-a0ac-3cc4e9536880`의 이번 인계와 직접 조회한 [MAT-261](https://linear.app/mate-pjt/issue/MAT-261)(updatedAt `2026-10-08T04:02:12.843Z`, In Progress)을 대조했다. 사용자는 이전 전체 QC 세 차례 실패 보고 뒤 ‘테스트 줄바꿈4곳만 수정 → 형식 집중검사 → 전체 검증 → Backend 공동 Draft PR 재개’에 **“좋아”**로 명시 승인했다. 기존 “승인할께”의 공동 정책·별도 workflow·검증 책임은 그대로 유지한다.

공통 Job 재사용/정확 신규3테이블, FULL 검증 후 live 관계 반영, 원문·과거 Job·관계·공고 이력 보존, 같은 run 기본 코드 이름 보완, 전체0건 보호를 변경하지 않았다. 승인된 공동안 Git blob `9a273e9204821958b77631c45c7c83c1784d029e` 전체를 읽고 복원하며 과거 임시 draft는 사용하지 않았다.

### 14.2 통합된 commit과 실제 계약 검증

| 대상 | 현재 근거·판정 |
| --- | --- |
| Backend MAT-259 | `e9f2d94918a9c1cbcdba64c89941e5023284463c`. 전용 plan/구현·독립 test/review 보존. 당시 inspect 43m53s, 일반5,473=5,469 pass+기존4skip, migration210 pass, coverage PASS. 이후 통합 최종 QC는 §14.3 |
| Backend MAT-260 | `bbadd2cf2f58c623ff2c59a0200ce9e1eea2fa44`. 259 위의 제품 구현·독립 test/review·보완을 포함한119경로. 현재 MAT-261 HEAD에 ff-only 통합; 공동 base 대비126경로 |
| 실제 DTO·공유 계약 | Backend 인증/Jackson/CommonResponse/DB를 거친 HTTP19사례와 Pipelines 실제 client 소비 확인. 최종 fixture22,903 bytes, SHA-256 `45209ba637a8d48b474cbfc76164af9ecfb119971fa65ab051de16dbaa56abde`. 이번 복원에서도 Backend fixture의 실제 bytes/SHA를 읽기 전용 재확인 |
| Pipelines MAT-262 | `2f0b2d82f4b0a77545deec0f4feb72f491d6948e`, [Draft PR #48](https://github.com/mate-pjt/mate-pipelines/pull/48). 공식728 PASS, 별도 경량37 PASS, verify CI SUCCESS. publish/deploy SKIPPED |
| 독립 review | MAT-260 commit plan §19/§22/§25의 수정 후 PASS와 §26.2의 줄바꿈4곳 재리뷰 PASS를 보존. §26.2는 공백만 변경·미해결 finding0이며 최종 전체 QC 자체의 증거는 다음 절 |

현재 ‘DTO 미구현/실제 wire 미대조/self-audit FAIL’ 상태는 해소됐다. 실제 wire 검증은 합성 fixture를 사용하는 로컬 HTTP·직렬화·client 계약 확인이며 운영 NARA 수집이나 서버 배포를 실행했다는 뜻이 아니다. Backend 공동 Draft PR은 이 plan 복원 뒤 총괄이 생성할 예정이고 아직 생성 완료로 표시하지 않는다.

### 14.3 최종 Backend 전체 QC — PASS

2026-10-08 승인 범위에서 테스트 체인 줄바꿈4곳과 필요한 들여쓰기만 정리했다. 비공백·literal/assertion/API 값/timeout/coverage 기준의 의미는 그대로다. focused `ktlintTestSourceSetCheck`는 35.785초 exit0/PASS, 독립 review §26.2도 PASS다. 상세 원본·비교·실행 기록은 MAT-260 commit의 §26–26.2에 보존한다.

총괄의 최종 전체 명령:

```text
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
```

| 항목 | 최종 실제 결과 |
| --- | --- |
| command | exit0 / BUILD SUCCESSFUL / 37m26s |
| 일반 test | XML774, total5,526 = 실행 PASS5,522 + 기존 skip4, failure/error0 |
| migrationTest | XML59, 225 PASS, failure/error/skip0 |
| 보고서 신선도 | 새 XML833개; result.json의 xmlManifestHash `ac47dc0c15748f3d5a949630207433177e157f030a35da9646c1e1128674d2c0` |
| coverage | 실제 `jacocoTestCoverageVerification` 실행·전역 gate PASS |
| 검증 입력 보존 | 119경로 검증 전후 불변, scopeViolation0. 제품78경로 manifest SHA-256 `872a2a46fda0b7295f066ed0e18acaed5345671e1283232881e0d437259d59dd` 유지 |

증거 root는 `/private/tmp/mat260-approved-resume-qc.mfnjeX/`다. `result.json`, `gradle.log`, `test-results/test`, `test-results/migrationTest`, `jacocoTestReport.xml`, `test.exec`, `start-manifest.json`을 보존한다. 이번 복원에서는 result.json과 로그의 실제 coverage task/BUILD SUCCESSFUL, XML root 집계를 read-only로 대조했으며 Gradle·테스트를 재실행하지 않았다.

### 14.4 과거 실패·미완료 기록과 최종 상태의 구분

과거 실패를 성공으로 덮어쓰거나 삭제하지 않는다. MAT-259/260의 당시 전용 plan은 각 commit에, 실행 원본은 기록된 임시 증거 경로에 보존한다. 승인 공동안의 과거 상태 자체는 원본 Git blob에 남아 있다.

| 과거 기록 | 이후 해소 및 현재 상태 |
| --- | --- |
| 10월7일 공동 plan: MAT-260 DTO 미구현, MAT-262 실제 wire 미확인/self-audit FAIL | 실제 Backend DTO·공유 HTTP19사례와 MAT-262 소비 검증으로 해소. MAT-262 plan §13은 과거 이력, §14 이후 최종 self-audit/독립 test/review가 현재 근거 |
| MAT-262 최초 공식722 중721 PASS·안전명령 안내1 FAIL, 독립 test의 CI fixture 전달 F1 | 각 실패 및 보완 기록 유지. 최종 공식728 PASS·경량37 PASS·독립 test/review와 verify CI SUCCESS로 후속 해소. 앞선722 실행 자체를 전부 PASS로 고치지 않음 |
| MAT-260 독립 review F1/F2, 전체 QC의 테스트 격리·DDL 순서 및 coverage 보완 | MAT-260 commit plan §16–25에 최초 finding·제품/테스트 수정·독립 재검증·재리뷰를 보존. 최종 제품78 hash와 §14.3 결과로 판정 |
| Backend 전체 QC 세 차례 실패 후 중단. 마지막은21m49s exit1, 일반5,522 PASS/기존4skip·migration225 PASS였지만 줄바꿈4곳 lint 실패, 최종 coverage gate 미실행 | 새 사용자 “좋아” 승인에 한정해4곳 형식 수정→35.785초 focused PASS→독립 §26.2 PASS→37m26s 전체 exit0/coverage PASS. 과거 command exit1을 PASS로 재해석하지 않음 |
| 공유 fixture22,904 bytes의 끝 빈 줄 형식 문제 | 양쪽 마지막 LF1byte만 제거하여22,903 bytes/최종 SHA로 정리. JSON19사례/배열순서/필드값 의미는 유지했고 형식 보완의 focused 소비 검증을 별도 기록 |

MAT-260의 이전 실패 원본 `/private/tmp/mat260-final-qc-failure.1IENhe/`와 제한 재개 근거 `/private/tmp/mat260-independent-test/format-resume-kitf616a/` 등 상세 경로는 commit plan §26.2에 보존된다. 이번 복원에서 실패 로그나 오래된 증거를 삭제·수정하지 않았다.

### 14.5 남은 위험·문서·운영 경계

- **V127 전환:** 구 writer와 producer를 중단·배수한 뒤 이관/새 앱 전환 순서를 승인해야 한다. 구·신 writer 혼용 금지이며 이관 뒤 구 binary만 되돌리는 rollback은 호환되지 않는다. 실제 운영 전환·DB 보정·실패 원문 재처리는 아직 실행하지 않았다.
- **Infra 미승인:** 운영 proxy 허용 목록의 정확3개 경로 — `POST /internal/v1/nara/industry-master/sync-runs`, `GET /internal/v1/nara/industry-master/sync-runs/{syncRunId}`, `POST /internal/v1/nara/industry-master/sync-runs/{syncRunId}/completion` — 에 대한 별도 Infra 승인/전달이 남았다. 새 route를 이 Backend plan 복원으로 운영 반영하지 않는다.
- **Wiki 보류:** Wiki Update Check는 UPDATE_REQUIRED다. 총괄 인계 기준 mate-docs의 다른18개 dirty 변경 때문에 해당 문서 갱신만 보류됐으며 덮어쓰지 않는다. 문서 미완료를 QC 실패나 문서 완료로 바꾸지 않는다.
- **배포/완료 한계:** Pipelines Draft PR의 verify 성공은 publish/deploy 성공이 아니다. Backend 공동 Draft PR/CI와 최종 검토는 총괄 소유다. 운영 DB·서버·DAG·배포·병합 상태는 이번 작업에서 바꾸지 않았다.
- **MAT-19:** 업종 마스터 행 자체 비활성화, 운영 알림·넓은 리포트·분류 검토는 남는다. 원천 단일 시점 snapshot 보장도 추가되지 않았다. MAT-19 전체를 완료 처리하지 않는다.

### 14.6 이번 복원의 변경·승인 경계

design launcher/refresh/check와 필수6개 skill을 다시 확인했다. 편집 직전 `guard edit implementation_plan.md`의 반환값0을 확인하고 apply_patch로 승인된 Git 공동안을 복원했다. `status: approved`, `readiness: ready`, `linear_issue: MAT-261`, `active_track: MAT-261-industry-collection-recovery`를 유지했다. 최신 MAT-261 승인 근거로 `approve plan` 반환값0과 `PLAN_APPROVED=true`, `PLAN_TRACK=MAT-261-industry-collection-recovery`, `PLAN_WORKFLOW=design`, 같은 PLAN_LABEL을 확인했다. 로컬 승인 기록은 `/private/tmp/mate-backend-codex-state-3052960485/approvals.env`다. workflow check와 diff 공백 검사도 PASS다.

복원 전후 계획 외 tracked3,056파일 내용 SHA-256 집계는 모두 `e6cb00a783e44b34db4b9514a37940041fcf485672c88ea5de533cae10fd5b05`로 동일하다. ignored 파일까지 포함한 계획/.git 외21,091파일의 경로·mode·크기·mtime·ctime·symlink 대상 metadata 집계도 모두 `b94f8a6dc52bb8f5852355fef7107f96e32ee1b0fceb39ee93665be09a6db061`로 일치했다. 두 집계와 파일 수 비교 PASS, plan 외 변경0이다. .git은 저장소 내부 상태여서 metadata 비교에서 제외하고 branch/HEAD 불변과 Git status의 plan 한 파일만 변경됨을 별도 확인했다. 원본 blob 대비 §5.1–5.2 회차 처리, §8 오류 격리·복구, §9.1 신규3테이블 선택 본문도 불변이다.

이번 수정 범위는 `implementation_plan.md`와 허용된 로컬 workflow 승인 기록뿐이다. 제품·테스트·다른 repo·Linear·branch·commit·push·PR·Gradle·운영 상태·다른 채팅 메시지는 변경하지 않는다. 총괄의 계획 전용 commit과 공동 Draft PR을 위한 결과를 보고하고 대기한다.
