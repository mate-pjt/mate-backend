# MAT-154 공개 목록 기초금액 수집 상태 표시 계약

status: approved
readiness: ready
active_track: MAT-154-base-amount-list-state
linear_issue: MAT-154
repository: mate-backend
parent_issue: MAT-151
baseline: origin/main@29b94a5

## 목적

분류 행 공개 목록이 기초금액 값과 현재 수집 상태를 함께 제공해 Web이 `확인 중`, `미공개`, `확인 필요`, `기존 값 · 갱신 중`을 정확히 구분할 수 있게 한다.

공고 행은 상태와 관계없이 유지하며, 값이 없다는 사실만으로 실패·0원·미공개를 추정하지 않는다.

## API 계약

- 기존 `GET /api/v1/bid-notices` URI와 pagination을 유지한다.
- 분류 행 목록 item에 nullable `baseAmountCollectionState`를 additive하게 추가한다.
- `view=ALL|CLOSING_SOON|RESULT` 분류 행에서는 기존 공고 표시 facts로 계산한 상태를 제공한다.
- `view`가 없는 기존 공고 단위 목록은 현재 호환성을 위해 `null`을 유지한다.
- 행별 금액은 기존 `row.baseAmount`, 공개 여부는 기존 `baseAmountPublicationStatus`가 계속 원천이다.
- 소비자는 금액, 공개 상태, collection state를 함께 해석하며 Backend가 화면 문구를 만들지 않는다.

## 데이터 흐름과 책임

1. Persistence는 이미 존재하는 기초금액 수집 facts와 분류 행별 공식 금액을 읽는다.
2. `PublicBidNoticeListRowProjector`가 공고 facts를 공개 application result의 수집 상태로 변환한다.
3. HTTP mapper가 application result를 동일 의미의 response DTO로 전달한다.
4. 수집 lifecycle, DB schema, 재시도 정책은 변경하지 않는다.

## 실패·호환성·보안

- 마지막 정상값이 있으면서 현재 갱신 중이거나 실패한 경우 값과 상태를 함께 보존한다.
- `null` 금액을 0 또는 수집 실패로 바꾸지 않는다.
- 기존 Admin 및 `view` 없는 공개 목록의 의미를 바꾸지 않는다.
- 새 입력, 인증, 개인정보, 외부 호출, logging 변화는 없다.
- additive nullable 응답 필드이므로 rollback은 해당 result/DTO/projector 변경을 되돌리면 된다.

## 제외 범위

- DB migration
- Pipeline 및 Backend 수집·재시도·publication lifecycle 변경
- 기초금액 계산 또는 추정
- Admin, mate-web-reference, mate-frontend 변경

## 허용 변경 경로

- `implementation_plan.md`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/notice/result/BidNoticeListResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/PublicBidNoticeListRowProjector.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeSummaryResponse.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/response/BidNoticeQueryResponseMapper.kt`
- 위 production 타입을 직접 검증하는 focused test

## 위험 검산

- 공고 단위 collection state가 분류 행별 금액과 함께 정확히 전달되는가.
- 기존값이 있는 갱신·실패 상태에서 금액을 지우지 않는가.
- `NOT_REQUESTED`, 처리 중, 성공, 부분 실패, 실패를 기존 공통 정책 그대로 전달하는가.
- 기존 공고 단위 목록과 Admin 계약이 변하지 않는가.
- application projector, HTTP mapper, persistence의 책임이 섞이지 않는가.

## Coding steps

### Step 1 — `mat154-list-base-amount-state`

- 공개 application result와 HTTP DTO에 nullable 수집 상태를 추가한다.
- 분류 행 projector가 이미 조회한 기초금액 facts를 공통 표시 정책으로 변환해 설정한다.
- 값 있음/없음과 현재 상태의 조합, 기존 공고 단위 호환성을 focused tests로 검증한다.

## Focused validation

```bash
.agents/bin/gradle-safe test --tests '*BidNoticeQueryServiceTest' --tests '*BidNoticeQueryControllerTest'
git diff --check
```

## Inspect full QC

```bash
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
```

## 승인

- 사용자가 2026-08-26 목록 상태 계약과 빠른 별도 worktree 구현을 승인했다.
- 전체 strategy와 단일 coding step은 위 계약 범위에서 진행한다.
