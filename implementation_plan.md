# MAT-65 공고 상태·정정 시각·정정 사유 저장 및 조회

```yaml
status: approved
readiness: ready
active_track: MAT-65-bid-notice-change-metadata
linear_issue: MAT-65
repo: mate-backend
workflow: design
phase: approved
owner: design
baseline: origin/main@8204bda82cb8
pipeline_change: none
```

## 0. 한눈에 보는 결정

나라장터 공고 목록 원문에 이미 포함된 `ntceKindNm`, `chgDt`, `chgNtceRsn`을 공고의 현재 상태와 사용자 표시용 정정 정보로 정규화한다.

```text
기존 BID_NOTICE_LIST 원문 item
-> ntceKindNm을 공식 네 종류로 변환
-> chgDt와 chgNtceRsn에서 사용자 표시용 정정 정보 준비
-> 기존 sourceVersionAt 최신성 판정과 함께 조건부 공고 저장
-> 목록 status와 상세 header 응답에 반영
```

공식 상태 매핑은 다음으로 고정한다.

| 나라장터 `ntceKindNm` | Mate `BidNoticeStatus` |
|---|---|
| `등록공고` | `NORMAL` |
| `변경공고` | `MODIFIED` |
| `취소공고` | `CANCELLED` |
| `재공고` | `REBID` |

핵심 계약은 다음과 같다.

- `inqryDiv=1`과 `inqryDiv=3`은 검색 시각 기준일 뿐 공고 상태가 아니다. 어떤 조회 경로로 들어와도 각 item의 `ntceKindNm`을 직접 해석한다.
- `sourceVersionAt`은 오래된 원문이 최신 공고를 덮어쓰지 못하게 하는 기술적 최신성 값이다.
- `noticeChangedAt`은 사용자에게 보여주는 변경·취소 시각이다. 두 값은 같은 `chgDt`에서 유래할 수 있어도 의미와 DB 컬럼을 분리한다.
- 상태, 정정 시각, 정정 사유는 공고 본문의 나머지 필드와 같은 조건부 UPDATE에서 함께 반영한다.
- 같거나 오래된 `sourceVersionAt`의 원문은 상태·정정 정보도 덮어쓰지 않는다.
- 나라장터가 제공하지 않은 사유를 Backend가 추측하거나 문구로 만들어내지 않는다.
- 정정·취소·재공고를 숨기거나 목록에서 제외하지 않는다.

## 1. 목적과 비목표

### 1.1 목적

- 현재 모든 공고를 `NORMAL`로 저장하는 잘못된 매핑을 제거한다.
- 등록·변경·취소·재공고 상태를 `bid_notices.status`에 정확히 저장한다.
- 변경·취소 공고의 유효한 `chgDt`를 사용자 표시용 정정 시각으로 저장한다.
- `chgNtceRsn`을 나라장터가 제공한 원문 그대로 선택값으로 보존한다.
- 공고 목록의 기존 `status`가 실제 공고 종류를 나타내게 한다.
- 기존 공고 상세 API header에 상태, 정정 시각, 정정 사유를 제공한다.
- 같은 공고가 등록일시 조회와 변경일시 조회에 모두 들어와도 기존 최신성 규칙으로 결정적으로 수렴하게 한다.

### 1.2 비목표

- 변경 전·후 값 비교, 차수별 타임라인과 정정 팝업
- 정정공고 제외 필터와 추천 제외 정책
- 취소공고 자동 삭제 또는 비노출
- `chgNtceRsn`의 AI 요약, 품질 보정과 사유 추론
- Pipeline DAG, 나라장터 호출 조건과 원문 접수 HTTP 계약 변경
- 개찰·낙찰 결과 처리
- 기존 공고 원문 JSON을 추측성으로 역산하는 데이터 backfill

## 2. 현재 코드와 문제

현재 Pipeline은 공사·물품·용역 일반 공고 API를 등록일시와 변경일시 기준으로 각각 호출하고, 원문 JSON을 그대로 Backend에 전달한다.

```text
inqryDiv=1 -> 등록일시 기준 대상 조회
inqryDiv=3 -> 변경일시 기준 대상 조회
```

두 값은 조회 기준이므로 한 페이지 안의 각 공고 상태는 `ntceKindNm`으로 별도 판단해야 한다. 같은 공고가 같은 실행의 두 조회 결과에 모두 포함될 수도 있다.

현재 Backend 흐름은 다음과 같다.

```text
NaraBidNoticeListPayloadParser
-> NaraBidNoticeListParsedItem
-> NaraBidNoticeUpsertCommandMapper
-> BidNoticeUpsertCommand
-> BidNoticePersistenceAdapter.upsertAll()
```

