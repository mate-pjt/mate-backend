# MAT-110 기초금액 수집 상태·공식 값 저장 구조 분리

status: approved
readiness: ready
active_track: MAT-110-base-amount-storage-foundation
linear_issue: MAT-110
repository: mate-backend
parent_issue: MAT-109
workflow: implement
phase: approved
baseline: origin/main@90f4473
dependency: MAT-96 PR #48 merged
database_migration: required

## 1. 목적

현재 `bid_notice_base_amounts` 한 행에 함께 들어 있는 두 책임을 분리한다.

- 공고 단위 기초금액 수집 생명주기와 재확인 상태
- 나라장터가 공개한 실제 기초금액·A값 관련 공식 값

이번 PR은 저장 구조를 분리하면서 기존 공사 기초금액 수집, 자동 재확인, 수동 재수집, 상세·관리자 조회 계약을 그대로 유지한다.

```text
기존 공사 원문
-> 기존 parser와 준비 결과
-> 분리된 collection state와 NOTICE official value 저장
-> 기존 공사 상세·관리자 응답
```

물품·용역 원문 처리, 분류별 신규 조회 API, Pipeline과 Admin 변경은 후속 child에서 수행한다.

## 2. PR slice 성립 조건

- 단독 merge 후 기존 공사 기초금액 전체 흐름이 정상 실행된다.
- Flyway migration이 기존 공사 값, `source_input_at`, source payload FK를 보존한다.
- 후속 MAT-114와 MAT-115가 같은 state/value 경계에서 독립적으로 구현 가능하다.
- 이 PR만 독립적으로 test, review, rollback 판단이 가능하다.
- 외부 HTTP 요청·응답 JSON 계약은 바뀌지 않는다.

## 3. 범위

### 포함

- Flyway V72 상태·값 schema 분리
- 기존 공사 기초금액 데이터의 NOTICE value forward migration
- 상태와 값의 domain/application model 분리
- 상태 persistence와 값 persistence 책임 분리
- 기존 공사 finalizer의 값·상태·A값·Job terminal 원자성 유지
- 기존 공사 자동 재확인·수동 재수집 상태 조회 유지
- 기존 공사 상세·관리자 조회 호환
- 물품·용역 A 상태를 `NOT_APPLICABLE`로 정렬

### 제외

- 원문 접수 `businessType`
- 물품·용역 공식 endpoint 원문 파싱
- 양의 `bidClsfcNo` 실제 저장 흐름
- 신규 base-amounts section API
- 구매품목·개찰결과 분류 필터
- 관리자 목록 분류별 요약
- 구매품목 규격 표시 상태
- Pipeline DAG와 Admin UI

## 4. DB 계약

신규 migration은 MAT-96의 V71 다음 번호인 `V72`를 사용한다. jOOQ 코드는 migration 기준으로 빌드에서 재생성하며 수동 수정하지 않는다.

### 4.1 Collection state table

기존 `bid_notice_base_amounts`를 `bid_notice_base_amount_collection_states`로 rename한다.

공고당 한 행인 다음 생명주기 컬럼을 유지한다.

- `id`
- `bid_notice_id`
- `publication_status`
- `last_checked_at`
- `last_complete_snapshot_at`
- `last_complete_source_payload_id`
- `next_check_at`
- `recheck_ended_at`
- `recheck_end_reason`
- `created_at`, `updated_at`

`last_complete_snapshot_at`은 item의 `sourceInputAt`이 아니라 source payload의 `fetchedAt`이다. 정상 0건 응답에도 snapshot 시각이 존재해야 하기 때문이다.

두 snapshot 컬럼은 모두 null이거나 모두 non-null이어야 한다. `last_complete_source_payload_id` FK는 `ON DELETE RESTRICT`다. 기존 데이터는 완전 단건 여부를 추정하지 않고 둘 다 null로 시작한다.

기존 `last_source_payload_id`는 현재 공식 값의 출처이므로 state에 남기지 않고 신규 공식 값 행의 `source_payload_id`로 이동한다. 공고와 생명주기를 공유하는 state에는 독립 `deleted_at`을 추가하지 않는다.

