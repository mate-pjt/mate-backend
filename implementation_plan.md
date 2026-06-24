# mate-backend jOOQ-only 전환 및 나라장터 수집 1차 설계안

active_track: source-payload-normalization

## 0. 결정 사항 요약

이번 1차 목표는 **JPA/Hibernate 의존을 먼저 제거하고, mate-backend를 Flyway + jOOQ 중심 구조로 정리한 뒤, Airflow가 수집한 나라장터 공사 공고 원본 JSON을 Spring Boot가 받아 PostgreSQL JSONB와 도메인 테이블에 저장하는 최소 파이프라인**을 만드는 것이다.

우선순위는 아래처럼 고정한다.

```text
1. JPA 제거 기반공사
2. bid 도메인 jOOQ 전환
3. 전체 JPA 의존성 제거
4. Airflow -> backend source payload ingestion API 완성
5. source payload -> bid_notices 정규화/upsert
```

이 결정을 먼저 하는 이유는 현재 단계에서 JPA와 jOOQ가 섞인 구조를 방치하면, 추천/회원/회사/계약 기능이 붙은 뒤 제거 비용이 크게 증가하기 때문이다. 아직 기능이 많지 않은 지금 영속성 방향을 고정한다.

영속성 방향은 **jOOQ-only**로 고정한다. 기존 JPA/Hibernate 기반 코드는 단계적으로 제거하고, 새로 만드는 수집/정규화/조회/추천 저장 로직은 jOOQ를 기준으로 구현한다.

```text
Flyway migration
- DB 스키마의 진실
- 테이블, 제약조건, 인덱스, 기본값을 명시한다.

jOOQ codegen
- Flyway가 만든 실제 PostgreSQL 스키마를 읽어 타입 안전한 테이블/레코드 코드를 생성한다.
- repository 구현에서만 직접 사용한다.

Spring service/controller
- jOOQ generated record를 직접 노출하지 않는다.
- command/result/read model을 통해 persistence 세부 구현을 감춘다.
```

### 도메인 모델 전략

JPA Entity를 제거한다고 해서 도메인 모델을 없애는 것은 아니다.

기존 JPA 구조에서는 한 클래스가 DB 매핑, 도메인 의미, 저장 입력, 조회 결과 역할을 동시에 맡았다. jOOQ-only 전환 이후에는 역할을 분리한다.

```text
Domain Model
- 우리 서비스가 이해하는 핵심 비즈니스 개념
- DB annotation이 없는 plain Kotlin class/value class
- 비즈니스 판단과 규칙을 가진다.

Command / Query
- service 또는 repository에 전달하는 쓰기/조회 요청
- "무엇을 저장/변경/조회할 것인가"를 표현한다.

ReadModel / Result
- repository 또는 service가 반환하는 내부 결과
- API 응답 DTO와 같을 수도 있지만 web 계층 타입에 직접 의존하지 않는다.

Response DTO
- controller가 외부 API 사용자에게 반환하는 계약
- CommonResponse<T>로 감싸져 나간다.
```

도메인 모델은 반드시 유지하되, DB 테이블과 1:1로 만들지는 않는다.

```text
도메인 모델로 유지/도입할 후보
- BidNotice
- Company
- Member
- Region
- Industry
- Money
- Email
- BusinessNumber
- PhoneNumber
- BidNoticeOriginalKey

도메인 모델 생략 가능 후보
- bid_notice_source_payloads
- bid_notice_industries 연결 row
- bid_notice_participation_regions 연결 row
- recommendation_index
```

기준은 다음과 같다.

```text
사용자가 이해하는 핵심 개념이다
-> 도메인 모델

비즈니스 규칙이나 상태 전이가 있다
-> 도메인 모델

값 자체에 검증 규칙이 있다
-> Value Object

로그, 원본 보관, 색인, 단순 연결 테이블이다
-> Command/Result/ReadModel만으로 시작 가능
```

## 1. 전체 전환 전략

### 1.1 핵심 원칙

```text
JPA Entity 제거
-> domain model은 plain Kotlin으로 유지
-> DB 입출력은 command/query/result/read model로 분리
-> repository 내부에서만 jOOQ generated type 사용
-> controller/service에는 jOOQ record 노출 금지
```

도메인 모델은 테이블 매핑 객체가 아니다. 예를 들어 `BidNotice`는 `bid_notices` row 자체가 아니라 "우리 서비스가 이해하는 입찰공고"다.

```text
Controller
-> Request DTO
-> UseCase Command / Query
-> Service
-> Domain Model / Value Object
-> Repository Command / Query
-> jOOQ
-> Repository Result / ReadModel
-> Service Result
-> Response DTO
```

### 1.2 패키지 방향

기존 패키지 구조를 크게 흔들지 않되, JPA 의미가 강한 `entity` 패키지는 단계적으로 정리한다.

```text
domain/bid/
  model/
    BidNotice.kt
    BidNoticeOriginalKey.kt
    Region.kt
    Industry.kt
  vo/
    Money.kt
  dto/
    controller request/response DTO
  repository/
    *Command.kt
    *Query.kt
    *Result.kt
    *ReadModel.kt
    *JooqRepository.kt
  service/
    use case service
```

현재 프로젝트에 이미 `entity` 패키지가 있으므로 한 번에 패키지 이동을 강제하지 않는다. 다만 JPA annotation을 제거한 뒤, 다음 정리 slice에서 `model` 패키지로 옮기는 것을 추천한다.

### 1.3 감사 컬럼 정책

JPA auditing을 제거하면 `BaseEntity`도 제거 대상이 된다.

```text
created_at
- DB default CURRENT_TIMESTAMP 사용
- insert repository에서 특별히 세팅하지 않는다.

updated_at
- DB default CURRENT_TIMESTAMP 사용
- update repository에서 명시적으로 CURRENT_TIMESTAMP 또는 Clock 기반 값을 세팅한다.

deleted_at
- soft delete가 필요한 테이블은 jOOQ update로 deleted_at을 세팅한다.
- 조회 repository는 기본적으로 deleted_at IS NULL 조건을 명시한다.
```

MVP에서는 DB trigger를 도입하지 않는다. 이유는 동작이 숨겨져 테스트와 로컬 이해가 어려워지기 때문이다. 우선 repository가 update 시 `updated_at`을 명시하는 방향으로 간다.