문제는 `NaraBidNoticeUpsertCommandMapper`가 원문과 무관하게 다음 값을 고정한다는 점이다.

```kotlin
status = BidNoticeStatus.NORMAL
```

`chgDt`는 현재 `sourceVersionAt` 계산에만 사용되고, `chgNtceRsn`은 정규화되지 않는다. 따라서 원문 JSON에는 변경·취소 사실이 있어도 사용자 조회 모델에는 전달되지 않는다.

## 3. 데이터 모델과 DB 계약

### 3.1 Flyway migration

신규 migration은 현재 최신 V37 다음 번호를 사용한다.

```text
mate-api/src/main/resources/db/migration/
V38__bid_notice_change_metadata.sql
```

`bid_notices`에 다음 nullable 컬럼을 추가한다.

```sql
notice_changed_at TIMESTAMPTZ NULL
change_reason VARCHAR(4000) NULL
```

선택 이유:

- `notice_changed_at`은 사용자에게 보여줄 정정·취소 시각이며 기술적 최신성 값인 `source_version_at`과 분리한다.
- 나라장터 명세에서 `chgNtceRsn` 최대 길이는 4000이므로 `VARCHAR(4000)`으로 원천 계약을 그대로 표현한다.
- 두 원천 필드는 선택값이므로 DB에서도 nullable로 둔다.
- 기존 `status` 컬럼과 공고 key 제약은 변경하지 않는다.

기존 행은 다음처럼 유지한다.

```text
기존 status 값 유지
notice_changed_at = NULL
change_reason = NULL
```

운영 데이터 이관을 추측해 수행하지 않는다. 특히 과거 여러 원문 중 어느 버전이 현재 공고에 적용됐는지 migration SQL에서 재구성하지 않는다. MVP 운영 데이터가 없는 현재 전제에서는 신규 수집과 재수집부터 정확한 값을 저장한다.

### 3.2 application/domain 모델

다음 모델에 정정 정보를 추가한다.

```kotlin
BidNoticeUpsertCommand(
    status: BidNoticeStatus,
    noticeChangedAt: OffsetDateTime?,
    changeReason: String?,
)
```

공고 도메인 엔티티에도 같은 의미의 상태를 보존하되, jOOQ 타입이나 원문 필드명은 노출하지 않는다.

```kotlin
BidNotice(
    status: BidNoticeStatus,
    noticeChangedAt: LocalDateTime?,
    changeReason: String?,
)
```

조회 경계에는 기존 패턴대로 read model과 use case result를 거쳐 전달한다.

```text
BidNoticeDetailReadModel
-> BidNoticeDetailResult.Header
-> BidNoticeDetailResponse.HeaderResponse
```

## 4. 원문 정규화 규칙

### 4.1 상태 해석 위치

나라장터 문자열을 도메인 enum이 직접 알게 하지 않는다. 공고 목록 원문 parser 경계에서 공식 문자열을 `BidNoticeStatus`로 변환하고, 검산이 끝난 값을 `NaraBidNoticeListParsedItem`에 넣는다.

```kotlin
NaraBidNoticeListParsedItem(
    status: BidNoticeStatus,
    noticeChangedAt: OffsetDateTime?,
    changeReason: String?,
)
```

이렇게 하면 저장 mapper는 원문 JSON을 다시 해석하지 않고 준비된 값을 `BidNoticeUpsertCommand`로 옮기는 역할만 가진다.

### 4.2 상태별 정정 정보

| 상태 | `noticeChangedAt` | `changeReason` |
|---|---|---|
| `NORMAL` | `NULL` | `NULL` |
| `MODIFIED` | 유효한 `chgDt`, 없으면 `NULL` | 비어 있지 않은 `chgNtceRsn`, 없으면 `NULL` |
| `CANCELLED` | 유효한 `chgDt`, 없으면 `NULL` | 비어 있지 않은 `chgNtceRsn`, 없으면 `NULL` |
| `REBID` | `NULL` | `NULL` |

나라장터 명세에서 `chgDt`와 `chgNtceRsn`은 선택값이다. 따라서 변경·취소 상태 자체는 유효하지만 값이 비어 있는 경우, 공고를 버리거나 문구를 추측하지 않고 nullable 값으로 저장한다.

비어 있지 않은 `chgDt`는 기존과 동일하게 `yyyy-MM-dd HH:mm:ss`, `Asia/Seoul` 기준으로 엄격하게 해석한다. 형식이 잘못되면 기존 원본 버전 검증에서 해당 item의 데이터 오류로 처리한다.

`chgNtceRsn`은 다음 정책을 따른다.

- 누락, `null`, 빈 문자열과 공백 문자열은 `NULL`
- 값이 있으면 내용을 요약하거나 공고명 반복을 제거하지 않고 원문 그대로 저장
- 명세 최대 길이를 초과하면 DB에서 잘라 저장하지 않고 원문 계약 오류로 처리

