# Backend 테스트 작업표

status: active

이 문서는 `mate-backend` test workflow가 관리한다. 구현 작업표는 `tasks/implement.md`에 둔다.

## 사용 원칙

- 테스트 workflow는 먼저 테스트 매트릭스를 제안하고 사용자 승인을 받는다.
- 승인된 테스트 slice만 이 문서에 기록한다.
- 구현 workflow의 test handoff는 이 문서로 이어진다.
- 테스트 코드는 논리적 slice 단위로 작성하고, 각 slice 완료 후 관련 Gradle 테스트를 실행한다.
- 신규 구현 범위는 `tasks/implement.md`의 `Test handoff`를 출발점으로 삼는다.

## Source

- 기존 루트 `task.md`의 테스트 slice를 `tasks/test.md`로 분리했다.
- 구현 slice 설명과 acceptance criteria는 `tasks/implement.md`에 남긴다.
- 이 문서는 테스트 계획, 테스트 slice, 검증 명령, 완료 상태만 관리한다.

---

## Completed. Source payload model and baseline verification

### [x] T1. BidNoticeSourcePayload Entity 단위 테스트

#### Scope

- 기능/도메인: 나라장터 원본 JSON source payload 엔티티 상태 모델
- 레이어: Entity
- 테스트 타입: 단위 테스트
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayloadTest.kt`

#### Scenarios

- Entity 생성 시 source, operation, requestKey, requestParams, payloadJson, fetchedAt, itemCount가 보존된다.
- 초기 상태는 `RECEIVED`이고 `processedAt`, `errorMessage`는 비어 있다.
- `markProcessed(clock)` 호출 후 `status=PROCESSED`, `processedAt` 설정, `errorMessage=null`이 된다.
- `markFailed(message)` 호출 후 `status=FAILED`, `errorMessage`가 보존된다.
- 긴 실패 메시지는 1000자로 제한된다.
- 음수 `itemCount`는 `MateException`으로 실패한다.
- `NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK`와 `SourcePayloadStatus` 계약값이 존재한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSourcePayloadTest'
```

### [x] T2. BidNoticeSourcePayload Repository/JPA 통합 테스트

#### Scope

- 기능/도메인: 나라장터 원본 JSON source payload PostgreSQL JSONB 저장 모델
- 레이어: Repository/JPA/DB migration
- 테스트 타입: 통합 테스트
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepositoryTest.kt`

#### Scenarios

- `JsonNode` 기반 `request_params`, `payload_json`이 PostgreSQL JSONB로 저장/조회된다.
- `findByRequestKey`는 존재하는 key를 조회하고 없는 key는 `null`을 반환한다.
- `existsByRequestKey`는 존재/부재를 true/false로 반환한다.
- 동일 `requestKey`를 두 번 저장하면 unique constraint 위반이 발생한다.
- `request_params`, `payload_json` 컬럼이 PostgreSQL `jsonb` 타입으로 생성된다.
- `request_key` unique constraint와 `operation`, `status`, `fetched_at` index가 존재한다.
- soft delete row는 일반 조회에서 제외된다.
- 저장된 row의 auditing 필드가 설정된다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSourcePayloadRepositoryTest'
```

### [x] T3. Source payload baseline final regression

#### Scope

- 테스트 타입: 전체 회귀 테스트
- 목적: source payload 테스트가 기존 bid 도메인, Flyway, architecture 테스트와 충돌하지 않는지 확인한다.

#### Validation

```bash
cd mate-api
./gradlew test
```

---

## Completed. Member boolean column mapping

### [x] T4. Member Entity 단위 테스트 보강

#### Scope

- 기능/도메인: 회원 이메일 인증/2FA boolean 상태 생성 모델
- 레이어: Entity
- 테스트 타입: 단위 테스트
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberTest.kt`

#### Scenarios

- `isEmailVerified = true`로 생성하면 `member.isEmailVerified`가 true이다.
- `isTwoFactorEnabled = true`로 생성하면 `member.isTwoFactorEnabled`가 true이다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*MemberTest'
```

### [x] T5. Member JPA 매핑 통합 테스트

#### Scope

- 기능/도메인: 회원 boolean 필드와 `members` 테이블 컬럼 매핑
- 레이어: Entity/JPA/DB migration
- 테스트 타입: 통합 테스트
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberJpaMappingTest.kt`

#### Scenarios

- true 값으로 저장한 Member의 `email_verified`, `two_factor_enabled` 컬럼이 true로 저장된다.
- 기본값으로 저장한 Member의 `email_verified`, `two_factor_enabled` 컬럼이 false로 저장된다.
- `email_verified`, `two_factor_enabled` 컬럼이 존재하고 NOT NULL이다.
- 잘못된 boolean 파생 컬럼명인 `is_email_verified`, `is_two_factor_enabled`는 존재하지 않는다.
- Member 저장 시 `company_id` FK가 정상 설정된다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*MemberJpaMappingTest'
```

