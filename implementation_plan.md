status: approved
readiness: ready
active_track: MAT-175-account-bid-alerts
linear_issue: MAT-175
repository: mate-backend
base_revision: 702807f

# MAT-175 계정별 공고 알림 등록과 관리 목록

## 목적

활성 로그인 계정이 삭제되지 않은 공고를 알림 대상으로 등록·해제하고 현재 상태를 조회한다. 활성 등록 공고는 일반·정정·마감·개찰 완료 중 정확히 한 분류로 관리하며, 기존 계정 알림 API를 보존하면서 향후 공고 사건과 관리자 직접 알림이 서로 다른 사건을 안전하게 저장할 DB·application 계약을 마련한다.

## 완료 조건

- 계정·공고당 한 행만 저장하고 해제 시 해제 시각을 기록한다. 재등록은 새 등록 시각부터 유효하며 과거 사건을 소급하지 않는다.
- PUT·DELETE·단건 GET은 서버 확정 active와 현재 등록 시각을 반환한다.
- 활성 등록 목록은 네 분류 중 하나로만 공고를 반환하고 각 분류와 전체의 고유 공고 수를 제공한다.
- 분류 우선순위는 개찰 완료 > 마감·취소 > 정정·재입찰 > 일반이며 기존 공고 progress와 결과 발표 조건을 재사용한다.
- 목록 content와 count는 같은 requestedAt과 repeatable-read transaction snapshot을 사용한다.
- 활성 계정과 삭제되지 않은 공고만 등록할 수 있고 모든 읽기·쓰기는 인증 계정으로 격리한다.
- 기존 account_notifications 목록·미읽음 수·개별 읽음 API와 기존 작성자의 type+resource 멱등성을 보존한다.
- account_notifications는 계정별 명시적 deduplication key와 nullable title/body/internal action path snapshot을 저장·조회할 수 있다.
- 모든 신규 HTTP 응답은 no-store이고 기존 API 응답 필드는 제거하거나 의미를 바꾸지 않는다.

## 제외 범위

- 정정·마감·개찰 사건 알림의 실제 생성과 발송
- 관리자 직접 알림 생성 API와 운영 화면
- 이메일·Web Push 전송
- 해제 전 account_notifications 이력 삭제
- 기존 공고 진행 상태와 결과 상태 자체의 의미 변경
- commit, push, PR

## API 계약

- `PUT /api/v1/me/bid-notice-alerts/{bidNoticeId}`: 알림을 활성화하고 active·registeredAt을 반환한다.
- `DELETE /api/v1/me/bid-notice-alerts/{bidNoticeId}`: 알림을 비활성화하고 active·registeredAt을 반환한다.
- `GET /api/v1/me/bid-notice-alerts/{bidNoticeId}`: 현재 계정의 상태를 반환한다. 저장 행이 없으면 inactive·null registeredAt이다.
- `GET /api/v1/me/bid-notice-alerts?category=...&page=...&size=...`: 요청 분류의 active 공고 page와 네 분류·전체 count를 반환한다.
- category는 `GENERAL`, `CORRECTED`, `CLOSED`, `RESULT_COMPLETED`를 사용한다.
- page는 0 이상, size는 1..100이다.
- 응답은 `CommonResponse<T>`와 `Cache-Control: no-store`를 사용한다.

## DB 계약

- `account_bid_notice_alerts`
  - account_id·bid_notice_id 복합 PK/FK
  - registered_at, disabled_at, created_at, updated_at
  - active는 disabled_at null로 표현한다.
  - 재등록은 registered_at을 새 요청 시각으로 갱신하고 disabled_at을 null로 되돌린다.
  - disabled_at은 registered_at보다 빠를 수 없고 active 목록용 부분 index를 둔다.
- `account_notifications`
  - deduplication_key를 NOT NULL로 추가하고 기존 행은 `type:resource_id`로 backfill한다.
  - 기존 unique(account_id,type,resource_id)는 unique(account_id,deduplication_key)로 교체한다.
  - 기존 command 기본 dedup key는 type+resource를 사용해 하위호환한다.
  - nullable title_snapshot, body_snapshot, action_path_snapshot을 추가한다.
  - action path는 앱 내부 절대 경로만 허용한다.

## 책임과 의존 방향

- Controller는 principal·path/query를 application command/query로 변환하고 HTTP DTO와 no-store 응답만 소유한다.
- Application service는 ACTIVE 계정 확인, 입력 검증, Clock 기반 requestedAt, 상태 전이와 목록 transaction을 조합한다.
- 공고 분류 enum/policy는 네 분류와 우선순위 의미를 소유한다.
- Lifecycle output port는 상태 변경·단건 상태를, managed-list query port는 page와 count read model을 제공한다.
- Lifecycle persistence adapter는 jOOQ upsert·soft-disable·삭제 공고 상태 수렴을, managed-list adapter는 계정 격리·분류 SQL·안전한 page offset을 구현한다.
- 기존 공고 진행 판정은 BidNoticeProgressConditionFactory의 조건을 재사용하고 결과 완료는 동일 factory의 결과 발표 조건에서 파생한다.
- HTTP DTO, application result/read model, domain enum, jOOQ record를 섞지 않는다.