### 1.4 enum/value object 저장 정책

```text
Enum
- DB에는 VARCHAR로 저장한다.
- jOOQ repository mapper에서 enum.name <-> enum value 변환을 담당한다.

Money
- DB에는 BIGINT 원 단위로 저장한다.
- JPA AttributeConverter는 제거한다.
- jOOQ mapper에서 Long <-> Money 변환을 담당한다.

Email, PhoneNumber, BusinessNumber
- DB에는 VARCHAR로 저장한다.
- @Embeddable/@Column 제거
- value class 또는 plain value object로 유지한다.
```

### 1.5 테스트 전략

JPA mapping test는 제거하고 아래 테스트로 대체한다.

```text
Domain model test
- 비즈니스 규칙과 value object 검증

Repository integration test
- jOOQ query/insert/update 결과 검증
- JSONB, unique, foreign key, check constraint 검증

Service test
- use case 흐름 검증
- repository는 fake 또는 test double 사용 가능

Architecture test
- jakarta.persistence, JpaRepository, EntityManager 사용 금지 검증
```

최종 완료 기준은 아래 검색 결과가 production/test 코드에서 모두 0이 되는 것이다.

```bash
rg "jakarta.persistence|JpaRepository|EntityManager|spring-boot-starter-data-jpa|plugin.jpa"
```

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
- DB 쓰기/읽기는 jOOQ repository를 통해 수행

PostgreSQL
- mate_app: 서비스 데이터
- mate_airflow: Airflow metadata
```

운영에서는 RDS PostgreSQL 인스턴스 1개 안에 `mate_app`, `mate_airflow` 데이터베이스를 논리적으로 나눈다. 로컬도 같은 구조를 따른다.

## 2. 1차 범위

### 포함

- JPA/Hibernate production 의존성을 제거한다.
- `bid` 도메인 JPA Entity/Repository를 jOOQ 기반 구조로 전환한다.
- `company`, `member`, `auth` 도메인 JPA Entity를 plain Kotlin domain model 또는 command/result 중심 구조로 전환한다.
- JPA mapping test를 제거하고 domain/repository integration test로 대체한다.
- Gradle에서 JPA plugin/starter/test starter를 제거한다.
- 로컬 PostgreSQL을 `mate_app`, `mate_airflow` 논리 DB 구조로 정리한다.
- Spring Boot 로컬 datasource를 `mate_app`으로 연결한다.
- `bid_notice_source_payloads` 테이블을 추가한다.
- Airflow가 호출할 Spring 내부 API를 추가한다.
- 내부 API는 나라장터 원본 JSON batch를 받는다.
- Spring은 원본 JSON을 JSONB로 저장하고, 기존 `bid_notices`에 공고 기본 정보를 upsert한다.
- 기존 Spring `BidNoticeSyncScheduler`는 Airflow와 중복 실행되지 않도록 설정값으로 끌 수 있게 한다.
- Airflow DAG `nara_bid_backfill_sync`, `nara_bid_incremental_sync`를 사용한다.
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

## 3. JPA 제거 구현 계획

### Phase A. bid 도메인 JPA 제거

먼저 `bid`부터 전환한다. 이유는 공고 추천 MVP의 중심이고, 이미 source payload 저장이 jOOQ로 이동했기 때문이다.

대상 production 코드:

```text
domain/bid/entity/BidNotice.kt
domain/bid/entity/Region.kt
domain/bid/entity/BidNoticeIndustry.kt
domain/bid/entity/BidNoticeParticipationRegion.kt
domain/bid/entity/BidNoticeAttachment.kt
domain/bid/repository/BidNoticeRepository.kt
domain/bid/repository/BidNoticeBulkRepository.kt
domain/bid/repository/BidNoticeBulkRepositoryImpl.kt
domain/bid/service/BidNoticeSyncService.kt
domain/bid/vo/MoneyConverter.kt
```

전환 방향:

```text
BidNotice, Region
-> JPA annotation 제거
-> plain Kotlin domain model로 유지

BidNoticeIndustry, BidNoticeParticipationRegion, BidNoticeAttachment
-> 우선 DB 연결 row/read model 중심으로 전환
-> 비즈니스 규칙이 생기기 전까지 별도 도메인 모델은 최소화

BidNoticeRepository
-> 제거
-> BidNoticeJooqRepository 추가

BidNoticeBulkRepositoryImpl
-> jOOQ batch insert/upsert repository로 교체

BidNoticeSyncService
-> JPA repository 의존 제거
-> jOOQ command/result 기반 repository 의존으로 교체

MoneyConverter
-> 제거
-> jOOQ mapper에서 Money 변환
```

권장 repository model:

```text
BidNoticeUpsertCommand
- bidNtceNo
- bidNtceOrd
- noticeName
- bidType
- status
- bidBeginAt
- bidEndAt
- openAt
- orderAgencyName
- demandAgencyName
- orderingRegionId
- orderingRegionName
- budgetAmount
- estimatedPrice
- basePrice
- flags
- noticeUrl

BidNoticeUpsertResult
- id
- bidNtceNo
- bidNtceOrd
- created

BidNoticeExistingKey
- id
- bidNtceNo
- bidNtceOrd
```

완료 기준:

```text
- bid 도메인 production 코드에서 jakarta.persistence import가 없다.
- BidNoticeRepository : JpaRepository가 제거된다.
- BidNoticeSyncService가 jOOQ repository를 사용한다.
- bid_notices unique key 기준 upsert가 테스트된다.
- 같은 bidNtceNo라도 bidNtceOrd가 다르면 별도 row로 저장된다.
```

### Phase B. company/member/auth JPA 제거

bid 전환 후 회원/회사/권한 도메인을 전환한다.

대상 production 코드:

```text
domain/company/entity/Company.kt
domain/company/entity/Industry.kt
domain/company/entity/CompanyIndustry.kt
domain/member/entity/Member.kt
domain/auth/entity/Role.kt
domain/auth/entity/MemberRole.kt
domain/common/vo/Address.kt
domain/common/vo/Email.kt
domain/common/vo/PhoneNumber.kt
domain/common/vo/BusinessNumber.kt
```

전환 방향:

```text
Company, Member
-> plain Kotlin domain model 유지
-> 상태/검증 메서드는 domain model에 유지