### [x] T6. Member mapping final regression

#### Validation

```bash
cd mate-api
./gradlew test
```

---

## Completed. Gap closure

### [x] T7. Local DB configuration 정적 테스트

#### Scope

- 기능/도메인: 로컬 PostgreSQL 논리 DB 분리 설정
- 레이어: Configuration
- 테스트 타입: 단위/정적 검증
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/global/config/LocalDatabaseConfigurationTest.kt`

#### Scenarios

- local profile datasource URL이 `mate_app` DB를 바라본다.
- local profile에서 Flyway가 켜져 있고 JPA DDL 모드가 `validate`이다.
- `docker-compose.yml`의 기본 Postgres DB가 `mate_app`이다.
- init SQL이 `mate_airflow` DB를 생성한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*LocalDatabaseConfigurationTest'
```

### [x] T8. BidNoticeSourcePayload Entity 경계값/상태 전이 보강

#### Scope

- 기능/도메인: 나라장터 원본 JSON source payload 엔티티 경계값/상태 전이
- 레이어: Entity
- 테스트 타입: 단위 테스트
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayloadTest.kt`

#### Scenarios

- `itemCount = 0`을 명시해도 0으로 보존된다.
- `markProcessed(clock)`를 다시 호출하면 최신 Clock 기준으로 `processedAt`이 갱신된다.
- `markFailed("")`는 빈 오류 메시지를 그대로 저장한다.
- 성공 처리된 payload에 `markFailed(message)`를 호출하면 `FAILED`와 메시지가 반영된다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSourcePayloadTest'
```

### [x] T9. BidNoticeSourcePayload Repository/JPA 저장 상태/DDL 제약 보강

#### Scope

- 기능/도메인: 나라장터 원본 JSON source payload 저장 상태/DDL 제약
- 레이어: Repository/JPA/DB
- 테스트 타입: 통합 테스트
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepositoryTest.kt`

#### Scenarios

- `markProcessed(clock)` 후 저장/재조회하면 `PROCESSED`, `processedAt`, `errorMessage = null`이 유지된다.
- `markFailed(longMessage)` 후 저장/재조회하면 `FAILED`와 1000자 메시지가 유지된다.
- soft-delete된 row는 `findByRequestKey`, `existsByRequestKey`에서도 제외된다.
- 주요 컬럼의 NOT NULL과 문자열 길이 제약이 migration에 존재한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSourcePayloadRepositoryTest'
```

### [x] T10. Member Entity/JPA 보강

#### Scope

- 기능/도메인: 회원 생성 상태값과 boolean DB hydrate/default 매핑
- 레이어: Entity/JPA/DB
- 테스트 타입: 단위 + 통합 테스트
- 테스트 파일:
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberTest.kt`
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberJpaMappingTest.kt`

#### Scenarios

- `status` 명시값이 보존된다.
- `isEmailVerified`, `isTwoFactorEnabled`를 동시에 true로 생성하면 모두 true이다.
- 저장 후 persistence context를 비우고 JPA로 재조회해도 boolean true/false가 hydrate된다.
- `email_verified`, `two_factor_enabled` 컬럼 default가 false이다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*MemberTest'
./gradlew test --tests '*MemberJpaMappingTest'
```

---

## Completed. Coverage gap closure

### [x] T11. Money VO 단위 테스트 보강

#### Scope

- 기능/도메인: 금액 값 객체와 Kotlin 확장 프로퍼티
- 레이어: VO
- 테스트 타입: 단위 테스트
- 테스트 파일:
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/vo/MoneyTest.kt`
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/vo/MoneyConverterTest.kt`

#### Scenarios

- `Int.wons` 확장 프로퍼티로 Money를 생성한다.
- `toString()`은 amount 문자열을 반환한다.
- 자기 자신과 equals 비교 시 true이다.
- null 또는 다른 타입과 equals 비교 시 false이다.
- BigDecimal scale이 달라도 같은 금액이면 equals/hashCode가 동일하다.
- 원 단위 정수 금액만 허용한다.
- 소수점 둘째 자리까지 반올림 없이 표현할 수 없는 금액은 `MateException(INVALID_INPUT_VALUE)`를 던진다.
- 원 단위가 아닌 소수 금액은 `MateException(INVALID_INPUT_VALUE)`를 던진다.
- scale만 다른 같은 금액은 MoneyConverter round-trip 후에도 동일한 Money로 복원된다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*MoneyTest'
./gradlew test --tests '*MoneyConverterTest'
```

### [x] T12. Bid relation Entity 단위 테스트 신규

#### Scope

- 기능/도메인: 입찰공고 지역/첨부/업종/참여지역 연관 엔티티
- 레이어: Entity
- 테스트 타입: 단위 테스트
- 테스트 파일:
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/RegionTest.kt`
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeAttachmentTest.kt`
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeIndustryTest.kt`
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeParticipationRegionTest.kt`

