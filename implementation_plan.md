# MAT-138 참가 지역·업종 제한 계약 정합화

status: approved
readiness: ready
active_track: MAT-138-restriction-contract
linear_issue: MAT-138
repository: mate-backend
workflow: implement
phase: strategy-replanning
baseline: origin/main@8e4a5d3
database_migration: current-restriction-publication-projection
replan_approval: `그러면 축소해서 해.`

## 1. 목표

공식 참가가능지역·면허제한 수집이 정상 완료된 경우에만 제한 여부와 외부에 공개하는 제한 내용을 갱신한다. 수집 실패나 미확정 상태는 제한 없음으로 해석하지 않고 마지막 정상 공개 결과를 보존한다.

이 작업은 과거 성공 결과의 immutable snapshot, derived revision, revision head 이력을 만들지 않는다. 공고별 현재 공식 결과 한 벌만 관리한다.

포함 범위:

- 현재 수집 시도 상태와 마지막 정상 공개 상태 분리
- 성공 시 current published set과 boolean의 원자 교체
- 실패 시 마지막 정상 공개 결과와 boolean 보존
- 공개·Admin 목록·상세·filter의 동일한 current publication 사용
- 면허 reconciliation의 current final-industry set 원자 교체
- 기존 데이터의 보수적인 current-state backfill
- 기존 non-null boolean HTTP 계약 유지

제외 범위:

- 과거 source snapshot·derived revision·head 이력
- 과거 시점 결과 재현과 포인터 rollback
- mate-admin, mate-frontend, mate-pipelines 변경
- 나라장터 비공개 endpoint, HTML scraping, 첨부 공고문 추론
- 추천 기능 신규 API

## 2. 현재 문제

1. 공고 목록 수집이 상세 수집에서 확정한 `isLocalRestricted/isIndustryRestricted`를 덮을 수 있다.
2. completion의 `HAS_ROWS/NO_ROWS/FETCH_FAILED`와 공개 row·boolean이 한 원자 경계에서 확정되지 않는다.
3. operation 완료 전에 normalized row가 공개·Admin 조회에 노출될 수 있다.
4. 정상 `NO_ROWS`와 수집 실패를 구분하지 못하면 실패가 제한 없음으로 보일 수 있다.
5. 면허 source 성공 이후 inclusion/master mapping이 바뀔 때 source 성공 사실과 최종 표시 업종의 책임이 섞여 있다.

## 3. 제품 계약

| completion 결과 | current publication | boolean | last-success marker | current attempt |
|---|---|---|---|---|
| 정상 row 1건 이상 | 현재 run 전체 집합으로 교체 | `true` | 현재 run/time | `HAS_ROWS` |
| 정상 row 0건 | 빈 집합으로 교체 | `false` | 현재 run/time | `NO_ROWS` |
| 실패, 과거 성공 있음 | 보존 | 보존 | 보존 | `FETCH_FAILED` + 오류 |
| 실패, 성공 이력 없음 | 없음 | placeholder `false` | 없음 | `FETCH_FAILED` + 오류 |
| 판단 불가 | 보존 | 보존 | 보존 | `UNKNOWN` |

추가 불변식:

- 정상 row가 한 건이라도 있으면 동일 공고의 failure evidence보다 `HAS_ROWS`가 우선한다.
- `UNKNOWN/FETCH_FAILED`는 `NO_ROWS`가 아니다.
- last-success marker가 없는 non-null `false`는 호환 placeholder이며 공식 무제한 사실이 아니다.
- `lastSuccessfulAt`은 마지막 성공 게시 시각이며 실패나 reconciliation 시각으로 갱신하지 않는다.
- 공고 목록 재수집은 두 제한 boolean을 수정하지 않는다.

## 4. Current publication 모델

### 4.1 Publication state

공고·제한 section마다 현재 공식 상태 최대 한 행만 둔다.

- 마지막 정상 outcome: `HAS_ROWS` 또는 `NO_ROWS`
- 마지막 정상 collection run과 성공 시각
- stale completion/reconciliation 검증용 current source identity
- 면허 current mapping/content의 no-op 판정용 fingerprint
- 생성·갱신 시각