Role, MemberRole
-> 권한 정책이 단순하면 read model/result 중심으로 시작
-> 권한 상태 전이가 생기면 domain model 도입

Industry
-> bid/company에서 공통으로 쓰는 domain model 후보
-> master data 성격이 강하므로 read model과 domain model 경계를 단순하게 유지

Address, Email, PhoneNumber, BusinessNumber
-> JPA annotation 제거
-> value object 유지
```

완료 기준:

```text
- company/member/auth/common production 코드에서 jakarta.persistence import가 없다.
- JPA mapping test가 제거되거나 repository/domain test로 대체된다.
- value object는 DB annotation 없이 자체 검증만 가진다.
```

### Phase C. global JPA 제거

모든 도메인에서 JPA annotation과 repository를 제거한 뒤 global 설정과 빌드 의존성을 제거한다.

대상:

```text
global/common/BaseEntity.kt
global/config/JpaConfig.kt
build.gradle.kts
architecture tests
JPA mapping tests
```

전환 방향:

```text
BaseEntity
-> 제거
-> 필요한 경우 domain model에는 id/audit 필드를 넣지 않는다.
-> DB read model/result에만 id/createdAt/updatedAt을 둔다.

JpaConfig
-> 제거

build.gradle.kts
-> kotlin("plugin.jpa") 제거
-> allOpen jakarta.persistence 설정 제거
-> spring-boot-starter-data-jpa 제거
-> spring-boot-starter-data-jpa-test 제거

ArchitectureTest
-> JPA 규칙 검사에서 jOOQ-only 금지 규칙으로 변경
```

완료 기준:

```text
rg "jakarta.persistence|JpaRepository|EntityManager" src/main src/test
-> 결과 0

rg "spring-boot-starter-data-jpa|plugin.jpa" build.gradle.kts
-> 결과 0

./gradlew compileKotlin compileTestKotlin test
-> 통과
```

### Phase D. Airflow ingestion API 재개

JPA 제거가 끝난 뒤 Airflow와 연결되는 내부 API를 완성한다.

대상:

```text
NaraSourcePayloadController
internal ingestion token
NaraSourcePayloadIngestionService
BidNoticeSourcePayloadJooqRepository
```

완료 기준:

```text
- POST /internal/v1/nara/source-payloads 신규 요청은 201 Created
- 중복 requestKey 요청은 200 OK duplicate=true
- local/dev token 정책이 명확하다.
- mate-pipelines DAG가 backend 저장까지 성공한다.
```

### Phase E. source payload 정규화와 bid_notices upsert

마지막으로 수집된 원본 JSON을 `bid_notices`로 정규화한다.

대상:

```text
NaraBidNoticePayloadParser
NaraBidNoticeMapper
BidNoticeJooqRepository
BidNoticeSourcePayload processing repository
```

완료 기준:

```text
- payloadJson.response.body.items.item 배열/단건/없음 모두 처리
- bidNtceNo + bidNtceOrd 기준 upsert
- 전체 item 반영 성공 시 source payload PROCESSED
- 일부 item의 데이터 품질 오류 시 정상 item은 반영하고 source payload PROCESSED_WITH_ERRORS
- DB 연결, SQL, 코드 오류 등 시스템 오류 시 페이지 단위 전체 rollback 후 source payload FAILED
- 제외된 item은 bid_notice_source_payload_failures에 원본과 실패 이유를 저장
```

### Source Payload 부분 실패 정책

나라장터 목록 API의 한 page 응답 전체를 source payload 한 행으로 저장하지만, 정규화는 공고 item 단위로 검증한다.

```text
나라장터 page 1 응답 100건
-> bid_notice_source_payloads 1행에 원본 JSONB 저장
-> 100건을 모두 파싱/검증
-> 정상 99건은 bid_notices에 upsert
-> 데이터 오류 1건은 bid_notice_source_payload_failures에 저장
-> source payload는 PROCESSED_WITH_ERRORS
```

오류는 다음 두 종류로 나눈다.

| 오류 종류 | 예 | 처리 |
|---|---|---|
| item 데이터 품질 오류 | `bidNtceNo` 누락, 날짜 형식 오류 | 해당 item만 제외하고 나머지 item 반영 |
| batch 시스템 오류 | DB 연결 실패, SQL 오류, 예상하지 못한 코드 오류 | 해당 page 정규화 작업 전체 rollback |

Source Payload 상태 의미:

| 상태 | 의미 | 완료 여부 |
|---|---|---|
| `RECEIVED` | 원본 저장 완료, 정규화 전 | 미완료 |
| `PROCESSED` | 모든 item 정상 반영 | 완료 |
| `PROCESSED_WITH_ERRORS` | 전체 item 검사는 끝났지만 일부 item을 데이터 오류로 제외 | 완료 |
| `FAILED` | 시스템 오류로 page 정규화 전체 rollback | 실패 |

`PARTIALLY_PROCESSED`라는 이름은 작업이 중간에 멈춘 상태로 오해할 수 있으므로 사용하지 않는다. `PROCESSED_WITH_ERRORS`는 전체 검사가 끝난 완료 상태이며, 같은 원본을 즉시 자동 재시도하는 상태가 아니다.

## 4. 클래스/모듈 다이어그램

```mermaid
flowchart LR
    AF["Airflow DAG\n nara_bid_backfill_sync / nara_bid_incremental_sync"] -->|"POST /internal/v1/nara/source-payloads"| IC["NaraSourcePayloadController"]
    IC --> IS["NaraSourcePayloadIngestionService"]
    IS --> SR["BidNoticeSourcePayloadJooqRepository"]
    IS --> NP["NaraBidNoticePayloadNormalizer"]
    NP --> BR["BidNoticeJooqRepository"]
    SR --> DB[("PostgreSQL mate_app")]
    BR --> DB
```

### 패키지 위치

Spring 쪽 최종 목표 구조는 아래와 같다.

```text
mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/
  controller/
    NaraSourcePayloadController.kt
  dto/
    NaraSourcePayloadIngestRequest.kt
    NaraSourcePayloadIngestResponse.kt
  model/
    BidNotice.kt
    BidNoticeOriginalKey.kt
    Region.kt
    enums/NaraSourceOperation.kt
    enums/SourcePayloadStatus.kt
    enums/SourceCollectionMode.kt
  repository/
    BidNoticeSourcePayloadIngestionRepository.kt
    BidNoticeSourcePayloadJooqRepository.kt
    BidNoticeSourcePayloadInsertCommand.kt
    BidNoticeSourcePayloadInsertResult.kt
    BidNoticeJooqRepository.kt
    BidNoticeUpsertCommand.kt
    BidNoticeUpsertResult.kt
  service/
    NaraSourcePayloadIngestionService.kt
    NaraBidNoticePayloadParser.kt
    NaraBidNoticeMapper.kt
