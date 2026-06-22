# Backend 기능 구현 작업표

이 문서는 `implementation_plan.md`를 backend 기능 구현 단위로 나눈 실행 태스크다.

테스트 매트릭스, 테스트 slice, 리뷰 finding, 최종 QC 기록은 각각 별도 workflow 문서에서 관리한다.
이 문서에는 기능 개발 agent가 실행할 구현 slice, acceptance criteria, test handoff, review focus, validation 결과만 기록한다.

## Persistence Direction. jOOQ-only 전환

## Status

Decision accepted by product owner

## Decision

`mate-backend`는 JPA/Hibernate 기반 persistence를 제거하고 jOOQ 중심 구조로 전환한다.

앞으로 구현 agent는 아래 원칙을 따른다.

- 새 기능에 `@Entity`, `JpaRepository`, `EntityManager`, JPA converter, Hibernate 전용 annotation을 추가하지 않는다.
- Flyway migration을 DB 스키마의 진실로 둔다.
- `./gradlew jooqCodegen`으로 생성되는 jOOQ table/record 타입을 repository 구현에서 사용한다.
- controller/service/DTO에는 jOOQ generated type을 노출하지 않는다.
- repository 경계에서는 command/result/read model로 매핑한다.
- 기존 JPA 코드는 한 번에 삭제하지 않고, 기능별 논리 slice로 jOOQ repository로 치환한 뒤 제거한다.

## Migration order

1. Source payload ingestion은 이미 jOOQ 저장 경로로 전환했다.
2. 다음 immediate slice는 설계/워크플로우 문서 정합성 정리다.
3. 그 다음 `BidNotice`, `Region`, `Money`부터 bid 도메인 JPA annotation을 제거한다.
4. 이후 bid repository와 `BidNoticeSyncService`를 jOOQ 저장 경로로 전환한다.
5. 그 다음 `Company`, `Member`, `Auth`, common value object 순서로 JPA annotation을 제거한다.
6. 마지막에 Gradle에서 JPA plugin/dependency, `JpaConfig`, JPA auditing, JPA mapping tests를 제거한다.
7. JPA 제거 기반공사 후 Airflow internal ingestion API, source payload parser, `bid_notices` upsert를 재개한다.

## Design consequences

- `BaseEntity`의 JPA auditing은 장기적으로 제거 대상이다.
- `created_at`, `updated_at`, `deleted_at`은 DB default, repository set clause, 또는 DB trigger 중 하나로 정책을 확정해야 한다.
- `MoneyConverter` 같은 JPA converter는 제거 대상이고, jOOQ mapper에서 `Long <-> Money` 변환을 담당한다.
- JPA mapping test는 더 이상 새로 만들지 않는다. 대신 repository integration test와 DB metadata/constraint test를 작성한다.

## Current Implementation Track. jOOQ-only migration foundation

## Status

Ready for implement workflow

## Why this is next

source payload 저장은 이미 jOOQ로 전환되었다.

다음 단계는 Airflow API를 더 붙이기 전에 JPA와 jOOQ가 섞인 기반 구조를 정리하는 것이다. 지금 정리하지 않으면 이후 추천, 회원, 회사, 계약 기능이 붙을수록 JPA 제거 비용이 커진다.

## Slice M1. 설계/워크플로우 문서 정합성 정리

## Status

Implemented

## Goal

`AGENTS.md`에는 workflow harness 규칙만 남기고, jOOQ-only 기술 명세는 `implementation_plan.md`와 `tasks/implement.md`에 둔다.

## Expected files

- `AGENTS.md`
- `implementation_plan.md`
- `tasks/implement.md`

## Implementation notes

- `AGENTS.md`에서 특정 persistence 기술 선택 문구를 제거한다.
- `tasks/implement.md`의 다음 구현 순서를 `implementation_plan.md`의 Slice 1~9와 맞춘다.
- 기존 J1~J4 완료 기록은 보존한다.
- 기존 Airflow internal API 작업은 삭제하지 않고 Deferred 섹션으로 내려 다음 순서가 아님을 명확히 한다.

## Acceptance criteria

- [x] `AGENTS.md`가 jOOQ-only 기술 선택의 진실 공급원이 아니다.
- [x] `implementation_plan.md`가 jOOQ-only 설계 기준 문서다.
- [x] `tasks/implement.md`의 immediate next slice가 JPA 제거 기반공사 순서와 일치한다.
- [x] 기존 source payload jOOQ 전환 완료 기록이 보존된다.

## Changed files

- `AGENTS.md`
  - workflow harness 규칙만 남기고 jOOQ-only 기술 선택 문구를 제거했다.
- `implementation_plan.md`
  - JPA 제거와 jOOQ-only 전환 구현 순서를 slice별 명세 수준으로 구체화했다.
- `tasks/implement.md`
  - immediate next slice를 JPA 제거 기반공사로 정렬했다.
  - Airflow internal API completion을 Deferred 섹션으로 분리했다.

## Behavior changed

- 구현 agent는 더 이상 `AGENTS.md`를 기술 설계의 진실 공급원으로 보지 않는다.
- jOOQ-only 전환의 설계 기준은 `implementation_plan.md`, 실행 기준은 `tasks/implement.md`에 둔다.
- 다음 구현 slice는 internal API controller가 아니라 `M2. bid domain model에서 JPA annotation 제거`다.

## Validation

```bash
rg "jOOQ-only|JpaRepository|EntityManager|Hibernate" AGENTS.md
rg "Slice M1|Slice M2|Slice M3|Deferred. Airflow" tasks/implement.md
```

## Slice M2. bid domain model에서 JPA annotation 제거

## Status

Implemented

## Goal

`BidNotice`, `Region`, `Money` 중심으로 bid 도메인의 핵심 모델을 JPA 매핑 객체에서 plain Kotlin domain model/value object로 전환한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNotice.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/Region.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeIndustry.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeParticipationRegion.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeAttachment.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/vo/Money.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/vo/MoneyConverter.kt`
- 관련 bid domain test

## Implementation notes

- JPA annotation과 Hibernate annotation을 제거한다.
- `MoneyConverter`는 JPA 전용 converter이므로 제거한다.
- `BidNotice`와 `Region`은 plain Kotlin model로 유지한다.
- 조인/첨부 row는 과한 domain model로 만들지 않고 repository command/read model 전환 후보로 둔다.
- 이 slice의 목표는 저장 repository 완성이 아니라 JPA 없는 domain model 컴파일 기준 확립이다.

## Acceptance criteria

- [x] bid model 후보 파일에서 `jakarta.persistence` import가 제거된다.
- [x] bid model 후보 파일에서 Hibernate mapping annotation이 제거된다.
- [x] `Money`는 JPA converter 없이 value object로 유지된다.
- [x] domain test가 JPA 없이 통과한다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNotice.kt`
  - JPA/Hibernate annotation, `BaseEntity`, JPA `id`를 제거했다.
  - 기존 생성자와 `update` 메서드는 유지해 M3 전환 전 service 코드가 계속 컴파일되게 했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/Region.kt`
  - JPA/Hibernate annotation, `BaseEntity`, JPA `id`를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeIndustry.kt`
  - JPA relation annotation과 JPA `id`를 제거하고 plain Kotlin 연결 모델로 유지했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeParticipationRegion.kt`
  - JPA relation annotation과 JPA `id`를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeAttachment.kt`
  - JPA relation/column annotation과 JPA `id`를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/vo/MoneyConverter.kt`
  - JPA 전용 `AttributeConverter`라 삭제했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/*Test.kt`
  - plain Kotlin 모델 기준으로 JPA `id == null` 검증을 제거했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeRelationJpaMappingTest.kt`
  - JPA 매핑 테스트라 삭제했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/vo/MoneyConverterTest.kt`
  - 삭제된 JPA converter 테스트라 삭제했다.

## Behavior changed

- bid 도메인 모델은 더 이상 JPA 관리 객체가 아니다.
- `Money`는 JPA converter 없이 순수 value object로만 남는다.
- bid relation/attachment 객체는 아직 DB 저장 모델이 아니라 M3 repository 전환 전까지 도메인 쪽 plain 객체로만 동작한다.

## Test handoff

- 삭제된 JPA mapping coverage는 M3 이후 jOOQ repository integration test로 복구해야 한다.
- 특히 `regions`, `bid_notice_attachments`, `bid_notice_industries`, `bid_notice_participation_regions`의 FK/unique/nullability 검증은 JPA 테스트가 아니라 jOOQ/DB metadata 테스트로 옮긴다.

## Review focus

- M2에서 의도적으로 `BidNoticeRepository : JpaRepository`는 제거하지 않았다. 이건 M3 책임이다.
- 전체 Spring Context 테스트는 M3 전까지 `BidNotice`가 JPA entity가 아니라는 이유로 실패할 수 있다.
- 패키지명 `entity`는 아직 유지했다. 패키지 이동은 JPA 제거 기반공사 안정화 후 별도 정리 slice에서 다루는 편이 안전하다.

## Validation

