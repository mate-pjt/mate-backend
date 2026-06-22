# Backend 리뷰 작업표

status: active

이 문서는 `mate-backend` review workflow가 관리한다.

## 사용 원칙

- 리뷰 workflow는 변경 파일을 먼저 확인한다.
- 발견사항은 심각도, 파일 위치, 수정 여부를 함께 기록한다.
- 리뷰에서 나온 수정은 사용자 승인 후 별도 구현/수정 slice로 진행한다.

## 현재 리뷰 대기

- 없음

---

## Review. B3 NaraSourcePayloadIngestionService

### [x] P2. Soft-deleted requestKey breaks duplicate success

#### Finding

`BidNoticeSourcePayload`는 `@SQLRestriction("deleted_at IS NULL")`로 soft-deleted row를 일반 JPA 조회에서 숨기지만, DB의 `request_key` unique 제약은 soft-deleted row에도 계속 적용된다.

따라서 같은 `requestKey`가 soft-delete된 뒤 재수신되면 일반 `findByRequestKey`는 `null`을 반환하고, 신규 insert는 unique 위반으로 실패할 수 있었다.

#### Decision

`requestKey`는 삭제 여부와 무관하게 전역 unique로 유지한다.

soft-deleted row가 같은 `requestKey`로 재수신되면 새 row를 만들지 않고, 운영자 삭제 의도를 보존하기 위해 `restore()`도 하지 않은 채 idempotent duplicate success로 처리한다.

#### Fix status

- 전용 native repository query 하나로 active/deleted row를 함께 조회한다.
- 서비스는 persistence 세부사항 대신 `findIdempotencyTargetByRequestKey`라는 정책 중심 메서드에 의존한다.
- deleted row가 있으면 restore 없이 기존 row 기준 `duplicate=true` 응답을 반환한다.
- unique 충돌 복구 경로에서도 같은 멱등성 조회 메서드로 재조회 후 duplicate 응답을 반환한다.

#### Validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest'
./gradlew ktlintCheck
```

---

## Review. B3 follow-up transaction isolation

### [x] P2. 호출자 트랜잭션 참여 시 unique 충돌 복구가 깨질 수 있음

#### Finding

`NaraSourcePayloadIngestionService`는 주입된 기본 `TransactionTemplate`을 그대로 사용한다. 기본 propagation은 `REQUIRED`이므로 호출자 트랜잭션이 있으면 저장 블록이 독립 트랜잭션으로 제한되지 않고 기존 트랜잭션에 참여한다.

이 상태에서 `saveAndFlush`가 unique 위반을 내면 호출자 트랜잭션이 rollback-only 또는 PostgreSQL aborted 상태가 될 수 있어, catch 블록의 기존 row 재조회가 실패하거나 최종 커밋에서 `UnexpectedRollbackException`이 발생할 수 있다. 현재 실제 unique 충돌 통합 테스트는 외부 트랜잭션이 없는 경우만 검증한다.

#### Proposed fix

- 이 저장 블록 전용 `TransactionTemplate`에 `PROPAGATION_REQUIRES_NEW`를 명시하거나, 별도 트랜잭션 실행 컴포넌트로 분리해 저장 실패가 호출자 트랜잭션을 오염시키지 않게 한다.
- 외부 `TransactionTemplate` 또는 `@Transactional` 안에서 서비스를 호출해 실제 unique 충돌 후에도 duplicate 응답과 외부 트랜잭션 정상 완료를 검증하는 PostgreSQL 통합 테스트를 추가한다.

#### Review validation

```bash
cd mate-api
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
./gradlew test
```

- focused tests: passed
- ktlintCheck: passed
- full test regression: passed

#### 2026-06-21 follow-up review result

Slice J2/J3에서 JPA `saveAndFlush` + `DataIntegrityViolationException` 복구 경로가 jOOQ `INSERT ... ON CONFLICT (request_key) DO NOTHING RETURNING` 경로로 대체되었다.

이제 duplicate 수렴은 unique 예외를 catch해서 복구하는 방식이 아니라 PostgreSQL upsert 문법으로 정상 결과를 만든다. 따라서 기존 `REQUIRES_NEW` finding은 현재 production 코드 기준으로 superseded 처리한다.

---

## Review. J2/J3 jOOQ source payload persistence

### [x] P3. jOOQ repository가 API request DTO에 직접 결합되어 있음

#### Finding

`BidNoticeSourcePayloadIngestionRepository.insertIfAbsent`와 구현체가 `NaraSourcePayloadIngestRequest`를 직접 인자로 받는다. 현재는 동작상 문제를 만들지는 않지만, repository 레이어가 HTTP/API request DTO shape에 묶이면서 이후 controller validation, API field rename, ingestion command 확장과 persistence contract 변경이 같이 흔들릴 수 있다.

#### Proposed fix

- service 레이어에서 `BidNoticeSourcePayloadInsertCommand` 같은 persistence 전용 command로 변환한다.
- repository interface는 DTO 대신 저장에 필요한 primitive/enum/JsonNode/OffsetDateTime만 담은 command를 받게 한다.
- 현재 응답용 `BidNoticeSourcePayloadInsertResult`는 service-facing 결과 DTO로 유지해도 된다.

#### Fix status

- `BidNoticeSourcePayloadInsertCommand`를 추가해 persistence 저장 계약을 분리했다.
- `NaraSourcePayloadIngestionService`가 API request DTO를 insert command로 변환한다.
- `BidNoticeSourcePayloadIngestionRepository`와 jOOQ 구현체는 API DTO 대신 insert command만 받는다.
- service unit test는 API request가 저장 command로 해석되는지 검증하도록 갱신했다.
- jOOQ repository integration test는 persistence command를 직접 사용하도록 갱신했다.

#### Validation

```bash
cd mate-api
./gradlew compileTestKotlin
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest' --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
./gradlew test
```

- compileTestKotlin: passed
- focused J2/J3 tests: passed
- ktlintCheck: passed
- full test regression: passed

### [x] P3. working tree 전체 `git diff --check` 실패

#### Finding

`git diff --check`가 `.agents/skills/to-issues/references/original-guidance.md:57` trailing whitespace 때문에 실패한다. mate-api Kotlin/Gradle 스타일 게이트는 통과하지만, 전체 working tree QC에서는 작은 포맷 오류로 남는다.

#### Proposed fix

- 해당 trailing whitespace 한 글자를 제거한다.

#### Fix status

- `.agents/skills/to-issues/references/original-guidance.md:57`의 trailing whitespace를 제거했다.
- `git diff --check` 통과를 확인했다.

#### Review validation

```bash
cd mate-api
./gradlew jooqCodegen --rerun-tasks
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceTest'
./gradlew test --tests 'kr.co.mate.mate_api.domain.bid.repository.BidNoticeSourcePayloadJooqRepositoryTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadIngestionServiceIntegrationTest' --tests 'kr.co.mate.mate_api.domain.bid.service.NaraSourcePayloadUniqueConflictIntegrationTest'
./gradlew ktlintCheck
```

- jOOQ codegen rerun: passed
- service unit test: passed
- focused J2/J3 integration tests: passed
- ktlintCheck: passed
- `git diff --check`: failed only on `.agents/skills/to-issues/references/original-guidance.md:57` trailing whitespace