#### Scenarios

- Region root 생성 시 code/name/depth/parent/id가 올바르다.
- Region child 생성 시 parent가 보존된다.
- BidNoticeAttachment 생성 시 bidNotice/fileName/fileUrl/id가 올바르다.
- BidNoticeIndustry 생성 시 bidNotice/industry/isMain 기본 false와 명시 true가 올바르다.
- BidNoticeParticipationRegion 생성 시 bidNotice/region/id가 올바르다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*RegionTest' --tests '*BidNoticeAttachmentTest' --tests '*BidNoticeIndustryTest' --tests '*BidNoticeParticipationRegionTest'
```

### [x] T13. Bid relation JPA 통합 테스트 신규

#### Scope

- 기능/도메인: 입찰공고 지역/첨부/업종/참여지역 DB 매핑
- 레이어: JPA/DB
- 테스트 타입: 통합 테스트
- 테스트 파일: `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeRelationJpaMappingTest.kt`

#### Scenarios

- Region parent-child 저장/재조회 시 self parent FK가 유지된다.
- Region code unique 제약이 동작한다.
- softDelete된 Region은 일반 JPA 조회에서 제외된다.
- Attachment/Industry/ParticipationRegion 저장 후 raw SQL FK/컬럼 값이 맞다.
- relation 테이블 주요 컬럼 NOT NULL/length 제약이 존재한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeRelationJpaMappingTest'
```

### [x] T14. Company Entity/JPA 테스트 보강

#### Scope

- 기능/도메인: 회사 엔티티 생성/업력/DB 매핑
- 레이어: Entity/JPA/DB
- 테스트 타입: 단위 + 통합 테스트
- 테스트 파일:
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/company/entity/CompanyTest.kt`
  - `mate-api/src/test/java/kr/co/mate/mate_api/domain/company/entity/CompanyJpaMappingTest.kt`

#### Scenarios

- optional 필드를 생략하면 null이다.
- 미래 설립연도는 음수 업력이 되지 않도록 0년으로 보정한다.
- 저장 후 재조회하면 enum, embedded address, optional 값들이 hydrate된다.
- 주요 컬럼 NOT NULL/length/default nullable 계약이 migration에 존재한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*CompanyTest'
./gradlew test --tests '*CompanyJpaMappingTest'
```

### [x] T15. JaCoCo Kotlin/JPA generated coverage exclude 조정

#### Scope

- 기능/도메인: coverage verification 설정
- 레이어: Build configuration
- 테스트 타입: 설정 검증
- 수정 파일: `mate-api/build.gradle.kts`

#### Scenarios

- `jacocoTestReport` exclude에 `**/MateApiApplicationKt.class`가 포함된다.
- `jacocoTestCoverageVerification` exclude에 `*.MateApiApplicationKt`가 포함된다.
- `jacocoTestReport`에는 `Company`, `Member` entity class가 남아 도메인 로직 커버리지를 확인할 수 있다.
- `jacocoTestCoverageVerification` exclude에는 현재 도메인 로직이 없는 `Member`만 유지하고, `Company`는 제외하지 않는다.

#### Validation

```bash
cd mate-api
./gradlew test jacocoTestCoverageVerification
```

---

## Completed. B2 internal ingestion DTO

### [x] B2-T1. DTO 및 Hibernate JSON mapper 단위 테스트

#### Goal

Spring context와 DB 없이 B2 DTO의 필드 계약과 `Jackson3JsonFormatMapper`의 양방향 변환 및 실패 동작을 검증한다.

#### Expected test files

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestDtoTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/Jackson3JsonFormatMapperTest.kt`

#### Scenarios

- Request DTO 직접 생성 시 enum, 중첩 JSON, timezone offset 포함 `fetchedAt`이 보존된다.
- Response DTO 직접 생성 시 신규 요청의 `duplicate=false`와 중복 요청의 `duplicate=true`가 각각 보존된다.
- Hibernate JSON mapper가 중첩 `JsonNode`를 JSON 문자열로 직렬화한다.
- Hibernate JSON mapper가 JSON 문자열의 객체와 배열을 `JsonNode`로 복원한다.
- 잘못된 JSON 문자열은 parsing 예외로 실패한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.dto.NaraSourcePayloadIngestDtoTest' \
  --tests 'kr.co.mate.mate_api.global.config.Jackson3JsonFormatMapperTest'
```

### [x] B2-T2. Spring Jackson 요청/응답 계약 통합 테스트

#### Goal

Spring Boot가 실제 구성한 Jackson 3 `JsonMapper`로 Airflow 요청을 역직렬화하고 backend 응답을 직렬화하는 계약을 검증한다.

#### Expected test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestJsonTest.kt`

#### Scenarios