```

현재 코드에는 이미 `entity` 패키지가 있으므로, 전환 중에는 아래 순서를 따른다.

```text
1. 기존 entity 패키지의 JPA annotation 제거
2. 컴파일과 테스트 통과
3. 별도 정리 slice에서 model 패키지로 이동
```

Airflow 쪽은 별도 repo인 `mate-pipelines`에서 관리한다.

```text
mate-pipelines/
  dags/
    nara_bid_backfill_sync.py
    nara_bid_incremental_sync.py
  plugins/mate_pipelines/
    nara/
    backend/
  tests/
```

## 5. 데이터 스키마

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
    collection_mode VARCHAR(30) NOT NULL,
    request_key VARCHAR(200) NOT NULL,
    request_params JSONB NOT NULL,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    status VARCHAR(30) NOT NULL,
    item_count INTEGER NOT NULL DEFAULT 0,
    succeeded_item_count INTEGER,
    failed_item_count INTEGER,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bid_notice_source_payload_request_key UNIQUE (request_key)
);

CREATE TABLE bid_notice_source_payload_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    source_item_key VARCHAR(200),
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    raw_item_json JSONB NOT NULL,
    resolution_status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_source_payload_failure_payload
        FOREIGN KEY (source_payload_id) REFERENCES bid_notice_source_payloads(id)
);

CREATE INDEX idx_bn_source_payload_failures_payload
    ON bid_notice_source_payload_failures(source_payload_id);

CREATE INDEX idx_bn_source_payload_failures_resolution
    ON bid_notice_source_payload_failures(resolution_status);

CREATE INDEX idx_bn_source_payloads_operation
    ON bid_notice_source_payloads(operation);

CREATE INDEX idx_bn_source_payloads_status
    ON bid_notice_source_payloads(status);

CREATE INDEX idx_bn_source_payloads_fetched_at
    ON bid_notice_source_payloads(fetched_at);
```

이미 `bid_notice_source_payloads`가 생성된 환경에서는 신규 Flyway migration이 성공/실패 건수 컬럼과 실패 테이블을 추가한다. 기존 migration 파일은 수정하지 않는다.

건수 컬럼 규칙:

| 상태 | `succeeded_item_count` | `failed_item_count` |
|---|---:|---:|
| `RECEIVED` | `NULL` | `NULL` |
| `PROCESSED` | 반영 건수 | `0` |
| `PROCESSED_WITH_ERRORS` | 반영 건수 | 제외 건수 |
| `FAILED` | `NULL` | `NULL` |

완료 상태에서는 `item_count = succeeded_item_count + failed_item_count`를 보장한다. `NULL`은 아직 item별 처리가 끝나지 않았거나 시스템 오류로 결과가 확정되지 않았다는 뜻이다.

실패 테이블은 정상 공고마다 행을 만들지 않고 제외된 item에만 한 행을 만든다. 원본키가 누락될 수 있으므로 `source_item_key`는 nullable이며, 원본키를 만들 수 없을 때는 `source_payload_id + item_index`로 실패 항목을 식별한다.

### jOOQ 저장 모델

source payload는 JPA Entity를 만들지 않는다. 저장은 jOOQ repository가 직접 담당한다.

```text
NaraSourcePayloadIngestionService
-> BidNoticeSourcePayloadIngestionRepository
-> BidNoticeSourcePayloadJooqRepository
-> BID_NOTICE_SOURCE_PAYLOADS generated table
```

repository 외부로 jOOQ generated record를 넘기지 않는다. 서비스와 controller는 아래 application model만 본다.

```text
BidNoticeSourcePayloadInsertCommand
- source
- operation
- collectionMode
- requestKey
- requestParams
- payloadJson
- fetchedAt
- itemCount

BidNoticeSourcePayloadInsertResult
- id
- requestKey
- status
- duplicate
```

멱등성은 `request_key` unique 제약과 `ON CONFLICT DO NOTHING RETURNING`으로 처리한다.

```text
신규 requestKey
-> INSERT 성공
-> duplicate=false

기존 requestKey
-> INSERT는 conflict로 skip
-> 기존 row 조회
-> duplicate=true
```

상태 변경(`PROCESSED`, `PROCESSED_WITH_ERRORS`, `FAILED`)은 JPA business method가 아니라 jOOQ update repository가 담당한다.

### 정규화 트랜잭션 경계

한 source payload page의 정상 공고 upsert, 개별 실패 기록 저장, source payload 완료 상태/건수 갱신은 하나의 DB 트랜잭션으로 커밋한다.

```text
1. 트랜잭션 밖 또는 쓰기 전 단계에서 모든 item을 파싱/검증
2. 정상 item과 데이터 오류 item 분리
3. 트랜잭션 시작
4. 정상 item을 bid_notices에 batch upsert
5. 데이터 오류 item을 bid_notice_source_payload_failures에 저장
6. source payload 상태, 처리 시각, 성공/실패 건수 갱신
7. commit
```

3~6번 중 DB 또는 시스템 오류가 발생하면 모두 rollback한다. rollback된 작업은 별도 트랜잭션으로 source payload를 `FAILED` 처리하고 batch 오류 메시지를 기록한다. DB 자체가 사용할 수 없어 `FAILED` 갱신도 불가능하면 payload는 `RECEIVED`에 남을 수 있으며, Airflow/운영 복구 후 동일 `requestKey`를 기준으로 다시 처리한다.

공고 한 건마다 별도 트랜잭션을 열지 않는다. page 최대 100건은 하나의 정합성 단위로 처리하여 일부 upsert만 커밋되고 source payload 집계가 어긋나는 상태를 방지한다.

### 재처리 정책

