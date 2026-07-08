# MAT-30 Source Payload 부분 성공 상태명 통일 설계안

```yaml
active_track: MAT-30-source-payload-status-language
linear_issue: MAT-30
repo: mate-backend
workflow: design
phase: approved
owner: design
```

## 1. 목표

backend의 일반 공고 원문 JSON 저장 데이터 상태명에서 `PROCESSED_WITH_ERRORS`를 제거하고, 부분 성공 상태를 `PARTIALLY_PROCESSED`로 통일한다.

현재 상태는 다음처럼 둘로 갈라져 있다.

| 대상 | 현재 부분 성공 상태 |
|---|---|
| 일반 공고 원문 JSON 저장 데이터 | `PROCESSED_WITH_ERRORS` |
| 면허제한 원문 JSON 저장 데이터 | `PARTIALLY_PROCESSED` |

두 상태는 같은 도메인 의미다.

```text
payload 안의 일부 item은 정상 처리됐고,
일부 item은 실패 기록으로 남았다.
```

같은 개념에 두 단어를 쓰면 Airflow, backend, DB, 문서, 테스트가 서로 다른 계약을 가진 것처럼 보인다. 그래서 Mate의 표준 용어를 `PARTIALLY_PROCESSED`로 고정한다.

## 2. 비목표

이번 작업에서 하지 않는다.

- 원문 JSON 저장과 정규화 흐름 자체 변경
- Airflow DAG 수정
- pipelines backend client의 endpoint별 accepted status 정리
- 면허제한 수집 window 흐름 변경
- collection run / operation complete 설계 변경
- 관리자 재처리 API 추가

pipelines 쪽 accepted status 정리는 backend 계약이 정리된 뒤 별도 이슈로 다룬다.

## 3. 현재 코드 기준

### 3.1 일반 공고 원문 JSON 저장 데이터

현재 enum:

```kotlin
enum class SourcePayloadStatus {
    RECEIVED,
    PROCESSING,
    RETRY_WAIT,
    PROCESSED,
    PROCESSED_WITH_ERRORS,
    FAILED,
}
```

부분 실패가 있으면 `SourcePayloadPageWriter`가 `PROCESSED_WITH_ERRORS`를 반환한다.

```kotlin
private fun completedStatus(failedItemCount: Int): SourcePayloadStatus =
    if (failedItemCount == 0) {
        SourcePayloadStatus.PROCESSED
    } else {
        SourcePayloadStatus.PROCESSED_WITH_ERRORS
    }
```

DB constraint도 `PROCESSED_WITH_ERRORS`를 허용한다.

```sql
CHECK (status IN ('RECEIVED', 'PROCESSING', 'RETRY_WAIT', 'PROCESSED', 'PROCESSED_WITH_ERRORS', 'FAILED'))
```

### 3.2 면허제한 원문 JSON 저장 데이터

면허제한은 이미 `PARTIALLY_PROCESSED`를 사용한다.

```kotlin
enum class BidNoticeLicenseLimitSourcePayloadStatus {
    RECEIVED,
    PROCESSED,
    PARTIALLY_PROCESSED,
    FAILED,
}
```

## 4. 확정할 도메인 언어

앞으로 source payload 계열의 부분 성공 상태는 `PARTIALLY_PROCESSED`다.

| 상태 | 의미 |
|---|---|
| `RECEIVED` | 원본 JSON은 저장됐지만 아직 처리 결과가 확정되지 않음 |
| `PROCESSING` | backend가 처리권을 잡고 정규화 중 |
| `RETRY_WAIT` | 일시적 오류로 재시도 대기 |
| `PROCESSED` | 모든 item 정상 처리 |
| `PARTIALLY_PROCESSED` | 일부 item 정상 처리, 일부 item 실패 기록 |
| `FAILED` | payload 전체 처리 실패 |

`PROCESSED_WITH_ERRORS`는 legacy 이름으로 보고 새 코드에서는 만들지 않는다.

## 5. 변경 대상

### 5.1 enum

