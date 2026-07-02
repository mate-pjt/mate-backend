# Backend 기능 구현 작업표

track: MAT-7-industry-master-backend
status: completed

이 문서는 `mate-backend` implement workflow가 관리한다.

현재 문서는 `implementation_plan.md`의 `active_track: MAT-7-industry-master-backend`에 맞춘 기능 개발 명세다.
이전 track의 구현 이력은 Git history, GitHub PR, Linear에서 확인하고, 이 파일은 현재 개발할 기능만 유지한다.

## 현재 목표

나라장터 `업종및근거법규서비스` 기준 업종 마스터를 backend에서 저장하고, 공고/회사/추천 도메인이 같은 업종 코드를 바라볼 수 있게 한다.

```text
나라장터 업종 원천
-> backend application command
-> industries / industry_categories / industry_category_mappings 저장
-> backend 내부 조회 경로
-> 후속 공고-업종 연결과 회사 보유 업종의 기준 데이터
```

이번 track은 HTTP API를 만들지 않는다.

## 공통 구현 원칙

- jOOQ-only 방향을 유지한다.
- `industries.code`는 나라장터 `indstrytyCd`를 저장하는 canonical key다.
- 업종 매칭은 `name`이 아니라 `code` 기준이다.
- 나라장터 공식 분류와 Mate 화면용 대분류를 분리한다.
- 업종과 Mate 대분류는 매핑 테이블로 연결하고, DB 구조는 다중 매핑을 허용한다.
- 1차 seed에서는 업종당 하나의 category mapping만 넣는다.
- `primary`/`secondary` 개념은 만들지 않는다.
- 한 업종이 여러 대분류에 매핑되면 필터에서는 두 대분류 모두에서 노출된다.
- 업종명 검색은 대분류와 무관하게 전체 업종을 대상으로 한다.
- 카테고리별 count는 노출 기준 count로 본다.
- `is_active`는 나라장터 사용 여부, `deleted_at`은 Mate 운영자 soft delete다.
- soft-deleted 업종은 재수집으로 자동 복구하지 않는다.
- jOOQ generated record는 persistence adapter 밖으로 노출하지 않는다.
- API request DTO에 persistence 계약을 결합하지 않는다.
- 구현 agent는 테스트나 리뷰를 위한 안내를 작성하지 않는다.

## 구현 Slice

### M1. 업종 마스터 스키마와 jOOQ 코드 생성

#### Status

[x] Completed

#### Goal

기존 `industries`를 나라장터 업종 마스터 저장 구조로 보강하고, Mate 대분류 기준 데이터와 업종-대분류 매핑 테이블을 추가한다.

#### Expected files

- `mate-api/src/main/resources/db/migration/V6__industry_master_schema.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/industry/entity/Industry.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/industry/entity/IndustryTest.kt`
- `mate-api/src/jooqCodegen/java/kr/co/mate/codegen/jooq/JooqCodegenRunner.kt` 또는 생성 결과 확인 관련 파일
- jOOQ generated sources under `mate-api/build/generated-sources/jooq`

#### Acceptance criteria

- [ ] `industries.code`가 추가되고 unique 제약을 가진다.
- [ ] 나라장터 공식 분류, 근거 법령, 관련 규정, 포함 면허, 사용 여부, 원천 등록/변경 일시를 저장할 수 있다.
- [ ] `industry_categories`가 Mate 대분류 v2 기준 값을 저장할 수 있다.
- [ ] `industry_category_mappings`가 업종과 Mate 대분류의 다중 매핑을 표현할 수 있다.
- [ ] 1차 seed 정책은 업종당 하나의 category mapping을 전제로 한다.
- [ ] 매핑에는 `primary`/`secondary` 개념을 넣지 않는다.
- [ ] `is_active`와 `deleted_at`이 서로 다른 의미로 유지된다.
- [ ] 기존 FK(`company_industries`, `bid_notice_industries`)가 깨지지 않는다.
- [ ] jOOQ generated table/record가 새 스키마를 반영한다.

#### Changed files