- 네트워크, DB 연결, timeout 등 일시적 시스템 오류는 제한된 자동 재시도 대상이다.
- 필수키 누락, 형식 오류처럼 같은 입력에서 반복되는 데이터 오류는 자동 재시도하지 않는다.
- 파서 수정이나 원본 보정 후 운영자가 실패 item을 선택적으로 재처리한다.
- 재처리에 성공한 실패 기록은 삭제하지 않고 `resolution_status=RESOLVED`, `resolved_at`으로 이력을 보존한다.
- `PROCESSED_WITH_ERRORS`는 완료 상태이므로 Airflow가 page 전체를 무조건 재전송하지 않는다.

## 6. 내부 API 설계

### Endpoint

```http
POST /internal/v1/nara/source-payloads
```

이 API는 사용자용 API가 아니다. Airflow만 호출하는 내부 ingestion API다.

### 인증

1차 추천 방식:

```http
Authorization: Bearer <internal-token>
```

- `mate.internal-api.ingestion-token` 설정값과 비교한다.
- `/internal/**` 요청에만 적용한다.
- local/dev에서 token 설정이 비어 있으면 통과시킬 수 있다.
- 운영에서는 token을 필수로 둔다.
- token이 없거나 틀리면 `401 UNAUTHORIZED` 또는 `403 FORBIDDEN`을 반환한다.
- 운영에서는 AWS Secrets Manager 또는 Parameter Store로 옮긴다.

### Request

```json
{
  "source": "NARA",
  "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
  "collectionMode": "INCREMENTAL",
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "requestParams": {
    "inqryDiv": "1",
    "inqryBgnDt": "202606131000",
    "inqryEndDt": "202606131029",
    "pageNo": 1,
    "numOfRows": 100
  },
  "payloadJson": {
    "response": {
      "header": {
        "resultCode": "00",
        "resultMsg": "NORMAL SERVICE."
      },
      "body": {
        "items": []
      }
    }
  },
  "fetchedAt": "2026-06-13T10:30:00+09:00"
}
```

### Response

신규 저장:

```json
{
  "id": 1,
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "status": "RECEIVED",
  "duplicate": false
}
```

중복 요청:

```json
{
  "id": 1,
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "status": "RECEIVED",
  "duplicate": true
}
```

Controller 반환은 프로젝트 규칙대로 `CommonResponse<T>`로 감싸는 것을 기본으로 한다.

## 7. Spring 처리 흐름

```text
1. 내부 API 요청 수신
2. requestKey 중복 확인
3. 원본 JSONB 저장
4. duplicate 여부를 응답
```

1차 raw ingestion slice에서는 원본 저장까지만 수행한다. `bid_notices` 정규화/upsert는 다음 slice에서 처리한다.

다음 slice 처리 흐름:

```text
1. RECEIVED source payload 조회
2. payloadJson.response.body.items.item 추출
3. 모든 item을 검증해 정상 item과 데이터 오류 item으로 분리
4. 정상 item을 bidNtceNo + bidNtceOrd 기준 upsert command로 변환
5. 한 page 트랜잭션에서 정상 item upsert, 실패 item 기록, 성공/실패 건수 갱신
6. 전체 성공은 PROCESSED, 일부 데이터 오류는 PROCESSED_WITH_ERRORS
7. 시스템 오류는 page 쓰기 전체 rollback 후 FAILED
```

기존 `BidNoticeSyncService`의 private mapping 로직은 재사용하기 어렵다. 따라서 `NaraBidNoticePayloadParser`, `NaraBidNoticeMapper`, `BidNoticeJooqRepository`를 jOOQ 기준으로 분리한다.

## 8. Airflow DAG 설계