- 완전한 `INCREMENTAL` 요청 JSON이 모든 필드를 가진 Request DTO로 변환된다.
- `BACKFILL` 요청 JSON이 `SourceCollectionMode.BACKFILL`로 변환된다.
- `requestParams`, `payloadJson`의 중첩 객체와 배열 구조가 보존된다.
- 잘못된 `operation`, 잘못된 `collectionMode`, 소문자 enum 계약값은 각각 역직렬화에 실패한다.
- 필수 필드 7종을 하나씩 누락하면 각각 역직렬화에 실패한다.
- 일반 필수 필드 5종에 `null`을 하나씩 전달하면 각각 역직렬화에 실패한다.
- `requestParams`, `payloadJson`의 JSON `null`은 Jackson `NullNode`로 변환됨을 확인하고 B4 validation 대상으로 남긴다.
- `+09:00`과 UTC `Z`를 포함한 `fetchedAt`은 offset을 보존한다.
- offset 없는 시각과 존재하지 않는 날짜는 각각 역직렬화에 실패한다.
- Response DTO는 `id`, `requestKey`, enum 이름 `status`, boolean `duplicate`를 JSON으로 출력한다.
- 신규 및 중복 응답은 `duplicate=false/true`로 구분된다.

#### Deferred

- 실제 HTTP 400 응답은 production controller가 추가되는 B4에서 `MockMvc`로 검증한다.
- 빈 `source`, 빈 `requestKey` 정책은 validation annotation과 함께 B4에서 결정한다.
- `requestParams`, `payloadJson`의 `NullNode` 차단도 B4 request validation에서 결정한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.dto.NaraSourcePayloadIngestJsonTest'
```

### [x] B2-T3. Jackson 3 JSONB 및 전체 회귀 검증

#### Existing tests reused

- `BidNoticeSourcePayloadRepositoryTest`: PostgreSQL JSONB 저장/조회, enum 문자열, DB 제약
- `CommonResponseTest`: Jackson 3 기반 공통 응답 JSON

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest' \
  --tests 'kr.co.mate.mate_api.global.common.CommonResponseTest'
./gradlew ktlintCheck
./gradlew test
```

---

## Superseded. B3 NaraSourcePayloadIngestionService JPA-era tests

> 2026-06-21 update: Slice J2/J3 changed source payload persistence from JPA Entity/Repository to jOOQ `ON CONFLICT DO NOTHING`.
> The historical B3 items below document the previous service test workflow, but current validation authority is the J2/J3 jOOQ section that follows.

### [x] B3-T1. 정상 멱등 처리와 payload 변환 단위 테스트

#### Goal

기존 requestKey 재요청, 신규 저장, Request -> Entity 전체 필드 매핑, timezone 변환, itemCount 계산 정책을 Spring/DB 없이 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceTest.kt`

#### Scenarios

- 동일한 requestKey의 Entity가 이미 있으면 기존 id/status와 `duplicate=true`를 반환하고 transaction 및 `saveAndFlush`를 호출하지 않는다.
- 신규 요청의 source, operation, collectionMode, requestKey, requestParams, payloadJson, 초기 status가 저장 Entity에 보존된다.
- 동일 순간을 `+09:00`, UTC `Z`, `-04:00`으로 표현해도 저장 Entity의 KST `fetchedAt`은 동일하다.
- item이 빈 배열/다건 배열이면 itemCount는 각각 0/배열 크기다.
- item이 빈 객체/일반 객체이면 itemCount는 1이다.
- 경로 누락, null, 문자열, 숫자, boolean item이면 itemCount는 0이다.
- 기존 payload 상태가 PROCESSED/FAILED이면 duplicate 응답에도 해당 상태가 유지된다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
```

### [x] B3-T2. Unique 충돌과 저장 실패 단위 테스트

#### Goal

실제 production 실패 위치와 동일하게 transaction callback 내부 `saveAndFlush`에서 발생하는 unique 충돌 복구와 비정상 영속 결과 방어를 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceTest.kt`

#### Scenarios

- 최초 조회는 null이고 `saveAndFlush`에서 DataIntegrityViolationException이 발생한 뒤 재조회에서 기존 Entity를 찾으면 기존 id와 `duplicate=true`를 반환한다.
- 제약 오류 후에도 기존 Entity가 없으면 INTERNAL_SERVER_ERROR MateException이 발생하고 메시지에 requestKey가 포함된다.
- TransactionTemplate 결과가 null이면 persistence failure MateException이 발생한다.
- 신규 저장 결과 또는 기존 조회 Entity의 id가 null이면 성공 응답 대신 persistence failure MateException이 발생한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
```

### [x] B3-T3. 실제 PostgreSQL 서비스 멱등성 통합 테스트

#### Goal

