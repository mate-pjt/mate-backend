status: approved
readiness: ready
active_track: MAT-170-notification-realtime-signal
linear_issue: MAT-170
repository: mate-backend
parent_issue: MAT-166
base_revision: 76fdb97

# MAT-170 사용자 알림 실시간 변경 신호

## 목적

DB에 확정된 계정 알림 생성·읽음 변경을 PostgreSQL의 짧은 계정 신호로 모든 Backend 인스턴스에 전달하고, 해당 계정의 로컬 WebSocket/STOMP session에 `NOTIFICATION_CHANGED`만 보낸다. 알림 본문과 정확한 미읽음 수는 계속 DB와 REST가 원본이며, 신호 중복·유실은 저장 사실을 바꾸지 않는다.

## 제외 범위

- Web Push, Service Worker, VAPID, 운영체제·모바일 Push
- RabbitMQ·Kafka·Redis Pub/Sub 같은 외부 broker
- 알림 본문·공고 정보·미읽음 수를 STOMP payload에 포함하는 것
- `mate-web-reference` 연결·재조회·재연결 구현; 후속 `MAT-180`이 소유한다.
- 정정·재공고·개찰, 마감 사전 알림, 관리자 직접 알림의 생성 규칙
- 맞춤 공고 이메일
- commit, push, PR

## 외부 계약

### WebSocket/STOMP

- Handshake endpoint: `/ws/v1/notifications`
- STOMP `CONNECT`: native `Authorization: Bearer <access JWT>` header를 정확히 하나 받는다.
- 구독 destination: `/user/queue/notification-changes`
- server message: `{ "type": "NOTIFICATION_CHANGED" }`
- Client `SEND`는 제공하지 않고, 다른 broker/user destination 구독은 거부한다.
- HTTP handshake는 브라우저가 임의 Authorization header를 넣을 수 없는 제약 때문에 열어 두되 exact frontend origin만 허용한다. 계정 인증은 token을 URL·query에 남기지 않고 `CONNECT` interceptor에서 기존 `AccessAuthenticationUseCase`로 수행한다.
- 한 계정의 여러 session은 모두 같은 user destination 신호를 받는다. 다른 계정 destination을 직접 지정할 수 없다.

### REST

- `GET /api/v1/me/notifications/unread-count`
- response: `CommonResponse<AccountNotificationUnreadCountResponse>`
- data: `{ "unreadCount": <0 이상의 정확한 현재 개수> }`
- success: `200 OK`, `Cache-Control: no-store`
- 인증·활성 계정 계약은 기존 알림 목록 API와 같다. 새 공개 오류 코드는 추가하지 않는다.

## 데이터와 PostgreSQL 계약

- V101 migration이 `account_notifications`에 행이 실제 INSERT되거나 `read_at`이 실제 변경될 때 고정 channel `mate_account_notification_changed`로 `account_id`만 `pg_notify`하는 trigger를 추가한다.
- `ON CONFLICT DO NOTHING`으로 삽입되지 않은 중복 사건과 이미 읽은 알림의 no-op update는 trigger 신호를 만들지 않는다.
- PostgreSQL은 transaction 안의 `NOTIFY`를 commit 이후에만 전달하므로 rollback된 알림 변경은 사용자에게 전달되지 않는다.
- 같은 transaction의 같은 channel·payload는 PostgreSQL이 합칠 수 있다. 소비자는 신호 개수를 업무 사건 수로 해석하지 않고 REST 재조회 계기로만 사용한다.
- 새 table·업무 데이터는 추가하지 않는다. trigger migration을 포함한 버전과 이전 애플리케이션이 함께 떠도 이전 인스턴스는 신호를 무시하므로 순차 배포가 가능하다.

## 책임과 의존 방향