```bash
cd mate-api
./gradlew compileKotlin compileTestKotlin
./gradlew test --tests '*RegionTest' --tests '*BidNoticeIndustryTest' --tests '*BidNoticeParticipationRegionTest' --tests '*BidNoticeAttachmentTest' --tests '*Money*Test'
rg "jakarta.persistence|org.hibernate.annotations|AttributeConverter|MoneyConverter" src/main/java/kr/co/mate/mate_api/domain/bid src/test/java/kr/co/mate/mate_api/domain/bid
```

## Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin`
- PASS: `./gradlew test --tests '*RegionTest' --tests '*BidNoticeIndustryTest' --tests '*BidNoticeParticipationRegionTest' --tests '*BidNoticeAttachmentTest' --tests '*Money*Test'`
- PASS: `rg "jakarta.persistence|org.hibernate.annotations|AttributeConverter|MoneyConverter" mate-api/src/main/java/kr/co/mate/mate_api/domain/bid mate-api/src/test/java/kr/co/mate/mate_api/domain/bid`
- PASS: `./gradlew ktlintCheck`

## Slice M3. bid repository jOOQ 전환

## Status

Implemented

## Goal

`bid_notices` 저장/조회 경로를 Spring Data JPA에서 jOOQ repository로 전환한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeBulkRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeBulkRepositoryImpl.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeUpsertCommand.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeUpsertResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeExistingKey.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeSyncService.kt`
- 관련 repository integration test

## Implementation notes

- `BidNoticeRepository : JpaRepository`를 제거한다.
- `bid_ntce_no + bid_ntce_ord`를 공고 원본 unique key로 사용한다.
- jOOQ generated record는 repository 밖으로 반환하지 않는다.
- insert/update command와 result를 명시적으로 둔다.
- update 시 `updated_at`을 명시적으로 세팅한다.
- active 조회에는 `deleted_at IS NULL` 조건을 명시한다.
- M2 이후 JPA dirty checking이 더 이상 동작하지 않으므로 `BidNoticeSyncService`도 repository upsert 호출 방식으로 함께 전환한다.

## Acceptance criteria

- [x] 신규 공고는 insert된다.
- [x] 같은 `bidNtceNo + bidNtceOrd`는 update된다.
- [x] 같은 `bidNtceNo`라도 `bidNtceOrd`가 다르면 별도 row로 insert된다.
- [x] repository integration test가 PostgreSQL 기준으로 통과한다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeRepository.kt`
  - Spring Data JPA 상속을 제거하고 순수 repository interface로 바꿨다.
  - `upsertAll` 계약을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepository.kt`
  - `DSLContext` 기반 조회와 `ON CONFLICT (bid_ntce_no, bid_ntce_ord) DO UPDATE` upsert를 구현했다.
  - jOOQ record를 repository 내부에서 `BidNotice` domain model로 변환한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeUpsertCommand.kt`
  - `bid_notices` 저장 입력 command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeUpsertResult.kt`
  - insert/update 건수 결과 모델을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeExistingKey.kt`
  - 공고 원본 unique key 모델을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeBulkRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeBulkRepositoryImpl.kt`
  - JPA 전환기용 bulk insert 경계를 삭제했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeSyncService.kt`
  - 기존 조회/dirty checking/bulk insert 분기를 제거하고 DTO를 `BidNoticeUpsertCommand`로 변환해 `upsertAll`을 호출하게 했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepositoryTest.kt`
  - insert/update/차수 분리/active 조회 기준을 PostgreSQL 기준으로 검증한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeBulkRepositoryImplTest.kt`
  - 삭제된 bulk insert 구현 테스트를 제거했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeSyncServiceTest.kt`
  - JPA dirty checking 검증을 제거하고 upsert command 생성과 repository 호출 기준으로 재작성했다.

## Behavior changed

- `bid_notices` 저장 경로는 Spring Data JPA가 아니라 jOOQ repository를 사용한다.
- 같은 `(bid_ntce_no, bid_ntce_ord)` 공고는 unique key 충돌 시 update된다.
- `BidNoticeSyncService`는 기존 공고를 조회해 객체를 수정하지 않고, 페이지별 command 목록을 repository에 upsert한다.
- active 조회는 `deleted_at IS NULL` 조건을 명시한다.

## Test handoff

- service의 invalid key 처리 정책은 아직 기존 동작처럼 빈 문자열 fallback을 유지했다. 다음 수집 정규화 slice에서 validation/skip 정책을 정하는 것이 좋다.
- soft-deleted 공고에 대한 upsert는 row를 update하되 `deleted_at`을 복원하지 않는다.

## Review focus

- `BidNoticeJooqRepository.upsertAll`의 insert/update count는 upsert 전 기존 key 조회 기준이다. 동시성 상황에서는 DB 결과와 미세하게 다를 수 있으나 저장 동작 자체는 `ON CONFLICT`가 보장한다.
- jOOQ generated type이 repository 밖으로 새지 않는지 확인한다.

## Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeJooqRepositoryTest'
./gradlew test --tests '*BidNoticeSyncServiceTest'
./gradlew compileKotlin compileTestKotlin
./gradlew ktlintCheck
./gradlew test
rg "JpaRepository|EntityManager" src/main/java/kr/co/mate/mate_api/domain/bid
```

## Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin`
- PASS: `./gradlew test --tests '*BidNoticeJooqRepositoryTest' --tests '*BidNoticeSyncServiceTest'`
- PASS: `rg "JpaRepository|EntityManager|BidNoticeBulkRepository|BidNoticeBulkRepositoryImpl|bulkInsert" mate-api/src/main/java/kr/co/mate/mate_api/domain/bid mate-api/src/test/java/kr/co/mate/mate_api/domain/bid`
- PASS: `rg "jakarta.persistence|org.hibernate.annotations|AttributeConverter|MoneyConverter" mate-api/src/main/java/kr/co/mate/mate_api/domain/bid mate-api/src/test/java/kr/co/mate/mate_api/domain/bid`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`

## Slice M4. BidNoticeSyncService JPA 의존 제거

## Status

Folded into M3

## Goal

기존 Spring Scheduler 기반 수집 서비스가 JPA entity/repository 없이 jOOQ 저장 경로를 사용하게 한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeSyncService.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraBidNoticeMapper.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/BidNoticeSyncServiceTest.kt`

## Implementation notes

- `BidNoticeSyncService`에서 JPA repository 의존을 제거한다.
- 나라장터 DTO를 `BidNoticeUpsertCommand`로 변환하는 mapper를 분리한다.
- 외부 나라장터 API 호출은 트랜잭션 밖에서 수행한다.
- DB upsert만 짧은 트랜잭션 안에서 수행한다.
- M3에서 dirty checking 제거와 upsert 호출 전환을 함께 처리했다.
- `NaraBidNoticeMapper` 분리는 동작 변경이 아니라 구조 정리이므로 후속 refactor 후보로 둔다.

## Acceptance criteria

- [x] `BidNoticeSyncService` production 코드가 JPA repository에 의존하지 않는다.
- [x] 신규/기존 공고 저장 흐름이 service test로 검증된다.
- [x] 외부 API 호출과 DB transaction 경계가 섞이지 않는다.

## Validation

```bash
cd mate-api
./gradlew test --tests '*BidNoticeSyncServiceTest'
./gradlew test --tests '*BidNoticeJooqRepositoryTest'
```

## Slice M5. company/member/auth/common JPA 제거

## Status

Implemented

## Goal

bid 전환 후 남은 company, member, auth, common value object의 JPA annotation을 제거한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/Company.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/Industry.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/CompanyIndustry.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/member/entity/Member.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/auth/entity/Role.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/auth/entity/MemberRole.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/Address.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/Email.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/PhoneNumber.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/BusinessNumber.kt`

## Implementation notes

- `Company`, `Member`는 plain Kotlin domain model로 유지한다.
- `Role`, `MemberRole`은 권한 정책이 단순하면 read model/result 중심으로 전환한다.
- value object는 JPA annotation 없이 자체 검증만 가진다.
- JPA mapping tests는 domain/repository tests로 대체한다.

## Acceptance criteria

- [x] company/member/auth/common production 코드에서 `jakarta.persistence` import가 없다.
- [x] value object 자체 검증 테스트가 유지된다.
- [x] EntityManager 기반 mapping test가 제거되거나 대체된다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/Company.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/Industry.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/company/entity/CompanyIndustry.kt`
  - JPA/Hibernate annotation, `BaseEntity`, JPA `id`를 제거하고 plain Kotlin model로 유지했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/member/entity/Member.kt`
  - embedded/many-to-one/column mapping과 `BaseEntity`, JPA `id`를 제거하고 기존 상태 필드를 유지했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/auth/entity/Role.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/auth/entity/MemberRole.kt`
  - JPA relation/column mapping과 `BaseEntity`, JPA `id`를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/Address.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/Email.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/PhoneNumber.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/common/vo/BusinessNumber.kt`
  - `@Embeddable`, `@Column`을 제거하고 값 검증/정규화 동작을 유지했다.
- 관련 domain test
  - JPA `id == null` 전제를 제거했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/company/entity/CompanyJpaMappingTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/member/entity/MemberJpaMappingTest.kt`
  - `EntityManager` 기반 JPA mapping test를 삭제했다.

