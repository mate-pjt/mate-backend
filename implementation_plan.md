---
status: approved
readiness: ready
active_track: MAT-259-industry-inclusion-direction
linear_issue: MAT-259
repository: mate-backend
parent_issue: MAT-261
---

# MAT-259 — 제한 업종 → 허용 업종 방향과 쌍별 저장

2026-10-07 KST 설계 승인 완료. **설계 승인 당시 제품 구현과 검증은 미시작이었다. 현재 구현 결과는 §8에 기록한다.** MAT-261 공동 계획 §7의 MAT-259만 구체화한 계획이다. 총괄 대화에서 사용자가 “승인할께”라고 명시 승인한 사실과 승인 범위를 전달받아 반영했다.

## 1. 근거와 범위

- 작업 경로: /Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-prod-cicd
- 확인한 branch: codex/MAT-259-industry-inclusion-direction
- 조사 HEAD: d4e603e545f7fb49ec4e36b226db7a3dc645554b. 시작 시 제품 diff는 없고 root plan만 공동 초안이었다.
- 범위 원천은 직접 읽은 [MAT-259](https://linear.app/mate-pjt/issue/MAT-259)와 [MAT-261](https://linear.app/mate-pjt/issue/MAT-261). goal/done_when/allowed_files 등의 원문을 별도 범위 계약으로 복제하지 않는다.
- 공동 원본: /private/tmp/mat261-plan.e7UqTd/MAT-261.md. SHA-256 확인값: 5ee21430084b112d6f6c2157116c6fd1408ffaf8be517a367806dfe289840a06.
- 승인된 제품 방향은 완결성이 검증된 최신 회차의 관계 집합 반영이다. 이 slice의 비파괴 개별 반영은 MAT-260 연결 전 전환 단계이며, 영구 additive-only 정책이 아니다.
- 전달은 259 branch → 261 → 260 branch → 261 → dev PR 하나. child 제품 커밋은 구분하고 하위 PR은 만들지 않는다. branch/commit/push/PR/Linear 변경은 총괄 소유다.

MAT-259는 올바른 방향의 관측 쌍을 보존하고, 공고 요구 A에 허용 B만 보강하는 독립 변경이다. 항목별 파서 오류 격리, 빈 이름의 회차 내 보완, 공통 Job 이관, FAILED 원문 명시 복구, 기본 마스터 전체 최신성, 신규 schema/API, 전체 회차 검산·누락 관계 비활성화는 MAT-260 및 총괄 설계 범위다. 실제 운영 조회·보정·재처리·DAG 실행은 이번 설계에서 하지 않는다.

## 2. 현재 코드에서 확인한 문제와 보존할 구조

아래 경로의 Java/Kotlin root는 mate-api/src/main/java/kr/co/mate/mate_api/다.

| 근거 | 확인 결과 |
| --- | --- |
| application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt:26,106–118 | 허용 코드 단독으로 중복 제거하고 2·3번 토큰을 허용, 4·5번을 제한으로 읽는다. 바깥 코드를 제한 코드로 강제한다 |
| application/service/industry/sourcepayload/IndustrySourcePayloadIngestionMapper.kt:55 | 파서의 sourceIndustryCode/sourceIndustryName을 command로 전달하지 않는다 |
| application/service/industry/IndustryMasterSourcePayloadNormalizationService.kt:27–50 | 저장된 바깥 item별로 관계를 묶고 sourceIndustryCode=item.industry.code로 다시 만든다 |
| adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:48–76 | 원문별 marker 확인 뒤 해당 제한 업종의 모든 active 관계를 지우고 입력 목록으로 교체한다 |
| 같은 adapter:177–209 | marker 조회 조건은 동일 sourcePayloadId다. 다른 원문의 fetchedAt 비교가 없다 |
| V57 / V58 migration | 활성 (source_industry_id,included_industry_code) UNIQUE가 이미 있다. 공고 snapshot은 (relation_id,source_payload_id) 복합 FK로 과거 근거를 참조한다 |
| V59 migration | cutoff 행은 UPDATE/DELETE가 금지된다. marker는 source+payload별 관계 수와 exact replay 근거이며, 삭제 원문의 버전이나 완전 회차를 나타내지 않는다 |
| adapter/out/persistence/bid/BidNoticeLicenseLimitInclusionSnapshotWriter.kt:37–61,115–144 | 요구 코드→sourceIndustryId→included 코드 조회는 이미 정방향이다. 허용 코드의 활성 마스터가 없으면 원문 코드/이름과 LEGACY_COMPATIBLE을 보존한다 |
| adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt:saveAll | 기본 업종은 soft-delete를 복원하지 않는다. 기본 정보에는 source fetchedAt 최신성 비교가 없으며 이는 MAT-260 범위다 |

공유 문서는 mate-docs/docs/domain/bid/industry-and-license.md 한 개를 읽었다. 원문에 직접 있는 공고 허용 업종, 업종 마스터에서 보강한 허용 업종, 회사 보유 업종, 검색 색인은 서로 다른 데이터다.

## 3. 확정된 방향 계약과 파서 전략

공식 입력은 [순번^제한코드^제한명^허용코드^허용명]이다. source=제한, included=허용으로 끝까지 전달한다.

- 공식 0001(토목공사업)→0003(토목건축공사업)을 outer=0001과 outer=0003 모두 같은 방향으로 읽는다.
- outer=5529의 5529→7477, 5530→5529, 5532→5529, 7468→5529를 네 쌍으로 보존한다. 여러 제한 코드가 하나의 허용 코드를 가리켜도 정상이다.
- 바깥 item 코드는 관계 양끝 중 하나여야 한다. 어느 끝인지는 방향 결정에 사용하지 않는다.
- identity는 (sourceIndustryCode,includedIndustryCode). 동일 쌍의 두 이름이 같으면 중복 제거하고, 같은 payload 안의 이름 충돌은 전체 정규화를 거절한다. last-wins를 사용하지 않는다.
- 순번은 item 안의 위치다. 서로 다른 item의 같은 순번은 충돌이 아니다. 동일 item 안의 순번 중복 거절은 현재 문법 검사를 유지한다. 동일 쌍이 서로 다른 순번으로 반복되면 최소 순번을 대표값으로 선택한다. 순번 변경만으로 관계 의미가 바뀌었다고 판단하지 않는다.
- 자기 쌍, 빈 코드/이름, 토큰 수·괄호 오류, 양끝과 무관한 outer를 거절한다. A→B에서 B→A를 생성하지 않는다. 원천이 별도 B→A를 명시한 경우에는 독립 쌍으로 검증한다.
- null/blank 관계의 정상 empty 계약과 현행 페이지 단위 파서 실패 경계를 유지한다. 배열/객체를 empty로 읽는 envelope 문제와 정상 기본 정보만 살리는 격리는 MAT-260에서 다룬다. MAT-259가 이를 해결했다고 보고하지 않는다.

## 4. 전체 구현 전략

### 4.1 값 전달과 책임

1. ingest는 저장 결과의 saved.id와 saved.fetchedAt을 mapper에 넘긴다. duplicate 요청의 새 전송 시각이나 처리 시각으로 원래 수집 시각을 바꾸지 않는다.
2. normalization command에 sourceFetchedAt을 추가하고 관계 command는 sourceIndustryCode/sourceIndustryName을 포함한다. 파서·mapper는 DB를 읽지 않는다.
3. application은 모든 item의 관계를 실제 제한 코드별로 합친다. outer 코드의 savedCodes 필터로 다른 제한 코드의 관계를 버리지 않는다. 동일 쌍 충돌을 master 쓰기 전에 검증한다.
4. 기존 normalization TX 안에서 기본 업종을 저장한 뒤 실제 제한 코드의 존재를 확인하고 관측 쌍을 반영한다. 제한 코드가 같은 payload의 기본 item이면 먼저 저장 가능하다. DB와 payload 기본 item 양쪽에 없거나 soft-delete된 제한 코드는 임의 생성·복원하지 않고 정규화 전체를 실패시킨다.
5. isActive=false와 soft-delete를 구분한다. 삭제되지 않은 비활성 제한 마스터의 근거 저장은 현행대로 허용하고, 공고 reader의 isActive=true 조건은 유지한다. 허용 코드에는 활성 마스터 존재를 요구하지 않는다.
6. 이미 저장된 outer 코드와 실제 제한 코드의 합집합을 source command로 만든다. 관계가 없는 outer는 관측 수 0 marker만 남길 수 있고 기존 관계를 제거하지 않는다. 다른 item에서 그 source의 관계를 제공했다면 합쳐진 관측 목록으로 marker를 만든다.

관계의 시각/동률/과거 삭제 판단은 작은 순수 Kotlin IndustryInclusionRelationObservationPolicy가 소유한다. input/output port는 호출자에게 보이는 replay·empty·거절 계약을 문서화하고, adapter는 잠금·조회·INSERT/soft deactivate만 책임진다. 별도 dispatcher, processor, generic sync engine은 만들지 않는다.

### 4.2 기존 필드로 가능한 쌍별 저장안 — 승인 완료

기존 V57/V59와 payload.fetched_at만 재사용한다. relation의 source_payload_id, included 값, sequence_no는 UPDATE하지 않는다. 더 최신의 관측은 기존 쌍 행을 soft deactivate하고 새 행을 만들며, 기존 공고의 복합 FK는 그대로 유효하다.

| 입력과 저장 상태 | 제안 동작 |
| --- | --- |
| 같은 source+payload marker 존재 | 관측 수와 저장된 원문별 행 전체(비활성 포함)를 검산해 같으면 관계/marker 무변경. 다르면 현행 무결성 실패 |
| marker 없음 + payload ID가 V59 cutoff 이하 | 현행 fail-closed 유지. 기록 없는 과거 empty를 신규 입력처럼 적용하지 않는다 |
| marker 없음 + 같은 source+payload 관계 행 존재 | 기존 불완전/손상 근거로 거절. marker를 추측해 보충하지 않는다 |
| 관계 입력 0건 | source별 0 marker만 기록하고 active 관계 0건 변경. 0 marker를 전체 집합 삭제 근거로 사용하지 않는다 |
| 이력이 전혀 없는 쌍 | 검증된 관측을 새 active 행으로 저장 |
| active 쌍보다 새 원문의 fetchedAt이 큼 | 그 쌍만 버전 교체. 이름이 같아도 새 버전을 남겨 최신 관측 시각을 영속화 |
| active 쌍보다 fetchedAt이 작음 | 현재 active 행을 유지하고 해당 원문의 관측 행을 처음부터 비활성으로 보존. 원문별 marker의 관측 수와 행 수를 맞춰 exact replay 가능하게 함 |
| fetchedAt 동일, included 이름 동일 | 의미는 같으므로 payload ID를 결정적인 동률 순서로만 사용. 높은 ID 관측을 active로 두고 다른 관측은 비활성으로 보존 |
| fetchedAt 동일, included 이름 상충 | ID/도착 순서로 승자를 정하지 않고 TX 전체 거절 |
| 쌍의 이력은 있지만 active 행이 없음 | 삭제 원문의 최신성을 증명할 수 없어 자동 복원 거절. MAT-260의 검증된 전체 회차 반영으로 넘김 |

이름 비교에서 source 이름은 같은 payload 내 의미 충돌 검사에 사용하고 원문에 보존한다. 저장 관계가 가진 표시값은 included 이름이다. 다른 payload의 source 이름을 현재 industries.name과 비교해 관계 최신성을 추정하지 않는다.

비활성 관측 행은 “과거에 반드시 active였다”는 뜻이 아니다. 이 관측은 현재 채택되지 않았다는 뜻이며 deleted_at은 처리 시각이다. marker.relation_count는 그 원문에서 정규화한 관측 쌍 수로 유지한다. 기존 marker의 데이터·FK·PK는 변경하지 않고, marker의 empty/nonempty로 회차 완결성을 판단하지 않는다. 최신성에서 deleted_at/created_at/updated_at을 fetchedAt 대신 사용하지 않는다.

이 안은 새 version 테이블 없이 원문별 exact replay와 활성 쌍의 최신 관측을 함께 보존한다. 대가는 이름이 그대로인 새 관측도 관계 버전을 남기고, 늦은 원문도 비활성 관측 행을 남기는 것이다. 이 기록 없이 기존 provenance를 고정한 채 최신 관측 시각까지 기억하려면 별도 저장 필드가 필요하다. 원문 ID 증가만으로 최신성을 보장한다고 주장하지 않는다.

**보장 한계:** 삭제 원문의 fetchedAt은 기존 tombstone만으로 모두 복원할 수 없다. 과거 zero/nonzero marker와 새 관측 marker를 전체 회차 버전으로 간주할 수도 없다. 따라서 삭제됐던 쌍의 정상 재등장까지 자동 수용하는 완전한 최신성은 MAT-259 무마이그레이션 범위에서 보장하지 않는다. 이력이 전혀 없는 쌍의 추가도 전체 원천 집합의 최신성을 증명하는 것은 아니다. 기본 업종 값의 오래된 원문 덮어쓰기 방지는 MAT-260에서 별도 처리한다.

### 4.3 transaction·동시성·실패

- parsing은 기존처럼 TX 밖에서 한다. normalization TX에서 master·관측 관계 버전·marker를 함께 확정하며 DB 오류/충돌/삭제 이력 불명확 시 모두 rollback한다.
- 관계 source가 outer와 달라지므로 master를 먼저 잠근 뒤 다른 source를 추가 잠그는 순서를 피한다. output port에 lockForNormalization(industryCodes)를 두고 master 쓰기 전에 호출한다.
- 잠금 순서는 V59 singleton 행 SELECT FOR UPDATE → outer와 실제 source의 합집합 중 존재하는 industry 행을 코드순 → 정렬된 기본 item 저장 → source별 marker/관계 행이다. V59 행에는 UPDATE/DELETE를 하지 않는다. 소량의 업종 페이지 정규화를 직렬화하는 기존 행 재사용이다.
- synchronize의 직접 호출도 같은 singleton부터 잠그고, 반드시 호출자 TX 안에서 실행한다. normalization에서 이미 획득한 잠금은 같은 TX에서 재사용한다. 공고 snapshot writer가 잠그는 source의 코드 오름차순과 맞춘다.
- IndustryMasterPersistenceAdapter 변경은 코드순 저장·잠금 정렬에만 한정한다. 마스터 upsert 의미·새 field·자동 복구는 추가하지 않는다.
- fetchedAt은 저장된 payload row와 대조한다. command 시각 불일치나 존재하지 않는 원문은 거절한다. source FK·관계 active UNIQUE·marker PK를 그대로 사용한다.
- 새 전체 Job 상태/부분 성공/자동 retry는 추가하지 않는다. 무결성 실패는 기존 MateException(C006)과 FAILED 기록 경계를 사용한다. 명시 복구 API는 MAT-260이다.
- 비밀값·원문 전체·이름/토큰 문자열을 새 오류 메시지에 넣지 않는다. 안전한 payload ID, 코드, 위치와 고정 실패 이유만 남긴다. 인증 경로와 HTTP DTO/응답 집계는 그대로다.

### 4.4 기존 이름과 집계

IndustryInclusionRelationPort.synchronize, SyncCommand, SyncResult 이름을 유지하고 계약/KDoc을 수정한다. sourceFetchedAt 인자와 앞선 잠금 메서드는 업종 저장 경계에만 추가한다.

- synchronizedSourceCount: 이번 호출에서 검증한 고유 source command 수.
- activeRelationCount: 이번에 다룬 source들의 반영 후 실제 active 쌍 수. 입력 관계 수를 active 전체 수처럼 반환하지 않는다.
- deactivatedRelationCount: 이번 호출에서 실제 active→inactive로 바꾼 기존 행 수. 처음부터 비활성으로 기록한 늦은 관측은 포함하지 않는다.
- 위 결과는 내부 관계 저장 결과다. ingest의 received/processed/failed/inserted/updated/skipped는 기존 기본 업종 집계를 유지하며 관계 수나 MAT-260 Job 집계로 바꾸지 않는다.

## 5. 정확한 제품·테스트 경로와 작은 coding steps

경로 축약: P=mate-api/src/main/java/kr/co/mate/mate_api, T=mate-api/src/test/java/kr/co/mate/mate_api. 아래 목록만 실행 계획의 파일 후보이며 최종 범위 권위는 Linear다. 모든 step은 승인된 plan과 implement 전체 전략/step gate 후 수행한다.

| step | 제품 파일 | focused validation |
| --- | --- | --- |
| 259-1 파서 방향 | P/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt; 같은 디렉터리 NaraIndustryInclusionRelation.kt | T/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParserTest.kt, NaraIndustryMasterPayloadParserTest.kt |
| 259-2a 관측 저장 경계 | P/domain/industry/IndustryInclusionRelationObservationPolicy.kt (신규); P/application/port/out/industry/IndustryInclusionRelationPort.kt; P/application/port/out/industry/command/IndustryInclusionRelationSyncCommand.kt; P/application/port/out/industry/result/IndustryInclusionRelationSyncResult.kt; P/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt | T/domain/industry/IndustryInclusionRelationObservationPolicyTest.kt (신규); T/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapterTest.kt (신규); T/adapter/out/persistence/industry/IndustryInclusionSyncVersionMigrationTest.kt (새 시각 인자와 기존 cutoff/replay 검산만) |
| 259-2b ingest 연결 | P/application/port/input/industry/command/IndustryMasterSourcePayloadNormalizationCommand.kt; P/application/port/input/industry/IndustryMasterSourcePayloadNormalizationUseCase.kt; P/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionMapper.kt, IndustrySourcePayloadIngestionService.kt; P/application/service/industry/IndustryMasterSourcePayloadNormalizationService.kt; P/adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt (잠금/순서만) | T/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionServiceTest.kt, IndustrySourcePayloadIngestionServiceIntegrationTest.kt; T/adapter/out/persistence/industry/IndustryMasterPersistenceAdapterTest.kt |
| 259-3 공고 방향·인수 | P/adapter/out/persistence/bid/BidNoticeLicenseLimitInclusionSnapshotWriter.kt (방향·잠금 주석 정정만; 조회 방향 유지) | T/adapter/out/persistence/bid/BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest.kt; T/application/service/industry/IndustryInclusionReconciliationIntegrationTest.kt |

259-2a와 259-2b는 한 저장 계약 변경을 작게 검토하기 위한 연속 step이며 중간 상태를 운영 전달하지 않는다. 신규 signature에 필요한 기존 호출부/직접 호출 테스트의 컴파일 정합성 수정은 2a에 함께 포함한다. sourceFetchedAt은 저장된 값에서만 공급하고 임시로 now를 넣지 않는다. child 제품 커밋은 이 전체 slice가 검증된 뒤 총괄이 만든다.

필수 회귀:

- 259-1: 공식 0001→0003의 양끝 outer, 5529의 네 쌍, 다대일, 동일 쌍/다른 순번, item 간 순번 반복, 동일 item 순번 충돌, 자기 쌍, 양끝 불일치, 이름 충돌, blank/문법 실패.
- 259-2: source 보존, 동일 페이지 양쪽 item 중복, 서로 다른 페이지의 양방향 도착 순서, empty/부분 목록 뒤 기존 다른 쌍 유지, 같은 원문 재호출 전체 불변, payload ID와 fetchedAt 순서가 반대인 사례.
- 259-2: t1이름X→t3이름X→t2이름Y에서 X 유지(동일 의미의 최신 관측도 기억), equal-time 의미 충돌 거절, 늦은 관측의 inactive 이력/marker와 재호출, deleted-only 쌍의 오래된/새 원문 모두 자동 복원 금지.
- 259-2: 기존 zero/nonzero marker exact replay, cutoff 이하 marker 없는 원문 거절, marker/행 불일치 거절, 원문 시각 변조 거절, FK 오류의 전체 rollback.
- 259-2: 제한 코드가 다른 페이지 DB/동일 payload 기본 item에 존재하는 경우, 제한 코드 없음/soft-delete 거절, 비활성 제한 마스터 근거 보존, 허용 코드 미등록·비활성·soft-delete의 legacy 유지.
- 259-2: DB barrier로 같은 쌍 동시 처리와 서로 다른 source 순서의 정규화/공고 snapshot 경합 검증. 활성 쌍 최대 1개, 같은 원문 marker 최대 1개, 다른 쌍 유실 0, 실패 TX 부분 반영 0.
- 259-3: 실제 업종 ingest로 만든 A→B를 공고 요구 A에서 B로 보강. 공고 요구 B에 A는 추가하지 않음. 원문에 없는 B→A/자기 쌍은 DB에 없음.
- 259-3: 허용 B의 마스터 없음에도 snapshot 코드/이름/LEGACY_COMPATIBLE 유지, relation 버전 교체 전 공고의 (relationId,payloadId) FK 및 기존 snapshot 유지, 명시 reconciliation 이후 current 표시·fingerprint·검색 색인의 일관성과 재호출 no-op.
- 기존 whole-set 삭제를 기대하는 업종 수집 테스트는 새 전환 계약에 맞춰 수정한다. 공고 reconciliation 자체의 전체 게시 교체·publication identity·선택 원문 완결성·rollback 테스트는 유지한다. 하드코딩된 기존 역방향 fixture만 뒤집고 기대값을 반복하는 검증으로 끝내지 않는다.

공개 공식 예제와 Linear가 공개한 코드 형태를 최소 inline fixture로 사용한다. 테스트용 이름/시각을 쓰며 운영 원문/credential은 복사하지 않는다. 별도 fixture 파일과 테스트 container는 만들지 않는다.

예정 명령(이번 design에서는 실행하지 않음, 지정 worktree root에서 실행):

~~~text
# 259-1
.agents/bin/gradle-safe test --tests '*NaraIndustryInclusionRelationParserTest' --tests '*NaraIndustryMasterPayloadParserTest'
# 259-2a
.agents/bin/gradle-safe test --tests '*IndustryInclusionRelationObservationPolicyTest' --tests '*IndustryInclusionRelationPersistenceAdapterTest'
.agents/bin/gradle-safe migrationTest --tests '*IndustryInclusionSyncVersionMigrationTest'
# 259-2b
.agents/bin/gradle-safe test --tests '*IndustrySourcePayloadIngestionServiceTest' --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*IndustryMasterPersistenceAdapterTest'
# 259-3 + Linear의 필수 focused 범위
.agents/bin/gradle-safe test --tests '*NaraIndustryInclusionRelationParserTest' --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest' --tests '*IndustryInclusionReconciliationIntegrationTest'
# 총괄 inspect의 최종 합본 제품 QC
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
~~~

test 대화는 실제 diff로 matrix를 독립 작성하고, review도 계약과 실행 근거를 독립 검토한다. implement 완료 시 필수 self-audit 및 변경 함수별 주석 audit의 PASS/FAIL/N/A 근거를 남긴다. public/interface KDoc, 규칙 소유 계층, orchestration 흐름 주석은 .agents/rules/10_code_comments.md 전체를 따른다.

## 6. 기존 데이터 영향·보정·rollback

코드로 확인한 영향 경로는 industry_inclusion_relations → bid_notice_license_limit_inclusion_snapshots → current 표시 업종/fingerprint → 공고 업종 검색 색인이다. 회사 보유 업종을 바꾸는 경로는 아니다. 실제 운영 오염 건수는 조회하지 않았으므로 확정하지 않는다.

총괄의 별도 운영 승인 전 준비할 절차:

1. 안전한 ID/코드/개수 중심으로 기존 active 관계·그 근거 payload·참조 snapshot·현재 게시 공고의 영향 목록과 전후 diff를 만든다. 양방향 중 한쪽을 무조건 오염으로 단정하지 않고 실제 공식 토큰 방향을 대조한다.
2. 잘못된 역방향의 기존 행은 MAT-259가 자동 삭제하지 않는다. MAT-260의 검증된 최신 집합 또는 별도 승인된 보정으로만 soft deactivate한다. 원문·기존 관계 행·공고 근거는 보존한다.
3. 관계가 올바르게 확정된 뒤 기존 IndustryInclusionReconciliationUseCase의 afterRequirementId/limit(최대 500)로 현재 게시의 snapshot·표시·fingerprint·색인을 함께 검산한다. raw 없는 게시나 선택 원문 불완전은 임의 복구하지 않는다.
4. 기존 FAILED requestKey 재전송은 자동 재처리가 아니다. MAT-260의 명시 복구 계약 또는 승인된 새 전체 수집을 사용하며 원문 key/fetchedAt을 바꿔 우회하지 않는다.

DB migration이 없어 schema rollback은 필요 없다. 그러나 구버전 writer를 다시 실행하면 부분 페이지로 전체 관계를 지울 수 있으므로, 제품 코드 revert만으로 안전한 운영 rollback을 보장하지 않는다. 수집 writer 중단·DB 근거 보존·호환성 확인 후 총괄이 rollback/forward fix를 선택한다. 이 설계는 중단·배포도 실행하지 않는다.

## 7. 승인 gate와 인계

| 설계 검산 | 결과 |
| --- | --- |
| 방향·기존 계층 재사용 | 승인 완료. parser→command→실제 source별 저장→공고 정방향으로 연결 |
| standalone test/review | 가능. 기존 API/schema를 유지하고 MAT-260 없이 focused 검증 가능 |
| 독립 전달 결과 | 올바른 방향과 부분 입력 보존. 전체 회차 최신 집합 교체 완료는 아님 |
| rollback | 코드 단위 구분 가능. 데이터 삭제 없음. 구버전 writer의 운영 재가동은 별도 판단 필요 |
| HTTP/API design | N/A: URI·DTO·인증·응답 shape 추가/변경 없음 |
| security-auditor | 외부 입력 검증·역방향 자격 확대·안전한 오류 근거를 검산. 운영 원문/secret 접근 없음 |
| to-issues | 기존 259→260 분할 재사용. 사용자 승인된 단일 최종 PR 예외 유지. 새 Linear 쓰기 없음 |
| 문서 후보 | 업종과 면허 제한 문서의 inclsnLcns 방향 설명. Wiki Update Check 최종 판정/편집은 inspect |
| 실행 검증 | 설계 시점에는 미실행. 구현 실행 결과는 §8에 기록 |

2026-10-07 KST 승인 기록: 총괄 대화(01a0edc7-9174-7d62-a0ac-3cc4e9536880)에서 사용자가 직전 제안에 “승인할께”라고 명시 승인했다. 승인 범위는 §3–5의 MAT-259 실행 계획(기존 관계·공고 이력 보존과 삭제 이유 불명확 관계의 자동 복원 금지 포함), 완전 수집·검증 결과로만 관계 갱신, Airflow 완료 알림 최소 연동의 별도 PR, 합의 범위 내 구현→테스트→리뷰→공동 PR을 단계별 재확인 없이 진행하는 것이다. 운영 DB 변경·DAG 재개·배포는 제외한다. 이 기록은 MAT-259의 상세 기술 범위를 확장하지 않는다.

현재 status=approved, readiness=ready로 갱신하고 workflow approve plan을 기록한다. 이후 구현은 별도의 사용자 가시적 implement 대화에서 이 승인된 계획으로 진행한다. 합의된 범위는 이번 승인을 근거로 workflow의 전략·step 기록과 검증을 수행하며 같은 사용자 확인을 반복하지 않는다. 이번 대화는 승인 기록과 인계만 완료하고 제품·Linear 변경, 브랜치 전환, commit, 테스트는 수행하지 않는다.

## 8. 구현 결과와 인계 — 2026-10-07 KST

구현 대화에서 사용자 승인 예외와 Linear의 동일 승인 기록을 직접 확인했다. `implement` launcher, `refresh-rules`, `workflow check`, 필수 skills를 읽었으며 `MAT-259-approved-four-steps` strategy 및 `259-1`, `259-2a`, `259-2b`, `259-3` approval/guard/완료 기록을 남겼다. 이 승인으로 새로운 제품 범위를 추가하지 않았다.

### 8.1 실제 변경

- 파서의 source/included는 공식 제한→허용 순서다. 양끝 outer, 다대일, 쌍별 이름 대조·최소 순번을 적용했다.
- command와 mapper가 source 코드·이름과 저장된 fetchedAt을 보존한다. service는 모든 item의 관측을 합치고 마스터 쓰기 전에 충돌을 검산한다.
- 순수 관측 정책과 쌍별 저장을 추가했다. 기존 관계의 FK·표시값·순번은 UPDATE하지 않고 비활성화+새 관측 INSERT만 한다. 늦은 관측과 빈 관측 marker를 보존한다.
- 공통 singleton→코드순 마스터→marker/관계 잠금, 호출자 TX 확인, 저장 원문 fetchedAt 대조, 실제 active 수 반환을 적용했다.
- 공고 writer는 조회/저장 동작을 유지하고 방향·잠금 주석만 정정했다. 실제 ingest를 통해 공고 보강·legacy 근거·버전 교체·명시 reconciliation을 검증했다.

### 8.2 실행 근거

모든 명령의 실행 위치는 이 worktree root이며 Backend Gradle은 `.agents/bin/gradle-safe`만 사용했다.

| 단계 | 실행 | 결과 |
| --- | --- | --- |
| 259-1 | `test --tests '*NaraIndustryInclusionRelationParserTest' --tests '*NaraIndustryMasterPayloadParserTest'` | PASS: 21건, BUILD SUCCESSFUL |
| 259-2a | `test --tests '*IndustryInclusionRelationObservationPolicyTest' --tests '*IndustryInclusionRelationPersistenceAdapterTest' migrationTest --tests '*IndustryInclusionSyncVersionMigrationTest'` | PASS: 일반 8건+V59 5건, BUILD SUCCESSFUL |
| 259-2b | `test --tests '*IndustrySourcePayloadIngestionServiceTest' --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*IndustryMasterPersistenceAdapterTest'` | PASS: 35건, BUILD SUCCESSFUL (2m 33s) |
| 최종 집중 검증 | 아래 전체 명령 | PASS: 집중 95건, 추가 실행된 ArchitectureTest 19건, failures/errors/skipped 0; BUILD SUCCESSFUL in 12m 28s |

```text
.agents/bin/gradle-safe test --tests '*NaraIndustryInclusionRelationParserTest' --tests '*NaraIndustryMasterPayloadParserTest' --tests '*IndustryInclusionRelationObservationPolicyTest' --tests '*IndustryInclusionRelationPersistenceAdapterTest' --tests '*IndustrySourcePayloadIngestionServiceTest' --tests '*IndustrySourcePayloadIngestionServiceIntegrationTest' --tests '*IndustryMasterPersistenceAdapterTest' --tests '*BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest' --tests '*IndustryInclusionReconciliationIntegrationTest'
```

| 최종 실행 class | 통과 건수 |
| --- | --- |
| `NaraIndustryInclusionRelationParserTest` | 12 |
| `NaraIndustryMasterPayloadParserTest` | 9 |
| `IndustryInclusionRelationObservationPolicyTest` | 3 |
| `IndustryInclusionRelationPersistenceAdapterTest` | 5 |
| `IndustrySourcePayloadIngestionServiceTest` | 6 |
| `IndustrySourcePayloadIngestionServiceIntegrationTest` | 17 |
| `IndustryMasterPersistenceAdapterTest` | 12 |
| `BidNoticeLicenseLimitSourcePayloadPersistenceAdapterTest` | 13 |
| `IndustryInclusionReconciliationIntegrationTest` | 18 |

검증 로그: `/private/tmp/mat259-2a-final.log`, `/private/tmp/mat259-2b-validated.log`, `/private/tmp/mat259-focused-final.log`. XML 근거는 `mate-api/build/test-results/test` 및 `migrationTest`다.

환경/검증 복구: 첫 Gradle은 sandbox의 공용 cache 쓰기 제한으로 시작하지 못해 같은 wrapper를 필요한 권한으로 실행했다. `ktlintFormat`과 test를 한 명령으로 조합했을 때 기존 jOOQ 작업 dependency 검증에 걸려 두 작업을 분리했다. formatter가 남긴 긴 SQL 줄을 정리한 뒤 변경 파일 한정 formatter는 PASS했다. 제품 기대값을 완화하거나 검증 task를 제외해 통과시키지 않았다.

최종 검증 지연은 읽기 전용으로 확인했다. 실행 약 5분 시점 Gradle 자식 테스트 JVM 77537/77538의 CPU 누적 시간이 증가했고, Thread.print의 Test worker는 각각 Spring 생성자 초기화와 ReflectionUtils 메서드 분석에서 RUNNABLE이었다. 당시 동시성 테스트 대기 또는 성공으로 간주하지 않았다. 프로세스·잠금·컨테이너를 종료하지 않았고 새 Gradle을 중첩 실행하지 않았다. 약 9분 시점 한 JVM은 종료됐고 다른 JVM은 테스트 setUp의 TRUNCATE 응답을 읽고 있었다. 이후 테스트 DB의 pg_stat_activity를 읽었을 때 blocking PID는 없었고 세션별 최근 실행 시각은 갱신되고 있었다. 최종 판정은 12m 28s 뒤의 BUILD SUCCESSFUL과 실제 XML 결과를 사용한다.

### 8.3 Implementation self-audit

기준: 직접 확인한 MAT-259 `done_when/non_goals/allowed_files/risk_checks/validation_commands`, 승인된 §3–5, 최종 production diff와 새 파일, 실행 XML. 아래 PASS는 implement의 focused 증거이며 별도 test/review/final QC를 대체하지 않는다.

| 항목 | 판정과 근거 |
| --- | --- |
| Approved contract | PASS: `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt:19` → `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterSourcePayloadNormalizationService.kt:27` → `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:38`. 공식 방향·outer 양끝·부분 관측 보존·공고 역방향 금지 실행 근거 확인. |
| Scope | PASS: 제품 14개·대응 테스트 8개·기존 plan만 변경. 새 dependency/schema/API/Job 및 다른 repo 변경 없음. branch/commit/push/PR/Linear 변경 없음. |
| Responsibilities | PASS: 파서 문법, service 병합/흐름, `mate-api/src/main/java/kr/co/mate/mate_api/domain/industry/IndustryInclusionRelationObservationPolicy.kt:30`의 최신성·거절 판단, adapter 잠금/SQL로 분리. 변경 production 타입 전체를 읽어 관련 없는 책임 추가 없음 확인. |
| Dependency direction | PASS: 순수 정책에 Spring/jOOQ 의존 없음. jOOQ Record/DSL은 adapter에 유지. input/output command는 순수 값 전달. |
| Data and invariants | PASS: source+included identity, 최소 순번, payload fetchedAt 우선/ID 동률, marker exact replay, empty/부분 입력 보존, 실제 active 집계. V57 active UNIQUE·V58 복합 FK·V59 immutable cutoff/PK 유지. |
| Failure and lifecycle | PASS: normalization TX, JDBC autocommit 거절, singleton→코드순 잠금, SQL 실패 전체 rollback. DB blocking PID로 정규화끼리 및 snapshot과의 경합 확인. 기존 FAILED 기록 경계 유지. |
| External and framework contract | PASS: 승인된 공식 0001→0003 예제와 5529 네 쌍의 토큰 위치를 실제 parser로 검증. jOOQ 생성 타입 컴파일, PostgreSQL FOR UPDATE OF/복합 FK 및 Spring TX 실행 확인. 실운영 원문 미조회. |
| Function documentation | PASS: 아래 함수별 결과에 comment-function-contract/comment-rule-ownership/comment-flow/comment-audit 전체 기준 적용. 주요 공개 계약은 port/KDoc, 정책 이유는 domain, 잠금 수단은 adapter에 위치. |
| Maintainability | PASS: 기존 synchronize/SyncCommand/SyncResult 이름 유지. 별도 dispatcher/processor/generic sync engine 없음. 소스별 이력은 한 번 묶어 쌍별 판단; 새 관측 정책 한 파일로 한정. |
| Validation integrity | PASS: 최종 95건과 migration 5건 통과. 관계 삭제 기대는 승인된 비파괴 계약으로 명시 수정했고 기존 공고 publication/선택 원문/rollback 회귀는 유지. 가짜 역방향 fixture만 뒤집는 것으로 끝내지 않고 실제 ingest 연결 검증. |
| Residual risk | PASS(명시): §8.5의 한계를 완료로 오인하지 않게 기록. 운영 오염 건수·배포 안전성·전체 회차 최신성은 미검증. 전체 clean build/coverage QC는 inspect 소유. |
| 새 API/마이그레이션 검토 | N/A: HTTP shape·인증·schema가 바뀌지 않아 신규 API/migration 계약 없음. 기존 V59 회귀는 실행. |

### 8.4 변경 production 함수별 주석 audit

| 함수 위치 | 판정과 적용 근거 |
| --- | --- |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt:19` | PASS: public 입력·empty·실패 결과 KDoc, 쌍별 중복과 방향 소유 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt:66` | PASS: 순번과 의미 구분을 private 이유 주석으로 명시 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt:73` | PASS: 부분 채택 금지 문법 책임 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt:105` | PASS: 공식 토큰 순서·양끝 소속·자기 쌍 거절 책임 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelation.kt:29` | PASS: public factory 입력·빈 결과 계약 KDoc |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelation.kt:37` | PASS: public factory 안전한 오류·전체 거절 계약 KDoc |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/IndustryInclusionRelationPort.kt:15` | PASS: public 입력 범위·호출자 TX·실패 계약 KDoc |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/IndustryInclusionRelationPort.kt:29` | PASS: 관측/empty/replay/집계/실패·시각 계약은 port가 소유 |
| `mate-api/src/main/java/kr/co/mate/mate_api/domain/industry/IndustryInclusionRelationObservationPolicy.kt:30` | PASS: public 입력·결정 enum·동률/최신성/복원 거절과 이유는 순수 정책이 소유 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:32` | PASS: port 계약 상속, 공통 행→업종 잠금 수단만 설명 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:38` | PASS: port 계약 상속, 검증→정책→SQL 흐름 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:130` | PASS: marker/비활성 포함 전체 행 검산 수단 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:149` | PASS: exact replay의 순번·코드·이름 비교 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:162` | PASS: 직접 호출의 source별 병합 설명 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:171` | PASS: item 순번 독립·같은 쌍 최소 순번과 충돌 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:191` | PASS: 삭제 행도 잠그고 반환에서는 제외하는 의미 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:206` | PASS: JDBC autocommit 거절과 원자성 이유 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:211` | PASS: 저장된 원문 시각 대조 수단 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:227` | PASS: source+payload PK 잠금 수단 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:263` | PASS: immutable singleton을 수정하지 않는 공통 잠금 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:278` | PASS: 원문 join·관계 행만 잠금 설명 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:327` | PASS: FK/표시값 불변과 채택 종료 시각 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:336` | PASS: 처음부터 비활성인 관측의 deletedAt 의미 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:354` | PASS: 관측 수와 marker 불변 수단 설명 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryInclusionRelationPersistenceAdapter.kt:368` | PASS: 영향 행 수 불일치 시 TX 실패 수단 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt:45` | PASS: 기존 저장 계약 유지, 변경된 코드순 잠금/upsert 수단만 이유 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt:183` | PASS: 조회·쓰기 경합과 코드순 행 잠금 이유 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/IndustryMasterSourcePayloadNormalizationUseCase.kt:18` | PASS: public 기본 업종 선반영·관계만으로 source 생성 금지·집계·실패 계약 KDoc |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterSourcePayloadNormalizationService.kt:27` | PASS: input 계약 상속, 사전 검증→전체 잠금→마스터→관측 흐름 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterSourcePayloadNormalizationService.kt:65` | PASS: 양끝 소속·이름 충돌·최소 순번 병합 이유 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionMapper.kt:59` | PASS: public extension receiver·저장 ID/시각·반환 KDoc |
| `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/sourcepayload/IndustrySourcePayloadIngestionService.kt:46` | PASS: TX 밖 파싱·저장된 시각 전달·정규화/결과 기록 흐름 주석 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeLicenseLimitInclusionSnapshotWriter.kt:27` | PASS: 기존 동작의 public 입력·호출자 TX·반환·실패 KDoc 보완 |
| `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeLicenseLimitInclusionSnapshotWriter.kt:124` | PASS: 기존 코드순 잠금의 현재 책임으로 주석 정정 |

N/A(생략 근거): `toValue`, `required`, `persistenceError`, `skipWhitespace` 등 기존 private 단순 변환/조회/오류 위임의 동작은 변경하지 않았다. command/result의 생성 property accessor는 명시적 함수가 아니며 값 의미는 타입 KDoc에 남겼다. override 공개 계약 반복은 소유 interface에 이미 문서화된 normalize/lockForNormalization/synchronize에서만 생략했고 구현 수단의 이유 주석은 별도로 유지했다.

### 8.5 남은 한계와 다음 인계

- 이름이 같아도 최신 관측 행을 남기고 늦은 입력도 inactive 행을 남겨 이력이 늘어난다. source별 과거 행 조회와 singleton 직렬화의 운영 규모 성능은 이번 focused 검증으로 확정하지 않는다.
- 이력은 있으나 active가 없는 쌍은 오래된 원문과 새로운 원문 모두 C006으로 거절한다. 삭제 원문의 fetchedAt을 입증할 수 없는 현 schema에서 자동 복원하지 않는 승인된 한계다.
- 새로 본 쌍의 추가가 전체 집합의 최신성을 증명하지 않는다. 기존 잘못된 역방향 관계도 자동 제거하지 않는다. 기본 업종의 오래된 원문 덮어쓰기, full-run 완결성·누락 비활성화, 항목 실패 격리/재처리·Job 연결은 MAT-260이다.
- 원문 오류의 현행 페이지 실패 경계와 배열/객체 empty envelope 문제는 그대로다. 공고 보정의 영향 경로·별도 운영 승인/rollback 제약은 §6을 유지한다.
- 독립 test chat과 review chat에서 최종 diff를 직접 판단한다. 구현 설명을 검증의 정답으로 삼지 않는다. inspect는 full QC와 문서 최종 판정, 총괄은 branch/commit/push/공동 PR/Linear를 담당한다.
- inspect 문서 후보: `mate-docs/docs/domain/bid/industry-and-license.md`의 inclsnLcns 제한→허용 설명. 이번 구현은 해당 문서를 수정하지 않았다.

최종 정적 검사: `.agents/bin/gradle-safe -I /private/tmp/mat259-format.gradle ktlintCheck verifyTestInfrastructureConventions` — PASS. 임시 init script는 이번 변경 Kotlin 경로만 포함하며 저장소 빌드 설정을 수정하지 않았다. `git diff --check`와 workflow check도 PASS.

## 9. 독립 review 결과 — 2026-10-07 KST

**판정: 승인된 MAT-259 slice의 review PASS. 확정 finding 0건, 미해결 P0/P1/P2 0건.** 이 판정은 MAT-261 전체 완료나 inspect full QC 통과를 뜻하지 않는다.

### 9.1 입력·검토 범위와 실행 경계

- 실제 checkout `/Users/sanghoon/Desktop/shoon/project/mate/.worktrees/mate-backend-prod-cicd`, branch `codex/MAT-259-industry-inclusion-direction`, base/HEAD `d4e603e545f7fb49ec4e36b226db7a3dc645554b`를 확인했다. tracked diff와 untracked 파일을 포함해 production 14개, test 8개 파일을 검토했다.
- 직접 조회한 Linear 원문: MAT-259 `updatedAt=2026-10-07T03:35:26.989Z`, MAT-261 `updatedAt=2026-10-07T03:41:02.551Z`. 최신 승인과 이 계획 §3–5를 적용하고, 구 서술의 별도 branch 금지·설계 미승인 문구보다 최신 승인 기록을 우선했다.
- `review` launcher → `refresh-rules` → `workflow check`를 실행했다. `.agents/workflows/review.md`와 아래 6개 필수 skill을 직접 읽고 순서대로 적용했다. 공유 문서는 `mate-docs/docs/domain/bid/industry-and-license.md` 한 개만 읽었다.
- 독립 test matrix는 검토 시작 시 이 계획 말미에 없었고 `/private/tmp/mat259-independent-test-report.md`에 있었다. 해당 원본의 R1–R10, 실제 테스트 코드, 보존된 XML와 로그를 직접 대조했다. 구현자·테스터의 PASS만으로 결론을 내리지 않았다.
- 추가 실행으로 확인해야 할 구체적 제품 finding이 없어 이 review에서 Gradle을 재실행하지 않았다. `git diff --check`와 workflow check는 직접 PASS를 확인했다. shared lock/프로세스/컨테이너 및 다른 checkout은 변경하지 않았다.
- 이 절의 기록은 전달받은 “필요한 리뷰 결과를 현재 plan 말미에 남길 수 있다”는 권한에 한정한다. `approve review-fixes MAT-259-review-evidence-only`와 같은 label의 `guard edit` 후 이 계획만 편집했다. 이 label은 제품 finding 수정 승인이 아니며 제품·테스트·schema·외부 상태는 수정하지 않았다.
- 검토한 코드/테스트 22개 파일의 재현 식별값: 경로 오름차순으로 `경로 UTF-8 + NUL + 파일 bytes + NUL`을 이어 SHA-256 계산한 값은 `88ac6b46c837d8199356cbf71e222ba69035bb834bc8cf7ac90c094e5bddf62a`다. 계획 문서는 해시 대상에서 제외했다.

### 9.2 필수 관점과 함수별 책임 경계

아래 P는 `mate-api/src/main/java/kr/co/mate/mate_api`, T는 `mate-api/src/test/java/kr/co/mate/mate_api`다. 변경된 production 타입은 diff 부분만이 아니라 전체 함수와 직접 호출 경계까지 읽었다.

| 필수 skill | 판정·직접 확인한 근거 |
| --- | --- |
| code-review-ai-ai-review | PASS. parser `parse/parseGroup`의 token2=source, token4=included와 outer 양끝 검증 → mapper → `normalize/mergeObservations`의 실제 source grouping → adapter `synchronize`의 쌍별 결정 → snapshot writer의 요구 source 조회가 일치한다. 이름 충돌은 쓰기 전 거절하고 빈/부분 관측으로 다른 쌍을 삭제하지 않는다. |
| code-refactoring-refactor-clean | PASS. parser의 `parseGroups/parseGroup/hasSameRelationMeaning/skipWhitespace`는 외부 문법·item 의미 해석, ParseResult factory는 성공/실패 표현을 소유한다. mapper의 모든 extension은 경계 값 변환, ingestion의 `ingest/processSavedPayload/now`는 원문 접수·파싱·처리 결과 연결, normalization의 `normalize/mergeObservations`는 한 원문 내 병합과 원자적 저장 순서를 소유한다. 관측 정책 `decide`는 fetchedAt/동률/삭제 이력 판단만 소유한다. |
| 같은 skill의 persistence 책임 검토 | PASS. relation adapter의 `normalizeCommands/normalizeRelations`는 직접 port 호출의 저장 입력 검산, `validateIdempotentReplay/matches/toValue`는 저장 근거 대조, `requireTransaction/lock*/validateSourceFetchedAt`는 DB 원자성·잠금·원문 조회, `toDeactivateQuery/toInsertQuery/toInsertSyncVersionQuery/executeExactlyOne`은 물리 쓰기를 소유한다. 시간 정책은 domain으로 분리돼 있다. master adapter의 save/upsert/category mapping 함수군과 search/category/read helper군은 기존 마스터 저장·조회 책임을 유지한다. snapshot writer의 요구/관계/활성 마스터 조회, snapshot 대조·생성·갱신 함수군은 공고 처리 당시 근거 저장에 응집돼 있다. 추가 service/dispatcher/engine 분리가 필요한 독립 변경 이유는 발견하지 못했다. |
| mate-conventions-check | PASS. jOOQ는 output adapter 안에 있고 port는 plain command/result를 사용한다. `normalize`의 Spring TX가 master/관계/marker 쓰기를 포함하며 parser는 그 밖에서 실행된다. adapter는 autoCommit 호출을 거절한다. singleton SELECT FOR UPDATE → 기존 업종 코드순 → marker/관계 순서이며 singleton UPDATE/DELETE는 없다. master 직접 upsert의 application TX와 코드순 잠금도 확인했다. Clock·MateException(C006)·전체 주석 정책과 §8.4 함수별 audit를 대조했다. |
| api-design-principles | N/A. input HTTP adapter, URI, request/response DTO, pagination, 인증, 공개 error code/shape 변경이 없다. sourceFetchedAt/source code 추가는 내부 normalization command/port 변경이며 기존 ingest 기본 업종 집계를 유지한다. |
| security-auditor | PASS(변경 범위). 역방향/자기 쌍 거절, SQL bind, 저장된 원문 시각 대조, 삭제된 source와 deleted-only 쌍의 자동복원 거절을 확인했다. 관계 provenance·표시값·순번을 UPDATE하지 않고 이전 행을 보존한다. V58 복합 FK와 V59 marker/state 제약이 그대로다. 새 오류는 고정 사유·위치·ID/코드만 사용하며 원문/이름·비밀값을 추가하지 않는다. 인증·외부 호출·secret 설정 변경은 N/A. |
| qa-test-reviewer | PASS. 공식 코드 fixture와 실제 ingest→DB→공고 보강을 사용한다. 새 6건은 같은 시각의 비활성 이력 충돌, marker 누락, 같은 수의 replay 내용 변조, offset이 다른 동률, 실제 SQL 실패 뒤 기존 상태 원복, 같은 원문의 DB 경합을 검증한다. 단순 예외 검출에 그치지 않고 저장 행·marker·실패 상태와 Future 결과를 대조한다. |

### 9.3 승인 계약별 검산

| MAT-259 done_when / risk_checks | 판정·근거 |
| --- | --- |
| 공식 0001→0003 파싱·저장 | PASS. P `application/service/industry/sourcepayload/parser/NaraIndustryInclusionRelationParser.kt:118`–`147`, T parser `parse_officialExample_keepsDirectionAtEitherEndpoint`, ingest `ingest_official0001To0003PersistsOnlyForwardDirection`. |
| outer 양끝·중복·다대일·자기/역방향 금지 | PASS. parser 쌍 key와 최소 순번, normalization `mergeObservations`의 양끝/두 이름 검산. parser 5529 네 쌍, ingest 양쪽 item·양쪽 페이지 순서·many sources·이름 충돌 테스트의 실제 DB assertion을 확인했다. 서로 다른 item의 같은 순번은 허용하고 한 item의 중복 순번은 거절한다. |
| 정규화·저장·공고 의미 일치 | PASS. P snapshot writer `synchronize:42`와 `lockSourceIndustries:124`는 요구 A에서 A→B만 읽는다. T bid `normalize_realOfficialIngestionExpandsAtoBButNeverBtoA:564`는 두 요구에서 snapshot이 A→B 한 건이며 B source의 관계가 0건임을 확인한다. |
| 부분/빈 입력과 도착 순서 | PASS. P relation adapter `synchronize:88`은 입력 쌍만 교체하고 absent pair에는 쓰지 않는다. domain `decide:35`–`47`은 fetchedAt 우선, 같은 순간·같은 이름에서만 높은 ID, 과거 비활성 이력까지 포함한 동률 충돌 거절을 구현한다. t1 X→t3 X→t2 Y, 반대 ID 순서, inactive 이력 exact replay, 0 marker 보존 검증을 확인했다. |
| 구 업종 호환·삭제 근거 보존 | PASS. source는 삭제 여부만으로 저장 가능성을 구분하고 inactive source 근거를 허용한다. 공고 source reader의 isActive 조건은 유지된다. included master는 필수가 아니며 미등록/비활성/soft-delete 세 경우 모두 코드·이름·LEGACY_COMPATIBLE·null industryId를 검산한다. deleted-only의 오래된/새 입력은 모두 거절한다. |
| 원문별 marker·이력 무결성 | PASS. P relation adapter `validateIdempotentReplay:130`은 marker count, 원문별 전체 행 수와 순번/코드/이름을 대조한다. 늦은 inactive 이력도 포함한다. 같은 count의 다른 내용·marker 없는 행은 거절하며 cutoff 이하 marker 없는 원문은 fail-closed다. V59 backfill/PK/FK/불변 singleton 검증이 보존됐다. |
| 동시성·원자성·공고 FK | PASS. T ingest `normalize_concurrentOppositeOuterOrderWaitsAtDatabaseAndPreservesOtherPairs:466`, `normalize_samePayloadConcurrentReplay_keepsOneImmutableRelationAndMarker:595`, reconciliation `reconcile_snapshotLocksSerializeCrossSourceNormalizationWithoutMixedEvidence:559`는 PostgreSQL blocking PID를 확인하고 모든 Future를 회수한다. T ingest `ingest_sqlFailureAfterDeactivation_rollsBackExistingAndNewState:543`는 PostgreSQL 길이 제약 실패 후 기존 master 전체 행/관계/marker, 신규 master·관계 부재, FAILED 원문 상태를 대조한다. |
| 기존 영향·보정 절차·최소 fixture | PASS(준비 범위). §6의 relation→snapshot→current/fingerprint→검색 index 경로와 명시 reconciliation/no-op 테스트를 확인했다. 운영 영향 건수는 조사하지 않았으며 운영 보정 실행 완료를 주장하지 않는다. 공개 예제와 합성 fixture를 사용한다. |
| allowed_files / non_goals | PASS. 제품 14개·테스트 8개는 §5 파일 후보 안에 있다. 신규 migration/HTTP/API/Job·전체 회차 처리·다른 저장소 제품 변경·운영 보정·재처리·DAG·배포는 없다. full-run 완결성, 기본 master 최신성, 항목 실패 격리와 명시 재처리는 MAT-260 및 후속 범위로 분리했다. |

### 9.4 테스트 기대값과 실제 실행 증거

기대값 변경을 별도로 검토했다. ingest의 `activeRelationCount` 0→1은 입력 수 대신 실제 active 수를 반환하는 §4.4 계약과 일치하며 DB의 기존 관계 보존 assertion은 유지된다. whole-set 관계 삭제 기대값을 부분 관측 보존으로 바꾼 것은 §4.2의 승인된 변경이다. 공고 reconciliation의 전체 게시 교체·publication identity·선택 원문 완결성·rollback 기대값은 약화하지 않았고, fixture만 실제 업종 ingest로 구성했다. missing-source-payload 테스트는 SQL FK 실패가 아니라 선행 원문/시각 검증 실패이므로 SQL rollback 증거로 세지 않았다. 별도의 실제 SQL 실패 테스트가 이를 보완한다. build/coverage 설정 변경은 없다.

| 증거 | review가 직접 확인한 범위 |
| --- | --- |
| 현재 `mate-api/build/test-results/test` XML | ingest 통합 19건(04:21:29.875Z), bid 저장 4건(04:20:13.542Z), reconciliation 2건(04:20:11.250Z), ArchitectureTest 19건(04:21:36.857Z). 모두 failures/errors/skipped=0. XML의 testcase와 새 SQL failure/동시성 테스트 이름도 대조했다. |
| 현재 `mate-api/build/test-results/migrationTest` XML | IndustryInclusionSyncVersionMigrationTest 5건, failures/errors/skipped=0, 2026-10-07T03:47:22.159Z. 이 review에서 재실행한 결과는 아니다. |
| 독립 저장 테스트 9건 | `/private/tmp/mat259-independent-test-report.md`의 9건·ArchitectureTest 19건 보고와 `/private/tmp/mat259-independent-persistence.log`의 BUILD SUCCESSFUL in 2m 9s를 확인했다. 해당 XML은 후속 test 실행으로 교체되어 이 review에서 원본 XML을 재확인하지는 못했다. |
| 독립 통합/정적 검사 로그 | `/private/tmp/mat259-independent-integration-retry1.log`: BUILD SUCCESSFUL in 2m 46s. `/private/tmp/mat259-independent-static.log`: ktlintCheck·verifyTestInfrastructureConventions, BUILD SUCCESSFUL in 35s. |
| implement 최종 focused | `/private/tmp/mat259-focused-final.log`의 BUILD SUCCESSFUL in 12m 28s와 기존 95건 보고를 확인했다. 이전 전체 XML은 교체됐으므로 95건을 review의 신규 실행/현재 XML 확인 수로 보고하지 않는다. |
| review 직접 실행 | `git diff --check`, `.agents/bin/workflow check` PASS. 추가 Gradle 실행 없음. full clean build/coverage QC 미실행. |

### 9.5 Finding disposition과 inspect 인계

| 항목 | disposition |
| --- | --- |
| 확정 P0/P1/P2/P3 finding | 0건. 제품 수정 요청·수정 반영·수정 거절 항목 없음. |
| 기본 master의 오래된 입력 덮어쓰기, 전체 수집 완결성·누락 비활성화, Job/HTTP 재처리 미구현 | 승인된 후속 범위. MAT-259 결함으로 등록하지 않았다. |
| deleted-only 자동복원 거절, 기존 역방향 관계 자동 제거 없음 | §4.2 및 §6의 승인된 데이터 보존 한계. “수집 정상화 전체 해결”로 과장하지 않는다. |
| 과거 전체 XML 및 저장 9건 XML 교체 | 증거 한계로 구분 기록. 현재 XML·성공 로그·독립 test 원본의 관측을 섞어 신규 실행 수로 계산하지 않는다. |

Residual risks: 이름이 같아도 매 관측 버전이 쌓이고 source별 전체 이력을 읽으므로 이력 규모에 따른 성능과 singleton 직렬화 처리량은 운영 부하 검증 대상이다. 통제된 두 TX 경합은 전체 운영 교착·프로세스 종료 조합을 보장하지 않는다. 기존 잘못된 역방향 관계는 그대로 남을 수 있으며 공고 영향 건수도 미확인이다. 기본 master 최신성·전체 회차 계약까지 포함한 최종 MAT-261 제품 검증은 별도로 필요하다.

Inspect는 이 review 결과와 `/private/tmp/mat259-independent-test-report.md`를 함께 사용하고 최종 합본 diff의 full QC를 실행한다. 문서 후보는 `mate-docs/docs/domain/bid/industry-and-license.md`의 inclsnLcns 방향 설명이며 최종 갱신 판정은 inspect 소유다. branch/commit/push/공동 PR·Linear 상태 변경·운영 실행은 총괄에 남겼다.