table rename 뒤 기존 constraint와 index 이름도 명시적으로 변경해 PostgreSQL schema-level 이름 충돌을 막는다.

### 4.2 Official value table

새 `bid_notice_base_amounts`는 실제 공식 값만 저장한다.

- `id`
- `bid_notice_id`
- `scope`
- `bid_classification_no`
- 현재 기초금액 공식 값 컬럼 전체
- `source_input_at`
- `source_payload_id`
- `created_at`, `updated_at`, `deleted_at`

이번 PR에서 사용하는 scope는 `NOTICE`뿐이다. 후속 MAT-114가 `CLASSIFICATION`을 사용할 수 있도록 DB 제약은 두 값을 모두 표현한다.

제약:

- `scope IN ('NOTICE', 'CLASSIFICATION')`
- `NOTICE`이면 `bid_classification_no IS NULL`
- `CLASSIFICATION`이면 정규화된 양의 decimal 문자열
- 활성 공고당 `NOTICE` 값 최대 한 건인 partial unique
- 활성 `(bid_notice_id, bid_classification_no)` 분류 값 partial unique
- 기존 금액·비율 non-negative 제약 유지
- `source_payload_id` FK는 `ON DELETE RESTRICT`
- 공고 FK는 기존 생명주기 계약과 같은 `ON DELETE CASCADE`

공식 값 테이블은 current projection이다. 더 최신인 같은 identity는 활성 행을 update한다. 후속 MAT-114가 완전 단건 whole-set에서 사라진 CLASSIFICATION을 처리할 때만 `deleted_at`으로 비활성화한다. immutable 이력은 source payload가 담당한다. WINDOW나 불완전 단건은 기존 활성 값을 비활성화하지 않는다.

### 4.3 Migration 순서와 보존

1. 기존 table rename
2. state constraint/index rename
3. 신규 official value table과 제약 생성
4. 기존 `PUBLISHED` 공식 값을 NOTICE로 복사
5. 데이터 검산
6. state의 공식 값 컬럼과 `last_source_payload_id` 제거
7. 완전 snapshot 컬럼과 pair constraint 추가

기존 정상 공사 값은 다음처럼 이동한다.

- `scope=NOTICE`
- `bid_classification_no=NULL`
- 공식 금액 컬럼 그대로 복사
- 기존 `source_input_at` 그대로 유지
- 기존 `last_source_payload_id`를 value의 `source_payload_id`로 이동
- 기존 생성·수정시각 그대로 유지
- state의 기존 `id`와 lifecycle 시각 유지

현재 시각이나 공고 저장시각으로 값을 추정하지 않는다. 값이 없는 상태 행은 신규 value 행을 만들지 않는다.

migration은 다음 조건이 맞지 않으면 exception으로 전체 rollback한다.

- 기존 `PUBLISHED` 수와 신규 활성 NOTICE 값 수 일치
- source payload 연결 수 일치
- PUBLISHED 행의 필수 `base_amount`, `source_input_at`, source payload 존재
- PUBLISHED가 아닌 행에 공식 값이 잔존하지 않음
- 공고당 state 한 행
- 공고당 활성 NOTICE 값 최대 한 행
- snapshot 시각과 payload ID pair 일치

### 4.4 물품·용역 A 기본 상태

- 기존 공사 A 상태와 재확인 일정은 변경하지 않는다.
- 기존 물품·용역 A 상태는 `NOT_APPLICABLE`, `is_applicable=false`, `next_check_at=NULL`로 보정한다.
- V72 이후 신규 공사 공고는 기존 A 기본 상태를 유지한다.
- V72 이후 신규 물품·용역 공고는 처음부터 `NOT_APPLICABLE`로 생성한다.
- 물품·용역 기초금액 collection state는 후속 MAT-114가 활성화할 수 있도록 유지한다.

## 5. Domain과 application 모델

### Class와 package 경계

