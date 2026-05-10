# Airflow 기반 나라장터 원본 수집 1차 설계안

## 0. 결정 사항 요약

이번 1차 목표는 **Airflow가 나라장터 공사 공고 목록 원본 JSON을 수집하고, Spring Boot가 그 원본을 받아 PostgreSQL JSONB와 도메인 테이블에 저장하는 최소 파이프라인**을 만드는 것이다.

책임은 다음처럼 고정한다.

```text
Airflow
- 나라장터 API 호출
- 스케줄/재시도/백필 관리
- Spring 내부 API로 원본 JSON 전달

Spring Boot
- 내부 수집 API 제공
- 원본 JSONB 저장
- bid_notices 도메인 정규화/upsert
- 사용자 조회 API의 진실 공급원

PostgreSQL
- mate_app: 서비스 데이터
- mate_airflow: Airflow metadata
```

운영에서는 RDS PostgreSQL 인스턴스 1개 안에 `mate_app`, `mate_airflow` 데이터베이스를 논리적으로 나눈다. 로컬도 같은 구조를 따른다.

## 1. 1차 범위

### 포함

- 로컬 PostgreSQL을 `mate_app`, `mate_airflow` 논리 DB 구조로 정리한다.
- Spring Boot 로컬 datasource를 `mate_app`으로 연결한다.
- `bid_notice_source_payloads` 테이블을 추가한다.
- Airflow가 호출할 Spring 내부 API를 추가한다.
- 내부 API는 나라장터 원본 JSON batch를 받는다.
- Spring은 원본 JSON을 JSONB로 저장하고, 기존 `bid_notices`에 공고 기본 정보를 upsert한다.
- 기존 Spring `BidNoticeSyncScheduler`는 Airflow와 중복 실행되지 않도록 설정값으로 끌 수 있게 한다.
- Airflow DAG `daily_nara_bid_sync`를 추가한다.
- Airflow DAG는 나라장터 공사 공고 목록 API를 호출하고, 페이지 단위 원본 JSON을 Spring 내부 API로 보낸다.

### 제외

- 공고 상세 API 수집
- 기초금액 수집
- 면허/업종 제한 수집
- 참가가능지역 수집
- 첨부파일 다운로드
- AI 자격조건 파싱
- S3 저장
- 분석업체 매칭
- 전자계약

이 항목들은 1차 파이프라인이 안정화된 뒤 `1.1`, `1.2` 단계로 확장한다.

## 2. 클래스/모듈 다이어그램

```mermaid
flowchart LR
    AF["Airflow DAG\n daily_nara_bid_sync"] -->|"POST /internal/v1/nara/source-payloads"| IC["NaraSourcePayloadController"]
    IC --> IS["NaraSourcePayloadIngestionService"]
    IS --> SR["BidNoticeSourcePayloadRepository"]
    IS --> NP["NaraBidNoticePayloadNormalizer"]
    NP --> BR["BidNoticeRepository"]
    NP --> BB["BidNoticeBulkRepository"]
    SR --> DB[("PostgreSQL mate_app")]
    BR --> DB
    BB --> DB
```

### 패키지 위치

Spring 쪽은 기존 도메인 규칙을 유지한다.

```text
mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/
  controller/
    NaraSourcePayloadController.kt
  dto/
    NaraSourcePayloadIngestRequest.kt
    NaraSourcePayloadIngestResponse.kt
  entity/
    BidNoticeSourcePayload.kt
    enums/NaraSourceOperation.kt
    enums/SourcePayloadStatus.kt
  repository/
    BidNoticeSourcePayloadRepository.kt
  service/
    NaraSourcePayloadIngestionService.kt
    NaraBidNoticePayloadNormalizer.kt
```

Airflow 쪽은 현재 저장소 안에 먼저 둔다. 나중에 `mate-pipelines` repo로 분리하기 쉽게 폴더를 분리한다.

```text
mate-pipelines/
  dags/
    daily_nara_bid_sync.py
  src/mate_pipelines/
    nara_client.py
    spring_ingestion_client.py
  tests/
  requirements.txt
```

## 3. 데이터 스키마

### 로컬 PostgreSQL