실제 Spring transaction, JPA, Hibernate JSONB mapper, PostgreSQL unique constraint를 결합하여 서비스 저장 흐름을 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceIntegrationTest.kt`

#### Scenarios

- 신규 BACKFILL 요청은 `duplicate=false`를 반환하고 모든 scalar, JSONB, KST fetchedAt, itemCount를 가진 row를 저장한다.
- 동일한 Request DTO를 두 번 호출하면 첫 응답은 `duplicate=false`, 두 번째 응답은 `duplicate=true`, 두 id는 동일하고 해당 requestKey의 row는 한 개다.
- 같은 requestKey에 다른 payloadJson을 재전송해도 최초 payloadJson과 itemCount가 유지된다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest'
```

### [x] B3-T4. DB 제약 및 전체 회귀 검증

#### Goal

서비스 충돌 복구의 전제인 requestKey unique constraint와 B3 변경의 전체 회귀를 확인한다.

#### Existing tests reused

- `BidNoticeSourcePayloadRepositoryTest`: requestKey unique, JSONB, enum 문자열, itemCount DB 계약
- `NaraSourcePayloadIngestJsonTest`: DTO 및 OffsetDateTime JSON 계약
- `BidNoticeSourcePayloadTest`: Entity 초기 상태와 itemCount 방어

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest'
./gradlew ktlintCheck
./gradlew test
```

---

## Superseded. B3 follow-up soft-delete and unique-conflict recovery

> 2026-06-21 update: this follow-up originally targeted JPA `saveAndFlush` unique exception recovery.
> J2/J3 replaced that path with jOOQ `ON CONFLICT DO NOTHING`, so the active test slices are now J2/J3-T1 through J2/J3-T5 below.

### [x] B3-T5. Soft-deleted requestKey 멱등 계약 통합 테스트

#### Goal

soft-delete된 row도 `request_key` 전역 unique 제약의 멱등 대상으로 취급하고, 재수신 시 복구하거나 새 row를 만들지 않는다.

#### Target test files

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepositoryTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceIntegrationTest.kt`

#### Scenarios

- native idempotency 조회는 soft-delete된 payload의 id, requestKey, deleted 상태를 반환한다.
- soft-delete된 requestKey를 재수신하면 기존 id와 `duplicate=true`를 반환한다.
- 기존 row의 `deleted_at`은 유지되고 해당 requestKey의 DB row는 하나다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest' \
  --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest'
```

### [x] B3-T6. 실제 PostgreSQL unique 충돌 복구 통합 테스트

#### Goal

외부 테스트 트랜잭션 없이 두 서비스 요청이 동일 requestKey를 동시 저장하게 하여, `saveAndFlush` unique 예외 후 롤백된 트랜잭션 밖에서 기존 row를 재조회하는 핵심 복구 경로를 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadUniqueConflictIntegrationTest.kt`

#### Scenarios

- 별도 JDBC 트랜잭션이 동일 requestKey row를 미커밋 상태로 INSERT한다.
- 서비스 요청은 선행 조회에서 row를 보지 못하고 `saveAndFlush`의 PostgreSQL unique lock을 대기한다.
- 선행 트랜잭션 커밋 후 서비스 저장은 unique 예외로 롤백되고, 재조회한 id와 `duplicate=true`를 반환한다.
- 해당 requestKey의 DB row는 하나다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
```

### [x] B3-T7. Repository 계약 및 전체 회귀 검증

#### Goal

unique 충돌 복구의 전제인 repository 조회/제약, Kotlin 스타일, 전체 테스트 회귀를 확인한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest'
./gradlew ktlintCheck
./gradlew test
```

#### Result

- `BidNoticeSourcePayloadRepositoryTest`: passed
- `ktlintCheck`: passed
- full `./gradlew test`: passed

---

## Active. B5 internal API security workflow

### Matrix source

- Approval: user approved the B5 matrix on 2026-06-23.
- Implementation slice: `tasks/implement.md` Slice B5.
- Production files:
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/config/SecurityConfig.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/config/properties/InternalApiProperties.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/security/DomainAuthorizationConfigurer.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiSecurityConfiguration.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiSecurityConfigurer.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiTokenFilter.kt`
  - `mate-api/src/main/resources/config/application-api.yml`
- Excluded: OIDC/JWT internal auth and mate-pipelines real DAG calls; B5 is a fixed shared-secret minimum structure.

### [x] B5-T1. Internal API token authentication boundaries

#### Goal

Verify token-enabled success/failure, local token-disabled pass-through, token-required misconfiguration failure, Bearer format boundaries, service non-invocation on auth failure, and token non-disclosure.

#### Target test files

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadControllerSecurityTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadControllerTest.kt`

#### Scenarios

