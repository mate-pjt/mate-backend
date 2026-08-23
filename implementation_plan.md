# MAT-140 구매품목 수집 중 Admin 목록 500 방지

status: approved
readiness: ready
active_track: MAT-140-purchase-item-inflight-admin
linear_issue: MAT-140
repository: mate-backend
parent_issue: MAT-112
baseline: origin/main@5e9801d

## 목적

구매품목 보강 전체 작업이 아직 진행 중인데 일부 공고의 source job만 먼저 완료된 구간에서도 Admin 공고 목록을 정상 조회한다.

## 상태 계약

- 전체 operation이 `PENDING`이면 section은 대기 중이다.
- 전체 operation이 `RUNNING`이면 개별 source job이 `PROCESSED`여도 최종 `contentStatus`가 아직 없을 수 있으며, section은 처리 중이다.
- 전체 operation이 `COMPLETED`이면 최종 `contentStatus`가 있어야 한다. 없으면 기존 invariant 오류를 유지한다.
- 전체 operation 실패와 기존 구매품목 성공·빈 결과의 표시 의미는 변경하지 않는다.

## 책임과 변경 범위

- 수집 상태 해석은 기존 `BidNoticeSectionCollectionPolicy`가 계속 담당한다.
- 구매품목 reader는 최신 target의 run identity를 함께 읽고, Admin persistence adapter는 이미 읽은 동일 run의 operation 상태를 구매품목 facts에 결합한다.
- 정책의 판정 우선순위, persistence 조립과 focused regression test만 변경한다.
- DB schema/migration, Pipeline 수집, Admin HTTP 계약과 UI는 변경하지 않는다.

## Coding step

### `mat140-step1-inflight-section-state`

- operation의 진행 상태가 개별 source job의 선행 완료보다 먼저 적용되게 판정한다.
- `RUNNING + PROCESSED + contentStatus 없음`은 예외가 아니라 `PROCESSING`으로 반환한다.
- `COMPLETED + contentStatus 없음`은 계속 invariant 오류다.
- 기존 pending, success, empty, failure 상태의 회귀 테스트를 유지한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*BidNoticeSectionCollectionPolicyTest'
git diff --check
git diff --name-only
```

### `mat140-step2-purchase-operation-facts`

- 최신 구매품목 target과 Admin이 선택한 최신 run이 같을 때만 `PURCHASE_ITEM` operation 상태를 결합한다.
- target이 없거나 run이 다르면 기존 legacy facts를 보존한다.
- 추가 DB 조회 없이 Admin core reader의 operation facts를 재사용한다.
- 실제 persistence adapter 경계에서 `RUNNING + PROCESSED + contentStatus 없음`이 `PROCESSING`으로 표시되는지 검증한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*AdminBidNoticeMetadataPersistenceAdapterTest'
git diff --check
git diff --name-only
```

## Final validation

- inspect workflow의 Backend 전체 QC를 한 번 실행한다.
- 새 DB에서 실제 공고 수집 중 Admin 목록 API를 반복 조회해 HTTP 500이 없는지 확인한다.
- 수집 완료 후 목록·상세와 구매품목 상태가 정상인지 확인한다.

## Rollback

정책·persistence 조립과 테스트 변경 커밋만 되돌리면 되며 DB rollback은 없다.