현재 `mate-api/docker-compose.yml`은 `mate` DB 하나만 만든다. 1차에서는 같은 PostgreSQL 컨테이너 안에 다음 DB를 만든다.

```text
mate_app
- Spring Boot 서비스 DB
- Flyway migration 대상

mate_airflow
- Airflow metadata DB
- dag_run, task_instance, xcom 등 Airflow 내부 테이블
```

초기 구현에서는 init SQL 또는 compose entrypoint로 두 DB를 만든다.

### Flyway DDL

새 마이그레이션 후보:

```sql
CREATE TABLE bid_notice_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    source VARCHAR(30) NOT NULL,
    operation VARCHAR(100) NOT NULL,
    request_key VARCHAR(200) NOT NULL,
    request_params JSONB NOT NULL,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    status VARCHAR(30) NOT NULL,
    item_count INTEGER NOT NULL DEFAULT 0,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bid_notice_source_payload_request_key UNIQUE (request_key)
);

CREATE INDEX idx_bn_source_payloads_operation
    ON bid_notice_source_payloads(operation);

CREATE INDEX idx_bn_source_payloads_status
    ON bid_notice_source_payloads(status);

CREATE INDEX idx_bn_source_payloads_fetched_at
    ON bid_notice_source_payloads(fetched_at);
```

### Entity 설계

```kotlin
@Entity
@Table(name = "bid_notice_source_payloads")
@SQLRestriction("deleted_at IS NULL")
class BidNoticeSourcePayload(
    source: String,
    operation: NaraSourceOperation,
    requestKey: String,
    requestParams: JsonNode,
    payloadJson: JsonNode,
    fetchedAt: LocalDateTime,
    itemCount: Int,
) : BaseEntity() {
    @Column(name = "source", length = 30, nullable = false)
    val source: String = source

    @Enumerated(EnumType.STRING)
    @Column(name = "operation", length = 100, nullable = false)
    val operation: NaraSourceOperation = operation

    @Column(name = "request_key", length = 200, nullable = false, unique = true)
    val requestKey: String = requestKey

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_params", columnDefinition = "jsonb", nullable = false)
    val requestParams: JsonNode = requestParams

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload_json", columnDefinition = "jsonb", nullable = false)
    val payloadJson: JsonNode = payloadJson

    @Column(name = "fetched_at", nullable = false)
    val fetchedAt: LocalDateTime = fetchedAt

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 30, nullable = false)
    var status: SourcePayloadStatus = SourcePayloadStatus.RECEIVED
        protected set

    @Column(name = "item_count", nullable = false)
    val itemCount: Int = itemCount

    @Column(name = "processed_at")
    var processedAt: LocalDateTime? = null
        protected set

    @Column(name = "error_message", length = 1000)
    var errorMessage: String? = null
        protected set

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null

    fun markProcessed(clock: Clock) {
        status = SourcePayloadStatus.PROCESSED
        processedAt = LocalDateTime.now(clock)
        errorMessage = null
    }

    fun markFailed(message: String) {
        status = SourcePayloadStatus.FAILED
        errorMessage = message.take(1000)
    }
}
```

엔티티는 프로젝트 규칙에 맞춰 public setter를 열지 않고, 상태 변경은 business method로만 한다.

## 4. 내부 API 설계

### Endpoint

```http
POST /internal/v1/nara/source-payloads
```

이 API는 사용자용 API가 아니다. Airflow만 호출하는 내부 ingestion API다.

### 인증

1차 추천 방식:

```http
X-Mate-Internal-Key: <secret>
```

- `mate.internal-api.key` 설정값과 비교한다.
- `/internal/**` 요청에만 적용한다.
- 키가 없거나 틀리면 `401 UNAUTHORIZED` 또는 `403 FORBIDDEN`을 반환한다.
- 운영에서는 AWS Secrets Manager 또는 Parameter Store로 옮긴다.

### Request