- WebSocket input adapter는 endpoint, exact origin, STOMP frame 인증·구독 허용 목록, session principal 수명주기를 소유한다.
- 공통 Bearer parser는 HTTP filter와 STOMP interceptor가 같은 단일-header·대소문자 무관 Bearer 계약을 재사용하게 한다.
- PostgreSQL listener input adapter는 전용 JDBC connection에서 `LISTEN`하고 양수 account ID payload만 application input port로 전달한다.
- Application signal service는 DB 신호를 transport 독립 command로 받고 계정 변경 신호 output port를 호출한다. 알림 본문이나 DB 조회를 수행하지 않는다.
- WebSocket output adapter는 `SimpMessagingTemplate.convertAndSendToUser`로 현재 인스턴스의 해당 계정 session에 최소 payload를 보낸다.
- Account notification application/persistence 경계는 partial unread index를 이용한 count 전용 조회를 제공한다.
- jOOQ, pgJDBC `PGConnection`, Spring Messaging type은 adapter 밖으로 노출하지 않는다.

## 연결 수명·실패·복구

- pgJDBC는 비동기 callback 대신 `getNotifications(timeout)` polling을 사용하므로 listener 전용 connection과 단일 수명주기 thread를 둔다. 일반 query와 같은 connection을 공유하지 않는다.
- listener가 연결을 잃으면 connection을 닫고 `1s → 2s → 4s … 최대 30s`의 제한된 backoff로 다시 `LISTEN`한다. 정상 연결 뒤 retry 단계는 초기화한다.
- listener 중단 중 신호는 replay하지 않는다. DB 원본은 보존되며 최초 화면 진입·WebSocket 재연결·다음 신호 때 REST 재조회로 수렴한다.
- listener 또는 STOMP 전달 실패가 알림 DB transaction을 되돌리거나 REST API를 중단하지 않는다.
- listener health와 수신·재연결·malformed payload·전달 실패 counter를 제공한다. readiness에는 포함하지 않아 실시간 경로 장애 중에도 REST를 제공하고, 운영 health/metric으로 degraded 상태를 확인한다.
- 로그에는 access token, account ID, payload, 알림 내용, DB credential을 남기지 않는다. SQLState·연결 상태·집계 counter처럼 비식별 운영 정보만 남긴다.
- access JWT는 STOMP CONNECT 시 기존 30분 만료, WEB login session, 활성 계정을 모두 검증한다. 인증된 CONNECT 없이 SUBSCRIBE할 수 없고 로그아웃·계정 전환 시 client가 session을 닫는 계약은 `MAT-180`에서 구현한다.

## Coding steps

### mat170-postgres-signal

- V101 notification function·INSERT/read transition trigger와 migration test를 추가한다.
- commit에서만 전달, rollback 무신호, dedup insert 무신호, 실제 read transition 신호를 검증한다.
- focused validation: `migrationTest --tests '*AccountNotificationRealtimeSignalMigrationTest'`.

### mat170-realtime-application

- PostgreSQL 신호 input port, application service, WebSocket output port와 최소 signal model을 추가한다.
- 양수 account ID만 전달하고 중복 신호가 저장 상태를 변경하지 않는 계약을 단위 테스트한다.
- focused validation: `test --tests '*AccountNotificationRealtimeSignalServiceTest'`.

### mat170-postgres-listener

- 전용 JDBC LISTEN lifecycle, bounded reconnect, health와 식별자 없는 metric을 구현한다.
- 두 listener가 같은 DB 신호를 모두 받는 다중 인스턴스 계약, 연결 상실 뒤 재구독, malformed payload 격리를 검증한다.
- focused validation: `test --tests '*PostgresAccountNotificationChangeListener*' --tests '*AccountNotificationRealtimeHealth*'`.

### mat170-stomp-security

- WebSocket/STOMP endpoint와 Simple Broker user destination, CONNECT JWT 인증, exact subscription allowlist, outbound adapter를 구현한다.
- HTTP/STOMP가 공통 Bearer parser를 사용하고 token을 query·로그·principal 이름에 남기지 않게 한다.
- 미인증·만료·중복 header·타 destination·client SEND 거부, 계정별 격리와 복수 session 전달을 검증한다.
- focused validation: `test --tests '*AccountNotificationStomp*' --tests '*UserAccessTokenSecurityTest'`.

### mat170-rest-resync

- count 전용 port/service/API와 기존 partial unread index 조회를 구현한다.
- 정확한 count, active account, no-store, 기존 목록·읽음 API 회귀를 검증한다.
- focused validation: `test --tests '*AccountNotification*'`.

### mat170-cross-instance-e2e