## Behavior changed

- company/member/auth 모델은 더 이상 JPA가 관리하는 entity가 아니다.
- common value object는 persistence annotation 없이 자체 검증과 값 의미만 담당한다.
- company/member/auth에는 아직 실제 저장 use case가 없으므로 추측성 jOOQ repository는 추가하지 않았다.

## Test handoff

- 삭제된 company/member JPA mapping test의 FK/unique/nullability 검증은 실제 jOOQ repository 구현 시 PostgreSQL integration test로 복구한다.
- Flyway schema 자체는 변경하지 않았다.

## Review focus

- `entity` 패키지명은 호환성과 변경 범위를 위해 유지했다. 전체 JPA 제거 후 `model` 패키지 이동 여부를 별도 refactor로 판단한다.
- DB 식별자는 domain model에서 제거했다. 향후 저장 결과의 `id`는 repository result/read model에서 제공해야 한다.

## Validation

```bash
cd mate-api
./gradlew compileKotlin compileTestKotlin
./gradlew test --tests '*Company*Test' --tests '*Member*Test' --tests '*Role*Test' --tests '*EmailTest' --tests '*AddressTest' --tests '*PhoneNumberTest' --tests '*BusinessNumberTest'
./gradlew ktlintCheck
./gradlew test
rg "jakarta.persistence|EntityManager|JpaRepository" src/main/java/kr/co/mate/mate_api/domain/company src/main/java/kr/co/mate/mate_api/domain/member src/main/java/kr/co/mate/mate_api/domain/auth src/main/java/kr/co/mate/mate_api/domain/common
```

## Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin`
- PASS: `./gradlew test --tests '*Company*Test' --tests '*Member*Test' --tests '*Role*Test' --tests '*EmailTest' --tests '*AddressTest' --tests '*PhoneNumberTest' --tests '*BusinessNumberTest'`
- PASS: `rg "jakarta.persistence|org.hibernate.annotations|BaseEntity|EntityManager" mate-api/src/main/java/kr/co/mate/mate_api/domain/company mate-api/src/main/java/kr/co/mate/mate_api/domain/member mate-api/src/main/java/kr/co/mate/mate_api/domain/auth mate-api/src/main/java/kr/co/mate/mate_api/domain/common mate-api/src/test/java/kr/co/mate/mate_api/domain/company mate-api/src/test/java/kr/co/mate/mate_api/domain/member mate-api/src/test/java/kr/co/mate/mate_api/domain/auth mate-api/src/test/java/kr/co/mate/mate_api/domain/common`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`

## Slice M6. global JPA 의존성 제거

## Status

Implemented

## Goal

모든 도메인에서 JPA 의존이 제거된 뒤 global/build/test 수준의 JPA 흔적을 제거한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/global/common/BaseEntity.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/JpaConfig.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/Jackson3JsonFormatMapper.kt`
- `mate-api/build.gradle.kts`
- `mate-api/src/test/java/kr/co/mate/mate_api/architecture/ArchitectureTest.kt`
- JPA mapping tests

## Implementation notes

- `BaseEntity`, `JpaConfig`, 불필요한 Hibernate JSON mapper를 제거한다.
- `kotlin("plugin.jpa")`, `allOpen jakarta.persistence`, `spring-boot-starter-data-jpa`, `spring-boot-starter-data-jpa-test`를 제거한다.
- ArchitectureTest를 jOOQ-only 기준으로 바꾼다.

## Acceptance criteria

- [x] 실제 import/dependency 기준 `jakarta.persistence`, Hibernate, Spring Data JPA 참조가 0이다.
- [x] controller/service/dto가 jOOQ generated type에 의존하지 않는다.
- [x] repository 밖으로 jOOQ Record 타입이 반환되지 않는다.
- [x] 전체 테스트가 통과한다.

## Changed files

- `mate-api/build.gradle.kts`
  - Kotlin JPA/all-open plugin과 Spring Data JPA main/test starter를 제거했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/common/BaseEntity.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/JpaConfig.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/Jackson3JsonFormatMapper.kt`
  - JPA auditing과 Hibernate JSON mapping 전용 코드를 삭제했다.
- `mate-api/src/main/resources/config/application-db.yml`
  - local/dev/prod의 `spring.jpa` 설정을 제거했다.
- `mate-api/src/main/resources/logback-spring.xml`
  - Hibernate SQL logger를 jOOQ `LoggerListener` logger로 교체했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/architecture/ArchitectureTest.kt`
  - JPA entity annotation 규칙을 JPA/Hibernate 금지 및 generated jOOQ 타입 격리 규칙으로 교체했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/global/common/BaseEntityTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/Jackson3JsonFormatMapperTest.kt`
  - 삭제된 JPA/Hibernate 전용 코드의 테스트를 제거했다.
- Spring context/source payload integration test
  - `spring.jpa.hibernate.ddl-auto` test override를 제거했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/LocalDatabaseConfigurationTest.kt`
  - local DB 설정이 Flyway를 사용하고 JPA 설정을 갖지 않는지 검증하도록 변경했다.

## Behavior changed

- 애플리케이션은 Spring Data JPA/Hibernate 없이 Flyway + jOOQ로 기동한다.
- audit timestamp와 soft delete는 JPA auditing이 아니라 DB default 및 repository SQL의 명시적 책임이 된다.
- local SQL 로그는 Hibernate가 아니라 jOOQ 실행 로그를 사용한다.

## Test handoff

- 새 repository는 `created_at`, `updated_at`, `deleted_at` 정책을 integration test로 각각 고정해야 한다.
- architecture test가 JPA/Hibernate 재도입과 upper/domain layer의 generated jOOQ 의존을 차단한다.

## Review focus

- `@Transactional`은 JPA 전용이 아니므로 jOOQ의 Spring transaction 참여를 위해 유지했다.
- ArchitectureTest의 `jakarta.persistence`/Hibernate 문자열과 LocalDatabaseConfigurationTest의 `spring.jpa` 문자열은 금지 규칙과 부재 검증이며 실제 의존이 아니다.

## Validation

```bash
cd mate-api
./gradlew clean build -x test
./gradlew test
./gradlew ktlintCheck
rg "^import (jakarta\\.persistence|org\\.hibernate|org\\.springframework\\.data\\.jpa)|spring-boot-starter-data-jpa|plugin\\.jpa|plugin\\.allopen" build.gradle.kts src
```

## Validation run

- PASS: `./gradlew clean build -x test`
- PASS: `./gradlew test`
- PASS: clean build의 `check` 단계에서 `ktlintCheck`
- PASS: JPA/Hibernate import 및 Gradle dependency 검색 0건
- PASS: controller/service/dto/usecase/entity/vo의 generated jOOQ 참조 검색 0건
- PASS: jOOQ repository 구현 밖의 generated Record 참조 검색 0건
- PASS: `./gradlew dependencyInsight --dependency hibernate-core --configuration runtimeClasspath` 결과 0건
- PASS: `./gradlew dependencyInsight --dependency spring-data-jpa --configuration runtimeClasspath` 결과 0건

## Deferred. Airflow raw payload ingestion API completion

## Status

Deferred until M1-M6 JPA removal foundation is complete

## Scope

기존 B4/B5/B6 작업은 삭제하지 않는다. 다만 최신 설계 기준에서는 JPA 제거 기반공사 이후 재개한다.

재개 시 작업:

- `NaraSourcePayloadController` 추가.
- internal ingestion token 처리.
- `POST /internal/v1/nara/source-payloads` 신규/중복 응답 계약 확정.
- mate-pipelines와 로컬 E2E 확인.

## Current Backend Handoff. Airflow raw payload ingestion API

## Status

Deferred until jOOQ-only migration foundation is complete

## Why this is deferred

`mate-pipelines`는 현재 아래 흐름까지 구현되어 있다.

```text
Airflow DAG
-> 나라장터 입찰공고 목록 API 호출
-> requestKey 생성
-> source payload request 생성
-> POST /internal/v1/nara/source-payloads 호출
```

이 흐름은 여전히 필요하지만, 최신 설계에서는 Airflow API를 더 붙이기 전에 JPA 제거 기반공사를 먼저 끝낸다.

따라서 이 섹션은 다음 immediate slice가 아니라, M1-M6 이후 재개할 deferred handoff다.

이번 구현의 1차 완료 기준은 아래 흐름이 로컬에서 한 번 성공하는 것이다.

```text
mate-pipelines Airflow
-> mate-backend internal API
-> bid_notice_source_payloads JSONB 저장
-> 같은 requestKey 재호출 시 중복 저장 없이 duplicate 응답
```

`bid_notices` upsert, 상세 API 수집, 면허/업종/지역 수집, 첨부파일/AI 파싱은 이번 slice에서 제외한다.

## Implement workflow instruction

구현 에이전트는 작업 전 먼저 수정 전략을 보고해야 한다.

보고에 포함할 것:

- 어떤 파일을 만들거나 수정할지
- 왜 그 파일이 필요한지
- 이번 slice에서 하지 않을 일
- 테스트 에이전트에게 넘길 검증 포인트

