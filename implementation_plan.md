status: approved
readiness: ready
active_track: MAT-184-ended-source-related-notices
linear_issue: MAT-184
repository: mate-backend
base_revision: 76fdb97

# MAT-184 마감 공고 상세의 진행 중 관련공고

## 목적

과거에 마감되거나 취소된 공고도 같은 업종·품목을 찾는 기준으로 사용한다. 추천 결과에는 API 요청 시점에 아직 참여 가능한 공고만 포함해, 과거 공고 상세에서도 현재 열린 관련공고를 최신 상태로 보여준다.

## 완료 조건

- 마감된 기준 공고가 저장된 공식 업종·품목을 사용해 진행 중 일치 공고를 반환한다.
- 취소된 기준 공고도 저장된 공식 업종·품목을 사용해 진행 중 일치 공고를 반환한다.
- 삭제된 기준 공고와 일치 기준이 없는 공고는 기존처럼 빈 Slice를 반환한다.
- 추천 후보의 마감·취소·삭제 제외, 업무 유형, 정확 일치, 최신순, Slice 계약은 유지한다.
- 기준 공고의 마감·취소 여부 때문에 후보 조회가 생략되지 않는다는 회귀 테스트를 둔다.

## 제외 범위

- 마감·취소·삭제된 공고를 추천 결과에 포함하는 기능
- 유사도 점수, 개인화, AI 추천
- 추천 기준·정렬·응답 필드 변경
- DB migration과 Admin 화면 변경
- commit, push, PR

## 책임과 동작

- Application service는 기준 공고의 존재와 삭제 여부, 분류 범위를 확인한 뒤 저장된 공식 업종·품목으로 후보 조회를 요청한다.
- 기준 공고의 마감·취소 상태는 후보 조회를 막지 않는다.
- Persistence adapter는 요청 시각을 기준으로 진행 중인 후보만 남기는 기존 조건을 계속 소유한다.
- API를 호출할 때마다 현재 시각과 현재 DB 상태로 후보를 다시 조회한다.

## Coding step

### mat184-ended-source-policy

- 기준 공고의 마감·취소 조기 반환을 제거하고 설명 주석을 현재 정책에 맞춘다.
- 마감·취소 기준 공고가 후보 조회로 이어지고 삭제 기준 공고만 빈 결과가 되는 테스트로 계약을 고정한다.
- focused validation: `test --tests '*RelatedBidNoticeQueryServiceTest' --tests '*RelatedBidNoticePersistenceAdapterTest'`.

## Allowed files

- `implementation_plan.md`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/relatednotice/RelatedBidNoticeQueryUseCase.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/relatednotice/RelatedBidNoticeSourceFactsPort.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/relatednotice/RelatedBidNoticeQueryService.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/bid/relatednotice/RelatedBidNoticeQueryServiceTest.kt`

## Risk checks

- 삭제된 기준 공고가 다시 조회되지 않는다.
- 종료된 후보 공고가 결과에 섞이지 않는다.
- 기준 공고의 분류 선택과 공식 업종·품목 기준이 달라지지 않는다.
- 요청 시각이 후보 활성 조건에 그대로 전달된다.

## Validation commands

```bash
.agents/bin/gradle-safe test --tests '*RelatedBidNoticeQueryServiceTest' --tests '*RelatedBidNoticePersistenceAdapterTest'
git diff --check
```