실패는 publication state에 기록하지 않고 current attempt status에만 기록한다.

### 4.2 Region current items

- 마지막 정상 참가가능지역 전체 집합만 저장한다.
- 성공 completion에서 이전 집합을 삭제하고 새 집합을 batch insert한다.
- `NO_ROWS`는 빈 current set 자체가 공식 결과다.
- 과거 버전은 저장하지 않는다.

### 4.3 License current source와 final items

- 마지막 정상 면허 수집에서 선택한 terminal source payload를 current publication이 가리킨다.
- 동일 run/notice에 성공 payload가 여러 개면 기존 저장소 의미와 같은 deterministic payload 하나를 선택한다.
- source payload와 기존 normalized group/requirement/allowed의 run·operation·notice 참조를 첫 write 전에 검증하고, 동일 hierarchy를 current 전용 테이블에 복제하지 않는다.
- 현재 source와 inclusion/master mapping으로 계산한 final-industry set 한 벌만 저장한다.
- reconciliation은 final-industry set만 원자 교체하며 별도 revision/head/history를 만들지 않는다.
- 원본 추적은 기존 raw payload와 normalized source table이 계속 담당한다.

## 5. 책임 경계

### Completion orchestration

- operation terminal 여부와 affected notice 결정
- 공고 ID 오름차순 notice lock
- stale completion 판정
- evidence, transition, publication plan에 책임 위임
- status, publication, boolean, operation 결과를 한 transaction으로 묶음
- SQL, hierarchy 조립, mapping 정책을 직접 소유하지 않음

### Evidence reader

- current operation의 정상 row와 failure evidence 조회
- eligible notice의 canonical 면허 payload와 hierarchy 조립
- raw lifecycle과 공개 publication lifecycle 분리

### Transition policy

persistence 타입을 모르는 순수 정책으로 `Publish(HAS_ROWS)`, `Publish(NO_ROWS)`, `Preserve(FETCH_FAILED/UNKNOWN)`를 결정한다.

### Publication store

- 계산이 끝난 plan만 저장한다.
- cardinality와 source 참조를 첫 SQL 전에 검증한다.
- current state/items를 set/batch 방식으로 교체한다.
- Publish에서만 boolean과 last-success marker를 갱신한다.
- Preserve에서는 publication, boolean, last-success marker를 변경하지 않는다.
- item별 N+1 execute를 만들지 않는다.

### Authoritative reader와 filter

- 공개·Admin의 제한 목록·상세·filter는 current publication만 공식 근거로 사용한다.
- raw normalized row나 legacy active index를 공식 공개 결과로 직접 사용하지 않는다.
- source trace와 내부 completion/reconciliation은 원본을 계속 읽을 수 있다.
- 여러 SQL로 한 응답을 만드는 application query는 `REPEATABLE_READ`로 교체 전후 결과가 섞이지 않게 한다.

### License reconciliation

- current `HAS_ROWS` source requirement만 후보로 조회한다.
- notice lock 후 expected source identity를 재검증한다.
- current mapping을 한 번 읽어 frozen whole-set plan을 만든다.
- 결과가 실제로 달라질 때만 current final-industry set을 교체한다.
- source publication, boolean, attempt status, last-success marker는 변경하지 않는다.
- legacy cache/index가 필요하면 같은 frozen plan과 outer transaction을 공유한다.

## 6. 처리 흐름

공통 completion 순서:

1. operation terminal gate와 중복 completion을 확인한다.
2. affected notice를 확정하고 ID 오름차순으로 잠근다.
3. incoming run보다 최신 current attempt/publication이 있으면 stale 제외한다.
4. eligible notice의 evidence를 읽는다.
5. 순수 transition policy가 Publish 또는 Preserve plan을 만든다.
6. 모든 plan을 첫 write 전에 검증한다.
7. current items/state, boolean, attempt status, operation 결과를 같은 transaction에서 batch write한다.
8. 하나라도 실패하면 이전 current publication까지 포함해 전체 rollback한다.

지역:

- `HAS_ROWS`: 중복 제거한 전체 지역으로 current items 교체, publication/boolean을 `HAS_ROWS/true`로 갱신
- `NO_ROWS`: current items를 비우고 publication/boolean을 `NO_ROWS/false`로 갱신
- `FETCH_FAILED/UNKNOWN`: attempt status/error만 갱신하고 publication/boolean 보존

면허:

- `HAS_ROWS`: canonical current source와 initial final-industry set을 함께 교체, publication/boolean을 `HAS_ROWS/true`로 갱신
- `NO_ROWS`: current source와 final items를 비우고 publication/boolean을 `NO_ROWS/false`로 갱신
- `FETCH_FAILED/UNKNOWN`: attempt status/error만 갱신하고 current source/final set과 boolean 보존

## 7. Migration과 backfill

미병합 V76은 다음 current-only 구조만 만든다.

- section별 current publication state
- current participation-region items
- current final-industry items
- 조회·filter·reconciliation cursor에 필요한 FK, unique, index

다음은 만들지 않는다.

- source snapshot history
- derived projection revision/history
- revision head pointer
- provenance history와 과거 revision backfill

보수적 backfill:

- 정상 `HAS_ROWS` status와 일치하는 유효 normalized set이 있을 때만 current publication을 만들고 boolean을 `true`로 맞춘다.
- 정상 `NO_ROWS` status는 빈 current publication과 boolean `false`로 맞춘다.
- `HAS_ROWS`지만 필수 fact나 참조가 불완전하면 publication을 추론하지 않는다.
- `UNKNOWN/FETCH_FAILED`나 기존 boolean/raw row만으로 last-success를 추론하지 않는다.
- 면허 final-industry는 유효한 current source와 현재 mapping으로 한 번 계산한다.

## 8. API와 운영 계약

- `isLocalRestricted/isIndustryRestricted` response shape과 non-null 계약을 유지한다.
- mate-admin 변경은 요구하지 않는다.
- boolean은 마지막 정상 확정값이라는 의미를 OpenAPI에 명시한다.
- 성공 이력 없는 placeholder `false`는 collection state와 함께 해석한다.
- raw/source trace는 기존 원본 payload와 row를 계속 조회할 수 있다.
- publication 교체는 set/batch SQL을 사용하고 completion/reconciliation은 동일 notice lock 순서를 사용한다.
- stale run/source 재검증 없이 current publication을 교체하지 않는다.

## 9. Coding steps

각 step은 상세 전략을 검토한 뒤 해당 label 범위만 구현한다. 구현 단계에서는 focused validation만 실행하고 전체 test/build/ktlint/JaCoCo는 inspect workflow에서 한 번 수행한다.

### Step 1 — `mat138-step1-current-publication-foundation`

- V76 current publication schema와 보수적 backfill
- 목록 수집의 boolean 덮어쓰기 제거
- current attempt와 last-success publication 의미 분리
- 순수 transition·publication plan 경계
- migration, boolean ownership, transition, persistence foundation focused test

### Step 2 — `mat138-step2-region-current-publication`

- 지역 성공 completion의 current items/publication/boolean/status/operation 원자 교체
- 실패 completion의 status/error만 갱신
- 공개·Admin 지역 상세/filter의 current publication 전환
- HAS/NO/실패 보존, stale completion, raw 조기노출, reader/filter focused test

### Step 3 — `mat138-step3-license-current-publication`

- canonical current source와 initial final-industry set 원자 교체
- 실패 시 current source/final set과 boolean 보존
- 공개·Admin 업종 목록/filter의 current final-industry 전환
- canonical payload, hierarchy corruption rollback, whole-set policy, reader/filter focused test

### Step 4 — `mat138-step4-license-current-reconciliation`

- current source와 mapping 변화만 current final-industry set에 반영
- stale 후보 skip와 동일 결과 no-op
- 실패 시 current final set과 legacy cache/index 전체 rollback
- current source selection, lock/recheck, atomic replace focused test

### Step 5 — `mat138-step5-contract-regression-audit`