- Empty token with `tokenRequired=false` allows local/dev internal API calls.
- Empty token with `tokenRequired=true` returns `401/C004` and does not call the service.
- Non-Bearer and blank Bearer Authorization headers return `401/C004` and do not call the service.
- Wrong-token failure responses do not expose either the configured token or request token.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*NaraSourcePayloadControllerSecurityTest' --tests '*NaraSourcePayloadControllerTest'
```

#### Result

- `NaraSourcePayloadControllerSecurityTest` and `NaraSourcePayloadControllerTest`: passed with token-enabled success/failure, local token-disabled pass-through, token-required missing-token failure, Bearer format boundaries, service non-invocation on auth failure, and token non-disclosure coverage.

### [x] B5-T2. Security permit and property binding boundaries

#### Goal

Verify that B5 internal API protection does not block permitted framework endpoints and that internal API properties bind both defaults and overrides.

#### Target test files

- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/PropertiesBindingTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/OpenApiConfigTest.kt`

#### Scenarios

- Internal API properties default to empty token and `tokenRequired=false`.
- Property overrides bind a configured token and `tokenRequired=true`.
- OpenAPI docs remain accessible without an internal token.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*PropertiesBindingTest' --tests '*OpenApiConfigTest'
```

#### Result

- `PropertiesBindingTest` and `OpenApiConfigTest`: passed with default/override internal API property binding and OpenAPI docs access under token-enabled configuration.

### [x] B5-T3. Final regression validation

#### Scope

- Run Kotlin style and the complete Gradle test suite.

#### Validation

```bash
cd mate-api
./gradlew ktlintCheck
./gradlew test
```

#### Result

- `ktlintCheck`: passed.
- Full `./gradlew test`: passed.
- B5 final result: internal token auth boundaries, local bypass, property binding, OpenAPI permit behavior, style, and full regression passed.

---

## Active. B4 internal ingestion controller workflow

### Matrix source

- Approval: user approved the B4 matrix on 2026-06-22.
- Implementation slice: `tasks/implement.md` Slice B4.
- Production files:
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadController.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestRequest.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestResponse.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestCommand.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/validation/JsonObject.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/validation/JsonObjectValidator.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/exception/GlobalExceptionHandler.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/global/config/OpenApiConfig.kt`
- Excluded: B5 real internal token authentication/authorization tests; B4 only documents bearer security in OpenAPI.

### [x] B4-T1. Controller HTTP success and validation boundaries

#### Goal

Verify that the HTTP endpoint returns the correct status/body, passes all request fields to the service command, and rejects invalid API-boundary input.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadControllerTest.kt`

#### Scenarios

- A complete request passes all fields to `NaraSourcePayloadIngestCommand`.
- `source` other than `NARA` returns `400/C001`.
- Non-object `payloadJson` values return `400/C001`.
- Malformed JSON body returns `400/C001`.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*NaraSourcePayloadControllerTest'
```

#### Result

- `NaraSourcePayloadControllerTest`: passed with command mapping, source policy, payloadJson object validation, and malformed JSON coverage.
- Review-fix update: controller test now runs with Spring Security filters enabled and imports `SecurityConfig`, so B4 verifies the temporary unauthenticated `POST /internal/v1/nara/source-payloads` path.

### [x] B4-T2. OpenAPI internal documentation boundaries

#### Goal

Verify that OpenAPI applies bearer security and `401/403` only to internal endpoints while keeping common `400/500` responses available.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/OpenApiConfigTest.kt`

#### Scenarios

- The internal source payload endpoint contains bearer security and `400/401/403/500` responses.
- A non-internal endpoint does not contain bearer security.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*OpenApiConfigTest'
```

#### Result

- `OpenApiConfigTest`: passed with internal bearer documentation and non-internal customizer boundary coverage.

### [x] B4-T3. Service command and final regression validation

#### Scope

- Re-run source payload service unit/integration tests affected by DTO-to-command conversion.
- Run Kotlin style and the complete Gradle test suite.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*NaraSourcePayloadIngestionServiceTest' \
  --tests '*NaraSourcePayloadIngestionServiceIntegrationTest' \
  --tests '*NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
./gradlew test
```

#### Result

- Source payload service unit/integration/unique-conflict regression tests: passed.
- `ktlintCheck`: passed after fixing raw string formatting in the controller test helper.
- Full `./gradlew test`: passed.

### B4 final result

- Controller HTTP success, command mapping, validation, OpenAPI documentation, service regression, Kotlin style, and full Gradle tests passed.

---

## Active. RF1 composite-key lookup and transactional upsert workflow

### Matrix source

- Approval: user approved the RF1 matrix and all slices on 2026-06-22.
- Implementation slice: `tasks/implement.md` Slice RF1.
- Production files:
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeRepository.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepository.kt`
- Excluded: concurrent `insertedCount` and `updatedCount` accuracy; this requires a separate policy decision.

### [x] RF1-T1. Composite-key active lookup boundaries

#### Goal

Verify that single-row lookup uses the complete `(bidNtceNo, bidNtceOrd)` key and never substitutes another order or a soft-deleted row.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepositoryTest.kt`

#### Scenarios

- Multiple orders under one notice number return the requested order.
- A missing order returns null even when another order exists under the same notice number.
- A soft-deleted requested order returns null while an active sibling order remains queryable.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeJooqRepositoryTest'
```

#### Result