파일:

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/enums/SourcePayloadStatus.kt`

변경:

```kotlin
PROCESSED_WITH_ERRORS
```

를 제거하고

```kotlin
PARTIALLY_PROCESSED
```

를 추가한다.

### 5.2 완료 상태 결정 로직

파일:

- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/bid/sourcepayload/SourcePayloadPageWriter.kt`

변경:

```kotlin
failedItemCount == 0 -> PROCESSED
failedItemCount > 0  -> PARTIALLY_PROCESSED
```

으로 맞춘다.

### 5.3 완료/복구 후보 판단

파일 후보:

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/SourcePayloadProcessingPersistenceAdapter.kt`
- 관련 test helper

현재 완료 상태 목록이나 "처리 완료로 간주할 상태"에 `PROCESSED_WITH_ERRORS`가 들어가 있다면 `PARTIALLY_PROCESSED`로 바꾼다.

의미는 유지한다.

```text
PROCESSED와 PARTIALLY_PROCESSED는 다시 claim하지 않는 완료 상태다.
```

### 5.4 DB migration

기존 `V5__add_source_payload_processing.sql`를 직접 수정하지 않고 새 migration을 추가한다.

예상 파일:

```text
V11__rename_source_payload_partial_status.sql
```

작업 순서:

1. 기존 check constraint 제거
2. 기존 데이터 변환
3. 새 check constraint 추가

예상 SQL:

```sql
ALTER TABLE bid_notice_source_payloads
    DROP CONSTRAINT chk_bn_source_payload_status,
    DROP CONSTRAINT chk_bn_source_payload_processed_has_counts;

UPDATE bid_notice_source_payloads
SET status = 'PARTIALLY_PROCESSED'
WHERE status = 'PROCESSED_WITH_ERRORS';

ALTER TABLE bid_notice_source_payloads
    ADD CONSTRAINT chk_bn_source_payload_status
        CHECK (status IN ('RECEIVED', 'PROCESSING', 'RETRY_WAIT', 'PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')),
    ADD CONSTRAINT chk_bn_source_payload_processed_has_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            OR (
                succeeded_item_count IS NOT NULL
                AND failed_item_count IS NOT NULL
                AND item_count = succeeded_item_count + failed_item_count
            )
        );