- `domain/bid/entity/baseamount/BidNoticeBaseAmountCollectionState`: 공고 단위 공개·재확인 생명주기
- `domain/bid/entity/baseamount/BidNoticeBaseAmountOfficialValue`: 한 identity의 현재 공식 값과 출처
- `domain/bid/entity/baseamount/BidNoticeBaseAmountIdentity`: scope와 optional 분류번호 결합 불변식
- `domain/bid/entity/enums/BidNoticeBaseAmountScope`: `NOTICE`, `CLASSIFICATION`
- `application/port/input/bid/baseamount`: normalization use case
- `application/port/out/bid/baseamount`: state, official value, A state와 normalization evidence port
- `application/service/bid/baseamount`: normalization orchestration, A normalization과 lifecycle policy
- `adapter/out/persistence/bid/baseamount`: state, official value, A state, normalization evidence adapter

nullable `scope + bidClassificationNo` 조합을 application service나 jOOQ record가 각자 해석하지 않는다. identity 생성 경계에서 NOTICE의 null 분류와 CLASSIFICATION의 정규화된 양의 decimal 분류번호를 검증한다.

### Collection state

공고 단위로 다음 의미만 표현한다.

- 공개 상태
- 마지막 확인시각
- 마지막으로 완전성이 검증된 단건 원문의 snapshot 시각과 payload ID
- 다음 재확인시각
- 재확인 종료시각과 사유

### Official value

공식 값 한 건으로 다음 의미만 표현한다.

- 공고 ID
- scope와 optional 분류번호 identity
- 기초금액 공식 값
- 원천 입력시각 `sourceInputAt`
- 원천 payload ID

## 6. Port와 adapter 책임

### Collection state port

- 공고 단위 state 조회와 잠금
- 확인·공개·재확인 lifecycle 전진
- 완전 단건 snapshot 증거의 원자적 기록
- 자동 재확인 대상 선정에 필요한 상태 제공

### Official value port

- NOTICE 값 조회
- `sourceInputAt` 조건부 insert/update/unchanged
- 기존 공사 상세 조회에 필요한 활성 NOTICE 값 제공

공식 값 저장 결과는 `INSERTED`, `UPDATED`, `UNCHANGED`를 구분한다. 같은 `sourceInputAt`의 상이한 값은 정상 결과로 반환하지 않고 기존 item failure 계약으로 보낸다. state port는 값 적용 결과와 observation을 받아 lifecycle만 전진하며 공식 금액 필드를 알지 않는다.

### Adapter 구성

- collection state adapter
- official value adapter
- A state/component adapter
- 공고 mapping과 후보·실패를 저장하는 normalization evidence adapter

jOOQ record와 generated table은 persistence adapter 밖으로 노출하지 않는다.

기존 `BidNoticeBaseAmountSourcePayloadPort`는 원문 보존·조회와 normalize orchestration 책임을 분리한다. finalizer는 application use case만 의존한다. application normalization service가 collection state → NOTICE official value → A state → A component 순서로 port 잠금을 요청하고, 각 persistence adapter가 row mapping과 예상 영향 건수를 검산한다.

## 7. 기존 공사 저장 흐름

기존 원문 접수·파싱 계약은 변경하지 않는다.

준비 단계:

```text
원문 JSON 파싱
-> 공사 기초금액 command 생성
-> 기존 최신성 입력 준비
```

finalizer의 기존 `REQUIRES_NEW` transaction:

```text
Job processing token 잠금
-> NOTICE official value 조건부 저장
-> collection state lifecycle 전진
-> 완전 단건이면 payload fetchedAt과 payload ID 기록
-> 기존 A값 적용
-> item failure 저장
-> Job terminal 확정
```

공식 값, 상태, A값, Job terminal은 계속 하나의 transaction에서 원자적으로 처리한다.

## 8. 최신성과 snapshot 계약

기존 공사 공식 값의 `sourceInputAt` 판정은 유지한다.