- 지역·업종 상태 matrix와 외부 계약 교차 검산
- history/revision/head 의존이 production reader에 남지 않았는지 확인
- OpenAPI, metadata, 공개·Admin focused regression과 책임 self-audit
- inspect용 핵심 비즈니스 흐름 요약

## 10. 완료 기준

- 목록 재수집이 공식 제한 boolean을 덮지 않는다.
- 성공 `HAS_ROWS/NO_ROWS`에서 current set, boolean, last-success marker, status, operation이 한 transaction으로 일치한다.
- `UNKNOWN/FETCH_FAILED`에서 current publication, boolean, last-success marker가 바뀌지 않는다.
- 공개·Admin 상세·목록·filter가 동일 current publication을 읽는다.
- completion 전 raw/normalized 중간 결과가 공식 화면에 노출되지 않는다.
- stale completion/reconciliation이 최신 publication을 덮지 않는다.
- license reconciliation은 final-industry set만 바꾸고 source/status/boolean/last-success를 보존한다.
- 동일 reconciliation 입력은 no-op이며 실패한 write의 부분 결과가 남지 않는다.
- migration은 성공 근거가 있는 current state만 보수적으로 backfill한다.
- orchestration, evidence, transition, publication, query, reconciliation 책임이 한 타입에 몰리지 않는다.

## 11. 완료 계약 추적 matrix

| 완료 계약 | 구현 책임 | 직접 검증 근거 |
|---|---|---|
| 목록 재수집은 두 제한 boolean을 수정하지 않음 | `BidNoticeUpsertCommand`와 `BidNoticePersistenceAdapter`의 목록 upsert 경계 | `NaraBidNoticeUpsertCommandMapperTest`, `BidNoticePersistenceAdapterTest` |
| 지역 HAS/NO 게시와 실패·미확정 보존 | 지역 evidence, 순수 planner, publication store, completion orchestration | `BidNoticeParticipationRegionPublicationPlannerTest`, `NaraCollectionRunPersistenceAdapterTest` |
| 면허 HAS/NO 게시와 실패·미확정 보존 | 면허 evidence, final-industry assembler, 순수 planner, publication store | `BidNoticeLicenseLimitPublicationPlannerTest`, `NaraCollectionRunPersistenceAdapterTest` |
| 공개·Admin 지역 내용과 filter는 같은 current publication을 사용 | `BidNoticeParticipationRegionCurrentPublicationReader`, `BidNoticeParticipationRegionCurrentConditionBuilder` | `BidNoticeQueryPersistenceAdapterTest`, `AdminBidNoticeFilterConditionFactoryTest` |
| 공개·Admin 업종 내용과 filter는 같은 current final set을 사용 | `BidNoticeFinalIndustryReader`, `BidNoticeFinalIndustryConditionBuilder` | `BidNoticeQueryPersistenceAdapterTest`, `AdminBidNoticeFilterConditionFactoryTest` |
| completion 전 raw/normalized 결과는 공식 조회에 0건 노출 | current reader·condition 경계와 publication outcome gate | `BidNoticeQueryPersistenceAdapterTest`의 publication 없는 raw 지역·업종 비노출 검증 |
| reconciliation은 current final set만 원자 교체하고 성공 identity를 보존 | reconciliation selection, planner, mandatory store, current index sync | `IndustryInclusionReconciliationServiceTest`, `IndustryInclusionReconciliationIntegrationTest` |
| migration은 정상 성공 근거만 current state로 backfill | `V76__current_bid_notice_restriction_publication.sql` | `BidNoticeRestrictionCurrentPublicationMigrationTest` |
| non-null 제한 boolean은 마지막 정상 확정값이고 성공 이력 전 false는 호환 기본값 | `BidNoticeDetailResponse.EligibilityResponse` OpenAPI schema | `OpenApiConfigTest` |

Step 5 정적 감사는 production reader의 history/revision/head 의존 0건, 공식 조회 경로의 legacy raw 직접 참조 0건, out port의 service 역의존 0건, `REQUIRES_NEW` 0건, batch/set 처리와 동일 notice lock 순서를 최종 diff에서 확인한다. 전체 Gradle inspect 결과는 구현 step 종료 후 별도 final QC evidence로 남긴다.