## 동시성·시간·호환성

- 등록은 복합 PK `ON CONFLICT DO UPDATE`로 같은 계정·공고의 동시 요청을 한 행으로 수렴시킨다.
- 해제는 account_id·bid_notice_id·disabled_at null 조건부 update로 멱등 처리한다.
- 모든 서버 확정 시각은 주입 Clock의 OffsetDateTime을 사용한다.
- 목록 분류 조건과 count는 하나의 requestedAt을 공유하고 repeatable-read read-only transaction에서 실행한다.
- 기존 알림 작성자는 deduplicationKey를 생략하면 type+resource key를 사용한다. 명시한 서로 다른 key는 같은 type/resource여도 별도 저장한다.
- snapshot 필드는 nullable이고 기존 목록 응답에 additive field로만 노출한다.

## Coding steps

### mat175-storage-contract

- V100 migration과 account notification port/read model 확장을 구현한다.
- unique/check/index, 기존 dedup backfill, nullable snapshot, 기존 writer 하위호환을 검증한다.
- focused validation: `migrationTest --tests '*AccountBidNoticeAlert*MigrationTest' --tests '*AccountNotification*MigrationTest'`, `test --tests '*AccountNotificationPersistenceAdapterTest'`.

### mat175-alert-persistence

- 공고 알림 domain/application output 계약과 jOOQ persistence adapter를 구현한다.
- 활성 계정·삭제되지 않은 공고, 계정별 격리, upsert 재등록 시각, 멱등 해제를 검증한다.
- focused validation: `test --tests '*AccountBidNoticeAlertPersistenceAdapterTest' --tests '*AccountBidNoticeAlertServiceTest'`.

### mat175-managed-list

- 네 분류 policy와 기존 progress/result 조건 재사용, page·분류 count 단일 snapshot 조회를 구현한다.
- 정확히 한 분류, 우선순위, 고유 공고 count, 동일 requestedAt과 pagination을 검증한다.
- focused validation: `test --tests '*AccountBidNoticeAlertList*'`.

### mat175-http-contract

- 신규 controller·HTTP DTO·오류 계약과 no-store를 구현한다.
- 인증 principal, validation, 상태·목록 응답, 계정 격리와 기존 account_notifications 회귀를 검증한다.
- focused validation: `test --tests '*AccountBidNoticeAlertControllerTest' --tests '*AccountNotificationControllerTest'`.

## Allowed files

- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V100__account_bid_notice_alerts.sql`
- `mate-api/src/main/java/kr/co/mate/mate_api/**/bidnoticealert/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/bid/BidNoticeProgressConditionFactory.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/notification/AccountNotificationController.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/notification/AccountNotificationPersistenceAdapter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/notification/AccountNotificationUseCases.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/notification/AccountNotificationPort.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/notification/AccountNotificationService.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/companyregistrationdispute/CompanyRegistrationDisputeReviewerNotificationWriter.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/**/bidnoticealert/**`
- `mate-api/src/test/java/kr/co/mate/mate_api/**/notification/**`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/companyregistrationdispute/CompanyRegistrationDisputeDecisionPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/adapter/out/persistence/companymerge/CompanyMergeCleanupPersistenceAdapterTest.kt`
- `mate-api/src/test/java/kr/co/mate/mate_api/**/V100*`

## Risk checks

- 기존 알림 unique 의미와 응답 필드가 깨지지 않는다.
- 재등록 registered_at이 실제 새 구독 경계가 되고 해제 전 알림을 지우지 않는다.
- 삭제 공고·비활성 계정·타 계정 데이터를 노출하거나 변경하지 않는다.
- 결과 완료·취소·마감·정정 중첩 공고가 우선순위상 한 분류에만 포함된다.
- content와 count 사이 수집 변경에도 snapshot 내부 결과가 일치한다.
- action path가 외부 URL이나 상대 경로를 저장하지 않는다.
- ACCOUNT_NOTIFICATIONS 직접 INSERT 경로도 legacy type+resource 중복 제거 key를 명시한다.

## Validation commands

```bash
.agents/bin/gradle-safe migrationTest --tests '*AccountBidNoticeAlert*MigrationTest' --tests '*AccountNotification*MigrationTest'
.agents/bin/gradle-safe test --tests '*AccountNotificationPersistenceAdapterTest'
.agents/bin/gradle-safe test --tests '*AccountBidNoticeAlertPersistenceAdapterTest' --tests '*AccountBidNoticeAlertServiceTest'
.agents/bin/gradle-safe test --tests '*AccountBidNoticeAlertList*'
.agents/bin/gradle-safe test --tests '*AccountBidNoticeAlertControllerTest' --tests '*AccountNotificationControllerTest'
git diff --check
```