작업은 임의의 파일 개수 제한이 아니라 논리적으로 작은 slice 기준으로 진행한다. 단, 하나의 기능이 여러 레이어를 지나야 하면 controller/service/dto/repository/migration을 한 slice에서 함께 수정할 수 있다.

## Backend contract expected by mate-pipelines

### Endpoint

```http
POST /internal/v1/nara/source-payloads
```

### Request body

`mate-pipelines`는 현재 아래 형태로 요청한다.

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
        "items": {
          "item": []
        },
        "numOfRows": 100,
        "pageNo": 1,
        "totalCount": 0
      }
    }
  },
  "fetchedAt": "2026-06-13T10:30:00+09:00"
}
```

### Response body

신규 저장:

```json
{
  "id": 1,
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "status": "RECEIVED",
  "duplicate": false
}
```

중복 `requestKey`:

```json
{
  "id": 1,
  "requestKey": "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
  "status": "RECEIVED",
  "duplicate": true
}
```

중복 응답의 `status`는 기존 row의 현재 상태를 반환해도 된다. 예를 들어 이미 처리된 row라면 `PROCESSED`일 수 있다. 이 경우 `mate-pipelines` client는 `duplicate=true`를 idempotent success로 보도록 후속 조정한다.

권장 HTTP status:

- 신규 저장: `201 Created`
- 중복 요청: `200 OK`
- 잘못된 enum/request: `400 Bad Request`
- internal token 불일치: `401 Unauthorized` 또는 `403 Forbidden`

## Slice B1. source payload 모델에 collectionMode 추가

## Status

Implemented by jOOQ persistence slices J1-J3

## What to build

Airflow가 보내는 `collectionMode`를 backend 원본 payload row에 운영 메타데이터로 보존한다.

`collectionMode`는 사용자에게 직접 보여주는 도메인 필드는 아니지만, 운영에서 아래를 구분하는 데 필요하다.

```text
BACKFILL     과거/전체 데이터 수동 수집
INCREMENTAL  30분 주기 운영 증분 수집
```

## Expected files

- `mate-api/src/main/resources/db/migration/V4__create_bid_notice_source_payloads.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/enums/SourceCollectionMode.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadInsertCommand.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`

## Implementation notes

- `SourceCollectionMode` enum을 별도 파일로 둔다.
- DB 컬럼명은 `collection_mode`.
- DB 타입은 `VARCHAR(30) NOT NULL`.
- JPA Entity를 만들지 않는다.
- jOOQ repository에서 enum `name`을 문자열로 저장하고 조회 시 enum으로 복원한다.
- 현재 `V4__create_bid_notice_source_payloads.sql`은 아직 개발 중인 migration으로 보고 수정해도 된다. 이미 공유 DB에 적용된 상황이면 새 `V5` migration으로 분리해야 한다.

## Acceptance criteria

- [ ] `BidNoticeSourcePayload`에 `collectionMode`가 있다.
- [ ] `bid_notice_source_payloads.collection_mode`이 존재한다.
- [ ] `BACKFILL`, `INCREMENTAL` 값을 문자열 enum으로 저장할 수 있다.
- [ ] 기존 `request_key` unique 제약은 유지된다.

## Test handoff

- jOOQ repository 통합 테스트에서 `collection_mode` 컬럼에 enum 문자열이 저장되는지 확인한다.
- DB metadata 기준 `collection_mode`가 `NOT NULL`, 길이 30인지 확인한다.

---

## Slice B2. internal ingestion DTO 추가

## Status

Ready after B1

## What to build

Airflow 요청/응답 계약을 backend DTO로 고정한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestRequest.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestResponse.kt`

## Request DTO shape

```kotlin
data class NaraSourcePayloadIngestRequest(
    val source: String,
    val operation: NaraSourceOperation,
    val collectionMode: SourceCollectionMode,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
)
```

## Response DTO shape

```kotlin
data class NaraSourcePayloadIngestResponse(
    val id: Long,
    val requestKey: String,
    val status: SourcePayloadStatus,
    val duplicate: Boolean,
)
```

## Implementation notes

- `fetchedAt`은 Airflow가 timezone offset 포함 문자열로 보내므로 `OffsetDateTime`으로 받는 것을 우선 추천한다.
- Entity 저장 시 현재 `LocalDateTime`을 쓰고 있다면 KST 또는 application 기본 정책에 맞춰 변환한다. 단, timezone 손실 가능성을 구현 보고에 명시한다.
- DTO에는 도메인 로직을 넣지 않는다.

## Acceptance criteria

- [ ] Airflow request body가 Jackson으로 deserialize된다.
- [ ] enum 값이 잘못되면 400 계열 오류로 드러난다.
- [ ] response에는 `id`, `requestKey`, `status`, `duplicate`가 포함된다.

## Test handoff

- request JSON deserialize 테스트를 추가한다.
- 잘못된 `operation`, `collectionMode` 요청이 실패하는지 controller 테스트에서 확인한다.

## Slice B3. NaraSourcePayloadIngestionService 구현

## Status

Implemented, superseded by Slice J2 jOOQ persistence

## What to build

`requestKey` 기준 idempotent 저장 서비스를 구현한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadIngestionRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`

## Business flow

```text
1. requestKey로 기존 payload 조회
2. 기존 row가 있으면 duplicate=true response 반환
3. 없으면 itemCount 계산
4. jOOQ insert command 생성
5. repository.insertIfAbsent
6. duplicate=false response 반환
```

## itemCount policy

`itemCount`는 Airflow가 아니라 backend가 `payloadJson`에서 계산한다.

나라장터 목록 응답 기준 후보 경로:

```text
payloadJson.response.body.items.item
```

계산 규칙:

- `item`이 배열이면 배열 길이
- `item`이 객체 하나면 `1`
- `item`이 없거나 `items`가 없으면 `0`

이 로직은 "공고 도메인 파싱"이 아니라 저장 메타데이터 산출로 본다. 따라서 이번 raw ingestion slice에 포함한다.

## Race condition note

동일한 `requestKey`가 동시에 들어올 수 있다.

1차 구현은 아래 중 하나를 택한다.

- 저장 전 `findByRequestKey` 후 save, unique constraint 충돌 시 재조회해서 duplicate 응답
- PostgreSQL upsert를 별도 repository로 구현

현재 프로젝트 방향은 jOOQ-only이므로 PostgreSQL `ON CONFLICT DO NOTHING RETURNING` 기반 repository를 사용한다.

## Acceptance criteria

- [x] 신규 `requestKey`는 새 row로 저장된다.
- [x] 같은 `requestKey`는 새 row를 만들지 않고 기존 row를 반환한다.
- [x] 중복 요청은 예외가 아니라 성공 응답이다.
- [x] `itemCount`가 payload 구조에 따라 계산된다.
- [x] `requestParams`, `payloadJson`은 원본 구조를 유지한다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`

## Behavior changed

- `requestKey` 기준으로 나라장터 원본 payload 저장이 멱등 처리된다.
- 기존 row가 있으면 새 저장 없이 `duplicate=true` 응답을 반환한다.
- soft-deleted row가 있으면 운영자 삭제 의도를 보존하기 위해 복구하지 않고 `duplicate=true` 응답을 반환한다.
- 신규 row 저장 중 unique 충돌이 발생하면 기존 row를 재조회해 duplicate 성공 응답으로 복구한다.
- `payloadJson.response.body.items.item` 구조에서 `itemCount`를 계산한다.
- `fetchedAt`은 application `Clock` zone 기준 `LocalDateTime`으로 변환해 저장한다.

## Review focus

- Slice J2에서 JPA `DataIntegrityViolationException` 복구 경로를 jOOQ `ON CONFLICT DO NOTHING`으로 대체했다.
- soft-deleted row를 자동 복구하지 않는 정책이 운영자 삭제 의도와 맞는지 확인한다.
- `Clock` zone 기반 `OffsetDateTime` 변환이 운영 시간 정책과 맞는지 확인한다.
- `itemCount` 계산이 raw ingestion 책임 범위 안에 머무는지 확인한다.