### 4.3 명세 위반 방어

공식 명세가 정의한 네 종류 외의 값 또는 필드 누락은 정상 상태로 추측하지 않는다. 이는 별도 제품 결정이 아니라 기존 원문 parser의 계약 검증이다.

```text
정상 item -> 나머지 공고와 함께 저장
계약을 만족하지 않는 item -> 기존 item failure 기록
정상 item이 남아 있음 -> Job PARTIALLY_PROCESSED
```

새 parse error code는 상태 계약 위반이라는 사실이 드러나도록 둔다. 페이지 envelope 전체가 깨진 경우와 개별 item의 값이 잘못된 경우를 섞지 않는다.

## 5. 최신성 및 동시성

기존 공고 저장은 다음 조건에서만 UPDATE한다.

```sql
source_version_at IS NULL
OR source_version_at < incoming_source_version_at
```

MAT-65는 이 조건을 변경하지 않는다. 대신 같은 UPDATE 문에서 다음 세 값을 공고 본문과 함께 갱신한다.

```text
status
notice_changed_at
change_reason
```

예시:

```text
10:02 등록 원문: sourceVersionAt=10:02, status=NORMAL
10:10 변경 원문: sourceVersionAt=10:10, status=MODIFIED
```

처리 순서가 뒤집혀도 결과는 같다.

```text
등록 원문 먼저 저장 -> 변경 원문이 최신 버전으로 UPDATE
변경 원문 먼저 저장 -> 늦은 등록 원문은 unchanged
```

동일한 key와 동일한 `sourceVersionAt`인데 상태·정정 정보가 다르면 `BidNoticeUpsertCommand` 전체 비교 결과가 달라진다. 기존 consolidation 규칙에 따라 임의로 하나를 선택하지 않고 원문 계약 모순으로 처리한다.

첨부파일 최신성도 같은 공고 command의 `appliedNoticeKeys`를 사용하므로 기존 whole-set 교체 계약은 유지된다.

## 6. 저장과 트랜잭션 경계

기존 경계를 유지한다.

```text
준비 단계, transaction 밖
-> 원문 JSON 파싱
-> 상태·정정 정보 정규화
-> sourceVersionAt 계산
-> 같은 key의 최신 command 선택

Finalizer의 기존 REQUIRES_NEW transaction
-> Job token 잠금과 소유권 확인
-> 공고 조건부 insert/update
-> 적용 공고의 첨부파일 교체
-> Collection Run 연결
-> item failure 저장
-> Job terminal 상태 확정
```

상태·정정 정보만을 위한 별도 저장 transaction이나 별도 테이블을 만들지 않는다. 공고 저장이 실패하면 상태·정정 정보와 Job 확정도 함께 rollback된다.

## 7. 조회 API 계약

신규 endpoint를 만들지 않고 기존 상세 조회를 확장한다.

```http
GET /api/v1/bid-notices/{id}
```

성공 응답은 기존 `CommonResponse<BidNoticeDetailResponse>` 계약을 유지한다. `header`에 다음 필드를 추가한다.

```json
{
  "header": {
    "noticeName": "공동수급협정서 접수 여부 변경",
    "bidType": "SERVICE",
    "status": "MODIFIED",
    "noticeChangedAt": "2026-08-11T14:30:00+09:00",
    "changeReason": "공동수급협정서 접수 여부 변경",
    "noticeUrl": "https://www.g2b.go.kr/..."
  }
}
```

응답 규칙:

- `noticeChangedAt`: `OffsetDateTime?`, KST offset 포함
- `changeReason`: `String?`
- 값이 없으면 `null`이며 빈 문자열이나 생성한 안내 문구를 내려주지 않음
- 기존 `status` enum 문자열과 상세 200/404 오류 계약 유지
- 목록 API에는 새 필드를 추가하지 않고 기존 `status` 값만 실제 공고 종류로 바로잡음
- 정정·취소 상태라고 목록이나 상세 조회 대상에서 제외하지 않음

변경 경로:

```text
BidNoticeQueryPersistenceAdapter
-> BidNoticeQueryPersistenceMapper
-> BidNoticeDetailReadModel
-> BidNoticeQueryResultMapper
-> BidNoticeDetailResult.Header
-> BidNoticeQueryResponseMapper
-> BidNoticeDetailResponse.HeaderResponse
```

## 8. 오류와 엣지 케이스

### 8.1 개별 원문 item 오류

- `ntceKindNm` 누락 또는 공식 네 종류 외 값
- 비어 있지 않은 `chgDt`의 형식 오류
- `chgNtceRsn`의 명세 길이 초과