```json
{
  "source": "NARA",
  "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
  "requestKey": "nara:GET_BID_PBLANC_LIST_INFO_CNSTWK:202605101000:1",
  "fetchedAt": "2026-05-10T10:00:00",
  "requestParams": {
    "inqryDiv": "1",
    "inqryBgnDt": "202605100930",
    "inqryEndDt": "202605101000",
    "pageNo": "1",
    "numOfRows": "100"
  },
  "payload": {
    "response": {
      "header": {
        "resultCode": "00",
        "resultMsg": "NORMAL SERVICE."
      },
      "body": {
        "items": []
      }
    }
  }
}
```

### Response

```json
{
  "requestKey": "nara:GET_BID_PBLANC_LIST_INFO_CNSTWK:202605101000:1",
  "status": "PROCESSED",
  "received": 100,
  "created": 30,
  "updated": 65,
  "skipped": 5,
  "failed": 0
}
```

Controller 반환은 프로젝트 규칙대로 `CommonResponse<T>`로 감싼다.

## 5. Spring 처리 흐름

```text
1. 내부 API 요청 수신
2. requestKey 중복 확인
3. 원본 JSONB 저장
4. payload.response.body.items 추출
5. items를 NaraBidNoticeDto로 변환
6. bidNtceNo + bidNtceOrd 기준 기존 공고 조회
7. 기존 공고면 update
8. 신규 공고면 bulk insert
9. source payload 상태를 PROCESSED로 변경
10. 처리 결과 반환
```

기존 `BidNoticeSyncService`의 private mapping 로직은 재사용하기 어렵다. 따라서 `NaraBidNoticePayloadNormalizer` 또는 `NaraBidNoticeMapper`로 분리한다.

```kotlin
class NaraBidNoticeMapper {
    fun toBidNotice(dto: NaraBidNoticeDto): BidNotice
}
```

기존 Spring Scheduler와 새 ingestion API가 같은 mapper를 쓰면 정합성이 좋아진다.

## 6. Airflow DAG 설계

```text
daily_nara_bid_sync
나라장터 공사 공고 목록을 주기적으로 수집해서 Spring 내부 API로 전달하는 DAG
```

1차 DAG 흐름:

```text
1. build_query_window
   - 이번 수집 기간을 계산한다.
   - 예: 지금 시각 기준 최근 30분.

2. fetch_bid_notice_list_page
   - 나라장터 공사 공고 목록 API를 page 단위로 호출한다.
   - pageNo, numOfRows를 사용한다.

3. post_raw_payload_to_spring
   - 받은 원본 JSON을 Spring 내부 API로 전달한다.
   - requestKey를 함께 보내 중복 처리를 가능하게 한다.

4. continue_until_empty
   - items가 비거나 마지막 페이지에 도달하면 종료한다.

5. log_summary
   - 전체 page 수, 성공/실패 수를 Airflow 로그로 남긴다.
```

Airflow는 `bid_notices` 같은 도메인 테이블에 직접 쓰지 않는다.

## 7. 기존 Scheduler 처리

현재 `BidNoticeSyncScheduler`는 5분마다 Spring에서 나라장터 API를 직접 호출한다. Airflow를 주 수집 경로로 사용하면 중복 수집 위험이 있다.

1차에서는 설정값을 추가한다.

```yaml
mate:
  bid-sync:
    scheduler-enabled: false
```

그리고 scheduler는 조건부 bean 또는 조건부 실행으로 바꾼다.

```kotlin
@ConditionalOnProperty(
    prefix = "mate.bid-sync",
    name = ["scheduler-enabled"],
    havingValue = "true",
    matchIfMissing = false,
)
@Component
class BidNoticeSyncScheduler(...)
```

로컬/운영의 주 경로는 Airflow로 두고, Spring Scheduler는 fallback으로만 켤 수 있게 한다.

## 8. 예외/엣지 케이스

| 케이스 | 처리 |
| --- | --- |
| 같은 `requestKey` 재전송 | idempotent하게 기존 처리 결과 반환 또는 skip |
| payload JSON 형식 오류 | `INVALID_INPUT_VALUE` 또는 전용 ErrorCode |
| 나라장터 응답 resultCode 오류 | payload는 저장하되 처리 status는 `FAILED` |
| item에 `bidNtceNo` 없음 | 해당 item skip, failed count 증가 |
| item에 `bidNtceOrd` 없음 | 해당 item skip, failed count 증가 |
| 같은 `(bidNtceNo, bidNtceOrd)` 존재 | 기존 `BidNotice.update()` |
| DB unique 충돌 | requestKey/bid key 기준 재조회 후 안전 처리 |
| Airflow 재시도 | 같은 requestKey로 재호출되므로 중복 저장 방지 |
| 내부 API 인증 실패 | 401/403 반환, Airflow task 실패 |