## Validation run

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
```

## Test handoff

- 신규 저장 service 테스트.
- 중복 requestKey service 테스트.
- 배열 item/object item/missing item 각각의 `itemCount` 계산 테스트.
- 동시에 같은 requestKey가 들어오는 경우에 대한 최소 통합 테스트 또는 repository unique constraint 테스트.

## Slice J1. jOOQ codegen 기반 준비

## Status

Implemented, pending next jOOQ migration slice

## What to build

Flyway migration이 적용된 실제 PostgreSQL 스키마를 기준으로 jOOQ Kotlin 코드를 생성할 수 있는 기반을 만든다.

## Changed files

- `mate-api/build.gradle.kts`
- `mate-api/src/jooqCodegen/java/kr/co/mate/codegen/jooq/JooqCodegenRunner.java`

## Behavior changed

- `./gradlew jooqCodegen` 실행 시 Testcontainers PostgreSQL 16 컨테이너를 띄운다.
- 빈 컨테이너 DB에 `src/main/resources/db/migration`의 Flyway migration을 적용한다.
- migration이 끝난 DB 스키마를 jOOQ가 읽어서 `build/generated-sources/jooq` 아래 Kotlin 코드를 생성한다.
- 생성된 jOOQ 코드는 `main` Kotlin source set에 포함된다.
- 코드 생성 실행기 패키지는 `.gitignore`의 `build/` 규칙과 충돌하지 않도록 `kr.co.mate.codegen.jooq`를 사용한다.

## Review focus

- Testcontainers 기반 codegen이 local DB 상태에 의존하지 않는지 확인한다.
- 생성 코드 위치가 커밋 대상이 아닌 `build/generated-sources/jooq`로 유지되는지 확인한다.
- `compileKotlin` 자동 연결 여부는 다음 slice에서 개발 편의성과 Docker 의존성을 비교해 결정한다.

## Validation run

```bash
cd mate-api
./gradlew jooqCodegen
```

결과:

- Flyway V1~V4 migration 적용 성공.
- jOOQ Kotlin 코드 생성 성공.
- `build/generated-sources/jooq/kr/co/mate/mate_api/generated/jooq` 아래 생성 파일 확인.

## Test handoff

- 별도 테스트 추가 없이 build/codegen 검증으로 우선 확인한다.
- 다음 jOOQ migration slice에서 생성된 `Tables`, `Record` 타입을 실제 repository 구현에 연결한다.

## Slice J2. source payload 저장을 jOOQ ON CONFLICT로 전환

## Status

Implemented, pending broader regression validation

## What to build

JPA `saveAndFlush` 후 unique 예외를 복구하던 원본 payload 저장 흐름을 PostgreSQL `ON CONFLICT DO NOTHING RETURNING` 기반 jOOQ 저장 흐름으로 바꾼다.

## Changed files

- `mate-api/build.gradle.kts`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadIngestionRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadInsertResult.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadUniqueConflictIntegrationTest.kt`

## Behavior changed

- `compileKotlin` 전에 `jooqCodegen`이 실행되도록 연결했다.
- 서비스는 JPA repository와 `TransactionTemplate` 대신 `BidNoticeSourcePayloadIngestionRepository` interface에 의존한다.
- 실제 저장 구현은 `BidNoticeSourcePayloadJooqRepository`가 담당한다.
- 신규 row는 `INSERT ... ON CONFLICT (request_key) DO NOTHING RETURNING *` 흐름으로 저장한다.
- `request_key`가 이미 있으면 예외를 던지지 않고 soft-deleted row까지 포함해 기존 row를 조회한 뒤 `duplicate=true`를 반환한다.
- `itemCount` 계산과 `fetchedAt`의 application `Clock` zone 변환은 서비스 책임으로 유지한다.
- `created_at`, `updated_at`은 애플리케이션에서 직접 만들지 않고 DB default에 맡긴다.

## Review focus

- jOOQ repository가 JPA `@SQLRestriction("deleted_at IS NULL")`에 영향받지 않고 soft-deleted row를 멱등성 대상으로 조회하는지 확인한다.
- `ON CONFLICT DO NOTHING RETURNING`에서 insert 결과가 없을 때 기존 row 재조회가 항상 duplicate 성공으로 이어지는지 확인한다.
- 서비스가 persistence interface에만 의존하는 구조가 과한 추상화가 아닌지 확인한다.
- `fetchedAt`은 서비스에서 변환하고 audit timestamp는 DB default에 맡기는 책임 분리가 적절한지 확인한다.

## Validation run

```bash
cd mate-api
./gradlew compileKotlin
./gradlew compileTestKotlin
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
```

결과:

- 앱 컴파일 성공.
- 테스트 컴파일 성공.
- 서비스 단위 테스트 성공.
- PostgreSQL 저장 통합 테스트 성공.
- 같은 requestKey 동시 요청 통합 테스트 성공.

## Test handoff

- jOOQ repository 자체의 SQL 생성/결과 매핑 단위는 통합 테스트로 우선 검증한다.
- controller slice 이후 HTTP 응답 기준 `201 Created`, `200 OK duplicate=true` 검증을 추가한다.

## Slice B4. internal API controller 추가

## Status

Implemented, pending commit approval

## What to build

Airflow가 호출할 내부 HTTP API를 추가한다.

## Expected files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadController.kt`

## Endpoint

```http
POST /internal/v1/nara/source-payloads
```

## Controller responsibility

- request body 검증/역직렬화
- service 호출
- 신규 저장이면 `201 Created`
- 중복이면 `200 OK`

Controller는 `Repository`를 직접 호출하지 않는다.

## Acceptance criteria

- [x] 신규 payload 요청에 `201 Created`와 `duplicate=false`를 반환한다.
- [x] 중복 payload 요청에 `200 OK`와 `duplicate=true`를 반환한다.
- [x] response `requestKey`는 request `requestKey`와 동일하다.

## Changed files