- `mate-api/src/main/resources/db/migration/V6__industry_master_schema.sql`
  - 기존 `industries`를 나라장터 업종 마스터 저장 구조로 보강했다.
  - Mate 대분류 기준 테이블 `industry_categories`를 추가하고 v2 기준 15개 seed를 넣었다.
  - 업종과 Mate 대분류를 다중 연결할 수 있는 `industry_category_mappings`를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/industry/entity/Industry.kt`
  - 업종 도메인을 company 패키지에서 독립된 industry 패키지로 이동하고, 업종 코드와 이름을 보존하게 했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/Industry.kt`
  - 기존 company 하위 업종 모델을 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/CompanyIndustry.kt`
  - 독립 industry 패키지의 `Industry`를 참조하도록 수정했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeIndustry.kt`
  - 독립 industry 패키지의 `Industry`를 참조하도록 수정했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/industry/entity/IndustryTest.kt`
  - 업종 코드와 이름 보존을 검증하는 도메인 테스트를 추가했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/company/entity/CompanyIndustryTest.kt`
  - 이동된 `Industry` 패키지와 code 필드에 맞게 테스트를 수정했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeIndustryTest.kt`
  - 이동된 `Industry` 패키지와 code 필드에 맞게 테스트를 수정했다.
- `tasks/implement.md`
  - M1 완료 상태와 검증 결과를 기록했다.

#### Behavior changed

- DB가 나라장터 업종 코드, 공식 분류, 근거 법령, 관련 규정, 포함 면허, 사용 여부, 원천 등록/변경 일시를 저장할 수 있게 됐다.
- Mate 대분류 15개가 기준 데이터로 생성된다.
- 업종과 대분류의 연결은 매핑 테이블로 표현하며, 구조상 한 업종이 여러 대분류에 노출될 수 있다.
- `Industry` 도메인 모델이 company 패키지에서 독립 industry 패키지로 이동했다.

#### Acceptance criteria result

- PASS: `industries.code`가 추가되고 unique 제약을 가진다.
- PASS: 나라장터 공식 분류, 근거 법령, 관련 규정, 포함 면허, 사용 여부, 원천 등록/변경 일시를 저장할 수 있다.
- PASS: `industry_categories`가 Mate 대분류 v2 기준 값을 저장할 수 있다.
- PASS: `industry_category_mappings`가 업종과 Mate 대분류의 다중 매핑을 표현할 수 있다.
- PASS: 1차 seed 정책은 업종당 하나의 category mapping을 전제로 한다.
- PASS: 매핑에는 `primary`/`secondary` 개념을 넣지 않았다.
- PASS: `is_active`와 `deleted_at`이 서로 다른 의미로 유지된다.
- PASS: 기존 FK(`company_industries`, `bid_notice_industries`)가 깨지지 않는다.
- PASS: jOOQ generated table/record가 새 스키마를 반영한다.

#### Validation run

- PASS: `./gradlew jooqCodegen`
- PASS: `./gradlew compileKotlin compileTestKotlin`
- PASS: `./gradlew test --tests '*IndustryTest' --tests '*CompanyIndustryTest' --tests '*BidNoticeIndustryTest'`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`

### M2. Application use case와 port 계약

#### Status

[x] Completed

#### Goal