- 실제 PostgreSQL trigger·두 listener·로컬 STOMP session을 잇는 통합 시나리오를 검증한다.
- 다른 인스턴스에서 commit된 변경 신호 수신, rollback 무신호, listener 복구 뒤 후속 신호 정상 전달을 확인한다.
- focused validation: `test --tests '*AccountNotificationRealtimeE2eTest'`.

## Allowed files

- `implementation_plan.md`
- `mate-api/src/main/resources/db/migration/V101__account_notification_realtime_signal.sql`
- `mate-api/src/main/resources/application.yml`
- `mate-api/src/main/resources/config/application-api.yml`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/postgres/notification/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/websocket/notification/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/input/web/notification/AccountNotificationController.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/websocket/notification/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/adapter/out/persistence/notification/AccountNotificationPersistenceAdapter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/notification/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/input/notificationrealtime/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/notification/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/port/out/notificationrealtime/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/notification/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/application/service/notificationrealtime/**`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/SecurityConfig.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/config/properties/AccountNotificationRealtimeProperties.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/UserAccessTokenFilter.kt`
- `mate-api/src/main/java/kr/co/mate/mate_api/global/security/UserBearerTokenExtractor.kt`
- 대응하는 `mate-api/src/test/java/kr/co/mate/mate_api/**/notification/**`, `**/notificationrealtime/**`, `**/*Stomp*`, `**/*UserAccessTokenSecurityTest.kt`, `**/*V101*`

## Risk checks

- trigger가 실제 INSERT와 최초 읽음 전이 외 update에 신호를 만들지 않는다.
- rollback transaction, dedup replay, 이미 읽은 알림 재요청이 잘못된 신호를 만들지 않는다.
- 모든 Backend 인스턴스가 같은 channel을 듣고 로컬 session에만 전달한다.
- STOMP handshake 공개가 CONNECT 인증 우회로 이어지지 않고 exact origin·destination allowlist가 적용된다.
- 다른 계정 destination 구독, anonymous user destination, client SEND가 허용되지 않는다.
- JWT 원문과 account 식별자·알림 내용이 URL, 예외, 로그, metric tag에 노출되지 않는다.
- listener connection이 일반 JDBC 작업과 동시에 사용되지 않고 종료·재연결 때 누수되지 않는다.
- listener 장애가 readiness와 REST 원본을 중단하지 않는다.
- 기존 회사 소속·초대·합치기 알림 생성, 목록·미읽음 수·개별 읽음이 회귀하지 않는다.
- Simple Broker를 외부 broker처럼 오해하지 않으며, 인스턴스 간 fan-out은 PostgreSQL LISTEN/NOTIFY만 담당한다.

## Validation commands

```bash
.agents/bin/gradle-safe migrationTest --tests '*AccountNotificationRealtimeSignalMigrationTest'
.agents/bin/gradle-safe test --tests '*AccountNotificationRealtimeSignalServiceTest'
.agents/bin/gradle-safe test --tests '*PostgresAccountNotificationChangeListener*' --tests '*AccountNotificationRealtimeHealth*'
.agents/bin/gradle-safe test --tests '*AccountNotificationStomp*' --tests '*UserAccessTokenSecurityTest'
.agents/bin/gradle-safe test --tests '*AccountNotification*'
.agents/bin/gradle-safe test --tests '*AccountNotificationRealtimeE2eTest'
.agents/bin/gradle-safe clean build jacocoTestCoverageVerification -Pkotlin.daemon.jvmargs=-Xmx4g
git diff --check
```

## Inspect handoff

- 장기 문서 후보: PostgreSQL LISTEN/NOTIFY를 Simple Broker의 인스턴스 간 fan-out으로 사용하는 운영 구조와 장애 시 REST 수렴 계약.
- 최종 보고는 WebSocket handshake부터 STOMP CONNECT·SUBSCRIBE, DB commit·NOTIFY, 각 인스턴스 LISTEN, user destination 전달, REST 재조회까지 실제 파일과 함수 호출 순서를 따라 사용법과 처리 흐름을 설명한다.
- Inspect에서 Wiki Update Check 후 `UPDATE_REQUIRED`일 때만 `mate-docs`를 별도 commit·PR로 갱신한다.