```text
nara_bid_backfill_sync / nara_bid_incremental_sync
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

## 9. 기존 Scheduler 처리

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

## 10. 예외/엣지 케이스

| 케이스 | 처리 |
| --- | --- |
| JPA annotation 제거 후 컴파일 오류 | 해당 도메인 slice 안에서 domain model/command/result 의존으로 정리 |
| JPA mapping test 제거로 검증 공백 발생 | repository integration test와 domain model test로 대체 |
| jOOQ generated type이 service/controller로 새는 경우 | repository 내부 mapper로 감추고 architecture test에 금지 규칙 추가 |
| `updated_at` 누락 | update repository에서 명시적으로 세팅 |
| soft delete 조건 누락 | 조회 repository마다 `deleted_at IS NULL` 조건을 명시하고 테스트 |
| 같은 `requestKey` 재전송 | idempotent하게 기존 처리 결과 반환 또는 skip |
| payload envelope 자체의 JSON 형식 오류 | page 처리를 `FAILED`로 종료하고 전용 batch 오류 기록 |
| 나라장터 응답 resultCode 오류 | payload는 저장하되 처리 status는 `FAILED` |
| item에 `bidNtceNo` 없음 | 해당 item 실패 기록 저장, 다른 정상 item은 반영 |
| item에 `bidNtceOrd` 없음 | 해당 item 실패 기록 저장, 다른 정상 item은 반영 |
| 일부 item 날짜/금액 형식 오류 | 해당 item 실패 기록 저장, 상태 `PROCESSED_WITH_ERRORS` |
| batch upsert 중 SQL 오류 | page 단위 전체 rollback 후 별도 트랜잭션으로 `FAILED` |
| 같은 `(bidNtceNo, bidNtceOrd)` 존재 | `BidNoticeJooqRepository.upsert()`에서 update |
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

## 11. 테스트 계획

### Domain model/value object test

- JPA annotation 없이 `BidNotice`, `Company`, `Member`의 핵심 생성/상태 판단이 동작한다.
- `Money`, `Email`, `BusinessNumber`, `PhoneNumber`는 DB annotation 없이 자체 검증을 수행한다.
- `BidNoticeOriginalKey`는 `bidNtceNo + bidNtceOrd`를 안정적으로 표현한다.

### Repository integration test

- jOOQ repository가 insert/update/upsert를 수행한다.
- `payload_json` JSONB 저장이 동작한다.
- `request_key` unique constraint가 동작한다.
- 실패 item의 index, 오류 코드, 원본 JSONB가 실패 테이블에 저장된다.
- 완료 상태의 성공/실패 건수가 실제 upsert/실패 기록과 일치한다.
- `(bid_ntce_no, bid_ntce_ord)` unique 기준 upsert가 동작한다.
- soft delete 조회 조건이 적용된다.
- DB metadata 기준 주요 제약조건이 유지된다.

### Service test

- service가 JPA repository 없이 command/result 기반 repository에 의존한다.
- 정상 payload를 받으면 source payload 저장 command가 생성된다.
- 공고 payload parser 결과가 bid notice upsert command로 변환된다.
- 같은 `requestKey`가 다시 들어오면 중복 처리된다.
- `bidNtceNo` 또는 `bidNtceOrd`가 없는 item만 제외되고 정상 item은 반영된다.
- 일부 item 오류는 `PROCESSED_WITH_ERRORS`, 전체 성공은 `PROCESSED`가 된다.
- DB/SQL 오류가 발생하면 해당 page의 upsert, 실패 기록, 완료 집계가 모두 rollback된다.
- 데이터 품질 오류는 자동 재시도 대상으로 반환하지 않는다.

### Controller test

- 내부 token이 없거나 틀리면 실패한다.
- 내부 token이 맞으면 ingestion service를 호출한다.
- 응답은 `CommonResponse`로 감싸진다.
- 신규 저장은 `201 Created`, 중복 요청은 `200 OK`를 반환한다.

### Architecture test

- production/test 코드에서 `jakarta.persistence`, `JpaRepository`, `EntityManager` 사용을 금지한다.
- controller/service가 jOOQ generated type에 직접 의존하지 않는지 검증한다.
- repository 외부로 generated record가 반환되지 않는지 검증한다.

### Airflow test

- DAG import가 성공한다.
- 나라장터 응답 mock을 Spring API payload로 변환한다.
- Spring API의 시스템 실패 응답은 task 실패가 되어 Airflow retry 대상이 된다.
- backend 내부 처리 결과가 `PROCESSED_WITH_ERRORS`인 경우 page 전체를 자동 재시도하지 않는다.

### 통합 검증

- 로컬 PostgreSQL volume을 띄운다.
- Spring Boot를 local profile로 실행한다.
- Airflow DAG를 수동 실행한다.
- `bid_notice_source_payloads`와 `bid_notices`에 데이터가 들어왔는지 확인한다.
- `rg "jakarta.persistence|JpaRepository|EntityManager" src/main src/test` 결과가 0인지 확인한다.
- `./gradlew test`를 실행한다.

## 12. 구현 순서

### Slice 1. 설계/워크플로우 문서 정합성 정리

목표:

```text
워크플로우 하네스 규칙과 기술 설계 문서를 분리한다.
구현 agent가 다음 slice를 헷갈리지 않도록 implement task 문서를 최신 설계와 맞춘다.
```

수정 대상:

```text
AGENTS.md
implementation_plan.md
tasks/implement.md
```

구체 작업:

```text
AGENTS.md
- jOOQ-only 같은 기술 선택 문구를 제거한다.
- 하네스/워크플로우 실행 규칙, 승인 게이트, 문서 분리 정책만 남긴다.
- 이유: AGENTS.md는 모든 workflow agent가 따르는 운영 계약이고, 특정 기술 선택의 진실 공급원이 아니다.

implementation_plan.md
- jOOQ-only 전환 방향의 진실 공급원으로 유지한다.
- JPA 제거 순서, 도메인 모델 전략, repository command/result/read model 경계를 명시한다.
- Airflow ingestion API는 JPA 제거 기반공사 이후 재개한다는 우선순위를 분명히 둔다.