업종 마스터 저장/조회 계약을 application 레이어에서 먼저 고정한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/IndustryMasterUseCase.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/command/IndustryMasterUpsertCommand.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/result/IndustryMasterUpsertResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/result/IndustryMasterResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/result/IndustryCategoryResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/IndustryMasterPort.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/command/IndustryMasterSaveCommand.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/result/IndustryMasterSaveResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/result/IndustryMasterReadModel.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/result/IndustryCategoryReadModel.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterService.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceMapper.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceTest.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/exception/IndustryErrorCode.kt`

#### Acceptance criteria

- [ ] application use case는 업종 upsert와 code 기반 조회를 표현한다.
- [ ] service는 output port에만 의존한다.
- [ ] API DTO나 jOOQ type이 application 계약에 들어오지 않는다.
- [ ] command는 나라장터 원천 필드의 도메인 의미를 표현한다.
- [ ] 결과는 inserted/updated/skippedDeleted count를 표현한다.
- [ ] service unit test로 command 전달과 결과 mapping을 검증한다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/IndustryMasterUseCase.kt`
  - 업종 마스터 bulk upsert, 단건 helper, code 기반 조회, 대분류 목록 조회 use case 계약을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/command/IndustryMasterUpsertCommand.kt`
  - 나라장터 업종 원천 의미와 Mate 대분류 다중 매핑 코드를 담는 application input command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/result/IndustryMasterUpsertResult.kt`
  - bulk upsert 결과의 requested/inserted/updated/skippedDeleted count를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/result/IndustryMasterResult.kt`
  - code 기반 업종 조회 application result를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/industry/result/IndustryCategoryResult.kt`
  - Mate 대분류 목록 조회 application result를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/IndustryMasterPort.kt`
  - persistence adapter가 구현할 저장/조회 output port를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/command/IndustryMasterSaveCommand.kt`
  - persistence 저장 command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/result/IndustryMasterSaveResult.kt`
  - persistence 저장 결과를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/result/IndustryMasterReadModel.kt`
  - persistence 업종 조회 read model을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/result/IndustryCategoryReadModel.kt`
  - persistence 대분류 조회 read model을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterService.kt`
  - use case 구현체를 추가하고 입력 검증, port 위임, 조회 결과 변환 흐름을 구현했다.
  - M3 persistence adapter가 생기기 전까지 Spring bean으로 등록하지 않는 순수 application service로 둔다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceMapper.kt`
  - input command, persistence result/read model, application result 간 변환 확장 함수를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/exception/IndustryErrorCode.kt`
  - 업종 마스터 저장 규칙 위반을 표현하는 도메인 전용 error code를 추가했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceTest.kt`
  - bulk upsert 전달, 단건 helper, 빈 bulk, 입력 검증, code 조회, 대분류 목록 조회를 검증했다.
- `tasks/implement.md`
  - M2 완료 상태와 검증 결과를 기록했다.

#### Behavior changed

- 업종 마스터 저장 흐름의 application 계약이 생겼다.
- 저장 계약은 bulk `upsertAll`을 기본으로 하고, 단건 `upsert`는 helper로 제공한다.
- command는 업종 하나가 여러 Mate 대분류에 매핑될 수 있도록 `categoryCodes`를 list로 표현한다.
- service는 `code`, `name`, `categoryCodes` blank 값을 `MateException(IndustryErrorCode)`로 거절한다.
- 빈 bulk 요청은 persistence port를 호출하지 않고 0건 결과를 반환한다.
- 실제 jOOQ 저장과 Spring bean/transaction 경계는 M3 persistence adapter slice에서 추가한다.

#### Acceptance criteria result

- PASS: application use case는 업종 upsert와 code 기반 조회를 표현한다.
- PASS: service는 output port에만 의존한다.
- PASS: API DTO나 jOOQ type이 application 계약에 들어오지 않는다.
- PASS: command는 나라장터 원천 필드의 도메인 의미를 표현한다.
- PASS: 결과는 inserted/updated/skippedDeleted count를 표현한다.
- PASS: service unit test로 command 전달과 결과 mapping을 검증한다.

#### Validation run

- PASS: `./gradlew test --tests '*IndustryMasterServiceTest'`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`

### M3. jOOQ persistence adapter upsert

#### Status

[x] Completed

#### Goal

`industries.code` 기준으로 업종 마스터를 저장/갱신하는 jOOQ persistence adapter를 구현한다.

#### Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/mapper/IndustryMasterPersistenceMapper.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceIntegrationTest.kt`

#### Acceptance criteria

- [ ] 신규 code는 insert된다.
- [ ] active row의 같은 code 재수신은 update된다.
- [ ] soft-deleted row의 같은 code 재수신은 자동 복구하지 않는다.
- [ ] soft-deleted 같은 code 때문에 중복 insert가 발생하지 않는다.
- [ ] `is_active=false`는 삭제가 아니라 공식 비활성 상태로 저장된다.
- [ ] code 기반 조회는 active row만 기본 반환한다.
- [ ] persistence adapter는 jOOQ record를 application port result로 변환한다.

#### Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapter.kt`
  - `IndustryMasterPort` 구현체를 추가하고 jOOQ로 업종 마스터 저장/조회, 대분류 조회, 업종-대분류 매핑 동기화를 구현했다.
  - soft-deleted 업종은 재수집으로 자동 복구하지 않고 저장 대상에서 제외해 `skippedDeletedCount`로 집계한다.
  - 현재 시각을 직접 만들지 않고, use case가 전달한 `savedAt`을 DB audit 값으로 사용한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/industry/mapper/IndustryMasterPersistenceMapper.kt`
  - jOOQ generated record를 application read model로 변환하는 확장 함수를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/IndustryMasterPort.kt`
  - 저장 시각을 application service가 결정하도록 `saveAll` 계약에 `savedAt`을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/industry/command/IndustryMasterSaveCommand.kt`
  - DB 저장 계층으로 전달하는 원천 등록/변경 일시를 `OffsetDateTime`으로 변경했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterService.kt`
  - persistence adapter가 생겼으므로 Spring service bean으로 등록하고, 저장 use case transaction 경계를 service에 두었다.
  - `Clock`으로 use case 저장 시각을 한 번 결정해 persistence port에 전달한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceMapper.kt`
  - 나라장터 원천 `LocalDateTime`을 use case clock zone 기준 `OffsetDateTime`으로 변환해 save command에 담는다.
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/industry/IndustryMasterPersistenceAdapterTest.kt`
  - 업종 insert/update/soft-delete skip/공식 비활성 저장/code 조회/대분류 조회/매핑 동기화를 검증했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/application/service/industry/IndustryMasterServiceIntegrationTest.kt`
  - 저장 중 실패가 발생하면 service transaction이 업종과 매핑 저장을 함께 rollback하는지 검증했다.

- `../mate-docs/docs/lessons/usecase-time-boundary.md`
  - use case 실행 시각은 application service가 결정하고 persistence adapter는 전달받은 시간을 저장한다는 반복 방지 원칙을 기록했다.
- `../mate-docs/docs/lessons/README.md`
  - Use Case 시간 경계 원칙 lesson 링크를 추가했다.

#### Behavior changed

- application service가 실제 jOOQ persistence adapter를 통해 업종 마스터를 DB에 저장하고 조회할 수 있다.
- 같은 code의 active 업종은 update되고, 없는 code는 insert된다.
- 같은 batch 안의 중복 code는 마지막 command 기준으로 한 번 저장된다.
- soft-deleted code는 자동 복구하지 않고 duplicate insert도 하지 않는다.
- `is_active=false`는 Mate 삭제가 아니라 나라장터 공식 비활성 상태로 저장된다.
- command의 `categoryCodes`가 업종의 active Mate 대분류 매핑으로 동기화된다.
- 존재하지 않는 Mate 대분류 code가 포함되면 `IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE`로 거절된다.
- transaction 경계는 adapter가 아니라 `IndustryMasterService.upsertAll()`에 둔다.
- 저장 시각은 adapter가 아니라 `IndustryMasterService.upsertAll()`에서 `Clock`으로 한 번 결정한다.
- persistence adapter는 `Clock`에 의존하지 않는다.

#### Acceptance criteria result

- PASS: 신규 code는 insert된다.
- PASS: active row의 같은 code 재수신은 update된다.
- PASS: soft-deleted row의 같은 code 재수신은 자동 복구하지 않는다.
- PASS: soft-deleted 같은 code 때문에 중복 insert가 발생하지 않는다.
- PASS: `is_active=false`는 삭제가 아니라 공식 비활성 상태로 저장된다.
- PASS: code 기반 조회는 active row만 기본 반환한다.
- PASS: persistence adapter는 jOOQ record를 application port result로 변환한다.

#### Validation run

- PASS: `./gradlew test --tests '*IndustryMasterPersistenceAdapterTest'`
- PASS: `./gradlew test --tests '*IndustryMasterPersistenceAdapterTest' --tests '*IndustryMasterServiceIntegrationTest'`
- PASS: `./gradlew ktlintFormat`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test --tests '*IndustryMasterPersistenceAdapterTest' --tests '*IndustryMasterServiceIntegrationTest' --tests '*IndustryMasterServiceTest'`
- PASS: `./gradlew test --tests '*IndustryMasterServiceTest' --tests '*IndustryMasterPersistenceAdapterTest' --tests '*IndustryMasterServiceIntegrationTest'`
- PASS: `./gradlew test`
