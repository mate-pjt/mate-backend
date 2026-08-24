# MAT-127 같은 업종·품목 최근공고 조회

status: approved
readiness: ready
active_track: MAT-127-related-notices
linear_issue: MAT-127
repository: mate-backend
parent_issue: MAT-112
baseline: origin/main@e107c98

## 목적

현재 공고 또는 선택한 분류와 업종·품목 식별값이 정확히 일치하면서 아직 참여 가능한 최근공고를 DB에서 선별해 Slice로 제공한다. 전체 공고를 Application 메모리에 적재하지 않고, 호출 측이 원하는 page와 size만 조회한다.

## 제외 범위

- 유사도 점수·퍼센트·가중치와 개인화 추천
- AI 모델, embedding, vector search와 추천 이력 저장
- Admin, Pipelines, Frontend 변경
- 과거·마감 공고를 참고용으로 추천하는 기능

## 도메인 계약

- 공사는 현재 공고 전체의 최종 유효 참가 업종·면허 집합이 하나 이상 겹치는 공고를 찾는다.
- 최종 유효 참가 업종·면허 집합에는 직접 요구 업종, 공고가 명시한 대체 참여 허용(OR) 업종, 수집 당시 확정된 업종 포함 관계를 포함한다. 현재 master를 기준으로 관계를 다시 추론하거나 재귀 확장하지 않는다.
- 물품은 선택 범위에 세부품명번호가 있으면 이를 사용하고, 없을 때만 물품분류번호를 사용한다.
- 용역은 공식 업종 코드가 있으면 업종을 사용하고, 없으면 세부품명번호, 물품분류번호 순으로 기준을 선택한다.
- 공사는 NOTICE 범위, 물품·용역 단일 분류는 실제 한 분류, 다중 분류의 선택 상세는 선택한 분류, 다중 분류 부모 상세는 알려진 모든 분류를 기준으로 한다.
- 현재 공고와 업무 유형이 같은 공고만 후보로 삼고, 현재 공고 자체와 입찰 마감·취소·삭제된 공고를 제외한다.
- 현재 공고가 입찰 마감·취소·삭제됐으면 빈 Slice를 반환한다.
- 여러 분류가 같은 target 공고를 가리켜도 카드 한 건만 반환한다. 세부품명 일치를 물품분류 일치보다 우선하고 같은 근거에서는 canonical 분류 순서로 target bidClsfcNo를 고른다.
- 노출 순서는 일치 근거 우선순위, 공고 게시일 최신순, 공고 ID 내림차순으로 안정화한다.
- 상세와 같은 사업금액(`estimatedPrice + vatAmount`)과 availability를 카드 표시용으로만 반환하며 후보 필터와 정렬에는 사용하지 않는다. 입력이 불완전할 때 다른 금액으로 대체하지 않는다.

## API 계약

```http
GET /api/v1/bid-notices/{bidNoticeId}/related-notices?bidClsfcNo={optional}&page={page}&size={size}
```

- 기존 상세와 동일한 공고·분류 선택 규칙을 재사용한다.
- 응답은 `CommonResponse`의 data에 `relationType`, `items`, `page`, `size`, `hasNext`를 담는다.
- `relationType`은 `INDUSTRY`, `DETAILED_ITEM`, `ITEM_CLASSIFICATION` 중 선택된 한 기준이며 기준을 만들 수 없으면 null이다.
- 각 item은 `bidNoticeId`, nullable `bidClsfcNo`, `knownClassificationCount`, `noticeName`, `bidType`, nullable `participationRegionDisplayName`, nullable `noticePublishedAt`, nullable `projectAmount`, required `projectAmountAvailability`만 제공한다.
- 점수·퍼센트·가중치와 내부 SQL 근거는 응답하지 않는다.
- 정상적인 무결과와 종료된 현재 공고는 200과 빈 items다. 없는 공고, 잘못된 분류와 paging 입력은 기존 오류 계약을 따른다.
- 저장소의 기존 page 응답 명명과 맞추기 위해 설계 대화의 `content`는 HTTP DTO에서 `items`로 표현한다. 의미와 Slice 동작은 동일하다.

## 책임과 의존 방향

- Web adapter는 path/query 검증과 HTTP DTO 변환만 담당한다.
- Application은 기존 분류 선택 결과와 수집된 source facts로 적용할 relationType을 결정하고, 종료된 현재 공고와 기준 없음 정책을 적용한다.
- Output port는 source 기준과 Slice 요청을 persistence 경계로 전달하며 jOOQ 타입을 노출하지 않는다.
- Persistence adapter는 정확 일치 후보, 활성 조건, target 공고 중복 제거, 안정 정렬과 size + 1 조회를 한정된 DB query로 수행한다.
- 공고 summary와 target classification identity를 HTTP mapper가 재추론하지 않도록 persistence/application read model에 명시한다.
- 업종은 직접 요구·대체 허용·수집 당시 포함 관계가 합쳐진 현재 최종 publication을, 품목은 현재 활성 구매품목을 사용한다. 수집 중 staging·source payload를 추천 근거로 읽지 않는다.

## DB·성능 계약

- 업종·품목 식별값으로 후보를 먼저 제한한 뒤 공고 활성 조건과 정렬을 적용한다.
- 전체 count query를 실행하지 않고 size + 1건으로 hasNext를 계산한다.
- 기존 업종 코드 index를 재사용하고, 구매품목의 세부품명번호·물품분류번호 exact lookup에 필요한 최소 partial index만 migration으로 보강한다.
- page 크기는 기존 paging 검증 상한을 따르며 offset 계산 overflow를 허용하지 않는다.
- 구현 검증에서 query가 전체 공고를 Application으로 반환하지 않는지와 page 경계가 DB limit/offset에 적용되는지 확인한다.