tasks/implement.md
- "다음 immediate slice"를 internal API controller가 아니라 jOOQ-only migration 기반공사로 정렬한다.
- 기존 B4/B5/B6 internal API 작업은 삭제하지 않고 Deferred 섹션으로 내린다.
- 구현 agent가 바로 실행할 수 있도록 JPA 제거 slice를 논리적 순서로 기록한다.
```

완료 기준:

```text
- AGENTS.md에 특정 persistence 기술 선택 문구가 없다.
- implementation_plan.md가 jOOQ-only 설계의 기준 문서다.
- tasks/implement.md의 다음 구현 순서가 이 문서의 Slice 1~9와 일치한다.
- 기존 source payload J1~J4 완료 기록은 보존된다.
```

검증:

```bash
rg "jOOQ-only|JpaRepository|EntityManager|Hibernate" AGENTS.md
rg "Slice 1. 설계/워크플로우 문서 정합성 정리" implementation_plan.md tasks/implement.md
```

주의:

```text
이 slice는 production 코드 구현이 아니다.
설계 문서와 workflow task 문서의 기준점을 맞추는 작업이다.
Gradle 검증은 필요하지 않다.
```

### Slice 2. bid domain model에서 JPA annotation 제거

목표:

```text
bid 도메인의 핵심 모델을 JPA 매핑 객체가 아니라 plain Kotlin domain model로 바꾼다.
이 단계에서는 DB 저장 로직을 완성하지 않는다.
컴파일 가능한 도메인 모델과 테스트 기준을 먼저 만든다.
```

수정 대상 후보:

```text
domain/bid/entity/BidNotice.kt
domain/bid/entity/Region.kt
domain/bid/entity/BidNoticeIndustry.kt
domain/bid/entity/BidNoticeParticipationRegion.kt
domain/bid/entity/BidNoticeAttachment.kt
domain/bid/vo/Money.kt
domain/bid/vo/MoneyConverter.kt
src/test/java/.../domain/bid/entity/*
```

구체 작업:

```text
BidNotice
- @Entity, @Table, @Id, @GeneratedValue, @Column, @Enumerated, @ManyToOne, @SQLRestriction 제거.
- 입찰공고라는 도메인 의미를 표현하는 plain Kotlin class 또는 data class로 유지.
- id, createdAt, updatedAt, deletedAt 같은 DB row 메타데이터는 domain model 필수 필드로 두지 않는다.
- 상태 변경 규칙이 있으면 method로 유지한다.

Region
- JPA annotation 제거.
- 지역 코드/이름을 표현하는 domain model 또는 read model로 단순화한다.

BidNoticeIndustry / BidNoticeParticipationRegion / BidNoticeAttachment
- 조인/첨부 row 성격이 강하므로 domain model로 과하게 만들지 않는다.
- 이 slice에서는 JPA annotation을 제거하고, 필요 시 repository command/read model 후보로 남긴다.

MoneyConverter
- JPA AttributeConverter이므로 제거 대상이다.
- Money 자체는 value object로 유지한다.
- DB Long <-> Money 변환은 이후 jOOQ mapper에서 담당한다.
```

완료 기준:

```text
- bid model 후보 파일에서 jakarta.persistence import가 제거된다.
- bid domain model test가 JPA 없이 통과한다.
- service/repository 저장 경로는 아직 JPA를 사용할 수 있으나, 그 의존은 다음 slice에서 제거한다.
```

검증:

```bash
cd mate-api
./gradlew compileKotlin compileTestKotlin
./gradlew test --tests '*BidNotice*Test' --tests '*Money*Test'
rg "jakarta.persistence|org.hibernate.annotations|AttributeConverter" src/main/java/kr/co/mate/mate_api/domain/bid
```

### Slice 3. bid repository jOOQ 전환

목표:

```text
bid_notices 저장/조회 경로를 Spring Data JPA에서 jOOQ repository로 교체한다.
```

수정 대상 후보:

```text
domain/bid/repository/BidNoticeRepository.kt
domain/bid/repository/BidNoticeBulkRepository.kt
domain/bid/repository/BidNoticeBulkRepositoryImpl.kt
domain/bid/repository/BidNoticeJooqRepository.kt
domain/bid/repository/BidNoticeUpsertCommand.kt
domain/bid/repository/BidNoticeUpsertResult.kt
domain/bid/repository/BidNoticeExistingKey.kt
src/test/java/.../domain/bid/repository/*
```

repository 계약:

```kotlin
data class BidNoticeUpsertCommand(
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val noticeName: String,
    val bidType: BidType,
    val status: BidNoticeStatus,
    val bidBeginAt: OffsetDateTime?,
    val bidEndAt: OffsetDateTime?,
    val openAt: OffsetDateTime?,
    val orderAgencyName: String?,
    val demandAgencyName: String?,
    val orderingRegionName: String?,
    val budgetAmount: Money?,
    val estimatedPrice: Money?,
    val basePrice: Money?,
    val noticeUrl: String?,
)

data class BidNoticeUpsertResult(
    val id: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val created: Boolean,
)
```

구체 작업:

```text
- BidNoticeRepository : JpaRepository 제거.
- BidNoticeBulkRepositoryImpl의 JdbcTemplate 기반 bulk insert가 남아 있다면 jOOQ batch/upsert로 통합한다.
- jOOQ generated record는 repository 밖으로 반환하지 않는다.
- unique 기준은 bid_ntce_no + bid_ntce_ord로 고정한다.
- update 시 updated_at을 명시적으로 세팅한다.
- active 조회에는 deleted_at IS NULL 조건을 명시한다.
```

완료 기준:

```text
- bid_notices 신규 insert가 된다.
- 같은 bidNtceNo + bidNtceOrd는 update된다.
- 같은 bidNtceNo라도 bidNtceOrd가 다르면 별도 row로 insert된다.
- repository integration test가 PostgreSQL/Testcontainers 기준으로 통과한다.
```

검증:

```bash
cd mate-api
./gradlew test --tests '*BidNoticeJooqRepositoryTest'
./gradlew compileKotlin compileTestKotlin
rg "JpaRepository|EntityManager" src/main/java/kr/co/mate/mate_api/domain/bid
```

### Slice 4. BidNoticeSyncService JPA 의존 제거

목표:

```text
기존 Spring Scheduler 기반 수집 서비스가 JPA entity/repository 없이 jOOQ 저장 경로를 사용하게 한다.
```

수정 대상 후보:

```text
domain/bid/service/BidNoticeSyncService.kt
domain/bid/service/NaraBidNoticeMapper.kt
domain/bid/repository/BidNoticeJooqRepository.kt
src/test/java/.../domain/bid/service/BidNoticeSyncServiceTest.kt
```

구체 작업:

```text
- BidNoticeSyncService에서 BidNoticeRepository 의존 제거.
- 나라장터 DTO -> BidNoticeUpsertCommand 변환을 별도 mapper로 분리.
- 외부 나라장터 API 호출은 트랜잭션 밖에서 수행한다.
- DB upsert만 짧은 트랜잭션 안에서 수행한다.
- 기존 scheduler는 fallback으로 남기되 저장 경로는 jOOQ로 고정한다.
```

완료 기준:

```text
- BidNoticeSyncService production 코드에 JpaRepository/JPA entity 저장 의존이 없다.
- 신규/기존 공고 저장 시나리오가 service test로 검증된다.
- 외부 API 호출과 DB transaction 경계가 섞이지 않는다.
```

검증:

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSyncServiceTest'
./gradlew test --tests '*BidNoticeJooqRepositoryTest'
```

### Slice 5. company/member/auth JPA 제거

목표:

```text
bid 전환 후 남은 company/member/auth/common value object의 JPA annotation을 제거한다.
```

수정 대상 후보:

```text
domain/company/entity/Company.kt
domain/company/entity/Industry.kt
domain/company/entity/CompanyIndustry.kt
domain/member/entity/Member.kt
domain/auth/entity/Role.kt
domain/auth/entity/MemberRole.kt
domain/common/vo/Address.kt
domain/common/vo/Email.kt
domain/common/vo/PhoneNumber.kt
domain/common/vo/BusinessNumber.kt
src/test/java/.../domain/company/*
src/test/java/.../domain/member/*
src/test/java/.../domain/auth/*
```

구체 작업:

```text
- Company, Member는 plain Kotlin domain model로 유지한다.
- Role, MemberRole은 권한 정책이 단순하면 result/read model 중심으로 전환한다.
- Industry, CompanyIndustry는 master data/read model 성격을 우선한다.
- Address, Email, PhoneNumber, BusinessNumber는 JPA annotation 없는 value object로 유지한다.
- 기존 JPA mapping test는 repository integration test 또는 domain model test로 대체한다.
```

완료 기준:

```text
- company/member/auth/common production 코드에서 jakarta.persistence import가 없다.
- value object 자체 검증 테스트가 유지된다.
- 더 이상 EntityManager 기반 mapping test가 필요하지 않다.
```

검증:

```bash
cd mate-api
./gradlew compileKotlin compileTestKotlin
./gradlew test --tests '*Company*Test' --tests '*Member*Test' --tests '*Role*Test'
rg "jakarta.persistence|EntityManager|JpaRepository" src/main/java/kr/co/mate/mate_api/domain/company src/main/java/kr/co/mate/mate_api/domain/member src/main/java/kr/co/mate/mate_api/domain/auth src/main/java/kr/co/mate/mate_api/domain/common
```

### Slice 6. global JPA 의존성 제거

목표:

```text
모든 도메인에서 JPA 의존이 제거된 뒤 global/build/test 수준의 JPA 흔적을 제거한다.
```

수정 대상 후보:

```text
global/common/BaseEntity.kt
global/config/JpaConfig.kt
global/config/Jackson3JsonFormatMapper.kt
build.gradle.kts
architecture/ArchitectureTest.kt
JPA mapping tests
```

구체 작업:

```text
- BaseEntity 제거.
- JpaConfig 제거.
- Hibernate JSON mapper가 더 이상 필요 없으면 제거.
- kotlin("plugin.jpa") 제거.
- allOpen jakarta.persistence 설정 제거.
- spring-boot-starter-data-jpa 제거.
- spring-boot-starter-data-jpa-test 제거.
- architecture test를 jOOQ-only 기준으로 변경한다.
```

architecture test 추가 기준:

```text
- controller/service/dto는 kr.co.mate.mate_api.generated.jooq.. 에 의존하지 않는다.
- repository 밖으로 jOOQ Record 타입을 반환하지 않는다.
- production/test 코드에서 jakarta.persistence, JpaRepository, EntityManager 사용을 금지한다.
```

완료 기준:

```text
- rg "jakarta.persistence|JpaRepository|EntityManager|spring-boot-starter-data-jpa|plugin.jpa" 결과가 0이다.
- ./gradlew clean build -x test 통과.
- ./gradlew test 통과.
```

### Slice 7. Airflow ingestion API 완성

목표:

```text
JPA 제거 기반공사 이후 Airflow가 호출할 backend internal API를 완성한다.
```

API 계약:

```http
POST /internal/v1/nara/source-payloads
Authorization: Bearer <internal-token>
```

응답:

```text
신규 저장: 201 Created, CommonResponse<NaraSourcePayloadIngestResponse>, duplicate=false
중복 요청: 200 OK, CommonResponse<NaraSourcePayloadIngestResponse>, duplicate=true
인증 실패: 401 또는 403, CommonResponse fail
잘못된 요청: 400, CommonResponse fail
```

수정 대상 후보:

```text
domain/bid/controller/NaraSourcePayloadController.kt
global/config/SecurityConfig.kt 또는 internal API interceptor/filter
application.yml
src/test/java/.../domain/bid/controller/*
```

완료 기준:

```text
- local/dev에서 token 미설정이면 E2E가 가능하다.
- token 설정 시 올바른 Bearer token만 통과한다.
- controller는 service만 호출한다.
- 모든 응답은 CommonResponse<T>로 감싼다.
```

### Slice 8. source payload 정규화와 bid_notices upsert

목표:

```text
저장된 나라장터 원본 JSON을 파싱해 bid_notices에 upsert하고 source payload 처리 상태를 갱신한다.
```

수정 대상 후보:

```text
domain/bid/service/NaraBidNoticePayloadParser.kt
domain/bid/service/NaraBidNoticeMapper.kt
domain/bid/service/NaraSourcePayloadProcessingService.kt
domain/bid/repository/BidNoticeSourcePayloadProcessingRepository.kt
domain/bid/repository/BidNoticeJooqRepository.kt
```

구체 작업:

```text
- payloadJson.response.body.items.item 배열/단건/없음 처리.
- bidNtceNo + bidNtceOrd가 없는 item은 데이터 품질 오류로 분류.
- parser는 repository/jOOQ generated type에 의존하지 않는다.
- mapper는 parser output을 BidNoticeUpsertCommand로 변환한다.
- 모든 item 성공 시 source payload status=PROCESSED.
- 일부 item 데이터 오류 시 정상 item upsert와 실패 item 기록을 함께 커밋하고 status=PROCESSED_WITH_ERRORS.
- DB/SQL/코드 오류 시 page 단위 쓰기를 rollback하고 별도 트랜잭션으로 status=FAILED.
- source payload에 succeeded_item_count, failed_item_count, processed_at을 함께 갱신.
```

완료 기준:

```text
- 배열 item 여러 건 upsert.
- 단건 item 한 건 upsert.
- item 없음은 source payload 처리 성공 또는 no-op 정책에 맞게 처리.
- 필수 원본키 누락 item은 실패 테이블에 저장되고 다른 정상 item은 반영된다.
- 완료 상태에서 item_count = succeeded_item_count + failed_item_count가 성립한다.
- 시스템 오류에서는 bid_notices, 실패 기록, 완료 상태/건수가 모두 rollback된다.
- source payload 상태 변경이 jOOQ update로 검증된다.
```

### Slice 9. 기존 Spring Scheduler feature flag

목표:

```text
Airflow 수집 경로와 기존 Spring Scheduler가 동시에 실행되지 않게 한다.
```

구체 작업:

```text
- mate.bid-sync.scheduler-enabled 설정 추가.
- 기본 local/dev 값은 false.
- scheduler는 ConditionalOnProperty 또는 내부 enabled guard로 제어.
- fallback 운영 시에만 true로 켤 수 있게 문서화한다.
```

완료 기준:

```text
- enabled=false이면 scheduler가 실행되지 않는다.
- enabled=true이면 기존 fallback scheduler가 실행된다.
- 설정명만 봐도 중복 수집 방지 의도가 드러난다.
```

## 13. 확인 필요

현재 추천은 다음과 같다.

```text
JPA 제거를 Airflow E2E보다 먼저 진행한다.
첫 전환 대상은 bid 도메인이다.
도메인 모델은 유지하되 JPA Entity는 제거한다.
DB 입출력은 command/query/result/read model과 jOOQ repository로 분리한다.
source payload, 조인 테이블, 추천 색인은 도메인 모델 없이 시작할 수 있다.
원본 JSON은 PostgreSQL JSONB에 저장한다.
첨부파일은 1차에서 다운로드하지 않는다.
Airflow와 Spring은 내부 API로 연결한다.
로컬/운영 모두 PostgreSQL DB를 mate_app, mate_airflow로 논리 분리한다.
```

이 설계가 승인되면 implement workflow에서 Slice 1부터 진행한다.