- `mate-api/build.gradle.kts`
  - Spring Boot 4 WebMVC Swagger/OpenAPI 문서 생성을 위해 `springdoc-openapi-starter-webmvc-ui:3.0.3`을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadController.kt`
  - `POST /internal/v1/nara/source-payloads` endpoint를 추가했다.
  - 신규 저장은 `201 Created`, 중복 요청은 `200 OK`와 `CommonResponse<NaraSourcePayloadIngestResponse>`를 반환한다.
  - controller는 request DTO를 service command로 변환하고 service만 호출한다.
  - `@Tag`, `@Operation`만 남겨 핵심 HTTP 흐름이 보이도록 Swagger annotation을 최소화했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestRequest.kt`
  - Bean Validation과 Swagger `@Schema`를 추가했다.
  - DB 컬럼 제약과 맞춰 `source`, `requestKey` 길이와 `source=NARA` 정책을 검증한다.
  - `requestParams`, `payloadJson`이 JSON 객체인지 검증한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/dto/NaraSourcePayloadIngestResponse.kt`
  - 응답 필드 Swagger `@Schema`를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestCommand.kt`
  - HTTP request DTO가 service 경계로 직접 들어가지 않도록 service command를 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
  - `NaraSourcePayloadIngestRequest` 대신 `NaraSourcePayloadIngestCommand`를 받도록 변경했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/validation/JsonObject.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/validation/JsonObjectValidator.kt`
  - `JsonNode` 필드가 null, JSON null, 배열, scalar가 아니라 객체인지 검증하는 공통 validation을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/exception/GlobalExceptionHandler.kt`
  - enum 오류, 필수 필드 누락, 잘못된 JSON처럼 역직렬화 단계에서 실패한 요청도 `400/C001`로 반환하도록 처리했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/OpenApiConfig.kt`
  - 공통 `400/500` 응답과 internal API `401/403` 응답을 OpenAPI customizer로 분리했다.
  - Bearer 보안 스키마를 OpenAPI components에 등록하고 `/internal/**` controller에 자동 적용한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/SecurityConfig.kt`
  - B5 전까지 Airflow local/dev 연동이 막히지 않도록 `POST /internal/v1/nara/source-payloads`만 임시로 열었다.
  - `/internal/**` 전체 permit은 하지 않는다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadControllerTest.kt`
  - 신규/중복 성공 응답과 validation 실패 응답을 WebMvcTest로 검증했다.
  - Spring Security filter를 켠 상태에서 B4 HTTP 계약이 통과하는지 검증한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/OpenApiConfigTest.kt`
  - `/v3/api-docs`에 공통 응답과 internal API Bearer 보안 스키마가 반영되는지 검증했다.
- source payload service tests
  - service 입력을 DTO가 아닌 command 기준으로 수정했다.

## Behavior changed

- Airflow가 호출할 raw source payload HTTP endpoint가 추가됐다.
- request DTO는 API 경계에서 validation과 OpenAPI 문서 책임을 가진다.
- service는 더 이상 HTTP request DTO를 직접 받지 않고 use case command를 받는다.
- 잘못된 enum, 누락 필드, 깨진 JSON body는 전역 예외 처리에서 `400 Bad Request`로 응답한다.
- Swagger의 공통 응답/보안 문서 정책은 controller가 아니라 `OpenApiConfig`에서 관리한다.

## Acceptance criteria result

- PASS: 신규 payload HTTP 요청은 `201 Created`, `duplicate=false`를 반환한다.
- PASS: 중복 payload HTTP 요청은 `200 OK`, `duplicate=true`를 반환한다.
- PASS: 응답 `requestKey`는 service 결과의 requestKey를 그대로 반환한다.
- PASS: 필수 필드 누락, 잘못된 enum, blank/길이 초과 문자열, JSON 객체가 아닌 `requestParams`는 `400/C001`로 실패한다.

## Test handoff

- B5에서 security filter를 붙이면 controller test의 `@AutoConfigureMockMvc(addFilters = false)`와 별도로 token 활성/비활성 테스트를 추가해야 한다.
- Swagger/OpenAPI는 `/v3/api-docs` smoke test로 공통 응답과 security scheme 반영까지 확인했다.
- B5 전까지는 `SecurityConfig`의 정확한 endpoint permit으로 Airflow 호출 경로를 열어둔다. B5 구현 시 이 permit은 token filter 정책으로 교체하거나 재검토한다.

## Review focus

- B4는 OpenAPI 보안 문서만 추가하고 실제 internal API token 검증은 의도적으로 구현하지 않았다. 보안 정책은 B5 책임이다.
- B5 전까지 `POST /internal/v1/nara/source-payloads`만 임시 permit하는 정책이 실제 운영 노출 범위와 맞는지 확인한다.
- controller가 repository를 직접 호출하지 않고 service만 호출하는지 확인한다.
- service command 분리로 DTO가 service/repository 경계에 새지 않는지 확인한다.
- `HttpMessageNotReadableException`을 `400/C001`로 매핑한 전역 예외 처리 범위가 과도하지 않은지 확인한다.
- `OpenApiConfig`가 internal API에만 `401/403`과 Bearer security requirement를 붙이는지 확인한다.

## Validation run

- PASS: `./gradlew compileKotlin compileTestKotlin`
- PASS: `./gradlew test --tests '*NaraSourcePayloadControllerTest' --tests '*NaraSourcePayloadIngestionServiceTest' --tests '*NaraSourcePayloadIngest*Test'`
- PASS: `./gradlew test --tests '*NaraSourcePayloadIngestionServiceIntegrationTest' --tests '*NaraSourcePayloadUniqueConflictIntegrationTest' --tests '*NaraSourcePayloadControllerTest'`
- PASS: `./gradlew test --tests '*OpenApiConfigTest'`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`

---

## Slice B5. internal API 보안 최소 구조

## Status

Implemented

## What to build

로컬 E2E를 막지 않는 선에서 내부 API 보호 구조를 준비한다.

## Recommended policy

1차:

```text
mate.internal-api.ingestion-token 설정값이 있으면 Authorization: Bearer <token> 검사
설정값이 비어 있으면 local/dev에서는 통과
운영 profile에서는 token 필수로 전환 가능하게 설계
```

`mate-pipelines`는 이미 `MATE_BACKEND_INGESTION_TOKEN`이 있을 때 Bearer token을 보낸다.

## Expected files

구현 방식에 따라 달라진다.

- `global/config/SecurityConfig.kt`
- 또는 internal API 전용 filter/interceptor
- application 설정 파일

## Acceptance criteria

- [x] token이 비어 있는 local/dev 설정에서는 로컬 E2E가 가능하다.
- [x] token이 설정되어 있으면 올바른 Bearer token만 통과한다.
- [x] 잘못된 token은 401 또는 403으로 실패한다.
- [x] `/internal/**` 외 사용자 API 보안 정책과 충돌하지 않는다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/SecurityConfig.kt`
  - B4에서 임시로 열어둔 internal source payload endpoint `permitAll`을 제거했다.
  - internal API 세부 보안 정책은 `InternalApiSecurityConfigurer`로 분리하고, 공통 security 뼈대만 남겼다.
  - 도메인/영역별 URL 인가 규칙은 `DomainAuthorizationConfigurer` 목록을 순회해 등록하게 했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/DomainAuthorizationConfigurer.kt`
  - 도메인 또는 API 영역별 URL 인가 규칙을 분리 등록하기 위한 확장 지점을 추가했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiSecurityConfiguration.kt`
  - internal API 보안에 필요한 filter/configurer bean 조립을 담당하게 했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiSecurityConfigurer.kt`
  - internal API 경로 권한 규칙과 `InternalApiTokenFilter` 등록 위치를 소유하게 했다.
  - filter chain 조립은 `AbstractHttpConfigurer`, URL 인가 규칙은 `DomainAuthorizationConfigurer` 구현으로 나눴다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/properties/InternalApiProperties.kt`
  - `mate.internal-api.ingestion-token`, `mate.internal-api.token-required` 설정 바인딩을 추가했다.
  - 고정 shared secret 정책과 local/dev 예외 의도를 한국어 주석으로 남겼다.
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/InternalApiTokenFilter.kt`
  - `/internal/**` 요청만 대상으로 Bearer token을 검사한다.
  - token 미설정 + `tokenRequired=false`이면 local/dev E2E를 위해 내부 권한을 부여한다.
  - token 설정 시 `Authorization: Bearer <token>`이 일치해야 내부 권한을 부여한다.
  - 실패 응답은 token 값을 노출하지 않고 `401`, `C004` 공통 응답 형태로 반환한다.
  - 인증 흐름, local/dev 예외, token 비노출 정책을 한국어 주석으로 남겼다.
- `mate-api/src/main/resources/config/application-api.yml`
  - `MATE_BACKEND_INGESTION_TOKEN`, `MATE_INTERNAL_API_TOKEN_REQUIRED` 환경변수 연결을 추가했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/controller/NaraSourcePayloadControllerSecurityTest.kt`
  - token 활성 상태에서 성공/누락/오류 token 동작을 검증한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/global/config/PropertiesBindingTest.kt`
  - 내부 API 설정 바인딩 기본값을 검증한다.

## Behavior changed

- local/dev 기본값에서는 기존처럼 Airflow E2E 호출이 token 없이 가능하다.
- `mate.internal-api.ingestion-token`이 설정되면 `/internal/**` 요청은 올바른 Bearer token이 있어야 통과한다.
- 잘못된 internal token 또는 누락된 token은 controller/service에 도달하지 않고 `401`로 종료된다.
- 사용자 API, actuator health/info, Swagger/OpenAPI permit 정책은 유지된다.

## Test handoff

- token 비활성 local 테스트는 기존 `NaraSourcePayloadControllerTest`가 담당한다.
- token 활성 성공/실패 테스트는 `NaraSourcePayloadControllerSecurityTest`가 담당한다.
- 운영 profile에서 `MATE_INTERNAL_API_TOKEN_REQUIRED=true`를 켰을 때 token 미설정이면 internal API가 막히는지는 배포 설정 검증에서 다시 확인한다.

## Review focus

- B5는 고정 shared secret 최소 구현이다. OIDC/JWT 임시 토큰 방식은 운영 인프라가 확정된 뒤 별도 slice로 확장한다.
- 이후 bid/member/admin API 권한 규칙은 `SecurityConfig`에 직접 추가하지 않고 `DomainAuthorizationConfigurer` 구현체로 분리한다.
- `InternalApiTokenFilter`는 token 값을 로그, 예외 메시지, 응답에 노출하지 않는다.
- `InternalApiSecurityConfigurer`의 internal API 보호가 Swagger/actuator/user API permit 규칙과 충돌하지 않는지 확인한다.

## Validation run

- PASS: `./gradlew test --tests '*NaraSourcePayloadControllerSecurityTest' --tests '*NaraSourcePayloadControllerTest' --tests '*PropertiesBindingTest'`
- PASS: `./gradlew ktlintCheck`
- PASS: `./gradlew test`

---

## Slice B6. mate-pipelines E2E handoff

## Status

Ready after B1-B5

## What to verify with mate-pipelines

backend 구현이 끝나면 `mate-pipelines` 쪽에서 아래를 확인한다.

```text
1. mate-backend local 실행
2. Airflow local 실행
3. nara_bid_backfill_sync 수동 실행
4. bid_notice_source_payloads row 저장 확인
5. 같은 conf로 재실행
6. duplicate=true 응답 또는 중복 저장 없음 확인
```

## Pipeline client compatibility note

현재 `mate-pipelines`의 backend client는 `status == RECEIVED`를 성공 조건으로 본다.

backend가 중복 요청에서 기존 row의 현재 상태를 그대로 반환할 경우, 기존 row가 `PROCESSED`이면 pipeline client가 실패할 수 있다.

후속 조정 방향:

```text
if duplicate == true:
    success, regardless of status
else:
    status must be RECEIVED
```

이 조정은 backend API 구현 후 `mate-pipelines`에서 진행한다.

---

## 전체 흐름

```text
Airflow
-> 나라장터 공고 목록 API 호출
-> Spring internal API로 원본 JSON 전달
-> Spring이 원본 JSONB 저장
-> Spring이 원본 payload를 파싱
-> bid_notices에 공고 기본 정보 upsert
```

Airflow는 스케줄, 재시도, 백필, 외부 API 호출을 담당한다.
Spring은 원본 저장, 도메인 정규화, DB 쓰기 규칙을 담당한다.

---

## Task 1-A. 로컬 DB 구조 준비

## Status

Done

## What to build

로컬 PostgreSQL 컨테이너를 운영 구조와 비슷하게 `mate_app`, `mate_airflow` 논리 DB로 나누고, Spring local profile이 `mate_app`을 바라보게 한다.

## Acceptance criteria

- [x] PostgreSQL 컨테이너 초기화 시 `mate_app` DB가 생성된다.
- [x] PostgreSQL 컨테이너 초기화 시 `mate_airflow` DB가 생성된다.
- [x] Spring local datasource가 `mate_app`으로 연결된다.
- [x] 기존 데이터 유실 가능성이 있는 경우 사용자가 인지할 수 있게 설명한다.

## Test handoff

- Spring local profile이 `mate_app`에 연결되는지 확인한다.
- Flyway migration이 `mate_app`에 적용되는지 확인한다.
- Airflow metadata DB는 `mate_airflow`로 분리되어야 한다.

## Blocked by

None

---

## Slice RF1. 입찰공고 복합키 조회와 upsert 트랜잭션 보강

## Status

Implemented, pending commit approval

## What changed

입찰공고 단건 조회 기준을 DB 유일키와 동일한 `(bidNtceNo, bidNtceOrd)`로 바로잡고, 공고 batch upsert를 짧은 Spring transaction으로 묶었다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeRepository.kt`
  - 공고번호만 받던 단건 조회 계약을 공고번호와 차수를 함께 받는 복합키 조회 계약으로 변경했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepository.kt`
  - 단건 조회 조건에 `bid_ntce_ord`를 추가했다.
  - `upsertAll()`에 `@Transactional`을 적용해 기존키 조회와 batch upsert를 하나의 짧은 transaction으로 묶었다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeJooqRepositoryTest.kt`
  - 같은 공고번호에 복수 차수가 있어도 지정한 차수를 정확히 조회하는 테스트를 추가했다.
  - batch 중 DB 제약 위반이 발생하면 앞서 처리된 row까지 롤백되는 통합 테스트를 추가했다.
  - 기존 단건 조회 호출을 복합키 계약에 맞게 변경했다.

## Behavior changed

- 단건 공고 조회는 공고번호만으로 임의의 row를 고르지 않고 공고번호와 차수가 모두 일치하는 active row만 반환한다.
- `upsertAll()`의 기존키 조회와 batch upsert 중 하나라도 실패하면 해당 호출의 DB 변경 전체가 롤백된다.
- 외부 나라장터 API 호출은 repository transaction 밖에 유지된다.
- 동시 요청에서 사전 조회 기반 `insertedCount`와 `updatedCount`의 완전한 정확성은 이번 slice에서 변경하지 않았다.

## Acceptance criteria result

- [x] 복수 차수 공고가 존재해도 단건 조회에서 `TooManyRowsException`이 발생하지 않는다.
- [x] 단건 조회가 `(bidNtceNo, bidNtceOrd)` 복합키를 사용한다.
- [x] `upsertAll()`의 DB 작업이 명시적인 Spring transaction 안에서 실행된다.
- [x] batch 중 DB 제약 위반 시 앞선 저장도 남지 않는다.
- [x] 외부 API 호출을 포함한 `syncNotices()` 전체에는 transaction을 적용하지 않는다.

## Test handoff

- test workflow는 복합키 조회에서 존재하지 않는 차수와 soft-delete 차수 조합을 추가 경계로 검토한다.
- transaction 검증은 test-level `@Transactional` 없이 Spring proxy를 통해 repository를 호출해야 한다.
- 동시 upsert의 `insertedCount`와 `updatedCount` 정확성은 별도 정책 결정 후 테스트한다.

## Review focus

- repository 구현 메서드의 `@Transactional`이 Spring proxy를 통해 실제 적용되는지 확인한다.
- 외부 API 호출이 transaction 안으로 들어가지 않았는지 확인한다.
- 공고번호 단독 단건 조회 계약이 production과 test 코드에 남아 있지 않은지 확인한다.
- 사전 조회 기반 집계의 동시성 한계가 이번 수정 범위 밖으로 유지됐는지 확인한다.

## Validation run

- `2026-06-22 18:58 KST` `./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeJooqRepositoryTest'` - pass, 12 tests
- `2026-06-22 18:59 KST` `./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.BidNoticeSyncServiceTest' --tests 'kr.co.mate.mate_api.architecture.ArchitectureTest'` - pass
- `2026-06-22 18:59 KST` `./gradlew ktlintCheck` - pass
- `2026-06-22 19:00 KST` `./gradlew test` - pass

## Blocked by

None

---

## Slice QC-1. BidNotice coverage gate 보정

## Status

Implemented

## What changed

Inspect workflow의 `jacocoTestCoverageVerification` 실패 원인이던 `BidNotice` 라인 커버리지를 보강했다.

## Changed files

- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeTest.kt`
  - `BidNotice.update()`가 변경 가능한 공고 필드를 전달받은 값으로 갱신하는지 검증한다.
  - JVM 보호 setter가 공개 API 없이 필드 값을 바꾸는 경로를 검증해 커버리지 게이트를 만족시킨다.

## Behavior changed

- Production behavior change 없음. 테스트 보강만 수행했다.

## Acceptance criteria result

- [x] `BidNotice.update()`의 주요 갱신 필드를 테스트로 고정했다.
- [x] `BidNotice` per-class JaCoCo line coverage 80% 기준을 만족했다.

## Validation run

- `2026-06-22 15:16 KST` `./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.entity.BidNoticeTest'` - pass
- `2026-06-22 15:16 KST` `./gradlew test` - pass
- `2026-06-22 15:16 KST` `./gradlew jacocoTestCoverageVerification` - pass

## Blocked by

None

---

## Slice J4. JaCoCo generated jOOQ coverage exclude

## Status

Implemented

## What changed

inspect workflow의 `jacocoTestCoverageVerification`에서 jOOQ generated classes가 클래스별 80% 커버리지 검증 대상으로 포함되어 실패하던 문제를 수정했다.

## Changed files

- `mate-api/build.gradle.kts`
  - `jacocoTestReport` classDirectories exclude에 `**/generated/jooq/**`를 추가했다.
  - `jacocoTestCoverageVerification` excludes에 `kr.co.mate.mate_api.generated.jooq.*`를 추가했다.

## Behavior changed

- jOOQ generated source는 JaCoCo 리포트와 커버리지 verification 대상에서 제외된다.
- 비즈니스 코드, repository 구현, 테스트 코드는 변경하지 않았다.
- source payload jOOQ persistence 검증은 기존 repository/service 테스트로 유지한다.

## Acceptance criteria result

- [x] generated jOOQ classes가 coverage gate를 깨지 않는다.
- [x] application/source payload production coverage gate는 유지된다.
- [x] inspect QC 3단계가 모두 통과한다.

## Test handoff

- 추가 테스트 코드는 없다.
- build configuration 변경이므로 Gradle QC gate로 검증한다.

## Review focus

- JaCoCo exclude 패턴이 `kr.co.mate.mate_api.generated.jooq` generated package로 충분히 좁게 제한되어 있는지 확인한다.
- 실제 application package coverage가 의도치 않게 제외되지 않는지 확인한다.

## Validation run

- `2026-06-22 10:54 KST` `./gradlew jacocoTestCoverageVerification` - pass
- `2026-06-22 10:55 KST` `./gradlew clean build -x test` - pass
- `2026-06-22 10:56 KST` `./gradlew test` - pass
- `2026-06-22 10:57 KST` `./gradlew jacocoTestCoverageVerification` - pass

## Blocked by

None

---

## Task 1-B. 원본 JSON 저장 모델 추가

## Status

Superseded by Slice J1-J3

## What to build

나라장터 API 원본 batch를 재처리 가능한 JSONB payload로 저장할 `bid_notice_source_payloads` 테이블을 추가한다.

초기 계획은 JPA Entity/Repository 기준이었지만, 현재 최종 결정은 jOOQ-only다. 이 historical task는 직접 구현 기준으로 사용하지 않는다. 구현 기준은 문서 상단의 jOOQ-only 전환 원칙과 Slice J1-J3이다.

## Files

- `mate-api/src/main/resources/db/migration/V4__create_bid_notice_source_payloads.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/enums/NaraSourceOperation.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/enums/SourcePayloadStatus.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`

## Acceptance criteria

- [x] Flyway migration으로 `bid_notice_source_payloads`가 생성된다.
- [x] `request_key`는 unique 제약을 가진다.
- [x] `request_params`, `payload_json`은 PostgreSQL JSONB로 저장된다.
- [x] `operation`, `status` enum은 별도 파일로 분리한다.
- [x] JPA Entity 없이 jOOQ repository로 저장한다.

## Test handoff

- `JsonNode` 기반 `request_params`, `payload_json` 저장/조회가 동작해야 한다.
- 같은 `request_key`를 두 번 저장하면 unique constraint가 동작해야 한다.
- 상태 변경은 JPA method가 아니라 jOOQ update repository slice에서 검증한다.
- `errorMessage`는 1000자를 넘지 않아야 한다.

## Blocked by

- Task 1-A

---

## Historical task mapping

예전 `Task 1-C. 나라장터 원본 payload 수신 Internal API`는 이 문서 상단의 최신 handoff로 대체한다.

대체된 최신 구현 단위:

```text
Current Backend Handoff. Airflow raw payload ingestion API
-> Slice B1. source payload 모델에 collectionMode 추가
-> Slice B2. internal ingestion DTO 추가
-> Slice B3. NaraSourcePayloadIngestionService 구현
-> Slice B4. internal API controller 추가
-> Slice B5. internal API 보안 최소 구조
```

이유:

- `mate-pipelines`의 실제 구현이 `daily_nara_bid_sync`에서 `nara_bid_backfill_sync`, `nara_bid_incremental_sync`로 바뀌었다.
- request body에 `collectionMode`가 추가되었다.
- 중복 `requestKey`는 `duplicate=true` 응답으로 성공 처리하는 방향으로 계약이 구체화되었다.
- 따라서 backend 구현 에이전트는 오래된 Task 1-C가 아니라 문서 상단의 B1-B5를 기준으로 진행한다.

---

## Task 1-D. 나라장터 공고 목록 payload 파서 추가

## Status

Pending

## What to build

저장된 원본 JSON에서 나라장터 공고 item 목록을 꺼내 우리 도메인에서 사용할 입력 모델로 변환한다.

이 태스크는 "JSON 구조 해석"까지만 담당한다. DB upsert는 Task 1-E에서 한다.

## Implementation scope

- `payloadJson.response.body.items.item` 위치에서 공고 item을 추출한다.
- 나라장터 응답에서 `item`이 배열로 오는 경우와 단건 객체로 오는 경우를 모두 처리한다.
- 공고 원본키인 `bidNtceNo`, `bidNtceOrd`를 필수 값으로 다룬다.
- 공고명, 공고기관/수요기관, 입찰 기간, 금액, URL 등 1차 기본 필드를 파싱한다.
- 파싱 결과는 DB Entity가 아니라 command/result 형태로 분리한다.

## Acceptance criteria

- [ ] 배열 형태 item을 여러 개의 파싱 결과로 변환한다.
- [ ] 단건 객체 item을 하나의 파싱 결과로 변환한다.
- [ ] item이 없으면 빈 목록으로 처리한다.
- [ ] 필수 원본키가 없으면 해당 payload 처리를 실패시킬 수 있는 오류를 낸다.
- [ ] 파서는 Repository나 jOOQ generated type에 직접 의존하지 않는다.

## Test handoff

- item 배열 파싱 테스트
- item 단건 파싱 테스트
- item 없음 테스트
- `bidNtceNo` 누락 실패 테스트
- `bidNtceOrd` 누락 실패 테스트
- 날짜/금액 파싱 실패 정책 테스트

## Blocked by

- Current Backend Handoff B1-B5

---

## Task 1-E. `bid_notices` upsert 처리

## Status

Pending

## What to build

파싱된 나라장터 공고 목록을 `bid_notices` 테이블에 신규 저장하거나 기존 row를 갱신한다.

기준 원본키는 `bidNtceNo + bidNtceOrd`다.

## Implementation scope

- `bidNtceNo + bidNtceOrd` 기준으로 기존 공고를 조회한다.
- 기존 공고가 없으면 신규 생성한다.
- 기존 공고가 있으면 공고 기본 정보를 갱신한다.
- 같은 `bidNtceNo`라도 `bidNtceOrd`가 다르면 별도 row로 저장한다.
- source payload 처리 성공 시 `BidNoticeSourcePayload.markProcessed(clock)`을 호출한다.
- 처리 실패 시 `BidNoticeSourcePayload.markFailed(message)`를 호출한다.

## Acceptance criteria

- [ ] 신규 공고는 insert된다.
- [ ] 기존 공고는 같은 원본키 기준으로 update된다.
- [ ] `bidNtceNo`가 같고 `bidNtceOrd`가 다르면 별도 공고로 insert된다.
- [ ] 정상 처리된 source payload는 `PROCESSED`가 된다.
- [ ] 처리 실패한 source payload는 `FAILED`가 되고 실패 메시지를 가진다.

## Test handoff

- 신규 공고 insert 테스트
- 기존 공고 update 테스트
- 같은 공고번호/다른 차수 별도 저장 테스트
- payload 처리 성공 상태 변경 테스트
- payload 처리 실패 상태 변경 테스트
- 트랜잭션 롤백 정책 테스트

## Blocked by

- Task 1-D

---

## Task 1-F. 기존 Spring Scheduler feature flag 처리

## Status

Pending

## What to build

Airflow 수집 경로와 기존 Spring Scheduler가 동시에 돌아 중복 수집하지 않게 한다.

기존 `BidNoticeSyncScheduler`는 fallback 용도로 남기되, 설정값으로 켜고 끌 수 있게 한다.

## Implementation scope

- `BidNoticeSyncScheduler`에 enabled property를 적용한다.
- local 기본값은 Airflow 주 경로에 맞춰 비활성화한다.
- 필요 시 fallback으로 다시 켤 수 있게 property 이름을 명확히 한다.

## Acceptance criteria

- [ ] scheduler enabled=false일 때 스케줄 수집이 실행되지 않는다.
- [ ] scheduler enabled=true일 때 기존 스케줄 수집이 실행된다.
- [ ] 설정 이름이 Airflow 전환 의도를 드러낸다.
- [ ] 운영자가 설정만 보고 중복 수집 위험을 이해할 수 있다.

## Test handoff

- property false일 때 scheduler 비활성 테스트
- property true일 때 scheduler 활성 테스트
- 기본 local profile 설정 확인

## Blocked by

- Current Backend Handoff B4-B5

---

## Moved to mate-pipelines

아래 작업들은 `mate-backend` 구현 작업이 아니라 `mate-pipelines` 구현 작업이므로 이 문서에서 제거하고, `mate-pipelines/tasks/implement.md`를 기준으로 관리한다.

```text
Former Task 1-G. mate-pipelines Airflow 최소 DAG 추가
-> moved to /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/tasks/implement.md
-> current DAG names:
   - nara_bid_backfill_sync
   - nara_bid_incremental_sync

Former Task 1-H. 로컬 실행 문서와 학습 튜토리얼 정리
-> moved to /Users/sanghoon/Desktop/shoon/project/mate/mate-pipelines/docs/nara-local-runbook.md
-> backend에는 internal API 구현과 DB 저장 확인 지점만 남긴다.
```

---

## Slice J3. source payload JPA 잔재 제거

## Status

Implemented, pending next-slice approval

## What changed

원본 payload 저장 경로를 jOOQ 기준으로 고정하고, 더 이상 production에서 쓰지 않는 source payload JPA entity/repository를 제거했다.

## Changed files

- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayload.kt`
  - 삭제. source payload는 JPA entity가 아니라 jOOQ repository가 직접 저장한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepository.kt`
  - 삭제. `request_key` 멱등성 처리는 `BidNoticeSourcePayloadJooqRepository`가 담당한다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepository.kt`
  - `IllegalStateException` 직접 throw를 `MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, ...)`로 교체했다.
- `mate-api/src/main/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionService.kt`
  - `ingest()`에 Spring transaction 경계를 명시했다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/entity/BidNoticeSourcePayloadTest.kt`
  - 삭제. JPA entity 행위 테스트는 더 이상 유효하지 않다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadRepositoryTest.kt`
  - 삭제. Spring Data JPA repository 테스트는 더 이상 유효하지 않다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/repository/BidNoticeSourcePayloadJooqRepositoryTest.kt`
  - 추가. jOOQ 저장, 중복 멱등성, soft-delete duplicate 정책, DB 스키마 제약을 검증한다.
- `mate-api/src/test/java/kr/co/mate/mate_api/domain/bid/service/NaraSourcePayloadIngestionServiceIntegrationTest.kt`
  - JPA repository/EntityManager 검증을 제거하고 JdbcTemplate 기반 row 검증으로 전환했다.

## Behavior changed

- `bid_notice_source_payloads` 저장은 jOOQ `ON CONFLICT DO NOTHING` 경로만 사용한다.
- soft-delete된 `request_key`가 재수신되어도 row를 복구하지 않고 `duplicate=true`로 응답한다.
- source payload 테스트 기준은 JPA 매핑이 아니라 jOOQ 저장 계약과 DB 제약으로 바뀌었다.

## Acceptance criteria result

- [x] source payload production JPA entity를 제거했다.
- [x] source payload Spring Data JPA repository를 제거했다.
- [x] jOOQ repository가 신규 저장과 duplicate 성공을 담당한다.
- [x] soft-delete row 포함 duplicate 정책을 테스트로 고정했다.
- [x] production 코드에서 직접 `IllegalStateException`을 던지지 않는다.

## Test handoff

- test workflow는 source payload에 대해 JPA 매핑 테스트를 만들지 않는다.
- `BidNoticeSourcePayloadJooqRepositoryTest`를 기준으로 JSONB, unique, check constraint, soft-delete duplicate 정책을 보강한다.
- 이후 payload 처리 상태 변경(`PROCESSED`, `FAILED`)이 필요해지면 jOOQ update repository slice로 별도 테스트를 추가한다.

## Review focus

- jOOQ repository가 DB row shape을 서비스로 직접 누출하지 않는지 확인한다.
- `MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, ...)` 사용이 현재 예외 정책에 맞는지 확인한다.
- `@Transactional` 경계가 ingestion API 흐름에 충분한지 확인한다.

## Validation run

- `2026-06-21 17:17 KST` `./gradlew compileKotlin compileTestKotlin` - pass
- `2026-06-21 17:18 KST` `./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'` - pass

## Blocked by

None