- `BidNoticeJooqRepositoryTest`: passed.

### [x] RF1-T2. Transactional batch rollback and proxy contract

#### Goal

Prove that repository upsert runs through a Spring transaction proxy and rolls back both insert and update changes when a later command violates a database constraint.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepositoryTest.kt`

#### Scenarios

- A constraint violation rolls back an earlier insert in the same batch.
- A constraint violation after an existing-row update restores the original row values.
- The injected repository bean is an AOP proxy with a transaction advisor.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeJooqRepositoryTest'
```

#### Result

- `BidNoticeJooqRepositoryTest`: passed with update rollback and transaction proxy coverage.

### [x] RF1-T3. Focused and full regression validation

#### Scope

- Re-run bid sync service and architecture tests.
- Run Kotlin style and the complete Gradle test suite.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSyncServiceTest' --tests '*ArchitectureTest'
./gradlew ktlintCheck
./gradlew test
```

#### Result

- `BidNoticeSyncServiceTest` and `ArchitectureTest`: passed.
- `ktlintCheck`: passed.
- Full `./gradlew test`: passed.

---

## Active. M2-M6 jOOQ-only migration test workflow

### Matrix source

- Approval: user approved the revised M2-M6 matrix on 2026-06-22.
- Implementation slices: `tasks/implement.md` Slice M2, M3, M4, M5, and M6.
- Scope adjustment: no new global JPA-removal test slice; existing architecture rules remain part of final regression validation.

### [x] M-T1. BidNotice jOOQ repository integration tests

#### Goal

Strengthen the PostgreSQL contract for empty input, duplicate commands, complete field mapping, audit timestamps, active reads, and soft-deleted rows.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepositoryTest.kt`

#### Scenarios

- Empty commands return zero counts without inserting rows.
- Duplicate keys in one batch converge to the last command and one inserted row.
- Insert and update preserve all enum, money, nullable, boolean, and time fields.
- Update preserves `created_at` and advances `updated_at` using a fixed `Clock`.
- Upserting a soft-deleted row does not restore `deleted_at` or expose it through active reads.
- All three read methods handle empty input and exclude soft-deleted rows.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeJooqRepositoryTest'
```

#### Result

- `BidNoticeJooqRepositoryTest`: passed (17 tests).

### [x] M-T2. BidNotice sync service unit tests

#### Goal

Verify request-window formatting, complete DTO-to-command mapping, isolated invalid-date handling, and failure boundaries without Spring or a database.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeSyncServiceTest.kt`

#### Scenarios

- `from` and `to` are formatted as `yyyyMMddHHmm`, and pagination starts at page 1.
- Valid dates, amounts, agency names, and Y/N flags map to the expected upsert command.
- Only an invalid date field becomes null while valid date fields remain parsed.
- A repository failure is propagated and prevents the next page request.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSyncServiceTest'
```

#### Result

- `BidNoticeSyncServiceTest`: passed.

### [x] M-T3. Plain domain model and value object regression

#### Goal

Confirm that removing JPA annotations and converters did not change existing domain construction, state, validation, normalization, or Clock-based behavior.

#### Existing tests reused

- bid relation and `Money` tests
- company, member, auth domain tests
- common value object tests

#### Validation

```bash
cd mate-api
./gradlew test --tests '*RegionTest' --tests '*BidNoticeAttachmentTest' \
  --tests '*BidNoticeIndustryTest' --tests '*BidNoticeParticipationRegionTest' \
  --tests '*MoneyTest' --tests '*CompanyTest' --tests '*CompanyIndustryTest' \
  --tests '*MemberTest' --tests '*MemberRoleTest' --tests '*EmailTest' \
  --tests '*AddressTest' --tests '*PhoneNumberTest' --tests '*BusinessNumberTest'
```

#### Result

- Focused bid relation, Money, company, member, auth, and common value object tests: passed.

### [x] M-T4. Final regression validation

#### Scope

- Reuse the existing `ArchitectureTest`; do not add new global JPA-removal tests.
- Re-run source payload integration tests affected by Spring context changes.
- Run Kotlin style and the complete Gradle test suite.

#### Validation

```bash
cd mate-api
./gradlew test --tests '*ArchitectureTest' --tests '*LocalDatabaseConfigurationTest' \
  --tests '*MateApiApplicationTests' --tests '*BidNoticeSourcePayloadJooqRepositoryTest' \
  --tests '*NaraSourcePayloadIngestionServiceIntegrationTest' \
  --tests '*NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