- 신규 값: `INSERTED`
- 더 최신: `UPDATED`
- 더 과거: `UNCHANGED`
- 같은 시각·같은 값: `UNCHANGED`
- 같은 준비 batch의 같은 key/version 상이한 값: 기존 영구 item failure

별도 정상 Job 재호출에서 같은 버전인 DB 값을 새 계약으로 재정의하지 않는다.

공고 단위 `last_checked_at`과 재확인 lifecycle은 대상 응답이 정상 관찰된 경우 전진하며 정상 0건도 포함한다. 공식 값 결과가 `INSERTED`, `UPDATED`, `UNCHANGED`인 정상 1건도 동일하게 상태를 전진시킨다.

`last_complete_snapshot_at`과 payload ID는 다음 조건을 모두 만족할 때만 함께 갱신한다.

- `requestScope=BID_NOTICE`
- batch failure 없음
- item failure 없음
- 요청 대상과 응답 대상 일치
- 대상 전체를 정상 판단한 성공 1건 또는 정상 0건

시각은 source payload의 `fetchedAt`을 사용한다. WINDOW, 일부 실패, 대상 불일치 응답은 완전 snapshot 증거를 갱신하지 않는다.

## 9. 기존 조회 호환

기존 공사 상세와 관리자 조회가 참조하던 notice-level 기초금액은 다음 조합으로 복원한다.

```text
collection state
+ 활성 NOTICE official value
```

응답 field, null 의미, availability, A값 표현은 변경하지 않는다. 신규 section API는 만들지 않는다.

기존 조회가 migration 전 테이블의 상태 컬럼을 직접 읽는 경우 persistence read adapter에서 두 테이블을 명시적으로 조합한다. Web mapper에 저장 구조 변경을 노출하지 않는다.

## 10. 자동 재확인·수동 재수집 호환

대상 선정과 claim은 collection state만 사용하도록 정렬한다.

- 기존 공사 target 수와 우선순위 유지
- 기존 token, lease, claim 계약 유지
- 기존 성공 원문과 외부 실패 연결 유지
- existing requestKey 형식 유지
- 기존 공사 Pipeline 요청 DTO 유지
- 물품·용역은 MAT-114 전까지 자동 재확인 대상에 포함하지 않음

MAT-114가 `businessType`을 추가하기 전까지 기존 공사 Pipeline이 그대로 호출할 수 있어야 한다.

## 11. 트랜잭션과 잠금

- 외부 API 호출 없음
- 원문 JSON 파싱은 transaction 밖
- finalizer는 기존 processing token 잠금과 `REQUIRES_NEW` 유지
- 잠금 순서는 공고 ID의 collection state, official identity의 scope·분류번호, A state 순으로 고정
- 자동 target selection은 기존 skip-locked 및 lease 계약 유지
- migration은 Flyway transaction 안에서 검산 실패 시 전체 rollback

## 12. 오류 계약

외부 공개 오류 코드는 추가하지 않는다.

다음 내부 불변식 위반은 기존 C006 경로를 사용한다.

- NOTICE인데 분류번호가 존재
- CLASSIFICATION인데 유효한 분류번호가 없음
- migration 전후 공식 값 수 불일치
- official value의 `source_input_at`·payload 연결 불일치
- 완전 snapshot 시각과 payload ID 중 하나만 존재
- 예상하지 못한 batch 영향 건수

DB 오류로 finalizer가 실패하면 value, state, A값, Job terminal 변경이 함께 rollback된다.

## 13. 책임 점검

### Web

- 외부 계약 변경 없음
- 생성자·mapper 호환 수정만 허용
- DB 분리 사실을 알지 않음

### Application

- state lifecycle과 official value 적용 orchestration
- jOOQ와 HTTP DTO를 알지 않음

### Domain

- scope와 분류번호 identity 불변식
- collection state와 official value의 업무 의미

### Persistence

- DB 잠금, migration 이후 row mapping, 조건부 저장
- transaction 영향 건수 검산

## 14. Coding steps