해당 item은 기존 실패 행에 원문과 오류 필드를 보존하고, 같은 페이지의 정상 공고는 계속 처리한다.

### 8.2 원문 전체 및 시스템 오류

- 응답 envelope, result code 또는 items 구조 오류는 기존 batch failure 계약 유지
- 같은 공고·같은 원본 버전의 정규화 결과가 다르면 영구 Job 실패
- DB enum 또는 nullable 계약과 맞지 않는 저장 row는 기존 C006 내부 불변식 오류
- 조건부 UPDATE 영향 건수 해석 실패는 기존 persistence 불변식 오류

### 8.3 중복 및 오래된 원문

- 같은 requestKey 재접수는 기존 Job 멱등 계약 유지
- 같은 공고가 등록일시·변경일시 조회 양쪽에서 들어와도 공고 key와 `sourceVersionAt`으로 수렴
- 동일 버전 재처리는 `unchanged`
- 오래된 버전은 현재 상태·정정 정보·첨부파일을 덮어쓰지 않음
- `unchanged`여도 이번 Collection Run에서 관찰한 활성 공고 연결은 기존대로 유지

## 9. 변경 파일 예상

### DB

- 신규 `V38__bid_notice_change_metadata.sql`

### 원문 parsing 및 준비

- `NaraBidNoticeListPayloadParser.kt`
- `NaraBidNoticeListParseErrorCode.kt`
- `NaraBidNoticeListParsedItem.kt`
- `NaraBidNoticeUpsertCommandMapper.kt`
- 필요 시 나라장터 공고 상태·정정 메타데이터 변환을 담당하는 작은 application 정책 파일

### 도메인 및 저장

- `BidNotice.kt`
- `BidNoticeUpsertCommand.kt`
- `BidNoticePersistenceAdapter.kt`
- Flyway 기반 jOOQ 생성 결과

### 조회 application 및 web

- `BidNoticeDetailReadModel.kt`
- `BidNoticeDetailResult.kt`
- `BidNoticeQueryPersistenceMapper.kt`
- `BidNoticeQueryResultMapper.kt`
- `BidNoticeDetailResponse.kt`
- `BidNoticeQueryResponseMapper.kt`

## 10. 구현 순서

하나의 실행 가능한 수직 Slice로 구현한다.

```text
V38 nullable 컬럼 추가
-> parser에서 공식 상태와 정정 정보 준비
-> command/domain 모델 확장
-> 조건부 INSERT/UPDATE에 새 필드 연결
-> 상세 read model과 header 응답 확장
-> jOOQ 정합성과 전체 애플리케이션 실행 가능성 확인
```

DB만 추가하고 애플리케이션 연결을 다음 Slice로 미루지 않는다. nullable Expand 단계만 별도 배포해야 할 운영 데이터와 rolling deployment 전제가 없고, 분리하면 한동안 상태가 계속 `NORMAL`로 저장되는 불완전한 단위가 남기 때문이다.

## 11. 구현 workflow 검증

구현 단계에서는 테스트 시나리오를 선결정하지 않고 다음 실행 가능성과 계약 정합성을 확인한다.

```bash
cd mate-api
./gradlew clean compileKotlin
./gradlew compileTestKotlin
./gradlew test --tests '*MateApiApplicationTests'
./gradlew ktlintCheck
./gradlew test
git diff --check
.agents/bin/workflow check
```

추가로 승인 계획과 최종 diff를 항목별로 대조한다.

- `ntceKindNm` 하드코딩 제거
- `sourceVersionAt`과 `noticeChangedAt` 의미 분리
- 조건부 UPDATE에 상태·시각·사유가 함께 포함됨
- 오래된 원문의 overwrite 차단 유지
- 목록 status 및 상세 header까지 전달됨
- Pipeline 범위 침범 없음
- 원문 사유를 생성·요약·잘라 저장하지 않음

## 12. 승인 조건

다음 계약을 승인하면 계획 metadata를 `status: approved`, `readiness: ready`, `phase: approved`로 변경하고 implement workflow로 넘긴다.

1. 공식 네 공고 종류를 기존 `BidNoticeStatus`에 정확히 매핑한다.
2. 변경·취소 상태의 유효한 `chgDt`와 선택적인 `chgNtceRsn`만 사용자 정정 정보로 저장한다.
3. `NORMAL`과 `REBID`의 사용자 정정 시각·사유는 `NULL`로 둔다.
4. 상태·정정 정보는 기존 `sourceVersionAt` 조건부 저장과 원자적으로 함께 반영한다.
5. 목록은 기존 status를 바로잡고, 상세 header만 `noticeChangedAt`, `changeReason`을 추가한다.
6. Pipeline 변경과 정정공고 필터는 하지 않는다.