./gradlew test
```

#### Result

- Existing architecture, local configuration, application context, and source payload regression tests: passed.
- `ktlintCheck`: passed.
- Full `./gradlew test`: passed.

### Excluded and deferred

- B4 controller HTTP and validation tests: controller is not implemented.
- B5 internal API security tests: security policy is not implemented.
- Company/member/auth database constraints: defer until their jOOQ repositories exist.
- Concurrent insert/update count accuracy: pre-query-based counts are not a concurrency guarantee; requires a separate product and implementation decision.

---

## Active. J2/J3 jOOQ source payload persistence workflow

### Matrix source

- Approval: user approved the J2/J3 matrix on 2026-06-21; workflow approvals recorded with `approve matrix` and `approve slice`.
- Implementation slices: `tasks/implement.md` Slice J2 and Slice J3.
- Production files:
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadIngestionRepository.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadInsertResult.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`
  - `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
- Superseded tests:
  - `BidNoticeSourcePayloadTest`: removed because source payload is no longer a JPA Entity.
  - `BidNoticeSourcePayloadRepositoryTest`: removed because source payload persistence no longer uses Spring Data JPA.

### [x] J2/J3-T1. Service 단위 계약 테스트

#### Goal

Spring/DB 없이 `NaraSourcePayloadIngestionService`가 itemCount 계산, fetchedAt 시간대 변환, repository 결과의 response 변환을 담당하는지 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceTest.kt`

#### Scenarios

- 신규 요청은 계산된 itemCount와 application zone 기준 `fetchedAt`을 repository에 전달한다.
- repository가 `duplicate=true`를 반환하면 서비스 응답도 duplicate 성공이다.
- 기존 payload의 `PROCESSED`, `FAILED` 상태는 duplicate 응답에 그대로 유지된다.
- item이 배열, 객체, 누락, null, scalar인 경우 itemCount 정책이 고정된다.
- 동일 instant의 `+09:00`, `Z`, `-04:00` 입력은 동일한 application `OffsetDateTime`으로 변환된다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
```

### [x] J2/J3-T2. jOOQ repository PostgreSQL 통합 테스트

#### Goal

`BidNoticeSourcePayloadJooqRepository`가 실제 PostgreSQL에서 JSONB, enum 문자열, DB default timestamp, requestKey unique, `ON CONFLICT DO NOTHING`, soft-delete duplicate 정책을 만족하는지 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepositoryTest.kt`

#### Scenarios

- 신규 requestKey는 JSONB와 주요 scalar 값을 저장하고 `duplicate=false` 결과를 반환한다.
- 동일 requestKey는 unique 예외 없이 기존 id와 `duplicate=true`를 반환하고 최초 payload를 유지한다.
- soft-delete된 requestKey는 복구하지 않고 `duplicate=true`를 반환하며 active row를 만들지 않는다.
- `request_params`, `payload_json`은 PostgreSQL `jsonb` 타입이다.
- requestKey unique constraint, itemCount check constraint, operation/status/fetchedAt index가 존재한다.
- `item_count` 음수 raw insert는 DB check constraint로 거부된다.
- 주요 컬럼의 NOT NULL과 문자열 길이 제약이 migration에 존재한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest'
```

### [x] J2/J3-T3. Service + jOOQ 저장 통합 테스트

#### Goal

서비스와 jOOQ repository를 실제 Spring context와 PostgreSQL에 연결해 Airflow raw payload ingestion 저장 흐름을 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceIntegrationTest.kt`

#### Scenarios

- 신규 BACKFILL 요청은 모든 원본 필드, JSONB, KST fetchedAt, itemCount를 저장하고 `duplicate=false`를 반환한다.
- 동일 requestKey 요청을 두 번 호출하면 첫 응답은 신규, 두 번째 응답은 duplicate이며 DB row는 하나다.
- 동일 requestKey의 변경된 재요청은 최초 payloadJson과 itemCount를 덮어쓰지 않는다.
- soft-delete된 requestKey 재수신은 row를 복구하지 않고 duplicate 응답을 반환한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest'
```

### [x] J2/J3-T4. 동시 동일 requestKey 수렴 통합 테스트

#### Goal

두 서비스 요청이 같은 requestKey로 동시에 들어와도 jOOQ `ON CONFLICT DO NOTHING` 경로가 예외 없이 하나의 row와 duplicate 성공으로 수렴하는지 검증한다.

#### Target test file

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadUniqueConflictIntegrationTest.kt`

#### Scenarios

- 두 worker가 같은 requestKey로 동시에 `service.ingest()`를 호출한다.
- 두 응답의 id와 requestKey는 동일하다.
- 두 응답의 duplicate 값은 하나가 `false`, 하나가 `true`다.
- 해당 requestKey의 DB row는 하나다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
```

### [x] J2/J3-T5. jOOQ 전환 전체 회귀 검증

#### Goal

jOOQ codegen, Kotlin style, source payload focused tests, 전체 Gradle test가 현재 working tree 기준으로 통과하는지 확인한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest' \
  --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest' \
  --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' \
  --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
./gradlew test
```

#### Result

- focused J2/J3 source payload tests: passed
- `ktlintCheck --rerun-tasks`: passed after excluding generated jOOQ source from main ktlint input
- `ktlintCheck`: passed
- full `./gradlew test`: passed