```

기존 데이터가 거의 없더라도 migration을 넣는다. 이미 여러 branch와 PR이 오간 상태라 과거 migration을 수정하면 개발자별 로컬 DB 상태가 달라질 수 있다.

### 5.5 jOOQ generated code

이번 변경은 `status` 컬럼의 문자열 constraint 변경이라 generated table 구조 자체는 크게 바뀌지 않는다.

다만 프로젝트의 jOOQ 생성물이 migration 기준으로 갱신되는 구조라면 구현 agent가 기존 관례에 맞춰 생성/검증한다.

### 5.6 API 응답

일반 공고 원문 처리 API 응답의 status 값이 부분 성공일 때 `PARTIALLY_PROCESSED`로 내려간다.

기존 응답 shape는 바꾸지 않는다.

```json
{
  "sourcePayloadId": 123,
  "processed": true,
  "status": "PARTIALLY_PROCESSED",
  "succeededItemCount": 99,
  "failedItemCount": 1
}
```

## 6. 엣지 케이스

### 6.1 기존 DB에 legacy 상태가 있는 경우

`PROCESSED_WITH_ERRORS` row는 migration에서 `PARTIALLY_PROCESSED`로 변환한다.

### 6.2 stale worker가 예전 enum을 쓰는 경우

동시 배포 상황에서 구버전 app이 `PROCESSED_WITH_ERRORS`를 쓰면 새 constraint에서 실패한다.

현재 Mate는 운영 배포 전 개발 단계라 이 위험은 낮다. 그래도 변경은 backend 코드와 DB migration을 같은 배포 단위로 본다.

### 6.3 API client가 아직 `PROCESSED_WITH_ERRORS`를 허용하는 경우

backend는 더 이상 그 값을 만들지 않는다.

pipelines client가 당분간 legacy 값을 허용하더라도 backend 계약상 의미는 없다. 이 부분은 후속 pipelines 이슈에서 endpoint별 accepted status로 좁힌다.

### 6.4 처리 완료 조건

`PARTIALLY_PROCESSED`는 실패 item이 있지만 정상 item이 반영된 완료 상태다.

따라서 recovery claim 대상이 아니다. 실패 item 재처리는 별도 failure record 또는 수동 재처리 흐름으로 다룬다.

## 7. 테스트 계획

### 7.1 단위 테스트

대상:

- `SourcePayloadPageWriter`

검증:

- 실패 item이 0개면 `PROCESSED`
- 실패 item이 1개 이상이면 `PARTIALLY_PROCESSED`

### 7.2 persistence 테스트

대상:

- `SourcePayloadProcessingPersistenceAdapterTest`

검증:

- `PARTIALLY_PROCESSED`는 완료 상태로 간주되어 claim 대상에서 제외된다.
- check constraint가 `PARTIALLY_PROCESSED`를 허용한다.
- 완료 상태 count constraint가 `PROCESSED`, `PARTIALLY_PROCESSED`에 적용된다.

### 7.3 integration 테스트

대상:

- `NaraSourcePayloadProcessingServiceIntegrationTest`

검증:

- 일부 item 오류가 있을 때 정상 공고와 실패 기록이 함께 저장된다.
- 처리 결과 status는 `PARTIALLY_PROCESSED`다.
- DB row status도 `PARTIALLY_PROCESSED`다.

### 7.4 검색 검증

구현 후 다음 검색 기준을 만족해야 한다.

```bash
rg "PROCESSED_WITH_ERRORS" mate-api/src/main mate-api/src/test mate-api/src/main/resources/db/migration
```

허용 범위:

- 새 migration에서 기존 데이터 변환을 위해 문자열로 등장하는 것
- 필요 시 주석성 legacy 설명

불허:

- enum 값
- 새 처리 결과 생성 코드
- 테스트 기대값

## 8. 구현 slice 제안

구현 agent가 실제 slice를 최종 결정한다. 다만 설계 기준으로는 다음 순서가 가장 안전하다.

### Slice 1. enum과 처리 로직 변경

- `SourcePayloadStatus`에 `PARTIALLY_PROCESSED` 추가
- `PROCESSED_WITH_ERRORS` 제거
- `SourcePayloadPageWriter` 완료 상태 로직 변경
- 컴파일 오류를 따라가며 main code 참조 정리

### Slice 2. DB migration 추가

- `V11__rename_source_payload_partial_status.sql` 추가
- constraint 제거/데이터 변환/constraint 재생성
- 로컬 DB와 test DB에서 migration이 통과하는지 확인

### Slice 3. 테스트 기대값 정리

- 부분 성공 테스트의 display name과 assertion 수정
- 완료 상태 helper 수정
- integration test 기대값 수정

### Slice 4. 최종 검색/검증

- `rg "PROCESSED_WITH_ERRORS"` 결과 확인
- `./gradlew test` 또는 관련 테스트 우선 실행
- 필요 시 `./gradlew ktlintCheck`

## 9. 구현 agent에게 전달할 말

```text
MAT-30 구현을 진행해줘.

목표는 일반 공고 source payload의 부분 성공 상태명을 PROCESSED_WITH_ERRORS에서 PARTIALLY_PROCESSED로 통일하는 거야.

implementation_plan.md를 기준으로 하되, slice는 네가 코드 구조를 보고 더 작게 나눠도 돼.

중요한 원칙:
- 기존 V5 migration을 직접 고치지 말고 새 migration을 추가해.
- PROCESSED_WITH_ERRORS는 새 enum/처리 로직/테스트 기대값에서 제거해.
- 기존 데이터 변환을 위한 migration 문자열은 남아도 돼.
- 면허제한 source payload는 이미 PARTIALLY_PROCESSED를 쓰고 있으니 의미가 어긋나지 않는지 확인만 해.
- pipelines 수정은 이번 scope가 아니야.
```

## 10. 승인 상태

이 설계는 승인됐다.

다음 단계는 implement workflow에서 MAT-30 브랜치를 만들고 구현을 시작하는 것이다.