1. V72 table rename, constraint/index rename, 신규 value table 생성
2. 기존 공사 공식 값과 source payload FK migration, snapshot 컬럼 추가, SQL 검산
3. 물품·용역 A 상태 data correction과 신규 공고 기본 상태 정책 정렬
4. jOOQ 재생성 정합성 확인
5. collection state, official identity/value model과 port 분리
6. application normalization orchestration과 state/value/A/evidence persistence adapter 분리
7. 기존 공사 finalizer 연결과 완전 단건 snapshot 증거 기록
8. 자동 재확인·수동 재수집 state 조회 정렬
9. 기존 공사 상세·관리자 read adapter 호환
10. 영향받는 기존 fixture와 테스트 최소 정렬

## 15. Allowed files

- `mate-api/src/main/resources/db/migration/V72__*.sql`
- `mate-api/src/main/java/**/baseamount/**`
- `mate-api/src/main/java/**/adapter/out/persistence/bid/**BaseAmount**`
- 기존 공사 기초금액 finalizer·recheck·manual 연결 파일
- 기존 공사 상세·관리자 read adapter의 호환 수정
- 공고 생성 시 기초금액·A 기본 상태 연결 파일
- 관련 기존 fixture와 test source
- `implementation_plan.md`

Pipeline, Admin, 다른 공고 원문 처리 기능과 무관한 리팩토링은 금지한다.

## 16. Risk checks

- table rename 뒤 constraint와 index 이름이 충돌하지 않는가
- 기존 공사 공식 값·source payload FK·`sourceInputAt`이 손실되지 않는가
- state와 official value가 다시 한 모델에 섞이지 않는가
- state에 기존 공식 값 출처인 `last_source_payload_id`가 중복 잔존하지 않는가
- finalizer transaction 원자성이 유지되는가
- 기존 자동 재확인 target 수와 claim 순서가 바뀌지 않는가
- 물품·용역 A 상태가 대기나 실패로 오해되지 않는가
- 기존 공사 API JSON이 의도치 않게 바뀌지 않는가
- window 확인시각과 완전 단건 snapshot 시각이 섞이지 않는가
- 정상 0건 완전 단건도 payload `fetchedAt`으로 snapshot 증거를 남기는가
- 후속 MAT-114가 CLASSIFICATION 값을 추가할 수 있는 제약인가

## 17. Implementation validation

Implement 단계에서는 다음 명령으로 focused validation을 수행한다.

```bash
cd mate-api
./gradlew clean compileKotlin
./gradlew compileTestKotlin
./gradlew test --tests '*BaseAmount*'
./gradlew test --tests '*MateApiApplicationTests'
./gradlew ktlintCheck
git diff --check
../.agents/bin/workflow check
```

inspect workflow에서는 Flyway V1~V72, 전체 테스트, JaCoCo, 최종 diff와 아키텍처 경계를 확인한다.

## 18. Rollback

PR은 기존 데이터를 보존하는 forward migration으로 검증한다. V72가 적용된 뒤에는 단순 down migration으로 되돌리지 않고 후속 forward migration을 사용한다.

코드 rollback 시에도 migration이 남을 수 있으므로 기존 공사 Pipeline과 API가 분리 schema를 읽는 이 PR 자체를 하나의 배포 단위로 취급한다.

## 19. Done when

- 기존 공사 state와 official value가 분리된 테이블에 손실 없이 존재한다.
- 기존 공식 값의 `sourceInputAt`과 source payload FK가 NOTICE value에 보존된다.
- 완전 단건 snapshot의 payload `fetchedAt`과 payload ID를 collection state에 기록할 수 있다.
- 기존 공사 원문 처리, 재확인, 수동 재수집, 상세·관리자 조회가 유지된다.
- state와 value의 model·port·adapter 책임이 분리된다.
- 물품·용역 A 상태가 `NOT_APPLICABLE`로 정렬된다.
- 후속 MAT-114와 MAT-115가 같은 schema에 독립적으로 연결될 수 있다.
- PR 단독 merge 후 main이 migration, compile, Spring context 기준으로 정상이다.