## 실패·동시성·보안·rollback

- read-only transaction과 주입된 Clock의 동일 기준시각으로 현재 공고와 후보 활성 상태를 판정한다.
- 현재 publication이 바뀌는 동안에도 한 요청 안의 source 기준과 Slice 결과가 서로 다른 시점으로 섞이지 않게 기존 반복 가능한 읽기 경계를 따른다.
- 새 외부 호출, secret, 민감정보와 쓰기 transaction은 없다. 공개 공고 데이터만 기존 공개 조회 보안 경계에서 반환한다.
- path·classification·page·size는 기존 validation과 bind parameter를 사용하며 원문 query를 로그에 추가하지 않는다.
- 코드 rollback 뒤 추가 index가 남아도 데이터 의미는 바뀌지 않는다. 필요하면 후속 migration으로 index만 제거할 수 있다.

## Coding steps

### `mat127-step1-related-candidate-slice`

- 기존 분류 선택과 최종 유효 참가 업종 publication facts를 사용해 공사·물품·용역별 source 기준을 결정한다.
- DB에서 exact-match 후보를 찾고 활성 공고만 남긴 뒤 target 공고 중복 제거, target 분류 선택, 안정 정렬과 Slice pagination을 완성한다.
- 구매품목 exact lookup에 필요한 index와 persistence regression을 함께 제공한다.
- 0/1/다중 분류, 부모/선택 범위, relation fallback, 중복 target, 종료 source/candidate, page 경계와 hasNext를 focused test로 고정한다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*RelatedBidNotice*Persistence*Test' --tests '*RelatedBidNotice*Service*Test'
git diff --check
git diff --name-only
```

### `mat127-step2-related-http-contract`

- public use case와 controller에 관련 최근공고 Slice endpoint를 연결한다.
- application result를 점수 없는 relationType + card items 계약으로 변환한다.
- 카드 지역은 발주/현장 지역이 아니라 최종 정상 수집된 참가 지역 표시명을 사용한다.
- 카드 금액은 상세와 같은 `estimatedPrice + vatAmount` 사업금액과 availability를 사용하고 다른 금액으로 대체하지 않는다.
- 공고 없음, 잘못된 bidClsfcNo/page/size, 빈 결과와 nullable card field 계약을 controller/OpenAPI test로 검증한다.
- 기존 공고 목록·상세 응답을 변경하지 않는다.

Focused validation:

```bash
.agents/bin/gradle-safe test --tests '*RelatedBidNotice*Controller*Test' --tests '*OpenApiConfigTest'
git diff --check
git diff --name-only
```

## done_when

- 공사·물품·용역과 전체/선택 분류가 승인된 정확 일치 규칙으로 서로 다른 target 공고 Slice를 반환한다.
- 종료된 source와 후보가 노출되지 않고 부족한 결과를 종료 공고로 채우지 않는다.
- 전체 공고 적재나 전체 count 없이 DB exact lookup과 size + 1 조회로 page/hasNext가 동작한다.
- 응답에 relationType과 참가 지역·사업금액 카드 필드만 있고 점수·퍼센트·가중치가 없다.
- 대체 참여 허용 업종을 포함한 최종 유효 참가 업종 교집합이 업종 관련 공고 선별에 반영되고, 사업금액은 결과 선별·정렬에 관여하지 않는다.
- 없는 공고·잘못된 분류·paging과 정상 무결과가 기존 오류/200 계약대로 구분된다.
- 기존 공고 목록·상세가 회귀하지 않는다.

## allowed_files

- `implementation_plan.md`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/bid/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/relatednotice/**`
- 참가 지역 표시 정책을 공유하기 위한 restriction reader와 기존 목록 query adapter의 최소 추출
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/bid/relatednotice/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/bid/relatednotice/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/relatednotice/**`
- 기존 classification selection과 query mapper의 최소 연결 파일
- 관련 controller/application/persistence/OpenAPI test
- 구매품목 exact lookup index용 migration

## risk_checks

- Application이 전체 후보를 가져와 중복 제거·정렬·pagination하지 않는가
- 현재 공고 또는 target 공고의 마감·취소·삭제 상태를 누락하지 않는가
- 물품·용역 fallback이 일부 행의 nullable 값 때문에 relationType을 섞지 않는가
- 다중 분류에서 source scope와 target bidClsfcNo가 다른 분류로 오염되지 않는가
- 동일 target 공고가 여러 카드나 여러 page 경계에 중복되지 않는가
- 수집 중 staging/source payload를 공식 추천 근거로 읽지 않는가
- 직접 요구 업종만 비교해 대체 참여 허용 업종이나 수집 당시 포함 관계를 누락하지 않는가
- 현재 master 관계를 다시 계산해 공고 수집 당시 확정된 업종 의미를 바꾸지 않는가
- 사업금액이 상세와 다른 정책으로 계산되거나 후보 필터·정렬에 섞이지 않는가
- 발주/현장 지역과 참가 가능 지역을 같은 의미로 섞지 않는가
- score·percentage·weight가 application/HTTP 계약에 새어 나오지 않는가
- page/size overflow나 과도한 조회가 가능한가

## Final validation

- implement 단계에서는 각 step의 focused validation만 실행한다.
- test/review workflow에서 diff 기반 위험 시나리오를 독립 검증한다.
- inspect workflow에서 Backend 전체 QC를 한 번 실행한다.
- MAT-131과 통합할 때 실제 DB의 공사·물품·용역 및 종료 공고로 E2E를 확인한다.