전용 ErrorCode 후보:

```kotlin
enum class BidIngestionErrorCode : ErrorCode {
    DUPLICATED_SOURCE_PAYLOAD,
    INVALID_SOURCE_PAYLOAD,
    UNSUPPORTED_NARA_OPERATION,
    INTERNAL_API_KEY_INVALID,
}
```

단, 1차에서는 기존 `GlobalErrorCode.INVALID_INPUT_VALUE`, `UNAUTHORIZED`, `FORBIDDEN`을 먼저 사용해도 된다.

## 9. 테스트 계획

### Spring unit/service test

- 정상 payload를 받으면 `bid_notice_source_payloads`에 원본이 저장된다.
- 정상 payload의 items가 `bid_notices`에 신규 저장된다.
- 같은 `bidNtceNo + bidNtceOrd`가 다시 들어오면 update된다.
- 같은 `requestKey`가 다시 들어오면 중복 처리되지 않는다.
- `bidNtceNo`가 없는 item은 skip된다.
- payload 구조가 깨져 있으면 실패 상태가 저장된다.

### Spring controller test

- 내부 키가 없으면 실패한다.
- 내부 키가 맞으면 ingestion service를 호출한다.
- 응답은 `CommonResponse`로 감싸진다.

### Repository/Flyway test

- `payload_json` JSONB 저장이 동작한다.
- `request_key` unique constraint가 동작한다.

### Airflow test

- DAG import가 성공한다.
- 나라장터 응답 mock을 Spring API payload로 변환한다.
- Spring API 실패 시 task가 실패해서 Airflow retry 대상이 된다.

### 통합 검증

- 로컬 PostgreSQL volume을 띄운다.
- Spring Boot를 local profile로 실행한다.
- Airflow DAG를 수동 실행한다.
- `bid_notice_source_payloads`와 `bid_notices`에 데이터가 들어왔는지 확인한다.
- `./gradlew test`를 실행한다.

## 10. 구현 순서

### Slice 1. 로컬 DB 분리와 source payload 테이블

- `mate-api/docker-compose.yml` 또는 init SQL로 `mate_app`, `mate_airflow` 생성
- Spring local datasource를 `mate_app`으로 변경
- Flyway migration으로 `bid_notice_source_payloads` 추가
- Entity/Repository 추가
- JSONB 저장 테스트

### Slice 2. Spring 내부 ingestion API

- Request/Response DTO 추가
- 내부 API controller 추가
- 내부 API key 인증 추가
- source payload 저장 service 추가
- 중복 `requestKey` 처리 테스트

### Slice 3. 공고 목록 payload 정규화

- `NaraBidNoticeMapper` 분리
- 기존 `BidNoticeSyncService`와 새 ingestion service가 mapper 공유
- payload items를 `bid_notices`에 upsert
- 신규/수정/skip count 반환

### Slice 4. 기존 Spring Scheduler feature flag

- `mate.bid-sync.scheduler-enabled` 추가
- Scheduler conditional 처리
- Airflow 도입 시 중복 실행 방지

### Slice 5. Airflow 최소 파이프라인

- `mate-pipelines` 폴더 추가
- Airflow DAG 추가
- 나라장터 공사 공고 목록 API 호출
- Spring 내부 API 호출
- 로컬 실행 문서 또는 README 추가

## 11. 확인 필요

현재 추천은 다음과 같다.

```text
1차 구현은 공사 공고 목록 API만 대상으로 한다.
원본 JSON은 PostgreSQL JSONB에 저장한다.
첨부파일은 1차에서 다운로드하지 않는다.
Airflow와 Spring은 내부 API로 연결한다.
로컬/운영 모두 PostgreSQL DB를 mate_app, mate_airflow로 논리 분리한다.
```

이 설계가 승인되면 implement workflow에서 Slice 1부터 진행한다.
